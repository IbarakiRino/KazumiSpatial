import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hive_ce/hive.dart';
import 'package:kazumi/services/network/bangumi_acceleration.dart';
import 'package:kazumi/services/storage/storage.dart';
import 'package:path_provider/path_provider.dart';
import 'package:spatial_bridge/main.dart' as headless;
import 'package:spatial_bridge/src/spatial_bridge_api.g.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test(
    'an unsigned fresh install selects direct Bangumi before readiness',
    () async {
      final support = await Directory.systemTemp.createTemp(
        'kazumi_bangumi_route_',
      );
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      addTearDown(() async {
        SpatialCoreApi.setUp(null, binaryMessenger: messenger);
        await Hive.close();
        await support.delete(recursive: true);
      });

      messenger.setMockMethodCallHandler(
        const MethodChannel('plugins.flutter.io/path_provider'),
        (method) async {
          expect(method.method, 'getApplicationSupportDirectory');
          return support.path;
        },
      );
      final readiness = <Object?>[];
      messenger.setMockDecodedMessageHandler<Object?>(
        const BasicMessageChannel<Object?>(
          'dev.flutter.pigeon.spatial_bridge.SpatialCoreEvents.coreReady',
          SpatialCoreEvents.pigeonChannelCodec,
        ),
        (message) async {
          readiness.add(message);
          expect(BangumiAcceleration.current, BangumiAcceleration.direct);
          return <Object?>[null];
        },
      );

      expect((await getApplicationSupportDirectory()).path, support.path);
      await headless.main();

      expect(readiness, [
        [true, null],
      ]);
      expect(GStorage.getSetting(SettingsKeys.bangumiAcceleration), 'direct');
    },
  );
}
