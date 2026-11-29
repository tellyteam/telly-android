package io.github.tellyteam.telly.ui.catalog

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tellyteam.telly.data.CategoryNews
import io.github.tellyteam.telly.data.store.CategoryPrefs
import io.github.tellyteam.telly.data.store.CategorySeen
import io.github.tellyteam.telly.ui.DeviceKind
import io.github.tellyteam.telly.ui.Load
import io.github.tellyteam.telly.ui.components.CategoryBadge
import io.github.tellyteam.telly.ui.components.CategoryRailHeading
import io.github.tellyteam.telly.ui.components.CategoryRailItem
import io.github.tellyteam.telly.ui.components.LocalFocusMemory
import io.github.tellyteam.telly.ui.components.LocalWatched
import io.github.tellyteam.telly.ui.components.MediaRow
import io.github.tellyteam.telly.ui.components.PageInset
import io.github.tellyteam.telly.ui.components.PosterCard
import io.github.tellyteam.telly.ui.components.SeeAllCard
import io.github.tellyteam.telly.ui.theme.Telly
import io.github.tellyteam.telly.ui.theme.TvTextField
import io.github.tellyteam.telly.ui.theme.focusRing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How a catalogue item (a film or a series) is shown and opened. */
class PosterSpec<T>(
    val key: (T) -> String,
    val title: (T) -> String,
    val image: (T) -> String?,
    val favouriteKey: (T) -> String,
    val progress: (T) -> Float? = { null },
    /** When the provider added (or for a series, last changed) it, epoch seconds; 0 if unknown. */
    val added: (T) -> Long = { 0L },
)

private const val ROW_LIMIT = 30
private const val RECENT_LIMIT = 120

/** The fixed entries at the top of the category rail; categories are `c:<name>`. Saved as the page's last entry. */
private const val OVERVIEW = "overview"
private const val MY_LIST = "mylist"
private const val RECENT = "recent"
private val FIXED = setOf(OVERVIEW, MY_LIST, RECENT)
private fun cat(name: String) = "c:$name"
private fun nameOf(entry: String) = entry.takeIf { it.startsWith("c:") }?.removePrefix("c:")

private enum class Sort(val label: String) { PROVIDER("Provider order"), NEWEST("Newest"), AZ("A–Z") }

/**
 * The Series or Films page. On a TV: a category rail beside the posters (Overview, My List,
 * Recently added, pinned categories, then the rest), with what's new since the user last looked.
 * On a phone: search, then a row per category ending in "See all".
 *
 * [groups] are every category in the provider's order; the page arranges them with [prefs].
 */
@Composable
fun <T> CatalogScreen(
    title: String,
    /** "films" or "series", for counts. */
    noun: String,
    groups: Load<List<Pair<String, List<T>>>>,
    prefs: CategoryPrefs,
    seen: CategorySeen,
    spec: PosterSpec<T>,
    favourites: List<String>,
    updating: Boolean,
    onOpen: (T) -> Unit,
    onToggleFavourite: (String) -> Unit,
    onTogglePinned: (String) -> Unit,
    onSeen: ((CategorySeen) -> CategorySeen) -> Unit,
    onRetry: () -> Unit,
) {
    when (groups) {
        Load.Idle, Load.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        is Load.Failed -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(groups.message, color = Telly.Muted)
            Button(onClick = onRetry, modifier = Modifier.padding(top = 12.dp).focusRing()) { Text("Retry") }
        }
        is Load.Done ->
            if (DeviceKind.isTouch(LocalContext.current)) {
                val arranged = remember(groups.value, prefs) { prefs.arrange(groups.value) { it.first } }
                PhoneCatalog(title, arranged, spec, favourites, updating, onOpen, onToggleFavourite)
            } else {
                CategoryBrowser(title, noun, groups.value, prefs, seen, spec, favourites, updating, onOpen, onToggleFavourite, onTogglePinned, onSeen)
            }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun <T> CategoryBrowser(
    title: String,
    noun: String,
    all: List<Pair<String, List<T>>>,
    prefs: CategoryPrefs,
    seen: CategorySeen,
    spec: PosterSpec<T>,
    favourites: List<String>,
    updating: Boolean,
    onOpen: (T) -> Unit,
    onToggleFavourite: (String) -> Unit,
    onTogglePinned: (String) -> Unit,
    onSeen: ((CategorySeen) -> CategorySeen) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusMemory = LocalFocusMemory.current
    var query by rememberSaveable(title) { mutableStateOf("") }
    val favouriteSet = remember(favourites) { favourites.toSet() }

    // The rail keeps the order it opened with: pinning moves a category next time, not under the remote.
    val openedPinned = remember(title) { prefs.pinned }
    val shown = remember(all, openedPinned, prefs.hidden) { CategoryPrefs(openedPinned, prefs.hidden).arrange(all) { it.first } }
    val pinnedShown = remember(shown, openedPinned) { shown.filter { it.first in openedPinned } }
    val restShown = remember(shown, openedPinned) { shown.filter { it.first !in openedPinned } }
    val byName = remember(shown) { shown.toMap() }

    // My List for this page, most recently added first (from every category, hidden ones too).
    val myList by produceState(emptyList<T>(), all, favourites) {
        value = withContext(Dispatchers.Default) {
            val byKey = all.asSequence().flatMap { it.second }.associateBy(spec.favouriteKey)
            favourites.asReversed().mapNotNull { byKey[it] }
        }
    }
    val recent by produceState(emptyList<T>(), shown) {
        value = withContext(Dispatchers.Default) { CategoryNews.recent(shown.asSequence().flatMap { it.second }, spec.added, spec.key, RECENT_LIMIT) }
    }
    // What's new in each category (and across them), worked out off the main thread.
    val badges by produceState(emptyMap<String, CategoryBadge>(), shown, seen) {
        value = withContext(Dispatchers.Default) {
            val perCategory = shown.associate { (name, items) ->
                val before = seen.seen[name]
                val new = CategoryNews.count(items, spec.added, before)
                cat(name) to when {
                    before == CategoryNews.APPEARED -> CategoryBadge.Appeared
                    new > 0 -> CategoryBadge.New(new)
                    else -> CategoryBadge.Count(items.size)
                }
            }
            val recentNew = if (seen.recent > 0) {
                shown.asSequence().flatMap { it.second }.filter { spec.added(it) > seen.recent }.distinctBy(spec.key).count()
            } else 0
            perCategory + listOfNotNull(if (recentNew > 0) RECENT to CategoryBadge.New(recentNew) else null)
        }
    }

    val entries = remember(pinnedShown, restShown) {
        listOf(OVERVIEW, MY_LIST, RECENT) + pinnedShown.map { cat(it.first) } + restShown.map { cat(it.first) }
    }
    fun valid(entry: String?) = entry != null && (entry in FIXED || nameOf(entry) in byName)
    // Opens where the user left off; the first time, on Overview (today's rows).
    var selected by rememberSaveable(title) { mutableStateOf(seen.last.takeIf(::valid) ?: OVERVIEW) }
    if (!valid(selected)) selected = OVERVIEW
    var focused by remember { mutableStateOf<String?>(null) }
    // Set when See all on Overview opened a category, so Back returns to the card pressed.
    var fromOverview by remember { mutableStateOf<FocusRequester?>(null) }

    val railFocus = remember { HashMap<String, FocusRequester>() }
    fun railRequester(entry: String) = railFocus.getOrPut(entry) { FocusRequester() }
    val paneFocus = remember { FocusRequester() }
    val railState = rememberLazyListState()
    var paneHasFocus by remember { mutableStateOf(false) }

    // What the pane compares against: "seen" as it was when this entry was opened, so NEW tags
    // don't vanish while the user is looking.
    val openedWith = remember(selected) { seen }

    fun looked(entry: String) {
        if (entry == RECENT) {
            onSeen { it.copy(recent = CategoryNews.looked(recent, spec.added, it.recent)) }
            return
        }
        val name = nameOf(entry) ?: return
        val items = byName[name] ?: return
        onSeen { it.copy(seen = it.seen + (name to CategoryNews.looked(items, spec.added, it.seen[name]))) }
    }

    fun focusPane() {
        scope.launch {
            repeat(2) { withFrameNanos { } }
            runCatching { paneFocus.requestFocus() }
        }
    }

    fun open(entry: String) {
        query = ""
        if (entry != selected) fromOverview = null
        selected = entry
        focusPane()
    }

    fun togglePin(name: String) {
        val was = name in prefs.pinned
        onTogglePinned(name)
        val text = if (was) "$name unpinned" else "$name pinned. It moves to the top next time you open $title."
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    fun openTitle(item: T) {
        looked(selected)
        onOpen(item)
    }

    // The posters follow the rail after a short pause, so holding ▼ doesn't draw every category on the way.
    LaunchedEffect(focused) {
        val entry = focused ?: return@LaunchedEffect
        if (entry == selected || query.isNotBlank()) return@LaunchedEffect
        delay(300)
        fromOverview = null
        selected = entry
    }
    // Looking means three seconds on screen (or opening a title from it); remembered as the last entry.
    LaunchedEffect(selected) {
        onSeen { it.copy(last = selected) }
        delay(3000)
        looked(selected)
    }
    // Focus starts on the rail, on the entry the page opened on.
    LaunchedEffect(Unit) {
        val index = railIndex(selected, entries, pinnedShown.size)
        railState.scrollToItem((index - 4).coerceAtLeast(0))
        repeat(2) { withFrameNanos { } }
        runCatching { railRequester(selected).requestFocus() }
    }
    BackHandler(enabled = paneHasFocus) {
        val card = fromOverview
        if (card != null && selected != OVERVIEW) {
            fromOverview = null
            selected = OVERVIEW
            scope.launch {
                repeat(2) { withFrameNanos { } }
                runCatching { card.requestFocus() }
            }
        } else {
            runCatching { railRequester(selected).requestFocus() }
        }
    }

    Row(Modifier.fillMaxSize()) {
        // The category rail, with the page's title and search above it, as on Live TV.
        Column(Modifier.width(236.dp).fillMaxHeight().padding(start = 24.dp, top = 22.dp, end = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = Telly.Text)
                Spacer(Modifier.weight(1f))
                if (updating) Text("Updating…", fontSize = 11.sp, color = Telly.Muted)
            }
            TvTextField(
                label = "🎤 Search ${title.lowercase()}",
                value = query,
                placeholder = "OK to type or speak",
                modifier = Modifier.padding(top = 12.dp, bottom = 10.dp).fillMaxWidth(),
                onChange = { query = it },
            )
            LazyColumn(state = railState, verticalArrangement = Arrangement.spacedBy(2.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                @Composable
                fun Entry(entry: String, name: String, badge: CategoryBadge?) {
                    val category = nameOf(entry)
                    CategoryRailItem(
                        name = name,
                        badge = badge,
                        selected = query.isBlank() && entry == selected,
                        onFocus = { focused = entry },
                        onClick = { open(entry) },
                        pinned = category != null && category in prefs.pinned,
                        onPin = category?.let { { togglePin(it) } },
                        focusRequester = railRequester(entry),
                        // ▶ goes straight to this entry's posters, even inside the pause.
                        modifier = Modifier.onPreviewKeyEvent {
                            if (it.key == Key.DirectionRight && it.type == KeyEventType.KeyDown) {
                                open(entry)
                                true
                            } else {
                                false
                            }
                        },
                    )
                }
                item(key = OVERVIEW) { Entry(OVERVIEW, "Overview", null) }
                item(key = MY_LIST) { Entry(MY_LIST, "My List", CategoryBadge.Count(myList.size)) }
                item(key = RECENT) { Entry(RECENT, "Recently added", badges[RECENT]) }
                if (pinnedShown.isNotEmpty()) {
                    item(key = "h:pinned") { CategoryRailHeading("Pinned") }
                    items(pinnedShown, key = { cat(it.first) }) { (name, items) -> Entry(cat(name), name, badges[cat(name)] ?: CategoryBadge.Count(items.size)) }
                }
                item(key = "h:all") { CategoryRailHeading("All categories") }
                items(restShown, key = { cat(it.first) }) { (name, items) -> Entry(cat(name), name, badges[cat(name)] ?: CategoryBadge.Count(items.size)) }
            }
        }

        // The posters. ◀ from the first column returns to the selected category, not whichever row is level.
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .onFocusChanged { paneHasFocus = it.hasFocus }
                .focusProperties {
                    exit = { direction ->
                        val onScreen = railState.layoutInfo.visibleItemsInfo.any { it.key == selected }
                        if (direction == FocusDirection.Left && onScreen && query.isBlank()) railRequester(selected) else FocusRequester.Default
                    }
                }
                .focusGroup(),
        ) {
            val category = nameOf(selected)
            when {
                query.isNotBlank() -> {
                    val q = query.trim()
                    val results by produceState(emptyList<T>(), q, shown) {
                        delay(120)
                        value = withContext(Dispatchers.Default) {
                            shown.asSequence().flatMap { it.second }.distinctBy(spec.key).filter { spec.title(it).contains(q, ignoreCase = true) }.take(200).toList()
                        }
                    }
                    PosterPane(
                        "Search", if (results.isEmpty()) "No matches for “$q”" else "${results.size} matches",
                        results.map { Cell.Poster(it, false) }, spec, favouriteSet, ::openTitle, onToggleFavourite, paneFocus, gridKey = "search",
                    )
                }
                selected == OVERVIEW -> Rows(
                    shown, spec, favourites, favouriteSet, ::openTitle, onToggleFavourite, paneFocus,
                    label = { name -> (badges[cat(name)] as? CategoryBadge.New)?.let { "$name · ${it.n} new" } ?: name },
                    isNew = { name, item -> CategoryNews.isNew(spec.added(item), openedWith.seen[name]) },
                ) { name ->
                    // See all opens the category beside the rail; Back returns to this card.
                    fromOverview = focusMemory.last
                    selected = cat(name)
                    focusPane()
                }
                selected == MY_LIST -> PosterPane(
                    "My List", if (myList.isEmpty()) "Nothing yet: hold OK or press ☰ Menu on a poster to add it" else "${myList.size} $noun",
                    myList.map { Cell.Poster(it, false) }, spec, favouriteSet, ::openTitle, onToggleFavourite, paneFocus, gridKey = MY_LIST,
                )
                selected == RECENT -> {
                    val before = openedWith.recent
                    val cells = remember(recent, before) {
                        val new = if (before > 0) recent.filter { spec.added(it) > before } else emptyList()
                        val newKeys = new.mapTo(HashSet(), spec.key)
                        banded(new, recent.filter { spec.key(it) !in newKeys }, "Earlier")
                    }
                    PosterPane(
                        "Recently added", newestMeta(recent.size, noun, cells.newCount()),
                        cells, spec, favouriteSet, ::openTitle, onToggleFavourite, paneFocus, gridKey = RECENT,
                    )
                }
                category != null -> {
                    val items = byName[category].orEmpty()
                    var sort by rememberSaveable(selected) { mutableStateOf(Sort.PROVIDER) }
                    val before = openedWith.seen[category]
                    val cells = remember(items, before, sort) {
                        val new = items.filter { CategoryNews.isNew(spec.added(it), before) }.sortedByDescending(spec.added)
                        val newKeys = new.mapTo(HashSet(), spec.key)
                        val rest = items.filter { spec.key(it) !in newKeys }.let { list ->
                            when (sort) {
                                Sort.PROVIDER -> list
                                Sort.NEWEST -> list.sortedByDescending(spec.added)
                                Sort.AZ -> list.sortedBy { spec.title(it).lowercase() }
                            }
                        }
                        banded(new, rest, "All of $category")
                    }
                    val dated = remember(items) { items.any { spec.added(it) > 0 } }
                    PosterPane(
                        category, newestMeta(items.size, noun, cells.newCount()),
                        cells, spec, favouriteSet, ::openTitle, onToggleFavourite, paneFocus, gridKey = selected,
                    ) {
                        Chip(if (category in prefs.pinned) "Pinned ✓" else "Pin", category in prefs.pinned) { togglePin(category) }
                        Spacer(Modifier.width(10.dp))
                        Sort.entries.filter { it != Sort.NEWEST || dated }.forEach { s -> Chip(s.label, sort == s) { sort = s } }
                    }
                }
            }
        }
    }
}

/** Where [entry] sits in the rail's list (headings included), for scrolling it into view. */
private fun railIndex(entry: String, entries: List<String>, pinnedCount: Int): Int {
    val i = entries.indexOf(entry).coerceAtLeast(0)
    return when {
        i < FIXED.size -> i
        i < FIXED.size + pinnedCount -> i + 1
        else -> i + 1 + if (pinnedCount > 0) 1 else 0
    }
}

private fun newestMeta(total: Int, noun: String, new: Int): String {
    val what = if (noun == "series") "new or updated" else "new"
    return if (new > 0) "$total $noun · $new $what since you looked" else "$total $noun"
}

private sealed interface Cell {
    data class Heading(val text: String, val accent: Boolean) : Cell
    data class Poster<T>(val item: T, val isNew: Boolean) : Cell
}

private fun List<Cell>.newCount() = count { it is Cell.Poster<*> && it.isNew }

/** New titles under their own heading first, then the rest; no headings when nothing's new. */
private fun <T> banded(new: List<T>, rest: List<T>, restHeading: String): List<Cell> =
    if (new.isEmpty()) {
        rest.map { Cell.Poster(it, false) }
    } else {
        listOf<Cell>(Cell.Heading("New since you looked · ${new.size}", true)) + new.map { Cell.Poster(it, true) } +
            (if (rest.isEmpty()) emptyList() else listOf<Cell>(Cell.Heading(restHeading, false)) + rest.map { Cell.Poster(it, false) })
    }

@Composable
private fun <T> PosterPane(
    heading: String,
    meta: String,
    cells: List<Cell>,
    spec: PosterSpec<T>,
    favouriteSet: Set<String>,
    onOpen: (T) -> Unit,
    onToggleFavourite: (String) -> Unit,
    focus: FocusRequester,
    gridKey: String,
    chips: (@Composable RowScope.() -> Unit)? = null,
) {
    Column(Modifier.fillMaxSize().padding(top = 22.dp)) {
        Row(Modifier.padding(start = 8.dp, end = 40.dp).height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            if (heading.isNotEmpty()) Text(heading, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Telly.Text, maxLines = 1, modifier = Modifier.padding(end = 12.dp))
            Text(meta, fontSize = 13.sp, color = Telly.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 16.dp))
            if (chips != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), content = chips)
        }
        // A fresh grid (scrolled to the top) for each entry.
        key(gridKey) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(122.dp),
                contentPadding = PaddingValues(start = 8.dp, end = 40.dp, top = 8.dp, bottom = 40.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                // Asked for focus, the grid gives it to its first poster.
                modifier = Modifier.fillMaxSize().focusRequester(focus).focusGroup(),
            ) {
                items(
                    cells,
                    key = { c ->
                        @Suppress("UNCHECKED_CAST")
                        if (c is Cell.Poster<*>) "p:" + spec.key(c.item as T) else "h:" + (c as Cell.Heading).text
                    },
                    span = { c -> GridItemSpan(if (c is Cell.Heading) maxLineSpan else 1) },
                ) { c ->
                    when (c) {
                        is Cell.Heading -> Text(
                            c.text.uppercase(),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            color = if (c.accent) Telly.Accent else Telly.Faint,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        is Cell.Poster<*> -> {
                            @Suppress("UNCHECKED_CAST")
                            poster(c.item as T, spec, favouriteSet, onOpen, onToggleFavourite, isNew = c.isNew)
                        }
                    }
                }
            }
        }
    }
}

/** A small focusable choice above the posters: Pin, and the sort order. */
@Composable
private fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Text(
        label,
        fontSize = 12.sp,
        color = when {
            focused -> Color(0xFF111722)
            on -> Color.White
            else -> Telly.Muted
        },
        modifier = Modifier
            .onFocusChanged { focused = it.isFocused }
            .clip(Telly.SmallShape)
            .background(
                when {
                    focused -> Color.White
                    on -> Telly.AccentSoft
                    else -> Color.White.copy(alpha = 0.06f)
                },
            )
            .border(1.dp, if (on && !focused) Telly.Accent.copy(alpha = 0.35f) else Color.Transparent, Telly.SmallShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
    )
}

/** The phone's page: search at the top, then My List, then one row per category ending in "See all". */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun <T> PhoneCatalog(
    title: String,
    loaded: List<Pair<String, List<T>>>,
    spec: PosterSpec<T>,
    favourites: List<String>,
    updating: Boolean,
    onOpen: (T) -> Unit,
    onToggleFavourite: (String) -> Unit,
) {
    var query by rememberSaveable(title) { mutableStateOf("") }
    var seeAll by rememberSaveable(title) { mutableStateOf<String?>(null) }
    BackHandler(enabled = seeAll != null) { seeAll = null }
    val favouriteSet = remember(favourites) { favourites.toSet() }
    val gridFocus = remember { FocusRequester() }
    val rowsFocus = remember { FocusRequester() }

    Column(Modifier.fillMaxSize().padding(top = 22.dp)) {
        Row(Modifier.padding(start = PageInset, end = 40.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(seeAll?.let { "$title · $it" } ?: title, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = Telly.Text, maxLines = 1)
            Spacer(Modifier.weight(1f))
            if (updating) Text("Updating…", fontSize = 12.sp, color = Telly.Muted)
            TvTextField(label = "🎤 Search ${title.lowercase()}", value = query, placeholder = "Tap to type", modifier = Modifier.width(280.dp), onChange = { query = it })
        }
        Box(Modifier.fillMaxSize()) {
            val covered = query.isNotBlank() || seeAll != null
            Box(
                Modifier
                    .fillMaxSize()
                    .drawWithContent { if (!covered) drawContent() }
                    .focusProperties { enter = { if (covered) FocusRequester.Cancel else FocusRequester.Default } }
                    .focusGroup(),
            ) {
                Rows(loaded, spec, favourites, favouriteSet, onOpen, onToggleFavourite, rowsFocus) { seeAll = it }
            }
            when {
                query.isNotBlank() -> {
                    val q = query.trim()
                    val results by produceState(emptyList<T>(), q, loaded) {
                        delay(120)
                        value = withContext(Dispatchers.Default) {
                            loaded.asSequence().flatMap { it.second }.distinctBy(spec.key).filter { spec.title(it).contains(q, ignoreCase = true) }.take(200).toList()
                        }
                    }
                    PosterPane("", if (results.isEmpty()) "No matches for “$q”" else "${results.size} matches", results.map { Cell.Poster(it, false) }, spec, favouriteSet, onOpen, onToggleFavourite, gridFocus, "search")
                }
                seeAll != null -> {
                    val items = loaded.firstOrNull { it.first == seeAll }?.second.orEmpty()
                    PosterPane("", "${items.size} titles", items.map { Cell.Poster(it, false) }, spec, favouriteSet, onOpen, onToggleFavourite, gridFocus, "all:$seeAll")
                }
            }
        }
    }
}

/**
 * My List, then one row per category ending in "See all": the phone's page, and Overview on a TV.
 * [label] and [isNew] add what's new since the user last looked.
 */
@Composable
private fun <T> Rows(
    groups: List<Pair<String, List<T>>>,
    spec: PosterSpec<T>,
    favourites: List<String>,
    favouriteSet: Set<String>,
    onOpen: (T) -> Unit,
    onToggleFavourite: (String) -> Unit,
    focus: FocusRequester,
    label: (String) -> String = { it },
    isNew: (String, T) -> Boolean = { _, _ -> false },
    onSeeAll: (String) -> Unit,
) {
    // My List for this page, most recently added first; worked out off the main thread.
    val myList by produceState(emptyList<T>(), groups, favourites) {
        value = withContext(Dispatchers.Default) {
            val byKey = groups.asSequence().flatMap { it.second }.associateBy(spec.favouriteKey)
            favourites.asReversed().mapNotNull { byKey[it] }
        }
    }
    LazyColumn(
        Modifier.fillMaxSize().focusRequester(focus).focusGroup(),
        contentPadding = PaddingValues(top = 14.dp, bottom = 40.dp),
    ) {
        if (myList.isNotEmpty()) {
            item(key = "mylist") {
                MediaRow("My List") {
                    items(myList, key = spec.key) { poster(it, spec, favouriteSet, onOpen, onToggleFavourite) }
                }
            }
        }
        items(groups, key = { it.first }) { (name, items) ->
            MediaRow(label(name)) {
                items(items.take(ROW_LIMIT), key = spec.key) { poster(it, spec, favouriteSet, onOpen, onToggleFavourite, isNew = isNew(name, it)) }
                if (items.size > ROW_LIMIT) item(key = "seeall") { SeeAllCard(items.size) { onSeeAll(name) } }
            }
        }
    }
}

@Composable
private fun <T> poster(item: T, spec: PosterSpec<T>, favouriteSet: Set<String>, onOpen: (T) -> Unit, onToggleFavourite: (String) -> Unit, isNew: Boolean = false) {
    val favKey = spec.favouriteKey(item)
    PosterCard(
        title = spec.title(item),
        imageUrl = spec.image(item),
        onClick = { onOpen(item) },
        onFavourite = { onToggleFavourite(favKey) },
        favourite = favKey in favouriteSet,
        progress = spec.progress(item),
        watched = favKey in LocalWatched.current,
        isNew = isNew,
    )
}
