package com.findvideo.app.data.storage

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.findvideo.app.data.model.PlatformType
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream

data class TargetOutput(
    val displayPath: String,
    val absolutePath: String?,
    val mediaStoreUri: Uri?,
    val openOutputStream: () -> OutputStream
)

class StorageManager(private val context: Context) {

    fun hasAllFilesAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
    }

    fun rootDownloadDir(): File {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return File(downloads, "FindVideo")
    }

    fun ensureNomediaAndPlatformDirs() {
        if (!hasAllFilesAccess()) return
        val root = rootDownloadDir()
        if (!root.exists()) root.mkdirs()
        val nomedia = File(root, ".nomedia")
        if (!nomedia.exists()) {
            runCatching { nomedia.createNewFile() }
        }
        PlatformType.entries.forEach { platform ->
            val dir = File(root, platform.folderName)
            if (!dir.exists()) dir.mkdirs()
        }
    }

    fun prepareOutput(platform: PlatformType, desiredFilename: String, mimeType: String): TargetOutput {
        if (hasAllFilesAccess()) {
            ensureNomediaAndPlatformDirs()
            val dir = File(rootDownloadDir(), platform.folderName)
            if (!dir.exists()) dir.mkdirs()
            val uniqueName = FilenameGenerator.deduplicate(desiredFilename) { candidate ->
                File(dir, candidate).exists()
            }
            val file = File(dir, uniqueName)
            return TargetOutput(
                displayPath = file.absolutePath,
                absolutePath = file.absolutePath,
                mediaStoreUri = null,
                openOutputStream = { file.outputStream() }
            )
        }

        // Fallback to MediaStore.Downloads when MANAGE_EXTERNAL_STORAGE is not granted
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, desiredFilename)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(
                    MediaStore.Downloads.RELATIVE_PATH,
                    "${Environment.DIRECTORY_DOWNLOADS}/FindVideo/${platform.folderName}"
                )
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("无法创建 MediaStore 下载文件")
            return TargetOutput(
                displayPath = "Download/FindVideo/${platform.folderName}/$desiredFilename",
                absolutePath = null,
                mediaStoreUri = uri,
                openOutputStream = {
                    resolver.openOutputStream(uri)
                        ?: throw IllegalStateException("无法打开 MediaStore 输出流")
                }
            )
        }

        val fallbackDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), platform.folderName)
        if (!fallbackDir.exists()) fallbackDir.mkdirs()
        val uniqueName = FilenameGenerator.deduplicate(desiredFilename) { File(fallbackDir, it).exists() }
        val file = File(fallbackDir, uniqueName)
        return TargetOutput(
            displayPath = file.absolutePath,
            absolutePath = file.absolutePath,
            mediaStoreUri = null,
            openOutputStream = { file.outputStream() }
        )
    }

    fun renameLocalFile(currentPath: String, newFilename: String): String? {
        val file = File(currentPath)
        if (!file.exists()) return null
        val parent = file.parentFile ?: return null
        val uniqueName = FilenameGenerator.deduplicate(newFilename) { candidate ->
            File(parent, candidate).exists() && candidate != file.name
        }
        val target = File(parent, uniqueName)
        return if (file.renameTo(target)) target.absolutePath else null
    }

    fun deleteLocalFile(filePath: String, uriString: String?): Boolean {
        if (!uriString.isNullOrBlank()) {
            return runCatching {
                context.contentResolver.delete(Uri.parse(uriString), null, null) > 0
            }.getOrDefault(false)
        }
        val file = File(filePath)
        return !file.exists() || file.delete()
    }

    fun shareUriFor(filePath: String, uriString: String?): Uri? {
        if (!uriString.isNullOrBlank()) return Uri.parse(uriString)
        val file = File(filePath)
        if (!file.exists()) return null
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    fun shareFile(filePath: String, uriString: String?, mimeType: String) {
        val uri = shareUriFor(filePath, uriString) ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "分享媒体文件").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }

    fun exportToSystemGallery(filePath: String, uriString: String?, mimeType: String): Boolean {
        val resolver = context.contentResolver
        val isVideo = mimeType.startsWith("video/")
        val isAudio = mimeType.startsWith("audio/")
        val collection = when {
            isVideo -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            isAudio -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            else -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val relativeDir = when {
            isVideo -> "${Environment.DIRECTORY_MOVIES}/FindVideo"
            isAudio -> "${Environment.DIRECTORY_MUSIC}/FindVideo"
            else -> "${Environment.DIRECTORY_PICTURES}/FindVideo"
        }

        val filename = File(filePath).name
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
            }
        }
        val destUri = resolver.insert(collection, values) ?: return false
        return runCatching {
            val input = if (!uriString.isNullOrBlank()) {
                resolver.openInputStream(Uri.parse(uriString))
            } else {
                FileInputStream(File(filePath))
            }
            input?.use { ins ->
                resolver.openOutputStream(destUri)?.use { out ->
                    ins.copyTo(out)
                }
            }
            true
        }.getOrDefault(false)
    }
}
