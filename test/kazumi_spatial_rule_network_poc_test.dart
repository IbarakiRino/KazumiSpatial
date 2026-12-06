import 'dart:async';
import 'dart:io';

import 'package:dio/dio.dart';
import 'package:dio/io.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hive_ce/hive.dart';
import 'package:kazumi/plugins/plugins.dart';
import 'package:kazumi/request/core/dio_factory.dart';
import 'package:kazumi/request/core/network_exception.dart';
import 'package:kazumi/services/storage/storage.dart';
import 'package:logger/logger.dart';
import 'package:path_provider_platform_interface/path_provider_platform_interface.dart';

const _waitingLimit = Duration(seconds: 5);

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  late _LoopbackFixture fixture;
  late Plugin plugin;

  setUpAll(() async {
    final storage = await Directory.systemTemp.createTemp(
      'kazumi_rule_network_',
    );
    final originalPaths = PathProviderPlatform.instance;
    final originalLogLevel = Logger.level;
    addTearDown(() async {
      await Hive.close();
      PathProviderPlatform.instance = originalPaths;
      Logger.level = originalLogLevel;
      await storage.delete(recursive: true);
    });

    PathProviderPlatform.instance = _TestPaths(storage.path);
    Logger.level = Level.off;
    Hive.init(storage.path);
    await GStorage.init();
  });

  setUp(() async {
    fixture = _LoopbackFixture(
      await HttpServer.bind(InternetAddress.loopbackIPv4, 0),
    );
    addTearDown(() async {
      DioFactory.reset();
      await fixture.server.close(force: true);
    });

    final adapter =
        DioFactory.pluginDio.httpClientAdapter as IOHttpClientAdapter;
    adapter.createHttpClient = () => fixture.createHttpClient(null);
    plugin = Plugin.fromTemplate()
      ..name = 'spatial-network-fixture'
      ..baseUrl = fixture.origin.toString()
      ..searchURL = '${fixture.origin}/search?q=@keyword'
      ..searchList = '//article'
      ..searchName = '//a'
      ..searchResult = '//a';
  });

  test('search parses the final page after a relative HTTP redirect', () async {
    fixture.routes['/search'] = (request) async {
      await request.response.redirect(
        Uri(path: '/catalog/search', query: request.uri.query),
      );
    };
    fixture.routes['/catalog/search'] = (request) async {
      request.response
        ..headers.contentType = ContentType.html
        ..write('<article><a href="/catalog/comet">Comet</a></article>');
      await request.response.close();
    };

    final entry = (await plugin.queryBangumi(
      'comet & moon',
      shouldRethrow: true,
    )).data.single;

    expect(entry.name, 'Comet');
    expect(entry.src, '/catalog/comet');
    expect(fixture.requests.map((uri) => uri.path), [
      '/search',
      '/catalog/search',
    ]);
    expect(fixture.requests.last.queryParameters, {'q': 'comet & moon'});
    expect(fixture.blockedConnections, isEmpty);
  });

  test(
    'the fixture transport rejects redirects outside its loopback origin',
    () async {
      final blocked = Uri.parse('http://fixture-egress.invalid/search');
      fixture.routes['/search'] = (request) async {
        await request.response.redirect(blocked);
      };

      await expectLater(
        plugin.queryBangumi('blocked', shouldRethrow: true),
        throwsA(isA<SearchErrorException>()),
      );
      expect(fixture.blockedConnections, [blocked]);
      expect(fixture.requests.map((uri) => uri.path), ['/search']);
    },
  );

  test(
    'an accepted request without response headers is a receive timeout',
    () async {
      final received = Completer<void>();
      fixture.routes['/search'] = (_) => received.complete();
      DioFactory.pluginDio.options.receiveTimeout = const Duration(seconds: 1);

      final assertion = expectLater(
        plugin.queryBangumi('stall', shouldRethrow: true),
        throwsA(
          isA<SearchErrorException>().having(
            (error) => error.cause,
            'cause',
            _networkError(NetworkExceptionType.receiveTimeout),
          ),
        ),
      );
      await received.future.timeout(_waitingLimit);
      await assertion;
    },
  );

  test(
    'cancelling an in-flight search preserves the network cancellation',
    () async {
      final received = Completer<void>();
      fixture.routes['/search'] = (_) => received.complete();
      final cancelToken = CancelToken();

      final assertion = expectLater(
        plugin.queryBangumi(
          'cancel',
          shouldRethrow: true,
          cancelToken: cancelToken,
        ),
        throwsA(_networkError(NetworkExceptionType.cancel)),
      );
      await received.future.timeout(_waitingLimit);
      cancelToken.cancel('Cancelled the loopback search');
      await assertion;
    },
  );

  test(
    'a failed chapter response keeps its HTTP status in the rule error',
    () async {
      fixture.routes['/catalog/comet'] = (request) async {
        request.response.statusCode = HttpStatus.serviceUnavailable;
        await request.response.close();
      };

      await expectLater(
        plugin.queryChapterRoads('/catalog/comet'),
        throwsA(
          isA<ChapterErrorException>().having(
            (error) => error.cause,
            'cause',
            _networkError(NetworkExceptionType.badResponse).having(
              (error) => error.statusCode,
              'status code',
              HttpStatus.serviceUnavailable,
            ),
          ),
        ),
      );
      expect(fixture.requests.map((uri) => uri.path), ['/catalog/comet']);
    },
  );
}

TypeMatcher<NetworkException> _networkError(NetworkExceptionType type) =>
    isA<NetworkException>().having((error) => error.type, 'type', type);

class _LoopbackFixture extends HttpOverrides {
  _LoopbackFixture(this.server) {
    server.listen((request) async {
      requests.add(request.uri);
      final handle = routes[request.uri.path];
      if (handle == null) {
        request.response.statusCode = HttpStatus.notFound;
        await request.response.close();
        return;
      }
      await handle(request);
    });
  }

  final HttpServer server;
  final routes = <String, FutureOr<void> Function(HttpRequest)>{};
  final requests = <Uri>[];
  final blockedConnections = <Uri>[];

  Uri get origin =>
      Uri(scheme: 'http', host: server.address.address, port: server.port);

  @override
  HttpClient createHttpClient(SecurityContext? context) {
    final client = super.createHttpClient(context);
    final allowedOrigin = origin;
    client.findProxy = (_) => 'DIRECT';
    client.connectionFactory = (uri, _, _) async {
      if (uri.scheme != allowedOrigin.scheme ||
          uri.host != allowedOrigin.host ||
          uri.port != allowedOrigin.port) {
        blockedConnections.add(uri);
        throw const SocketException('Only the test loopback origin is allowed');
      }
      return Socket.startConnect(server.address, server.port);
    };
    return client;
  }
}

class _TestPaths extends PathProviderPlatform {
  _TestPaths(this.directory);

  final String directory;

  @override
  Future<String?> getApplicationSupportPath() async => directory;
}
