package com.findvideo.app.data.download

import android.webkit.CookieManager
import com.findvideo.app.data.local.DownloadDao
import com.findvideo.app.data.local.DownloadEntity
import com.findvideo.app.data.local.DownloadStatus
import com.findvideo.app.data.model.PlatformType
import com.findvideo.app.data.prefs.SettingsStore
import com.findvideo.app.data.storage.StorageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap

class DownloadManager(
    private val dao: DownloadDao,
    private val storageManager: StorageManager,
    private val settingsStore: SettingsStore,
    private val httpClient: OkHttpClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(3)
    private val activeJobs = ConcurrentHashMap<Long, Job>()

    fun enqueue(
        url: String,
        platform: PlatformType,
        mediaType: String,
        mimeType: String,
        filename: String,
        thumbnailUrl: String? = null,
        referer: String? = null,
        useBackendCookie: Boolean = false,
        useWebViewCookie: Boolean = false
    ) {
        scope.launch {
            val id = dao.insert(
                DownloadEntity(
                    url = url,
                    platform = platform.id,
                    mediaType = mediaType,
                    mimeType = mimeType,
                    filename = filename,
                    thumbnailUrl = thumbnailUrl,
                    status = DownloadStatus.QUEUED,
                    referer = referer,
                    useBackendCookie = useBackendCookie,
                    useWebViewCookie = useWebViewCookie
                )
            )
            launchDownloadJob(id)
        }
    }

    fun retry(entity: DownloadEntity) {
        scope.launch {
            dao.updateProgress(entity.id, DownloadStatus.QUEUED, 0L, entity.totalBytes, 0L)
            launchDownloadJob(entity.id)
        }
    }

    fun cancel(id: Long) {
        activeJobs[id]?.cancel()
        scope.launch {
            dao.markFailedOrCancelled(id, DownloadStatus.CANCELLED, "已取消")
        }
    }

    private fun launchDownloadJob(id: Long) {
        val job = scope.launch {
            semaphore.withPermit {
                val entity = dao.getById(id) ?: return@withPermit
                try {
                    dao.updateProgress(id, DownloadStatus.RUNNING, 0L, -1L, 0L)
                    val reqBuilder = Request.Builder().url(entity.url)
                    if (!entity.referer.isNullOrBlank()) {
                        reqBuilder.header("Referer", entity.referer)
                    }
                    if (entity.useBackendCookie) {
                        val cookie = settingsStore.state.value.sessionCookie
                        if (cookie.isNotBlank()) reqBuilder.header("Cookie", cookie)
                    }
                    if (entity.useWebViewCookie) {
                        val wvCookie = runCatching { CookieManager.getInstance().getCookie(entity.url) }.getOrNull()
                        if (!wvCookie.isNullOrBlank()) reqBuilder.header("Cookie", wvCookie)
                    }

                    httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            throw IllegalStateException("HTTP ${resp.code}")
                        }
                        val body = resp.body ?: throw IllegalStateException("响应体为空")
                        val total = body.contentLength()
                        val platform = PlatformType.fromId(entity.platform)
                        val target = storageManager.prepareOutput(platform, entity.filename, entity.mimeType)

                        var downloaded = 0L
                        var lastTickBytes = 0L
                        var lastTickTime = System.currentTimeMillis()
                        val buffer = ByteArray(16 * 1024)

                        body.byteStream().use { input ->
                            target.openOutputStream().use { output ->
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    output.write(buffer, 0, read)
                                    downloaded += read

                                    val now = System.currentTimeMillis()
                                    val elapsed = now - lastTickTime
                                    if (elapsed >= 250L) {
                                        val deltaBytes = downloaded - lastTickBytes
                                        val speed = (deltaBytes * 1000L) / elapsed.coerceAtLeast(1L)
                                        dao.updateProgress(id, DownloadStatus.RUNNING, downloaded, total, speed)
                                        lastTickBytes = downloaded
                                        lastTickTime = now
                                    }
                                }
                                output.flush()
                            }
                        }

                        val finalName = target.absolutePath?.substringAfterLast('/') ?: entity.filename
                        dao.markCompleted(
                            id = id,
                            localPath = target.displayPath,
                            uri = target.mediaStoreUri?.toString(),
                            filename = finalName,
                            bytes = downloaded
                        )
                    }
                } catch (ce: CancellationException) {
                    dao.markFailedOrCancelled(id, DownloadStatus.CANCELLED, "已取消")
                    throw ce
                } catch (e: Exception) {
                    dao.markFailedOrCancelled(id, DownloadStatus.FAILED, e.message ?: "下载失败")
                } finally {
                    activeJobs.remove(id)
                }
            }
        }
        activeJobs[id] = job
    }
}
