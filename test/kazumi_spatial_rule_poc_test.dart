import 'dart:io';
import 'dart:typed_data';

import 'package:dio/dio.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hive_ce/hive.dart';
import 'package:kazumi/plugins/plugins.dart';
import 'package:kazumi/request/core/dio_factory.dart';
import 'package:kazumi/services/plugin/api_rule_strategy.dart';
import 'package:kazumi/services/plugin/plugin_cookie_manager.dart';
import 'package:kazumi/services/plugin/plugin_import_parser.dart';
import 'package:kazumi/services/storage/storage.dart';
import 'package:logger/logger.dart';
import 'package:path_provider_platform_interface/path_provider_platform_interface.dart';

const _xpathRule = '''
{
  "name": "Spatial XPath fixture",
  "baseURL": "https://series.example/catalog/",
  "searchURL": "https://series.example/search?q=@keyword",
  "searchList": "//article",
  "searchName": "//h2/a",
  "searchResult": "//h2/a",
  "chapterRoads": "//div[@class='road']",
  "chapterResult": "//a"
}
''';

const _apiRule = r'''
{
  "name": "Spatial API fixture",
  "baseURL": "https://series.example",
  "userAgent": "SpatialFixturePlayer/1.0",
  "referer": "https://series.example/player",
  "searchMode": "api",
  "chapterMode": "api",
  "searchApiConfig": {
    "sourcePath": "$.id",
    "request": {
      "url": "https://series.example/api/search",
      "headers": {
        "User-Agent": "SpatialFixtureRule/1.0",
        "Referer": "https://series.example/rules/search"
      },
      "query": {"q": "@keyword"}
    }
  },
  "chapterApiConfig": {
    "request": {
      "method": "POST",
      "url": "https://series.example/api/episodes",
      "headers": {"Content-Type": "application/json; charset=utf-8"},
      "bodyType": "json",
      "body": {"id": "@source"}
    }
  }
}
''';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  late Directory storage;
  late PathProviderPlatform originalPathProvider;
  late Level originalLogLevel;
  late _FixtureAdapter adapter;

  setUpAll(() async {
    storage = await Directory.systemTemp.createTemp('kazumi_spatial_rule_');
    originalPathProvider = PathProviderPlatform.instance;
    originalLogLevel = Logger.level;
    PathProviderPlatform.instance = _TestPaths(storage.path);
    Logger.level = Level.off;
    Hive.init(storage.path);
    await GStorage.init();
  });

  setUp(() {
    adapter = _FixtureAdapter();
    DioFactory.pluginDio.httpClientAdapter.close();
    DioFactory.pluginDio.httpClientAdapter = adapter;
  });

  tearDown(DioFactory.reset);

  tearDownAll(() async {
    await Hive.close();
    PathProviderPlatform.instance = originalPathProvider;
    Logger.level = originalLogLevel;
    await storage.delete(recursive: true);
  });

  test(
    'imports an XPath rule and follows search into normalized episode pages',
    () async {
      final plugin = _importRule(_xpathRule);
      adapter.responses.addAll({
        '/search': '''
<article><h2><a href="shows/comet/">彗星</a></h2></article>
<article><h2><a>Missing detail URL</a></h2></article>
''',
        '/catalog/shows/comet': '''
<div class="road"><a>Missing episode URL</a></div>
<div class="road">
  <a href="../watch/comet-1/">第 1 集</a>
  <a href="//video.example/episodes/comet-2?lang=ja">第 2 集</a>
</div>
''',
      });

      final result = (await plugin.queryBangumi('彗星 & 月亮')).data.single;
      expect(result.name, '彗星');
      expect(result.src, 'shows/comet/');

      final road = (await plugin.queryChapterRoads(result.src)).single;
      expect(road.name, '播放线路1');
      expect(road.identifier, ['第1集', '第2集']);
      expect(road.data, [
        'https://series.example/watch/comet-1',
        'https://video.example/episodes/comet-2?lang=ja',
      ]);
      expect(adapter.requests, hasLength(2));
      final search = adapter.requests.first;
      final chapters = adapter.requests.last;
      expect(search.uri.queryParameters, {'q': '彗星 & 月亮'});
      expect(
        chapters.uri.toString(),
        'https://series.example/catalog/shows/comet',
      );
    },
  );

  test(
    'API rules retain header overrides and the WebView cookie user agent',
    () async {
      final plugin = _importRule(_apiRule);
      adapter.responses.addAll({
        '/api/search': '{"data":[{"name":"彗星","id":"catalog/comet+1"}]}',
        '/api/episodes': '''
{"data":{"roads":[{"name":"Original","episodes":[
  {"name":"第1集","url":"/player/comet/1"}
]}]}}
''',
      });

      final title = (await plugin.queryBangumi('彗星')).data.single;
      final search = adapter.requests.single;
      expect(search.uri.queryParameters, {'q': '彗星'});
      expect(search.headers['referer'], 'https://series.example/rules/search');
      expect(search.headers['user-agent'], 'SpatialFixtureRule/1.0');

      await PluginCookieManager.instance.saveFromWebView(
        plugin.name,
        'https://series.example/verification',
        'fixture_session=ready',
        userAgent: 'SpatialFixtureWebView/1.0',
      );
      await plugin.queryBangumi('彗星');
      final verified = adapter.requests.last;
      expect(verified.headers['user-agent'], 'SpatialFixtureWebView/1.0');
      expect(verified.headers['cookie'], 'fixture_session=ready');

      final road = (await plugin.queryChapterRoads(title.src)).single;
      expect(road.identifier, ['第1集']);
      expect(road.data, ['https://series.example/player/comet/1']);
      final chapters = adapter.requests.last;
      expect(chapters.method, 'POST');
      expect(chapters.data, {'id': 'catalog/comet+1'});
      expect(chapters.contentType, 'application/json; charset=utf-8');
      expect(plugin.buildHttpHeaders(), {
        'user-agent': 'SpatialFixturePlayer/1.0',
        'referer': 'https://series.example/player',
      });
    },
  );

  test(
    'preserves distinct errors for no results, invalid JSON and no episodes',
    () async {
      final plugin = _importRule(_apiRule);
      adapter.responses['/api/search'] = '{"data":[]}';
      await expectLater(
        plugin.queryBangumi('missing', shouldRethrow: true),
        throwsA(isA<NoResultException>()),
      );

      adapter.responses['/api/search'] = '<html>Invalid response</html>';
      await expectLater(
        plugin.queryBangumi('missing', shouldRethrow: true),
        throwsA(
          isA<SearchErrorException>().having(
            (error) => error.cause,
            'cause',
            isA<ApiRuleFormatException>(),
          ),
        ),
      );

      adapter.responses['/api/episodes'] = '{"data":{"roads":[]}}';
      await expectLater(
        plugin.queryChapterRoads('catalog/comet+1'),
        throwsA(isA<ChapterErrorException>()),
      );
    },
  );
}

Plugin _importRule(String json) {
  final imported = PluginImportParser.parse(json);
  expect(imported.failures, isEmpty);
  return imported.plugins.single;
}

class _FixtureAdapter implements HttpClientAdapter {
  final requests = <RequestOptions>[];
  final responses = <String, String>{};

  @override
  Future<ResponseBody> fetch(
    RequestOptions options,
    Stream<Uint8List>? requestStream,
    Future<void>? cancelFuture,
  ) async {
    requests.add(options);
    final uri = options.uri;
    final fixture = uri.host == 'series.example' ? responses[uri.path] : null;
    if (fixture == null) throw StateError('Missing fixture for ${options.uri}');
    return ResponseBody.fromString(fixture, 200);
  }

  @override
  void close({bool force = false}) {}
}

class _TestPaths extends PathProviderPlatform {
  _TestPaths(this.directory);

  final String directory;

  @override
  Future<String?> getApplicationSupportPath() async => directory;
}
