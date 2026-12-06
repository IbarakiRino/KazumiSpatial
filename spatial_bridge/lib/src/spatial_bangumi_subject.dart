import 'package:kazumi/modules/bangumi/bangumi_item.dart';

import 'spatial_bridge_api.g.dart';

SpatialBangumiSubject spatialSubjectFromBangumi(BangumiItem subject) =>
    SpatialBangumiSubject(
      id: subject.id,
      title: subject.name,
      localizedTitle: subject.nameCn,
      summary: subject.summary,
      coverUrl: subject.images['large'],
    );

BangumiItem bangumiSubjectFromSpatial(SpatialBangumiSubject subject) =>
    BangumiItem.fromJson({
      'id': subject.id,
      'name': subject.title,
      'name_cn': subject.localizedTitle,
      'summary': subject.summary,
      'rating': <String, dynamic>{},
      'images': {'large': ?subject.coverUrl},
    });
