package com.liulian.writing

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
internal fun StoryBridgePage(vm: Notebook, back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val client = remember(context) { StoryBridgeSyncClient(context) }

    var session by remember { mutableStateOf(client.loadSession()) }
    var serverUrl by rememberSaveable { mutableStateOf(session.baseUrl) }
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf("") }

    val colors = MaterialTheme.colorScheme
    val currentSbModel =
        if (vm.models.selected == STORYBRIDGE_PROVIDER_ID) vm.models.model
        else session.models.firstOrNull().orEmpty()

    Box(Modifier.fillMaxSize()) {
        InkMargin()
        Column(
            Modifier.widthIn(max = 640.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SectionHeader("StoryBridge 云同步", back) {}

            if (errorText.isNotBlank()) {
                PaperPanel(Modifier.fillMaxWidth()) {
                    Text(
                        errorText,
                        Modifier.padding(14.dp),
                        color = colors.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            if (statusText.isNotBlank()) {
                PaperPanel(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(InkIcon.CircleCheck, null, Modifier.size(18.dp), colors.primary)
                        Text(statusText, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            if (!session.isLoggedIn) {
                SectionCaption("登录 StoryBridge 后端")
                PaperPanel(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Secondary("登录后自动接入 /v1 聚合模型网关，并可同步角色、世界书、剧本与云端小说章节。")
                        PaperField(
                            value = serverUrl,
                            onValueChange = { serverUrl = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("后端 HTTPS 地址") },
                            placeholder = { Text("https://your-domain.com") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        )
                        PaperField(
                            value = username,
                            onValueChange = { username = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("账号") },
                            singleLine = true,
                        )
                        PaperField(
                            value = password,
                            onValueChange = { password = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("密码") },
                            singleLine = true,
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { showPassword = !showPassword }) {
                                    Icon(
                                        if (showPassword) InkIcon.EyeOff else InkIcon.Eye,
                                        if (showPassword) "隐藏密码" else "显示密码",
                                    )
                                }
                            },
                        )
                        InkButton(
                            onClick = {
                                errorText = ""
                                statusText = ""
                                busy = true
                                scope.launch {
                                    runCatching {
                                        val acct = client.loginAccount(serverUrl, username, password)
                                        session = client.loadSession()
                                        password = ""
                                        runCatching {
                                            val gateway = client.fetchGateway()
                                            client.applyGatewayToNotebook(vm, gateway)
                                            val summary = client.pullSharedAssets(vm)
                                            session = client.loadSession()
                                            statusText =
                                                "已登录 ${acct.displayName}（槽位 #${acct.slot}），已接入 /v1 网关并同步 ${summary.characters} 角色、${summary.worldEntries} 设定、${summary.scripts} 剧本"
                                        }.onFailure {
                                            errorText = "账号已登录，但网关/同步失败：${it.message ?: "未知错误"}"
                                        }
                                    }.onFailure {
                                        errorText = it.message ?: "登录失败"
                                    }
                                    busy = false
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy && username.isNotBlank() && password.isNotBlank(),
                        ) {
                            Text(if (busy) "正在连接..." else "登录并同步模型与资产")
                        }
                    }
                }
            } else {
                val acct = session.account!!
                SectionCaption("当前账号")
                PaperPanel(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(InkIcon.UserRound, null, Modifier.size(28.dp), colors.primary)
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${acct.displayName} · 槽位 #${acct.slot}",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Secondary("${acct.username} · ${session.baseUrl}", lines = 2)
                        }
                        TextButton(
                            enabled = !busy,
                            onClick = {
                                client.logout()
                                session = client.loadSession()
                                statusText = ""
                                errorText = ""
                            },
                        ) {
                            Text("退出", color = colors.error)
                        }
                    }
                }

                SectionCaption("模型网关 (/v1)")
                PaperPanel(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Secondary(session.gatewayUrl.ifBlank { "${session.baseUrl}/v1" })
                        val activeSpec = session.modelSpecs.firstOrNull { it.id == currentSbModel }
                        if (activeSpec != null) {
                            val cwLabel =
                                if (activeSpec.contextWindow >= 1_000_000) "${activeSpec.contextWindow / 1_000_000}M"
                                else "${activeSpec.contextWindow / 1024}K"
                            val outLabel = if (activeSpec.maxTokens <= 0) "不限(原生上限)" else "${activeSpec.maxTokens}"
                            Secondary("上下文 $cwLabel · 最大输出 $outLabel（温度/采样由云端网关实时生效）")
                        }
                        if (session.models.isNotEmpty()) {
                            session.models.take(8).forEach { modelId ->
                                val selected = modelId == currentSbModel
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable(enabled = !busy) {
                                            busy = true
                                            errorText = ""
                                            scope.launch {
                                                runCatching {
                                                    val gw = client.fetchGateway()
                                                    client.applyGatewayToNotebook(vm, gw, overrideModel = modelId)
                                                    session = client.loadSession()
                                                    statusText = "已切换写作模型：$modelId"
                                                }.onFailure { errorText = it.message ?: "切换失败" }
                                                busy = false
                                            }
                                        }
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        if (selected) InkIcon.CircleCheck else InkIcon.Circle,
                                        null,
                                        Modifier.size(18.dp),
                                        if (selected) colors.primary else colors.outline,
                                    )
                                    Text(
                                        modelId,
                                        Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        ActionLine(InkIcon.RefreshCw, if (busy) "正在刷新..." else "刷新网关密钥与模型列表") {
                            if (busy) return@ActionLine
                            busy = true
                            errorText = ""
                            statusText = ""
                            scope.launch {
                                runCatching {
                                    val gw = client.fetchGateway()
                                    client.applyGatewayToNotebook(vm, gw)
                                    session = client.loadSession()
                                    statusText = "已更新网关与 ${gw.models.size} 个可用模型"
                                }.onFailure { errorText = it.message ?: "刷新失败" }
                                busy = false
                            }
                        }
                    }
                }

                SectionCaption("云端资产与章节同步")
                PaperPanel(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        if (session.lastSyncAt.isNotBlank()) {
                            Secondary(
                                "上次同步：${session.lastSyncAt.replace('T', ' ').substringBefore('.')}",
                                Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            )
                        }
                        ActionLine(
                            InkIcon.Download,
                            "同步云端角色 / 世界书 / 剧本 / 预设",
                            "写入当前作品《${vm.book.title}》",
                        ) {
                            if (busy) return@ActionLine
                            busy = true
                            errorText = ""
                            statusText = ""
                            scope.launch {
                                runCatching {
                                    val s = client.pullSharedAssets(vm)
                                    session = client.loadSession()
                                    statusText =
                                        "已同步：${s.characters} 角色、${s.worldEntries} 设定、${s.scripts} 剧本、${s.presets} 预设"
                                }.onFailure { errorText = it.message ?: "同步失败" }
                                busy = false
                            }
                        }
                        ActionLine(
                            InkIcon.BookOpen,
                            "拉取云端小说章节到书架",
                            "保存在「StoryBridge 云端」分组",
                        ) {
                            if (busy) return@ActionLine
                            busy = true
                            errorText = ""
                            statusText = ""
                            scope.launch {
                                runCatching {
                                    val s = client.pullOfflineNovels(vm)
                                    session = client.loadSession()
                                    statusText = "已拉取云端小说 ${s.novels} 本、章节 ${s.chapters} 章"
                                }.onFailure { errorText = it.message ?: "拉取失败" }
                                busy = false
                            }
                        }
                        ActionLine(
                            InkIcon.Upload,
                            "推送当前作品素材到云端",
                            "上传或更新当前作品的角色卡与设定条目",
                        ) {
                            if (busy) return@ActionLine
                            busy = true
                            errorText = ""
                            statusText = ""
                            scope.launch {
                                runCatching {
                                    val s = client.pushBookMaterials(vm)
                                    session = client.loadSession()
                                    if (s.characters > 0 || s.worldEntries > 0 || s.failed == 0) {
                                        statusText = "已推送 ${s.characters} 角色、${s.worldEntries} 条设定到云端"
                                    }
                                    if (s.failed > 0) {
                                        errorText = "有 ${s.failed} 项推送失败：${s.errors.take(2).joinToString("；")}"
                                    }
                                }.onFailure { errorText = it.message ?: "推送失败" }
                                busy = false
                            }
                        }
                    }
                }
            }
        }
    }
}
