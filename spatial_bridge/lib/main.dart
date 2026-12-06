import 'package:flutter/widgets.dart';
import 'package:hive_ce/hive.dart';
import 'package:kazumi/services/network/bangumi_acceleration.dart';
import 'package:kazumi/services/storage/storage.dart';
import 'package:kazumi/services/platform/webview_feature_service.dart';
import 'package:kazumi/services/video_source/webview_video_source_service.dart';
import 'package:kazumi/utils/bangumi_mirror_credentials.dart';
import 'package:logger/logger.dart';
import 'package:path_provider/path_provider.dart';

import 'src/bangumi_metadata_bridge.dart';
import 'src/spatial_bridge_api.g.dart';

@pragma('vm:entry-point')
Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  // The upstream HTTP logger records full URLs, which can contain credentials.
  Logger.level = Level.off;

  final events = SpatialCoreEvents();
  try {
    final support = await getApplicationSupportDirectory();
    Hive.init('${support.path}/hive');
    await GStorage.init();
    await _configureBangumiDefault();
  } catch (error, stackTrace) {
    debugPrintStack(
      label: 'Kazumi core storage initialization failed: $error',
      stackTrace: stackTrace,
    );
    await events.coreReady(false, 'storage_init_failed');
    return;
  }

  try {
    await WebViewFeatureService.initialize();
  } catch (_) {
    // The upstream controller falls back to its compatibility parser.
  }
  SpatialCoreApi.setUp(
    BangumiMetadataBridge(
      createMediaResolver: () =>
          WebViewVideoSourceService(restrictAndroidWebView: true),
    ),
  );
  await events.coreReady(true, null);
}

Future<void> _configureBangumiDefault() async {
  final hasMirrorCredentials =
      bangumiMirrorCredentials['id']?.trim().isNotEmpty == true &&
      bangumiMirrorCredentials['value']?.trim().isNotEmpty == true;
  if (hasMirrorCredentials ||
      GStorage.getSetting(SettingsKeys.bangumiAcceleration).isNotEmpty) {
    return;
  }

  // Read the legacy choice with a nullable default so an unset key stays null.
  final legacyProxy = SettingsKeys.enableBangumiProxy;
  final legacyChoice = GStorage.getSetting(
    SettingKey<bool?>(legacyProxy.name, null, group: legacyProxy.group),
  );
  if (legacyChoice == null) {
    await GStorage.putSetting(
      SettingsKeys.bangumiAcceleration,
      BangumiAcceleration.direct.name,
    );
  }
}
