package com.storybridge.app

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.storybridge.app.ui.MainViewModel
import com.storybridge.app.ui.StoryBridgeRoot
import com.storybridge.app.ui.theme.StoryBridgeTheme
import com.storybridge.app.ui.workbench.AndroidWorkbenchWebViewHost

class MainActivity : ComponentActivity() {

    private var pendingWebViewFileCallback: ((Array<Uri>?) -> Unit)? = null
    private var pendingImportCategory: String? = null
    private var pendingExportBytes: ByteArray? = null
    private lateinit var viewModel: MainViewModel

    private val webViewMultiPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val cb = pendingWebViewFileCallback
        pendingWebViewFileCallback = null
        cb?.invoke(if (uris.isNullOrEmpty()) null else uris.toTypedArray())
    }

    private val rawAssetImportPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val category = pendingImportCategory
        pendingImportCategory = null
        if (uri != null && category != null) {
            importRawUriLosslessly(uri, category)
        }
    }

    private val rawAssetExportPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val bytes = pendingExportBytes
        pendingExportBytes = null
        if (uri != null && bytes != null) {
            runCatching {
                contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                viewModel.postBanner("已无损导出至本机文件")
            }.onFailure { err ->
                viewModel.postBanner("保存导出文件失败：${err.message}")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as StoryBridgeApp
        viewModel = ViewModelProvider(
            this,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = MainViewModel(app.repository) as T
            }
        )[MainViewModel::class.java]

        val webViewHost = AndroidWorkbenchWebViewHost { mimeTypes, _, onResult ->
            pendingWebViewFileCallback = onResult
            webViewMultiPicker.launch(mimeTypes)
        }

        setContent {
            StoryBridgeTheme {
                StoryBridgeRoot(
                    viewModel = viewModel,
                    webViewHost = webViewHost,
                    onPickRawFileForImport = { category ->
                        pendingImportCategory = category
                        val mimes = when (category) {
                            "character" -> arrayOf("image/png", "application/json")
                            "worldbook" -> arrayOf("application/json")
                            else -> arrayOf("text/plain", "text/markdown", "*/*")
                        }
                        rawAssetImportPicker.launch(mimes)
                    },
                    onSaveExportedBytes = { suggestedFileName, _, bytes ->
                        pendingExportBytes = bytes
                        rawAssetExportPicker.launch(suggestedFileName)
                    },
                )
            }
        }
    }

    /**
     * Reads raw bytes directly from ContentResolver so PNG `chara` tEXt metadata chunks
     * are NEVER stripped by gallery/Bitmap recompression pipelines.
     */
    private fun importRawUriLosslessly(uri: Uri, category: String) {
        val rawBytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return
        val fileName = resolveDisplayName(uri) ?: when (category) {
            "character" -> "imported_card.png"
            "worldbook" -> "imported_world.json"
            else -> "imported_script.md"
        }
        val mime = contentResolver.getType(uri) ?: if (fileName.endsWith(".png", true)) "image/png" else "application/json"
        when (category) {
            "character" -> viewModel.importCharacterRawBytes(fileName, rawBytes, mime)
            "worldbook" -> viewModel.importWorldbookRawBytes(fileName, rawBytes)
            else -> viewModel.importScriptRawBytes(fileName, rawBytes)
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.getString(0)
            }
        }
        return uri.lastPathSegment
    }
}
