import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:kazumi/modules/bangumi/bangumi_item.dart';
import 'package:spatial_bridge/src/bangumi_metadata_bridge.dart';
import 'package:spatial_bridge/src/spatial_bridge_api.g.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('passes the subject ID upstream and encodes its metadata', () async {
    final bridge = BangumiMetadataBridge(
      loadSubject: (subjectId) async {
        expect(subjectId, 42);
        return BangumiItem.fromJson({
          'id': 42,
          'name': 'Comet',
          'name_cn': '彗星',
          'summary': 'Fixture description',
          'rating': <String, dynamic>{},
          'images': {'large': 'https://images.example/comet.jpg'},
        });
      },
    );

    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    SpatialCoreApi.setUp(bridge, binaryMessenger: messenger);
    addTearDown(() => SpatialCoreApi.setUp(null, binaryMessenger: messenger));

    const codec = SpatialCoreApi.pigeonChannelCodec;
    final reply = await messenger.handlePlatformMessage(
      'dev.flutter.pigeon.spatial_bridge.SpatialCoreApi.getSubject',
      codec.encodeMessage(<Object?>[42]),
      null,
    );
    final envelope = codec.decodeMessage(reply) as List<Object?>;
    final subject = envelope.single as SpatialBangumiSubject;
    expect(subject.id, 42);
    expect(subject.title, 'Comet');
    expect(subject.localizedTitle, '彗星');
    expect(subject.summary, 'Fixture description');
    expect(subject.coverUrl, 'https://images.example/comet.jpg');
  });

  test('rejects an invalid ID before requesting metadata', () async {
    final bridge = BangumiMetadataBridge(
      loadSubject: (_) async => fail('Invalid IDs must not be sent upstream'),
    );

    await expectLater(
      bridge.getSubject(0),
      throwsA(
        isA<PlatformException>().having(
          (error) => error.code,
          'code',
          'invalid_subject_id',
        ),
      ),
    );
  });

  test('reports an unavailable subject when upstream returns null', () async {
    final bridge = BangumiMetadataBridge(loadSubject: (_) async => null);

    await expectLater(
      bridge.getSubject(42),
      throwsA(
        isA<PlatformException>().having(
          (error) => error.code,
          'code',
          'subject_unavailable',
        ),
      ),
    );
  });
}
