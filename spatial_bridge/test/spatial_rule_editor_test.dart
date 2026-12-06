import 'dart:convert';
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hive_ce/hive.dart';
import 'package:kazumi/utils/encoding.dart';
import 'package:spatial_bridge/main.dart' as headless;
import 'package:spatial_bridge/src/bangumi_metadata_bridge.dart';
import 'package:spatial_bridge/src/spatial_bridge_api.g.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('rule editing and bulk changes keep nested extensions across reload and export', () async {
    final support = await Directory.systemTemp.createTemp(
      'spatial-rule-editor-',
    );
    final persisted = File('${support.path}/plugins/v2/plugins.json');
    await persisted.parent.create(recursive: true);
    final existing = _rule('Existing');
    await persisted.writeAsString(jsonEncode([existing]));
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    addTearDown(() async {
      SpatialCoreApi.setUp(null, binaryMessenger: messenger);
      await Hive.close();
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
      (_) async => <Object?>[null],
    );
    await headless.main();

    Future<List<Object?>> reply(String method, List<Object?> args) async {
      const codec = SpatialCoreApi.pigeonChannelCodec;
      final response = await messenger.handlePlatformMessage(
        'dev.flutter.pigeon.spatial_bridge.SpatialCoreApi.$method',
        codec.encodeMessage(args),
        null,
      );
      return codec.decodeMessage(response) as List<Object?>;
    }

    Future<Map<String, bool>> flags(String method, List<Object?> args) async {
      final items = (await reply(method, args)).single as List<Object?>;
      return {
        for (final item in items.cast<SpatialRule>()) item.id: item.enabled,
      };
    }

    final shared = _rule('Shared');
    expect(
      await flags('importRules', [
        '${jsonToKazumiBase64(jsonEncode(shared))}\nLocal fixture description',
      ]),
      {'existing': true, 'shared': true},
    );
    final imported = _rule('Imported');
    expect(
      await flags('importRuleBackup', [
        jsonEncode([imported]),
      ]),
      {'existing': true, 'shared': true, 'imported': true},
    );

    expect(
      await flags('setRulesEnabled', [
        ['Existing', 'Shared'],
        false,
      ]),
      {'existing': false, 'shared': false, 'imported': true},
    );
    expect(
      (await reply('setRulesEnabled', [
        ['existing', 'missing'],
        true,
      ])).first,
      'rule_not_found',
    );
    expect(await flags('listRules', []), {
      'existing': false,
      'shared': false,
      'imported': true,
    });

    final definition = jsonDecode(
      (await reply('getRuleDefinition', ['existing'])).single as String,
    ) as Map<String, dynamic>;
    _expectExtensions(definition, 'Existing');
    final renamed = {...definition, 'name': 'Unrelated'};
    expect(
      (await reply('updateRuleDefinition', [
        'existing',
        jsonEncode(renamed),
      ])).first,
      'rule_name_changed',
    );
    final malformed = {...definition, 'searchURL': 'file:///malformed'};
    expect(
      (await reply('updateRuleDefinition', [
        'existing',
        jsonEncode(malformed),
      ])).first,
      'invalid_rule',
    );

    definition['version'] = '2';
    (definition['searchApiConfig']['request'] as Map)['url'] =
        'https://fixture.invalid/updated';
    expect(
      await flags('updateRuleDefinition', ['existing', jsonEncode(definition)]),
      {'existing': false, 'shared': false, 'imported': true},
    );
    SpatialCoreApi.setUp(BangumiMetadataBridge(), binaryMessenger: messenger);

    final exported =
        jsonDecode((await reply('exportRules', [])).single as String) as List;
    _expectExtensions(exported[0] as Map<String, dynamic>, 'Existing');
    _expectExtensions(exported[1] as Map<String, dynamic>, 'Shared');
    _expectExtensions(exported[2] as Map<String, dynamic>, 'Imported');
    expect(exported[0]['version'], '2');
    expect(
      exported[0]['searchApiConfig']['request']['url'],
      'https://fixture.invalid/updated',
    );
    expect(await flags('listRules', []), {
      'existing': false,
      'shared': false,
      'imported': true,
    });
    expect(jsonDecode(await persisted.readAsString()), exported);
  });
}

Map<String, dynamic> _rule(String name) => {
  'name': name,
  'version': '1',
  'baseURL': 'https://fixture.invalid',
  'searchURL': 'https://fixture.invalid/search?q=@keyword',
  'futureTopLevel': {
    'name': name,
    'channels': [1, 2],
  },
  'searchApiConfig': {
    'futureMode': name,
    'request': {
      'url': 'https://fixture.invalid/api',
      'futureTransport': {'name': name},
    },
  },
};

void _expectExtensions(Map<String, dynamic> rule, String name) {
  expect(rule['futureTopLevel'], {
    'name': name,
    'channels': [1, 2],
  });
  expect(rule['searchApiConfig']['futureMode'], name);
  expect(rule['searchApiConfig']['request']['futureTransport'], {'name': name});
}
