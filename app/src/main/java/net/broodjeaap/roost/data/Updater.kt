package net.broodjeaap.roost.data

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.broodjeaap.roost.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject

/** A build on GitHub newer than the one running. */
class Update(val commit: String, val apkUrl: String, val notes: String)

/**
 * Finds and installs the build CI publishes as the GitHub release `latest` on every push (see
 * .github/workflows/build-apk.yml). Only CI builds know their repository and commit; other builds
 * never find an update.
 */
class Updater(private val http: OkHttpClient) {
    /** Null when up to date, not a CI build, or GitHub can't be reached. */
    suspend fun check(): Update? {
        if (BuildConfig.GITHUB_REPOSITORY.isEmpty() || BuildConfig.COMMIT.isEmpty()) return null
        val request = Request.Builder()
            .url("https://api.github.com/repos/${BuildConfig.GITHUB_REPOSITORY}/releases/tags/latest")
            .header("Accept", "application/vnd.github+json")
            .build()
        return withContext(Dispatchers.IO) {
            try {
                http.newCall(request).execute().use { response ->
                    // 404 also while CI is replacing the release.
                    if (!response.isSuccessful) return@withContext null
                    val release = JSONObject(response.body.string())
                    val commit = release.getString("target_commitish")
                    val assets = release.getJSONArray("assets")
                    val apk = (0 until assets.length()).map(assets::getJSONObject).firstOrNull { it.getString("name") == "roost.apk" }
                    // `latest` is always the newest push, so any other commit is newer than this build.
                    if (apk == null || commit == BuildConfig.COMMIT) null
                    else Update(commit, apk.getString("browser_download_url"), release.optString("body"))
                }
            } catch (_: IOException) {
                null
            } catch (_: JSONException) {
                null
            }
        }
    }

    /**
     * Downloads the APK into an install session and commits it; Android then reports to
     * [INSTALL_STATUS], first asking for the user's confirmation.
     */
    suspend fun install(context: Context, update: Update) = withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
        installer.openSession(id).use { session ->
            try {
                http.newCall(Request.Builder().url(update.apkUrl).build()).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                    session.openWrite("roost.apk", 0, response.body.contentLength()).use { out ->
                        response.body.byteStream().copyTo(out)
                        session.fsync(out)
                    }
                }
                // The download itself doesn't stop for cancellation; don't install what the user called off.
                ensureActive()
                val status = PendingIntent.getBroadcast(
                    context, id, Intent(INSTALL_STATUS).setPackage(context.packageName),
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                session.commit(status.intentSender)
            } catch (e: Throwable) {
                session.abandon()
                throw e
            }
        }
    }

    companion object {
        const val INSTALL_STATUS = "net.broodjeaap.roost.INSTALL_STATUS"
    }
}
