import 'dart:convert';
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hive_ce/hive.dart';
import 'package:kazumi/modules/bangumi/episode_item.dart';
import 'package:kazumi/request/core/dio_factory.dart';
import 'package:kazumi/services/logging/logger.dart';
import 'package:kazumi/services/video_source/video_source_format.dart';
import 'package:kazumi/services/video_source/video_source_service.dart';
import 'package:logger/logger.dart';
import 'package:path_provider/path_provider.dart';
import 'package:spatial_bridge/main.dart' as headless;
import 'package:spatial_bridge/src/bangumi_metadata_bridge.dart';
import 'package:spatial_bridge/src/spatial_bridge_api.g.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test(
    'Pigeon imports a rule and resolves its loopback media endpoints',
    () async {
      final support = await Directory.systemTemp.createTemp(
        'spatial_source_selection_',
      );
      final server = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
      final origin = 'http://${server.address.address}:${server.port}';
      final requests = <Uri>[];
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      final originalLoggerLevel = Logger.level;
      final originalHttpOverrides = HttpOverrides.current;
      HttpOverrides.global = _LoopbackOverrides(server);
      addTearDown(() async {
        SpatialCoreApi.setUp(null, binaryMessenger: messenger);
        DioFactory.reset();
        await server.close(force: true);
        await Hive.close();
        Logger.level = originalLoggerLevel;
        HttpOverrides.global = originalHttpOverrides;
        await support.delete(recursive: true);
      });

      server.listen((request) async {
        requests.add(request.uri);
        request.response.headers.contentType = ContentType.html;
        switch (request.uri.path) {
          case '/search':
          case '/search-draft':
            request.response.write('''
<article><a href="/shows/comet">Comet</a></article>
<article><a href="file:///tmp/hidden">Invalid source</a></article>
''');
          case '/shows/comet':
            request.response.write('''
<ul class="episodes">
  <li><a href="/media/comet.MP4?token=fixture%2Btoken">Episode One</a></li>
  <li><a href="file:///tmp/hidden.mp4">Invalid episode</a></li>
  <li><a href="/media/comet.m3u8">Episode Two</a></li>
</ul>
<ul class="episodes">
  <li><a href="/watch/comet">Episode Three</a></li>
</ul>
''');
          default:
            request.response.statusCode = HttpStatus.notFound;
        }
        await request.response.close();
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
      expect(Logger.level, Level.off);
      expect(
        KazumiLogFilter().shouldLog(LogEvent(Level.warning, 'Fixture URL')),
        isFalse,
      );
      // Exercise the Pigeon rule and direct-media contract without starting a
      // platform WebView. The injected resolver is covered separately below.
      SpatialCoreApi.setUp(BangumiMetadataBridge(), binaryMessenger: messenger);

      final rule = <String, Object?>{
        'name': 'Comet Fixture',
        'baseURL': origin,
        'searchURL': '$origin/search?q=@keyword',
        'searchList': '//article',
        'searchName': '//a',
        'searchResult': '//a',
        'chapterRoads': '//ul[@class="episodes"]',
        'chapterResult': '//a',
        'useLegacyParser': true,
        'userAgent': 'KazumiSpatialFixture/1.0',
        'referer': '$origin/player',
      };
      final badBatch = await _reply(messenger, 'importRules', [
        jsonEncode([rule, 7]),
      ]);
      expect(badBatch.first, 'invalid_rule_input');
      expect(
        _items<SpatialRule>(await _reply(messenger, 'listRules', [])),
        isEmpty,
      );

      final imported = _items<SpatialRule>(
        await _reply(messenger, 'importRules', [jsonEncode(rule)]),
      );
      final selectedRule = imported.single;
      expect(selectedRule.id, 'comet fixture');
      expect(selectedRule.name, 'Comet Fixture');

      final badReplacement = {
        ...rule,
        'searchURL': 'file:///tmp/fixture-search',
      };
      final rejected = await _reply(messenger, 'importRules', [
        jsonEncode(badReplacement),
      ]);
      expect(rejected.first, 'invalid_rule');

      final matches = _items<SpatialSourceMatch>(
        await _reply(messenger, 'searchRule', [
          selectedRule.id,
          '  comet & moon  ',
        ]),
      );
      expect(matches.single.title, 'Comet');
      expect(matches.single.source, '/shows/comet');
      expect(requests.first.queryParameters, {'q': 'comet & moon'});

      final episodes = _items<SpatialRuleEpisode>(
        await _reply(messenger, 'listRuleEpisodes', [
          selectedRule.id,
          matches.single.source,
        ]),
      );
      expect(episodes.map((episode) => episode.road), [
        '播放线路1',
        '播放线路1',
        '播放线路2',
      ]);
      expect(episodes.map((episode) => episode.roadIndex), [0, 0, 1]);
      expect(episodes.map((episode) => episode.number), [1, 3, 1]);
      expect(episodes.map((episode) => episode.title), [
        'EpisodeOne',
        'EpisodeTwo',
        'EpisodeThree',
      ]);

      final mp4 =
          (await _reply(messenger, 'resolveRuleEpisode', [
                selectedRule.id,
                episodes[0].url,
              ])).single
              as SpatialPlayable;
      expect(mp4.url, '$origin/media/comet.MP4?token=fixture%2Btoken');
      expect(mp4.isHls, isFalse);
      expect(mp4.userAgent, 'KazumiSpatialFixture/1.0');
      expect(mp4.referer, '$origin/player');

      final hls =
          (await _reply(messenger, 'resolveRuleEpisode', [
                selectedRule.id,
                episodes[1].url,
              ])).single
              as SpatialPlayable;
      expect(hls.url, '$origin/media/comet.m3u8');
      expect(hls.isHls, isTrue);

      final html = await _reply(messenger, 'resolveRuleEpisode', [
        selectedRule.id,
        episodes[2].url,
      ]);
      expect(html.first, 'html_resolution_unavailable');
      final credentials = await _reply(messenger, 'resolveRuleEpisode', [
        selectedRule.id,
        'http://fixture:private@127.0.0.1/media/comet.mp4',
      ]);
      expect(credentials.first, 'invalid_source_url');
      expect(credentials[1], isNot(contains('private')));
      expect(requests.map((uri) => uri.path), ['/search', '/shows/comet']);

      final draft = {
        ...rule,
        'searchURL': '$origin/search-draft?q=@keyword&private=fixture-token',
      };
      final diagnostic =
          (await _reply(messenger, 'testRuleSearch', [
                selectedRule.id,
                jsonEncode(draft),
                'draft-search',
              ])).single
              as SpatialRuleSearchDiagnostic;
      expect(diagnostic.status, 'success');
      expect(diagnostic.searchableMatches, 1);
      expect(diagnostic.diagnosticCount, 1);
      expect(diagnostic.elapsedMs, greaterThanOrEqualTo(0));
      expect(diagnostic.toString(), isNot(contains('fixture-token')));
      expect(diagnostic.toString(), isNot(contains('draft-search')));
      expect(requests.last.path, '/search-draft');
      final storedDefinition =
          (await _reply(messenger, 'getRuleDefinition', [
                selectedRule.id,
              ])).single
              as String;
      expect(jsonDecode(storedDefinition)['searchURL'], rule['searchURL']);

      SpatialCoreApi.setUp(BangumiMetadataBridge(), binaryMessenger: messenger);
      final restored = _items<SpatialRule>(
        await _reply(messenger, 'listRules', []),
      );
      expect(restored.single, selectedRule);
      await _expectRuleSelectedMediaParser(selectedRule.id, origin);
      expect(await Directory('${support.path}/logs').exists(), isFalse);
    },
  );

  test(
    'episode metadata retains upstream labels and limits the returned list',
    () async {
      final bridge = BangumiMetadataBridge(
        loadEpisodes: (subjectId) async {
          expect(subjectId, 253);
          return List.generate(
            510,
            (index) => EpisodeInfo(
              id: index + 1,
              episode: index + 0.5,
              type: index == 0 ? 1 : 0,
              name: 'Original title',
              nameCn: index == 0 ? '本地化标题' : '',
            ),
          );
        },
      );

      final episodes = await bridge.listEpisodes(253);
      expect(episodes, hasLength(500));
      expect(episodes.first.id, 1);
      expect(episodes.first.label, 'SP 0.5');
      expect(episodes.first.title, '本地化标题');
      expect(episodes[1].label, 'EP 1.5');
      expect(episodes[1].title, 'Original title');
    },
  );

  test('invalid Bangumi IDs do not call the episode repository', () async {
    final bridge = BangumiMetadataBridge(
      loadEpisodes: (_) async => fail('Invalid ID was requested'),
    );
    await expectLater(
      bridge.listEpisodes(0),
      throwsA(
        isA<PlatformException>().having(
          (error) => error.code,
          'code',
          'invalid_subject_id',
        ),
      ),
    );
  });
}

Future<void> _expectRuleSelectedMediaParser(
  String ruleId,
  String origin,
) async {
  final page = '$origin/watch/episode-3?part=1';
  final playlist = '$origin/cdn/stream?signature=test%2Btoken';
  const userAgent = 'KazumiSpatialFixture/1.0';
  final referer = '$origin/player';
  final resolvedSource = VideoSource(
    url: playlist,
    offset: 0,
    type: VideoSourceType.online,
    format: VideoSourceFormat.hls,
  );
  final successful = _RecordingResolver(() => resolvedSource);
  final failed = _RecordingResolver(
    () => throw StateError('Unreported parser detail'),
  );
  final attempts = [successful, failed].iterator;
  var creations = 0;
  final bridge = BangumiMetadataBridge(
    createMediaResolver: () {
      creations++;
      expect(attempts.moveNext(), isTrue);
      return attempts.current;
    },
  );
  final direct = await bridge.resolveRuleEpisode(ruleId, '/media/test.MP4');
  expect(direct.url, '$origin/media/test.MP4');
  expect(direct.isHls, isFalse);
  expect(direct.userAgent, userAgent);
  expect(direct.referer, referer);
  expect(creations, 0);

  final html = await bridge.resolveRuleEpisode(
    ruleId,
    '/watch/episode-3?part=1',
  );
  expect(successful.episodeUrl, page);
  expect(successful.legacyMode, isTrue);
  expect(successful.disposed, isTrue);
  expect(html.url, playlist);
  expect(html.isHls, isTrue);
  expect(html.userAgent, userAgent);
  expect(html.referer, referer);

  await expectLater(
    bridge.resolveRuleEpisode(ruleId, '/watch/missing'),
    throwsA(
      isA<PlatformException>()
          .having((error) => error.code, 'code', 'html_resolution_unavailable')
          .having((error) => error.details, 'rule header hints', {
            'userAgent': userAgent,
            'referer': referer,
          })
          .having(
            (error) => error.message,
            'public message',
            isNot(contains('Unreported parser detail')),
          ),
    ),
  );
  expect(failed.disposed, isTrue);
  expect(creations, 2);
}

Future<List<Object?>> _reply(
  TestDefaultBinaryMessenger messenger,
  String method,
  List<Object?> args,
) async {
  const codec = SpatialCoreApi.pigeonChannelCodec;
  final reply = await messenger.handlePlatformMessage(
    'dev.flutter.pigeon.spatial_bridge.SpatialCoreApi.$method',
    codec.encodeMessage(args),
    null,
  );
  return codec.decodeMessage(reply) as List<Object?>;
}

List<T> _items<T>(List<Object?> reply) =>
    (reply.single as List<Object?>).cast<T>();

class _RecordingResolver implements IVideoSourceService {
  _RecordingResolver(this.result);

  final VideoSource Function() result;
  String? episodeUrl;
  bool? legacyMode;
  bool disposed = false;

  @override
  Future<VideoSource> resolve(
    String episodeUrl, {
    required bool useLegacyParser,
    int offset = 0,
    Duration timeout = const Duration(seconds: 30),
  }) async {
    this.episodeUrl = episodeUrl;
    legacyMode = useLegacyParser;
    return result();
  }

  @override
  void cancel() {}

  @override
  Future<void> dispose() async {
    disposed = true;
  }
}

class _LoopbackOverrides extends HttpOverrides {
  _LoopbackOverrides(this.server);

  final HttpServer server;

  @override
  HttpClient createHttpClient(SecurityContext? context) {
    final client = super.createHttpClient(context);
    client.findProxy = (_) => 'DIRECT';
    client.connectionFactory = (uri, _, _) async {
      if (uri.scheme != 'http' ||
          uri.host != server.address.address ||
          uri.port != server.port) {
        throw const SocketException('Only the fixture origin is allowed');
      }
      return Socket.startConnect(server.address, server.port);
    };
    return client;
  }
}
