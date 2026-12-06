import 'dart:convert';
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hive_ce/hive.dart';
import 'package:kazumi/plugins/plugins.dart';
import 'package:kazumi/services/plugin/plugin_import_parser.dart';
import 'package:path_provider/path_provider.dart';
import 'package:spatial_bridge/main.dart' as headless;
import 'package:spatial_bridge/src/bangumi_metadata_bridge.dart';
import 'package:spatial_bridge/src/spatial_bridge_api.g.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test(
    'Pigeon exports the exact upstream schema and reimports larger backups',
    () async {
      final directory = await Directory.systemTemp.createTemp(
        'spatial-rule-backup-',
      );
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

      Future<Map<String, bool>> rules(String method, List<Object?> args) async {
        final value = (await reply(method, args)).single as List<Object?>;
        return {
          for (final rule in value.cast<SpatialRule>()) rule.id: rule.enabled,
        };
      }

      final xpath = _baseRule('本地選集 🏠', 'xpath')
        ..addAll({
          'searchMode': 'xpath',
          'chapterMode': 'xpath',
          'searchApiConfig': _searchApi('xpath', '备' * (70 * 1024)),
        });
      final api = _baseRule('API 目錄 🎞️', 'api')
        ..addAll({
          'searchMode': 'api',
          'chapterMode': 'api',
          'searchApiConfig': _searchApi('api', '片' * (70 * 1024)),
          'chapterApiConfig': {
            'request': {
              'url': 'http://127.0.0.1:8787/api/episodes',
              'query': {'id': '@source'},
            },
            'format': 'nested',
            'roadsPath': r'$.result.roads[*]',
            'roadNamePath': r'$.label',
            'episodesPath': r'$.items[*]',
            'episodeNamePath': r'$.title',
            'episodeUrlPath': r'$.playUrl',
            'variables': {'series': r'$.result.seriesId'},
            'episodePage': {
              'url': 'http://127.0.0.1:8787/player',
              'query': {'series': '@series', 'episode': '@episodeIndex'},
            },
          },
        });
      final xpathId = pluginNameKey(xpath['name'] as String);
      final apiId = pluginNameKey(api['name'] as String);

      expect((await reply('exportRules', [])).single, '[]');
      expect(await rules('importRules', [jsonEncode(xpath)]), {xpathId: true});
      expect(await rules('importRules', [jsonEncode(api)]), {
        xpathId: true,
        apiId: true,
      });
      expect(await rules('setRuleEnabled', [apiId, false]), {
        xpathId: true,
        apiId: false,
      });

      final backup = (await reply('exportRules', [])).single as String;
      final expected = jsonEncode([
        Plugin.fromJson(xpath).toJson(),
        Plugin.fromJson(api).toJson(),
      ]);
      expect(
        backup == expected,
        isTrue,
        reason: 'Use the exact compact upstream JSON schema',
      );
      expect(backup.length, greaterThan(128 * 1024));
      expect(utf8.encode(backup).length, greaterThan(backup.length));
      final decoded = (jsonDecode(backup) as List<Object?>)
          .cast<Map<String, dynamic>>();
      expect(decoded.every((rule) => !rule.containsKey('enabled')), isTrue);
      final upstream = PluginImportParser.parse(backup);
      expect(upstream.failures, isEmpty);
      expect(upstream.plugins.map((rule) => rule.name), [
        xpath['name'],
        api['name'],
      ]);
      expect(
        (await reply('importRules', [backup])).first,
        'invalid_rule_input',
      );

      expect(await rules('importRuleBackup', [backup]), {
        xpathId: true,
        apiId: false,
      });
      expect(await rules('importRuleBackup', ['[]']), {
        xpathId: true,
        apiId: false,
      });
      expect((await reply('exportRules', [])).single == backup, isTrue);
      expect(
        (await reply('importRuleBackup', [jsonEncode(xpath)])).first,
        'invalid_rule_backup',
      );
      expect(
        (await reply('importRuleBackup', [
          jsonEncode([xpath, 'invalid']),
        ])).first,
        'invalid_rule_backup',
      );

      final oversized = _baseRule('Oversized Fixture', 'large')
        ..addAll({'searchApiConfig': _searchApi('large', '片' * (133 * 1024))});
      expect(
        (await reply('importRuleBackup', [
          jsonEncode([xpath, oversized]),
        ])).first,
        'rule_backup_too_large',
      );
      expect(await rules('listRules', []), {xpathId: true, apiId: false});

      await rules('removeRule', [xpathId]);
      await rules('removeRule', [apiId]);
      SpatialCoreApi.setUp(BangumiMetadataBridge(), binaryMessenger: messenger);
      expect(await rules('importRuleBackup', [backup]), {
        xpathId: true,
        apiId: true,
      });
      expect((await reply('exportRules', [])).single == backup, isTrue);

      // A rule loaded from older storage can fail the current import checks.
      final legacyFile = File('${directory.path}/plugins/v2/plugins.json');
      await legacyFile.writeAsString(
        jsonEncode([Plugin.fromJson(oversized).toJson()]),
      );
      SpatialCoreApi.setUp(BangumiMetadataBridge(), binaryMessenger: messenger);
      expect((await reply('exportRules', [])).first, 'rule_backup_too_large');

      final legacy = _baseRule('Legacy Fixture', 'legacy')..['searchURL'] = '';
      await legacyFile.writeAsString(
        jsonEncode([Plugin.fromJson(legacy).toJson()]),
      );
      SpatialCoreApi.setUp(BangumiMetadataBridge(), binaryMessenger: messenger);
      expect(
        (await reply('exportRules', [])).first,
        'rule_backup_incompatible',
      );
    },
  );
}

Map<String, dynamic> _baseRule(String name, String path) => {
  'name': name,
  'baseURL': 'http://127.0.0.1:8787',
  'searchURL': 'http://127.0.0.1:8787/$path/search?q=@keyword',
  'searchList': '//article[@class="番組"]',
  'searchName': '//a[@class="標題"]',
  'searchResult': '//a[@href]',
  'chapterRoads': '//section[@data-road="本地"]',
  'chapterResult': '//a[@href]',
  'referer': 'http://127.0.0.1:8787/fixture',
};

Map<String, dynamic> _searchApi(String path, String text) => {
  'request': {
    'method': 'POST',
    'url': 'http://127.0.0.1:8787/$path/search',
    'headers': {'X-Fixture': 'example'},
    'query': {'q': '@keyword'},
    'bodyType': 'json',
    'body': {'text': text, 'localOnly': true},
  },
  'listPath': r'$.fixture.results[*]',
  'namePath': r'$.label',
  'sourcePath': r'$.id',
  'sourceTemplate': 'http://127.0.0.1:8787/detail/@source',
};
