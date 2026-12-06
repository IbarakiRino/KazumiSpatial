import 'dart:convert';
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hive_ce/hive.dart';
import 'package:kazumi/services/storage/storage.dart';
import 'package:logger/logger.dart';
import 'package:path_provider/path_provider.dart';
import 'package:spatial_bridge/src/bangumi_metadata_bridge.dart';
import 'package:spatial_bridge/src/spatial_bridge_api.g.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  final rejectHttp = _NoHttp();
  late Directory support;

  void mockApplicationSupport() {
    messenger.setMockMethodCallHandler(
      const MethodChannel('plugins.flutter.io/path_provider'),
      (_) async => support.path,
    );
  }

  setUpAll(() async {
    support = await Directory.systemTemp.createTemp('spatial-rule-management-');
    final originalOverrides = HttpOverrides.current;
    final originalLogLevel = Logger.level;
    HttpOverrides.global = rejectHttp;
    Logger.level = Level.off;
    addTearDown(() async {
      await Hive.close();
      HttpOverrides.global = originalOverrides;
      Logger.level = originalLogLevel;
      await support.delete(recursive: true);
    });

    mockApplicationSupport();
    expect((await getApplicationSupportDirectory()).path, support.path);
    Hive.init(support.path);
    await GStorage.init();
  });

  void reloadBridge() {
    SpatialCoreApi.setUp(BangumiMetadataBridge(), binaryMessenger: messenger);
  }

  setUp(() async {
    mockApplicationSupport();
    await GStorage.resetSettings([
      SettingsKeys.privateMode,
      SettingsKeys.playResume,
      SettingsKeys.autoPlayNext,
    ]);
    reloadBridge();
    addTearDown(() => SpatialCoreApi.setUp(null, binaryMessenger: messenger));
  });

  const codec = SpatialCoreApi.pigeonChannelCodec;
  Future<List<Object?>> reply(String method, List<Object?> arguments) async {
    final response = await messenger.handlePlatformMessage(
      'dev.flutter.pigeon.spatial_bridge.SpatialCoreApi.$method',
      codec.encodeMessage(arguments),
      null,
    );
    return codec.decodeMessage(response) as List<Object?>;
  }

  Future<SpatialPlayerPreferences> preferences(
    String method,
    List<Object?> args,
  ) async => (await reply(method, args)).single as SpatialPlayerPreferences;

  Future<Map<String, bool>> rules(String method, List<Object?> args) async {
    final value = (await reply(method, args)).single as List<Object?>;
    return {
      for (final rule in value.cast<SpatialRule>()) rule.id: rule.enabled,
    };
  }

  test('Pigeon preferences update only the selected Kazumi setting and survive reload', () async {
    expect(
      await preferences('getPlayerPreferences', []),
      SpatialPlayerPreferences(
        privateMode: false,
        resumePlayback: true,
        autoPlayNext: true,
      ),
    );
    expect(
      await preferences('setPlayerPreference', ['privateMode', true]),
      SpatialPlayerPreferences(
        privateMode: true,
        resumePlayback: true,
        autoPlayNext: true,
      ),
    );
    expect(
      await preferences('setPlayerPreference', ['resumePlayback', false]),
      SpatialPlayerPreferences(
        privateMode: true,
        resumePlayback: false,
        autoPlayNext: true,
      ),
    );
    final updated = await preferences('setPlayerPreference', [
      'autoPlayNext',
      false,
    ]);
    expect(
      updated,
      SpatialPlayerPreferences(
        privateMode: true,
        resumePlayback: false,
        autoPlayNext: false,
      ),
    );
    final invalid = await reply('setPlayerPreference', ['playResume', true]);
    expect(invalid.first, 'invalid_player_preference');
    expect(GStorage.getSetting(SettingsKeys.privateMode), isTrue);
    expect(GStorage.getSetting(SettingsKeys.playResume), isFalse);
    expect(GStorage.getSetting(SettingsKeys.autoPlayNext), isFalse);

    reloadBridge();
    expect(await preferences('getPlayerPreferences', []), updated);
  });

  test(
    'Pigeon disables and removes rules without removing their history',
    () async {
      final initial = await rules('importRules', [
        jsonEncode([
          {
            ..._rule('Fixture'),
            'version': '2.4',
            'baseURL': 'https://rules.invalid/catalog?fixture=1',
          },
          _rule('Second Fixture'),
        ]),
      ]);
      expect(initial, {'fixture': true, 'second fixture': true});
      final catalog = (await reply('listRules', [])).single as List<Object?>;
      final fixture = catalog.cast<SpatialRule>().firstWhere(
        (rule) => rule.id == 'fixture',
      );
      expect(fixture.version, '2.4');
      expect(fixture.sourceOrigin, 'https://rules.invalid');
      final file = File('${support.path}/plugins/v2/plugins.json');
      final originalRules = await file.readAsString();

      final selection = SpatialPlaybackSelection(
        subject: SpatialBangumiSubject(
          id: 42,
          title: 'Fixture',
          localizedTitle: '测试',
          summary: '',
        ),
        ruleId: 'fixture',
        source: '/program/fixture',
        episode: SpatialRuleEpisode(
          road: 'Fixture road',
          title: 'EP 1',
          url: 'https://rules.invalid/watch?episode=1',
          roadIndex: 0,
          number: 1,
        ),
      );
      expect(await reply('saveProgress', [selection, 10000, 60000]), isEmpty);
      expect(await rules('setRuleEnabled', ['Fixture', false]), {
        'fixture': false,
        'second fixture': true,
      });
      expect(await file.readAsString(), originalRules);

      reloadBridge();
      expect(await rules('listRules', []), {
        'fixture': false,
        'second fixture': true,
      });
      for (final (method, arguments) in <(String, List<Object?>)>[
        ('searchRule', ['fixture', 'Fixture']),
        ('listRuleEpisodes', ['fixture', selection.source]),
        ('resolveRuleEpisode', ['fixture', 'https://rules.invalid/video.mp4']),
      ]) {
        expect(
          (await reply(method, arguments)).first,
          'rule_disabled',
          reason: method,
        );
      }
      expect(rejectHttp.calls, 0);
      expect((await reply('savedPosition', [selection])).single, 10000);
      expect(await reply('saveProgress', [selection, 18000, 60000]), isEmpty);
      expect((await reply('savedPosition', [selection])).single, 18000);

      final reimported = await rules('importRules', [
        jsonEncode(_rule('FIXTURE')),
      ]);
      expect(reimported, {'fixture': false, 'second fixture': true});
      expect(await rules('setRuleEnabled', ['fixture', true]), {
        'fixture': true,
        'second fixture': true,
      });
      final playable =
          (await reply('resolveRuleEpisode', [
                'fixture',
                'https://rules.invalid/video.mp4',
              ])).single
              as SpatialPlayable;
      expect(playable.url, 'https://rules.invalid/video.mp4');
      expect(await rules('setRuleEnabled', ['fixture', false]), {
        'fixture': false,
        'second fixture': true,
      });
      expect(await rules('removeRule', ['fixture']), {'second fixture': true});
      expect(
        GStorage.getStringListSettingByName('spatialDisabledRuleIds'),
        isEmpty,
      );

      reloadBridge();
      expect(await rules('listRules', []), {'second fixture': true});
      expect(
        (await reply('setRuleEnabled', ['fixture', true])).first,
        'rule_not_found',
      );
      expect(
        (await reply('resolveRuleEpisode', [
          'fixture',
          'https://rules.invalid/video.mp4',
        ])).first,
        'rule_not_found',
      );
      expect((await reply('savedPosition', [selection])).single, 0);
      final history = ((await reply('listHistory', [])).single as List<Object?>)
          .cast<SpatialWatchHistory>();
      expect(history.single.selection.ruleId, 'fixture');
      expect(history.single.positionMs, 18000);

      // Simulate a remove whose obsolete settings marker could not be cleared.
      await GStorage.putStringListSettingByName('spatialDisabledRuleIds', [
        'fixture',
      ]);
      final restored = await rules('importRules', [
        jsonEncode(_rule('Fixture')),
      ]);
      expect(restored, {'second fixture': true, 'fixture': true});
      expect(
        GStorage.getStringListSettingByName('spatialDisabledRuleIds'),
        isEmpty,
      );
      expect(rejectHttp.calls, 0);
    },
  );
}

Map<String, String> _rule(String name) => {
  'name': name,
  'baseURL': 'https://rules.invalid',
  'searchURL': 'https://rules.invalid/search?q=@keyword',
};

class _NoHttp extends HttpOverrides {
  int calls = 0;

  @override
  HttpClient createHttpClient(SecurityContext? context) {
    calls++;
    throw StateError('The rule management fixture permits no HTTP calls.');
  }
}
