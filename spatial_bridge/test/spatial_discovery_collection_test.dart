import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hive_ce/hive.dart';
import 'package:kazumi/modules/bangumi/bangumi_item.dart';
import 'package:kazumi/modules/collect/collect_module.dart';
import 'package:kazumi/services/network/bangumi_acceleration.dart';
import 'package:kazumi/services/storage/storage.dart';
import 'package:logger/logger.dart';
import 'package:path_provider/path_provider.dart';
import 'package:spatial_bridge/src/bangumi_metadata_bridge.dart';
import 'package:spatial_bridge/src/spatial_bangumi_subject.dart';
import 'package:spatial_bridge/src/spatial_bridge_api.g.dart';
import 'package:spatial_bridge/src/spatial_discovery_bridge.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  final network = _NoHttp();

  setUpAll(() async {
    final support = await Directory.systemTemp.createTemp(
      'spatial-discover-collection-',
    );
    final previousOverrides = HttpOverrides.current;
    final previousLevel = Logger.level;
    HttpOverrides.global = network;
    Logger.level = Level.off;
    addTearDown(() async {
      await Hive.close();
      Logger.level = previousLevel;
      HttpOverrides.global = previousOverrides;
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

  void bind({SpatialDiscoveryBridge? discovery}) {
    SpatialCoreApi.setUp(
      BangumiMetadataBridge(discovery: discovery),
      binaryMessenger: messenger,
    );
  }

  tearDown(() => SpatialCoreApi.setUp(null, binaryMessenger: messenger));

  const codec = SpatialCoreApi.pigeonChannelCodec;
  Future<List<Object?>> reply(String method, List<Object?> arguments) async {
    final response = await messenger.handlePlatformMessage(
      'dev.flutter.pigeon.spatial_bridge.SpatialCoreApi.$method',
      codec.encodeMessage(arguments),
      null,
    );
    return codec.decodeMessage(response) as List<Object?>;
  }

  test(
    'Discover Pigeon pages are bounded and use the configured Bangumi route',
    () async {
      final calls = <(String, int, int)>[];
      bind(
        discovery: SpatialDiscoveryBridge(
          loadTrends: ({required limit, required offset}) async {
            calls.add(('trends', limit, offset));
            return [
              _bangumi(0),
              _bangumi(1),
              ...List.generate(25, (index) => _bangumi(index + 1)),
            ];
          },
          loadMirrorPopular: ({required limit, required offset}) async {
            calls.add(('mirror', limit, offset));
            return [];
          },
        ),
      );

      await GStorage.putSetting(
        SettingsKeys.bangumiAcceleration,
        BangumiAcceleration.direct.name,
      );
      final page =
          ((await reply('getDiscoverSubjects', [0])).single as List<Object?>)
              .cast<SpatialBangumiSubject>();
      expect(
        page.map((subject) => subject.id),
        List.generate(24, (index) => index + 1),
      );

      for (final invalidOffset in [-24, 1, 0x80000000]) {
        expect(
          (await reply('getDiscoverSubjects', [invalidOffset])).first,
          'invalid_discover_offset',
        );
      }

      await GStorage.putSetting(
        SettingsKeys.bangumiAcceleration,
        BangumiAcceleration.mirror.name,
      );
      expect((await reply('getDiscoverSubjects', [24])).single, isEmpty);
      expect(calls, [('trends', 24, 0), ('mirror', 24, 24)]);
      expect(network.calls, 0);
    },
  );

  test('weekly Pigeon schedule preserves ISO day buckets and rejects incomplete weeks', () async {
    var week = <List<BangumiItem>>[
      [_bangumi(1), _bangumi(1), _bangumi(0)],
      [],
      [],
      [],
      [],
      [],
      [_bangumi(7)],
    ];
    bind(discovery: SpatialDiscoveryBridge(loadCalendar: () async => week));

    final days =
        ((await reply('getWeeklySchedule', [])).single as List<Object?>)
            .cast<SpatialScheduleDay>();
    expect(days.map((day) => day.weekday), [1, 2, 3, 4, 5, 6, 7]);
    expect(days[0].subjects.single.id, 1);
    expect(days[1].subjects, isEmpty);
    expect(days[6].subjects.single.id, 7);

    week = List.generate(7, (_) => <BangumiItem>[]);
    final emptyWeek =
        ((await reply('getWeeklySchedule', [])).single as List<Object?>)
            .cast<SpatialScheduleDay>();
    expect(emptyWeek, hasLength(7));
    expect(emptyWeek.every((day) => day.subjects.isEmpty), isTrue);

    week = [[], []];
    expect(
      (await reply('getWeeklySchedule', [])).first,
      'schedule_unavailable',
    );
    expect(network.calls, 0);
  });

  test('Pigeon collection writes local Kazumi types and change records across reload', () async {
    bind();
    // An existing user's remote-sync preference must not affect this local UI.
    await GStorage.putSetting(SettingsKeys.bangumiSyncEnable, true);

    final added = _subject(42);
    final oldSubject = _subject(253);
    expect((await reply('listCollections', [])).single, isEmpty);
    expect((await reply('getCollectionStatus', [added.id])).single, 0);
    expect((await reply('setCollectionStatus', [added, 1])).single, 1);

    final existing = _bangumi(oldSubject.id)..rank = 42;
    await GStorage.putCollectible(
      CollectedBangumi(existing, DateTime.utc(2000), 1),
    );
    final before = await _list(reply);
    expect(before.map((entry) => entry.subject.id), [added.id, oldSubject.id]);
    expect(before.last.updatedAtMs, DateTime.utc(2000).millisecondsSinceEpoch);

    for (final status in [2, 3, 4, 5]) {
      expect(
        (await reply('setCollectionStatus', [oldSubject, status])).single,
        status,
      );
      expect(
        (await reply('getCollectionStatus', [oldSubject.id])).single,
        status,
      );
    }
    expect((await _list(reply)).map((entry) => entry.subject.id), [
      oldSubject.id,
      added.id,
    ]);
    expect(GStorage.collectibles.get(oldSubject.id)?.bangumiItem.rank, 42);

    final revisionCount = GStorage.collectChanges.length;
    expect((await reply('setCollectionStatus', [oldSubject, 5])).single, 5);
    expect(GStorage.collectChanges.length, revisionCount);

    final boxName = GStorage.collectibles.name;
    await GStorage.collectibles.close();
    GStorage.collectibles = await Hive.openBox<CollectedBangumi>(boxName);
    bind();
    expect((await reply('getCollectionStatus', [oldSubject.id])).single, 5);
    expect((await reply('getCollectionStatus', [added.id])).single, 1);

    expect((await reply('setCollectionStatus', [added, 0])).single, 0);
    expect((await _list(reply)).single.subject.id, oldSubject.id);
    expect(
      (await reply('getCollectionStatus', [0])).first,
      'invalid_subject_id',
    );
    expect(
      (await reply('setCollectionStatus', [oldSubject, 6])).first,
      'invalid_collection_status',
    );
    expect(
      GStorage.collectChanges.values.map(
        (change) => (change.bangumiID, change.action, change.type),
      ),
      [
        (42, 1, 1),
        (253, 2, 2),
        (253, 2, 3),
        (253, 2, 4),
        (253, 2, 5),
        (42, 3, 5),
      ],
    );
    expect(network.calls, 0);
  });
}

Future<List<SpatialCollectionEntry>> _list(
  Future<List<Object?>> Function(String, List<Object?>) reply,
) async => ((await reply('listCollections', [])).single as List<Object?>)
    .cast<SpatialCollectionEntry>();

SpatialBangumiSubject _subject(int id) => SpatialBangumiSubject(
  id: id,
  title: 'Fixture $id',
  localizedTitle: '测试 $id',
  summary: 'Fixture',
);

BangumiItem _bangumi(int id) => bangumiSubjectFromSpatial(_subject(id));

class _NoHttp extends HttpOverrides {
  int calls = 0;

  @override
  HttpClient createHttpClient(SecurityContext? context) {
    calls++;
    throw StateError('The test fixture permits no HTTP requests.');
  }
}
