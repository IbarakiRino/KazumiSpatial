import 'dart:convert';
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hive_ce/hive.dart';
import 'package:kazumi/modules/history/history_module.dart';
import 'package:kazumi/repositories/history_repository.dart';
import 'package:kazumi/services/storage/storage.dart';
import 'package:kazumi/services/sync/history_sync_service.dart';
import 'package:path_provider/path_provider.dart';
import 'package:spatial_bridge/main.dart' as headless;
import 'package:spatial_bridge/src/bangumi_metadata_bridge.dart';
import 'package:spatial_bridge/src/spatial_bridge_api.g.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('Pigeon history preserves the rule route and applies Kazumi playback settings', () async {
    final directory = await Directory.systemTemp.createTemp('spatial-history-');
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    addTearDown(() async {
      SpatialCoreApi.setUp(null, binaryMessenger: messenger);
      await Hive.close();
      await directory.delete(recursive: true);
    });
    messenger.setMockMethodCallHandler(
      const MethodChannel('plugins.flutter.io/path_provider'),
      (_) async => directory.path,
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
    expect((await getApplicationSupportDirectory()).path, directory.path);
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

    final imported = await reply('importRules', [
      jsonEncode({
        'name': 'History Fixture',
        'baseURL': 'https://history.example',
        'searchURL': 'https://history.example/search?q=@keyword',
      }),
    ]);
    expect(
      (imported.single as List<Object?>).cast<SpatialRule>().single.id,
      'history fixture',
    );
    final selection = _selection();
    expect((await reply('savedPosition', [selection])).single, 0);
    expect(await reply('saveProgress', [selection, 12500, 300000]), isEmpty);
    expect((await reply('savedPosition', [selection])).single, 12500);

    final entry = ((await reply('listHistory', [])).single as List<Object?>)
        .cast<SpatialWatchHistory>()
        .single;
    expect(entry.selection.ruleId, 'history fixture');
    expect(entry.selection.source, selection.source);
    expect(entry.selection.episode.url, selection.episode.url);
    expect(entry.selection.episode.number, 4);
    expect(entry.selection.episode.roadIndex, 2);
    expect(entry.selection.subject.id, selection.subject.id);
    expect(entry.positionMs, 12500);
    expect(entry.updatedAtMs, greaterThan(0));

    final upstreamHistory = HistoryRepository().getAllHistories().single;
    expect(upstreamHistory.adapterName, 'History Fixture');
    expect(upstreamHistory.lastSrc, '/shows/comet');
    expect(
      upstreamHistory.episodePageUrl,
      'https://history.example/watch/comet?episode=4',
    );
    expect(upstreamHistory.progresses[4]?.road, 2);

    for (final mismatched in [
      _selection(subjectId: 254),
      _selection(ruleId: 'missing rule'),
      _selection(source: '/shows/another-comet'),
      _selection(url: 'https://history.example/watch/comet?episode=99'),
      _selection(roadIndex: 1),
      _selection(number: 3),
    ]) {
      expect((await reply('savedPosition', [mismatched])).single, 0);
    }
    final invalid = await reply('saveProgress', [
      _selection(url: 'file:///private.mp4'),
      1000,
      0,
    ]);
    expect(invalid.first, 'invalid_playback_selection');
    expect(
      (await reply('saveProgress', [selection, -1, 0])).first,
      'invalid_playback_progress',
    );

    await GStorage.putSetting(SettingsKeys.privateMode, true);
    expect(await reply('saveProgress', [selection, 80000, 300000]), isEmpty);
    expect((await reply('savedPosition', [selection])).single, 12500);
    await GStorage.putSetting(SettingsKeys.privateMode, false);

    await GStorage.putSetting(SettingsKeys.playResume, false);
    expect((await reply('savedPosition', [selection])).single, 0);
    await GStorage.putSetting(SettingsKeys.playResume, true);
    expect((await reply('savedPosition', [selection])).single, 12500);

    expect(await reply('saveProgress', [selection, 297000, 300000]), isEmpty);
    expect((await reply('savedPosition', [selection])).single, 0);
    expect(
      HistoryRepository().getAllHistories().single.progresses[4]?.progress,
      Duration.zero,
    );

    final previousWatch = HistoryRepository().getAllHistories().single;
    previousWatch.lastWatchTime = DateTime.utc(2024);
    await GStorage.histories.put(previousWatch.key, previousWatch);
    await HistoryRepository().updateHistory(
      identity: PlaybackHistoryIdentity.online(
        bangumiItem: upstreamHistory.bangumiItem,
        pluginName: 'Unavailable Fixture',
        episodeNumber: 2,
        episodeTitle: 'Older saved route',
        road: 1,
        onlineBangumiSrc: '/shows/unavailable',
        episodePageUrl: 'https://history.example/watch/unavailable',
      ),
      progress: const Duration(seconds: 15),
    );
    await File('${directory.path}/plugins/v2/plugins.json')
        .writeAsString('invalid');
    SpatialCoreApi.setUp(BangumiMetadataBridge(), binaryMessenger: messenger);
    final visible = ((await reply('listHistory', [])).single as List<Object?>)
        .cast<SpatialWatchHistory>();
    expect(visible, hasLength(2));
    expect(visible.map((entry) => entry.selection.ruleId), [
      'unavailable fixture',
      'history fixture',
    ]);
    expect(
      visible.last.updatedAtMs,
      previousWatch.lastWatchTime.millisecondsSinceEpoch,
    );
    final unavailable = visible.singleWhere(
      (item) => item.selection.ruleId == 'unavailable fixture',
    );
    expect(unavailable.selection.source, '/shows/unavailable');
    expect(
      unavailable.selection.episode.url,
      'https://history.example/watch/unavailable',
    );
    expect(unavailable.positionMs, 15000);

    final repository = HistoryRepository();
    await repository.updateHistory(
      identity: PlaybackHistoryIdentity.online(
        bangumiItem: upstreamHistory.bangumiItem,
        pluginName: 'UNAVAILABLE FIXTURE',
        episodeNumber: 2,
        episodeTitle: 'Second capitalization',
        road: 1,
        onlineBangumiSrc: '/shows/unavailable',
        episodePageUrl: 'https://history.example/watch/unavailable',
      ),
      progress: const Duration(seconds: 15),
    );
    await repository.updateHistory(
      identity: PlaybackHistoryIdentity.offline(
        bangumiItem: upstreamHistory.bangumiItem,
        pluginName: 'Unavailable Fixture',
        episodeNumber: 2,
        episodeTitle: 'Downloaded episode',
        road: 1,
        episodePageUrl: '',
      ),
      progress: const Duration(seconds: 17),
    );
    expect(
      (await reply('removeHistory', ['unavailable fixture', 0])).first,
      'invalid_history_selection',
    );
    final remaining =
        ((await reply('removeHistory', [
                  unavailable.selection.ruleId,
                  unavailable.selection.subject.id,
                ])).single
                as List<Object?>)
            .cast<SpatialWatchHistory>();
    expect(remaining.single.selection.ruleId, 'history fixture');
    expect(repository.getAllHistories(), hasLength(2));
    expect(
      repository
          .getHistory(
            'Unavailable Fixture',
            upstreamHistory.bangumiItem,
            entryKind: HistoryEntryKind.offline,
          )
          ?.progresses[2]
          ?.progress,
      const Duration(seconds: 17),
    );
    expect(
      await (await HistorySyncService().localChangeLogFile()).exists(),
      isFalse,
    );
  });
}

SpatialPlaybackSelection _selection({
  int subjectId = 253,
  String ruleId = 'history fixture',
  String source = '/shows/comet',
  String url = 'https://history.example/watch/comet?episode=4',
  int roadIndex = 2,
  int number = 4,
}) => SpatialPlaybackSelection(
  subject: SpatialBangumiSubject(
    id: subjectId,
    title: 'Comet',
    localizedTitle: '彗星',
    summary: 'Fixture',
  ),
  ruleId: ruleId,
  source: source,
  episode: SpatialRuleEpisode(
    road: 'Fixture road',
    title: 'Episode four',
    url: url,
    roadIndex: roadIndex,
    number: number,
  ),
);
