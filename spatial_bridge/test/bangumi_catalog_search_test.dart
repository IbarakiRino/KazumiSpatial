import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:kazumi/modules/bangumi/bangumi_item.dart';
import 'package:kazumi/request/apis/bangumi_api.dart';
import 'package:spatial_bridge/src/bangumi_metadata_bridge.dart';
import 'package:spatial_bridge/src/spatial_bridge_api.g.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test(
    'Pigeon search trims the query and returns at most 20 subjects',
    () async {
      final bridge = BangumiMetadataBridge(
        searchCatalog: (query, {required limit}) async {
          expect(query, '彗星 & 月亮');
          expect(limit, 20);
          return BangumiSearchPage(
            items: List.generate(23, (index) => _subject(index + 1)),
            rawCount: 23,
          );
        },
      );

      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      SpatialCoreApi.setUp(bridge, binaryMessenger: messenger);
      addTearDown(() => SpatialCoreApi.setUp(null, binaryMessenger: messenger));

      const codec = SpatialCoreApi.pigeonChannelCodec;
      final reply = await messenger.handlePlatformMessage(
        'dev.flutter.pigeon.spatial_bridge.SpatialCoreApi.searchSubjects',
        codec.encodeMessage(<Object?>[' \t彗星 & 月亮\n']),
        null,
      );
      final envelope = codec.decodeMessage(reply) as List<Object?>;
      final subjects = (envelope.single as List<Object?>)
          .cast<SpatialBangumiSubject>();

      expect(
        subjects.map((subject) => subject.id),
        List.generate(20, (i) => i + 1),
      );
      expect(subjects.first.title, 'Comet 1');
      expect(subjects.first.localizedTitle, '彗星 1');
      expect(subjects.first.summary, 'Fixture description');
      expect(subjects.first.coverUrl, 'https://images.example/comet/1.jpg');
    },
  );

  test('rejects a blank catalog query before requesting Bangumi', () async {
    final bridge = BangumiMetadataBridge(
      searchCatalog: (_, {required limit}) async =>
          fail('Blank queries must not be sent upstream'),
    );

    await expectLater(
      bridge.searchSubjects(' \t\n'),
      throwsA(
        isA<PlatformException>().having(
          (error) => error.code,
          'code',
          'invalid_search_query',
        ),
      ),
    );
  });

  test('returns an empty search result when Bangumi has no matches', () async {
    final bridge = BangumiMetadataBridge(
      searchCatalog: (_, {required limit}) async =>
          const BangumiSearchPage(items: [], rawCount: 0),
    );

    expect(await bridge.searchSubjects('no matches'), isEmpty);
  });

  test(
    'reports a failed Bangumi search distinctly from an empty page',
    () async {
      final bridge = BangumiMetadataBridge(
        searchCatalog: (_, {required limit}) async => null,
      );

      await expectLater(
        bridge.searchSubjects('unavailable'),
        throwsA(
          isA<PlatformException>().having(
            (error) => error.code,
            'code',
            'search_unavailable',
          ),
        ),
      );
    },
  );
}

BangumiItem _subject(int id) => BangumiItem.fromJson({
  'id': id,
  'name': 'Comet $id',
  'name_cn': '彗星 $id',
  'summary': 'Fixture description',
  'rating': <String, dynamic>{},
  'images': {'large': 'https://images.example/comet/$id.jpg'},
});
