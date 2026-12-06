import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hive_ce/hive.dart';
import 'package:kazumi/modules/danmaku/danmaku_episode_response.dart';
import 'package:kazumi/modules/danmaku/danmaku_module.dart';
import 'package:kazumi/modules/danmaku/danmaku_search_response.dart';
import 'package:kazumi/services/storage/storage.dart';
import 'package:path_provider/path_provider.dart';
import 'package:spatial_bridge/src/bangumi_metadata_bridge.dart';
import 'package:spatial_bridge/src/spatial_bridge_api.g.dart';
import 'package:spatial_bridge/src/spatial_danmaku_bridge.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

  setUpAll(() async {
    final support = await Directory.systemTemp.createTemp('spatial-danmaku-');
    addTearDown(() async {
      await Hive.close();
      await support.delete(recursive: true);
    });
    messenger.setMockMethodCallHandler(
      const MethodChannel('plugins.flutter.io/path_provider'),
      (_) async => support.path,
    );
    expect((await getApplicationSupportDirectory()).path, support.path);
    Hive.init(support.path);
    await GStorage.init();
  });

  setUp(() => GStorage.putSetting(SettingsKeys.danmakuDeduplication, false));

  Future<Object?> send(String method, List<Object?> args) async {
    const codec = SpatialCoreApi.pigeonChannelCodec;
    final reply = await messenger.handlePlatformMessage(
      'dev.flutter.pigeon.spatial_bridge.SpatialCoreApi.$method',
      codec.encodeMessage(args),
      null,
    );
    return (codec.decodeMessage(reply) as List<Object?>).single;
  }

  test(
    'an unsigned build returns danmaku_not_configured before making a request',
    () async {
      final bridge = SpatialDanmakuBridge(
        lookupDanDanSubject: (_) async =>
            fail('No request without credentials'),
        searchAnime: (_) async => fail('No search without credentials'),
        loadEpisodes: (_) async => fail('No episodes without credentials'),
        loadComments: (_) async => fail('No comments without credentials'),
      );
      for (final request in <Future<Object?> Function()>[
        () => bridge.suggestDanmakuEpisodes(253),
        () => bridge.searchDanmakuAnime('Example anime'),
        () => bridge.listDanmakuEpisodes(345),
        () => bridge.loadDanmaku(791),
      ]) {
        await expectLater(
          request(),
          throwsA(
            isA<PlatformException>().having(
              (error) => error.code,
              'code',
              'danmaku_not_configured',
            ),
          ),
        );
      }
    },
  );

  test(
    'Pigeon returns an exact episode choice before requesting comments',
    () async {
      var commentRequests = 0;
      final backend = BangumiMetadataBridge(
        danmaku: SpatialDanmakuBridge(
          isConfigured: () => true,
          lookupDanDanSubject: (subjectId) async {
            expect(subjectId, 253);
            return 345;
          },
          loadEpisodes: (id) async {
            expect(id, 345);
            return _episodes(id, [
              DanmakuEpisode(episodeId: 791, episodeTitle: ' Episode 4 '),
              DanmakuEpisode(episodeId: 791, episodeTitle: 'Duplicate'),
              DanmakuEpisode(episodeId: -1, episodeTitle: 'Invalid identifier'),
              DanmakuEpisode(episodeId: 792, episodeTitle: ''),
            ]);
          },
          loadComments: (id) async {
            expect(id, 791);
            commentRequests++;
            return [
              for (var index = 5002; index >= 0; index--)
                _entry(index / 10, 'Cue $index'),
              _entry(double.nan, 'Invalid time'),
              _entry(double.infinity, 'Invalid time'),
              _entry(-2, 'Invalid time'),
              _entry(0, 'Unsupported kind', kind: 7),
              _entry(0, ' '),
              _entry(0, 'x' * 513),
            ];
          },
        ),
      );
      SpatialCoreApi.setUp(backend, binaryMessenger: messenger);
      addTearDown(() => SpatialCoreApi.setUp(null, binaryMessenger: messenger));

      final options = (await send('suggestDanmakuEpisodes', [
        253,
      ]) as List<Object?>).cast<SpatialDanmakuEpisode>();
      expect(options.single.title, 'Episode 4');
      expect(commentRequests, 0);

      final cues = (await send('loadDanmaku', [
        options.single.id,
      ]) as List<Object?>).cast<SpatialDanmakuCue>();
      expect(commentRequests, 1);
      expect(cues, hasLength(5000));
      expect(cues.first.timeMs, 0);
      expect(cues.first.kind, 1);
      expect(cues.first.colorArgb, 0xff102030);
      expect(cues.first.text, 'Cue 0');
      expect(cues.last.timeMs, 499900);
    },
  );

  test(
    'Pigeon searches a title then supplies provider IDs for manual matching',
    () async {
      final backend = BangumiMetadataBridge(
        danmaku: SpatialDanmakuBridge(
          isConfigured: () => true,
          lookupDanDanSubject: (_) async =>
              fail('No Bangumi lookup for manual search'),
          searchAnime: (query) async {
            expect(query, '孤独摇滚');
            return const DanmakuSearchResponse(
              animes: [
                DanmakuSearchAnime(
                  animeId: 604,
                  animeTitle: ' 孤独摇滚 ',
                  typeDescription: 'TV',
                ),
                DanmakuSearchAnime(
                  animeId: 604,
                  animeTitle: 'Duplicate',
                  typeDescription: '',
                ),
                DanmakuSearchAnime(
                  animeId: -1,
                  animeTitle: 'Invalid',
                  typeDescription: '',
                ),
              ],
              hasMore: true,
            );
          },
          loadEpisodes: (id) async {
            expect(id, 604);
            return _episodes(id, [
              DanmakuEpisode(episodeId: 331, episodeTitle: '第1話'),
            ]);
          },
          loadComments: (_) async =>
              fail('No comments until an episode is selected'),
        ),
      );
      SpatialCoreApi.setUp(backend, binaryMessenger: messenger);
      addTearDown(() => SpatialCoreApi.setUp(null, binaryMessenger: messenger));

      final search = await send('searchDanmakuAnime', [
        ' 孤独摇滚 ',
      ]) as SpatialDanmakuAnimeResults;
      expect(search.hasMore, true);
      expect(search.animes.single.title, '孤独摇滚');
      expect(search.animes.single.type, 'TV');
      final options = (await send('listDanmakuEpisodes', [
        search.animes.single.id,
      ]) as List<Object?>).cast<SpatialDanmakuEpisode>();
      expect((options.single.id, options.single.title), (331, '第1話'));
    },
  );

  test(
    'honors the existing Kazumi five-second deduplication setting',
    () async {
      await GStorage.putSetting(SettingsKeys.danmakuDeduplication, true);
      final bridge = SpatialDanmakuBridge(
        isConfigured: () => true,
        loadComments: (_) async => [
          _entry(12, '同样'),
          _entry(2, 'Original bottom cue', kind: 4),
          _entry(10, '同 样'),
          _entry(23, '同样'),
        ],
      );

      final cues = await bridge.loadDanmaku(791);
      expect(cues.map((cue) => cue.timeMs), [2000, 10000, 23000]);
      expect(cues.map((cue) => cue.kind), [4, 5, 1]);
      expect(cues[1].text, '同 样 x2');
      expect(cues[1].colorArgb, 0xffffffff);
    },
  );

  test('distinguishes an unmatched subject from a request failure', () async {
    final unmatched = SpatialDanmakuBridge(
      isConfigured: () => true,
      lookupDanDanSubject: (_) async => 0,
      loadEpisodes: (_) async => fail('A subject must be matched first'),
    );
    expect(await unmatched.suggestDanmakuEpisodes(253), isEmpty);

    final failed = SpatialDanmakuBridge(
      isConfigured: () => true,
      lookupDanDanSubject: (_) async =>
          throw StateError('private request details'),
    );
    await expectLater(
      failed.suggestDanmakuEpisodes(253),
      throwsA(
        isA<PlatformException>()
            .having((error) => error.code, 'code', 'danmaku_unavailable')
            .having(
              (error) => error.message,
              'message',
              isNot(contains('private')),
            ),
      ),
    );
  });
}

DanmakuEpisodeResponse _episodes(int animeId, List<DanmakuEpisode> episodes) =>
    DanmakuEpisodeResponse(
      bangumiId: animeId,
      episodes: episodes,
      errorCode: 0,
      success: true,
      errorMessage: '',
    );

DanmakuEntry _entry(double time, String message, {int kind = 1}) =>
    DanmakuEntry(
      time: time,
      message: message,
      type: kind,
      color: const Color(0xff102030),
      source: 'fixture',
    );
