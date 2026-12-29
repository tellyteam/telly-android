package io.github.tellyteam.telly.ui.live

import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Icon
import io.github.tellyteam.telly.R
import android.widget.Toast
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import io.github.tellyteam.telly.data.store.CategoryPrefs
import io.github.tellyteam.telly.data.store.LastWatchedStore
import io.github.tellyteam.telly.ui.components.CategoryBadge
import io.github.tellyteam.telly.ui.components.CategoryRailHeading
import io.github.tellyteam.telly.ui.components.CategoryRailItem

import androidx.media3.exoplayer.ExoPlayer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import io.github.tellyteam.telly.data.Channel
import io.github.tellyteam.telly.data.ChannelGroup
import io.github.tellyteam.telly.data.Provider
import io.github.tellyteam.telly.data.store.FavouritesStore
import io.github.tellyteam.telly.ui.DeviceKind
import io.github.tellyteam.telly.ui.components.mediaClick
import io.github.tellyteam.telly.ui.theme.Telly
import io.github.tellyteam.telly.ui.theme.TvTextField

/** The group's key, kept apart from any category a provider calls "Favourites"; [FAVOURITES_LABEL] is what shows. */
private const val FAVOURITES = "★ Favourites"
private const val FAVOURITES_LABEL = "Favourites"
private const val ALL = "All channels"

/**
 * Live TV as a dense list (agreed in the mockup): categories, then channels, then a preview of
 * the focused channel. Built for fast channel-surfing: only the preview redraws as focus moves.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LiveScreen(
    provider: Provider,
    /** Every category, in the provider's order (favourites from hidden categories still show). */
    allLive: List<ChannelGroup>,
    /** How the user arranged Live TV's categories: pinned first, hidden left out. */
    prefs: CategoryPrefs,
    favourites: List<String>,
    updating: Boolean,
    onPlay: (List<Channel>, Int) -> Unit,
    onToggleFavourite: (String) -> Unit,
    onTogglePinned: (String) -> Unit = {},
    /** The channel watched last, which the page opens on. */
    lastChannel: LastWatchedStore.Item? = null,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var selectedName by rememberSaveable { mutableStateOf<String?>(null) }
    val favouriteSet = remember(favourites) { favourites.toSet() }
    val searchFocus = remember { FocusRequester() }
    val context = LocalContext.current

    // The list keeps the order it opened with: pinning moves a category next time, not under the remote.
    val openedPinned = remember { prefs.pinned }
    val live = remember(allLive, openedPinned, prefs.hidden) { CategoryPrefs(openedPinned, prefs.hidden).arrange(allLive) { it.name } }
    val pinnedCount = remember(live, openedPinned) { live.count { it.name in openedPinned } }

    // Favourites always first, even when empty, newest first (PLAYBACK.md, Lists), then every
    // channel; rebuilt only when either changes.
    val groups = remember(live, allLive, favourites) {
        val byKey = allLive.asSequence().flatMap { it.channels }.associateBy(FavouritesStore::live)
        val favs = favourites.asReversed().mapNotNull { byKey[it] }
        listOf(ChannelGroup(FAVOURITES, favs), ChannelGroup(ALL, live.asSequence().flatMap { it.channels }.distinctBy { it.id }.toList())) + live
    }
    // Opens where the user left off: Favourites when there are some, otherwise the last channel's
    // category, otherwise the first category.
    val selected = groups.firstOrNull { it.name == selectedName }
        ?: groups.first().takeIf { it.channels.isNotEmpty() }
        ?: live.firstOrNull { it.name == lastChannel?.group }
        ?: live.firstOrNull()
        ?: groups[1]
    val categoryFocus = remember { HashMap<String, FocusRequester>() }
    fun categoryRequester(name: String) = categoryFocus.getOrPut(name) { FocusRequester() }
    val categoryList = rememberLazyListState()
    val startFocus = remember { FocusRequester() }
    fun togglePin(name: String) {
        val was = name in prefs.pinned
        onTogglePinned(name)
        val shown = ChannelNames.category(name)
        Toast.makeText(context, if (was) "$shown unpinned" else "$shown pinned. It moves to the top next time you open Live TV.", Toast.LENGTH_SHORT).show()
    }
    val q = query.trim()
    val results by produceState<List<Channel>?>(null, q, live) {
        if (q.isEmpty()) {
            value = null
            return@produceState
        }
        delay(120)
        value = withContext(Dispatchers.Default) {
            live.asSequence().flatMap { it.channels }.distinctBy { it.id }.filter { it.name.contains(q, ignoreCase = true) }.toList()
        }
    }
    val channels = results ?: selected?.channels.orEmpty()
    var preview by remember { mutableStateOf<Channel?>(null) }
    // The live picture only plays while a channel has focus, not while browsing categories.
    var listFocused by remember { mutableStateOf(false) }
    val previewPlayer = rememberPreviewPlayer()

    val shown = preview?.takeIf { it in channels } ?: channels.firstOrNull()
    val touch = DeviceKind.isTouch(LocalContext.current)
    val heading = when {
        results != null && channels.isEmpty() -> "No channels match “$q”"
        results != null -> "${channels.size} channels match “$q”"
        selected?.name == FAVOURITES && channels.isEmpty() ->
            if (touch) "No favourites yet: long-press a channel to add it" else "No favourites yet: hold OK or press ☰ Menu on a channel to add it"
        else -> selected?.let { if (it.name == FAVOURITES) FAVOURITES_LABEL else ChannelNames.category(it.name) }.orEmpty()
    }

    // A phone: search, the categories in a row to swipe through, and the channels below. Tapping
    // a channel plays it; there's no preview beside the list.
    if (DeviceKind.isPhone(LocalContext.current)) {
        Column(Modifier.fillMaxSize().padding(top = 8.dp)) {
            TvTextField(
                label = "Search channels",
                value = query,
                placeholder = "Tap to type",
                modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
                onChange = { query = it },
            )
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(groups, key = { _, g -> g.name }) { _, g ->
                    val on = results == null && g == selected
                    val ink = if (on) Color.White else Telly.Muted
                    Row(
                        Modifier.clip(Telly.ControlShape).background(if (on) Telly.SurfaceHigh else Telly.Surface)
                            .clickable { selectedName = g.name; query = "" }.heightIn(min = 44.dp).padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (g.name == FAVOURITES) Icon(painterResource(R.drawable.ic_star), contentDescription = null, tint = ink, modifier = Modifier.size(14.dp))
                        Text("${if (g.name == FAVOURITES) FAVOURITES_LABEL else ChannelNames.category(g.name)}  ${g.channels.size}", fontSize = 14.sp, color = ink)
                    }
                }
            }
            Text(heading, fontSize = 13.sp, color = Telly.Muted, modifier = Modifier.padding(start = 20.dp, bottom = 6.dp))
            val phoneList = rememberLazyListState()
            LaunchedEffect(selected?.name, q) { phoneList.scrollToItem(0) }
            LazyColumn(state = phoneList, verticalArrangement = Arrangement.spacedBy(2.dp), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 16.dp)) {
                itemsIndexed(channels, key = { _, c -> c.id }) { index, channel ->
                    ChannelRow(
                        modifier = Modifier,
                        number = index + 1,
                        channel = channel,
                        provider = provider,
                        favourite = FavouritesStore.live(channel) in favouriteSet,
                        onFocus = {},
                        onClick = { onPlay(channels, index) },
                        onFavourite = { onToggleFavourite(FavouritesStore.live(channel)) },
                    )
                }
            }
        }
        return
    }

    Row(Modifier.fillMaxSize()) {
        // Categories
        Column(Modifier.width(236.dp).fillMaxHeight().padding(start = 24.dp, top = 22.dp, end = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Live TV", fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = Telly.Text)
                Spacer(Modifier.weight(1f))
                if (updating) Text("Updating…", fontSize = 11.sp, color = Telly.Muted)
            }
            TvTextField(
                label = "Search channels",
                mic = !touch,
                value = query,
                placeholder = if (touch) "Tap to type" else "OK to type or speak",
                modifier = Modifier.padding(top = 12.dp, bottom = 10.dp).fillMaxWidth(),
                focusRequester = searchFocus,
                onChange = { query = it },
            )
            LazyColumn(state = categoryList, verticalArrangement = Arrangement.spacedBy(2.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                itemsIndexed(groups, key = { _, g -> g.name }) { index, g ->
                    val category = g.name.takeIf { index >= 2 }
                    // The same headings as Films and Series: Pinned, then All categories.
                    if (index == 2 && pinnedCount > 0) CategoryRailHeading("Pinned")
                    if (index == 2 + pinnedCount) CategoryRailHeading("All categories")
                    CategoryRailItem(
                        name = if (g.name == FAVOURITES) FAVOURITES_LABEL else if (category == null) g.name else ChannelNames.category(g.name),
                        icon = if (g.name == FAVOURITES) R.drawable.ic_star else null,
                        badge = CategoryBadge.Count(g.channels.size),
                        selected = results == null && g == selected,
                        onFocus = { selectedName = g.name },
                        onClick = {
                            selectedName = g.name
                            query = "" // choosing a category leaves search
                        },
                        pinned = category != null && category in prefs.pinned,
                        onPin = category?.let { { togglePin(it) } },
                        focusRequester = categoryRequester(g.name),
                    )
                }
            }
        }

        // Channels
        val listState = rememberLazyListState()
        // The page opens on the channel watched last when it's in the list shown, else the first.
        val startIndex = remember { channels.indexOfFirst { it.id == lastChannel?.id }.coerceAtLeast(0) }
        var opened by remember { mutableStateOf(false) }
        LaunchedEffect(selected?.name, q) {
            if (opened) listState.scrollToItem(0)
            opened = true
        }
        LaunchedEffect(Unit) {
            listState.scrollToItem((startIndex - 3).coerceAtLeast(0))
            repeat(2) { withFrameNanos { } }
            if (channels.isNotEmpty()) runCatching { startFocus.requestFocus() }
            else selected?.let { g -> runCatching { categoryRequester(g.name).requestFocus() } }
        }
        Column(Modifier.weight(1f).fillMaxHeight().padding(top = 22.dp)) {
            Text(
                heading,
                fontSize = 13.sp,
                color = Telly.Muted,
                modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
            )
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .onFocusChanged { listFocused = it.hasFocus }
                    // ◀ returns to the category shown, not whichever one is level with the channel.
                    .focusProperties {
                        exit = { direction ->
                            val name = selected?.name
                            val onScreen = name != null && categoryList.layoutInfo.visibleItemsInfo.any { it.key == name }
                            if (direction == FocusDirection.Left && onScreen && results == null) categoryRequester(name!!) else FocusRequester.Default
                        }
                    }
                    .focusGroup(),
                verticalArrangement = Arrangement.spacedBy(2.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                itemsIndexed(channels, key = { _, c -> c.id }) { index, channel ->
                    ChannelRow(
                        modifier = if (index == startIndex) Modifier.focusRequester(startFocus) else Modifier,
                        number = index + 1,
                        channel = channel,
                        provider = provider,
                        favourite = FavouritesStore.live(channel) in favouriteSet,
                        onFocus = { preview = channel },
                        onClick = {
                            // Most providers allow one stream at a time: free the preview's first.
                            previewPlayer.stop()
                            onPlay(channels, index)
                        },
                        onFavourite = { onToggleFavourite(FavouritesStore.live(channel)) },
                    )
                }
            }
        }

        // Preview of the focused channel
        Preview(shown, listFocused, previewPlayer, provider, shown?.let { channels.indexOf(it) + 1 } ?: 0, Modifier.width(290.dp).fillMaxHeight().padding(top = 30.dp, end = 34.dp, bottom = 24.dp))
    }
}


@Composable
private fun ChannelRow(
    modifier: Modifier,
    number: Int,
    channel: Channel,
    provider: Provider,
    favourite: Boolean,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    onFavourite: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .height(46.dp)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocus()
            }
            .border(2.dp, if (focused) Telly.Accent else Color.Transparent, Telly.RowShape)
            .clip(Telly.RowShape)
            .background(if (focused) Telly.AccentSoft else Color.Transparent)
            .mediaClick(onClick, onFavourite)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("$number", fontSize = 13.sp, color = Telly.Faint, modifier = Modifier.width(30.dp))
        Box(Modifier.size(58.dp, 33.dp).clip(Telly.SmallShape).background(Telly.LogoTile), contentAlignment = Alignment.Center) {
            if (channel.logoUrl != null) {
                AsyncImage(model = channel.logoUrl, contentDescription = null, modifier = Modifier.fillMaxSize().padding(3.dp))
            }
        }
        // Rows only ask for the guide once they've been on screen briefly, so fast scrolling stays cheap.
        val nowNext = rememberNowNext(channel, provider, settleMs = 350)
        Column(Modifier.weight(1f)) {
            Text(
                ChannelNames.channel(channel.name),
                fontSize = 15.sp,
                color = if (focused) Color.White else Telly.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            nowNext?.now?.let {
                Text("Now: ${it.title}", fontSize = 11.sp, color = Telly.Faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (favourite) Icon(painterResource(R.drawable.ic_star), contentDescription = "In My List", tint = Telly.Accent, modifier = Modifier.size(15.dp))
    }
}

@Composable
private fun Preview(channel: Channel?, live: Boolean, player: ExoPlayer, provider: Provider, number: Int, modifier: Modifier) {
    Column(
        modifier
            .clip(Telly.ControlShape)
            .background(Color.White.copy(alpha = 0.04f))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (channel == null) return@Column
        // 16:9, so the live picture fills it; the logo shows until the picture arrives.
        LivePicture(
            channel = if (live) channel else null,
            player = player,
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(Telly.CardShape).background(Color.Black),
        ) {
            Box(Modifier.fillMaxSize().background(Telly.LogoTile), contentAlignment = Alignment.Center) {
                if (channel.logoUrl != null) {
                    AsyncImage(model = channel.logoUrl, contentDescription = null, modifier = Modifier.fillMaxSize().padding(22.dp))
                } else {
                    Text(ChannelNames.channel(channel.name), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1B2433))
                }
            }
        }
        Text("$number · ${ChannelNames.channel(channel.name)}", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(ChannelNames.category(channel.group), fontSize = 13.sp, color = Telly.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val nowNext = rememberNowNext(channel, provider)
        nowNext?.now?.let { now ->
            Text(
                "Now  ${clock(now.startMs)}–${clock(now.endMs)}",
                fontSize = 11.sp,
                color = Telly.Muted,
                modifier = Modifier.padding(top = 4.dp),
            )
            Text(now.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
            LinearProgressIndicator(
                progress = { now.progress(System.currentTimeMillis()) },
                color = Telly.Accent,
                trackColor = Color.White.copy(alpha = 0.15f),
                drawStopIndicator = {},
                modifier = Modifier.fillMaxWidth().height(3.dp),
            )
            now.description?.let { Text(it, fontSize = 12.sp, lineHeight = 16.sp, color = Telly.Muted, maxLines = 3, overflow = TextOverflow.Ellipsis) }
        }
        nowNext?.next?.let { next ->
            Text("Next  ${clock(next.startMs)}  ${next.title}", fontSize = 12.sp, color = Telly.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.weight(1f))
        Text(if (DeviceKind.isTouch(LocalContext.current)) "Tap to watch  ·  long-press to add to My List" else "OK to watch  ·  ☰ to add to My List", fontSize = 12.sp, color = Telly.Muted)
        if (nowNext == null) Text("Looking up the programme guide…", fontSize = 11.sp, color = Telly.Faint)
    }
}
