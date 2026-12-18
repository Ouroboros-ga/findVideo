package com.findvideo.app.ui.downloads

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.findvideo.app.data.local.DownloadDao
import com.findvideo.app.data.local.DownloadEntity
import com.findvideo.app.data.model.PlatformType
import com.findvideo.app.data.storage.FilenameGenerator
import com.findvideo.app.data.storage.StorageManager
import com.findvideo.app.ui.browser.RenameFileDialog
import com.findvideo.app.ui.preview.MediaPreviewDialog
import com.findvideo.app.ui.theme.FindMuted
import com.findvideo.app.ui.theme.FindRed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Downloaded flat list screen aligned with Prototype 5 (05_downloaded_list.jpg), zero ads.
 */
@Composable
fun DownloadedScreen(
    items: List<DownloadEntity>,
    dao: DownloadDao,
    storageManager: StorageManager,
    onShowMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedPlatform by remember { mutableStateOf<String?>(null) }
    var previewItem by remember { mutableStateOf<DownloadEntity?>(null) }
    var renameTarget by remember { mutableStateOf<DownloadEntity?>(null) }

    val filtered = remember(items, searchQuery, selectedPlatform) {
        items.filter { entity ->
            val matchPlat = selectedPlatform == null || entity.platform == selectedPlatform
            val matchQuery = searchQuery.isBlank() || entity.filename.contains(searchQuery, ignoreCase = true)
            matchPlat && matchQuery
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "已下载",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Row {
                IconButton(onClick = { showSearch = !showSearch }) {
                    Icon(Icons.Outlined.Search, contentDescription = "搜索")
                }
                IconButton(onClick = {
                    onShowMessage("存储路径：Download/FindVideo/（含 .nomedia 屏蔽相册）")
                }) {
                    Icon(Icons.Outlined.FolderOpen, contentDescription = "存储目录")
                }
            }
        }

        if (showSearch) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("搜索文件名...") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        // Platform filter chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = selectedPlatform == null,
                onClick = { selectedPlatform = null },
                label = { Text("全部 (${items.size})") }
            )
            PlatformType.entries.forEach { p ->
                val count = items.count { it.platform == p.id }
                if (count > 0) {
                    FilterChip(
                        selected = selectedPlatform == p.id,
                        onClick = { selectedPlatform = if (selectedPlatform == p.id) null else p.id },
                        label = { Text("${p.folderName} ($count)") }
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("暂无已下载文件", color = FindMuted)
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filtered, key = { it.id }) { entity ->
                    var menuExpanded by remember { mutableStateOf(false) }
                    val thumbModel: Any? = remember(entity.localPath, entity.mediaStoreUri, entity.thumbnailUrl) {
                        when {
                            !entity.mediaStoreUri.isNullOrBlank() -> Uri.parse(entity.mediaStoreUri)
                            entity.localPath.isNotBlank() && File(entity.localPath).exists() -> File(entity.localPath)
                            else -> entity.thumbnailUrl
                        }
                    }

                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                previewItem = entity
                                if (entity.isUnread) {
                                    scope.launch { dao.markRead(entity.id) }
                                }
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(modifier = Modifier.size(width = 104.dp, height = 74.dp)) {
                                AsyncImage(
                                    model = thumbModel,
                                    contentDescription = entity.filename,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .matchParentSize()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFFE2E8F0))
                                )
                                if (entity.isUnread) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .padding(4.dp)
                                            .size(9.dp)
                                            .background(FindRed, CircleShape)
                                    )
                                }
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = entity.filename,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    val icon = when (entity.mediaType) {
                                        "video" -> Icons.Outlined.Movie
                                        "audio" -> Icons.Outlined.MusicNote
                                        else -> Icons.Outlined.Image
                                    }
                                    Icon(icon, contentDescription = null, tint = FindMuted, modifier = Modifier.size(16.dp))
                                    Text(
                                        text = "${PlatformType.fromId(entity.platform).folderName} · ${FilenameGenerator.formatBytes(entity.downloadedBytes)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = FindMuted
                                    )
                                }
                            }

                            Box {
                                IconButton(onClick = { menuExpanded = true }) {
                                    Icon(Icons.Outlined.MoreVert, contentDescription = "更多操作")
                                }
                                DropdownMenu(
                                    expanded = menuExpanded,
                                    onDismissRequest = { menuExpanded = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("预览打开") },
                                        onClick = {
                                            menuExpanded = false
                                            previewItem = entity
                                        }
                                    )
                                    if (entity.localPath.startsWith("/")) {
                                        DropdownMenuItem(
                                            text = { Text("重命名") },
                                            onClick = {
                                                menuExpanded = false
                                                renameTarget = entity
                                            }
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("系统分享") },
                                        onClick = {
                                            menuExpanded = false
                                            storageManager.shareFile(entity.localPath, entity.mediaStoreUri, entity.mimeType)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("导出到系统相册") },
                                        onClick = {
                                            menuExpanded = false
                                            scope.launch {
                                                val ok = withContext(Dispatchers.IO) {
                                                    storageManager.exportToSystemGallery(
                                                        entity.localPath,
                                                        entity.mediaStoreUri,
                                                        entity.mimeType
                                                    )
                                                }
                                                onShowMessage(if (ok) "已导出拷贝到系统相册" else "导出相册失败")
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("删除文件", color = FindRed) },
                                        onClick = {
                                            menuExpanded = false
                                            scope.launch(Dispatchers.IO) {
                                                storageManager.deleteLocalFile(entity.localPath, entity.mediaStoreUri)
                                                dao.deleteById(entity.id)
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
                item { Spacer(modifier = Modifier.height(12.dp)) }
            }
        }
    }

    previewItem?.let { item ->
        MediaPreviewDialog(item = item, onDismiss = { previewItem = null })
    }

    renameTarget?.let { entity ->
        RenameFileDialog(
            initialName = entity.filename,
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                renameTarget = null
                scope.launch(Dispatchers.IO) {
                    val newPath = storageManager.renameLocalFile(entity.localPath, newName)
                    if (newPath != null) {
                        dao.updateFilenameAndPath(entity.id, File(newPath).name, newPath)
                    }
                }
            }
        )
    }
}
