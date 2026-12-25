package org.jethavanarama.dhammasermons.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.google.firebase.analytics.FirebaseAnalytics
import android.os.Bundle
import org.jethavanarama.dhammasermons.DhammaApp
import org.jethavanarama.dhammasermons.data.db.AppDatabase
import org.jethavanarama.dhammasermons.data.db.PlaylistEntity
import org.jethavanarama.dhammasermons.data.db.PlaylistSermonCrossRef
import org.jethavanarama.dhammasermons.data.db.SermonEntity
import org.jethavanarama.dhammasermons.data.downloader.ActiveDownloadItem
import org.jethavanarama.dhammasermons.data.downloader.SermonDownloadManager
import org.jethavanarama.dhammasermons.data.extractor.JethavanaramaExtractor
import org.jethavanarama.dhammasermons.data.extractor.PahuraYouTubeExtractor
import org.jethavanarama.dhammasermons.data.model.DownloadState
import org.jethavanarama.dhammasermons.data.model.Language
import org.jethavanarama.dhammasermons.data.model.PaginatedSermons
import org.jethavanarama.dhammasermons.data.model.Sermon
import org.jethavanarama.dhammasermons.data.model.SermonCategory
import org.jethavanarama.dhammasermons.data.model.Thero
import org.jethavanarama.dhammasermons.data.model.DhammapadaKatha
import org.jethavanarama.dhammasermons.data.model.DhammapadaVagga
import org.jethavanarama.dhammasermons.data.model.TripitakaNode
import org.jethavanarama.dhammasermons.data.model.TripitakaVaggaContent
import org.jethavanarama.dhammasermons.data.repository.DhammapadaRepository
import org.jethavanarama.dhammasermons.data.repository.TripitakaRepository
import org.jethavanarama.dhammasermons.player.AudioPlayerManager
import org.jethavanarama.dhammasermons.player.PlayerUiState
import org.jethavanarama.dhammasermons.ui.i18n.AppLanguage
import org.jethavanarama.dhammasermons.ui.i18n.getStrings
import org.jethavanarama.dhammasermons.ui.theme.ThemeMode

@UnstableApi
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as DhammaApp
    val playerManager: AudioPlayerManager = app.playerManager
    val downloadManager: SermonDownloadManager = app.downloadManager
    private val db = AppDatabase.getDatabase(application)
    private val sermonDao = db.sermonDao()
    private val playlistDao = db.playlistDao()
    private val prefs = application.getSharedPreferences("panchaya_settings", android.content.Context.MODE_PRIVATE)
    private val analytics by lazy {
        try {
            FirebaseAnalytics.getInstance(application)
        } catch (e: Exception) {
            null
        }
    }

    // Theme Mode
    private val _themeMode = MutableStateFlow(
        try {
            val saved = prefs.getString("theme_mode", ThemeMode.LIGHT_KYOTO.name)
            ThemeMode.valueOf(saved ?: ThemeMode.LIGHT_KYOTO.name)
        } catch (e: Exception) {
            ThemeMode.LIGHT_KYOTO
        }
    )
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        prefs.edit().putString("theme_mode", mode.name).apply()
        try {
            val bundle = Bundle().apply { putString("theme", mode.name) }
            analytics?.logEvent("change_theme", bundle)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    // App Interface Language (Sinhala, English, German, Hindi, Tamil)
    private val _appLanguage = MutableStateFlow(
        try {
            val saved = prefs.getString("app_language", AppLanguage.SINHALA.name)
            AppLanguage.valueOf(saved ?: AppLanguage.SINHALA.name)
        } catch (e: Exception) {
            AppLanguage.SINHALA
        }
    )
    val appLanguage: StateFlow<AppLanguage> = _appLanguage.asStateFlow()

    fun setAppLanguage(language: AppLanguage) {
        _appLanguage.value = language
        prefs.edit().putString("app_language", language.name).apply()
        try {
            val bundle = Bundle().apply { putString("language", language.name) }
            analytics?.logEvent("change_language", bundle)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    // Save downloads as public MP3 (Default: true)
    private val _saveDownloadsAsMp3 = MutableStateFlow(
        prefs.getBoolean("save_downloads_as_mp3", true)
    )
    val saveDownloadsAsMp3: StateFlow<Boolean> = _saveDownloadsAsMp3.asStateFlow()

    fun setSaveDownloadsAsMp3(enabled: Boolean) {
        _saveDownloadsAsMp3.value = enabled
        prefs.edit().putBoolean("save_downloads_as_mp3", enabled).apply()
    }

    private val jethavanaramaExtractor = JethavanaramaExtractor()
    private val pahuraExtractor = PahuraYouTubeExtractor()

    // Player state
    val playerState: StateFlow<PlayerUiState> = playerManager.uiState
    val downloadStates: StateFlow<Map<String, DownloadState>> = downloadManager.downloadStates
    val activeDownloads: StateFlow<List<ActiveDownloadItem>> = downloadManager.activeDownloads

    // Home feed
    private val _homeSermons = MutableStateFlow<List<Sermon>>(emptyList())
    val homeSermons: StateFlow<List<Sermon>> = _homeSermons.asStateFlow()

    // Jethavanarama State & Pagination
    private val _jethavanaramaPaginated = MutableStateFlow(PaginatedSermons(emptyList()))
    val jethavanaramaPaginated: StateFlow<PaginatedSermons> = _jethavanaramaPaginated.asStateFlow()

    // Pahura State & Pagination
    private val _pahuraPaginated = MutableStateFlow(PaginatedSermons(emptyList()))
    val pahuraPaginated: StateFlow<PaginatedSermons> = _pahuraPaginated.asStateFlow()

    // Pahura Shorts State & Pagination
    private val _shortsPaginated = MutableStateFlow(PaginatedSermons(emptyList()))
    val shortsPaginated: StateFlow<PaginatedSermons> = _shortsPaginated.asStateFlow()

    private val _isHomeLoading = MutableStateFlow(false)
    val isHomeLoading: StateFlow<Boolean> = _isHomeLoading.asStateFlow()

    private val _isJethavanaramaLoading = MutableStateFlow(false)
    val isJethavanaramaLoading: StateFlow<Boolean> = _isJethavanaramaLoading.asStateFlow()

    private val _isPahuraLoading = MutableStateFlow(false)
    val isPahuraLoading: StateFlow<Boolean> = _isPahuraLoading.asStateFlow()

    private val _isShortsLoading = MutableStateFlow(false)
    val isShortsLoading: StateFlow<Boolean> = _isShortsLoading.asStateFlow()

    // Filters for Jethavanarama
    val categories: List<SermonCategory> = jethavanaramaExtractor.defaultCategories
    val theros: List<Thero> = jethavanaramaExtractor.theros

    private val _selectedCategory = MutableStateFlow<SermonCategory?>(categories.firstOrNull())
    val selectedCategory: StateFlow<SermonCategory?> = _selectedCategory.asStateFlow()

    private val _selectedThero = MutableStateFlow<Thero?>(null)
    val selectedThero: StateFlow<Thero?> = _selectedThero.asStateFlow()

    private val _selectedLanguage = MutableStateFlow(Language.SINHALA)
    val selectedLanguage: StateFlow<Language> = _selectedLanguage.asStateFlow()

    // Offline downloads flow from Room DB
    val downloadedSermons: StateFlow<List<Sermon>> = sermonDao.getDownloadedSermons()
        .map { list -> list.map { it.toDomain() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Playlists flow from Room DB
    val playlists: StateFlow<List<PlaylistEntity>> = playlistDao.getPlaylists()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _storageUsedBytes = MutableStateFlow(0L)
    val storageUsedBytes: StateFlow<Long> = _storageUsedBytes.asStateFlow()

    // Dhammapada State
    val dhammapadaRepo = DhammapadaRepository(application)
    private val _dhammapadaVaggas = MutableStateFlow<List<DhammapadaVagga>>(emptyList())
    val dhammapadaVaggas: StateFlow<List<DhammapadaVagga>> = _dhammapadaVaggas.asStateFlow()

    private val _selectedDhammapadaVagga = MutableStateFlow<DhammapadaVagga?>(null)
    val selectedDhammapadaVagga: StateFlow<DhammapadaVagga?> = _selectedDhammapadaVagga.asStateFlow()

    private val _dhammapadaSearchQuery = MutableStateFlow("")
    val dhammapadaSearchQuery: StateFlow<String> = _dhammapadaSearchQuery.asStateFlow()

    private val _dhammapadaSearchResults = MutableStateFlow<List<DhammapadaKatha>>(emptyList())
    val dhammapadaSearchResults: StateFlow<List<DhammapadaKatha>> = _dhammapadaSearchResults.asStateFlow()

    private val _isDhammapadaLoading = MutableStateFlow(false)
    val isDhammapadaLoading: StateFlow<Boolean> = _isDhammapadaLoading.asStateFlow()

    fun selectDhammapadaVagga(vagga: DhammapadaVagga?) {
        _selectedDhammapadaVagga.value = vagga
    }

    fun setDhammapadaSearchQuery(query: String) {
        _dhammapadaSearchQuery.value = query
        if (query.isBlank()) {
            _dhammapadaSearchResults.value = emptyList()
        } else {
            viewModelScope.launch {
                _dhammapadaSearchResults.value = dhammapadaRepo.search(query)
            }
        }
    }

    fun loadDhammapada() {
        viewModelScope.launch {
            _isDhammapadaLoading.value = true
            val list = dhammapadaRepo.getVaggas()
            _dhammapadaVaggas.value = list
            _isDhammapadaLoading.value = false
        }
    }

    // Tripitaka State & Repository
    val tripitakaRepo = TripitakaRepository(application)
    private val _tripitakaPitakas = MutableStateFlow<List<TripitakaNode>>(emptyList())
    val tripitakaPitakas: StateFlow<List<TripitakaNode>> = _tripitakaPitakas.asStateFlow()

    private val _selectedPitaka = MutableStateFlow<TripitakaNode?>(null)
    val selectedPitaka: StateFlow<TripitakaNode?> = _selectedPitaka.asStateFlow()

    private val _selectedTripitakaBook = MutableStateFlow<TripitakaNode?>(null)
    val selectedTripitakaBook: StateFlow<TripitakaNode?> = _selectedTripitakaBook.asStateFlow()

    private val _selectedTripitakaVagga = MutableStateFlow<TripitakaNode?>(null)
    val selectedTripitakaVagga: StateFlow<TripitakaNode?> = _selectedTripitakaVagga.asStateFlow()

    private val _tripitakaContent = MutableStateFlow<TripitakaVaggaContent?>(null)
    val tripitakaContent: StateFlow<TripitakaVaggaContent?> = _tripitakaContent.asStateFlow()

    private val _isTripitakaLoading = MutableStateFlow(false)
    val isTripitakaLoading: StateFlow<Boolean> = _isTripitakaLoading.asStateFlow()

    private val _tripitakaSearchQuery = MutableStateFlow("")
    val tripitakaSearchQuery: StateFlow<String> = _tripitakaSearchQuery.asStateFlow()

    private val _tripitakaSearchResults = MutableStateFlow<List<TripitakaNode>>(emptyList())
    val tripitakaSearchResults: StateFlow<List<TripitakaNode>> = _tripitakaSearchResults.asStateFlow()

    fun loadTripitaka() {
        if (_tripitakaPitakas.value.isNotEmpty()) return
        viewModelScope.launch {
            _isTripitakaLoading.value = true
            val pitakas = tripitakaRepo.getPitakas()
            _tripitakaPitakas.value = pitakas
            if (pitakas.isNotEmpty() && _selectedPitaka.value == null) {
                // Default to Sutta Pitaka (index 1) if available, else first
                _selectedPitaka.value = if (pitakas.size > 1) pitakas[1] else pitakas.first()
            }
            _isTripitakaLoading.value = false
        }
    }

    fun selectPitaka(pitaka: TripitakaNode?) {
        _selectedPitaka.value = pitaka
        _selectedTripitakaBook.value = null
        _selectedTripitakaVagga.value = null
        _tripitakaContent.value = null
    }

    fun selectTripitakaBook(book: TripitakaNode?) {
        _selectedTripitakaBook.value = book
        _selectedTripitakaVagga.value = null
        _tripitakaContent.value = null
    }

    fun selectTripitakaVagga(vagga: TripitakaNode?) {
        _selectedTripitakaVagga.value = vagga
        _tripitakaContent.value = null
        if (vagga != null) {
            viewModelScope.launch {
                _isTripitakaLoading.value = true
                val result = tripitakaRepo.getVaggaContent(vagga)
                _tripitakaContent.value = result.getOrNull()
                _isTripitakaLoading.value = false
            }
        }
    }

    fun setTripitakaSearchQuery(query: String) {
        _tripitakaSearchQuery.value = query
        if (query.isBlank()) {
            _tripitakaSearchResults.value = emptyList()
        } else {
            viewModelScope.launch {
                _tripitakaSearchResults.value = tripitakaRepo.searchSuttas(query)
            }
        }
    }

    init {
        playerManager.ensureServiceStarted()
        refreshAllFeeds(forceNetworkRefresh = false)
        loadDhammapada()
        loadTripitaka()
        updateStorageUsage()

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val currentPlaylists = playlistDao.getPlaylists().first()
                val legacyExampleNames = setOf(
                    "භාවනා වැඩසටහන්", "Meditation Programs",
                    "මහා දේශනා", "Great Sermons",
                    "දිනපතා ශ්‍රවණයට", "Daily Listening"
                )
                // Remove legacy example playlists if any exist
                for (pl in currentPlaylists) {
                    if (legacyExampleNames.contains(pl.name.trim())) {
                        playlistDao.deletePlaylist(pl.id)
                    }
                }
                val updatedPlaylists = playlistDao.getPlaylists().first()
                if (updatedPlaylists.isEmpty()) {
                    playlistDao.insertPlaylist(
                        PlaylistEntity(
                            name = "Playlist 1",
                            description = "",
                            iconName = "dhamma_wheel",
                            colorAccentHex = "#D97706"
                        )
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun refreshAllFeeds(forceNetworkRefresh: Boolean = false) {
        if (forceNetworkRefresh) {
            jethavanaramaExtractor.clearCache()
            pahuraExtractor.clearCache()
        }
        loadHomeFeed()
        loadJethavanaramaSermons(page = _jethavanaramaPaginated.value.currentPage.coerceAtLeast(1))
        loadPahuraSermons(page = _pahuraPaginated.value.currentPage.coerceAtLeast(1), forceRefresh = forceNetworkRefresh)
        loadPahuraShorts(page = _shortsPaginated.value.currentPage.coerceAtLeast(1), forceRefresh = forceNetworkRefresh)
    }

    fun loadHomeFeed() {
        viewModelScope.launch(Dispatchers.IO) {
            _isHomeLoading.value = true
            try {
                val jethLatest = jethavanaramaExtractor.fetchLatestSermons()
                val pahuraLatest = pahuraExtractor.fetchChannelSermons(1, forceRefresh = true).sermons

                val combined = mutableListOf<Sermon>()
                val maxLen = maxOf(jethLatest.size, pahuraLatest.size)
                for (i in 0 until maxLen) {
                    if (i < jethLatest.size) combined.add(jethLatest[i])
                    if (i < pahuraLatest.size) combined.add(pahuraLatest[i])
                }
                _homeSermons.value = combined
                resolveMissingHomeDurations(combined)
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                _isHomeLoading.value = false
            }
        }
    }

    fun loadJethavanaramaSermons(page: Int = 1) {
        viewModelScope.launch(Dispatchers.IO) {
            _isJethavanaramaLoading.value = true
            try {
                val cat = _selectedCategory.value
                val thero = _selectedThero.value
                val lang = _selectedLanguage.value

                val isAllCat = cat == null || cat.id == "all" || cat.id == "/sermons/sinhala"

                val result = if (thero != null) {
                    jethavanaramaExtractor.searchSermons(
                        theroId = thero.id,
                        categoryId = if (isAllCat) "" else cat!!.id,
                        page = page,
                        language = lang
                    )
                } else {
                    if (isAllCat) {
                        jethavanaramaExtractor.fetchCategorySermons("all", page, lang)
                    } else {
                        jethavanaramaExtractor.fetchCategorySermons(cat!!.slug, page, lang)
                    }
                }
                _jethavanaramaPaginated.value = result
                resolveMissingJethavanaramaDurations(result)
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                _isJethavanaramaLoading.value = false
            }
        }
    }

    private fun resolveMissingJethavanaramaDurations(paginated: PaginatedSermons) {
        viewModelScope.launch(Dispatchers.IO) {
            val updatedSermons = paginated.sermons.map { sermon ->
                if (sermon.durationSeconds == 0L && !sermon.youtubeVideoId.isNullOrBlank()) {
                    val sec = jethavanaramaExtractor.resolveDurationSeconds(sermon.youtubeVideoId)
                    if (sec > 0L) sermon.copy(durationSeconds = sec) else sermon
                } else sermon
            }
            if (_jethavanaramaPaginated.value.currentPage == paginated.currentPage) {
                _jethavanaramaPaginated.value = _jethavanaramaPaginated.value.copy(sermons = updatedSermons)
            }
        }
    }

    private fun resolveMissingHomeDurations(sermons: List<Sermon>) {
        viewModelScope.launch(Dispatchers.IO) {
            val updated = sermons.map { sermon ->
                if (sermon.durationSeconds == 0L && !sermon.youtubeVideoId.isNullOrBlank()) {
                    val sec = jethavanaramaExtractor.resolveDurationSeconds(sermon.youtubeVideoId)
                    if (sec > 0L) sermon.copy(durationSeconds = sec) else sermon
                } else sermon
            }
            _homeSermons.value = updated
        }
    }

    fun nextJethavanaramaPage() {
        val current = _jethavanaramaPaginated.value.currentPage
        if (_jethavanaramaPaginated.value.hasNextPage) {
            loadJethavanaramaSermons(current + 1)
        }
    }

    fun previousJethavanaramaPage() {
        val current = _jethavanaramaPaginated.value.currentPage
        if (current > 1) {
            loadJethavanaramaSermons(current - 1)
        }
    }

    fun loadPahuraSermons(page: Int = 1, forceRefresh: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            _isPahuraLoading.value = true
            try {
                val result = pahuraExtractor.fetchChannelSermons(page, forceRefresh = forceRefresh)
                _pahuraPaginated.value = result
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                _isPahuraLoading.value = false
            }
        }
    }

    fun refreshPahura() {
        viewModelScope.launch(Dispatchers.IO) {
            _isPahuraLoading.value = true
            try {
                pahuraExtractor.clearCache()
                val result = pahuraExtractor.fetchChannelSermons(1, forceRefresh = true)
                _pahuraPaginated.value = result
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                _isPahuraLoading.value = false
            }
        }
    }

    fun refreshShorts() {
        viewModelScope.launch(Dispatchers.IO) {
            _isShortsLoading.value = true
            try {
                pahuraExtractor.clearCache()
                val result = pahuraExtractor.fetchChannelShorts(1, forceRefresh = true)
                _shortsPaginated.value = result
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                _isShortsLoading.value = false
            }
        }
    }

    fun refreshJethavanarama() {
        jethavanaramaExtractor.clearCache()
        loadJethavanaramaSermons(page = _jethavanaramaPaginated.value.currentPage.coerceAtLeast(1))
    }

    fun nextPahuraPage() {
        val current = _pahuraPaginated.value.currentPage
        if (_pahuraPaginated.value.hasNextPage) {
            loadPahuraSermons(current + 1)
        }
    }

    fun previousPahuraPage() {
        val current = _pahuraPaginated.value.currentPage
        if (current > 1) {
            loadPahuraSermons(current - 1)
        }
    }

    fun loadPahuraShorts(page: Int = 1, forceRefresh: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            _isShortsLoading.value = true
            try {
                val result = pahuraExtractor.fetchChannelShorts(page, forceRefresh = forceRefresh)
                _shortsPaginated.value = result
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                _isShortsLoading.value = false
            }
        }
    }

    fun nextPahuraShortsPage() {
        val current = _shortsPaginated.value.currentPage
        if (_shortsPaginated.value.hasNextPage) {
            loadPahuraShorts(current + 1)
        }
    }

    fun previousPahuraShortsPage() {
        val current = _shortsPaginated.value.currentPage
        if (current > 1) {
            loadPahuraShorts(current - 1)
        }
    }

    fun selectCategory(category: SermonCategory) {
        _selectedCategory.value = category
        loadJethavanaramaSermons(page = 1)
    }

    fun selectThero(thero: Thero?) {
        _selectedThero.value = thero
        loadJethavanaramaSermons(page = 1)
    }

    fun selectLanguage(language: Language) {
        _selectedLanguage.value = language
        if (language != Language.SINHALA && _selectedCategory.value?.id != "all") {
            _selectedCategory.value = categories.firstOrNull()
        }
        loadJethavanaramaSermons(page = 1)
    }

    fun playSermon(sermon: Sermon, queue: List<Sermon> = emptyList()) {
        try {
            val bundle = Bundle().apply {
                putString("sermon_id", sermon.id)
                putString("sermon_title", sermon.title.take(100))
                putString("sermon_thero", sermon.thero.take(100))
                putString("sermon_source", sermon.source.name)
            }
            analytics?.logEvent("play_sermon", bundle)
        } catch (e: Exception) {
            e.printStackTrace()
        }
        playerManager.playSermon(sermon, queue)
    }

    fun playSermonById(sermonId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val allCurrent = _homeSermons.value + _jethavanaramaPaginated.value.sermons + _pahuraPaginated.value.sermons + _shortsPaginated.value.sermons
            val target = allCurrent.firstOrNull { it.id == sermonId }
            if (target != null) {
                withContext(Dispatchers.Main) {
                    playerManager.playSermon(target, allCurrent)
                }
            } else {
                val jethLatest = try { jethavanaramaExtractor.fetchLatestSermons() } catch (e: Exception) { emptyList() }
                val pahuraLatest = try { pahuraExtractor.fetchChannelSermons(1, forceRefresh = true).sermons } catch (e: Exception) { emptyList() }
                val combined = (jethLatest + pahuraLatest).distinctBy { it.id }
                val found = combined.firstOrNull { it.id == sermonId }
                if (found != null) {
                    withContext(Dispatchers.Main) {
                        playerManager.playSermon(found, combined)
                    }
                }
            }
        }
    }

    fun togglePlayPause() {
        playerManager.togglePlayPause()
    }

    fun dismissMiniPlayer() {
        playerManager.dismissMiniPlayer()
    }

    fun seekTo(positionMs: Long) {
        playerManager.seekTo(positionMs)
    }

    fun seekRelative(offsetMs: Long) {
        playerManager.seekRelative(offsetMs)
    }

    fun playNext() {
        playerManager.playNext()
    }

    fun playPrevious() {
        playerManager.playPrevious()
    }

    fun setPlaybackSpeed(speed: Float) {
        playerManager.setPlaybackSpeed(speed)
    }

    fun setSleepTimer(minutes: Int) {
        playerManager.setSleepTimer(minutes)
    }

    fun startDownload(sermon: Sermon) {
        try {
            val bundle = Bundle().apply {
                putString("sermon_id", sermon.id)
                putString("sermon_title", sermon.title.take(100))
                putString("sermon_thero", sermon.thero.take(100))
            }
            analytics?.logEvent("download_sermon", bundle)
        } catch (e: Exception) {
            e.printStackTrace()
        }
        downloadManager.startDownload(sermon)
        updateStorageUsage()
    }

    fun resumeDownload(sermon: Sermon) {
        downloadManager.resumeDownload(sermon)
        updateStorageUsage()
    }

    fun cancelDownload(sermonId: String) {
        downloadManager.cancelDownload(sermonId)
        updateStorageUsage()
    }

    fun deleteDownload(sermon: Sermon) {
        downloadManager.deleteDownload(sermon)
        updateStorageUsage()
    }

    fun updateStorageUsage() {
        viewModelScope.launch(Dispatchers.IO) {
            _storageUsedBytes.value = downloadManager.getStorageUsedBytes()
        }
    }

    // ==========================================
    // Playlist Management Methods
    // ==========================================

    fun getSermonsForPlaylist(playlistId: Long): Flow<List<Sermon>> {
        return playlistDao.getSermonsForPlaylist(playlistId).map { list ->
            list.map { it.toDomain() }
        }
    }

    fun getPlaylistById(playlistId: Long): Flow<PlaylistEntity?> {
        return playlistDao.getPlaylistById(playlistId)
    }

    fun getPlaylistsContainingSermon(sermonId: String): Flow<List<Long>> {
        return playlistDao.getPlaylistsContainingSermon(sermonId)
    }

    fun createPlaylist(
        name: String,
        description: String = "",
        iconName: String = "dhamma_wheel",
        colorAccentHex: String = "#D97706"
    ) {
        if (name.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val entity = PlaylistEntity(
                name = name.trim(),
                description = description.trim(),
                iconName = iconName,
                colorAccentHex = colorAccentHex
            )
            playlistDao.insertPlaylist(entity)
        }
    }

    fun updatePlaylist(
        id: Long,
        name: String,
        description: String,
        iconName: String,
        colorAccentHex: String
    ) {
        if (name.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val existing = playlistDao.getPlaylistByIdOnce(id) ?: return@launch
            val updated = existing.copy(
                name = name.trim(),
                description = description.trim(),
                iconName = iconName,
                colorAccentHex = colorAccentHex,
                updatedAt = System.currentTimeMillis()
            )
            playlistDao.updatePlaylist(updated)
        }
    }

    fun updatePlaylist(playlist: PlaylistEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            playlistDao.updatePlaylist(playlist)
        }
    }

    fun deletePlaylist(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            playlistDao.deletePlaylist(id)
        }
    }

    fun addSermonToPlaylist(playlistId: Long, sermon: Sermon) {
        viewModelScope.launch(Dispatchers.IO) {
            sermonDao.insertOrUpdate(SermonEntity.fromDomain(sermon))
            val maxOrder = playlistDao.getMaxOrderIndex(playlistId) ?: -1
            val crossRef = PlaylistSermonCrossRef(
                playlistId = playlistId,
                sermonId = sermon.id,
                orderIndex = maxOrder + 1
            )
            playlistDao.insertSermonCrossRef(crossRef)
            playlistDao.touchPlaylistUpdated(playlistId)
        }
    }

    fun removeSermonFromPlaylist(playlistId: Long, sermonId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            playlistDao.removeSermonFromPlaylist(playlistId, sermonId)
            playlistDao.touchPlaylistUpdated(playlistId)
        }
    }

    fun toggleSermonInPlaylist(playlistId: Long, sermon: Sermon, isCurrentlyIn: Boolean) {
        if (isCurrentlyIn) {
            removeSermonFromPlaylist(playlistId, sermon.id)
        } else {
            addSermonToPlaylist(playlistId, sermon)
        }
    }

    fun reorderSermonsInPlaylist(playlistId: Long, orderedSermonIds: List<String>) {
        viewModelScope.launch(Dispatchers.IO) {
            playlistDao.reorderSermons(playlistId, orderedSermonIds)
        }
    }

    fun playPlaylist(playlistId: Long, shuffle: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            val sermonEntities = playlistDao.getSermonsForPlaylistOnce(playlistId)
            val sermons = sermonEntities.map { it.toDomain() }
            if (sermons.isNotEmpty()) {
                val queue = if (shuffle) sermons.shuffled() else sermons
                withContext(Dispatchers.Main) {
                    playerManager.playSermon(queue.first(), queue)
                }
            }
        }
    }
}
