package com.findvideo.app.ui.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.findvideo.app.data.model.XMediaEntry
import com.findvideo.app.data.model.XVideoVariant
import com.findvideo.app.data.network.XMediaResolver
import com.findvideo.app.data.storage.FilenameGenerator
import com.findvideo.app.ui.theme.FindBlue
import com.findvideo.app.ui.theme.FindBlueSoft
import com.findvideo.app.ui.theme.FindBorder
import com.findvideo.app.ui.theme.FindMuted

/**
 * Lightweight immediate loading sheet for resources that require async network resolution (Bilibili / VMAP / HLS).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadLoadingBottomSheet(
    message: String,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color.White,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            CircularProgressIndicator(
                color = FindBlue,
                modifier = Modifier.size(32.dp),
                strokeWidth = 3.dp
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFF334155)
            )
            TextButton(onClick = onDismiss) {
                Text("取消", color = FindMuted)
            }
        }
    }
}

/**
 * Single video/GIF quality picker sheet aligned with Prototype 2 (02_x_video_quality_sheet.jpg), zero ads.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoQualityBottomSheet(
    sheetId: Long = 0L,
    thumbnailUrl: String,
    durationMillis: Long,
    defaultFilename: String,
    variants: List<XVideoVariant>,
    sizeMap: Map<String, Long> = emptyMap(),
    isVariantDownloaded: (XVideoVariant) -> Boolean = { false },
    onDismiss: () -> Unit,
    onDownload: (variant: XVideoVariant, filename: String) -> Unit
) {
    var selectedIdx by remember(sheetId) {
        mutableStateOf(variants.indexOfFirst { !isVariantDownloaded(it) }.takeIf { it >= 0 } ?: 0)
    }
    var filename by remember(sheetId) { mutableStateOf(defaultFilename) }
    var showRenameDialog by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color.White,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("网络", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Icon(Icons.Outlined.Wifi, contentDescription = null, tint = FindBlue, modifier = Modifier.size(18.dp))
            }

            // Video preview thumbnail + duration badge + cleaned filename
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 112.dp, height = 74.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF0F172A))
                ) {
                    AsyncImage(
                        model = thumbnailUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize()
                    )
                    if (durationMillis > 0L) {
                        val totalSec = (durationMillis / 1000L).toInt()
                        val min = totalSec / 60
                        val sec = totalSec % 60
                        Text(
                            text = String.format("%02d:%02d", min, sec),
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(4.dp)
                                .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                Text(
                    text = filename,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            // Horizontal resolution + file size cards
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                variants.forEachIndexed { idx, variant ->
                    val selected = idx == selectedIdx
                    val downloaded = isVariantDownloaded(variant)
                    Box(modifier = Modifier.padding(top = 6.dp)) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color.White,
                            border = BorderStroke(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) FindBlue else FindBorder
                            ),
                            modifier = Modifier
                                .width(106.dp)
                                .defaultMinSize(minHeight = 76.dp)
                                .clickable { selectedIdx = idx }
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = variant.label,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                if (downloaded) {
                                    Icon(
                                        imageVector = Icons.Outlined.DoneAll,
                                        contentDescription = "已下载",
                                        tint = FindBlue,
                                        modifier = Modifier.size(20.dp)
                                    )
                                } else {
                                    val resolvedSize = sizeMap[variant.url] ?: variant.sizeBytes
                                    Text(
                                        text = resolvedSize?.let { FilenameGenerator.formatBytes(it) }
                                            ?: if (variant.bitrate > 0) "${variant.bitrate / 1000} kbps"
                                            else if (XMediaResolver.isHlsUrl(variant.url)) "HLS"
                                            else "MP4",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = FindMuted
                                    )
                                }
                            }
                        }
                        if (selected) {
                            Icon(
                                imageVector = Icons.Outlined.CheckCircle,
                                contentDescription = "已选",
                                tint = FindBlue,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .background(Color.White, CircleShape)
                                    .size(20.dp)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = FindBorder)

            // Bottom 3-action bar: 关闭 | 重命名 | 下载
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                SheetActionItem(icon = Icons.Outlined.Close, label = "关闭", onClick = onDismiss)
                SheetActionItem(icon = Icons.Outlined.Edit, label = "重命名", onClick = { showRenameDialog = true })
                SheetActionItem(
                    icon = Icons.Outlined.Download,
                    label = "下载",
                    tint = FindBlue,
                    onClick = {
                        val chosen = variants.getOrNull(selectedIdx) ?: variants.first()
                        onDownload(chosen, filename)
                    }
                )
            }
        }
    }

    if (showRenameDialog) {
        RenameFileDialog(
            initialName = filename,
            onDismiss = { showRenameDialog = false },
            onConfirm = { updated ->
                filename = updated
                showRenameDialog = false
            }
        )
    }
}

data class SelectableXItem(
    val entry: XMediaEntry,
    val filename: String,
    val selected: Boolean = true,
    val sizeBytes: Long? = null,
    val isDownloaded: Boolean = false,
    val sourceKey: String? = null
)

/**
 * Multi-photo / mixed tweet selection sheet aligned with Prototypes 4 & 6, zero ads.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MultiMediaSelectBottomSheet(
    sheetId: Long = 0L,
    initialItems: List<SelectableXItem>,
    sizeMap: Map<String, Long> = emptyMap(),
    onDismiss: () -> Unit,
    onDownloadSelected: (List<SelectableXItem>) -> Unit
) {
    val items = remember(sheetId) { mutableStateListOf<SelectableXItem>().apply { addAll(initialItems) } }
    var renameIndex by remember { mutableStateOf<Int?>(null) }

    val singleMode = items.size == 1
    val allSelected = items.isNotEmpty() && items.all { it.selected }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color.White,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 6.dp)
        ) {
            if (!singleMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("选择", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    TextButton(
                        onClick = {
                            val target = !allSelected
                            for (i in items.indices) {
                                items[i] = items[i].copy(selected = target)
                            }
                        }
                    ) {
                        Text(if (allSelected) "取消全选" else "全选", color = FindBlue, fontWeight = FontWeight.SemiBold)
                    }
                }
            } else {
                Spacer(modifier = Modifier.height(4.dp))
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                itemsIndexed(items) { idx, item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                items[idx] = item.copy(selected = !item.selected)
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (item.isDownloaded && !item.selected) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable { items[idx] = item.copy(selected = true) },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DoneAll,
                                    contentDescription = "已下载，点击重新选中",
                                    tint = FindBlue,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        } else {
                            Checkbox(
                                checked = item.selected,
                                onCheckedChange = { checked ->
                                    items[idx] = item.copy(selected = checked)
                                }
                            )
                        }
                        AsyncImage(
                            model = item.entry.thumbnailUrl.ifBlank { item.entry.url },
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(width = 96.dp, height = 68.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFFE2E8F0))
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = item.filename,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = if (item.entry.kind == "image") Icons.Outlined.Image else Icons.Outlined.Movie,
                                        contentDescription = null,
                                        tint = FindMuted,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    val targetUrl = item.entry.variants.firstOrNull()?.url ?: item.entry.url
                                    val resolvedSize = sizeMap[targetUrl] ?: item.sizeBytes
                                    Text(
                                        text = resolvedSize?.let { FilenameGenerator.formatBytes(it) }
                                            ?: item.entry.ext.uppercase(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = FindMuted
                                    )
                                    if (item.isDownloaded) {
                                        Text(
                                            text = "已下载",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = FindBlue,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = FindBlueSoft,
                                    modifier = Modifier.clickable { renameIndex = idx }
                                ) {
                                    Text(
                                        text = "重命名",
                                        color = FindBlue,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = FindBorder)
            val selectedCount = items.count { it.selected }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                SheetActionItem(icon = Icons.Outlined.Close, label = "关闭", onClick = onDismiss)
                SheetActionItem(
                    icon = Icons.Outlined.Download,
                    label = if (singleMode || selectedCount == 0) "下载" else "下载 ($selectedCount)",
                    tint = FindBlue,
                    onClick = {
                        val chosen = if (singleMode) items.toList() else items.filter { it.selected }
                        if (chosen.isNotEmpty()) onDownloadSelected(chosen)
                    }
                )
            }
        }
    }

    renameIndex?.let { idx ->
        RenameFileDialog(
            initialName = items[idx].filename,
            onDismiss = { renameIndex = null },
            onConfirm = { newName ->
                items[idx] = items[idx].copy(filename = newName)
                renameIndex = null
            }
        )
    }
}

@Composable
private fun SheetActionItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color = Color(0xFF334155),
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = tint, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun RenameFileDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重命名文件") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = text.trim()
                    if (trimmed.isNotEmpty()) onConfirm(trimmed)
                }
            ) {
                Text("确定")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
