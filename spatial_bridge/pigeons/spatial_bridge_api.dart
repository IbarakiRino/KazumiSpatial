import 'package:pigeon/pigeon.dart';

@ConfigurePigeon(
  PigeonOptions(
    dartOut: 'lib/src/spatial_bridge_api.g.dart',
    dartPackageName: 'spatial_bridge',
    kotlinOut: 'generated/kotlin/com/example/kazumispatial/bridge/SpatialBridgeApi.g.kt',
    kotlinOptions: KotlinOptions(package: 'com.example.kazumispatial.bridge'),
  ),
)
class SpatialBangumiSubject {
  late int id;
  late String title;
  late String localizedTitle;
  late String summary;
  String? coverUrl;
}

class SpatialEpisode {
  late int id;
  late String label;
  late String title;
}

class SpatialRule {
  late String id;
  late String name;
  late bool enabled;
  String? version;
  String? sourceOrigin;
}

class SpatialSourceMatch {
  late String title;
  late String source;
}

class SpatialRuleSearchDiagnostic {
  late String status;
  late int searchableMatches;
  late int diagnosticCount;
  late int elapsedMs;
}

class SpatialRuleEpisode {
  late String road;
  late String title;
  late String url;
  late int roadIndex;
  late int number;
}

class SpatialPlayable {
  late String url;
  late bool isHls;
  String? userAgent;
  String? referer;
}

class SpatialPlaybackSelection {
  late SpatialBangumiSubject subject;
  late String ruleId;
  late String source;
  late SpatialRuleEpisode episode;
}

class SpatialWatchHistory {
  late SpatialPlaybackSelection selection;
  late int positionMs;
  late int updatedAtMs;
}

class SpatialDanmakuCue {
  late int timeMs;
  late int kind;
  late int colorArgb;
  late String text;
}

class SpatialDanmakuAnime {
  late int id;
  late String title;
  late String type;
}

class SpatialDanmakuAnimeResults {
  late List<SpatialDanmakuAnime> animes;
  late bool hasMore;
}

class SpatialDanmakuEpisode {
  late int id;
  late String title;
}

class SpatialPlayerPreferences {
  late bool privateMode;
  late bool resumePlayback;
  late bool autoPlayNext;
}

class SpatialScheduleDay {
  late int weekday;
  late List<SpatialBangumiSubject> subjects;
}

class SpatialCollectionEntry {
  late SpatialBangumiSubject subject;
  late int status;
  late int updatedAtMs;
}

class SpatialWebDavSettings {
  late String url;
  late String username;
  String? password;
  late bool hasSavedPassword;
}

class SpatialWebDavResult {
  late bool success;
  late String code;
}

@HostApi()
abstract class SpatialCoreEvents {
  void coreReady(bool ready, String? errorCode);
}

@FlutterApi()
abstract class SpatialCoreApi {
  @async
  SpatialBangumiSubject getSubject(int subjectId);

  @async
  List<SpatialBangumiSubject> searchSubjects(String query);

  @async
  List<SpatialEpisode> listEpisodes(int subjectId);

  @async
  List<SpatialRule> listRules();

  @async
  List<SpatialRule> importRules(String input);

  @async
  String exportRules();

  @async
  List<SpatialRule> importRuleBackup(String input);

  @async
  String getRuleDefinition(String ruleId);

  @async
  List<SpatialRule> updateRuleDefinition(String ruleId, String input);

  @async
  SpatialRuleSearchDiagnostic testRuleSearch(
    String ruleId,
    String input,
    String query,
  );

  @async
  List<SpatialSourceMatch> searchRule(String ruleId, String query);

  @async
  List<SpatialRuleEpisode> listRuleEpisodes(String ruleId, String source);

  @async
  SpatialPlayable resolveRuleEpisode(String ruleId, String episodeUrl);

  @async
  List<SpatialWatchHistory> listHistory();

  @async
  List<SpatialWatchHistory> removeHistory(String ruleId, int subjectId);

  @async
  int savedPosition(SpatialPlaybackSelection selection);

  @async
  void saveProgress(
    SpatialPlaybackSelection selection,
    int positionMs,
    int durationMs,
  );

  @async
  List<SpatialDanmakuEpisode> suggestDanmakuEpisodes(int subjectId);

  @async
  SpatialDanmakuAnimeResults searchDanmakuAnime(String query);

  @async
  List<SpatialDanmakuEpisode> listDanmakuEpisodes(int animeId);

  @async
  List<SpatialDanmakuCue> loadDanmaku(int episodeId);

  @async
  SpatialPlayerPreferences getPlayerPreferences();

  @async
  SpatialPlayerPreferences setPlayerPreference(String key, bool enabled);

  @async
  List<SpatialRule> setRuleEnabled(String ruleId, bool enabled);

  @async
  List<SpatialRule> setRulesEnabled(List<String> ruleIds, bool enabled);

  @async
  List<SpatialRule> removeRule(String ruleId);

  @async
  List<SpatialBangumiSubject> getDiscoverSubjects(int offset);

  @async
  List<SpatialScheduleDay> getWeeklySchedule();

  @async
  List<SpatialCollectionEntry> listCollections();

  @async
  int getCollectionStatus(int subjectId);

  @async
  int setCollectionStatus(SpatialBangumiSubject subject, int status);

  @async
  SpatialWebDavSettings getWebDavSettings();

  @async
  SpatialWebDavSettings saveWebDavSettings(SpatialWebDavSettings settings);

  @async
  SpatialWebDavResult testWebDavConnection(SpatialWebDavSettings settings);

  @async
  SpatialWebDavResult syncWebDavHistory();
}
