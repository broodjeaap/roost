package net.broodjeaap.roost.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.broodjeaap.roost.data.BlockedException
import net.broodjeaap.roost.data.BodyBlock
import net.broodjeaap.roost.data.Feed
import net.broodjeaap.roost.data.NotLoggedInException
import net.broodjeaap.roost.data.Post
import net.broodjeaap.roost.data.Sort
import net.broodjeaap.roost.data.SubredditMatch
import net.broodjeaap.roost.data.TimeFilter
import java.text.DateFormat
import java.util.Date

/** Reddit's typeahead is asked only from this many characters, after this long without typing. */
private const val MIN_SEARCH_LENGTH = 2
private const val SEARCH_DEBOUNCE_MS = 400L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedScreen(state: AppState) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    // The search field lives on in the closed drawer; while focused it keeps the keyboard up over
    // the feed, where back then navigates instead of closing it.
    LaunchedEffect(drawer.targetValue) {
        if (drawer.targetValue == DrawerValue.Closed) focus.clearFocus()
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            SubredditDrawer(state) { feed ->
                scope.launch { drawer.close() }
                state.openFeed(feed)
            }
        },
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawer.open() } }) {
                            Icon(Icons.Filled.Menu, contentDescription = "Subreddits")
                        }
                    },
                    title = {
                        Column {
                            Text(state.feed.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (state.sort.timed) "${state.sort.label} · ${state.time.label}" else state.sort.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        SortMenu(state)
                        OverflowMenu(state)
                    },
                )
            },
        ) { padding ->
            // Not refreshing as far as the indicator goes: a refresh empties the list, and the
            // spinner below takes over.
            PullToRefreshBox(
                isRefreshing = false,
                onRefresh = state::refresh,
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize(),
            ) {
                val error = state.feedError
                when {
                    state.posts.isEmpty() && error != null -> ErrorPanel(error, state, state::retryFeed)
                    state.posts.isEmpty() && state.feedLoading ->
                        CircularProgressIndicator(Modifier.align(Alignment.Center))
                    else -> LazyColumn(state = state.feedListState, modifier = Modifier.fillMaxSize()) {
                        items(state.posts, key = { it.id }) { post ->
                            PostCard(post, state)
                        }
                        item(key = "footer") { FeedFooter(state) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PostCard(post: Post, state: AppState) {
    val open = { state.openThread(post.permalink, post) }
    // Text only in the preview, quoted text included; embedded images and GIFs show in the thread.
    val preview = post.body.texts().joinToString("") { it.html }
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = open)
            .padding(top = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PostMeta(post, Modifier.padding(horizontal = 12.dp))
        Text(post.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 12.dp))
        PostTags(post, Modifier.padding(horizontal = 12.dp))
        PostMedia(post, state, inFeed = true, onOpen = open)
        if (preview.isNotEmpty()) {
            Text(
                rememberHtml(preview, state::openUrl),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
        PostActions(post, state, onOpenComments = open)
    }
    HorizontalDivider(thickness = 6.dp, color = MaterialTheme.colorScheme.surfaceVariant)
}

private fun List<BodyBlock>.texts(): List<BodyBlock.Text> = flatMap { block ->
    when (block) {
        is BodyBlock.Text -> listOf(block)
        is BodyBlock.Quote -> block.blocks.texts()
        is BodyBlock.Embed -> emptyList()
    }
}

/** Reaching this item is what loads the next page; nothing is fetched ahead of scrolling. */
@Composable
private fun FeedFooter(state: AppState) {
    val error = state.feedError
    Box(
        Modifier
            .fillMaxWidth()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            error != null -> ErrorPanel(error, state, state::retryFeed)
            state.feedLoading -> CircularProgressIndicator()
            state.hasMore -> LaunchedEffect(state.posts.size) { state.loadNext() }
            else -> Text(
                // Empty feeds include user profiles whose owner hides their posts.
                if (state.posts.isEmpty()) "No posts" else "End of the list",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SortMenu(state: AppState) {
    // The front page only has Best on Reddit's mobile site; nothing to choose there.
    if (Sort.available(state.feed).size < 2) return
    var open by remember { mutableStateOf(false) }
    var timedSort by remember { mutableStateOf<Sort?>(null) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.AutoMirrored.Filled.List, contentDescription = "Sort") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Sort.available(state.feed).forEach { sort ->
                DropdownMenuItem(
                    text = { Text(sort.label) },
                    onClick = {
                        open = false
                        if (sort.timed) timedSort = sort else state.setSort(sort)
                    },
                )
            }
        }
        DropdownMenu(expanded = timedSort != null, onDismissRequest = { timedSort = null }) {
            TimeFilter.entries.forEach { time ->
                DropdownMenuItem(
                    text = { Text(time.label) },
                    onClick = {
                        timedSort?.let { state.setSort(it, time) }
                        timedSort = null
                    },
                )
            }
        }
    }
}

@Composable
private fun OverflowMenu(state: AppState) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Refresh") }, onClick = { open = false; state.refresh() })
            DropdownMenuItem(text = { Text("Show page") }, onClick = { open = false; state.overlay = Overlay.PAGE })
            DropdownMenuItem(text = { Text("Log in") }, onClick = { open = false; state.overlay = Overlay.LOGIN })
        }
    }
}

@Composable
private fun SubredditDrawer(state: AppState, onSelect: (Feed) -> Unit) {
    val subscriptions by state.subscriptions.collectAsState()
    var input by remember { mutableStateOf("") }
    val query = input.trim().removePrefix("/").removePrefix("r/").trim('/')
    var matches by remember { mutableStateOf<List<SubredditMatch>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    LaunchedEffect(query) {
        matches = emptyList()
        searching = query.length >= MIN_SEARCH_LENGTH
        if (!searching) return@LaunchedEffect
        // Wait for a pause in typing; Reddit's own search box asks on every keystroke.
        delay(SEARCH_DEBOUNCE_MS)
        matches = try {
            state.searchSubreddits(query)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        searching = false
    }
    val select = { feed: Feed ->
        input = ""
        onSelect(feed)
    }
    // Favorites, then the other subscriptions, each limited to names containing the text, those
    // starting with it first (sortedBy is stable, so each group stays alphabetical); then Reddit's
    // suggestions that are in neither.
    fun matching(names: List<String>) = names.filter { it.contains(query, ignoreCase = true) }
        .sortedBy { !it.startsWith(query, ignoreCase = true) }
    val favoriteNames = state.favorites.mapTo(HashSet()) { it.lowercase() }
    val favorites = matching(state.favorites.sortedWith(String.CASE_INSENSITIVE_ORDER))
    val subscribed = matching(subscriptions.filter { it.lowercase() !in favoriteNames })
    val listedNames = favoriteNames + subscriptions.map { it.lowercase() }
    val others = matches.filter { it.name.lowercase() !in listedNames }

    ModalDrawerSheet {
        LazyColumn(contentPadding = PaddingValues(vertical = 12.dp)) {
            item {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        label = { Text("Go to subreddit") },
                        trailingIcon = {
                            if (input.isNotEmpty()) {
                                IconButton(onClick = { input = "" }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Clear search")
                                }
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = { if (query.isNotEmpty()) select(Feed.Subreddit(query)) }) { Text("Go") }
                }
            }
            if (query.isEmpty()) {
                item { DrawerItem("Front page", state.feed == Feed.Front) { select(Feed.Front) } }
                // No r/all: the mobile site sends it to the front page (see design.md).
                item {
                    val popular = Feed.Subreddit("popular")
                    DrawerItem(popular.title, state.feed == popular) { select(popular) }
                }
                item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            }
            if (favorites.isNotEmpty()) {
                item(key = "favorites") { DrawerHeader("Favorites") }
                items(favorites, key = { "fav-$it" }) { name -> SubredditItem(name, state, onSelect = select) }
            }
            if (subscribed.isNotEmpty()) {
                item(key = "subscriptions") { DrawerHeader("Subscriptions") }
                items(subscribed, key = { "sub-$it" }) { name -> SubredditItem(name, state, onSelect = select) }
            }
            if (query.length >= MIN_SEARCH_LENGTH) {
                item(key = "others") { DrawerHeader("Other subreddits") }
                when {
                    others.isNotEmpty() -> items(others, key = { "match-${it.name}" }) { match ->
                        SubredditItem(match.name, state, match.detail, onSelect = select)
                    }
                    searching -> item(key = "searching") { DrawerNote("Searching…") }
                    else -> item(key = "none") { DrawerNote("No other matches") }
                }
            }
        }
    }
}

/** A subreddit in the drawer, with a heart that pins it to the favorites at the top. */
@Composable
private fun SubredditItem(name: String, state: AppState, detail: String? = null, onSelect: (Feed) -> Unit) {
    val feed = Feed.Subreddit(name)
    val favorite = state.isFavorite(name)
    DrawerItem(
        "r/$name",
        state.feed == feed,
        detail,
        badge = {
            IconButton(onClick = { state.toggleFavorite(name) }) {
                Icon(
                    if (favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    contentDescription = if (favorite) "Remove r/$name from favorites" else "Add r/$name to favorites",
                    tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    ) { onSelect(feed) }
}

@Composable
private fun DrawerHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(horizontal = 28.dp, vertical = 8.dp),
    )
}

@Composable
private fun DrawerNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 28.dp, vertical = 12.dp),
    )
}

@Composable
private fun DrawerItem(
    label: String,
    selected: Boolean,
    detail: String? = null,
    badge: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    NavigationDrawerItem(
        label = {
            Column {
                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                detail?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        selected = selected,
        onClick = onClick,
        badge = badge,
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .height(if (detail == null) 48.dp else 56.dp),
    )
}

/** Explains a failed load and offers what can be done about it; blocks are shown, never retried automatically. */
@Composable
fun ErrorPanel(error: Throwable, state: AppState, onRetry: () -> Unit) {
    val message = when (error) {
        is NotLoggedInException -> "Not logged in."
        is BlockedException -> {
            val until = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(error.retryAtMillis))
            "Reddit served a block page (${error.reason}). Nothing is loaded before $until."
        }
        else -> error.message ?: error.toString()
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(message, textAlign = TextAlign.Center)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (error is NotLoggedInException) {
                Button(onClick = { state.overlay = Overlay.LOGIN }) { Text("Log in") }
            } else {
                OutlinedButton(onClick = { state.overlay = Overlay.PAGE }) { Text("Show page") }
                Button(onClick = onRetry) { Text("Retry") }
            }
        }
    }
}
