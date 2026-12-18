package com.findvideo.app.ui.parser

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.findvideo.app.data.download.DownloadManager
import com.findvideo.app.data.model.MediaItemDto
import com.findvideo.app.data.model.ParseResultDto
import com.findvideo.app.data.model.PlatformDetector
import com.findvideo.app.data.model.PlatformType
import com.findvideo.app.data.network.BackendApiClient
import com.findvideo.app.data.prefs.SettingsStore
import com.findvideo.app.data.storage.FilenameGenerator
import com.findvideo.app.ui.preview.RemoteImagePreviewDialog
import com.findvideo.app.ui.theme.FindBlue
import com.findvideo.app.ui.theme.FindBlueSoft
import com.findvideo.app.ui.theme.FindMuted
import com.findvideo.app.ui.theme.FindRed
import com.findvideo.app.ui.theme.FindTeal
import kotlinx.coroutines.launch

@Composable
fun ParserScreen(
    pendingSharedText: String?,
    onConsumeSharedText: () -> Unit,
    settingsStore: SettingsStore,
    apiClient: BackendApiClient,
    downloadManager: DownloadManager,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val configState by settingsStore.state.collectAsState()

    var inputText by remember { mutableStateOf("") }
    var detectedClipUrl by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var parseResult by remember { mutableStateOf<ParseResultDto?>(null) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var previewImageIndex by remember { mutableStateOf<Int?>(null) }
    val selectedTokens = remember { mutableStateMapOf<String, Boolean>() }

    fun readClipboardText(): String? {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val item = cm.primaryClip?.getItemAt(0) ?: return null
        return item.coerceToText(context)?.toString()?.trim()
    }

    fun scanClipboard() {
        val raw = readClipboardText()
        val found = PlatformDetector.extractSupportedUrl(raw)
        if (found != null && found != inputText.trim()) {
            detectedClipUrl = found
        }
    }

    fun triggerParse(raw: String) {
        val clean = raw.trim()
        if (clean.isEmpty()) {
            errorMsg = "请先粘贴包含链接的分享文本"
            return
        }
        scope.launch {
            loading = true
            errorMsg = null
            val res = apiClient.parse(clean)
            loading = false
            res.onSuccess { dto ->
                parseResult = dto
                previewImageIndex = null
                selectedTokens.clear()
                if (dto.contentKind == "slideshow" || dto.contentKind == "gallery" || dto.contentKind == "mixed") {
                    dto.images.forEach { selectedTokens[it.token] = true }
                    dto.audios.forEach { selectedTokens[it.token] = true }
                } else {
                    dto.videos.firstOrNull()?.let { selectedTokens[it.token] = true }
                }
            }.onFailure { err ->
                errorMsg = err.message ?: "解析失败"
            }
        }
    }

    LaunchedEffect(pendingSharedText) {
        if (!pendingSharedText.isNullOrBlank()) {
            inputText = pendingSharedText
            onConsumeSharedText()
            triggerParse(pendingSharedText)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scanClipboard()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        scanClipboard()
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun enqueueBackendItem(dto: MediaItemDto, platform: PlatformType, overrideUrl: String? = null, overrideName: String? = null) {
        val base = configState.activeBaseUrl.trimEnd('/')
        val rel = overrideUrl ?: dto.downloadUrl
        val fullUrl = if (rel.startsWith("http")) rel else "$base$rel"
        val mime = when (dto.type) {
            "audio" -> "audio/mpeg"
            "video" -> "video/mp4"
            else -> "image/jpeg"
        }
        val cleanName = FilenameGenerator.deduplicate(overrideName ?: dto.filename) { false }
        downloadManager.enqueue(
            url = fullUrl,
            platform = platform,
            mediaType = if (dto.type == "live_photo") "image" else dto.type,
            mimeType = mime,
            filename = cleanName,
            thumbnailUrl = "$base${dto.previewUrl}",
            useBackendCookie = true
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header + server settings button
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("多平台采集解析台", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    text = "后端：${configState.activeBaseUrl.ifBlank { "未配置" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = FindMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = { showSettingsDialog = true }) {
                Icon(Icons.Outlined.Settings, contentDescription = "服务器设置")
            }
        }

        // Auto-detected clipboard prompt
        val clipUrl = detectedClipUrl
        if (!clipUrl.isNullOrBlank()) {
            val platLabel = PlatformDetector.detectBackendPlatformLabel(clipUrl) ?: "媒体"
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = FindBlueSoft,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "已检测到【$platLabel】链接",
                            color = FindBlue,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = clipUrl,
                            style = MaterialTheme.typography.bodySmall,
                            color = FindMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Button(
                        onClick = {
                            inputText = clipUrl
                            detectedClipUrl = null
                            triggerParse(clipUrl)
                        },
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("立即解析")
                    }
                }
            }
        }

        // Big paste & parse card
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        val clip = readClipboardText()
                        if (clip.isNullOrBlank()) {
                            onShowMessage("剪贴板为空，请先复制视频或图文链接")
                        } else {
                            inputText = clip
                            detectedClipUrl = null
                            triggerParse(clip)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Outlined.ContentPaste, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("粘贴并解析", fontWeight = FontWeight.SemiBold)
                }

                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    label = { Text("YouTube / B站 / 抖音 / 小红书 / X 链接或口令") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { inputText = ""; errorMsg = null },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("清空")
                    }
                    Button(
                        onClick = { triggerParse(inputText) },
                        enabled = !loading && inputText.isNotBlank(),
                        modifier = Modifier.weight(2f)
                    ) {
                        if (loading) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("开始解析")
                        }
                    }
                }

                if (!errorMsg.isNullOrBlank()) {
                    Text(errorMsg!!, color = FindRed, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        // Parsed result display
        val result = parseResult
        if (result != null) {
            val platform = PlatformType.fromId(result.platform)
            val base = configState.activeBaseUrl.trimEnd('/')
            val cookie = configState.sessionCookie

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(color = FindBlueSoft, shape = RoundedCornerShape(999.dp)) {
                            Text(
                                text = result.platformLabel,
                                color = FindBlue,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                        Surface(color = Color(0xFFE6F7F5), shape = RoundedCornerShape(999.dp)) {
                            Text(
                                text = result.contentKindLabel,
                                color = FindTeal,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Text(result.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (result.author.isNotBlank()) {
                        Text("作者：${result.author}", style = MaterialTheme.typography.bodySmall, color = FindMuted)
                    }
                    if (!result.notice.isNullOrBlank()) {
                        Text(result.notice, style = MaterialTheme.typography.bodySmall, color = FindTeal)
                    }

                    // Audios / Independent BGM
                    if (result.audios.isNotEmpty()) {
                        Text("独立音频 / BGM", fontWeight = FontWeight.SemiBold)
                        result.audios.forEach { audio ->
                            val checked = selectedTokens[audio.token] == true
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFFF8FAFC))
                                    .clickable { selectedTokens[audio.token] = !checked }
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Checkbox(checked = checked, onCheckedChange = { selectedTokens[audio.token] = it })
                                Icon(Icons.Outlined.MusicNote, contentDescription = null, tint = FindTeal)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(audio.label, fontWeight = FontWeight.Medium)
                                    Text(audio.filename, style = MaterialTheme.typography.bodySmall, color = FindMuted)
                                }
                                TextButton(onClick = {
                                    enqueueBackendItem(audio, platform)
                                    onShowMessage("已加入下载：${audio.filename}")
                                }) {
                                    Text("下载")
                                }
                            }
                        }
                    }

                    // Videos
                    if (result.videos.isNotEmpty()) {
                        Text("视频", fontWeight = FontWeight.SemiBold)
                        result.videos.forEach { video ->
                            val checked = selectedTokens[video.token] == true
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFFF8FAFC))
                                    .clickable { selectedTokens[video.token] = !checked }
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Checkbox(checked = checked, onCheckedChange = { selectedTokens[video.token] = it })
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(video.label, fontWeight = FontWeight.Medium)
                                    Text(
                                        listOfNotNull(video.filename, video.sizeHint).joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = FindMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                TextButton(onClick = {
                                    enqueueBackendItem(video, platform)
                                    onShowMessage("已加入下载：${video.filename}")
                                }) {
                                    Text("下载")
                                }
                            }
                        }
                    }

                    // Images & LivePhotos (tap thumbnail to zoom in fullscreen)
                    if (result.images.isNotEmpty()) {
                        Text("高清原图 / 封面（${result.images.size} 项 · 点缩略图可放大）", fontWeight = FontWeight.SemiBold)
                        result.images.forEachIndexed { idx, img ->
                            val checked = selectedTokens[img.token] == true
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFFF8FAFC))
                                    .clickable { selectedTokens[img.token] = !checked }
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Checkbox(checked = checked, onCheckedChange = { selectedTokens[img.token] = it })
                                Box(
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xFFE2E8F0))
                                        .clickable { previewImageIndex = idx }
                                ) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(context)
                                            .data("$base${img.previewUrl}")
                                            .apply { if (cookie.isNotBlank()) addHeader("Cookie", cookie) }
                                            .build(),
                                        contentDescription = "点击放大查看 ${img.label}",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.matchParentSize()
                                    )
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(3.dp)
                                            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                                            .padding(2.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.ZoomIn,
                                            contentDescription = "放大",
                                            tint = Color.White,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(img.label, fontWeight = FontWeight.Medium)
                                    Text(img.filename, style = MaterialTheme.typography.bodySmall, color = FindMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    TextButton(onClick = {
                                        enqueueBackendItem(img, platform)
                                        onShowMessage("已加入下载：${img.filename}")
                                    }) {
                                        Text("原图")
                                    }
                                    if (img.type == "live_photo" && !img.liveVideoDownloadUrl.isNullOrBlank()) {
                                        TextButton(onClick = {
                                            enqueueBackendItem(
                                                img,
                                                platform,
                                                overrideUrl = img.liveVideoDownloadUrl,
                                                overrideName = img.filename.substringBeforeLast('.') + "_实况.mp4"
                                            )
                                            onShowMessage("已加入实况动图下载")
                                        }) {
                                            Text("动图")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Batch save selected originals directly to local folder
                    val selectedCount = selectedTokens.values.count { it }
                    Button(
                        onClick = {
                            var queued = 0
                            (result.images + result.videos + result.audios).forEach { item ->
                                if (selectedTokens[item.token] == true) {
                                    enqueueBackendItem(item, platform)
                                    queued++
                                    if (item.type == "live_photo" && !item.liveVideoDownloadUrl.isNullOrBlank()) {
                                        enqueueBackendItem(
                                            item,
                                            platform,
                                            overrideUrl = item.liveVideoDownloadUrl,
                                            overrideName = item.filename.substringBeforeLast('.') + "_实况.mp4"
                                        )
                                        queued++
                                    }
                                }
                            }
                            if (queued > 0) {
                                onShowMessage("已将 $queued 个原文件加入下载队列")
                            }
                        },
                        enabled = selectedCount > 0,
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Outlined.Download, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("保存选中原件到本地（$selectedCount 项）")
                    }
                }
            }
        }
    }

    if (showSettingsDialog) {
        BackendSettingsDialog(
            settingsStore = settingsStore,
            apiClient = apiClient,
            onDismiss = { showSettingsDialog = false },
            onSaved = {
                showSettingsDialog = false
                onShowMessage("后端配置与鉴权已更新")
            }
        )
    }

    val openPreviewIdx = previewImageIndex
    val activeResult = parseResult
    if (openPreviewIdx != null && activeResult != null && activeResult.images.isNotEmpty()) {
        RemoteImagePreviewDialog(
            images = activeResult.images,
            initialIndex = openPreviewIdx,
            baseUrl = configState.activeBaseUrl.trimEnd('/'),
            cookie = configState.sessionCookie,
            onDownload = { img ->
                enqueueBackendItem(img, PlatformType.fromId(activeResult.platform))
                onShowMessage("已加入下载：${img.filename}")
            },
            onDismiss = { previewImageIndex = null }
        )
    }
}

@Composable
private fun BackendSettingsDialog(
    settingsStore: SettingsStore,
    apiClient: BackendApiClient,
    onDismiss: () -> Unit,
    onSaved: () -> Unit
) {
    val cfg = settingsStore.state.value
    var lanUrl by remember { mutableStateOf(cfg.lanBaseUrl) }
    var publicUrl by remember { mutableStateOf(cfg.publicBaseUrl) }
    var usePublic by remember { mutableStateOf(cfg.activeBaseUrl == cfg.publicBaseUrl && cfg.publicBaseUrl.isNotBlank()) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("后端切换与鉴权设置") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !usePublic,
                        onClick = { usePublic = false },
                        label = { Text("局域网 HTTP") }
                    )
                    FilterChip(
                        selected = usePublic,
                        onClick = { usePublic = true },
                        label = { Text("公网 HTTPS") }
                    )
                }
                OutlinedTextField(
                    value = lanUrl,
                    onValueChange = { lanUrl = it },
                    label = { Text("局域网后端地址") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = publicUrl,
                    onValueChange = { publicUrl = it },
                    label = { Text("公网 VPS HTTPS 地址") },
                    placeholder = { Text("https://ai.zsitai.xyz") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("访问密码（留空沿用当前或预置密码）") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!err.isNullOrBlank()) {
                    Text(err!!, color = FindRed, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        val target = if (usePublic) publicUrl else lanUrl
                        if (target.isBlank()) {
                            err = "请填写当前模式的服务器地址"
                            return@launch
                        }
                        val normalizedTarget = settingsStore.normalizeUrl(target)
                        settingsStore.updateServerUrls(
                            activeUrl = normalizedTarget,
                            lanUrl = lanUrl,
                            publicUrl = publicUrl
                        )
                        val shouldLogin = password.isNotBlank() ||
                            cfg.sessionCookie.isBlank() ||
                            normalizedTarget != cfg.activeBaseUrl
                        if (shouldLogin) {
                            busy = true
                            val effectivePwd = password.ifBlank { settingsStore.defaultAccessPassword() }
                            val res = apiClient.login(normalizedTarget, effectivePwd)
                            busy = false
                            res.onSuccess { onSaved() }.onFailure { err = it.message }
                        } else {
                            onSaved()
                        }
                    }
                }
            ) {
                Text(if (busy) "验证中..." else "保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
