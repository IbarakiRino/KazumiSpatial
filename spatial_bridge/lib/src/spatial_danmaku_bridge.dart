import 'package:flutter/services.dart';
import 'package:kazumi/modules/danmaku/danmaku_episode_response.dart';
import 'package:kazumi/modules/danmaku/danmaku_module.dart';
import 'package:kazumi/modules/danmaku/danmaku_search_response.dart';
import 'package:kazumi/request/apis/danmaku_api.dart';
import 'package:kazumi/services/storage/storage.dart';
import 'package:kazumi/utils/dandan_credentials.dart';
import 'package:kazumi/utils/danmaku.dart';

import 'spatial_bridge_api.g.dart';

class SpatialDanmakuBridge {
  SpatialDanmakuBridge({
    Future<int> Function(int subjectId)? lookupDanDanSubject,
    Future<DanmakuSearchResponse> Function(String query)? searchAnime,
    Future<DanmakuEpisodeResponse> Function(int animeId)? loadEpisodes,
    Future<List<DanmakuEntry>> Function(int episodeId)? loadComments,
    bool Function()? isConfigured,
  }) : _lookupDanDanSubject =
           lookupDanDanSubject ?? DanmakuApi.getDanDanBangumiIDByBgmBangumiID,
       _searchAnime = searchAnime ?? DanmakuApi.searchAnimes,
       _loadEpisodes =
           loadEpisodes ?? DanmakuApi.getDanDanEpisodesByDanDanBangumiID,
       _loadComments = loadComments ?? DanmakuApi.getDanDanmakuByEpisodeID,
       _isConfigured = isConfigured ?? _hasCredentials;

  static const _cueLimit = 5000;
  static const _textLimit = 512;
  static const _maxTimeSeconds = 24 * 60 * 60;
  static const _kinds = {1, 4, 5};

  final Future<int> Function(int subjectId) _lookupDanDanSubject;
  final Future<DanmakuSearchResponse> Function(String query) _searchAnime;
  final Future<DanmakuEpisodeResponse> Function(int animeId) _loadEpisodes;
  final Future<List<DanmakuEntry>> Function(int episodeId) _loadComments;
  final bool Function() _isConfigured;

  Future<List<SpatialDanmakuEpisode>> suggestDanmakuEpisodes(
    int subjectId,
  ) async {
    _validateId(subjectId);
    return _withProvider(() async {
      final animeId = await _lookupDanDanSubject(subjectId);
      return animeId > 0 ? _episodeChoices(animeId) : [];
    });
  }

  Future<SpatialDanmakuAnimeResults> searchDanmakuAnime(String query) async {
    final keyword = query.trim();
    if (keyword.isEmpty) {
      throw PlatformException(
        code: 'invalid_danmaku_query',
        message: 'Enter a title to search DanDanPlay.',
      );
    }
    return _withProvider(() async {
      final response = await _searchAnime(keyword);
      final seen = <int>{};
      return SpatialDanmakuAnimeResults(
        animes: [
          for (final anime in response.animes)
            if (anime.animeId > 0 &&
                anime.animeTitle.trim().isNotEmpty &&
                seen.add(anime.animeId))
              SpatialDanmakuAnime(
                id: anime.animeId,
                title: anime.animeTitle.trim(),
                type: anime.typeDescription.trim(),
              ),
        ],
        hasMore: response.hasMore,
      );
    });
  }

  Future<List<SpatialDanmakuEpisode>> listDanmakuEpisodes(int animeId) async {
    _validateId(animeId);
    return _withProvider(() => _episodeChoices(animeId));
  }

  Future<List<SpatialDanmakuCue>> loadDanmaku(int episodeId) async {
    _validateId(episodeId);
    return _withProvider(() async {
      final comments = await _loadComments(episodeId);
      final valid = comments.where(_validEntry).toList();
      final ordered = GStorage.getSetting(SettingsKeys.danmakuDeduplication)
          ? mergeDuplicateDanmakus(valid, timeWindowSeconds: 5)
          : valid;
      ordered.sort((left, right) => left.time.compareTo(right.time));
      return ordered
          .where(_validEntry)
          .take(_cueLimit)
          .map(
            (entry) => SpatialDanmakuCue(
              timeMs: (entry.time * 1000).round(),
              kind: entry.type,
              colorArgb: entry.color.toARGB32(),
              text: entry.message.trim(),
            ),
          )
          .toList();
    });
  }

  Future<List<SpatialDanmakuEpisode>> _episodeChoices(int animeId) async {
    final response = await _loadEpisodes(animeId);
    if (!response.success || response.bangumiId != animeId) {
      throw StateError('DanDanPlay did not return episodes for this title.');
    }
    final seen = <int>{};
    return [
      for (final episode in response.episodes)
        if (episode.episodeId > 0 &&
            episode.episodeTitle.trim().isNotEmpty &&
            seen.add(episode.episodeId))
          SpatialDanmakuEpisode(
            id: episode.episodeId,
            title: episode.episodeTitle.trim(),
          ),
    ];
  }

  Future<T> _withProvider<T>(Future<T> Function() request) async {
    if (!_isConfigured()) {
      throw PlatformException(
        code: 'danmaku_not_configured',
        message: 'DanDanPlay credentials are not configured for this build.',
      );
    }

    try {
      return await request();
    } catch (_) {
      throw _unavailable();
    }
  }

  static void _validateId(int id) {
    if (id <= 0) {
      throw PlatformException(
        code: 'invalid_danmaku_id',
        message: 'A DanDanPlay lookup requires a positive identifier.',
      );
    }
  }

  static PlatformException _unavailable() => PlatformException(
    code: 'danmaku_unavailable',
    message: 'Kazumi could not complete the DanDanPlay request.',
  );

  static bool _hasCredentials() =>
      dandanCredentials['id']?.trim().isNotEmpty == true &&
      dandanCredentials['value']?.trim().isNotEmpty == true;

  static bool _validEntry(DanmakuEntry entry) =>
      entry.time.isFinite &&
      entry.time >= 0 &&
      entry.time <= _maxTimeSeconds &&
      _kinds.contains(entry.type) &&
      entry.message.length <= _textLimit &&
      entry.message.trim().isNotEmpty;
}
