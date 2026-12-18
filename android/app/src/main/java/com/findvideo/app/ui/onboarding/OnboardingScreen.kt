package com.findvideo.app.ui.onboarding

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderSpecial
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.findvideo.app.data.network.BackendApiClient
import com.findvideo.app.data.prefs.SettingsStore
import com.findvideo.app.data.storage.StorageManager
import com.findvideo.app.ui.theme.FindBlue
import com.findvideo.app.ui.theme.FindMuted
import com.findvideo.app.ui.theme.FindRed
import kotlinx.coroutines.launch

@Composable
fun OnboardingScreen(
    settingsStore: SettingsStore,
    apiClient: BackendApiClient,
    storageManager: StorageManager,
    onCompleted: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var serverUrl by remember { mutableStateOf(settingsStore.state.value.activeBaseUrl) }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var hasAllFiles by remember { mutableStateOf(storageManager.hasAllFilesAccess()) }

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "欢迎使用 拾光 · FindVideo",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "个人无广告双模媒体采集客户端：内置多标签浏览器支持 X 与 B站（PC端）本机直采，其他平台（YouTube / 抖音 / 小红书）连接后端即可一键提取原图与音视频。",
                style = MaterialTheme.typography.bodyMedium,
                color = FindMuted
            )

            // Storage permission card
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Outlined.FolderSpecial, contentDescription = null, tint = FindBlue)
                        Text("隐私隔离存储权限", fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        text = "文件将平铺保存至 Download/FindVideo/<平台>/，并自动创建 .nomedia 避免混入系统相册。",
                        style = MaterialTheme.typography.bodySmall,
                        color = FindMuted
                    )
                    if (hasAllFiles) {
                        Text("已授予所有文件访问权限 ✓", color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Medium)
                    } else {
                        OutlinedButton(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    val intent = Intent(
                                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                        Uri.parse("package:${context.packageName}")
                                    )
                                    context.startActivity(intent)
                                }
                                hasAllFiles = storageManager.hasAllFilesAccess()
                            }
                        ) {
                            Text("前往开启「所有文件访问权限」")
                        }
                    }
                }
            }

            // Backend connection card
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Outlined.LockOpen, contentDescription = null, tint = FindBlue)
                        Text("配置 FindVideo 后端服务", fontWeight = FontWeight.SemiBold)
                    }

                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it },
                        label = { Text("后端地址（公网 HTTPS 或局域网 HTTP）") },
                        placeholder = { Text("https://ai.zsitai.xyz") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("访问密码（留空使用预置密钥）") },
                        placeholder = { Text("已预置默认访问密码，可直接连接") },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            if (password.isNotEmpty()) {
                                TextButton(onClick = { showPassword = !showPassword }) {
                                    Text(if (showPassword) "隐藏" else "显示")
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (!errorMsg.isNullOrBlank()) {
                        Text(errorMsg!!, color = FindRed, style = MaterialTheme.typography.bodySmall)
                    }

                    Button(
                        onClick = {
                            scope.launch {
                                loading = true
                                errorMsg = null
                                val clean = settingsStore.normalizeUrl(serverUrl)
                                val effectivePassword = password.ifBlank { settingsStore.defaultAccessPassword() }
                                settingsStore.updateServerUrls(
                                    activeUrl = clean,
                                    lanUrl = if (clean.startsWith("http://")) clean else null,
                                    publicUrl = if (clean.startsWith("https://")) clean else null
                                )
                                val result = apiClient.login(clean, effectivePassword)
                                loading = false
                                result.onSuccess {
                                    storageManager.ensureNomediaAndPlatformDirs()
                                    onCompleted()
                                }.onFailure { err ->
                                    errorMsg = err.message ?: "连接失败"
                                }
                            }
                        },
                        enabled = !loading && serverUrl.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (loading) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.height(18.dp)
                            )
                        } else {
                            Text("验证连接并进入")
                        }
                    }

                    TextButton(
                        onClick = {
                            storageManager.ensureNomediaAndPlatformDirs()
                            settingsStore.markOnboardingDone(skippedBackend = true)
                            onCompleted()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("先跳过后端，仅使用内置浏览器")
                    }
                }
            }
        }
    }
}
