import 'package:flutter/services.dart';
import 'package:kazumi/modules/history/history_module.dart';
import 'package:kazumi/plugins/plugins.dart';
import 'package:kazumi/repositories/history_repository.dart';
import 'package:kazumi/services/storage/storage.dart';
import 'package:kazumi/utils/async_serial_queue.dart';

import 'spatial_bangumi_subject.dart';
import 'spatial_bridge_api.g.dart';
import 'spatial_rule_bridge.dart';

class SpatialHistoryBridge {
  SpatialHistoryBridge(
    this._rules,
    this._progressSyncAppender,
    this._deleteSyncAppender,
  );

  static const _historyLimit = 100;
  static const _maxMilliseconds = 0x7fffffffffffffff ~/ 1000;

  final SpatialRuleBridge _rules;
  final HistoryProgressSyncAppender _progressSyncAppender;
  final HistoryDeleteSyncAppender _deleteSyncAppender;
  final _mutations = AsyncSerialQueue();
  late final _history = HistoryRepository(
    progressSyncAppender: _progressSyncAppender,
    deleteSyncAppender: _deleteSyncAppender,
  );

  Future<List<SpatialWatchHistory>> listHistory() async {
    final result = <SpatialWatchHistory>[];
    final seen = <(String, int)>{};
    for (final history in _history.getAllHistories()) {
      final number = history.lastWatchEpisode;
      final progress = history.progresses[number];
      if (history.entryKind != HistoryEntryKind.online ||
          history.bangumiItem.id <= 0 ||
          number <= 0 ||
          progress == null ||
          progress.road < 0) {
        continue;
      }

      final ruleId = pluginNameKey(history.adapterName);
      final subject = spatialSubjectFromBangumi(history.bangumiItem);
      final key = (ruleId, subject.id);
      if (seen.contains(key)) continue;

      final source = history.lastSrc.trim();
      final pageUrl = history.episodePageUrl.trim();
      if (ruleId.trim().isEmpty ||
          source.isEmpty ||
          source.length > SpatialRuleBridge.maxSourceLength ||
          pageUrl.isEmpty ||
          pageUrl.length > SpatialRuleBridge.maxSourceLength) {
        continue;
      }

      final roadIndex = progress.road;
      final positionMs = _nonNegativePosition(progress);
      final updatedAtMs = history.lastWatchTime.millisecondsSinceEpoch;
      final title = history.lastWatchEpisodeName.trim();

      seen.add(key);
      result.add(
        SpatialWatchHistory(
          selection: SpatialPlaybackSelection(
            subject: subject,
            ruleId: ruleId,
            source: source,
            episode: SpatialRuleEpisode(
              road: '播放线路${roadIndex + 1}',
              title: title.isEmpty ? '$number' : title,
              url: pageUrl,
              roadIndex: roadIndex,
              number: number,
            ),
          ),
          positionMs: positionMs,
          updatedAtMs: updatedAtMs,
        ),
      );
      if (result.length == _historyLimit) break;
    }
    return result;
  }

  Future<List<SpatialWatchHistory>> removeHistory(
    String ruleId,
    int subjectId,
  ) => _mutations.run(() async {
    if (ruleId.trim().isEmpty || subjectId <= 0) {
      throw PlatformException(
        code: 'invalid_history_selection',
        message: 'Select a valid watch history entry.',
      );
    }

    final key = pluginNameKey(ruleId);
    for (final history in _history.getAllHistories()) {
      if (history.entryKind != HistoryEntryKind.online ||
          history.bangumiItem.id != subjectId ||
          pluginNameKey(history.adapterName) != key) {
        continue;
      }
      // The visible row groups old capitalization variants of one online rule.
      await _history.deleteHistory(history);
      if (_history.getHistory(history.adapterName, history.bangumiItem) !=
          null) {
        throw PlatformException(
          code: 'history_remove_failed',
          message: 'Kazumi could not remove the watch history entry.',
        );
      }
    }
    return listHistory();
  });

  Future<int> savedPosition(SpatialPlaybackSelection selection) async {
    if (!GStorage.getSetting(SettingsKeys.playResume)) return 0;
    final route = await _validRoute(selection);
    if (route == null) return 0;

    final subject = bangumiSubjectFromSpatial(selection.subject);
    final history = _history.getHistory(route.pluginName, subject);
    if (history != null) {
      return _matchingPosition(history, selection, route);
    }

    // Kazumi keys its histories by the original rule name, which can change case.
    final key = pluginNameKey(route.pluginName);
    for (final record in _history.getAllHistories()) {
      if (record.bangumiItem.id == subject.id &&
          pluginNameKey(record.adapterName) == key &&
          record.entryKind == HistoryEntryKind.online) {
        return _matchingPosition(record, selection, route);
      }
    }
    return 0;
  }

  Future<void> saveProgress(
    SpatialPlaybackSelection selection,
    int positionMs,
    int durationMs,
  ) => _mutations.run(() async {
    if (_history.getPrivateMode()) return;
    if (positionMs < 0 ||
        positionMs > _maxMilliseconds ||
        durationMs < 0 ||
        durationMs > _maxMilliseconds) {
      throw PlatformException(
        code: 'invalid_playback_progress',
        message: 'Enter a valid playback position and duration.',
      );
    }

    final route = await _validRoute(selection);
    if (route == null) {
      throw PlatformException(
        code: 'invalid_playback_selection',
        message: 'The playback selection is missing a valid rule or episode.',
      );
    }

    final episode = selection.episode;
    await _history.updateHistory(
      identity: PlaybackHistoryIdentity.online(
        bangumiItem: bangumiSubjectFromSpatial(selection.subject),
        pluginName: route.pluginName,
        episodeNumber: episode.number,
        episodeTitle: episode.title,
        road: episode.roadIndex,
        onlineBangumiSrc: route.source,
        episodePageUrl: route.pageUrl,
      ),
      progress: Duration(milliseconds: positionMs),
      duration: Duration(milliseconds: durationMs),
    );
  });

  Future<SpatialRuleRoute?> _validRoute(
    SpatialPlaybackSelection selection,
  ) async {
    if (selection.subject.id <= 0 ||
        selection.episode.number <= 0 ||
        selection.episode.roadIndex < 0) {
      return null;
    }
    return _rules.playbackRoute(
      selection.ruleId,
      selection.source,
      selection.episode.url,
    );
  }

  static int _matchingPosition(
    History history,
    SpatialPlaybackSelection selection,
    SpatialRuleRoute route,
  ) {
    final episode = selection.episode;
    if (history.lastWatchEpisode != episode.number ||
        history.lastSrc != route.source ||
        history.episodePageUrl != route.pageUrl) {
      return 0;
    }
    final progress = history.progresses[episode.number];
    return progress != null && progress.road == episode.roadIndex
        ? _nonNegativePosition(progress)
        : 0;
  }

  static int _nonNegativePosition(Progress progress) =>
      progress.progress.isNegative ? 0 : progress.progress.inMilliseconds;
}
