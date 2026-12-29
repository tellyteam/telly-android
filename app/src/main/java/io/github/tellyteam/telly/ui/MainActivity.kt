package io.github.tellyteam.telly.ui

import io.github.tellyteam.telly.ui.setup.FirstRunTitle
import io.github.tellyteam.telly.ui.home.PillButton
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.activity.viewModels
import io.github.tellyteam.telly.R
import io.github.tellyteam.telly.container
import io.github.tellyteam.telly.data.nameInSentence
import io.github.tellyteam.telly.data.Channel
import io.github.tellyteam.telly.data.Provider
import io.github.tellyteam.telly.ui.components.LocalWatched
import io.github.tellyteam.telly.ui.live.LiveScreen
import io.github.tellyteam.telly.ui.settings.SettingsScreen
import io.github.tellyteam.telly.data.store.LastWatchedStore
import io.github.tellyteam.telly.data.Series
import io.github.tellyteam.telly.data.store.CategoryKind
import io.github.tellyteam.telly.data.store.CategoryPrefs
import io.github.tellyteam.telly.data.store.CategorySeen
import io.github.tellyteam.telly.data.CategoryNews
import io.github.tellyteam.telly.data.store.FavouritesStore
import io.github.tellyteam.telly.ui.catalog.CatalogScreen
import io.github.tellyteam.telly.ui.catalog.PosterSpec
import io.github.tellyteam.telly.ui.detail.FilmDetailScreen
import io.github.tellyteam.telly.ui.detail.SeriesDetailScreen
import io.github.tellyteam.telly.ui.home.HomeActions
import io.github.tellyteam.telly.ui.home.HomeScreen
import io.github.tellyteam.telly.ui.home.MyListScreen
import io.github.tellyteam.telly.ui.home.SearchScreen
import io.github.tellyteam.telly.ui.home.rememberShelves
import io.github.tellyteam.telly.ui.player.PlayerActivity
import io.github.tellyteam.telly.ui.shell.AppShell
import io.github.tellyteam.telly.ui.shell.Destination
import io.github.tellyteam.telly.ui.setup.JoinScreen
import io.github.tellyteam.telly.ui.setup.PlusOfferScreen
import io.github.tellyteam.telly.ui.setup.SetupScreen
import io.github.tellyteam.telly.ui.setup.WelcomeScreen
import io.github.tellyteam.telly.ui.theme.TellyTheme
import io.github.tellyteam.telly.ui.theme.TellyWordmark

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // The launch theme shows the telly wordmark while starting; swap back before drawing the UI.
        setTheme(R.style.Theme_Telly)
        super.onCreate(savedInstanceState)
        if (isRepeatLaunch()) {
            finish()
            return
        }
        window.setBackgroundDrawableResource(R.color.background)
        // On a phone the pages stay upright, as on iPhone; only the player turns sideways.
        if (DeviceKind.isPhone(this)) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        setContent {
            TellyTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    val vm: MainViewModel = viewModel()
                    val state by vm.state.collectAsStateWithLifecycle()
                    // Back from the player (or the TV waking up): a finished series may have new
                    // episodes, or have been watched on another device.
                    LifecycleResumeEffect(vm) {
                        vm.syncThenCheck()
                        // Back from the player: after the first proper watch, telly Plus is offered.
                        vm.playerClosed()
                        // A TV can keep telly running for days: a new release is looked for here too.
                        vm.checkForUpdatesIfDue()
                        onPauseOrDispose {}
                    }
                    when (val s = state) {
                        is UiState.Setup -> {
                            val sync by vm.sync.collectAsStateWithLifecycle()
                            val syncUnlocked by vm.syncUnlocked.collectAsStateWithLifecycle()
                            // The first run: Welcome, then joining other devices, then the provider.
                            // A device that's linked (just joined, say) goes straight to the provider.
                            var step by rememberSaveable { mutableStateOf("welcome") }
                            val firstRun = s.existing == null && sync.config == null
                            when {
                                firstRun && step == "welcome" -> WelcomeScreen(canJoin = syncUnlocked, onSetUp = { step = "setup" }, onJoin = { step = "join" })
                                firstRun && step == "join" -> JoinScreen(
                                    collect = vm::collectJoin,
                                    onLink = { vm.startSync(it) },
                                    onReceived = { vm.receive(it); step = "setup" },
                                    onSetUp = { step = "setup" },
                                    onBack = { step = "welcome" },
                                )
                                else -> {
                                    val received by vm.received.collectAsStateWithLifecycle()
                                    SetupScreen(
                                        existing = s.existing,
                                        onConnect = vm::submitProvider,
                                        onForget = if (s.existing != null) vm::forgetAttempt else null,
                                        onStopSync = if (sync.config != null) vm::stopSync else null,
                                        onBack = if (firstRun) ({ step = "welcome" }) else null,
                                        collectJoin = vm::collectJoin,
                                        // A code a phone sends links even while Sync is hidden: the phone says it has.
                                        onLink = if (sync.config == null) ({ vm.startSync(it) }) else null,
                                        received = received,
                                        onReceivedTaken = vm::takeReceived,
                                    )
                                }
                            }
                        }
                        is UiState.Loading -> Centered {
                            TellyWordmark(fontSize = 64.sp)
                            CircularProgressIndicator()
                            Text("Loading channels from ${s.provider.nameInSentence}…")
                        }
                        is UiState.Failed -> FailedScreen(
                            message = s.message,
                            onRetry = vm::retry,
                            onEdit = { vm.editProvider(s.provider) },
                        )
                        is UiState.Ready -> {
                            val form by vm.form.collectAsStateWithLifecycle()
                            val open = form
                            if (open != null) {
                                val sync by vm.sync.collectAsStateWithLifecycle()
                                val received by vm.received.collectAsStateWithLifecycle()
                                SetupScreen(
                                    existing = open.editing?.provider,
                                    onConnect = vm::submitProvider,
                                    onForget = open.editing?.let { e -> { vm.removeProvider(e.id) } },
                                    onCancel = vm::closeForm,
                                    collectJoin = vm::collectJoin,
                                    onLink = if (sync.config == null) ({ vm.startSync(it) }) else null,
                                    // A provider sent to Settings → Sync's Scan to link, to check here.
                                    received = if (open.editing == null) received else null,
                                    onReceivedTaken = vm::takeReceived,
                                )
                            } else {
                                Browse(vm, s)
                                val plusOffer by vm.plusOffer.collectAsStateWithLifecycle()
                                val sync by vm.sync.collectAsStateWithLifecycle()
                                if (plusOffer) PlusOfferScreen(checkout = vm::plusCheckout, refresh = vm::refreshPlus, plusOn = sync.plus?.until != null, onClose = vm::closePlusOffer)
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * True when telly is already open under this screen. Opened from the installer after an update,
     * telly's task starts with a different intent from the Fire TV home tile's, so Android puts a
     * second main screen (with its own catalogue in memory) on top at the next press of the tile.
     * Closing it goes back to whatever was open, the player included.
     */
    private fun isRepeatLaunch(): Boolean = !isTaskRoot && intent.action == Intent.ACTION_MAIN

    @Composable
    private fun Browse(vm: MainViewModel, s: UiState.Ready) {
        val films by vm.films.collectAsStateWithLifecycle()
        val series by vm.series.collectAsStateWithLifecycle()
        val seriesDetail by vm.seriesDetail.collectAsStateWithLifecycle()
        val filmDetail by vm.filmDetail.collectAsStateWithLifecycle()
        val updating by vm.updating.collectAsStateWithLifecycle()
        val update by vm.update.collectAsStateWithLifecycle()
        val favourites by container.favourites.keys.collectAsStateWithLifecycle()
        val watchedMarks by container.watched.marks.collectAsStateWithLifecycle()
        val watched = remember(watchedMarks) { watchedMarks.filterValues { it.on }.keys }
        val history by container.lastWatched.history.collectAsStateWithLifecycle()
        val progressVersion by container.watchProgress.changes.collectAsStateWithLifecycle()
        val arrangement by container.categories.state.collectAsStateWithLifecycle()
        val categorySeen by container.categorySeen.state.collectAsStateWithLifecycle()
        // Day one marks every category seen as it stands, so counts start from the next refresh.
        LaunchedEffect(films) {
            val list = (films as? Load.Done)?.value ?: return@LaunchedEffect
            container.categorySeen.update(CategoryKind.FILMS) { CategoryNews.baselined(it, list.map { g -> g.name to g.channels }) { c -> c.added } }
        }
        LaunchedEffect(series) {
            val list = (series as? Load.Done)?.value ?: return@LaunchedEffect
            container.categorySeen.update(CategoryKind.SERIES) { CategoryNews.baselined(it, list.map { g -> g.name to g.series }) { c -> c.added } }
        }
        val account by vm.account.collectAsStateWithLifecycle()
        val sync by vm.sync.collectAsStateWithLifecycle()
        val syncUnlocked by vm.syncUnlocked.collectAsStateWithLifecycle()
        val providers by vm.providers.collectAsStateWithLifecycle()
        val activeId by vm.activeId.collectAsStateWithLifecycle()
        val progress = container.watchProgress
        val hasVod = s.provider is Provider.Xtream
        val destinations = remember(hasVod) {
            listOfNotNull(
                Destination.HOME,
                Destination.SEARCH,
                Destination.LIVE,
                Destination.SERIES.takeIf { hasVod },
                Destination.FILMS.takeIf { hasVod },
                Destination.MY_LIST,
                Destination.REFRESH,
                Destination.SETTINGS,
            )
        }
        var selected by rememberSaveable { mutableStateOf(Destination.HOME) }
        // Indexes over the whole catalogue, built once off the main thread and shared by pages.
        val shelves = rememberShelves(s.live, films, series, arrangement)
        val actions = remember {
            HomeActions(
                resume = { entry, index -> play(entry.channels(), index, entry.live, entry.heading, entry.seriesId) },
                openSeries = vm::openSeries,
                openFilm = vm::openFilm,
                playFilm = { film -> play(listOf(film), 0, live = false, heading = LastWatchedStore.FILM) },
                playChannel = { channels, index -> play(channels, index, live = true, heading = "Live TV") },
                toggleFavourite = vm::toggleFavourite,
                removeFromContinue = { entry ->
                    vm.removeFromContinue(entry.slot)
                    Toast.makeText(this@MainActivity, "Removed from Continue watching", Toast.LENGTH_SHORT).show()
                },
                seePlus = vm::seePlus,
                closePlusReminder = vm::closePlusReminder,
            )
        }
        val favouriteSet = remember(favourites) { favourites.toSet() }

        val overlay: (@Composable () -> Unit)? = when {
            filmDetail != null -> {
                {
                    val d = filmDetail!!
                    FilmDetailScreen(
                        detail = d,
                        progress = progress,
                        progressVersion = progressVersion,
                        inMyList = FavouritesStore.film(d.film) in favouriteSet,
                        onToggleMyList = { vm.toggleFavourite(FavouritesStore.film(d.film)) },
                        onPlay = actions.playFilm,
                        onBack = vm::closeFilm,
                    )
                }
            }
            seriesDetail != null -> {
                {
                    val d = seriesDetail!!
                    SeriesDetailScreen(
                        detail = d,
                        history = history,
                        progress = progress,
                        progressVersion = progressVersion,
                        inMyList = FavouritesStore.series(d.series) in favouriteSet,
                        onToggleMyList = { vm.toggleFavourite(FavouritesStore.series(d.series)) },
                        onResume = actions.resume,
                        onPlayEpisode = { show, season, index -> play(season.episodes, index, live = false, heading = show.name, seriesId = show.id) },
                        onBack = vm::closeSeries,
                    )
                }
            }
            else -> null
        }

        // ✓ Watched on every poster, from the record of watched titles.
        CompositionLocalProvider(LocalWatched provides watched) {
            AppShell(
                destinations = destinations,
                selected = selected,
                onSelect = { d ->
                    if (d == Destination.REFRESH) {
                        vm.refreshEverything()
                    } else {
                        // By touch the menu is in reach while a film's or series' page is open: leave it.
                        vm.closeFilm()
                        vm.closeSeries()
                        selected = d
                    }
                },
                refreshing = updating > 0,
                updateAvailable = update is UpdateState.Available || update is UpdateState.NeedsPermission,
                overlay = overlay,
            ) {
                when (selected) {
                    Destination.HOME -> {
                        val reminder by vm.plusReminder.collectAsStateWithLifecycle()
                        val sync by vm.sync.collectAsStateWithLifecycle()
                        HomeScreen(
                            history, progress, progressVersion, shelves, favourites, actions,
                            plusReminder = reminder && sync.plus?.until == null,
                            recentSeenFilms = categorySeen[CategoryKind.FILMS]?.recent ?: 0,
                            recentSeenSeries = categorySeen[CategoryKind.SERIES]?.recent ?: 0,
                        )
                    }
                    Destination.SEARCH -> SearchScreen(shelves, favourites, actions)
                    Destination.MY_LIST -> MyListScreen(shelves, favourites, actions)
                    Destination.SETTINGS -> SettingsScreen(
                        provider = s.provider,
                        providers = providers,
                        activeId = activeId,
                        onSwitchProvider = vm::switchProvider,
                        onAddProvider = { vm.openForm() },
                        onEditProvider = { vm.openForm(it) },
                        onRemoveProvider = { activeId?.let(vm::removeProvider) },
                        updating = updating > 0,
                        onClearSavedData = vm::clearSavedData,
                        update = update,
                        onCheckForUpdates = { vm.checkForUpdates(manual = true) },
                        onInstallUpdate = vm::installUpdate,
                        account = account,
                        onLoadAccount = vm::loadAccount,
                        categories = remember(s.live, films, series) {
                            mapOf(
                                CategoryKind.LIVE to s.live.map { it.name to it.channels.size },
                                CategoryKind.SERIES to (series as? Load.Done)?.value.orEmpty().map { it.name to it.series.size },
                                CategoryKind.FILMS to (films as? Load.Done)?.value.orEmpty().map { it.name to it.channels.size },
                            )
                        },
                        categoryPrefs = arrangement,
                        onTogglePinned = container.categories::togglePinned,
                        onToggleHidden = container.categories::toggleHidden,
                        onResetCategories = container.categories::reset,
                        sync = sync,
                        syncUnlocked = syncUnlocked,
                        onToggleSyncUnlocked = {
                            val shown = vm.toggleSyncUnlocked()
                            Toast.makeText(this@MainActivity, if (shown) "Sync is now in Settings" else "Sync hidden", Toast.LENGTH_SHORT).show()
                        },
                        onStartSync = vm::startSync,
                        onSyncNow = { vm.syncNow(force = true) },
                        onStopSync = vm::stopSync,
                        onRefreshPlus = vm::refreshPlus,
                        onPlusCheckout = vm::plusCheckout,
                        onCollectJoin = vm::collectJoin,
                        onReceivedProvider = { vm.receive(it); vm.openForm() },
                        onClearProgress = {
                            vm.clearProgress()
                            Toast.makeText(this@MainActivity, "Watch progress cleared", Toast.LENGTH_SHORT).show()
                        },
                        onSendToTv = if (DeviceKind.isTouch(this@MainActivity)) vm::sendToTv else null,
                    )
                    Destination.SERIES -> {
                        val groups = remember(series) { series.map { list -> list.map { it.name to it.series } } }
                        CatalogScreen(
                            title = "Series",
                            noun = "series",
                            groups = groups,
                            prefs = arrangement[CategoryKind.SERIES] ?: CategoryPrefs(),
                            seen = categorySeen[CategoryKind.SERIES] ?: CategorySeen(),
                            spec = remember { PosterSpec<Series>({ it.id }, { it.name }, { it.coverUrl }, FavouritesStore::series, added = { it.added }) },
                            favourites = favourites,
                            updating = updating > 0,
                            onOpen = vm::openSeries,
                            onToggleFavourite = container.favourites::toggle,
                            onTogglePinned = { container.categories.togglePinned(CategoryKind.SERIES, it) },
                            onSeen = { container.categorySeen.update(CategoryKind.SERIES, it) },
                            onRetry = { vm.loadSeries(force = true) },
                        )
                    }
                    Destination.FILMS -> {
                        val groups = remember(films) { films.map { list -> list.map { it.name to it.channels } } }
                        CatalogScreen(
                            title = "Films",
                            noun = "films",
                            groups = groups,
                            prefs = arrangement[CategoryKind.FILMS] ?: CategoryPrefs(),
                            seen = categorySeen[CategoryKind.FILMS] ?: CategorySeen(),
                            spec = PosterSpec(
                                { it.id }, { it.name }, { it.logoUrl }, FavouritesStore::film,
                                progress = { film -> progressVersion.let { progress.get(film.streamUrl)?.takeIf { !it.finished }?.fraction } },
                                added = { it.added },
                            ),
                            favourites = favourites,
                            updating = updating > 0,
                            onOpen = vm::openFilm,
                            onToggleFavourite = container.favourites::toggle,
                            onTogglePinned = { container.categories.togglePinned(CategoryKind.FILMS, it) },
                            onSeen = { container.categorySeen.update(CategoryKind.FILMS, it) },
                            onRetry = { vm.loadFilms(force = true) },
                        )
                    }
                    else -> LiveScreen(
                        provider = s.provider,
                        allLive = s.live,
                        prefs = arrangement[CategoryKind.LIVE] ?: CategoryPrefs(),
                        favourites = favourites,
                        updating = updating > 0,
                        onPlay = actions.playChannel,
                        onToggleFavourite = container.favourites::toggle,
                        onTogglePinned = { container.categories.togglePinned(CategoryKind.LIVE, it) },
                        lastChannel = remember(history) { history.firstOrNull { it.live }?.current },
                    )
                }
            }
        }
    }

    private fun play(playlist: List<Channel>, index: Int, live: Boolean, heading: String, seriesId: String? = null) {
        container.playlist = playlist
        // The same view model the screens use: for telly Plus's offer after the first proper watch.
        viewModels<MainViewModel>().value.playerOpened()
        startActivity(PlayerActivity.intent(this, index, live, heading, seriesId))
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(48.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { content() }
}

@Composable
private fun FailedScreen(message: String, onRetry: () -> Unit, onEdit: () -> Unit) {
    val retryFocus = remember { FocusRequester() }
    Centered {
        FirstRunTitle("Couldn't load channels")
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            PillButton("Try again", primary = true, onClick = onRetry, modifier = Modifier.focusRequester(retryFocus))
            PillButton("Edit provider", primary = false, onClick = onEdit)
        }
    }
    LaunchedEffect(Unit) { retryFocus.requestFocus() }
}
