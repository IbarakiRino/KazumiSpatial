import 'package:flutter/services.dart';
import 'package:kazumi/modules/bangumi/bangumi_item.dart';
import 'package:kazumi/modules/bangumi/episode_item.dart';
import 'package:kazumi/request/apis/bangumi_api.dart';
import 'package:kazumi/services/storage/storage.dart';
import 'package:kazumi/services/video_source/video_source_service.dart';
import 'package:kazumi/utils/async_serial_queue.dart';

import 'spatial_bangumi_subject.dart';
import 'spatial_bridge_api.g.dart';
import 'spatial_collection_bridge.dart';
import 'spatial_danmaku_bridge.dart';
import 'spatial_discovery_bridge.dart';
import 'spatial_history_bridge.dart';
import 'spatial_rule_bridge.dart';
import 'spatial_webdav_bridge.dart';

class BangumiMetadataBridge extends SpatialCoreApi {
  BangumiMetadataBridge({
    Future<BangumiItem?> Function(int subjectId)? loadSubject,
    Future<BangumiSearchPage?> Function(String query, {required int limit})?
    searchCatalog,
    Future<List<EpisodeInfo>> Function(int subjectId)? loadEpisodes,
    SpatialDanmakuBridge? danmaku,
    SpatialDiscoveryBridge? discovery,
    SpatialWebDavBridge? webDav,
    IVideoSourceService Function()? createMediaResolver,
  }) : _loadSubject = loadSubject ?? BangumiApi.getBangumiInfoByID,
       _searchCatalog = searchCatalog ?? BangumiApi.bangumiSearch,
       _loadEpisodes = loadEpisodes ?? BangumiApi.getBangumiEpisodesByID,
       _danmaku = danmaku ?? SpatialDanmakuBridge(),
       _discovery = discovery ?? SpatialDiscoveryBridge(),
       _webDav = webDav ?? const SpatialWebDavBridge(),
       _rules = SpatialRuleBridge(createMediaResolver: createMediaResolver);

  static const _searchLimit = 20;
  static const _episodeLimit = 500;

  final Future<BangumiItem?> Function(int subjectId) _loadSubject;
  final Future<BangumiSearchPage?> Function(String query, {required int limit})
  _searchCatalog;
  final Future<List<EpisodeInfo>> Function(int subjectId) _loadEpisodes;
  final SpatialDanmakuBridge _danmaku;
  final SpatialDiscoveryBridge _discovery;
  final _collections = SpatialCollectionBridge();
  final SpatialWebDavBridge _webDav;
  final SpatialRuleBridge _rules;
  final _preferenceOperations = AsyncSerialQueue();
  late final _history = SpatialHistoryBridge(
    _rules,
    _webDav.appendLocalHistoryProgress,
    _webDav.appendLocalHistoryRemoval,
  );

  @override
  Future<SpatialBangumiSubject> getSubject(int subjectId) async {
    _validateSubjectId(subjectId);

    final subject = await _loadSubject(subjectId);
    if (subject == null) {
      throw PlatformException(
        code: 'subject_unavailable',
        message: 'Kazumi could not load the Bangumi subject.',
      );
    }

    return spatialSubjectFromBangumi(subject);
  }

  @override
  Future<List<SpatialBangumiSubject>> searchSubjects(String query) async {
    final keyword = query.trim();
    if (keyword.isEmpty) {
      throw PlatformException(
        code: 'invalid_search_query',
        message: 'Enter a Bangumi search term.',
      );
    }

    final page = await _searchCatalog(keyword, limit: _searchLimit);
    if (page == null) {
      throw PlatformException(
        code: 'search_unavailable',
        message: 'Kazumi could not search Bangumi.',
      );
    }

    return page.items
        .take(_searchLimit)
        .map(spatialSubjectFromBangumi)
        .toList();
  }

  @override
  Future<List<SpatialEpisode>> listEpisodes(int subjectId) async {
    _validateSubjectId(subjectId);
    try {
      final episodes = await _loadEpisodes(subjectId);
      return episodes.indexed
          .where((entry) => entry.$2.id > 0)
          .take(_episodeLimit)
          .map(
            (entry) => SpatialEpisode(
              id: entry.$2.id,
              label: entry.$2.badgeLabel(entry.$1 + 1),
              title: entry.$2.displayTitle(entry.$1 + 1),
            ),
          )
          .toList();
    } catch (_) {
      throw PlatformException(
        code: 'episodes_unavailable',
        message: 'Kazumi could not load the Bangumi episodes.',
      );
    }
  }

  @override
  Future<List<SpatialRule>> listRules() => _rules.listRules();

  @override
  Future<List<SpatialRule>> importRules(String input) =>
      _rules.importRules(input);

  @override
  Future<String> exportRules() => _rules.exportRules();

  @override
  Future<List<SpatialRule>> importRuleBackup(String input) =>
      _rules.importRuleBackup(input);

  @override
  Future<String> getRuleDefinition(String ruleId) =>
      _rules.getRuleDefinition(ruleId);

  @override
  Future<List<SpatialRule>> updateRuleDefinition(String ruleId, String input) =>
      _rules.updateRuleDefinition(ruleId, input);

  @override
  Future<SpatialRuleSearchDiagnostic> testRuleSearch(
    String ruleId,
    String input,
    String query,
  ) => _rules.testRuleSearch(ruleId, input, query);

  @override
  Future<List<SpatialRule>> setRuleEnabled(String ruleId, bool enabled) =>
      _rules.setRuleEnabled(ruleId, enabled);

  @override
  Future<List<SpatialRule>> setRulesEnabled(
    List<String> ruleIds,
    bool enabled,
  ) => _rules.setRulesEnabled(ruleIds, enabled);

  @override
  Future<List<SpatialRule>> removeRule(String ruleId) =>
      _rules.removeRule(ruleId);

  @override
  Future<List<SpatialSourceMatch>> searchRule(String ruleId, String query) =>
      _rules.searchRule(ruleId, query);

  @override
  Future<List<SpatialRuleEpisode>> listRuleEpisodes(
    String ruleId,
    String source,
  ) => _rules.listRuleEpisodes(ruleId, source);

  @override
  Future<SpatialPlayable> resolveRuleEpisode(
    String ruleId,
    String episodeUrl,
  ) => _rules.resolveRuleEpisode(ruleId, episodeUrl);

  @override
  Future<List<SpatialWatchHistory>> listHistory() => _history.listHistory();

  @override
  Future<List<SpatialWatchHistory>> removeHistory(
    String ruleId,
    int subjectId,
  ) => _history.removeHistory(ruleId, subjectId);

  @override
  Future<int> savedPosition(SpatialPlaybackSelection selection) =>
      _history.savedPosition(selection);

  @override
  Future<void> saveProgress(
    SpatialPlaybackSelection selection,
    int positionMs,
    int durationMs,
  ) => _history.saveProgress(selection, positionMs, durationMs);

  @override
  Future<List<SpatialDanmakuEpisode>> suggestDanmakuEpisodes(int subjectId) =>
      _danmaku.suggestDanmakuEpisodes(subjectId);

  @override
  Future<SpatialDanmakuAnimeResults> searchDanmakuAnime(String query) =>
      _danmaku.searchDanmakuAnime(query);

  @override
  Future<List<SpatialDanmakuEpisode>> listDanmakuEpisodes(int animeId) =>
      _danmaku.listDanmakuEpisodes(animeId);

  @override
  Future<List<SpatialDanmakuCue>> loadDanmaku(int episodeId) =>
      _danmaku.loadDanmaku(episodeId);

  @override
  Future<SpatialPlayerPreferences> getPlayerPreferences() =>
      _preferenceOperations.run(() async => _readPlayerPreferences());

  @override
  Future<SpatialPlayerPreferences> setPlayerPreference(
    String key,
    bool enabled,
  ) => _preferenceOperations.run(() async {
    final setting = switch (key) {
      'privateMode' => SettingsKeys.privateMode,
      'resumePlayback' => SettingsKeys.playResume,
      'autoPlayNext' => SettingsKeys.autoPlayNext,
      _ => throw PlatformException(
        code: 'invalid_player_preference',
        message: 'The selected player preference is not supported.',
      ),
    };
    try {
      await GStorage.putSetting(setting, enabled);
    } catch (_) {
      throw PlatformException(
        code: 'player_preferences_unavailable',
        message: 'Kazumi could not save the player preference.',
      );
    }
    return _readPlayerPreferences();
  });

  static SpatialPlayerPreferences _readPlayerPreferences() =>
      SpatialPlayerPreferences(
        privateMode: GStorage.getSetting(SettingsKeys.privateMode),
        resumePlayback: GStorage.getSetting(SettingsKeys.playResume),
        autoPlayNext: GStorage.getSetting(SettingsKeys.autoPlayNext),
      );

  @override
  Future<List<SpatialBangumiSubject>> getDiscoverSubjects(int offset) =>
      _discovery.getDiscoverSubjects(offset);

  @override
  Future<List<SpatialScheduleDay>> getWeeklySchedule() =>
      _discovery.getWeeklySchedule();

  @override
  Future<List<SpatialCollectionEntry>> listCollections() =>
      _collections.listCollections();

  @override
  Future<int> getCollectionStatus(int subjectId) async {
    _validateSubjectId(subjectId);
    return _collections.getCollectionStatus(subjectId);
  }

  @override
  Future<int> setCollectionStatus(
    SpatialBangumiSubject subject,
    int status,
  ) async {
    _validateSubjectId(subject.id);
    return _collections.setCollectionStatus(subject, status);
  }

  @override
  Future<SpatialWebDavSettings> getWebDavSettings() =>
      _webDav.getWebDavSettings();

  @override
  Future<SpatialWebDavSettings> saveWebDavSettings(
    SpatialWebDavSettings settings,
  ) => _webDav.saveWebDavSettings(settings);

  @override
  Future<SpatialWebDavResult> testWebDavConnection(
    SpatialWebDavSettings settings,
  ) => _webDav.testWebDavConnection(settings);

  @override
  Future<SpatialWebDavResult> syncWebDavHistory() =>
      _webDav.syncWebDavHistory();

  static void _validateSubjectId(int subjectId) {
    if (subjectId <= 0) {
      throw PlatformException(
        code: 'invalid_subject_id',
        message: 'A Bangumi subject ID must be positive.',
      );
    }
  }
}
