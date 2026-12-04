package net.broodjeaap.roost

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import kotlinx.coroutines.launch
import net.broodjeaap.roost.data.LinkMedia
import net.broodjeaap.roost.data.Update
import net.broodjeaap.roost.data.Updater
import net.broodjeaap.roost.data.WebViewRedditSource
import net.broodjeaap.roost.ui.AppState
import net.broodjeaap.roost.ui.LocalLinkMedia
import net.broodjeaap.roost.ui.LocalVideoDataSource
import net.broodjeaap.roost.ui.RoostApp
import net.broodjeaap.roost.ui.UpdateDialog
import net.broodjeaap.roost.ui.theme.RoostTheme
import okhttp3.OkHttpClient

class MainActivity : ComponentActivity() {
    private lateinit var webViews: List<WebView>
    private lateinit var state: AppState
    private var update by mutableStateOf<Update?>(null)

    /** Results of installing an update, see [Updater.install]. */
    private val installStatus = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION ->
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)?.let(::startActivity)
                // Success replaces this process; aborted is the user saying no.
                PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> {}
                else -> {
                    val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown error"
                    Toast.makeText(context, "Update failed: $message", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // chrome://inspect access for checking Reddit's markup; debuggable builds only.
        WebView.setWebContentsDebuggingEnabled(applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
        val feedView = newWebView()
        val threadView = newWebView()
        webViews = listOf(feedView, threadView)
        val source = WebViewRedditSource(feedView, threadView, assets.open("extract.js").bufferedReader().use { it.readText() })

        // Media comes from Reddit's CDNs outside the WebView; at least send the same user agent.
        val userAgent = feedView.settings.userAgentString
        val http = OkHttpClient.Builder()
            .addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("User-Agent", userAgent).build()) }
            .build()
        SingletonImageLoader.setSafe { context ->
            ImageLoader.Builder(context)
                .components { add(OkHttpNetworkFetcherFactory(callFactory = { http })) }
                .crossfade(true)
                .build()
        }
        val videoDataSource = OkHttpDataSource.Factory(http)
        val linkMedia = LinkMedia(http)

        state = AppState(source, lifecycleScope, getSharedPreferences("roost", MODE_PRIVATE)) { url ->
            val intent = Intent(Intent.ACTION_VIEW, url.toUri())
            // Reddit links Roost can't show would come straight back here; send them to the browser.
            if (packageManager.queryIntentActivities(intent, 0).any { it.activityInfo.packageName == packageName }) {
                intent.selector = Intent(Intent.ACTION_VIEW, "https:".toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
            }
            try {
                startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                // No browser installed; nothing sensible to do.
            }
        }
        // The feed always loads; a link opens on top of it, so back from the link lands on the feed.
        state.refresh()
        if (savedInstanceState == null) openLink(intent)

        val updater = Updater(http)
        registerReceiver(installStatus, IntentFilter(Updater.INSTALL_STATUS), RECEIVER_NOT_EXPORTED)
        lifecycleScope.launch { update = updater.check() }

        setContent {
            RoostTheme {
                CompositionLocalProvider(LocalVideoDataSource provides videoDataSource, LocalLinkMedia provides linkMedia) {
                    RoostApp(state, source)
                    update?.let { UpdateDialog(it, install = { updater.install(this@MainActivity, it) }, dismiss = { update = null }) }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openLink(intent)
    }

    private fun openLink(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW) intent.dataString?.let(state::openUrl)
    }

    // Default user agent on purpose: it must stay identical between login and browsing.
    private fun newWebView() = WebView(this).apply {
        // AndroidView defaults to wrap_content, which makes Chromium resolve vh/dvh to 0 and
        // collapses Reddit's bottom sheets (cookie consent, login) to nothing.
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
    }

    override fun onResume() {
        super.onResume()
        webViews.forEach { it.onResume() }
    }

    override fun onPause() {
        webViews.forEach { it.onPause() }
        super.onPause()
    }

    override fun onDestroy() {
        unregisterReceiver(installStatus)
        webViews.forEach { it.destroy() }
        super.onDestroy()
    }
}
