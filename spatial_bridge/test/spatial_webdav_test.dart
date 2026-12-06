import 'dart:convert';
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hive_ce/hive.dart';
import 'package:kazumi/modules/bangumi/bangumi_item.dart';
import 'package:kazumi/modules/history/history_module.dart';
import 'package:kazumi/modules/history/history_sync.dart';
import 'package:kazumi/services/storage/storage.dart';
import 'package:kazumi/services/sync/history_sync_service.dart';
import 'package:path_provider/path_provider.dart';
import 'package:spatial_bridge/main.dart' as headless;
import 'package:spatial_bridge/src/bangumi_metadata_bridge.dart';
import 'package:spatial_bridge/src/spatial_bridge_api.g.dart';
import 'package:spatial_bridge/src/spatial_webdav_bridge.dart';

import '../tool/webdav_loopback_fixture.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('Pigeon WebDAV keeps config local, checks read-only and manually merges history', () async {
    final support = await Directory.systemTemp.createTemp('spatial-webdav-');
    final fixture = await LoopbackWebDavFixture.start();
    final sentinel = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    final originalOverrides = HttpOverrides.current;
    HttpOverrides.global = _PermitLoopback({
      fixture.server.port,
      sentinel.port,
    });
    var redirectedRequests = 0;
    sentinel.listen((request) async {
      redirectedRequests++;
      await request.drain<void>();
      request.response.statusCode = HttpStatus.noContent;
      await request.response.close();
    });
    fixture.redirectTo = Uri.parse(
      'http://127.0.0.1:${sentinel.port}/unrelated',
    );
    addTearDown(() async {
      SpatialCoreApi.setUp(null, binaryMessenger: messenger);
      await Hive.close();
      await fixture.close();
      await sentinel.close(force: true);
      HttpOverrides.global = originalOverrides;
      await support.delete(recursive: true);
    });
    messenger.setMockMethodCallHandler(
      const MethodChannel('plugins.flutter.io/path_provider'),
      (_) async => support.path,
    );
    messenger.setMockDecodedMessageHandler<Object?>(
      const BasicMessageChannel<Object?>(
        'dev.flutter.pigeon.spatial_bridge.SpatialCoreEvents.coreReady',
        SpatialCoreEvents.pigeonChannelCodec,
      ),
      (message) async {
        expect(message, [true, null]);
        return <Object?>[null];
      },
    );
    expect((await getApplicationSupportDirectory()).path, support.path);
    await headless.main();

    const codec = SpatialCoreApi.pigeonChannelCodec;
    Future<List<Object?>> reply(String method, List<Object?> args) async {
      final response = await messenger.handlePlatformMessage(
        'dev.flutter.pigeon.spatial_bridge.SpatialCoreApi.$method',
        codec.encodeMessage(args),
        null,
      );
      return codec.decodeMessage(response) as List<Object?>;
    }

    Future<SpatialWebDavResult> status(
      String method,
      List<Object?> args,
    ) async => (await reply(method, args)).single as SpatialWebDavResult;
    Future<SpatialWebDavSettings> settings(
      String method,
      List<Object?> args,
    ) async => (await reply(method, args)).single as SpatialWebDavSettings;

    final first = _account('${fixture.origin}/dav', 'fixture', 'local-only');
    expect(
      (await status('testWebDavConnection', [first])).code,
      'webdav_invalid_settings',
    );
    expect(fixture.requests, isEmpty);

    SpatialCoreApi.setUp(
      BangumiMetadataBridge(webDav: const SpatialWebDavBridge.forTesting()),
      binaryMessenger: messenger,
    );
    expect(
      (await status('syncWebDavHistory', [])).code,
      'webdav_not_configured',
    );
    expect((await settings('getWebDavSettings', [])).hasSavedPassword, isFalse);
    expect(fixture.requests, isEmpty);

    final verified = await status('testWebDavConnection', [first]);
    expect(verified.success, isTrue);
    expect(verified.code, 'webdav_ok');
    expect(
      fixture.requests.map((request) => request.$1),
      everyElement('PROPFIND'),
    );
    expect(fixture.propfindDepths, everyElement('0'));
    expect(fixture.files, isEmpty);
    expect((await settings('getWebDavSettings', [])).url, isEmpty);

    final requestCountBeforeSave = fixture.requests.length;
    final saved = await settings('saveWebDavSettings', [first]);
    expect(saved.url, '${fixture.origin}/dav/');
    expect(saved.hasSavedPassword, isTrue);
    expect(saved.password, isNull);
    expect(fixture.requests, hasLength(requestCountBeforeSave));
    expect((await settings('getWebDavSettings', [])).password, isNull);

    expect(
      (await status('testWebDavConnection', [
        _account('${fixture.origin}/dav/', 'fixture'),
      ])).code,
      'webdav_ok',
    );
    expect(
      (await status('testWebDavConnection', [
        _account('${fixture.origin}/dav/', 'wrong-account'),
      ])).code,
      'webdav_authentication_failed',
    );
    expect(
      (await status('testWebDavConnection', [
        _account('${fixture.origin}/other/', 'alternate'),
      ])).code,
      'webdav_authentication_failed',
    );
    expect(fixture.originalPasswordUsedOnOtherRoot, isFalse);
    expect(
      (await status('testWebDavConnection', [
        _account(
          '${fixture.origin}/redirect/',
          'redirect',
          'redirect-local-only',
        ),
      ])).code,
      'webdav_connection_failed',
    );
    expect(redirectedRequests, 0);
    expect(
      fixture.requests.map((request) => request.$1),
      everyElement('PROPFIND'),
    );

    final invalid = await reply('saveWebDavSettings', [
      _account(
        'http://unexpected:secret@127.0.0.1:${fixture.server.port}/dav/',
        'fixture',
      ),
    ]);
    expect(invalid.first, 'webdav_invalid_settings');
    expect(invalid[1], isNot(contains('secret')));

    final explicitClear = await settings('saveWebDavSettings', [
      _account('${fixture.origin}/dav', 'fixture', ''),
    ]);
    expect(explicitClear.password, isNull);
    expect(explicitClear.hasSavedPassword, isFalse);
    expect(
      (await status('testWebDavConnection', [
        _account('${fixture.origin}/dav', 'fixture'),
      ])).code,
      'webdav_authentication_failed',
    );

    // Save viewing history before configuring a DAV server. The initial manual
    // checkpoint must upload it even though there is no active local journal.
    await settings('saveWebDavSettings', [_account('', '', '')]);
    await reply('importRules', [
      jsonEncode({
        'name': 'WebDAV Fixture',
        'baseURL': 'https://media.invalid',
        'searchURL': 'https://media.invalid/search?q=@keyword',
      }),
    ]);
    final selection = _localSelection();
    expect(await reply('saveProgress', [selection, 12000, 240000]), isEmpty);
    final localJournal = await HistorySyncService().localChangeLogFile();
    expect(await localJournal.exists(), isFalse);
    await settings('saveWebDavSettings', [first]);

    const oldSnapshotPath = '/dav/kazumiSync/history/snapshot.json';
    final knownSnapshot = HistorySyncSnapshot.fromHistories([_remoteHistory()])
        .toJson();
    final futureSnapshot = jsonEncode({
      ...knownSnapshot,
      'schemaVersion': 777,
      'extraData': {'keep': true},
    });
    fixture.seedFile(oldSnapshotPath, futureSnapshot);
    final callsBeforeUnknown = fixture.requests.length;
    expect(
      (await status('syncWebDavHistory', [])).code,
      'webdav_history_format_unsupported',
    );
    expect(utf8.decode(fixture.files[oldSnapshotPath]!), futureSnapshot);
    expect(
      fixture.requests.skip(callsBeforeUnknown).map((request) => request.$1),
      isNot(anyElement(isIn({'PUT', 'MOVE', 'DELETE'}))),
    );
    expect(GStorage.histories.values.single.bangumiItem.id, 254);

    final existingSnapshot = jsonEncode(knownSnapshot);
    fixture.seedFile(oldSnapshotPath, existingSnapshot);
    const unknownLogPath =
        '/dav/kazumiSync/history/changes/00000000-0000-4000-8000-000000000000.jsonl';
    final unknownEvent = jsonEncode({
      'eventId': 'future:1',
      'deviceId': '00000000-0000-4000-8000-000000000000',
      'seq': 1,
      'updatedAt': DateTime.utc(2026).millisecondsSinceEpoch,
      'op': 'future_operation',
    });
    fixture.seedFile(unknownLogPath, '$unknownEvent\n');
    final callsBeforeUnknownLog = fixture.requests.length;
    expect(
      (await status('syncWebDavHistory', [])).code,
      'webdav_history_format_unsupported',
    );
    expect(utf8.decode(fixture.files[unknownLogPath]!), '$unknownEvent\n');
    expect(utf8.decode(fixture.files[oldSnapshotPath]!), existingSnapshot);
    expect(
      fixture.requests.skip(callsBeforeUnknownLog).map((request) => request.$1),
      isNot(anyElement(isIn({'PUT', 'MOVE', 'DELETE'}))),
    );
    fixture.files.remove(unknownLogPath);

    fixture.omitEtags.add(oldSnapshotPath);
    final callsBeforeUnversioned = fixture.requests.length;
    expect(
      (await status('syncWebDavHistory', [])).code,
      'webdav_history_version_unavailable',
    );
    expect(
      fixture.requests.skip(callsBeforeUnversioned),
      isNot(contains(('DELETE', oldSnapshotPath))),
    );
    expect(utf8.decode(fixture.files[oldSnapshotPath]!), existingSnapshot);
    expect(fixture.files.keys, [oldSnapshotPath]);
    fixture.omitEtags.remove(oldSnapshotPath);

    final concurrentSnapshot = jsonEncode(
      HistorySyncSnapshot.fromHistories([
        _remoteHistory(progressMs: 26000, updatedAt: DateTime.utc(2026)),
      ]).toJson(),
    );
    fixture.beforeMove = (destination) {
      if (destination != oldSnapshotPath) return;
      fixture.seedFile(oldSnapshotPath, concurrentSnapshot);
      fixture.beforeMove = null;
    };
    final callsBeforeConflict = fixture.requests.length;
    expect(
      (await status('syncWebDavHistory', [])).code,
      'webdav_history_conflict',
    );
    expect(fixture.beforeMove, isNull);
    expect(
      fixture.requests.skip(callsBeforeConflict),
      isNot(contains(('DELETE', oldSnapshotPath))),
    );
    expect(utf8.decode(fixture.files[oldSnapshotPath]!), concurrentSnapshot);
    expect(fixture.files.keys, [oldSnapshotPath]);
    expect(
      GStorage.getSetting(SettingsKeys.historySyncSnapshotInitialized),
      isFalse,
    );

    expect((await status('syncWebDavHistory', [])).code, 'webdav_ok');
    expect(
      GStorage.getSetting(SettingsKeys.historySyncSnapshotInitialized),
      isTrue,
    );
    expect(await localJournal.exists(), isFalse);
    expect(_remoteSubjectIds(fixture, oldSnapshotPath), {253, 254});
    expect(
      _remoteSnapshot(fixture, oldSnapshotPath).histories
          .singleWhere((history) => history.bangumiItem.id == 253)
          .progresses[1]
          ?.progress
          .inMilliseconds,
      26000,
    );
    expect(
      ((await reply('listHistory', [])).single as List<Object?>)
          .cast<SpatialWatchHistory>()
          .map((entry) => entry.selection.subject.id)
          .toSet(),
      {253, 254},
    );

    final callsAfterFirstSync = fixture.requests.length;
    final same = await settings('saveWebDavSettings', [
      _account('${fixture.origin}/dav/', 'fixture'),
    ]);
    expect(same.hasSavedPassword, isTrue);
    expect(
      GStorage.getSetting(SettingsKeys.historySyncSnapshotInitialized),
      isTrue,
    );
    const otherRoot = '/other/space%20folder';
    final other = _account(
      '${fixture.origin}$otherRoot',
      'alternate',
      'alternate-local-only',
    );
    await settings('saveWebDavSettings', [other]);
    expect(fixture.requests, hasLength(callsAfterFirstSync));
    expect(
      GStorage.getSetting(SettingsKeys.historySyncSnapshotInitialized),
      isFalse,
    );

    const otherSnapshotPath = '$otherRoot/kazumiSync/history/snapshot.json';
    fixture.beforeMove = (destination) {
      if (destination != otherSnapshotPath) return;
      fixture.seedFile(otherSnapshotPath, concurrentSnapshot);
      fixture.beforeMove = null;
    };
    final callsBeforeConcurrentCreation = fixture.requests.length;
    expect(
      (await status('syncWebDavHistory', [])).code,
      'webdav_history_conflict',
    );
    expect(fixture.beforeMove, isNull);
    expect(utf8.decode(fixture.files[otherSnapshotPath]!), concurrentSnapshot);
    expect(
      fixture.requests.skip(callsBeforeConcurrentCreation),
      isNot(contains(('DELETE', otherSnapshotPath))),
    );
    expect(fixture.files.keys.toSet(), {oldSnapshotPath, otherSnapshotPath});

    expect((await status('syncWebDavHistory', [])).code, 'webdav_ok');
    expect(_remoteSubjectIds(fixture, otherSnapshotPath), {253, 254});
    expect(_remoteSubjectIds(fixture, oldSnapshotPath), {253, 254});
    expect(
      GStorage.getSetting(SettingsKeys.historySyncSnapshotInitialized),
      isTrue,
    );
    expect(GStorage.getSetting(SettingsKeys.webDavEnable), isFalse);
    expect(GStorage.getSetting(SettingsKeys.webDavEnableHistory), isFalse);

    final callsAfterCheckpoint = fixture.requests.length;
    expect(await reply('saveProgress', [selection, 35000, 240000]), isEmpty);
    expect(fixture.requests, hasLength(callsAfterCheckpoint));
    expect(await localJournal.exists(), isTrue);
    expect((await status('syncWebDavHistory', [])).code, 'webdav_ok');
    final published = fixture.files.entries.singleWhere(
      (entry) =>
          entry.key.startsWith('$otherRoot/kazumiSync/history/changes/') &&
          entry.key.endsWith('.jsonl'),
    );
    final events = HistorySyncCodec.eventsFromJsonLines(
      utf8.decode(published.value),
    );
    expect(events.any((event) => event.progressMs == 35000), isTrue);
    expect((await reply('savedPosition', [selection])).single, 35000);

    final callsBeforeRemoval = fixture.requests.length;
    for (var attempt = 0; attempt < 2; attempt++) {
      final remaining =
          ((await reply('removeHistory', [selection.ruleId, 253])).single
                  as List<Object?>)
              .cast<SpatialWatchHistory>();
      expect(remaining.single.selection.subject.id, selection.subject.id);
    }
    final tombstones = HistorySyncCodec.eventsFromJsonLines(
      await localJournal.readAsString(),
    ).where((event) => event.op == HistorySyncOp.deleteHistory);
    expect(tombstones.single.entityKey, _remoteHistory().key);
    expect(fixture.requests, hasLength(callsBeforeRemoval));
    expect(_remoteSubjectIds(fixture, otherSnapshotPath), {253, 254});
    expect((await reply('savedPosition', [selection])).single, 35000);

    expect((await status('syncWebDavHistory', [])).code, 'webdav_ok');
    final merged = ((await reply('listHistory', [])).single as List<Object?>)
        .cast<SpatialWatchHistory>();
    expect(merged.single.selection.subject.id, selection.subject.id);
    final syncedTombstones = HistorySyncCodec.eventsFromJsonLines(
      utf8.decode(fixture.files[published.key]!),
    ).where((event) => event.op == HistorySyncOp.deleteHistory);
    expect(syncedTombstones.single.entityKey, _remoteHistory().key);

    // Force a checkpoint with an already published log. A second client
    // appends progress after the checkpoint's download and before deletion.
    final watched = GStorage.histories.values.single;
    final newerProgress = HistorySyncEvent.upsertProgress(
      deviceId: 'concurrent-fixture',
      seq: 1,
      history: watched,
      episode: 1,
      road: 0,
      progressMs: 42000,
      updatedAt: watched.lastWatchTime.millisecondsSinceEpoch + 60000,
    );
    final concurrentJournal =
        '${utf8.decode(fixture.files[published.key]!)}'
        '\n${jsonEncode(newerProgress.toJson())}\n';
    fixture.beforeDelete = (path) {
      if (path != published.key) return;
      fixture.seedFile(path, concurrentJournal);
      fixture.beforeDelete = null;
    };
    await GStorage.putSetting(
      SettingsKeys.historySyncSnapshotInitialized,
      false,
    );
    expect(
      (await status('syncWebDavHistory', [])).code,
      'webdav_history_conflict',
    );
    expect(fixture.beforeDelete, isNull);
    expect(utf8.decode(fixture.files[published.key]!), concurrentJournal);
    expect((await status('syncWebDavHistory', [])).code, 'webdav_ok');
    expect((await reply('savedPosition', [selection])).single, 42000);

    final callsBeforeUsernameChange = fixture.requests.length;
    final renamed = await settings('saveWebDavSettings', [
      _account('${fixture.origin}$otherRoot/', 'another-user'),
    ]);
    expect(renamed.hasSavedPassword, isFalse);
    expect(
      GStorage.getSetting(SettingsKeys.historySyncSnapshotInitialized),
      isFalse,
    );
    expect(fixture.requests, hasLength(callsBeforeUsernameChange));
    expect((await reply('savedPosition', [selection])).single, 42000);
  });
}

SpatialWebDavSettings _account(
  String url,
  String username, [
  String? password,
]) => SpatialWebDavSettings(
  url: url,
  username: username,
  password: password,
  hasSavedPassword: false,
);

SpatialPlaybackSelection _localSelection() => SpatialPlaybackSelection(
  subject: SpatialBangumiSubject(
    id: 254,
    title: 'Local fixture',
    localizedTitle: '本地',
    summary: '',
  ),
  ruleId: 'webdav fixture',
  source: '/show/local',
  episode: SpatialRuleEpisode(
    road: 'Fixture',
    title: 'Episode 1',
    url: 'https://media.invalid/episode/1',
    roadIndex: 0,
    number: 1,
  ),
);

History _remoteHistory({int progressMs = 10000, DateTime? updatedAt}) =>
    History(
      BangumiItem.fromJson({
        'id': 253,
        'name': 'Remote fixture',
        'rating': <String, dynamic>{},
        'images': <String, String>{},
      }),
      1,
      'WebDAV Fixture',
      updatedAt ?? DateTime.utc(2025),
      '/show/remote',
      'Episode 1',
      episodePageUrl: 'https://media.invalid/episode/remote',
    )..progresses[1] = Progress(1, 0, progressMs);

HistorySyncSnapshot _remoteSnapshot(
  LoopbackWebDavFixture fixture,
  String path,
) => HistorySyncSnapshot.fromJson(
  jsonDecode(utf8.decode(fixture.files[path]!)) as Map<String, dynamic>,
);

Set<int> _remoteSubjectIds(LoopbackWebDavFixture fixture, String path) =>
    _remoteSnapshot(
      fixture,
      path,
    ).histories.map((history) => history.bangumiItem.id).toSet();

class _PermitLoopback extends HttpOverrides {
  _PermitLoopback(this.ports);

  final Set<int> ports;

  @override
  HttpClient createHttpClient(SecurityContext? context) {
    final client = super.createHttpClient(context);
    client.findProxy = (_) => 'DIRECT';
    client.connectionFactory = (uri, _, _) async {
      if (uri.scheme != 'http' ||
          uri.host != '127.0.0.1' ||
          !ports.contains(uri.port)) {
        throw const SocketException(
          'Only the local test listeners are allowed.',
        );
      }
      return Socket.startConnect(InternetAddress.loopbackIPv4, uri.port);
    };
    return client;
  }
}
