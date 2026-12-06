import 'package:flutter/services.dart';
import 'package:kazumi/modules/bangumi/bangumi_item.dart';
import 'package:kazumi/request/apis/bangumi_api.dart';
import 'package:kazumi/services/network/bangumi_acceleration.dart';

import 'spatial_bangumi_subject.dart';
import 'spatial_bridge_api.g.dart';

class SpatialDiscoveryBridge {
  SpatialDiscoveryBridge({
    Future<List<BangumiItem>> Function({
      required int limit,
      required int offset,
    })?
    loadTrends,
    Future<List<BangumiItem>> Function({
      required int limit,
      required int offset,
    })?
    loadMirrorPopular,
    Future<List<List<BangumiItem>>> Function()? loadCalendar,
  }) : _loadTrends = loadTrends ?? BangumiApi.getBangumiTrendsList,
       _loadMirrorPopular =
           loadMirrorPopular ?? BangumiApi.getBangumiMirrorPopularSubjects,
       _loadCalendar = loadCalendar ?? BangumiApi.getCalendar;

  static const _pageSize = 24;
  static const _maximumOffset = 0x7fffffff;
  static const _weekLength = 7;

  final Future<List<BangumiItem>> Function({
    required int limit,
    required int offset,
  })
  _loadTrends;
  final Future<List<BangumiItem>> Function({
    required int limit,
    required int offset,
  })
  _loadMirrorPopular;
  final Future<List<List<BangumiItem>>> Function() _loadCalendar;

  Future<List<SpatialBangumiSubject>> getDiscoverSubjects(int offset) async {
    if (offset < 0 || offset > _maximumOffset || offset % _pageSize != 0) {
      throw PlatformException(
        code: 'invalid_discover_offset',
        message: 'Discover offsets must advance by 24 subjects.',
      );
    }

    final load = BangumiAcceleration.current == BangumiAcceleration.mirror
        ? _loadMirrorPopular
        : _loadTrends;
    try {
      final subjects = await load(limit: _pageSize, offset: offset);
      return _distinctSubjects(subjects).take(_pageSize).toList();
    } catch (_) {
      throw PlatformException(
        code: 'discovery_unavailable',
        message: 'Kazumi could not load the Discover page.',
      );
    }
  }

  Future<List<SpatialScheduleDay>> getWeeklySchedule() async {
    final List<List<BangumiItem>> week;
    try {
      week = await _loadCalendar();
    } catch (_) {
      throw _scheduleUnavailable();
    }
    if (week.length != _weekLength) throw _scheduleUnavailable();

    return [
      for (final (index, subjects) in week.indexed)
        SpatialScheduleDay(
          weekday: index + 1,
          subjects: _distinctSubjects(subjects).toList(),
        ),
    ];
  }

  static Iterable<SpatialBangumiSubject> _distinctSubjects(
    List<BangumiItem> subjects,
  ) sync* {
    final seen = <int>{};
    for (final subject in subjects) {
      if (subject.id > 0 && seen.add(subject.id)) {
        yield spatialSubjectFromBangumi(subject);
      }
    }
  }

  static PlatformException _scheduleUnavailable() => PlatformException(
    code: 'schedule_unavailable',
    message: 'Kazumi could not load the full weekly schedule.',
  );
}
