package com.findvideo.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import com.findvideo.app.data.download.DownloadManager
import com.findvideo.app.data.local.AppDatabase
import com.findvideo.app.data.network.BackendApiClient
import com.findvideo.app.data.network.BilibiliDirectClient
import com.findvideo.app.data.network.XMediaResolver
import com.findvideo.app.data.prefs.BrowserDataStore
import com.findvideo.app.data.prefs.SettingsStore
import com.findvideo.app.data.storage.StorageManager

class FindVideoApp : Application(), ImageLoaderFactory {
    lateinit var settingsStore: SettingsStore
        private set
    lateinit var browserDataStore: BrowserDataStore
        private set
    lateinit var storageManager: StorageManager
        private set
    lateinit var database: AppDatabase
        private set
    lateinit var apiClient: BackendApiClient
        private set
    lateinit var biliClient: BilibiliDirectClient
        private set
    lateinit var xMediaResolver: XMediaResolver
        private set
    lateinit var downloadManager: DownloadManager
        private set

    override fun onCreate() {
        super.onCreate()
        settingsStore = SettingsStore(this)
        browserDataStore = BrowserDataStore(this)
        storageManager = StorageManager(this)
        database = AppDatabase.getInstance(this)
        apiClient = BackendApiClient(settingsStore)
        biliClient = BilibiliDirectClient(apiClient.httpClient)
        xMediaResolver = XMediaResolver(apiClient.httpClient)
        downloadManager = DownloadManager(
            dao = database.downloadDao(),
            storageManager = storageManager,
            settingsStore = settingsStore,
            httpClient = apiClient.httpClient,
            cacheDir = cacheDir
        )
        storageManager.ensureNomediaAndPlatformDirs()
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .okHttpClient(apiClient.httpClient)
            .components {
                add(VideoFrameDecoder.Factory())
            }
            .crossfade(true)
            .build()
    }
}
