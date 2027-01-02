import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:dio/dio.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:image/image.dart' as img;
import 'package:native_tavern/core/utils/path_utils.dart';
import 'package:native_tavern/data/models/character.dart';
import 'package:native_tavern/data/models/world_info.dart';
import 'package:native_tavern/data/repositories/character_repository.dart';
import 'package:native_tavern/data/repositories/world_info_repository.dart';
import 'package:native_tavern/domain/services/import_service.dart';
import 'package:shared_preferences/shared_preferences.dart';

class StoryBridgeAccount {
  final String id;
  final String username;
  final String displayName;
  final int slot;
  final String stHandle;

  const StoryBridgeAccount({
    required this.id,
    required this.username,
    required this.displayName,
    required this.slot,
    required this.stHandle,
  });

  factory StoryBridgeAccount.fromJson(Map<String, dynamic> json) =>
      StoryBridgeAccount(
        id: (json['id'] ?? '').toString(),
        username: (json['username'] ?? '').toString(),
        displayName: (json['display_name'] ?? json['username'] ?? '').toString(),
        slot: (json['slot'] is num) ? (json['slot'] as num).toInt() : 1,
        stHandle: (json['st_handle'] ?? '').toString(),
      );

  Map<String, dynamic> toJson() => {
        'id': id,
        'username': username,
        'display_name': displayName,
        'slot': slot,
        'st_handle': stHandle,
      };
}

class StoryBridgeHttpException implements Exception {
  final int? statusCode;
  final String message;

  const StoryBridgeHttpException(this.message, {this.statusCode});

  @override
  String toString() => message;
}

class StoryBridgeAuthResult {
  final String baseUrl;
  final StoryBridgeAccount account;

  const StoryBridgeAuthResult({
    required this.baseUrl,
    required this.account,
  });
}

class StoryBridgeModelSpec {
  static const int defaultContextWindow = 262144;
  static const int defaultMaxTokens = 32768;

  final String id;
  final int contextWindow;
  final int maxTokens;
  final double? temperature;
  final double? topP;
  final double? presencePenalty;
  final double? frequencyPenalty;

  const StoryBridgeModelSpec({
    required this.id,
    this.contextWindow = defaultContextWindow,
    this.maxTokens = defaultMaxTokens,
    this.temperature,
    this.topP,
    this.presencePenalty,
    this.frequencyPenalty,
  });

  static int? _asInt(dynamic v) => (v is num) ? v.toInt() : int.tryParse(v?.toString() ?? '');
  static double? _asDouble(dynamic v) => (v is num) ? v.toDouble() : double.tryParse(v?.toString() ?? '');

  factory StoryBridgeModelSpec.fromJson(Map<String, dynamic> json) {
    final cw = _asInt(json['context_window']);
    final mt = _asInt(json['max_tokens']);
    return StoryBridgeModelSpec(
      id: (json['id'] ?? '').toString().trim(),
      contextWindow: (cw != null && cw > 0) ? cw : defaultContextWindow,
      maxTokens: (mt != null && mt >= 0) ? mt : defaultMaxTokens,
      temperature: _asDouble(json['temperature']),
      topP: _asDouble(json['top_p']),
      presencePenalty: _asDouble(json['presence_penalty']),
      frequencyPenalty: _asDouble(json['frequency_penalty']),
    );
  }

  Map<String, dynamic> toJson() => {
        'id': id,
        'context_window': contextWindow,
        'max_tokens': maxTokens,
        if (temperature != null) 'temperature': temperature,
        if (topP != null) 'top_p': topP,
        if (presencePenalty != null) 'presence_penalty': presencePenalty,
        if (frequencyPenalty != null) 'frequency_penalty': frequencyPenalty,
      };
}

class StoryBridgeGatewayInfo {
  final String openaiBaseUrl;
  final String apiKey;
  final List<String> models;
  final String preferredRoleplayModel;
  final Map<String, StoryBridgeModelSpec> modelSpecs;

  const StoryBridgeGatewayInfo({
    required this.openaiBaseUrl,
    required this.apiKey,
    required this.models,
    required this.preferredRoleplayModel,
    this.modelSpecs = const {},
  });
}

class StoryBridgeLoginResult {
  final String baseUrl;
  final StoryBridgeAccount account;
  final StoryBridgeGatewayInfo gateway;

  const StoryBridgeLoginResult({
    required this.baseUrl,
    required this.account,
    required this.gateway,
  });
}

class StoryBridgeSyncResult {
  final int charactersCount;
  final int worldbooksCount;
  final int failedCount;
  final List<String> errors;

  const StoryBridgeSyncResult({
    required this.charactersCount,
    required this.worldbooksCount,
    this.failedCount = 0,
    this.errors = const [],
  });
}

class StoryBridgeService {
  /// Default prefix shown in the login server URL field before first login.
  static const String defaultBaseUrl = 'https://';

  static const String _kAccessToken = 'sb_access_token';
  static const String _kRefreshToken = 'sb_refresh_token';
  static const String _kGatewayKey = 'sb_gateway_key';

  static const String _kBaseUrl = 'storybridge_base_url';
  static const String _kAccountJson = 'storybridge_account_json';
  static const String _kGatewayUrl = 'storybridge_gateway_url';
  static const String _kModelsJson = 'storybridge_models_json';
  static const String _kModelSpecsJson = 'storybridge_model_specs_json';
  static const String _kLastSyncAt = 'storybridge_last_sync_at';
  static const String _kCharIdMap = 'storybridge_char_id_map';
  static const String _kWbIdMap = 'storybridge_wb_id_map';

  final SharedPreferences _prefs;
  final FlutterSecureStorage _secure;
  final Dio _dio;
  Future<bool>? _refreshInFlight;
  Future<StoryBridgeGatewayInfo>? _gatewayRefreshInFlight;
  void Function(String newKey)? onGatewayKeyUpdated;

  StoryBridgeService(
    this._prefs, {
    FlutterSecureStorage? secureStorage,
    Dio? dio,
  })  : _secure = secureStorage ?? const FlutterSecureStorage(),
        _dio = dio ??
            Dio(
              BaseOptions(
                connectTimeout: const Duration(seconds: 20),
                receiveTimeout: const Duration(seconds: 60),
                sendTimeout: const Duration(seconds: 60),
              ),
            );

  static String normalizeBaseUrl(String raw) {
    var trimmed = raw.trim();
    if (trimmed.isEmpty || trimmed == 'https://' || trimmed == 'http://') {
      throw Exception('请填写后端 HTTPS 地址（例如 https://your-domain.com）');
    }
    if (!trimmed.startsWith('http://') && !trimmed.startsWith('https://')) {
      trimmed = 'https://$trimmed';
    }
    while (trimmed.endsWith('/')) {
      trimmed = trimmed.substring(0, trimmed.length - 1);
    }
    final uri = Uri.tryParse(trimmed);
    if (uri == null || uri.host.isEmpty) {
      throw Exception('请填写后端 HTTPS 地址（例如 https://your-domain.com）');
    }
    return trimmed;
  }

  String get savedBaseUrl {
    final saved = (_prefs.getString(_kBaseUrl) ?? '').trim();
    if (saved.isNotEmpty) return saved;
    return defaultBaseUrl;
  }
  String? get savedGatewayUrl => _prefs.getString(_kGatewayUrl);
  String? get lastSyncAt => _prefs.getString(_kLastSyncAt);

  StoryBridgeAccount? get savedAccount {
    final raw = _prefs.getString(_kAccountJson);
    if (raw == null || raw.isEmpty) return null;
    try {
      return StoryBridgeAccount.fromJson(jsonDecode(raw) as Map<String, dynamic>);
    } catch (_) {
      return null;
    }
  }

  List<String> get savedModels {
    final raw = _prefs.getString(_kModelsJson);
    if (raw == null || raw.isEmpty) return const [];
    try {
      return (jsonDecode(raw) as List<dynamic>).map((e) => e.toString()).toList();
    } catch (_) {
      return const [];
    }
  }

  Map<String, StoryBridgeModelSpec> get savedModelSpecs {
    final raw = _prefs.getString(_kModelSpecsJson);
    if (raw == null || raw.isEmpty) return const {};
    try {
      final list = jsonDecode(raw) as List<dynamic>;
      final map = <String, StoryBridgeModelSpec>{};
      for (final item in list) {
        if (item is Map<String, dynamic>) {
          final spec = StoryBridgeModelSpec.fromJson(item);
          if (spec.id.isNotEmpty) map[spec.id] = spec;
        }
      }
      return map;
    } catch (_) {
      return const {};
    }
  }

  Future<String?> getAccessToken() => _secure.read(key: _kAccessToken);
  Future<String?> getGatewayKey() => _secure.read(key: _kGatewayKey);

  Future<String?> refreshGatewayKeyForUrl(
    String requestUrl,
    String failedApiKey,
  ) async {
    if (!(await hasSession())) return null;
    final rawGateway = (savedGatewayUrl ?? '').trim();
    String expectedBase;
    try {
      expectedBase = rawGateway.isNotEmpty
          ? rawGateway
          : '${normalizeBaseUrl(savedBaseUrl)}/v1';
    } catch (_) {
      return null;
    }
    while (expectedBase.endsWith('/')) {
      expectedBase = expectedBase.substring(0, expectedBase.length - 1);
    }
    if (requestUrl != expectedBase && !requestUrl.startsWith('$expectedBase/')) {
      return null;
    }
    final failedTrimmed = failedApiKey.trim();
    final cached = ((await getGatewayKey()) ?? '').trim();
    if (cached.isNotEmpty && cached != failedTrimmed) {
      onGatewayKeyUpdated?.call(cached);
      return cached;
    }
    final future = _gatewayRefreshInFlight ??= fetchGatewayInfo();
    try {
      final gw = await future;
      if (gw.apiKey.isNotEmpty && gw.apiKey != failedTrimmed) {
        onGatewayKeyUpdated?.call(gw.apiKey);
        return gw.apiKey;
      }
      return null;
    } catch (_) {
      return null;
    } finally {
      if (identical(_gatewayRefreshInFlight, future)) {
        _gatewayRefreshInFlight = null;
      }
    }
  }

  Future<bool> hasSession() async {
    final token = await _secure.read(key: _kAccessToken);
    return token != null && token.isNotEmpty && savedAccount != null;
  }

  String _normalizeGatewayUrl(String rawGatewayUrl, String baseUrl) {
    var trimmed = rawGatewayUrl.trim();
    if (trimmed.isEmpty) return '$baseUrl/v1';
    while (trimmed.endsWith('/')) {
      trimmed = trimmed.substring(0, trimmed.length - 1);
    }
    if (baseUrl.startsWith('https://') && trimmed.startsWith('http://')) {
      return '$baseUrl/v1';
    }
    return trimmed;
  }

  Future<StoryBridgeAuthResult> loginAccount({
    required String baseUrl,
    required String username,
    required String password,
  }) async {
    final normalized = normalizeBaseUrl(baseUrl);
    Response<Map<String, dynamic>> resp;
    try {
      resp = await _dio.post<Map<String, dynamic>>(
        '$normalized/api/auth/login',
        data: {
          'username': username.trim(),
          'password': password,
        },
      );
    } on DioException catch (e) {
      final detail = e.response?.data is Map
          ? ((e.response?.data as Map)['detail']?.toString() ?? e.message)
          : e.message;
      throw StoryBridgeHttpException(
        detail ?? '登录失败 (${e.response?.statusCode ?? 'unknown'})',
        statusCode: e.response?.statusCode,
      );
    }
    final data = resp.data ?? const <String, dynamic>{};
    final accessToken = (data['access_token'] ?? '').toString();
    final refreshToken = (data['refresh_token'] ?? '').toString();
    final accountMap = data['account'] as Map<String, dynamic>? ?? const <String, dynamic>{};
    if (accessToken.isEmpty) {
      throw Exception('登录响应缺少 access_token');
    }
    final account = StoryBridgeAccount.fromJson(accountMap);

    await _prefs.setString(_kBaseUrl, normalized);
    await _prefs.setString(_kAccountJson, jsonEncode(account.toJson()));
    await _secure.write(key: _kAccessToken, value: accessToken);
    if (refreshToken.isNotEmpty) {
      await _secure.write(key: _kRefreshToken, value: refreshToken);
    }

    return StoryBridgeAuthResult(
      baseUrl: normalized,
      account: account,
    );
  }

  Future<StoryBridgeLoginResult> login({
    required String baseUrl,
    required String username,
    required String password,
  }) async {
    final auth = await loginAccount(
      baseUrl: baseUrl,
      username: username,
      password: password,
    );
    final gateway = await fetchGatewayInfo();
    return StoryBridgeLoginResult(
      baseUrl: auth.baseUrl,
      account: auth.account,
      gateway: gateway,
    );
  }

  Future<void> logout() async {
    await _secure.delete(key: _kAccessToken);
    await _secure.delete(key: _kRefreshToken);
    await _secure.delete(key: _kGatewayKey);
    await _prefs.remove(_kAccountJson);
    await _prefs.remove(_kGatewayUrl);
    await _prefs.remove(_kModelsJson);
    await _prefs.remove(_kModelSpecsJson);
  }

  Future<bool> _refreshAccessToken() {
    final existing = _refreshInFlight;
    if (existing != null) return existing;

    final future = () async {
      final refreshToken = await _secure.read(key: _kRefreshToken);
      if (refreshToken == null || refreshToken.isEmpty) return false;
      try {
        final baseUrl = normalizeBaseUrl(savedBaseUrl);
        final resp = await _dio.post<Map<String, dynamic>>(
          '$baseUrl/api/auth/refresh',
          data: {'refresh_token': refreshToken},
        );
        final data = resp.data ?? const <String, dynamic>{};
        final newAccess = (data['access_token'] ?? '').toString();
        final newRefresh = (data['refresh_token'] ?? '').toString();
        if (newAccess.isEmpty) return false;
        await _secure.write(key: _kAccessToken, value: newAccess);
        if (newRefresh.isNotEmpty) {
          await _secure.write(key: _kRefreshToken, value: newRefresh);
        }
        return true;
      } catch (_) {
        return false;
      } finally {
        _refreshInFlight = null;
      }
    }();
    _refreshInFlight = future;
    return future;
  }

  Future<Response<T>> _authedRequest<T>(
    String method,
    String path, {
    dynamic data,
    ResponseType? responseType,
    bool retryOn401 = true,
  }) async {
    final token = await _secure.read(key: _kAccessToken);
    if (token == null || token.isEmpty) {
      throw Exception('请先登录 StoryBridge 账号');
    }
    final baseUrl = normalizeBaseUrl(savedBaseUrl);
    final url = '$baseUrl$path';
    try {
      return await _dio.request<T>(
        url,
        data: data,
        options: Options(
          method: method,
          responseType: responseType,
          headers: {'Authorization': 'Bearer $token'},
        ),
      );
    } on DioException catch (e) {
      if (retryOn401 && e.response?.statusCode == 401) {
        final refreshed = await _refreshAccessToken();
        if (refreshed) {
          return _authedRequest<T>(
            method,
            path,
            data: data,
            responseType: responseType,
            retryOn401: false,
          );
        }
      }
      final detail = e.response?.data is Map
          ? ((e.response?.data as Map)['detail']?.toString() ?? e.message)
          : e.message;
      throw StoryBridgeHttpException(
        detail ?? '网络请求失败 (${e.response?.statusCode ?? 'unknown'})',
        statusCode: e.response?.statusCode,
      );
    }
  }

  Future<StoryBridgeGatewayInfo> fetchGatewayInfo() async {
    final baseUrl = normalizeBaseUrl(savedBaseUrl);
    var gatewayKey = '';
    var gatewayUrl = '$baseUrl/v1';

    try {
      final revealResp = await _authedRequest<Map<String, dynamic>>(
        'POST',
        '/api/providers/gateway-key/reveal',
      );
      final reveal = revealResp.data ?? const <String, dynamic>{};
      gatewayKey = (reveal['full_key'] ?? '').toString().trim();
      gatewayUrl = _normalizeGatewayUrl(
        (reveal['openai_base_url'] ?? '').toString(),
        baseUrl,
      );
    } on StoryBridgeHttpException catch (e) {
      if (e.statusCode != 404 && e.statusCode != 405) {
        rethrow;
      }
      // Fallback for older deployed backends that don't expose /gateway-key/reveal yet
      try {
        final infoResp = await _authedRequest<Map<String, dynamic>>(
          'GET',
          '/api/providers/gateway-key',
        );
        final info = infoResp.data ?? const <String, dynamic>{};
        gatewayUrl = _normalizeGatewayUrl(
          (info['openai_base_url'] ?? '').toString(),
          baseUrl,
        );
      } catch (_) {}

      final cachedKey = (await _secure.read(key: _kGatewayKey) ?? '').trim();
      if (cachedKey.isNotEmpty) {
        try {
          final checkResp = await _dio.get<Map<String, dynamic>>(
            '$gatewayUrl/models',
            options: Options(headers: {'Authorization': 'Bearer $cachedKey'}),
          );
          if (checkResp.statusCode == 200) {
            gatewayKey = cachedKey;
          }
        } catch (_) {}
      }

      if (gatewayKey.isEmpty) {
        try {
          final rotateResp = await _authedRequest<Map<String, dynamic>>(
            'POST',
            '/api/providers/gateway-key/rotate',
          );
          final rotated = rotateResp.data ?? const <String, dynamic>{};
          gatewayKey = (rotated['full_key'] ?? '').toString().trim();
          gatewayUrl = _normalizeGatewayUrl(
            (rotated['openai_base_url'] ?? '').toString(),
            baseUrl,
          );
        } catch (_) {}
      }

      if (gatewayKey.isEmpty) {
        gatewayKey = (await _secure.read(key: _kAccessToken) ?? '').trim();
      }
    }

    if (gatewayKey.isEmpty) {
      throw Exception('后端未返回有效的网关密钥');
    }
    await _secure.write(key: _kGatewayKey, value: gatewayKey);
    await _prefs.setString(_kGatewayUrl, gatewayUrl);

    final models = <String>[];
    final modelSpecs = <String, StoryBridgeModelSpec>{};
    try {
      final modelsResp = await _dio.get<Map<String, dynamic>>(
        '$gatewayUrl/models',
        options: Options(headers: {'Authorization': 'Bearer $gatewayKey'}),
      );
      final rawList = modelsResp.data?['data'] as List<dynamic>? ?? const [];
      for (final item in rawList) {
        if (item is Map) {
          final spec = StoryBridgeModelSpec.fromJson(Map<String, dynamic>.from(item));
          if (spec.id.isNotEmpty && !modelSpecs.containsKey(spec.id)) {
            models.add(spec.id);
            modelSpecs[spec.id] = spec;
          }
        }
      }
    } catch (_) {
      // Fallback to /api/models if /v1/models is temporarily unavailable
      try {
        final altResp = await _authedRequest<Map<String, dynamic>>('GET', '/api/models');
        final rawList = altResp.data?['models'] as List<dynamic>? ?? const [];
        for (final item in rawList) {
          if (item is Map) {
            final spec = StoryBridgeModelSpec.fromJson(Map<String, dynamic>.from(item));
            if (spec.id.isNotEmpty && !modelSpecs.containsKey(spec.id)) {
              models.add(spec.id);
              modelSpecs[spec.id] = spec;
            }
          }
        }
      } catch (_) {}
    }

    String preferredModel = '';
    try {
      final prefResp = await _authedRequest<Map<String, dynamic>>(
        'GET',
        '/api/preferences/models',
      );
      final prefData = prefResp.data ?? const <String, dynamic>{};
      preferredModel = (prefData['roleplay_model'] ?? '').toString().trim();
      if (preferredModel.isEmpty) {
        preferredModel = (prefData['writing_model'] ?? '').toString().trim();
      }
    } catch (_) {}
    if (preferredModel.isEmpty && models.isNotEmpty) {
      preferredModel = models.first;
    }

    await _prefs.setString(_kModelsJson, jsonEncode(models));
    await _prefs.setString(
      _kModelSpecsJson,
      jsonEncode(modelSpecs.values.map((s) => s.toJson()).toList()),
    );
    return StoryBridgeGatewayInfo(
      openaiBaseUrl: gatewayUrl,
      apiKey: gatewayKey,
      models: models,
      preferredRoleplayModel: preferredModel,
      modelSpecs: modelSpecs,
    );
  }

  Map<String, String> _loadIdMap(String key) {
    final raw = _prefs.getString(key);
    if (raw == null || raw.isEmpty) return <String, String>{};
    try {
      final decoded = jsonDecode(raw) as Map<String, dynamic>;
      return decoded.map((k, v) => MapEntry(k, v.toString()));
    } catch (_) {
      return <String, String>{};
    }
  }

  Future<void> _saveIdMap(String key, Map<String, String> map) async {
    await _prefs.setString(key, jsonEncode(map));
  }

  Future<int> pullCharacters(
    ImportService importService,
    CharacterRepository charRepo,
  ) async {
    final resp = await _authedRequest<List<dynamic>>('GET', '/api/characters');
    final remoteList = resp.data ?? const <dynamic>[];
    final idMap = _loadIdMap(_kCharIdMap);
    var count = 0;

    for (final raw in remoteList) {
      if (raw is! Map<String, dynamic>) continue;
      final remoteId = (raw['id'] ?? '').toString();
      if (remoteId.isEmpty) continue;

      Character imported;
      try {
        final pngResp = await _authedRequest<List<int>>(
          'GET',
          '/api/characters/$remoteId/export/png',
          responseType: ResponseType.bytes,
        );
        final bytes = Uint8List.fromList(pngResp.data ?? const <int>[]);
        imported = await importService.importFromPngBytes(bytes);
      } catch (_) {
        final jsonResp = await _authedRequest<Map<String, dynamic>>(
          'GET',
          '/api/characters/$remoteId/export/json',
        );
        imported = await importService.importFromJson(jsonEncode(jsonResp.data ?? const {}));
      }

      final existingLocalId = idMap[remoteId];
      if (existingLocalId != null) {
        final existing = await charRepo.getCharacter(existingLocalId);
        if (existing != null) {
          final merged = imported.copyWith(
            id: existing.id,
            isFavorite: existing.isFavorite,
            createdAt: existing.createdAt,
            modifiedAt: DateTime.now(),
            assets: imported.assets ?? existing.assets,
          );
          await charRepo.updateCharacter(merged);
          count++;
          continue;
        }
      }

      final created = await charRepo.createCharacter(imported);
      idMap[remoteId] = created.id;
      count++;
    }

    await _saveIdMap(_kCharIdMap, idMap);
    return count;
  }

  Future<int> pullWorldbooks(WorldInfoRepository wiRepo) async {
    final resp = await _authedRequest<List<dynamic>>('GET', '/api/worldbooks');
    final remoteList = resp.data ?? const <dynamic>[];
    final idMap = _loadIdMap(_kWbIdMap);
    var count = 0;

    for (final raw in remoteList) {
      if (raw is! Map<String, dynamic>) continue;
      final remoteId = (raw['id'] ?? '').toString();
      if (remoteId.isEmpty) continue;
      final name = (raw['name'] ?? '未命名世界书').toString();
      final description = (raw['description'] ?? '').toString();
      final entriesRaw = raw['entries'] as List<dynamic>? ?? const <dynamic>[];

      String localId;
      final existingLocalId = idMap[remoteId];
      final existing = existingLocalId != null ? await wiRepo.getWorldInfoById(existingLocalId) : null;
      if (existing != null) {
        localId = existing.id;
        await wiRepo.updateWorldInfo(
          existing.copyWith(name: name, description: description),
        );
        // Replace entries cleanly so edits/deletions match cloud SSOT
        for (final oldEntry in existing.entries) {
          await wiRepo.deleteEntry(oldEntry.id);
        }
      } else {
        final created = await wiRepo.createWorldInfo(
          name: name,
          description: description,
          isGlobal: false,
        );
        localId = created.id;
        idMap[remoteId] = localId;
      }

      for (final rawEntry in entriesRaw) {
        if (rawEntry is! Map<String, dynamic>) continue;
        final posIndex = (rawEntry['position'] is num) ? (rawEntry['position'] as num).toInt() : 0;
        final safePos = (posIndex >= 0 && posIndex < WorldInfoPosition.values.length)
            ? WorldInfoPosition.values[posIndex]
            : WorldInfoPosition.before;
        final keys = (rawEntry['keys'] as List<dynamic>? ?? const [])
            .map((e) => e.toString())
            .where((s) => s.trim().isNotEmpty)
            .toList();
        final secondaryKeys = (rawEntry['secondary_keys'] as List<dynamic>? ?? const [])
            .map((e) => e.toString())
            .where((s) => s.trim().isNotEmpty)
            .toList();
        final added = await wiRepo.addEntry(
          worldInfoId: localId,
          keys: keys,
          secondaryKeys: secondaryKeys,
          content: (rawEntry['content'] ?? '').toString(),
          comment: (rawEntry['comment'] ?? '').toString(),
          position: safePos,
          constant: rawEntry['constant'] == true,
          selective: rawEntry['selective'] == true,
          insertionOrder: (rawEntry['sort_order'] is num) ? (rawEntry['sort_order'] as num).toInt() : 100,
        );
        if (rawEntry['enabled'] == false) {
          await wiRepo.updateEntry(added.copyWith(enabled: false));
        }
      }
      count++;
    }

    await _saveIdMap(_kWbIdMap, idMap);
    return count;
  }

  Future<StoryBridgeSyncResult> pullAll({
    required ImportService importService,
    required CharacterRepository charRepo,
    required WorldInfoRepository wiRepo,
  }) async {
    final chars = await pullCharacters(importService, charRepo);
    final wbs = await pullWorldbooks(wiRepo);
    await _prefs.setString(_kLastSyncAt, DateTime.now().toIso8601String());
    return StoryBridgeSyncResult(charactersCount: chars, worldbooksCount: wbs);
  }

  Future<Uint8List?> _loadAvatarPngBytes(Character ch) async {
    final rawPath = ch.assets?.avatarPath?.trim();
    if (rawPath == null || rawPath.isEmpty) return null;
    try {
      final absPath = await PathUtils.toAbsolutePath(rawPath);
      var file = File(absPath);
      if (!(await file.exists())) {
        file = File(rawPath);
      }
      if (!(await file.exists())) return null;
      final bytes = await file.readAsBytes();
      if (bytes.isEmpty) return null;
      final isPng = bytes.length >= 8 &&
          bytes[0] == 0x89 &&
          bytes[1] == 0x50 &&
          bytes[2] == 0x4E &&
          bytes[3] == 0x47;
      if (isPng) return bytes;
      final decoded = img.decodeImage(bytes);
      if (decoded == null) return null;
      return Uint8List.fromList(img.encodePng(decoded));
    } catch (_) {
      return null;
    }
  }

  Future<StoryBridgeSyncResult> pushAll({
    required ImportService importService,
    required CharacterRepository charRepo,
    required WorldInfoRepository wiRepo,
  }) async {
    final charMap = _loadIdMap(_kCharIdMap);
    final charReverse = <String, String>{
      for (final e in charMap.entries) e.value: e.key,
    };
    final localChars = await charRepo.getAllCharacters();
    var pushedChars = 0;
    var failedCount = 0;
    final errors = <String>[];

    Future<void> createRemoteChar(Character ch) async {
      final avatarBytes = await _loadAvatarPngBytes(ch);
      final pngBytes = await importService.exportToPng(ch, avatarBytes);
      final formData = FormData.fromMap({
        'file': MultipartFile.fromBytes(
          pngBytes,
          filename: '${ch.name.replaceAll(RegExp(r'[^a-zA-Z0-9_\-\u4e00-\u9fa5]'), '_')}.png',
        ),
      });
      final created = await _authedRequest<Map<String, dynamic>>(
        'POST',
        '/api/characters/import',
        data: formData,
      );
      final newRemoteId = (created.data?['id'] ?? '').toString();
      if (newRemoteId.isNotEmpty) {
        charMap[newRemoteId] = ch.id;
        pushedChars++;
      } else {
        throw Exception('云端未返回角色卡 ID');
      }
    }

    for (final ch in localChars) {
      final remoteId = charReverse[ch.id];
      try {
        if (remoteId != null) {
          try {
            await _authedRequest<Map<String, dynamic>>(
              'PUT',
              '/api/characters/$remoteId',
              data: {
                'name': ch.name,
                'description': ch.description,
                'personality': ch.personality,
                'scenario': ch.scenario,
                'first_mes': ch.firstMessage,
                'mes_example': ch.exampleMessages,
                'alternate_greetings': ch.alternateGreetings,
                'tags': ch.tags,
                'creator_notes': ch.creatorNotes,
                'system_prompt': ch.systemPrompt,
                'post_history_instructions': ch.postHistoryInstructions,
                'v2_extensions': ch.extensionsForExport(),
              },
            );
            pushedChars++;
          } on StoryBridgeHttpException catch (e) {
            if (e.statusCode == 404) {
              charMap.remove(remoteId);
              await createRemoteChar(ch);
            } else {
              rethrow;
            }
          }
        } else {
          await createRemoteChar(ch);
        }
      } catch (e) {
        failedCount++;
        errors.add('角色「${ch.name}」: ${e.toString().replaceFirst('Exception: ', '')}');
      }
    }
    await _saveIdMap(_kCharIdMap, charMap);

    final wbMap = _loadIdMap(_kWbIdMap);
    final wbReverse = <String, String>{
      for (final e in wbMap.entries) e.value: e.key,
    };
    final localWbs = await wiRepo.getAllWorldInfos();
    var pushedWbs = 0;

    Map<String, dynamic> buildWbPayload(WorldInfo wb) => {
          'name': wb.name,
          'description': wb.description ?? '',
          'tags': wb.tags,
          'entries': wb.entries.asMap().entries.map((entryPair) {
            final e = entryPair.value;
            return {
              'uid': entryPair.key,
              'comment': e.comment,
              'content': e.content,
              'keys': e.keys,
              'secondary_keys': e.secondaryKeys,
              'constant': e.constant,
              'selective': e.selective,
              'enabled': e.enabled,
              'position': e.position.index,
              'sort_order': e.insertionOrder,
            };
          }).toList(),
        };

    Future<void> createRemoteWb(WorldInfo wb) async {
      final created = await _authedRequest<Map<String, dynamic>>(
        'POST',
        '/api/worldbooks',
        data: buildWbPayload(wb),
      );
      final newRemoteId = (created.data?['id'] ?? '').toString();
      if (newRemoteId.isNotEmpty) {
        wbMap[newRemoteId] = wb.id;
        pushedWbs++;
      } else {
        throw Exception('云端未返回世界书 ID');
      }
    }

    for (final wb in localWbs) {
      final remoteId = wbReverse[wb.id];
      try {
        if (remoteId != null) {
          try {
            await _authedRequest<Map<String, dynamic>>(
              'PUT',
              '/api/worldbooks/$remoteId',
              data: buildWbPayload(wb),
            );
            pushedWbs++;
          } on StoryBridgeHttpException catch (e) {
            if (e.statusCode == 404) {
              wbMap.remove(remoteId);
              await createRemoteWb(wb);
            } else {
              rethrow;
            }
          }
        } else {
          await createRemoteWb(wb);
        }
      } catch (e) {
        failedCount++;
        errors.add('世界书「${wb.name}」: ${e.toString().replaceFirst('Exception: ', '')}');
      }
    }
    await _saveIdMap(_kWbIdMap, wbMap);
    await _prefs.setString(_kLastSyncAt, DateTime.now().toIso8601String());
    return StoryBridgeSyncResult(
      charactersCount: pushedChars,
      worldbooksCount: pushedWbs,
      failedCount: failedCount,
      errors: errors,
    );
  }
}
