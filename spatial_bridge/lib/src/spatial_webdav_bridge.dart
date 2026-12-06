import 'dart:async';
import 'dart:io';

import 'package:dio/dio.dart';
import 'package:flutter/foundation.dart' show visibleForTesting;
import 'package:flutter/services.dart';
import 'package:kazumi/modules/history/history_module.dart';
import 'package:kazumi/services/storage/storage.dart';
import 'package:kazumi/services/sync/history_sync_service.dart';
import 'package:kazumi/services/sync/webdav.dart';
import 'package:kazumi/utils/async_serial_queue.dart';
import 'package:path_provider/path_provider.dart';
import 'package:webdav_client/webdav_client.dart' as webdav;

import 'spatial_bridge_api.g.dart';
import 'spatial_webdav_history_guard.dart';

typedef _EndpointSettings = ({Uri url, String username, String password});
typedef _StoredSettings = ({String url, String username, String password});

class SpatialWebDavBridge {
  const SpatialWebDavBridge()
    : _allowLoopbackHttp = const bool.fromEnvironment(
        'KAZUMI_WEBDAV_LOOPBACK_FIXTURE',
      );

  @visibleForTesting
  const SpatialWebDavBridge.forTesting() : _allowLoopbackHttp = true;

  final bool _allowLoopbackHttp;
  static final _operations = AsyncSerialQueue();
  static final _controlCharacters = RegExp(r'[\x00-\x1f\x7f]');
  static const _connectionBudget = Duration(seconds: 20);
  static const _syncBudget = Duration(minutes: 2);

  Future<SpatialWebDavSettings> getWebDavSettings() =>
      _operations.run(() async => _settingsSnapshot());

  Future<SpatialWebDavSettings> saveWebDavSettings(
    SpatialWebDavSettings settings,
  ) => _operations.run(() async {
    final previous = _readStored();
    final oldEndpoint = _parseStored(previous);
    final candidate = _resolveCandidate(settings, oldEndpoint);
    final clear =
        settings.url.trim().isEmpty &&
        settings.username.trim().isEmpty &&
        (settings.password ?? '').isEmpty;
    if (candidate == null && !clear) {
      throw PlatformException(
        code: 'webdav_invalid_settings',
        message: 'Enter a valid WebDAV server address.',
      );
    }

    final identityChanged =
        candidate?.url != oldEndpoint?.url ||
        candidate?.username != oldEndpoint?.username;
    final oldCheckpoint = GStorage.getSetting(
      SettingsKeys.historySyncSnapshotInitialized,
    );
    try {
      if (identityChanged) {
        // A partial settings write must never send the old password to a new account.
        await GStorage.putSetting(SettingsKeys.webDavPassword, '');
        await GStorage.putSetting(
          SettingsKeys.historySyncSnapshotInitialized,
          false,
        );
      }
      await GStorage.putSetting(
        SettingsKeys.webDavURL,
        candidate?.url.toString() ?? '',
      );
      await GStorage.putSetting(
        SettingsKeys.webDavUsername,
        candidate?.username ?? '',
      );
      await GStorage.putSetting(
        SettingsKeys.webDavPassword,
        candidate?.password ?? '',
      );
    } catch (_) {
      await _restoreSettings(previous, oldCheckpoint);
      throw PlatformException(
        code: 'webdav_settings_unavailable',
        message: 'Kazumi could not save the WebDAV settings.',
      );
    }
    return _settingsSnapshot();
  });

  Future<SpatialWebDavResult> testWebDavConnection(
    SpatialWebDavSettings settings,
  ) => _operations.run(() async {
    final config = _resolveCandidate(settings, _parseStored(_readStored()));
    if (config == null) return _result('webdav_invalid_settings');

    return _withClient(
      config,
      budget: _connectionBudget,
      failureCode: 'webdav_connection_failed',
      operation: _checkCollection,
    );
  });

  Future<SpatialWebDavResult> syncWebDavHistory() => _operations.run(() async {
    final config = _parseStored(_readStored());
    if (config == null) return _result('webdav_not_configured');

    return _withClient(
      config,
      budget: _syncBudget,
      failureCode: 'webdav_sync_failed',
      operation: (client) async {
        await _checkCollection(client);
        final support = await getApplicationSupportDirectory();
        final service = WebDav();
        final guarded = SpatialWebDavHistoryGuard(client);
        // The upstream init creates its own client. Install this guarded client
        // instead; syncHistory prepares the local and remote directories itself.
        service.client = guarded;
        service.webDavLocalTempDirectory = Directory(
          '${support.path}/webdavTemp',
        );
        service.initialized = true;
        try {
          await service.syncHistory();
        } finally {
          service.initialized = false;
          guarded.verify();
        }
      },
    );
  });

  Future<void> appendLocalHistoryProgress({
    required History history,
    required int episode,
    required int road,
    required int progressMs,
    required int updatedAt,
  }) async {
    if (_parseStored(_readStored()) == null) return;
    try {
      // Later manual syncs publish the local journal. This records it without
      // enabling Kazumi's automatic WebDAV flags or making a server request.
      await HistorySyncService().appendUpsertProgress(
        history: history,
        episode: episode,
        road: road,
        progressMs: progressMs,
        updatedAt: updatedAt,
      );
    } catch (_) {
      await GStorage.putSetting(
        SettingsKeys.historySyncSnapshotInitialized,
        false,
      );
    }
  }

  Future<void> appendLocalHistoryRemoval(History history) async {
    if (_parseStored(_readStored()) == null) return;
    await HistorySyncService().appendDeleteHistory(history);
  }

  static Future<void> _checkCollection(webdav.Client client) async {
    final collectionOnly = InterceptorsWrapper(
      onRequest: (options, handler) {
        options.headers['depth'] = '0';
        handler.next(options);
      },
    );
    client.c.interceptors.add(collectionOnly);
    try {
      final properties = await client.readProps('/');
      if (properties.isDir != true) {
        throw StateError('Expected a WebDAV collection.');
      }
    } finally {
      client.c.interceptors.remove(collectionOnly);
    }
  }

  static Future<SpatialWebDavResult> _withClient(
    _EndpointSettings config, {
    required Duration budget,
    required String failureCode,
    required Future<void> Function(webdav.Client) operation,
  }) async {
    final client = webdav.newClient(
      config.url.toString(),
      user: config.username,
      password: config.password,
      debug: false,
    );
    final token = CancelToken();
    client.setConnectTimeout(10000);
    client.setSendTimeout(30000);
    client.setReceiveTimeout(30000);
    client.setHeaders({'accept-charset': 'utf-8'});
    client.c.options.contentType = 'application/octet-stream';
    client.c.interceptors.add(
      InterceptorsWrapper(
        onRequest: (options, handler) {
          final destination = options.headers['destination'];
          final target = destination is String
              ? _moveDestination(config.url, destination)
              : null;
          if (!_withinRoot(config.url, options.uri) ||
              (destination != null && target == null)) {
            handler.reject(DioException(requestOptions: options));
            return;
          }
          if (target != null) {
            options.headers['destination'] = target.toString();
          }
          options.followRedirects = false;
          options.cancelToken = token;
          handler.next(options);
        },
        onResponse: (response, handler) {
          final status = response.statusCode;
          if (status != null && status >= 300 && status < 400) {
            // The WebDAV client otherwise follows some redirects itself.
            handler.reject(
              DioException.badResponse(
                statusCode: status,
                requestOptions: response.requestOptions,
                response: response,
              ),
            );
            return;
          }
          handler.next(response);
        },
      ),
    );

    var expired = false;
    final timer = Timer(budget, () {
      expired = true;
      token.cancel();
      client.c.close(force: true);
    });
    try {
      // Wait for upstream local merge and cleanup even after transport cancellation.
      await operation(client);
      return _result(expired ? 'webdav_timeout' : 'webdav_ok');
    } on WebDavHistoryProblem catch (problem) {
      return _result(expired ? 'webdav_timeout' : problem.code);
    } on DioException catch (error) {
      if (expired ||
          error.type == DioExceptionType.connectionTimeout ||
          error.type == DioExceptionType.receiveTimeout ||
          error.type == DioExceptionType.sendTimeout) {
        return _result('webdav_timeout');
      }
      final status = error.response?.statusCode;
      return _result(
        status == 401 || status == 403
            ? 'webdav_authentication_failed'
            : failureCode,
      );
    } catch (_) {
      return _result(expired ? 'webdav_timeout' : failureCode);
    } finally {
      timer.cancel();
      client.c.close(force: true);
    }
  }

  static bool _withinRoot(Uri root, Uri? target) =>
      target != null &&
      target.scheme == root.scheme &&
      target.host == root.host &&
      target.port == root.port &&
      target.userInfo.isEmpty &&
      !target.hasQuery &&
      !target.hasFragment &&
      target.normalizePath().path.startsWith(root.path) &&
      !_hasEncodedSeparators(target);

  static Uri? _moveDestination(Uri root, String value) {
    final direct = Uri.tryParse(value);
    if (_withinRoot(root, direct)) return direct;

    // The pinned DAV client applies encodeFull to MOVE's full URI, including
    // an already escaped mount path. Normalize only the known root prefix.
    final escapedRoot = Uri.encodeFull(root.toString());
    if (!value.startsWith(escapedRoot)) return null;
    final corrected = Uri.tryParse(
      '$root${value.substring(escapedRoot.length)}',
    );
    return _withinRoot(root, corrected) ? corrected : null;
  }

  static bool _hasEncodedSeparators(Uri uri) => uri.pathSegments.any(
    (segment) => segment.contains('/') || segment.contains('\\'),
  );

  _EndpointSettings? _resolveCandidate(
    SpatialWebDavSettings settings,
    _EndpointSettings? saved,
  ) {
    final endpoint = _canonicalEndpoint(settings.url);
    final username = settings.username.trim();
    if (endpoint == null || _controlCharacters.hasMatch(username)) return null;
    final sameAccount =
        saved != null && saved.url == endpoint && saved.username == username;
    return (
      url: endpoint,
      username: username,
      password: settings.password ?? (sameAccount ? saved.password : ''),
    );
  }

  _EndpointSettings? _parseStored(_StoredSettings stored) {
    final endpoint = _canonicalEndpoint(stored.url);
    final username = stored.username.trim();
    if (endpoint == null || _controlCharacters.hasMatch(username)) return null;
    return (url: endpoint, username: username, password: stored.password);
  }

  Uri? _canonicalEndpoint(String input) {
    final value = input.trim();
    if (value.isEmpty || _controlCharacters.hasMatch(value)) return null;
    final uri = Uri.tryParse(value);
    if (uri == null ||
        uri.host.isEmpty ||
        uri.authority.contains('@') ||
        uri.hasQuery ||
        uri.hasFragment ||
        _hasEncodedSeparators(uri) ||
        (uri.scheme != 'https' &&
            (!_allowLoopbackHttp ||
                uri.scheme != 'http' ||
                uri.host != '127.0.0.1'))) {
      return null;
    }
    final normalized = uri.normalizePath().toString().replaceFirst(
      RegExp(r'/+$'),
      '',
    );
    return Uri.parse('$normalized/');
  }

  static _StoredSettings _readStored() => (
    url: GStorage.getSetting(SettingsKeys.webDavURL),
    username: GStorage.getSetting(SettingsKeys.webDavUsername),
    password: GStorage.getSetting(SettingsKeys.webDavPassword),
  );

  SpatialWebDavSettings _settingsSnapshot() {
    final saved = _parseStored(_readStored());
    return SpatialWebDavSettings(
      url: saved?.url.toString() ?? '',
      username: saved?.username ?? '',
      hasSavedPassword: saved?.password.isNotEmpty ?? false,
    );
  }

  static Future<void> _restoreSettings(
    _StoredSettings previous,
    bool checkpoint,
  ) async {
    try {
      await GStorage.putSetting(SettingsKeys.webDavPassword, '');
      await GStorage.putSetting(SettingsKeys.webDavURL, previous.url);
      await GStorage.putSetting(SettingsKeys.webDavUsername, previous.username);
      await GStorage.putSetting(
        SettingsKeys.historySyncSnapshotInitialized,
        checkpoint,
      );
      await GStorage.putSetting(SettingsKeys.webDavPassword, previous.password);
    } catch (_) {
      // The original error remains the result. Do not reattach the old secret
      // unless its account identity was restored first.
    }
  }

  static SpatialWebDavResult _result(String code) =>
      SpatialWebDavResult(success: code == 'webdav_ok', code: code);
}
