import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:native_tavern/core/services/initialization_service.dart';
import 'package:native_tavern/data/repositories/character_repository.dart';
import 'package:native_tavern/data/services/storybridge_service.dart';
import 'package:native_tavern/domain/services/import_service.dart';
import 'package:native_tavern/domain/services/llm_service.dart';
import 'package:native_tavern/presentation/providers/character_providers.dart';
import 'package:native_tavern/presentation/providers/settings_providers.dart';
import 'package:native_tavern/presentation/providers/world_info_providers.dart';

class StoryBridgeState {
  final String baseUrl;
  final StoryBridgeAccount? account;
  final String gatewayBaseUrl;
  final List<String> availableModels;
  final Map<String, StoryBridgeModelSpec> modelSpecs;
  final String selectedModel;
  final String? lastSyncAt;
  final bool isLoading;
  final bool isSyncing;
  final String? statusMessage;
  final String? errorMessage;

  const StoryBridgeState({
    required this.baseUrl,
    this.account,
    this.gatewayBaseUrl = '',
    this.availableModels = const [],
    this.modelSpecs = const {},
    this.selectedModel = '',
    this.lastSyncAt,
    this.isLoading = false,
    this.isSyncing = false,
    this.statusMessage,
    this.errorMessage,
  });

  bool get isLoggedIn => account != null;

  StoryBridgeState copyWith({
    String? baseUrl,
    StoryBridgeAccount? account,
    bool clearAccount = false,
    String? gatewayBaseUrl,
    List<String>? availableModels,
    Map<String, StoryBridgeModelSpec>? modelSpecs,
    String? selectedModel,
    String? lastSyncAt,
    bool? isLoading,
    bool? isSyncing,
    String? statusMessage,
    bool clearStatus = false,
    String? errorMessage,
    bool clearError = false,
  }) {
    return StoryBridgeState(
      baseUrl: baseUrl ?? this.baseUrl,
      account: clearAccount ? null : (account ?? this.account),
      gatewayBaseUrl: gatewayBaseUrl ?? this.gatewayBaseUrl,
      availableModels: availableModels ?? this.availableModels,
      modelSpecs: modelSpecs ?? this.modelSpecs,
      selectedModel: selectedModel ?? this.selectedModel,
      lastSyncAt: lastSyncAt ?? this.lastSyncAt,
      isLoading: isLoading ?? this.isLoading,
      isSyncing: isSyncing ?? this.isSyncing,
      statusMessage: clearStatus ? null : (statusMessage ?? this.statusMessage),
      errorMessage: clearError ? null : (errorMessage ?? this.errorMessage),
    );
  }
}

final storyBridgeServiceProvider = Provider<StoryBridgeService>((ref) {
  final prefs = ref.watch(sharedPreferencesProvider);
  return StoryBridgeService(prefs);
});

class StoryBridgeNotifier extends StateNotifier<StoryBridgeState> {
  final StoryBridgeService _service;
  final Ref _ref;

  StoryBridgeNotifier(this._service, this._ref)
      : super(
          StoryBridgeState(
            baseUrl: _service.savedBaseUrl,
            account: _service.savedAccount,
            gatewayBaseUrl: _service.savedGatewayUrl ?? '',
            availableModels: _service.savedModels,
            modelSpecs: _service.savedModelSpecs,
            selectedModel: _ref.read(llmConfigProvider).model,
            lastSyncAt: _service.lastSyncAt,
          ),
        ) {
    _service.onGatewayKeyUpdated = (newKey) {
      if (_ref.read(llmConfigProvider).provider == LLMProvider.openAICompatible) {
        _ref.read(llmConfigProvider.notifier).updateApiKey(newKey);
      }
    };
  }

  @override
  void dispose() {
    _service.onGatewayKeyUpdated = null;
    super.dispose();
  }

  void _applyModelSpecToLlmConfig(
    LLMConfigNotifier notifier,
    StoryBridgeModelSpec? spec,
  ) {
    final contextWindow =
        (spec?.contextWindow ?? StoryBridgeModelSpec.defaultContextWindow)
            .clamp(4096, 2000000);
    final maxTokens = (spec != null && spec.maxTokens > 0)
        ? spec.maxTokens
        : StoryBridgeModelSpec.defaultMaxTokens;
    notifier.updateContextLength(contextWindow);
    notifier.updateMaxTokens(maxTokens);
    if (spec?.temperature != null) {
      notifier.updateTemperature(spec!.temperature!);
    }
    if (spec?.topP != null) {
      notifier.updateTopP(spec!.topP!);
    }
    if (spec?.presencePenalty != null) {
      notifier.updatePresencePenalty(spec!.presencePenalty!);
    }
    if (spec?.frequencyPenalty != null) {
      notifier.updateFrequencyPenalty(spec!.frequencyPenalty!);
    }
  }

  Future<void> _applyGatewayToLlmConfig(StoryBridgeGatewayInfo gateway) async {
    final notifier = _ref.read(llmConfigProvider.notifier);
    await notifier.updateProvider(LLMProvider.openAICompatible);
    notifier.updateApiUrl(gateway.openaiBaseUrl);
    notifier.updateApiKey(gateway.apiKey);
    if (gateway.preferredRoleplayModel.isNotEmpty) {
      notifier.updateModel(gateway.preferredRoleplayModel);
    }
    _applyModelSpecToLlmConfig(
      notifier,
      gateway.modelSpecs[gateway.preferredRoleplayModel],
    );
    await notifier.flushPersistence();
  }

  Future<void> loginAndConfigure({
    required String baseUrl,
    required String username,
    required String password,
  }) async {
    state = state.copyWith(isLoading: true, clearError: true, clearStatus: true);
    try {
      final auth = await _service.loginAccount(
        baseUrl: baseUrl,
        username: username,
        password: password,
      );
      state = state.copyWith(
        baseUrl: auth.baseUrl,
        account: auth.account,
        statusMessage: '已登录 ${auth.account.displayName}，正在接入 /v1 模型网关...',
        clearError: true,
      );
      try {
        final gateway = await _service.fetchGatewayInfo();
        await _applyGatewayToLlmConfig(gateway);
        state = state.copyWith(
          isLoading: false,
          gatewayBaseUrl: gateway.openaiBaseUrl,
          availableModels: gateway.models,
          modelSpecs: gateway.modelSpecs,
          selectedModel: gateway.preferredRoleplayModel,
          statusMessage: '已登录并自动接入 /v1 网关（${gateway.models.length} 个模型），正在同步云端资产...',
        );
        await pullCloudAssets();
      } catch (e) {
        state = state.copyWith(
          isLoading: false,
          clearStatus: true,
          errorMessage: '账号已登录，但网关/模型同步失败：${e.toString().replaceFirst('Exception: ', '')}',
        );
      }
    } catch (e) {
      state = state.copyWith(
        isLoading: false,
        errorMessage: e.toString().replaceFirst('Exception: ', ''),
      );
    }
  }

  Future<void> refreshGateway() async {
    state = state.copyWith(isLoading: true, clearError: true, clearStatus: true);
    try {
      final gateway = await _service.fetchGatewayInfo();
      await _applyGatewayToLlmConfig(gateway);
      state = state.copyWith(
        isLoading: false,
        gatewayBaseUrl: gateway.openaiBaseUrl,
        availableModels: gateway.models,
        modelSpecs: gateway.modelSpecs,
        selectedModel: gateway.preferredRoleplayModel,
        statusMessage: '已刷新网关地址、密钥与模型列表（共 ${gateway.models.length} 个模型）',
      );
    } catch (e) {
      state = state.copyWith(
        isLoading: false,
        errorMessage: e.toString().replaceFirst('Exception: ', ''),
      );
    }
  }

  Future<void> selectModel(String modelId) async {
    final notifier = _ref.read(llmConfigProvider.notifier);
    await notifier.updateProvider(LLMProvider.openAICompatible);
    notifier.updateModel(modelId);
    _applyModelSpecToLlmConfig(notifier, state.modelSpecs[modelId]);
    await notifier.flushPersistence();
    state = state.copyWith(
      selectedModel: modelId,
      statusMessage: '已切换当前模型为：$modelId',
      clearError: true,
    );
  }

  Future<void> pullCloudAssets() async {
    state = state.copyWith(isSyncing: true, clearError: true, clearStatus: true);
    try {
      final dataPath = _ref.read(dataPathProvider);
      final importService = ImportService(dataPath);
      final charRepo = _ref.read(characterRepositoryProvider);
      final wiRepo = _ref.read(worldInfoRepositoryProvider);
      final result = await _service.pullAll(
        importService: importService,
        charRepo: charRepo,
        wiRepo: wiRepo,
      );
      await _ref.read(characterListProvider.notifier).refresh();
      _ref.invalidate(allWorldInfosProvider);
      _ref.invalidate(worldInfoEntryCountsProvider);
      state = state.copyWith(
        isSyncing: false,
        lastSyncAt: _service.lastSyncAt,
        statusMessage: '已从云端拉取 ${result.charactersCount} 张角色卡、${result.worldbooksCount} 本世界书',
      );
    } catch (e) {
      state = state.copyWith(
        isSyncing: false,
        errorMessage: e.toString().replaceFirst('Exception: ', ''),
      );
    }
  }

  Future<void> pushLocalAssets() async {
    state = state.copyWith(isSyncing: true, clearError: true, clearStatus: true);
    try {
      final dataPath = _ref.read(dataPathProvider);
      final importService = ImportService(dataPath);
      final charRepo = _ref.read(characterRepositoryProvider);
      final wiRepo = _ref.read(worldInfoRepositoryProvider);
      final result = await _service.pushAll(
        importService: importService,
        charRepo: charRepo,
        wiRepo: wiRepo,
      );
      if (result.failedCount > 0) {
        final hasSuccess = (result.charactersCount + result.worldbooksCount) > 0;
        state = state.copyWith(
          isSyncing: false,
          lastSyncAt: _service.lastSyncAt,
          statusMessage: hasSuccess
              ? '已推送 ${result.charactersCount} 张角色卡、${result.worldbooksCount} 本世界书到云端'
              : null,
          clearStatus: !hasSuccess,
          errorMessage: '有 ${result.failedCount} 项推送失败：${result.errors.take(3).join('；')}',
        );
      } else {
        state = state.copyWith(
          isSyncing: false,
          lastSyncAt: _service.lastSyncAt,
          statusMessage: '已推送 ${result.charactersCount} 张角色卡、${result.worldbooksCount} 本世界书到云端',
          clearError: true,
        );
      }
    } catch (e) {
      state = state.copyWith(
        isSyncing: false,
        errorMessage: e.toString().replaceFirst('Exception: ', ''),
      );
    }
  }

  Future<void> logout() async {
    await _service.logout();
    state = StoryBridgeState(baseUrl: _service.savedBaseUrl);
  }
}

final storyBridgeProvider =
    StateNotifierProvider<StoryBridgeNotifier, StoryBridgeState>((ref) {
  final service = ref.watch(storyBridgeServiceProvider);
  return StoryBridgeNotifier(service, ref);
});
