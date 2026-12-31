package com.findvideo.app.data.download

import android.webkit.CookieManager
import com.findvideo.app.data.local.DownloadDao
import com.findvideo.app.data.local.DownloadEntity
import com.findvideo.app.data.local.DownloadStatus
import com.findvideo.app.data.model.PlatformType
import com.findvideo.app.data.network.HlsMediaPlaylist
import com.findvideo.app.data.network.XMediaResolver
import com.findvideo.app.data.prefs.SettingsStore
import com.findvideo.app.data.storage.StorageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

class DownloadManager(
    private val dao: DownloadDao,
    private val storageManager: StorageManager,
    private val settingsStore: SettingsStore,
    private val httpClient: OkHttpClient,
    private val cacheDir: File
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
        audioUrl: String? = null,
        sourceKey: String? = null,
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
                    audioUrl = audioUrl,
                    sourceKey = sourceKey,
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

    private fun buildRequest(url: String, entity: DownloadEntity): Request {
        val reqBuilder = Request.Builder().url(url)
        if (!entity.useBackendCookie) {
            reqBuilder.header("User-Agent", DESKTOP_UA)
        }
        if (!entity.referer.isNullOrBlank()) {
            reqBuilder.header("Referer", entity.referer)
        }
        if (entity.useBackendCookie) {
            val cookie = settingsStore.state.value.sessionCookie
            if (cookie.isNotBlank()) reqBuilder.header("Cookie", cookie)
        }
        if (entity.useWebViewCookie) {
            val cm = runCatching { CookieManager.getInstance() }.getOrNull()
            val wvCookie = runCatching {
                cm?.getCookie(url)?.takeIf { it.isNotBlank() }
                    ?: entity.referer?.let { cm?.getCookie(it) }
            }.getOrNull()
            if (!wvCookie.isNullOrBlank()) reqBuilder.header("Cookie", wvCookie)
        }
        return reqBuilder.build()
    }

    private suspend fun downloadDashAndMux(id: Long, entity: DownloadEntity) {
        val tmpDir = File(cacheDir, "dash_$id").apply { mkdirs() }
        try {
            val videoFile = File(tmpDir, "video.m4s")
            val audioFile = File(tmpDir, "audio.m4s")
            val mergedFile = File(tmpDir, "merged.mp4")

            var baseOffset = 0L
            var knownTotal = -1L
            var lastTickBytes = 0L
            var lastTickTime = System.currentTimeMillis()

            suspend fun downloadPart(partUrl: String, dest: File) {
                httpClient.newCall(buildRequest(partUrl, entity)).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw IllegalStateException("响应体为空")
                    val partLen = body.contentLength()
                    if (partLen > 0L) {
                        knownTotal = if (knownTotal > 0L) knownTotal + partLen else partLen
                    }
                    var partRead = 0L
                    val buffer = ByteArray(16 * 1024)
                    body.byteStream().use { input ->
                        dest.outputStream().use { output ->
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                partRead += read
                                val totalDown = baseOffset + partRead
                                val now = System.currentTimeMillis()
                                val elapsed = now - lastTickTime
                                if (elapsed >= 250L) {
                                    val delta = totalDown - lastTickBytes
                                    val speed = (delta * 1000L) / elapsed.coerceAtLeast(1L)
                                    dao.updateProgress(id, DownloadStatus.RUNNING, totalDown, knownTotal, speed)
                                    lastTickBytes = totalDown
                                    lastTickTime = now
                                }
                            }
                            output.flush()
                        }
                    }
                    baseOffset += partRead
                }
            }

            downloadPart(entity.url, videoFile)
            downloadPart(entity.audioUrl!!, audioFile)

            dao.updateProgress(id, DownloadStatus.RUNNING, baseOffset, baseOffset, 0L)
            DashMuxer.merge(videoFile, audioFile, mergedFile)

            val platform = PlatformType.fromId(entity.platform)
            val target = storageManager.prepareOutput(platform, entity.filename, entity.mimeType)
            FileInputStream(mergedFile).use { input ->
                target.openOutputStream().use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                    output.flush()
                }
            }
            val finalName = target.absolutePath?.substringAfterLast('/') ?: entity.filename
            dao.markCompleted(
                id = id,
                localPath = target.displayPath,
                uri = target.mediaStoreUri?.toString(),
                filename = finalName,
                bytes = mergedFile.length()
            )
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    private fun fetchPlaylistText(url: String, entity: DownloadEntity): String {
        httpClient.newCall(buildRequest(url, entity)).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("拉取 HLS 播放列表失败（HTTP ${resp.code}）")
            }
            return resp.body?.string() ?: throw IllegalStateException("HLS 播放列表为空")
        }
    }

    private suspend fun downloadHlsAndMux(id: Long, entity: DownloadEntity) {
        val tmpDir = File(cacheDir, "hls_$id").apply { mkdirs() }
        try {
            var videoPlaylistUrl = entity.url
            var effectiveAudioUrl = entity.audioUrl
            var videoPlaylistText = fetchPlaylistText(videoPlaylistUrl, entity)

            if (videoPlaylistText.contains("#EXT-X-STREAM-INF:")) {
                val variants = XMediaResolver.parseHlsMasterPlaylist(videoPlaylistText, videoPlaylistUrl)
                val best = variants.firstOrNull()
                    ?: throw IllegalStateException("未能从 HLS 主播放列表解析出可用清晰度")
                videoPlaylistUrl = best.url
                if (effectiveAudioUrl.isNullOrBlank()) {
                    effectiveAudioUrl = best.audioUrl
                }
                videoPlaylistText = fetchPlaylistText(videoPlaylistUrl, entity)
            }

            val videoPlaylist: HlsMediaPlaylist = XMediaResolver.parseHlsMediaPlaylist(videoPlaylistText, videoPlaylistUrl)
            if (videoPlaylist.encryptionMethod != null && videoPlaylist.encryptionMethod != "NONE") {
                throw IllegalStateException("暂不支持加密 DRM 视频流")
            }
            if (videoPlaylist.segmentUrls.isEmpty()) {
                throw IllegalStateException("HLS 视频分片列表为空")
            }

            val audioPlaylist: HlsMediaPlaylist? = if (!effectiveAudioUrl.isNullOrBlank()) {
                val audioText = fetchPlaylistText(effectiveAudioUrl, entity)
                val parsed = XMediaResolver.parseHlsMediaPlaylist(audioText, effectiveAudioUrl)
                if (parsed.encryptionMethod != null && parsed.encryptionMethod != "NONE") {
                    throw IllegalStateException("暂不支持加密 DRM 音频流")
                }
                parsed.takeIf { it.segmentUrls.isNotEmpty() }
            } else {
                null
            }

            val totalSegments = videoPlaylist.segmentUrls.size +
                (if (videoPlaylist.initSegmentUrl != null) 1 else 0) +
                (audioPlaylist?.segmentUrls?.size ?: 0) +
                (if (audioPlaylist?.initSegmentUrl != null) 1 else 0)

            var doneSegments = 0
            var totalBytes = 0L
            var lastTickBytes = 0L
            var lastTickTime = System.currentTimeMillis()
            val buffer = ByteArray(16 * 1024)

            suspend fun downloadSegments(playlist: HlsMediaPlaylist, dest: File) {
                FileOutputStream(dest).use { output ->
                    val allUrls = buildList {
                        playlist.initSegmentUrl?.let { add(it) }
                        addAll(playlist.segmentUrls)
                    }
                    for (segUrl in allUrls) {
                        currentCoroutineContext().ensureActive()
                        httpClient.newCall(buildRequest(segUrl, entity)).execute().use { resp ->
                            if (!resp.isSuccessful) {
                                throw IllegalStateException("HLS 分片下载失败（HTTP ${resp.code}）")
                            }
                            val body = resp.body ?: throw IllegalStateException("HLS 分片响应为空")
                            body.byteStream().use { input ->
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    output.write(buffer, 0, read)
                                    totalBytes += read
                                }
                            }
                        }
                        doneSegments++
                        val now = System.currentTimeMillis()
                        val elapsed = now - lastTickTime
                        if (elapsed >= 250L || doneSegments == totalSegments) {
                            val estimatedTotal = if (doneSegments > 0) {
                                (totalBytes * totalSegments) / doneSegments
                            } else -1L
                            val speed = ((totalBytes - lastTickBytes) * 1000L) / elapsed.coerceAtLeast(1L)
                            dao.updateProgress(id, DownloadStatus.RUNNING, totalBytes, estimatedTotal, speed)
                            lastTickBytes = totalBytes
                            lastTickTime = now
                        }
                    }
                    output.flush()
                }
            }

            val videoFile = File(tmpDir, "video.bin")
            val mergedFile = File(tmpDir, "merged.mp4")
            downloadSegments(videoPlaylist, videoFile)

            if (audioPlaylist != null) {
                val audioFile = File(tmpDir, "audio.bin")
                downloadSegments(audioPlaylist, audioFile)
                dao.updateProgress(id, DownloadStatus.RUNNING, totalBytes, totalBytes, 0L)
                DashMuxer.merge(videoFile, audioFile, mergedFile)
            } else {
                dao.updateProgress(id, DownloadStatus.RUNNING, totalBytes, totalBytes, 0L)
                DashMuxer.remuxSingle(videoFile, mergedFile)
            }

            val platform = PlatformType.fromId(entity.platform)
            val target = storageManager.prepareOutput(platform, entity.filename, entity.mimeType)
            FileInputStream(mergedFile).use { input ->
                target.openOutputStream().use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                    output.flush()
                }
            }
            val finalName = target.absolutePath?.substringAfterLast('/') ?: entity.filename
            dao.markCompleted(
                id = id,
                localPath = target.displayPath,
                uri = target.mediaStoreUri?.toString(),
                filename = finalName,
                bytes = mergedFile.length()
            )
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    private fun launchDownloadJob(id: Long) {
        val job = scope.launch {
            semaphore.withPermit {
                val entity = dao.getById(id) ?: return@withPermit
                try {
                    dao.updateProgress(id, DownloadStatus.RUNNING, 0L, -1L, 0L)
                    if (XMediaResolver.isHlsUrl(entity.url)) {
                        downloadHlsAndMux(id, entity)
                        return@withPermit
                    }
                    if (!entity.audioUrl.isNullOrBlank()) {
                        downloadDashAndMux(id, entity)
                        return@withPermit
                    }

                    httpClient.newCall(buildRequest(entity.url, entity)).execute().use { resp ->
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

    companion object {
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"
    }
}
