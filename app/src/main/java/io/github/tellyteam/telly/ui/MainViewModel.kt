package io.github.tellyteam.telly.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import coil.imageLoader
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import io.github.tellyteam.telly.BuildConfig
import io.github.tellyteam.telly.data.update.Release
import io.github.tellyteam.telly.data.update.ReleaseParser
import io.github.tellyteam.telly.container
import io.github.tellyteam.telly.data.Channel
import io.github.tellyteam.telly.data.ChannelGroup
import io.github.tellyteam.telly.data.AccountText
import io.github.tellyteam.telly.data.Details
import io.github.tellyteam.telly.data.NewEpisodes
import io.github.tellyteam.telly.data.PlaybackRules
import io.github.tellyteam.telly.data.SeriesData
import io.github.tellyteam.telly.data.Provider
import io.github.tellyteam.telly.data.Season
import io.github.tellyteam.telly.data.Series
import io.github.tellyteam.telly.data.SeriesGroup
import io.github.tellyteam.telly.data.Source
import io.github.tellyteam.telly.data.xtream.XtreamParser
import io.github.tellyteam.telly.data.store.CategoryKind
import io.github.tellyteam.telly.data.store.CategoryPrefs
import io.github.tellyteam.telly.data.store.CategoryStore
import io.github.tellyteam.telly.data.store.FavouritesStore
import io.github.tellyteam.telly.data.store.LastWatchedStore
import io.github.tellyteam.telly.data.DeviceHealth
import io.github.tellyteam.telly.data.StallAdvice
import io.github.tellyteam.telly.data.store.ProviderStore
import io.github.tellyteam.telly.data.store.SavedProvider
import io.github.tellyteam.telly.data.store.Scoped
import io.github.tellyteam.telly.data.store.WatchProgressStore
import io.github.tellyteam.telly.data.store.WatchedStore
import io.github.tellyteam.telly.data.syncIdentity
import io.github.tellyteam.telly.data.withAllowCleartext
import io.github.tellyteam.telly.data.sync.SyncBundle
import io.github.tellyteam.telly.data.sync.SyncConfig
import io.github.tellyteam.telly.data.sync.SyncCrypto
import io.github.tellyteam.telly.data.sync.SyncJoin
import io.github.tellyteam.telly.data.sync.SyncSettings
import io.github.tellyteam.telly.data.sync.SyncEntry
import io.github.tellyteam.telly.data.sync.PlusNeededException
import io.github.tellyteam.telly.data.sync.PlusStatus
import io.github.tellyteam.telly.data.sync.SyncException
import io.github.tellyteam.telly.data.sync.SyncLocal
import io.github.tellyteam.telly.data.sync.SyncWatched
import io.github.tellyteam.telly.data.sync.SyncArrangement
import kotlinx.coroutines.delay
import kotlin.coroutines.cancellation.CancellationException

/** A proper first watch: long enough to have seen telly working, not a quick look round. */
val FIRST_WATCH_MS: Long = BuildConfig.DEV_FIRST_WATCH_SECONDS.toLongOrNull()?.times(1000) ?: (5 * 60_000L)

/** Whether leaving the player after [watchedMs] offers telly Plus. */
fun offersPlus(watchedMs: Long, syncShown: Boolean, hasPlus: Boolean, offeredBefore: Boolean): Boolean =
    watchedMs >= FIRST_WATCH_MS && syncShown && !hasPlus && !offeredBefore

/**
 * Whether this device may already have telly Plus, so it isn't offered: a linked household has it
 * unless the relay has said otherwise. Not knowing yet (just started, relay out of reach) isn't "no".
 */
fun mayHavePlus(linked: Boolean, plus: PlusStatus?): Boolean = linked && (plus == null || plus.until != null)

/** Days after telly Plus was first offered that Home shows its one reminder. */
const val PLUS_REMINDER_DAYS = 3

/** Home's reminder: from a few days after the first offer, until it's closed or telly Plus is on. */
fun plusReminderDue(nowMs: Long, offeredAtMs: Long, closed: Boolean, syncShown: Boolean, hasPlus: Boolean): Boolean =
    offeredAtMs > 0 && !closed && syncShown && !hasPlus && nowMs - offeredAtMs >= PLUS_REMINDER_DAYS * 86_400_000L

sealed interface UiState {
    /** No provider yet, or the user chose to edit it (then [existing] pre-fills the form). */
    data class Setup(val existing: Provider? = null) : UiState
    data class Loading(val provider: Provider) : UiState
    data class Ready(val provider: Provider, val live: List<ChannelGroup>) : UiState
    data class Failed(val provider: Provider, val message: String) : UiState
}

/** A section that loads on demand (films, series, a series' seasons). */
sealed interface Load<out T> {
    data object Idle : Load<Nothing>
    data object Loading : Load<Nothing>
    data class Done<T>(val value: T) : Load<T>
    data class Failed(val message: String) : Load<Nothing>
}

fun <T, R> Load<T>.map(transform: (T) -> R): Load<R> = when (this) {
    is Load.Done -> Load.Done(transform(value))
    is Load.Failed -> this
    Load.Idle -> Load.Idle
    Load.Loading -> Load.Loading
}

data class SeriesDetail(val series: Series, val data: Load<SeriesData>) {
    val seasons: Load<List<Season>>
        get() = when (data) {
            is Load.Done -> Load.Done(data.value.seasons)
            is Load.Failed -> data
            Load.Idle -> Load.Idle
            Load.Loading -> Load.Loading
        }
}

data class FilmDetail(val film: Channel, val details: Load<Details>)

/** The provider form over the browse screens: adding one ([editing] null) or changing one. */
data class ProviderForm(val editing: SavedProvider?)

/** Sync for Settings: [config] is null when this device isn't linked. */
data class SyncStatus(
    val config: SyncConfig? = null,
    val busy: Boolean = false,
    val lastSyncedAt: Long? = null,
    val error: String? = null,
    /** The household's telly Plus, once the relay has said. */
    val plus: PlusStatus? = null,
)

/** Where the app-update check has got to. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val progress: Float) : UpdateState
    /** Telly needs "install unknown apps" permission first; the settings screen has been opened. */
    data class NeedsPermission(val release: Release) : UpdateState
    data class Failed(val message: String, val release: Release? = null) : UpdateState
}

/**
 * Every catalogue is shown from the copy saved last time (instant), then refreshed from the
 * provider in the background. Films and series preload as soon as live TV is up.
 */
class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val container = app.container
    private val repo = container.channels
    private val _state = MutableStateFlow<UiState>(UiState.Setup())
    val state: StateFlow<UiState> = _state
    private var loadJob: Job? = null

    private val _films = MutableStateFlow<Load<List<ChannelGroup>>>(Load.Idle)
    val films: StateFlow<Load<List<ChannelGroup>>> = _films
    private val _series = MutableStateFlow<Load<List<SeriesGroup>>>(Load.Idle)
    val series: StateFlow<Load<List<SeriesGroup>>> = _series
    private val _seriesDetail = MutableStateFlow<SeriesDetail?>(null)
    val seriesDetail: StateFlow<SeriesDetail?> = _seriesDetail
    private val _filmDetail = MutableStateFlow<FilmDetail?>(null)
    val filmDetail: StateFlow<FilmDetail?> = _filmDetail

    /** The provider form, open over the browse screens so closing it needs no reload. */
    private val _form = MutableStateFlow<ProviderForm?>(null)
    val form: StateFlow<ProviderForm?> = _form

    /** Every saved provider, and the one in use. */
    private val _providers = MutableStateFlow(container.providerStore.loadAll())
    val providers: StateFlow<List<SavedProvider>> = _providers
    private val _activeId = MutableStateFlow<String?>(null)
    val activeId: StateFlow<String?> = _activeId

    /** What [retry] tries again: the provider last connected to, and whether it was being saved (and in place of which). */
    private var attempt: Triple<Provider, Boolean, String?>? = null

    private val _update = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val update: StateFlow<UpdateState> = _update

    /** The subscription's end date and connections, shown in Settings (Xtream providers only). */
    private val _account = MutableStateFlow<Load<XtreamParser.Account>>(Load.Idle)
    val account: StateFlow<Load<XtreamParser.Account>> = _account

    /** Number of background refreshes running, for the "Updating…" hint. */
    private val _updating = MutableStateFlow(0)
    val updating: StateFlow<Int> = _updating

    /** Large catalogues are downloaded and parsed one at a time to stay within a TV stick's memory. */
    private val heavy = Mutex()

    /** Saved copies are read one at a time too, but separately, so they never wait behind a download. */
    private val savedCopies = Mutex()

    /** Bumped whenever the provider changes, so late results from the old one are dropped. */
    private var generation = 0

    /** One new-episode check at a time. */
    private val episodeCheck = Mutex()
    /** Asked for while a check ran: another pass straight after it, for these series (or all). */
    private var checkQueued = false
    private var checkNextAll = false
    private val checkNextSeries = mutableSetOf<String>()
    /** Episodes a series' page has just fetched, for its check to use instead of fetching again. */
    private val fetchedByPage = mutableMapOf<String, SeriesData>()

    private fun seriesPageFetched(series: Series, data: SeriesData) {
        fetchedByPage[series.id] = data
        checkForNewEpisodes(setOf(series.id))
    }

    private val _sync = MutableStateFlow(SyncStatus(container.syncSettings.load()))
    val sync: StateFlow<SyncStatus> = _sync

    /** Sync is a hidden feature for now: Settings shows it once unlocked, or while this device is linked. */
    private val _syncUnlocked = MutableStateFlow(container.syncSettings.unlocked || _sync.value.config != null)
    val syncUnlocked: StateFlow<Boolean> = _syncUnlocked

    private val syncing = Mutex()
    private var syncSoonJob: Job? = null

    init {
        viewModelScope.launch {
            _series.collect {
                if (it !is Load.Done) return@collect
                // Everything a shared entry might point at is loaded now.
                syncThenCheck()
            }
        }
        val saved = _providers.value.let { list -> list.firstOrNull { it.id == container.providerStore.activeId } ?: list.firstOrNull() }
        if (saved != null) activate(saved) else devProvider()?.let { _state.value = UiState.Setup(it) }
    }

    /** Opens the provider form: to add one, or to change [editing]. */
    fun openForm(editing: SavedProvider? = null) {
        _form.value = ProviderForm(editing)
    }

    fun closeForm() {
        _form.value = null
    }

    /** Makes [saved] the provider in use: its records straight away, then its lists. */
    private fun activate(saved: SavedProvider) {
        container.useProvider(saved.id)
        _activeId.value = saved.id
        connect(saved.provider, save = false)
    }

    /** Switches to another saved provider. */
    fun switchProvider(id: String) {
        if (id == _activeId.value) return
        _providers.value.firstOrNull { it.id == id }?.let(::activate)
    }

    /**
     * Connects to [provider]. With [save], it's checked first (its channel list has to download)
     * and only then saved: as a new provider that comes into use, or in place of [editing].
     */
    fun connect(provider: Provider, save: Boolean = true, editing: String? = null) {
        _form.value = null
        attempt = Triple(provider, save, editing)
        if (save) {
            // The same provider twice would only split its records: use the one already saved.
            _providers.value.firstOrNull { it.id != editing && it.provider.syncIdentity == provider.syncIdentity }?.let { same ->
                Toast.makeText(getApplication(), "You've already added ${same.provider.name}.", Toast.LENGTH_LONG).show()
                if (same.id != _activeId.value) activate(same)
                return
            }
        }
        val previous = _providers.value.firstOrNull { it.id == _activeId.value }
        // A new provider starts with empty records under its own id (kept only if it works).
        val id = if (save) editing ?: ProviderStore.newId() else _activeId.value
        if (save && id != _activeId.value) {
            container.useProvider(id)
            _activeId.value = id
        }
        container.networkPolicy.allowCleartext = provider.allowCleartext
        // A saved provider is the one in use from here; a new or changed one only once it works (remember).
        if (!save) followProvider(provider)
        resetCatalogues()
        val gen = generation
        loadJob?.cancel()
        _state.value = UiState.Loading(provider)
        loadJob = viewModelScope.launch {
            val cached = if (save) null else runCatching { savedCopies.withLock { repo.liveGroups(provider, Source.CACHE) } }.getOrNull()
            if (cached != null) {
                _state.value = UiState.Ready(provider, cached)
                // Saved films and series show straight away too, instead of after the channel download.
                loadFilms()
                loadSeries()
            }
            refreshing {
                try {
                    // Null when it's the list already showing, unchanged.
                    val fresh = heavy.withLock { repo.liveGroups(provider, Source.NETWORK, known = cached != null) }
                    // Only remember a provider once it has actually worked.
                    if (save && id != null) remember(SavedProvider(id, provider, System.currentTimeMillis()), editing)
                    if (fresh != null && gen == generation) _state.value = UiState.Ready(provider, fresh)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val message = e.message ?: e.javaClass.simpleName
                    when {
                        // With a saved list on screen, a failed refresh just keeps it.
                        cached != null -> {}
                        // A new provider that doesn't work: back to the one in use, with the reason.
                        save && editing == null && previous != null -> {
                            Toast.makeText(getApplication(), "Couldn't add ${provider.name}: $message", Toast.LENGTH_LONG).show()
                            activate(previous)
                        }
                        else -> _state.value = UiState.Failed(provider, message)
                    }
                }
            }
            if (_state.value is UiState.Ready) {
                loadFilms()
                loadSeries()
                remindIfExpiring()
                remindIfNearlyFull()
            }
        }
    }

    /** Re-downloads everything now; the saved lists stay on screen until the new ones arrive. */
    fun refreshEverything() {
        val provider = (_state.value as? UiState.Ready)?.provider ?: return
        connect(provider, save = false)
    }

    /** Deletes saved catalogues and cached artwork, then downloads afresh. Favourites, progress and history are kept. */
    fun clearSavedData() {
        val provider = (_state.value as? UiState.Ready)?.provider ?: return
        viewModelScope.launch {
            container.channels.clearSavedCatalogues()
            clearImageCaches()
            connect(provider, save = false)
        }
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    private suspend fun clearImageCaches() {
        val loader = getApplication<Application>().imageLoader
        loader.memoryCache?.clear()
        withContext(Dispatchers.IO) { loader.diskCache?.clear() }
    }

    private var updateCheck: Job? = null

    /**
     * Each time telly comes to the front (starting included), daily at most, quietly: only says
     * anything if there is a newer version, and once per version.
     */
    fun checkForUpdatesIfDue() {
        if (updateCheck?.isActive != true && container.updates.dueForCheck()) checkForUpdates(manual = false)
    }

    fun checkForUpdates(manual: Boolean = true) {
        if (_update.value is UpdateState.Checking || _update.value is UpdateState.Downloading) return
        if (manual) _update.value = UpdateState.Checking
        updateCheck = viewModelScope.launch {
            _update.value = try {
                val latest = container.updates.latest()
                when {
                    latest != null && ReleaseParser.isNewer(latest.version, BuildConfig.VERSION_NAME) -> {
                        if (!manual && container.updates.announce(latest.version)) {
                            Toast.makeText(getApplication(), "telly ${latest.version} is available. Go to Settings to update.", Toast.LENGTH_LONG).show()
                        }
                        UpdateState.Available(latest)
                    }
                    manual -> UpdateState.UpToDate
                    else -> UpdateState.Idle
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (manual) UpdateState.Failed("Couldn't check for updates. Try again later.") else UpdateState.Idle
            }
        }
    }

    /** Downloads the release and hands it to Android's installer, which asks the user to confirm. */
    fun installUpdate() {
        val release = when (val u = _update.value) {
            is UpdateState.Available -> u.release
            is UpdateState.NeedsPermission -> u.release
            is UpdateState.Failed -> u.release
            else -> null
        } ?: return
        val app = getApplication<Application>()
        if (Build.VERSION.SDK_INT >= 26 && !app.packageManager.canRequestPackageInstalls()) {
            app.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            _update.value = UpdateState.NeedsPermission(release)
            return
        }
        _update.value = UpdateState.Downloading(release, 0f)
        viewModelScope.launch {
            try {
                val apk = container.updates.download(release) { p -> _update.value = UpdateState.Downloading(release, p) }
                val uri = FileProvider.getUriForFile(app, "${app.packageName}.updates", apk)
                app.startActivity(
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                _update.value = UpdateState.Available(release)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _update.value = UpdateState.Failed("The download didn't finish. Check your connection and try again.", release)
            }
        }
    }

    fun retry() {
        val (provider, save, editing) = attempt ?: return
        if (_state.value is UiState.Failed) connect(provider, save, editing)
    }

    /** From the failure screen: the form, filled in with what didn't work. */
    fun editProvider(current: Provider?) {
        loadJob?.cancel()
        _state.value = UiState.Setup(current)
    }

    /** "Remove provider" on the sign-in screen: the provider that failed, if it was saved; otherwise just a clean form. */
    fun forgetAttempt() {
        val id = _activeId.value
        if (id != null && _providers.value.any { it.id == id }) removeProvider(id) else _state.value = UiState.Setup()
    }

    /** What the form's Connect does: saves in place of the provider being changed, or adds a new one. */
    fun submitProvider(provider: Provider) {
        // Over the browse screens, the form says; on the sign-in screen, it's whatever was last tried.
        val form = _form.value
        val editing = if (form != null) form.editing?.id else attempt?.third.takeIf { _state.value is UiState.Setup }
        connect(provider, save = true, editing = editing)
    }

    /** Saves [saved] (new, or in place of [editing]) and makes it the provider in use. */
    private fun remember(saved: SavedProvider, editing: String?) {
        val list = _providers.value
        val old = list.firstOrNull { it.id == saved.id }
        if (old != null && old.provider.syncIdentity != saved.provider.syncIdentity) {
            // A new server or login: the old one's lists go.
            viewModelScope.launch { repo.clearSavedCatalogues(old.provider) }
        }
        saveProviders(if (old != null) list.map { if (it.id == saved.id) saved else it } else list + saved)
        container.providerStore.activeId = saved.id
        _activeId.value = saved.id
        followProvider(saved.provider)
    }

    /**
     * Points Continue watching's saved stream addresses at [provider]'s server and login. They keep
     * the ones they were saved with, so after a change of server they'd fail to play. Saved
     * addresses already broken that way are mended the next time the provider comes into use.
     */
    private fun followProvider(provider: Provider) {
        if (provider !is Provider.Xtream) return
        val server = runCatching { XtreamParser.serverUrl(provider.server) }.getOrNull() ?: return
        container.lastWatched.rebase { XtreamParser.rebaseStreamUrl(it, server, provider.username, provider.password) }
    }

    private fun saveProviders(list: List<SavedProvider>) {
        container.providerStore.saveAll(list)
        _providers.value = list
    }

    /** Removes a provider from this device, with its lists and everything watched with it. */
    fun removeProvider(id: String) {
        val gone = _providers.value.firstOrNull { it.id == id } ?: return
        saveProviders(_providers.value.filter { it.id != id })
        // Its history holds stream URLs, which carry the login.
        Scoped.delete(getApplication(), id)
        viewModelScope.launch { repo.clearSavedCatalogues(gone.provider) }
        if (id != _activeId.value) return
        _form.value = null
        loadJob?.cancel()
        container.playlist = emptyList()
        resetCatalogues()
        val next = _providers.value.firstOrNull()
        if (next != null) {
            activate(next)
        } else {
            container.useProvider(null)
            _activeId.value = null
            _state.value = UiState.Setup()
        }
    }

    /** Lets a provider's "Allow unencrypted HTTP" be changed without the whole form. */
    fun setAllowCleartext(allow: Boolean) {
        val id = _activeId.value ?: return
        val list = _providers.value
        val saved = list.firstOrNull { it.id == id } ?: return
        val updated = saved.copy(provider = saved.provider.withAllowCleartext(allow), changedAt = System.currentTimeMillis())
        saveProviders(list.map { if (it.id == id) updated else it })
        container.networkPolicy.allowCleartext = allow
        (_state.value as? UiState.Ready)?.let { _state.value = it.copy(provider = updated.provider) }
    }

    fun loadFilms(force: Boolean = false) = loadSection(_films, force) { p, source, known -> repo.filmGroups(p, source, known) }

    fun loadSeries(force: Boolean = false) = loadSection(_series, force) { p, source, known -> repo.seriesGroups(p, source, known) }

    fun openSeries(series: Series) {
        val provider = xtream() ?: return
        _filmDetail.value = null
        _seriesDetail.value = SeriesDetail(series, Load.Loading)
        loadDetail(
            cache = { repo.seriesData(provider, series, Source.CACHE) },
            network = { repo.seriesData(provider, series, Source.NETWORK) },
            // Ignore results if the user has since opened something else or gone back.
            publish = { data -> if (_seriesDetail.value?.series == series) _seriesDetail.value = SeriesDetail(series, data) },
            // Continue watching and the watched record follow what the page fetched, straight away.
            fetched = { data -> seriesPageFetched(series, data) },
        )
    }

    fun openFilm(film: Channel) {
        val provider = xtream() ?: return
        _seriesDetail.value = null
        _filmDetail.value = FilmDetail(film, Load.Loading)
        loadDetail(
            cache = { repo.filmDetails(provider, film, Source.CACHE) },
            network = { repo.filmDetails(provider, film, Source.NETWORK) },
            publish = { data -> if (_filmDetail.value?.film == film) _filmDetail.value = FilmDetail(film, data) },
        )
    }

    fun closeFilm() {
        _filmDetail.value = null
    }

    /** Shows the saved copy at once (if any), then the provider's latest. */
    private fun <T> loadDetail(cache: suspend () -> T?, network: suspend () -> T?, publish: (Load<T>) -> Unit, fetched: (T) -> Unit = {}) {
        val gen = generation
        viewModelScope.launch {
            val cached = runCatching { cache() }.getOrNull()
            if (cached != null && gen == generation) publish(Load.Done(cached))
            refreshing {
                try {
                    val fresh = network()!!
                    if (gen == generation) {
                        publish(Load.Done(fresh))
                        fetched(fresh)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (cached == null && gen == generation) publish(Load.Failed(e.message ?: e.javaClass.simpleName))
                }
            }
        }
    }

    /**
     * Brings back series that were watched to the end of what they had, once the provider adds more:
     * the series returns to Continue watching at the next episode not yet watched ("New episodes"
     * when they arrived after the user watched). Runs after syncing as the series list loads and as
     * telly comes back to the front (the player included), and after a sync that changed a series
     * ([only]: just those). Each series is only fetched again after the provider has changed it,
     * daily, or to record it as watched (PLAYBACK.md, Watched titles). Asked for while a check runs,
     * it runs once more after it, rather than twice at once.
     */
    fun checkForNewEpisodes(only: Set<String>? = null) {
        recordWatchedFilms()
        viewModelScope.launch {
            if (!episodeCheck.tryLock()) {
                checkQueued = true
                if (only == null) checkNextAll = true else checkNextSeries += only
                return@launch
            }
            try {
                var series = only
                while (true) {
                    checkEpisodes(series)
                    if (!checkQueued) break
                    series = if (checkNextAll) null else checkNextSeries.toSet()
                    checkQueued = false
                    checkNextAll = false
                    checkNextSeries.clear()
                }
            } finally {
                // Nothing is waiting for these now: kept, every series page opened would stay in memory.
                fetchedByPage.clear()
                episodeCheck.unlock()
            }
        }
    }

    private suspend fun checkEpisodes(only: Set<String>?) {
        val provider = xtream() ?: return
        val groups = (_series.value as? Load.Done)?.value ?: return
        val history = container.lastWatched.history.value
        val progress = container.watchProgress
        val watched = container.watched
        val candidates = history.filter { it.caughtUp(progress) && (only == null || it.seriesId in only) }
        // Watched series that Continue watching's short history has let go are checked too.
        val letGo = watched.marks.value.filter { (k, m) ->
            val id = k.removePrefix("series:")
            m.on && k.startsWith("series:") && (only == null || id in only) && history.none { it.seriesId == id }
        }
        if (candidates.isEmpty() && letGo.isEmpty()) return
        // Episodes finished here or on a linked device count alike.
        val done = { e: Channel -> progress.get(e.streamUrl)?.finished == true }
        val all = withContext(Dispatchers.Default) { groups.flatMap { it.series } }
        val byId = all.associateBy { it.id }
        val byName = all.associateBy { it.name }
        val checks = container.newEpisodeChecks
        suspend fun fetch(show: Series) = try {
            repo.seriesData(provider, show, Source.NETWORK)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        for (entry in candidates) {
            val show = entry.seriesId?.let(byId::get) ?: byName[entry.heading] ?: continue
            val key = FavouritesStore.series(show)
            val mark = watched.marks.value[key]
            val recorded = mark?.on == true && mark.episode == entry.current.id
            // What the series' page fetched is used whether due or not: it costs nothing.
            val page = fetchedByPage.remove(show.id)
            if (page == null && recorded && !NewEpisodes.due(show, checks.get(show.id), System.currentTimeMillis())) continue
            val data = page ?: fetch(show) ?: continue
            checks.mark(show.id, show.added)
            val (next, upTo) = NewEpisodes.afterWatched(data.seasons, entry.current.id, done)
            if (next == null) {
                if (!(mark?.on == true && mark.episode == upTo)) watched.set(key, true, upTo)
                // Watched further on another device: Continue watching's entry follows, still out of the row.
                if (upTo != entry.current.id) data.seasons.firstOrNull { s -> s.episodes.any { it.id == upTo } }?.let { s ->
                    container.lastWatched.save(
                        entry.heading, live = false, s.episodes, s.episodes.indexOfFirst { it.id == upTo },
                        seriesId = show.id, toFront = false, now = entry.savedAt,
                    )
                }
                continue
            }
            if (mark?.on == true) watched.set(key, false)
            val (season, index) = next
            val fresh = NewEpisodes.isNew(season.episodes[index].added, show.added, entry.savedAt)
            container.lastWatched.save(
                entry.heading, live = false, season.episodes, index,
                // Never moved to the front: Continue watching leads with what you last watched.
                seriesId = show.id, newEpisodes = fresh, toFront = false,
                // Still "when it was last watched", which orders Continue watching on every synced device.
                now = entry.savedAt,
            )
        }
        for ((key, mark) in letGo) {
            val show = byId[key.removePrefix("series:")] ?: continue
            val page = fetchedByPage.remove(show.id)
            if (page == null && !NewEpisodes.due(show, checks.get(show.id), System.currentTimeMillis())) continue
            val data = page ?: fetch(show) ?: continue
            checks.mark(show.id, show.added)
            val (next, upTo) = NewEpisodes.afterWatched(data.seasons, mark.episode, done)
            if (next == null) {
                if (upTo != mark.episode) watched.set(key, true, upTo)
                continue
            }
            val (season, index) = next
            watched.set(key, false)
            val fresh = NewEpisodes.isNew(season.episodes[index].added, show.added, mark.at)
            container.lastWatched.save(
                show.name, live = false, season.episodes, index,
                seriesId = show.id, newEpisodes = fresh, toFront = false, now = mark.at,
            )
        }
        syncSoon()
    }

    // ---- My List, Continue watching and progress (changes here are shared when sync is on) ----

    fun toggleFavourite(key: String) {
        container.favourites.toggle(key)
        syncSoon()
    }

    /**
     * Records films watched since last time, and takes them out of My List (PLAYBACK.md, Watched
     * titles). The first time, films watched before there was a record go in without leaving it.
     */
    private fun recordWatchedFilms() {
        val watched = container.watched
        val leave = watched.seeded
        for ((k, p) in container.watchProgress.all()) {
            val id = WatchedStore.filmId(k) ?: continue
            val key = "film:$id"
            if (!p.finished || watched.marks.value[key] != null) continue
            watched.set(key, true, now = if (leave) System.currentTimeMillis() else p.savedAt)
            if (leave && PlaybackRules.leavesMyList("film") && key in container.favourites.keys.value) container.favourites.toggle(key)
        }
        watched.seeded = true
    }

    fun removeFromContinue(slot: String) {
        container.lastWatched.remove(slot)
        syncSoon()
    }

    /** Forgets every position and empties Continue watching (My List stays); linked devices follow. */
    fun clearProgress() {
        container.watchProgress.clear()
        container.lastWatched.clearProgress(linked = _sync.value.config != null)
        container.watched.clear()
        syncNow(force = true)
    }

    // ---- Sync ----

    /** Starts a new household with a fresh code, or joins one with [code]. Returns an error message, or null. */
    suspend fun startSync(code: String?): String? {
        val normal = if (code == null) SyncCrypto.newCode() else SyncCrypto.normaliseCode(code)
            ?: return "That code isn't right: it's 16 letters and numbers, like ABCD-EFGH-JKMN-PQRS."
        val config = SyncConfig(normal, _sync.value.config?.device ?: SyncCrypto.newDeviceId(), SyncSettings.RELAY)
        forgetUnlinkedClears()
        container.syncSettings.save(config)
        _sync.value = SyncStatus(config)
        val error = runSync(config)?.let {
            // Only a household with telly Plus is joined: linking is never a step before buying.
            if (it == PlusNeededException().message) "That household doesn't have telly Plus. Check the code, or get telly Plus here." else it
        }
        if (error != null) {
            container.syncSettings.clear()
            _sync.value = SyncStatus(error = error)
            return error
        }
        container.syncSettings.clearPending()
        // Linked by a phone during setup, Sync may still be hidden: show it in Settings.
        _syncUnlocked.value = true
        refreshPlus()
        return null
    }

    /** Asks the relay about the household's telly Plus, or about the one being bought for. */
    suspend fun refreshPlus() {
        val config = _sync.value.config ?: return linkPaid()
        val plus = runCatching { container.syncClient.plus(config.relay, SyncCrypto.deriveKeys(config.code), config.device) }.getOrNull() ?: return
        if (_sync.value.config != config) return
        val was = _sync.value.plus
        _sync.value = _sync.value.copy(plus = plus)
        // Just bought (on a phone, from this TV's QR code): sync straight away.
        if (plus.until != null && was?.until == null) syncNow(force = true)
    }

    /**
     * A checkout link for telly Plus, for this household. Throws a readable error. A TV with no
     * household yet makes one for the purchase, out of sight: it's linked once it's paid for.
     */
    suspend fun plusCheckout(): String {
        val config = _sync.value.config ?: container.syncSettings.loadPending()
            ?: SyncConfig(SyncCrypto.newCode(), SyncCrypto.newDeviceId(), SyncSettings.RELAY).also { container.syncSettings.savePending(it) }
        return container.syncClient.checkout(config.relay, SyncCrypto.deriveKeys(config.code))
    }

    /** The household being bought for has telly Plus now: link it, and sync straight away. */
    private suspend fun linkPaid() {
        val pending = container.syncSettings.loadPending() ?: return
        val plus = runCatching { container.syncClient.plus(pending.relay, SyncCrypto.deriveKeys(pending.code), pending.device) }.getOrNull() ?: return
        if (plus.until == null || _sync.value.config != null) return
        forgetUnlinkedClears()
        container.syncSettings.save(pending)
        container.syncSettings.clearPending()
        _sync.value = SyncStatus(pending, plus = plus)
        _syncUnlocked.value = true
        syncNow(force = true)
    }

    /**
     * About to link: a clear made before (or in another household) was this device's own, so it's
     * forgotten rather than shared, which would empty every linked device's Continue watching.
     */
    private fun forgetUnlinkedClears() {
        val app = getApplication<Application>()
        for (saved in _providers.value) {
            if (saved.id == _activeId.value) container.lastWatched.forgetClear() else LastWatchedStore(app, saved.id).forgetClear()
        }
    }

    // ---- Joining, and telly Plus after the first watch ----

    /** What a phone left for one of this device's join QR codes, once; null while there's nothing yet. */
    suspend fun collectJoin(join: SyncJoin): SyncJoin.Message? = container.syncClient.collectJoin(SyncSettings.RELAY, join)

    /**
     * A provider (and perhaps a link code) a phone sent to the first run's join screen, on its way
     * to setup's summary. Held in memory only, never saved, and taken once.
     */
    private val _received = MutableStateFlow<SyncJoin.Message?>(null)
    val received: StateFlow<SyncJoin.Message?> = _received

    fun receive(message: SyncJoin.Message) {
        _received.value = message
    }

    fun takeReceived() {
        _received.value = null
    }

    /**
     * Settings → Set up a TV: leaves this household's link code ([link]) and/or a saved provider in
     * a TV's join box. The provider's login is read from the store only now. Throws a readable error.
     */
    suspend fun sendToTv(join: SyncJoin, link: Boolean, providerId: String?) {
        val code = if (link) _sync.value.config?.code ?: throw SyncException("This device isn't linked for sync any more.") else null
        val provider = providerId?.let { id ->
            val saved = container.providerStore.loadAll().firstOrNull { it.id == id }?.provider ?: throw SyncException("That provider has been removed.")
            SyncJoin.sendable(saved) ?: throw SyncException("That provider's details are too long to send to a TV.")
        }
        if (code == null && provider == null) throw SyncException("Choose what to send.")
        container.syncClient.sendJoin(SyncSettings.RELAY, join, code, provider)
    }

    private var playerOpenedAt: Long? = null

    /** Set once, after the first proper watch: telly Plus is offered over Home. */
    private val _plusOffer = MutableStateFlow(false)
    val plusOffer: StateFlow<Boolean> = _plusOffer

    fun playerOpened() {
        if (playerOpenedAt == null) playerOpenedAt = System.currentTimeMillis()
    }

    /**
     * Back from the player: the first time that was a proper watch (five minutes or more), telly
     * Plus is offered, once. After "Not now" it's only in Settings → Sync. Like Sync, it waits for
     * the hidden switch until telly Plus is on sale for everyone.
     */
    fun playerClosed() {
        checkPlusReminder()
        val opened = playerOpenedAt ?: return
        playerOpenedAt = null
        val settings = container.syncSettings
        if (!offersPlus(System.currentTimeMillis() - opened, _syncUnlocked.value, _sync.value.plus?.until != null, settings.plusOffered)) return
        viewModelScope.launch {
            // A linked household's telly Plus isn't asked about at launch: ask now, before offering it.
            if (_sync.value.config != null) refreshPlus()
            if (mayHavePlus(_sync.value.config != null, _sync.value.plus)) return@launch
            val onSale = _sync.value.plus?.onSale ?: container.syncClient.onSale(SyncSettings.RELAY)
            if (!onSale || settings.plusOffered) return@launch
            settings.plusOffered = true
            settings.plusOfferedAt = System.currentTimeMillis()
            _plusOffer.value = true
        }
    }

    fun closePlusOffer() {
        _plusOffer.value = false
    }

    /** Home's one reminder of telly Plus, a few days after it was first offered. */
    private val _plusReminder = MutableStateFlow(false)
    val plusReminder: StateFlow<Boolean> = _plusReminder

    // At launch: here, not in the first init, which runs before the line above.
    init {
        checkPlusReminder()
        viewModelScope.launch {
            // Paid on a phone while telly was closed: link the household now. A linked one is asked
            // about its telly Plus, so the reminder knows whether it's needed.
            if (_sync.value.config == null) linkPaid() else refreshPlus()
            checkPlusReminder()
        }
    }

    /** Whether Home's reminder is due now (at launch, and coming back from the player). */
    fun checkPlusReminder() {
        val s = container.syncSettings
        _plusReminder.value = plusReminderDue(System.currentTimeMillis(), s.plusOfferedAt, s.plusReminderClosed, _syncUnlocked.value, mayHavePlus(_sync.value.config != null, _sync.value.plus))
    }

    /** The reminder's "See telly Plus": the same offer as after the first watch. */
    fun seePlus() {
        _plusOffer.value = true
    }

    fun closePlusReminder() {
        container.syncSettings.plusReminderClosed = true
        _plusReminder.value = false
    }

    /** Shows or hides Settings → Sync. Returns whether it's now shown. Hiding never unlinks a linked device. */
    fun toggleSyncUnlocked(): Boolean {
        val shown = !_syncUnlocked.value || _sync.value.config != null
        container.syncSettings.unlocked = shown
        _syncUnlocked.value = shown
        return shown
    }

    /** Takes this device out of sync: its copy leaves the relay; the other devices keep theirs. */
    fun stopSync() {
        val config = _sync.value.config ?: return
        container.syncSettings.clear()
        _sync.value = SyncStatus()
        viewModelScope.launch {
            runCatching { container.syncClient.leave(config.relay, SyncCrypto.deriveKeys(config.code), config.device) }
        }
    }

    /** After small changes (My List, removals): soon, but once for a burst of them. */
    private fun syncSoon() {
        syncSoonJob?.cancel()
        syncSoonJob = viewModelScope.launch {
            delay(3_000)
            syncNow(force = true)
        }
    }

    /**
     * Fetches the other devices' changes, takes in what's newer and shares the result. Runs on
     * start, when telly comes back to the front (including from the player) and after changes;
     * never during playback, which happens in another activity.
     */
    /**
     * On opening, and coming back to the front: other devices' changes first, so the episode check
     * after them counts episodes watched there.
     */
    fun syncThenCheck() {
        viewModelScope.launch {
            val status = _sync.value
            val config = status.config
            if (config != null && System.currentTimeMillis() - (status.lastSyncedAt ?: 0) >= SYNC_GAP_MS) runSync(config)
            checkForNewEpisodes()
        }
    }

    fun syncNow(force: Boolean = false) {
        val status = _sync.value
        val config = status.config ?: return
        if (!force && System.currentTimeMillis() - (status.lastSyncedAt ?: 0) < SYNC_GAP_MS) return
        viewModelScope.launch { runSync(config) }
    }

    /** One provider's records, for sync: the provider in use's live ones, any other's as saved. */
    private class Records(
        val id: String, val progress: WatchProgressStore, val history: LastWatchedStore, val favourites: FavouritesStore, val watched: WatchedStore,
        val categories: CategoryStore,
    ) {
        fun local() = SyncLocal.Local(
            progress.all(), history.history.value, favourites.keys.value, favourites.changes, history.removed, history.cleared,
            watched.marks.value.mapValues { (_, m) -> SyncWatched(m.at, m.on, m.episode) },
            categories.stored().entries.associate { (kind, p) -> kind.wire to SyncArrangement(p.pinned, p.hidden.toList(), p.at) },
        )

        /** Arrangements sync brought that are newer than this device's. */
        fun takeCategories(next: Map<String, SyncArrangement>) {
            val mine = categories.stored()
            categories.replace(
                CategoryKind.entries.mapNotNull { kind ->
                    val a = next[kind.wire] ?: return@mapNotNull null
                    if (a.at <= (mine[kind]?.at ?: -1)) return@mapNotNull null
                    kind to CategoryPrefs(a.pinned, a.hidden.toSet() - a.pinned.toSet(), a.at)
                }.toMap(),
            )
        }
    }

    /**
     * Each saved provider's records travel in their own section, matched to other devices' by
     * provider tag. The provider in use takes in everything; the others take in progress, My List
     * and removals now, and Continue watching when they're next in use (resolving it needs their
     * lists). Provider logins never travel: each device signs in to its providers itself.
     */
    private suspend fun runSync(config: SyncConfig): String? {
        if (!syncing.tryLock()) return null
        try {
            val providers = _providers.value
            // Without a provider there's nothing to sync.
            if (providers.isEmpty()) return null
            _sync.value = _sync.value.copy(busy = true, error = null)
            val app = getApplication<Application>()
            val keys = SyncCrypto.deriveKeys(config.code)
            val active = _activeId.value
            val records = providers.associate { saved ->
                SyncCrypto.providerTag(keys, saved.provider.syncIdentity) to
                    if (saved.id == active) Records(saved.id, container.watchProgress, container.lastWatched, container.favourites, container.watched, container.categories)
                    else Records(saved.id, WatchProgressStore(app, saved.id), LastWatchedStore(app, saved.id), FavouritesStore(app, saved.id), WatchedStore(app, saved.id), CategoryStore(app, saved.id))
            }
            val locals = records.mapValues { it.value.local() }
            // A version 1 parcel doesn't say whose it is, so it's read as this device's provider only
            // when there's just the one. With several, it's ignored: taken as the provider in use, an
            // older device's My List would turn up under every provider switched to.
            val current = records.entries.singleOrNull()?.key
            val now = System.currentTimeMillis()
            val own = SyncBundle(now, locals.mapValues { SyncLocal.toParcel(it.value, now) })
            val merged = container.syncClient.syncOnce(config.relay, keys, config.device, own, current, now)
            if (_sync.value.config != config) return null
            for ((tag, r) in records) {
                val section = merged.sections[tag] ?: continue
                val isActive = r.id == _activeId.value
                val next = SyncLocal.apply(locals.getValue(tag), section, MAX_HISTORY) { if (isActive) resolve(it) else null }
                // A switch of provider meanwhile: these are no longer the records in use.
                if (r.id == active && !isActive) continue
                if (_providers.value.none { it.id == r.id }) continue
                r.progress.replace(next.progress)
                r.history.replace(next.history, next.removed, next.cleared)
                r.favourites.replace(next.favourites, next.listChanges)
                r.watched.replace(next.watched.mapValues { (_, w) -> WatchedStore.Mark(w.at, w.on, w.episode) })
                r.takeCategories(next.categories)
                // A series watched to the end on another device is recorded here without waiting for a refresh.
                if (isActive) SyncLocal.seriesChanged(locals.getValue(tag), next).takeIf { it.isNotEmpty() }?.let(::checkForNewEpisodes)
            }
            _sync.value = _sync.value.copy(busy = false, lastSyncedAt = System.currentTimeMillis())
            return null
        } catch (e: CancellationException) {
            _sync.value = _sync.value.copy(busy = false)
            throw e
        } catch (e: Exception) {
            val message = (e as? SyncException)?.message ?: "Couldn't sync: ${e.javaClass.simpleName}"
            _sync.value = _sync.value.copy(busy = false, error = message)
            return message
        } finally {
            syncing.unlock()
        }
    }

    /** A shared history entry as one this device can play, from its own lists and login. */
    private suspend fun resolve(e: SyncEntry): LastWatchedStore.LastWatched? {
        fun entry(heading: String, live: Boolean, playlist: List<Channel>, index: Int, seriesId: String? = null) =
            LastWatchedStore.LastWatched(
                heading, live, index,
                playlist.map { LastWatchedStore.Item(it.id, it.name, it.group, it.logoUrl, it.streamUrl) },
                seriesId, e.at,
            )
        return when (e.kind) {
            SyncEntry.Kind.FILM -> {
                val films = (_films.value as? Load.Done)?.value ?: return null
                films.firstNotNullOfOrNull { g -> g.channels.firstOrNull { it.id == e.id } }
                    ?.let { entry(LastWatchedStore.FILM, false, listOf(it), 0) }
            }
            SyncEntry.Kind.LIVE -> {
                val live = (_state.value as? UiState.Ready)?.live ?: return null
                val group = live.firstOrNull { g -> g.channels.any { it.id == e.id } } ?: return null
                entry("Live TV", true, group.channels, group.channels.indexOfFirst { it.id == e.id })
            }
            SyncEntry.Kind.SERIES -> {
                val provider = xtream() ?: return null
                val show = (_series.value as? Load.Done)?.value?.firstNotNullOfOrNull { g -> g.series.firstOrNull { it.id == e.series } }
                    ?: return null
                val saved = runCatching { repo.seriesData(provider, show, Source.CACHE) }.getOrNull()
                // A copy saved before that episode arrived doesn't have it: the series is fetched again.
                val data = saved?.takeIf { d -> d.seasons.any { s -> s.episodes.any { it.id == e.id } } }
                    ?: runCatching { repo.seriesData(provider, show, Source.NETWORK) }.getOrNull()
                    ?: saved
                    ?: return null
                data.seasons.firstNotNullOfOrNull { season ->
                    season.episodes.indexOfFirst { it.id == e.id }.takeIf { it >= 0 }?.let { entry(show.name, false, season.episodes, it, show.id) }
                }
            }
        }
    }

    /** Fetches the subscription's details afresh (Settings shows them; cheap: one small request). */
    fun loadAccount() {
        val provider = xtream() ?: return
        if (_account.value !is Load.Done) _account.value = Load.Loading
        viewModelScope.launch {
            _account.value = try {
                Load.Done(repo.account(provider))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                (_account.value as? Load.Done) ?: Load.Failed("Couldn't reach your provider just now.")
            }
        }
    }

    /** Once a day while the device is nearly full, which makes streams stutter: "Your Fire TV is nearly full (320 MB free)…". */
    private fun remindIfNearlyFull() {
        val app = getApplication<Application>()
        val text = StallAdvice.storageReminder(DeviceHealth.freeBytes(app), DeviceHealth.isFireTv) ?: return
        val prefs = app.getSharedPreferences("device", Context.MODE_PRIVATE)
        val today = System.currentTimeMillis() / DAY_MS
        if (prefs.getLong("storageRemindedDay", -1) == today) return
        prefs.edit().putLong("storageRemindedDay", today).apply()
        Toast.makeText(app, text, Toast.LENGTH_LONG).show()
    }

    /** Once a day, in the last week of a subscription: "Your subscription ends in 3 days". */
    private fun remindIfExpiring() {
        val provider = xtream() ?: return
        val prefs = getApplication<Application>().getSharedPreferences("account", Context.MODE_PRIVATE)
        val today = System.currentTimeMillis() / DAY_MS
        if (prefs.getLong("remindedDay", -1) == today) return
        viewModelScope.launch {
            val account = runCatching { repo.account(provider) }.getOrNull() ?: return@launch
            _account.value = Load.Done(account)
            val days = account.expiresAtMs?.let { AccountText.daysLeft(it, System.currentTimeMillis()) } ?: return@launch
            if (days !in 0..7) return@launch
            prefs.edit().putLong("remindedDay", today).apply()
            Toast.makeText(getApplication(), AccountText.reminder(days), Toast.LENGTH_LONG).show()
        }
    }

    fun closeSeries() {
        _seriesDetail.value = null
    }

    private fun <T> loadSection(
        target: MutableStateFlow<Load<T>>,
        force: Boolean,
        block: suspend (Provider.Xtream, Source, Boolean) -> T?,
    ) {
        val provider = xtream() ?: return
        if (!force && (target.value is Load.Loading || target.value is Load.Done)) return
        val gen = generation
        target.value = Load.Loading
        viewModelScope.launch {
            // The saved copy first (quick), then the provider's latest after any other download.
            val cached = savedCopies.withLock { if (gen == generation) runCatching { block(provider, Source.CACHE, false) }.getOrNull() else null }
            if (cached != null && gen == generation) target.value = Load.Done(cached)
            heavy.withLock {
                if (gen != generation) return@withLock
                refreshing {
                    // Null (nothing to do) when it's the saved list already showing, unchanged.
                    val result = try {
                        block(provider, Source.NETWORK, cached != null)?.let { Load.Done(it) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (cached == null) Load.Failed(e.message ?: e.javaClass.simpleName) else null
                    }
                    if (result != null && gen == generation) target.value = result
                }
            }
        }
    }

    private inline fun refreshing(block: () -> Unit) {
        _updating.value++
        try {
            block()
        } finally {
            _updating.value--
        }
    }

    private fun xtream(): Provider.Xtream? = (_state.value as? UiState.Ready)?.provider as? Provider.Xtream

    private fun resetCatalogues() {
        generation++
        _account.value = Load.Idle
        _films.value = Load.Idle
        _series.value = Load.Idle
        _seriesDetail.value = null
        _filmDetail.value = null
    }

    /** Debug builds only: a test provider from provider.local.properties, shown pre-filled but not auto-connected. */
    private fun devProvider(): Provider? {
        if (!BuildConfig.DEBUG) return null
        val name = BuildConfig.DEV_PROVIDER_NAME.ifBlank { "Test provider" }
        val cleartext = BuildConfig.DEV_PROVIDER_ALLOWCLEARTEXT.toBoolean()
        return when (BuildConfig.DEV_PROVIDER_TYPE) {
            "xtream" -> Provider.Xtream(
                name, BuildConfig.DEV_PROVIDER_SERVER, BuildConfig.DEV_PROVIDER_USERNAME, BuildConfig.DEV_PROVIDER_PASSWORD, cleartext,
            ).takeIf { it.server.isNotBlank() }
            "m3u" -> Provider.M3u(name, BuildConfig.DEV_PROVIDER_URL, cleartext).takeIf { it.url.isNotBlank() }
            else -> null
        }
    }
}

private const val DAY_MS = 24L * 60 * 60 * 1000

/** Coming back to telly syncs at most this often. */
private const val SYNC_GAP_MS = 60_000L

/** Continue watching keeps this many entries (as LastWatchedStore does). */
private const val MAX_HISTORY = 20
