import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:kazumi/plugins/api_rule_config.dart';
import 'package:kazumi/plugins/plugins.dart';
import 'package:kazumi/plugins/plugins_controller.dart';
import 'package:kazumi/request/core/network_exception.dart';
import 'package:kazumi/services/plugin/plugin_import_parser.dart';
import 'package:kazumi/services/plugin/rule_engine_models.dart'
    show RuleCancelToken;
import 'package:kazumi/services/storage/storage.dart';
import 'package:kazumi/services/video_source/video_source_format.dart';
import 'package:kazumi/services/video_source/video_source_service.dart';
import 'package:kazumi/utils/async_serial_queue.dart';
import 'package:kazumi/utils/encoding.dart';
import 'package:path_provider/path_provider.dart';

import 'spatial_bridge_api.g.dart';

typedef SpatialRuleRoute = ({String pluginName, String source, String pageUrl});

class SpatialRuleBridge {
  SpatialRuleBridge({IVideoSourceService Function()? createMediaResolver})
    : _createMediaResolver = createMediaResolver;

  final IVideoSourceService Function()? _createMediaResolver;

  static const _maxRules = 128;
  static const _maxImportLength = 128 * 1024;
  // Normalizing pasted rules adds upstream schema defaults to each record.
  // Keep these UTF-16 code-unit limits in step with the native backup reader.
  static const _maxBackupRecordLength = _maxImportLength + 4 * 1024;
  static const _maxBackupLength = _maxRules * (_maxBackupRecordLength + 1) + 1;
  static const _maxEditInputLength = 4 * _maxBackupRecordLength;
  static const _maxQueryLength = 256;
  static const maxSourceLength = 16 * 1024;
  static const _maxSourceMatches = 50;
  static const _maxRuleEpisodes = 500;
  static const _disabledRulesSetting = 'spatialDisabledRuleIds';
  static const _diagnosticTimeout = Duration(seconds: 12);
  static final _controlCharacters = RegExp(r'[\x00-\x1f\x7f]');
  static final _ruleLinkPrefix = RegExp(r'^[A-Za-z0-9+/_=%\-\s]+');
  static final _whitespace = RegExp(r'\s+');

  final _ruleOperations = AsyncSerialQueue();
  PluginsController? _controller;
  Map<String, Map<String, dynamic>> _ruleDocuments = {};
  bool _searchTestRunning = false;

  Future<List<SpatialRule>> listRules() => _ruleOperations.run(() async {
    return _describeRules(await _loadRules());
  });

  Future<List<SpatialRule>> importRules(String input) async {
    if (input.length > _maxImportLength || input.trim().isEmpty) {
      throw PlatformException(
        code: 'invalid_rule_input',
        message: 'Enter Kazumi rule data within the import size limit.',
      );
    }

    return _importValidatedRules(input);
  }

  Future<List<SpatialRule>> importRuleBackup(String input) async {
    if (input.length > _maxBackupLength) throw _backupTooLarge();
    final count = _backupRecordCount(input);
    if (count > _maxRules) throw _backupTooLarge();
    if (count == 0) return listRules();

    return _importValidatedRules(input, backup: true);
  }

  Future<String> exportRules() => _ruleOperations.run(() async {
    final controller = await _loadRules();
    if (controller.pluginList.length > _maxRules) throw _backupTooLarge();

    final backup = StringBuffer('[');
    for (final (index, rule) in controller.pluginList.indexed) {
      final record = _encodeBackupRecord(
        rule,
        _ruleDocuments[pluginNameKey(rule.name)],
      );
      final reimport = PluginImportParser.parse(record);
      if (reimport.failures.isNotEmpty || reimport.plugins.length != 1) {
        throw _backupIncompatible();
      }
      try {
        _validateRule(reimport.plugins.single);
      } on PlatformException {
        throw _backupIncompatible();
      }
      if (index > 0) backup.write(',');
      backup.write(record);
    }
    backup.write(']');
    if (backup.length > _maxBackupLength) throw _backupTooLarge();
    return backup.toString();
  });

  Future<List<SpatialRule>> _importValidatedRules(
    String input, {
    bool backup = false,
  }) async {
    final parsed = PluginImportParser.parse(input);
    if (parsed.failures.isNotEmpty || parsed.plugins.isEmpty) {
      throw PlatformException(
        code: backup ? 'invalid_rule_backup' : 'invalid_rule_input',
        message: 'One or more entries could not be imported as Kazumi rules.',
      );
    }
    final raw = _readRuleDocuments(input);
    for (final rule in parsed.plugins) {
      _validateRule(rule);
      if (backup) _encodeBackupRecord(rule, raw[pluginNameKey(rule.name)]);
    }

    return _ruleOperations.run(() async {
      final controller = await _loadRules();
      final existingIds = controller.pluginList
          .map((rule) => pluginNameKey(rule.name))
          .toSet();
      _checkRuleCount(
        {
          ...existingIds,
          ...parsed.plugins.map((rule) => pluginNameKey(rule.name)),
        }.length,
      );

      // A removed rule may have a stale flag if the settings write failed.
      // Reimports preserve existing rules' flags and clear flags for absent rules.
      final disabled = _disabledRuleIds();
      final existingDisabled = disabled.intersection(existingIds);
      if (existingDisabled.length != disabled.length) {
        await _saveDisabledRuleIds(existingDisabled);
      }
      try {
        await _writeWithDocuments(
          raw,
          () => controller.updatePlugins(parsed.plugins),
        );
      } catch (_) {
        throw PlatformException(
          code: 'rules_unavailable',
          message: 'Kazumi could not save the imported rules.',
        );
      }
      return _describeRules(controller, disabledIds: existingDisabled);
    });
  }

  static int _backupRecordCount(String input) {
    try {
      final decoded = jsonDecode(input.trim());
      if (decoded is List) return decoded.length;
    } on FormatException {
      // The source text can contain private rule headers. Use a fixed error.
    }
    throw PlatformException(
      code: 'invalid_rule_backup',
      message: 'Choose a JSON array containing Kazumi rules.',
    );
  }

  static Map<String, Map<String, dynamic>> _readRuleDocuments(String input) {
    Iterable<Map<String, dynamic>> entries;
    try {
      final decoded = jsonDecode(input);
      final values = decoded is List ? decoded : [decoded];
      entries = values.map((value) {
        if (value is Map<String, dynamic>) return value;
        return value is String ? _decodeRuleLink(value) : null;
      }).nonNulls;
    } on FormatException {
      entries = findKazumiRuleLinkSegments(input).map((segment) {
        final payload = _ruleLinkPrefix
            .firstMatch(segment.rawPayload)
            ?.group(0)
            ?.trimRight();
        if (payload == null || payload.isEmpty) return null;
        var document = _decodeRuleLink('${segment.scheme}$payload');
        if (document != null) return document;

        // The upstream parser permits descriptions after standalone links.
        for (final gap in _whitespace.allMatches(payload).toList().reversed) {
          document = _decodeRuleLink(
            '${segment.scheme}${payload.substring(0, gap.start)}',
          );
          if (document != null) return document;
        }
        return null;
      }).nonNulls;
    }
    return {
      for (final entry in entries)
        if (entry['name'] is String)
          pluginNameKey(entry['name'] as String): entry,
    };
  }

  static Map<String, dynamic>? _decodeRuleObject(String input) {
    try {
      final object = jsonDecode(input);
      return object is Map<String, dynamic> ? object : null;
    } on FormatException {
      return null;
    }
  }

  static Map<String, dynamic>? _decodeRuleLink(String input) {
    try {
      return _decodeRuleObject(kazumiBase64ToJson(input));
    } on FormatException {
      return null;
    }
  }

  static Map<String, dynamic> _mergeRuleDocument(
    Map<String, dynamic>? raw,
    Map<String, dynamic> canonical,
  ) {
    if (raw == null) return canonical;
    return {
      for (final entry in canonical.entries)
        entry.key:
            entry.value is Map<String, dynamic> &&
                raw[entry.key] is Map<String, dynamic>
            ? _mergeRuleDocument(
                raw[entry.key] as Map<String, dynamic>,
                entry.value as Map<String, dynamic>,
              )
            : entry.value,
      for (final entry in raw.entries)
        if (!canonical.containsKey(entry.key)) entry.key: entry.value,
    };
  }

  Future<void> _writeWithDocuments(
    Map<String, Map<String, dynamic>> updates,
    Future<void> Function() write,
  ) async {
    final previous = _ruleDocuments;
    _ruleDocuments = {...previous, ...updates};
    try {
      await write();
    } catch (_) {
      _ruleDocuments = previous;
      rethrow;
    }
  }

  static String _encodeBackupRecord(
    Plugin rule,
    Map<String, dynamic>? original,
  ) {
    final String record;
    try {
      record = jsonEncode(_mergeRuleDocument(original, rule.toJson()));
    } catch (_) {
      throw _backupIncompatible();
    }
    if (record.length > _maxBackupRecordLength) throw _backupTooLarge();
    return record;
  }

  static PlatformException _backupTooLarge() => PlatformException(
    code: 'rule_backup_too_large',
    message: 'The rule backup exceeds the supported size.',
  );

  static PlatformException _backupIncompatible() => PlatformException(
    code: 'rule_backup_incompatible',
    message: 'An installed rule could not be reimported from this backup.',
  );

  Future<String> getRuleDefinition(String id) => _ruleOperations.run(() async {
    final rule = _findRule(await _loadRules(), id);
    final compact = _encodeBackupRecord(
      rule,
      _ruleDocuments[pluginNameKey(rule.name)],
    );
    final formatted = const JsonEncoder.withIndent('  ')
        .convert(jsonDecode(compact));
    return formatted.length <= _maxEditInputLength ? formatted : compact;
  });

  Future<List<SpatialRule>> updateRuleDefinition(String id, String input) =>
      _ruleOperations.run(() async {
        final controller = await _loadRules();
        final existing = _findRule(controller, id);
        final edit = _parseRuleEdit(existing, input);
        try {
          await _writeWithDocuments({
            pluginNameKey(edit.rule.name): edit.document,
          }, () => controller.updatePlugin(edit.rule));
        } catch (_) {
          throw PlatformException(
            code: 'rules_unavailable',
            message: 'Kazumi could not save the edited rule.',
          );
        }
        return _describeRules(controller);
      });

  Future<SpatialRuleSearchDiagnostic> testRuleSearch(
    String id,
    String input,
    String query,
  ) async {
    final keyword = _searchKeyword(query);
    final edit = await _ruleOperations.run(() async {
      final existing = _findRule(await _loadRules(), id);
      return _parseRuleEdit(existing, input);
    });
    if (_searchTestRunning) {
      throw PlatformException(
        code: 'rule_test_busy',
        message: 'Wait for the current rule test to finish.',
      );
    }

    _searchTestRunning = true;
    final token = RuleCancelToken();
    final stopwatch = Stopwatch()..start();
    SpatialRuleSearchDiagnostic result(
      String status, {
      int matches = 0,
      int diagnostics = 0,
    }) => SpatialRuleSearchDiagnostic(
      status: status,
      searchableMatches: matches,
      diagnosticCount: diagnostics,
      elapsedMs: stopwatch.elapsedMilliseconds,
    );
    try {
      final trace = await edit.rule
          .traceSearch(keyword, cancelToken: token)
          .timeout(
            _diagnosticTimeout,
            onTimeout: () {
              token.cancel();
              throw TimeoutException('Rule search test timed out');
            },
          );
      final matches = trace.response.data
          .where((match) => _canQueryChapters(edit.rule, match.src))
          .length;
      return result(
        matches == 0 ? 'no_results' : 'success',
        matches: matches,
        diagnostics:
            trace.diagnostics.length + trace.response.data.length - matches,
      );
    } on NoResultException {
      return result('no_results');
    } on CaptchaRequiredException {
      return result('rule_verification_required');
    } on TimeoutException {
      return result('rule_request_timeout');
    } on SearchErrorException catch (error) {
      return result(_requestFailure(error.cause, 'rule_search_failed').code);
    } on NetworkException catch (error) {
      return result(_requestFailure(error, 'rule_search_failed').code);
    } catch (_) {
      return result('rule_search_failed');
    } finally {
      _searchTestRunning = false;
    }
  }

  static ({Plugin rule, Map<String, dynamic> document}) _parseRuleEdit(
    Plugin existing,
    String input,
  ) {
    if (input.length > _maxEditInputLength) throw _backupTooLarge();
    final document = _decodeRuleObject(input);
    final parsed = PluginImportParser.parse(input);
    if (document == null ||
        parsed.failures.isNotEmpty ||
        parsed.plugins.length != 1) {
      throw PlatformException(
        code: 'invalid_rule_definition',
        message: 'Enter one valid Kazumi rule JSON object.',
      );
    }
    final updated = parsed.plugins.single;
    if (pluginNameKey(updated.name) != pluginNameKey(existing.name)) {
      throw PlatformException(
        code: 'rule_name_changed',
        message:
            'Keep the rule name to retain its history and source identity.',
      );
    }
    _validateRule(updated);
    _encodeBackupRecord(updated, document);
    return (rule: updated, document: document);
  }

  Future<List<SpatialRule>> setRuleEnabled(String id, bool enabled) =>
      setRulesEnabled([id], enabled);

  Future<List<SpatialRule>> setRulesEnabled(List<String> ids, bool enabled) =>
      _ruleOperations.run(() async {
        final controller = await _loadRules();
        _checkRuleCount(ids.length);
        final keys = {
          for (final id in ids) pluginNameKey(_findRule(controller, id).name),
        };
        final disabled = _disabledRuleIds();
        final before = disabled.length;
        if (enabled) {
          disabled.removeAll(keys);
        } else {
          disabled.addAll(keys);
        }
        if (disabled.length != before) await _saveDisabledRuleIds(disabled);
        return _describeRules(controller, disabledIds: disabled);
      });

  Future<List<SpatialRule>> removeRule(String id) =>
      _ruleOperations.run(() async {
        final controller = await _loadRules();
        final rule = _findRule(controller, id);
        final disabled = _disabledRuleIds();
        try {
          await controller.removePlugin(rule);
        } catch (_) {
          throw PlatformException(
            code: 'rules_unavailable',
            message: 'Kazumi could not remove the selected rule.',
          );
        }

        if (disabled.remove(pluginNameKey(rule.name))) {
          try {
            await _saveDisabledRuleIds(disabled);
          } on PlatformException {
            // Removal is already persisted. The import path prunes stale IDs.
          }
        }
        return _describeRules(controller, disabledIds: disabled);
      });

  Future<List<SpatialSourceMatch>> searchRule(
    String ruleId,
    String query,
  ) async {
    final keyword = _searchKeyword(query);
    final rule = await _getRule(ruleId);
    try {
      final result = await rule.queryBangumi(keyword, shouldRethrow: true);
      return result.data
          .where((match) => _canQueryChapters(rule, match.src))
          .take(_maxSourceMatches)
          .map(
            (match) => SpatialSourceMatch(title: match.name, source: match.src),
          )
          .toList();
    } on NoResultException {
      return [];
    } on CaptchaRequiredException {
      throw PlatformException(
        code: 'rule_verification_required',
        message: 'The source requires site verification.',
      );
    } on SearchErrorException catch (error) {
      throw _requestFailure(error.cause, 'rule_search_failed');
    } on NetworkException catch (error) {
      throw _requestFailure(error, 'rule_search_failed');
    }
  }

  Future<List<SpatialRuleEpisode>> listRuleEpisodes(
    String ruleId,
    String source,
  ) async {
    final rule = await _getRule(ruleId);
    if (!_canQueryChapters(rule, source)) {
      throw _invalidSource();
    }

    try {
      final roads = await rule.queryChapterRoads(source.trim());
      final episodes = <SpatialRuleEpisode>[];
      for (final (roadIndex, road) in roads.indexed) {
        for (var index = 0; index < road.data.length; index++) {
          final url = _episodeUrl(rule, road.data[index]);
          if (url == null) continue;
          final title = index < road.identifier.length
              ? road.identifier[index].trim()
              : '';
          episodes.add(
            SpatialRuleEpisode(
              road: road.name,
              title: title.isEmpty ? '${index + 1}' : title,
              url: url.toString(),
              roadIndex: roadIndex,
              number: index + 1,
            ),
          );
          if (episodes.length == _maxRuleEpisodes) return episodes;
        }
      }
      return episodes;
    } on ChapterErrorException catch (error) {
      if (error.cause == null) return [];
      throw _requestFailure(error.cause, 'rule_episodes_unavailable');
    } on NetworkException catch (error) {
      throw _requestFailure(error, 'rule_episodes_unavailable');
    }
  }

  static String _searchKeyword(String query) {
    final keyword = query.trim();
    if (keyword.isEmpty || keyword.length > _maxQueryLength) {
      throw PlatformException(
        code: 'invalid_search_query',
        message: 'Enter a source search term within the size limit.',
      );
    }
    return keyword;
  }

  Future<SpatialPlayable> resolveRuleEpisode(
    String ruleId,
    String episodeUrl,
  ) async {
    final rule = await _getRule(ruleId);
    final url = _episodeUrl(rule, episodeUrl);
    if (url == null) throw _invalidSource();

    final path = url.path.toLowerCase();
    final headers = rule.buildHttpHeaders();
    if (path.endsWith('.m3u8') || path.endsWith('.mp4')) {
      return SpatialPlayable(
        url: url.toString(),
        isHls: path.endsWith('.m3u8'),
        userAgent: headers['user-agent'],
        referer: headers['referer'],
      );
    }

    // The headless parser observes the page's normal media loading. Android
    // enforces the build's cleartext policy, including the debug-only loopback.
    final resolver = _createMediaResolver?.call();
    if (resolver != null) {
      try {
        final resolved = await resolver.resolve(
          url.toString(),
          useLegacyParser: rule.useLegacyParser,
          timeout: const Duration(seconds: 12),
        );
        final media = _webUrl(resolved.url);
        if (media != null) {
          return SpatialPlayable(
            url: media.toString(),
            isHls:
                resolved.format == VideoSourceFormat.hls ||
                media.path.toLowerCase().endsWith('.m3u8'),
            userAgent: headers['user-agent'],
            referer: headers['referer'],
          );
        }
      } catch (_) {
        // A DOM-only source may still be playable through native fallback.
      } finally {
        try {
          await resolver.dispose();
        } catch (_) {
          // The resolver's result is independent of about:blank cleanup.
        }
      }
    }
    throw PlatformException(
      code: 'html_resolution_unavailable',
      message: 'The page did not provide a playable media URL.',
      details: {
        if (rule.userAgent.isNotEmpty) 'userAgent': rule.userAgent,
        if (rule.referer.isNotEmpty) 'referer': rule.referer,
      },
    );
  }

  Future<SpatialRuleRoute?> playbackRoute(
    String ruleId,
    String source,
    String episodePageUrl,
  ) async {
    try {
      final rule = await _getRule(ruleId, requireEnabled: false);
      final url = _episodeUrl(rule, episodePageUrl);
      if (url == null || !_canQueryChapters(rule, source)) return null;
      return (
        pluginName: rule.name,
        source: source.trim(),
        pageUrl: url.toString(),
      );
    } on PlatformException catch (error) {
      if (error.code == 'rule_not_found' || error.code == 'invalid_rule') {
        return null;
      }
      rethrow;
    }
  }

  Future<Plugin> _getRule(String id, {bool requireEnabled = true}) =>
      _ruleOperations.run(() async {
        final controller = await _loadRules();
        final rule = _findRule(controller, id);
        if (requireEnabled &&
            _disabledRuleIds().contains(pluginNameKey(rule.name))) {
          throw PlatformException(
            code: 'rule_disabled',
            message: 'The selected rule is disabled.',
          );
        }
        _validateRule(rule);
        return rule;
      });

  static Plugin _findRule(PluginsController controller, String id) {
    final key = pluginNameKey(id);
    for (final rule in controller.pluginList) {
      if (pluginNameKey(rule.name) == key) return rule;
    }
    throw PlatformException(
      code: 'rule_not_found',
      message: 'The selected rule was not found.',
    );
  }

  Future<PluginsController> _loadRules() async {
    final existing = _controller;
    if (existing != null) return existing;

    try {
      final support = await getApplicationSupportDirectory();
      // This is the canonical location read by the upstream PluginsController.
      final rulesDirectory = Directory('${support.path}/plugins');
      final file = File('${rulesDirectory.path}/v2/plugins.json');
      if (await file.exists()) {
        _ruleDocuments = _readRuleDocuments(await file.readAsString());
      } else if (await rulesDirectory.exists()) {
        _ruleDocuments = {};
        await for (final legacy in rulesDirectory.list()) {
          if (legacy is File && legacy.path.endsWith('.json')) {
            _ruleDocuments.addAll(
              _readRuleDocuments(await legacy.readAsString()),
            );
          }
        }
      }
      final controller = PluginsController(
        pluginJsonWriter: (json) async {
          final stored = (jsonDecode(json) as List)
              .cast<Map<String, dynamic>>();
          final definitions = <Map<String, dynamic>>[];
          final documents = <String, Map<String, dynamic>>{};
          for (final entry in stored) {
            final id = pluginNameKey(entry['name'] as String);
            final merged = _mergeRuleDocument(_ruleDocuments[id], entry);
            definitions.add(merged);
            documents[id] = merged;
          }
          final staging = await file.parent.createTemp('.rules-');
          try {
            final staged = File('${staging.path}/plugins.json');
            await staged.writeAsString(jsonEncode(definitions), flush: true);
            await staged.rename(file.path);
            _ruleDocuments = documents;
          } finally {
            try {
              await staging.delete(recursive: true);
            } on FileSystemException {
              // Cleanup must not roll back a committed update in memory.
            }
          }
        },
      );
      await controller.init();
      _controller = controller;
      return controller;
    } catch (_) {
      throw PlatformException(
        code: 'rules_unavailable',
        message: 'Kazumi could not load the rules.',
      );
    }
  }

  static List<SpatialRule> _describeRules(
    PluginsController controller, {
    Set<String>? disabledIds,
  }) {
    final byId = {
      for (final rule in controller.pluginList) pluginNameKey(rule.name): rule,
    };
    _checkRuleCount(byId.length);
    final disabled = disabledIds ?? _disabledRuleIds();
    return byId.entries
        .map(
          (entry) => SpatialRule(
            id: entry.key,
            name: entry.value.name.trim(),
            enabled: !disabled.contains(entry.key),
            version: entry.value.version.trim().isEmpty
                ? null
                : entry.value.version.trim(),
            sourceOrigin: _webUrl(entry.value.baseUrl)?.origin,
          ),
        )
        .toList();
  }

  static Set<String> _disabledRuleIds() =>
      GStorage.getStringListSettingByName(_disabledRulesSetting)
          .map(pluginNameKey)
          .toSet();

  static Future<void> _saveDisabledRuleIds(Set<String> ids) async {
    try {
      await GStorage.putStringListSettingByName(
        _disabledRulesSetting,
        ids.toList(),
      );
    } catch (_) {
      throw PlatformException(
        code: 'rules_unavailable',
        message: 'Kazumi could not save the rule settings.',
      );
    }
  }

  static void _checkRuleCount(int count) {
    if (count > _maxRules) {
      throw PlatformException(
        code: 'rule_limit_exceeded',
        message: 'The rule list exceeds the supported size.',
      );
    }
  }

  static void _validateRule(Plugin rule) {
    final searchUrl = rule.searchMode == RuleMode.api
        ? rule.searchApiConfig.request.url
        : rule.searchURL;
    if (_webUrl(rule.baseUrl) == null ||
        _webUrl(searchUrl) == null ||
        (rule.chapterMode == RuleMode.api &&
            _webUrl(rule.chapterApiConfig.request.url) == null) ||
        (rule.referer.isNotEmpty && _webUrl(rule.referer) == null) ||
        rule.userAgent.length > 2048 ||
        _controlCharacters.hasMatch(rule.userAgent) ||
        _controlCharacters.hasMatch(rule.referer)) {
      throw PlatformException(
        code: 'invalid_rule',
        message: 'The rule contains an unsupported URL or playback header.',
      );
    }
  }

  static bool _canQueryChapters(Plugin rule, String source) {
    final value = source.trim();
    if (value.isEmpty || value.length > maxSourceLength) return false;
    if (rule.chapterMode == RuleMode.xpath) {
      return _episodeUrl(rule, value) != null;
    }

    // API rules may use an opaque identifier instead of a chapter page URL.
    final uri = Uri.tryParse(value);
    return uri != null &&
        uri.userInfo.isEmpty &&
        (!uri.hasScheme || _webUrl(value) != null);
  }

  static Uri? _episodeUrl(Plugin rule, String location) {
    final value = location.trim();
    if (value.isEmpty || value.length > maxSourceLength) return null;
    final uri = Uri.tryParse(value);
    if (uri == null || uri.userInfo.isNotEmpty) return null;
    return _webUrl(uri.hasScheme ? value : rule.buildFullUrl(value));
  }

  static Uri? _webUrl(String value) {
    if (value.length > maxSourceLength) return null;
    final uri = Uri.tryParse(value.trim());
    if (uri == null ||
        (uri.scheme != 'https' && uri.scheme != 'http') ||
        uri.host.isEmpty ||
        uri.userInfo.isNotEmpty) {
      return null;
    }
    return uri;
  }

  static PlatformException _invalidSource() => PlatformException(
    code: 'invalid_source_url',
    message: 'The selected source has an unsupported URL or identifier.',
  );

  static PlatformException _requestFailure(Object? cause, String fallbackCode) {
    final type = cause is NetworkException ? cause.type : null;
    return switch (type) {
      NetworkExceptionType.connectionTimeout ||
      NetworkExceptionType.sendTimeout ||
      NetworkExceptionType.receiveTimeout => PlatformException(
        code: 'rule_request_timeout',
        message: 'The source request timed out.',
      ),
      NetworkExceptionType.cancel => PlatformException(
        code: 'rule_request_cancelled',
        message: 'The source request was cancelled.',
      ),
      _ => PlatformException(
        code: fallbackCode,
        message: 'Kazumi could not load the source results.',
      ),
    };
  }
}
