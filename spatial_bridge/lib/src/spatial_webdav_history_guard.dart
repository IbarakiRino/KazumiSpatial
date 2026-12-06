import 'dart:convert';
import 'dart:io';
import 'dart:isolate';

import 'package:dio/dio.dart';
import 'package:kazumi/modules/history/history_sync.dart';
import 'package:webdav_client/webdav_client.dart' as webdav;

enum WebDavHistoryProblem implements Exception {
  unsupportedFormat('webdav_history_format_unsupported'),
  conflict('webdav_history_conflict'),
  versionUnavailable('webdav_history_version_unavailable');

  const WebDavHistoryProblem(this.code);
  final String code;
}

/// Keeps Kazumi's merge and local journal while guarding the remote commit.
/// Each instance is confined to one serial, user-initiated sync operation.
class SpatialWebDavHistoryGuard extends webdav.Client {
  SpatialWebDavHistoryGuard(webdav.Client authenticated)
    : super(
        uri: authenticated.uri,
        c: authenticated.c,
        auth: authenticated.auth,
      ) {
    c.interceptors.add(InterceptorsWrapper(onResponse: _captureReadVersion));
  }

  static const _history = '/kazumiSync/history';
  static const _snapshot = '$_history/snapshot.json';
  static const _changes = '$_history/changes';
  static final _strongEntityTag = RegExp(r'^"[\x21\x23-\x7e\x80-\xff]*"$');

  final _runId = HistorySyncDevice.generateDeviceId();
  final _versions = <String, String?>{};
  final _staged = <String, String>{};
  final _emptyLogs = <String>{};
  String? _reading;
  bool _snapshotPublished = false;
  WebDavHistoryProblem? _problem;

  void verify() {
    final problem = _problem;
    if (problem != null) throw problem;
  }

  Never _abort(WebDavHistoryProblem problem) {
    _problem ??= problem;
    throw _problem!;
  }

  Uri _remoteUri(String path) => Uri.parse(uri).resolve(path.substring(1));

  static bool _isLog(String path) =>
      path.startsWith('$_changes/') && path.endsWith('.jsonl');

  static bool _isDestination(String path) => path == _snapshot || _isLog(path);

  static bool _isStage(String path) =>
      path.endsWith('.cache') &&
      (path.startsWith('$_snapshot.') || path.startsWith('$_changes/'));

  void _captureReadVersion(
    Response<dynamic> response,
    ResponseInterceptorHandler handler,
  ) {
    final reading = _reading;
    if (reading != null &&
        response.statusCode == HttpStatus.ok &&
        response.requestOptions.method == 'GET' &&
        response.requestOptions.uri == _remoteUri(reading)) {
      _versions[reading] = _etag(response);
    }
    handler.next(response);
  }

  String? _etag(Response<dynamic> response) {
    final body = response.data;
    final value =
        response.headers.value(HttpHeaders.etagHeader) ??
        (body is ResponseBody
            ? body.headers[HttpHeaders.etagHeader]?.firstOrNull
            : null);
    return value != null && _strongEntityTag.hasMatch(value) ? value : null;
  }

  @override
  Future<List<webdav.File>> readDir(
    String path, [
    CancelToken? cancelToken,
  ]) async {
    final result = await super.readDir(path, cancelToken);
    if (path == _changes) {
      _emptyLogs.addAll(
        result
            .where((entry) => entry.size == 0)
            .map((entry) => '$path/${entry.name}')
            .where(_isLog),
      );
    }
    return result;
  }

  @override
  Future<void> read2File(
    String path,
    String savePath, {
    void Function(int, int)? onProgress,
    CancelToken? cancelToken,
  }) async {
    if (_isDestination(path)) _reading = path;
    try {
      await super.read2File(
        path,
        savePath,
        onProgress: onProgress,
        cancelToken: cancelToken,
      );
    } finally {
      _reading = null;
    }
    if (!_isDestination(path)) return;
    _versions.putIfAbsent(path, () => null);
    try {
      if (path == _snapshot) {
        await Isolate.run(() => _validateSnapshot(savePath));
      } else {
        await _validateEventLog(File(savePath));
      }
    } on FormatException {
      _abort(WebDavHistoryProblem.unsupportedFormat);
    } on TypeError {
      _abort(WebDavHistoryProblem.unsupportedFormat);
    }
  }

  @override
  Future<void> writeFromFile(
    String localFilePath,
    String path, {
    void Function(int, int)? onProgress,
    CancelToken? cancelToken,
  }) async {
    verify();
    if (!_isStage(path)) _abort(WebDavHistoryProblem.unsupportedFormat);
    final staging = '$path.$_runId';
    _staged[path] = staging;
    await super.writeFromFile(
      localFilePath,
      staging,
      onProgress: onProgress,
      cancelToken: cancelToken,
    );
  }

  @override
  Future<void> rename(
    String oldPath,
    String newPath,
    bool overwrite, [
    CancelToken? cancelToken,
  ]) async {
    verify();
    final staging = _staged[oldPath];
    if (staging == null || !_isDestination(newPath)) {
      // The upstream recovery path tries to move unrecognized legacy data.
      _abort(WebDavHistoryProblem.unsupportedFormat);
    }
    await _observeEmptyLog(newPath, cancelToken);
    final known = _versions.containsKey(newPath);
    final expected = _versions[newPath];
    if (known && expected == null) {
      _abort(WebDavHistoryProblem.versionUnavailable);
    }

    final destination = _remoteUri(newPath);
    final response = await c.req<dynamic>(
      this,
      'MOVE',
      staging,
      cancelToken: cancelToken,
      optionsHandler: (Options options) {
        options.headers?['destination'] = destination.toString();
        options.headers?['overwrite'] = known ? 'T' : 'F';
        if (expected != null) {
          options.headers?['if'] = '<$destination> ([$expected])';
        }
      },
    );
    _requireCommit(response, {
      HttpStatus.created,
      HttpStatus.noContent,
      HttpStatus.ok,
    });
    _staged.remove(oldPath);
    if (newPath == _snapshot) _snapshotPublished = true;
  }

  Future<void> _observeEmptyLog(String path, CancelToken? cancelToken) async {
    if (!_emptyLogs.contains(path) || _versions.containsKey(path)) return;
    // Kazumi skips downloads for zero-byte logs. Confirm they are still empty.
    final response = await c.req<dynamic>(
      this,
      'HEAD',
      path,
      cancelToken: cancelToken,
    );
    if (response.statusCode == HttpStatus.notFound) return;
    _requireCommit(response, {HttpStatus.ok});
    if (response.headers.value(HttpHeaders.contentLengthHeader) != '0') {
      _abort(WebDavHistoryProblem.conflict);
    }
    _versions[path] = _etag(response);
  }

  @override
  Future<void> remove(String path, [CancelToken? cancelToken]) async {
    if (_isStage(path)) {
      final staging = _staged.remove(path);
      if (staging != null) await super.remove(staging, cancelToken);
      return;
    }
    verify();
    if (!_isDestination(path)) _abort(WebDavHistoryProblem.unsupportedFormat);
    // Upstream removes the final pathname before MOVE. Leave it in place for
    // the conditional atomic replacement. A checkpoint may then prune the log.
    if (!_snapshotPublished || !_isLog(path)) return;
    final expected = _versions[path];
    if (expected == null) return;
    final response = await c.req<dynamic>(
      this,
      'DELETE',
      path,
      cancelToken: cancelToken,
      optionsHandler: (Options options) {
        options.headers?[HttpHeaders.ifMatchHeader] = expected;
      },
    );
    _requireCommit(response, {
      HttpStatus.ok,
      HttpStatus.noContent,
      HttpStatus.notFound,
    });
  }

  void _requireCommit(Response<dynamic> response, Set<int> accepted) {
    final status = response.statusCode;
    if (accepted.contains(status)) return;
    if (status == HttpStatus.conflict ||
        status == HttpStatus.preconditionFailed ||
        status == HttpStatus.locked) {
      _abort(WebDavHistoryProblem.conflict);
    }
    throw DioException.badResponse(
      statusCode: status ?? 0,
      requestOptions: response.requestOptions,
      response: response,
    );
  }
}

Future<void> _validateSnapshot(String path) async {
  const snapshotKeys = {
    'schemaVersion',
    'generatedAt',
    'histories',
    'itemVersions',
    'progressVersions',
    'deletedVersions',
    'clearVersion',
  };
  final json =
      jsonDecode(await File(path).readAsString()) as Map<String, dynamic>;
  final version = json['schemaVersion'];
  final histories = json['histories'];
  if ((version != null && version != 1) || histories is! List) {
    throw const FormatException('Unsupported history snapshot');
  }
  _requireKnownKeys(json, snapshotKeys);
  final snapshot = HistorySyncSnapshot.fromJson(json);
  for (final (index, record) in histories.indexed) {
    final decoded = HistorySyncCodec.historyToJson(snapshot.histories[index]);
    _requireKnownShape(record, decoded);
  }
}

Future<void> _validateEventLog(File file) async {
  const optionalKeys = {
    'entityKey',
    'bangumiItem',
    'adapterName',
    'episode',
    'road',
    'progressMs',
    'lastSrc',
    'lastWatchEpisodeName',
    'entryKind',
    'episodePageUrl',
    'carriesWatchState',
  };
  final lines = file
      .openRead()
      .transform(utf8.decoder)
      .transform(const LineSplitter());
  await for (final line in lines) {
    if (line.trim().isEmpty) continue;
    final json = jsonDecode(line) as Map<String, dynamic>;
    final event = HistorySyncEvent.fromJson(json);
    final decoded = {
      for (final key in optionalKeys) key: null,
      ...event.toJson(),
    };
    _requireKnownShape(json, decoded);
  }
}

void _requireKnownShape(Object? source, Object? decoded) {
  if (source is Map<String, dynamic> && decoded is Map<String, dynamic>) {
    _requireKnownKeys(source, decoded.keys);
    for (final entry in source.entries) {
      _requireKnownShape(entry.value, decoded[entry.key]);
    }
  } else if (source is List &&
      decoded is List &&
      source.length == decoded.length) {
    for (final (index, element) in source.indexed) {
      _requireKnownShape(element, decoded[index]);
    }
  }
}

void _requireKnownKeys(Map<String, dynamic> source, Iterable<String> allowed) {
  if (!source.keys.every(allowed.contains)) {
    throw const FormatException('Unsupported history fields');
  }
}
