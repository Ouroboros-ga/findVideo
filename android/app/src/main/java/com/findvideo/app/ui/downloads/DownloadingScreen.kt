package com.findvideo.app.ui.downloads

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.findvideo.app.data.download.DownloadManager
import com.findvideo.app.data.local.DownloadEntity
import com.findvideo.app.data.local.DownloadStatus
import com.findvideo.app.data.storage.FilenameGenerator
import com.findvideo.app.ui.theme.FindBlue
import com.findvideo.app.ui.theme.FindMuted
import com.findvideo.app.ui.theme.FindRed

/**
 * Downloading queue screen aligned with Prototype 1 (01_downloading_empty.jpg), zero ads.
 */
@Composable
fun DownloadingScreen(
    tasks: List<DownloadEntity>,
    downloadManager: DownloadManager
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "下载中",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            if (tasks.isNotEmpty()) {
                Text("${tasks.size} 个任务", color = FindMuted, style = MaterialTheme.typography.bodySmall)
            }
        }

        if (tasks.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Inventory2,
                        contentDescription = null,
                        tint = Color(0xFFF59E0B),
                        modifier = Modifier.size(72.dp)
                    )
                    Text(
                        text = "无历史记录",
                        style = MaterialTheme.typography.bodyLarge,
                        color = FindMuted
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(tasks, key = { it.id }) { task ->
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = task.filename,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val statusText = when (task.status) {
                                        DownloadStatus.FAILED -> "失败：${task.errorMessage ?: "未知错误"}"
                                        DownloadStatus.QUEUED -> "等待队列中..."
                                        else -> {
                                            val cur = FilenameGenerator.formatBytes(task.downloadedBytes)
                                            val tot = if (task.totalBytes > 0) FilenameGenerator.formatBytes(task.totalBytes) else "未知大小"
                                            val spd = if (task.speedBytesPerSec > 0) "${FilenameGenerator.formatBytes(task.speedBytesPerSec)}/s" else ""
                                            "$cur / $tot  $spd"
                                        }
                                    }
                                    Text(
                                        text = statusText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (task.status == DownloadStatus.FAILED) FindRed else FindMuted
                                    )
                                }
                                if (task.status == DownloadStatus.FAILED) {
                                    IconButton(onClick = { downloadManager.retry(task) }) {
                                        Icon(Icons.Outlined.Refresh, contentDescription = "重试", tint = FindBlue)
                                    }
                                }
                                IconButton(onClick = { downloadManager.cancel(task.id) }) {
                                    Icon(Icons.Outlined.Close, contentDescription = "取消")
                                }
                            }

                            if (task.status == DownloadStatus.RUNNING) {
                                if (task.totalBytes > 0L) {
                                    val progress = (task.downloadedBytes.toFloat() / task.totalBytes.toFloat()).coerceIn(0f, 1f)
                                    LinearProgressIndicator(
                                        progress = { progress },
                                        modifier = Modifier.fillMaxWidth().height(5.dp)
                                    )
                                } else {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(5.dp))
                                }
                            }
                        }
                    }
                }
                item { Spacer(modifier = Modifier.height(12.dp)) }
            }
        }
    }
}
