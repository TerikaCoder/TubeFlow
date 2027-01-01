package com.tubeflow.app

import android.app.Application
import com.tubeflow.app.data.database.TubeFlowDatabase
import com.tubeflow.app.data.extraction.PythonExecutor
import com.tubeflow.app.data.extraction.YtDlpClient
import com.tubeflow.app.data.repository.HistoryRepositoryImpl
import com.tubeflow.app.data.repository.PlaylistRepositoryImpl
import com.tubeflow.app.data.repository.SearchHistoryRepositoryImpl
import com.tubeflow.app.data.repository.SearchSuggestionsRepository
import com.tubeflow.app.domain.repository.SearchHistoryRepository
import com.tubeflow.app.data.repository.VideoRepositoryImpl
import com.tubeflow.app.data.settings.CookieStore
import com.tubeflow.app.data.settings.HomeFeedCache
import com.tubeflow.app.data.settings.SettingsRepository
import com.tubeflow.app.data.settings.SettingsRepositoryImpl
import com.tubeflow.app.download.DownloadManager
import com.tubeflow.app.domain.repository.HistoryRepository
import com.tubeflow.app.domain.repository.PlaylistRepository
import com.tubeflow.app.domain.repository.VideoRepository
import com.tubeflow.app.playback.startPlaybackManager
import com.tubeflow.app.ui.appearance.AppearanceManager
import androidx.appcompat.app.AppCompatDelegate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Application-level dependency container. Initialises the embedded Python/yt-dlp runtime,
 * Room database, repositories and the process-wide Media3 playback session.
 */
class TubeFlowApplication : Application() {

    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var database: TubeFlowDatabase
        private set

    lateinit var settingsRepository: SettingsRepository
        private set

    lateinit var cookieStore: CookieStore
        private set

    /** Embedded CPython interpreter used by the real yt-dlp extraction bridge. */
    lateinit var pythonInterpreter: PythonExecutor
        private set

    lateinit var ytDlpClient: YtDlpClient
        private set

    lateinit var videoRepository: VideoRepository
        private set

    lateinit var historyRepository: HistoryRepository
        private set

    lateinit var playlistRepository: PlaylistRepository
        private set

    lateinit var searchHistoryRepository: SearchHistoryRepository
        private set

    lateinit var suggestionsRepository: SearchSuggestionsRepository
        private set

    lateinit var downloadManager: DownloadManager
        private set

    lateinit var homeFeedCache: HomeFeedCache
        private set

    override fun onCreate() {
        super.onCreate()
        database = TubeFlowDatabase.getInstance(this)
        settingsRepository = SettingsRepositoryImpl(this)
        AppCompatDelegate.setDefaultNightMode(
            AppearanceManager.toNightMode(settingsRepository.current().themeMode)
        )
        cookieStore = CookieStore(this)
        pythonInterpreter = PythonExecutor(this)
        ytDlpClient = YtDlpClient(pythonInterpreter)
        videoRepository = VideoRepositoryImpl(ytDlpClient, settingsRepository)
        historyRepository = HistoryRepositoryImpl(database.historyDao())
        playlistRepository = PlaylistRepositoryImpl(database)
        searchHistoryRepository = SearchHistoryRepositoryImpl(database.searchHistoryDao())
        suggestionsRepository = SearchSuggestionsRepository()
        downloadManager = DownloadManager(this)
        homeFeedCache = HomeFeedCache(this)
        // Create /sdcard/Android/media/com.tubeflow.app/video as soon as the app starts so the
        // offline library location exists even before the first download.
        runCatching { downloadManager.storageDir() }

        // Defer non-visual service startup until after the first window has a chance to draw.
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            startPlaybackManager(this)
        }

        // Warm up CPython off the main thread at background priority so it does not compete
        // with the first UI frame on launch.
        applicationScope.launch {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            pythonInterpreter.initialize()
        }
    }
}
