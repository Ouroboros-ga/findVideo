package com.storybridge.app.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.storybridge.app.data.model.ModelPreferencesDto
import com.storybridge.app.ui.MainUiState
import com.storybridge.app.ui.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: MainUiState,
    viewModel: MainViewModel,
    onClearWebViewSession: () -> Unit,
    onOpenOfflineReader: () -> Unit,
) {
    val context = LocalContext.current
    var planning by remember(state.modelPreferences) { mutableStateOf(state.modelPreferences.planningModel) }
    var writing by remember(state.modelPreferences) { mutableStateOf(state.modelPreferences.writingModel) }
    var roleplay by remember(state.modelPreferences) { mutableStateOf(state.modelPreferences.roleplayModel) }
    var embedding by remember(state.modelPreferences) { mutableStateOf(state.modelPreferences.embeddingModel) }

    var showLogoutConfirm by remember { mutableStateOf(false) }
    var showClearCacheConfirm by remember { mutableStateOf(false) }

    val acct = state.session?.account

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Account Profile & Isolation Slot Card
        Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = CircleShape,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = (acct?.username?.firstOrNull()?.uppercaseChar() ?: 'S').toString(),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(acct?.displayName ?: "-", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "@${acct?.username ?: "-"} · 独立槽位 #${acct?.slot ?: "-"} · 酒馆目录 ${acct?.stHandle ?: "-"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text(
                    "后端地址：${state.apiBaseUrl}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = { showLogoutConfirm = true },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("logout_switch_btn"),
                ) {
                    Icon(Icons.Default.Logout, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("退出登录 / 切换账号")
                }
            }
        }

        // Offline Cache & Reader (placed right under Account for immediate offline access)
        Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("离线缓存与本地阅读", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "Room 本地分区缓存 · 断网自动切换只读保护",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CacheStatChip("世界书", state.worldbooks.size, Modifier.weight(1f))
                    CacheStatChip("角色卡", state.characters.size, Modifier.weight(1f))
                    CacheStatChip("剧本", state.scripts.size, Modifier.weight(1f))
                    CacheStatChip("章节", state.novelChapters.size, Modifier.weight(1f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            viewModel.refreshAssets()
                            viewModel.syncOfflineNovels()
                        },
                        enabled = !state.isOfflineReadOnly && !state.isBusy,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("sync_offline_btn"),
                    ) {
                        Text(if (state.isBusy) "同步中..." else "同步缓存")
                    }
                    OutlinedButton(
                        onClick = onOpenOfflineReader,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("open_offline_reader_btn"),
                    ) {
                        Text("离线阅读器")
                    }
                }
                TextButton(
                    onClick = { showClearCacheConfirm = true },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("清空当前账号本地缓存")
                }
            }
        }

        // Model Pool & Preferences (new-api)
        Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("默认模型偏好 (new-api)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "按创作场景搭配最优模型，仅影响当前账号",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(
                        onClick = { viewModel.refreshModelsAndPreferences() },
                        enabled = !state.isOfflineReadOnly,
                    ) { Text("刷新模型") }
                }

                val modelIds = state.availableModels.map { it.id }
                ModelPickerField("大纲规划模型", "剧本开书与章节大纲推演", planning, modelIds) { planning = it }
                ModelPickerField("正文写作模型", "批量正文撰写与酒馆润色写回", writing, modelIds) { writing = it }
                ModelPickerField("酒馆扮演模型", "角色细腻对话与文风互动", roleplay, modelIds) { roleplay = it }
                ModelPickerField("向量检索模型", "长篇记忆与设定检索嵌入", embedding, modelIds) { embedding = it }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            viewModel.saveModelPreferences(
                                ModelPreferencesDto(
                                    planningModel = planning,
                                    writingModel = writing,
                                    roleplayModel = roleplay,
                                    embeddingModel = embedding,
                                )
                            )
                        },
                        enabled = !state.isOfflineReadOnly && !state.isBusy,
                    ) {
                        Text("保存偏好")
                    }
                    val adminUrl = acct?.newApiAdminUrl.orEmpty()
                    if (adminUrl.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(adminUrl)))
                                }
                            }
                        ) {
                            Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("new-api 后台")
                        }
                    }
                }
            }
        }
    }

    if (showLogoutConfirm) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirm = false },
            title = { Text("退出登录 / 切换账号") },
            text = {
                Text("退出后将立即清空本机当前账号的 Room 离线缓存、角色头像与 WebView Cookie / WebStorage，确保切换账号后绝不残留旧会话。")
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        showLogoutConfirm = false
                        viewModel.logoutAndSwitchAccount(onCleared = onClearWebViewSession)
                    },
                ) { Text("确认退出") }
            },
            dismissButton = { TextButton(onClick = { showLogoutConfirm = false }) { Text("取消") } },
        )
    }

    if (showClearCacheConfirm) {
        AlertDialog(
            onDismissRequest = { showClearCacheConfirm = false },
            title = { Text("清空本地离线缓存") },
            text = { Text("仅清理手机本地 Room 缓存与离线头像，不会删除云端共享资产库或小说内容。") },
            confirmButton = {
                Button(
                    onClick = {
                        showClearCacheConfirm = false
                        viewModel.clearOfflineCache()
                    }
                ) { Text("确认清理") }
            },
            dismissButton = { TextButton(onClick = { showClearCacheConfirm = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun CacheStatChip(label: String, count: Int, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("$count", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelPickerField(
    label: String,
    hint: String,
    value: String,
    options: List<String>,
    onChange: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = !expanded }) {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            label = { Text(label) },
            supportingText = { Text(hint) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            singleLine = true,
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryEditable)
                .fillMaxWidth(),
        )
        if (options.isNotEmpty()) {
            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { modelId ->
                    DropdownMenuItem(
                        text = { Text(modelId) },
                        onClick = {
                            onChange(modelId)
                            expanded = false
                        },
                    )
                }
            }
        }
    }
}
