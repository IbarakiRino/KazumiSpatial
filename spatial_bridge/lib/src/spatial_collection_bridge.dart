import 'package:flutter/services.dart';
import 'package:kazumi/modules/collect/collect_type.dart';
import 'package:kazumi/repositories/collect_crud_repository.dart';
import 'package:kazumi/services/storage/storage.dart';
import 'package:kazumi/utils/async_serial_queue.dart';

import 'spatial_bangumi_subject.dart';
import 'spatial_bridge_api.g.dart';

class SpatialCollectionBridge {
  late final _repository = CollectCrudRepository();
  final _operations = AsyncSerialQueue();

  Future<List<SpatialCollectionEntry>> listCollections() =>
      _operations.run(() async {
        final entries = _repository
            .getAllCollectibles()
            .where(
              (entry) =>
                  entry.bangumiItem.id > 0 &&
                  CollectType.fromValue(entry.type).isCollected,
            )
            .toList();
        entries.sort((left, right) {
          final byTime = right.time.compareTo(left.time);
          return byTime == 0
              ? left.bangumiItem.id.compareTo(right.bangumiItem.id)
              : byTime;
        });
        return [
          for (final entry in entries)
            SpatialCollectionEntry(
              subject: spatialSubjectFromBangumi(entry.bangumiItem),
              status: entry.type,
              updatedAtMs: entry.time.millisecondsSinceEpoch,
            ),
        ];
      });

  Future<int> getCollectionStatus(int subjectId) => _operations.run(() async {
    return CollectType.fromValue(_repository.getCollectType(subjectId)).value;
  });

  Future<int> setCollectionStatus(
    SpatialBangumiSubject subject,
    int status,
  ) => _operations.run(() async {
    final type = CollectType.fromValue(status);
    if (type.value != status) {
      throw PlatformException(
        code: 'invalid_collection_status',
        message: 'The selected collection status is not supported.',
      );
    }

    final previous = _repository.getCollectible(subject.id);
    if ((previous?.type ?? CollectType.none.value) == status) return status;

    try {
      if (type.isCollected) {
        await _repository.addCollectible(
          previous?.bangumiItem ?? bangumiSubjectFromSpatial(subject),
          status,
        );
      } else {
        await _repository.deleteCollectible(subject.id);
      }
    } catch (_) {
      throw PlatformException(
        code: 'collection_unavailable',
        message: 'Kazumi could not update the local collection.',
      );
    }

    try {
      // The upstream local change log uses action 3 and type 5 for removals.
      await GStorage.appendCollectChange(
        bangumiId: subject.id,
        action: type.isCollected ? (previous == null ? 1 : 2) : 3,
        type: type.isCollected ? status : CollectType.abandoned.value,
      );
    } catch (_) {
      // The local mutation is already persisted. Return the stored result.
    }
    return CollectType.fromValue(_repository.getCollectType(subject.id)).value;
  });
}
