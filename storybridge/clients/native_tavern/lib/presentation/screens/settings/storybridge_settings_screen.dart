import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:native_tavern/presentation/providers/storybridge_providers.dart';

/// Minimal StoryBridge account & cloud sync settings screen.
/// Strictly reuses NativeTavern's active Material theme and layout idioms.
class StoryBridgeSettingsScreen extends ConsumerStatefulWidget {
  const StoryBridgeSettingsScreen({super.key});

  @override
  ConsumerState<StoryBridgeSettingsScreen> createState() =>
      _StoryBridgeSettingsScreenState();
}

class _StoryBridgeSettingsScreenState
    extends ConsumerState<StoryBridgeSettingsScreen> {
  late final TextEditingController _urlController;
  final TextEditingController _usernameController = TextEditingController();
  final TextEditingController _passwordController = TextEditingController();
  bool _obscurePassword = true;

  @override
  void initState() {
    super.initState();
    final sbState = ref.read(storyBridgeProvider);
    _urlController = TextEditingController(text: sbState.baseUrl);
  }

  @override
  void dispose() {
    _urlController.dispose();
    _usernameController.dispose();
    _passwordController.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final sb = ref.watch(storyBridgeProvider);
    final theme = Theme.of(context);

    return Scaffold(
      appBar: AppBar(
        title: const Text('StoryBridge 云同步'),
      ),
      body: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          if (sb.errorMessage != null) ...[
            Card(
              color: theme.colorScheme.errorContainer,
              child: Padding(
                padding: const EdgeInsets.all(12),
                child: Row(
                  children: [
                    Icon(Icons.error_outline, color: theme.colorScheme.onErrorContainer),
                    const SizedBox(width: 8),
                    Expanded(
                      child: Text(
                        sb.errorMessage!,
                        style: TextStyle(color: theme.colorScheme.onErrorContainer),
                      ),
                    ),
                  ],
                ),
              ),
            ),
            const SizedBox(height: 12),
          ],
          if (sb.statusMessage != null) ...[
            Card(
              color: theme.colorScheme.primaryContainer,
              child: Padding(
                padding: const EdgeInsets.all(12),
                child: Row(
                  children: [
                    Icon(Icons.check_circle_outline, color: theme.colorScheme.onPrimaryContainer),
                    const SizedBox(width: 8),
                    Expanded(
                      child: Text(
                        sb.statusMessage!,
                        style: TextStyle(color: theme.colorScheme.onPrimaryContainer),
                      ),
                    ),
                  ],
                ),
              ),
            ),
            const SizedBox(height: 12),
          ],
          if (!sb.isLoggedIn) ...[
            Card(
              child: Padding(
                padding: const EdgeInsets.all(16),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    Text(
                      '登录 StoryBridge 后端',
                      style: theme.textTheme.titleMedium,
                    ),
                    const SizedBox(height: 4),
                    Text(
                      '登录后将自动配置 /v1 OpenAI 兼容模型网关，并同步你的角色卡与世界书。',
                      style: theme.textTheme.bodySmall,
                    ),
                    const SizedBox(height: 16),
                    TextField(
                      controller: _urlController,
                      keyboardType: TextInputType.url,
                      decoration: const InputDecoration(
                        labelText: '后端 HTTPS 地址',
                        hintText: 'https://your-domain.com',
                        prefixIcon: Icon(Icons.dns_outlined),
                        border: OutlineInputBorder(),
                      ),
                    ),
                    const SizedBox(height: 12),
                    TextField(
                      controller: _usernameController,
                      decoration: const InputDecoration(
                        labelText: '账号',
                        prefixIcon: Icon(Icons.person_outline),
                        border: OutlineInputBorder(),
                      ),
                    ),
                    const SizedBox(height: 12),
                    TextField(
                      controller: _passwordController,
                      obscureText: _obscurePassword,
                      decoration: InputDecoration(
                        labelText: '密码',
                        prefixIcon: const Icon(Icons.lock_outline),
                        border: const OutlineInputBorder(),
                        suffixIcon: IconButton(
                          icon: Icon(
                            _obscurePassword
                                ? Icons.visibility_outlined
                                : Icons.visibility_off_outlined,
                          ),
                          onPressed: () =>
                              setState(() => _obscurePassword = !_obscurePassword),
                        ),
                      ),
                    ),
                    const SizedBox(height: 16),
                    FilledButton.icon(
                      onPressed: sb.isLoading
                          ? null
                          : () => ref
                              .read(storyBridgeProvider.notifier)
                              .loginAndConfigure(
                                baseUrl: _urlController.text,
                                username: _usernameController.text,
                                password: _passwordController.text,
                              ),
                      icon: sb.isLoading
                          ? const SizedBox(
                              width: 18,
                              height: 18,
                              child: CircularProgressIndicator(strokeWidth: 2),
                            )
                          : const Icon(Icons.login),
                      label: Text(sb.isLoading ? '正在连接...' : '登录并同步模型与资产'),
                    ),
                  ],
                ),
              ),
            ),
          ] else ...[
            Card(
              child: ListTile(
                leading: const Icon(Icons.account_circle_outlined),
                title: Text('${sb.account!.displayName} · 槽位 #${sb.account!.slot}'),
                subtitle: Text('${sb.account!.username} · ${sb.baseUrl}'),
                trailing: TextButton(
                  onPressed: (sb.isLoading || sb.isSyncing)
                      ? null
                      : () => ref.read(storyBridgeProvider.notifier).logout(),
                  child: const Text('退出登录'),
                ),
              ),
            ),
            const SizedBox(height: 12),
            Card(
              child: Padding(
                padding: const EdgeInsets.all(16),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    Text('模型网关 (/v1)', style: theme.textTheme.titleMedium),
                    const SizedBox(height: 4),
                    Text(
                      sb.gatewayBaseUrl.isEmpty ? '${sb.baseUrl}/v1' : sb.gatewayBaseUrl,
                      style: theme.textTheme.bodySmall,
                    ),
                    const SizedBox(height: 12),
                    if (sb.availableModels.isNotEmpty)
                      DropdownButtonFormField<String>(
                        value: sb.availableModels.contains(sb.selectedModel)
                            ? sb.selectedModel
                            : sb.availableModels.first,
                        isExpanded: true,
                        decoration: const InputDecoration(
                          labelText: '当前酒馆模型',
                          border: OutlineInputBorder(),
                        ),
                        items: sb.availableModels
                            .map((m) => DropdownMenuItem(value: m, child: Text(m)))
                            .toList(),
                        onChanged: (value) {
                          if (value != null) {
                            ref.read(storyBridgeProvider.notifier).selectModel(value);
                          }
                        },
                      ),
                    const SizedBox(height: 12),
                    OutlinedButton.icon(
                      onPressed: sb.isLoading
                          ? null
                          : () => ref.read(storyBridgeProvider.notifier).refreshGateway(),
                      icon: const Icon(Icons.refresh),
                      label: const Text('刷新网关密钥与模型列表'),
                    ),
                  ],
                ),
              ),
            ),
            const SizedBox(height: 12),
            Card(
              child: Padding(
                padding: const EdgeInsets.all(16),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    Text('角色卡与世界书同步', style: theme.textTheme.titleMedium),
                    if (sb.lastSyncAt != null) ...[
                      const SizedBox(height: 4),
                      Text(
                        '上次同步：${sb.lastSyncAt!.replaceFirst('T', ' ').split('.').first}',
                        style: theme.textTheme.bodySmall,
                      ),
                    ],
                    const SizedBox(height: 12),
                    FilledButton.icon(
                      onPressed: sb.isSyncing
                          ? null
                          : () => ref.read(storyBridgeProvider.notifier).pullCloudAssets(),
                      icon: sb.isSyncing
                          ? const SizedBox(
                              width: 18,
                              height: 18,
                              child: CircularProgressIndicator(strokeWidth: 2),
                            )
                          : const Icon(Icons.cloud_download_outlined),
                      label: const Text('从云端拉取角色卡与世界书'),
                    ),
                    const SizedBox(height: 8),
                    OutlinedButton.icon(
                      onPressed: sb.isSyncing
                          ? null
                          : () => ref.read(storyBridgeProvider.notifier).pushLocalAssets(),
                      icon: const Icon(Icons.cloud_upload_outlined),
                      label: const Text('推送本地角色卡与世界书到云端'),
                    ),
                  ],
                ),
              ),
            ),
          ],
        ],
      ),
    );
  }
}
