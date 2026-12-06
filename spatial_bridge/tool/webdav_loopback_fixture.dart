import 'dart:convert';
import 'dart:io';

/// Memory-only WebDAV fixture for Dart tests and a dedicated loopback build.
class LoopbackWebDavFixture {
  LoopbackWebDavFixture._(this.server) {
    server.listen(_handle);
  }

  static Future<LoopbackWebDavFixture> start({int port = 0}) async =>
      LoopbackWebDavFixture._(
        await HttpServer.bind(InternetAddress.loopbackIPv4, port),
      );

  final HttpServer server;
  final requests = <(String method, String path)>[];
  final propfindDepths = <String?>[];
  final _directories = {'/dav', '/other', '/other/space%20folder', '/redirect'};
  final files = <String, List<int>>{};
  final omitEtags = <String>{};
  final _fileRevisions = <String, int>{};
  int _nextRevision = 0;
  void Function(String destinationPath)? beforeMove;
  void Function(String path)? beforeDelete;
  Uri? redirectTo;
  bool originalPasswordUsedOnOtherRoot = false;

  String get origin => 'http://${server.address.address}:${server.port}';

  static const _accounts = {
    '/dav': ('fixture', 'local-only'),
    '/other': ('alternate', 'alternate-local-only'),
    '/redirect': ('redirect', 'redirect-local-only'),
  };

  void seedFile(String path, String content) {
    var parent = _parent(path);
    while (parent != '/') {
      _directories.add(parent);
      parent = _parent(parent);
    }
    _putFile(path, utf8.encode(content));
  }

  Future<void> close() => server.close(force: true);

  Future<void> _handle(HttpRequest request) async {
    final path = _path(request.uri);
    requests.add((request.method, path));
    if (request.method == 'PROPFIND') {
      propfindDepths.add(request.headers.value('depth'));
    }
    final body = await request.fold<List<int>>(
      [],
      (bytes, chunk) => bytes..addAll(chunk),
    );
    final segments = request.uri.pathSegments;
    final root = '/${segments.isEmpty ? '' : segments.first}';
    final account = _accounts[root];
    if (account == null) {
      await _finish(request, HttpStatus.notFound);
      return;
    }

    final authorization = request.headers.value(
      HttpHeaders.authorizationHeader,
    );
    final original = _accounts['/dav']!;
    if (root == '/other' &&
        (authorization == _basicAuthorization(original) ||
            authorization == _basicAuthorization((account.$1, original.$2)))) {
      originalPasswordUsedOnOtherRoot = true;
    }
    if (authorization != _basicAuthorization(account)) {
      request.response.headers.set(
        HttpHeaders.wwwAuthenticateHeader,
        'Basic realm="fixture"',
      );
      await _finish(request, HttpStatus.unauthorized);
      return;
    }
    final redirect = redirectTo;
    if (root == '/redirect' && redirect != null) {
      request.response.headers.set(
        HttpHeaders.locationHeader,
        redirect.toString(),
      );
      await _finish(request, HttpStatus.found);
      return;
    }

    switch (request.method) {
      case 'OPTIONS':
        await _finish(request, HttpStatus.ok);
      case 'PROPFIND':
        if (!_directories.contains(path) && !files.containsKey(path)) {
          await _finish(request, HttpStatus.notFound);
          return;
        }
        final children = [
          path,
          if (request.headers.value('depth') == '1')
            ...[
              ..._directories,
              ...files.keys,
            ].where((entry) => _parent(entry) == path),
        ];
        final listing = children.map(_propertyEntry).join();
        request.response.statusCode = HttpStatus.multiStatus;
        request.response.headers.contentType = ContentType(
          'application',
          'xml',
          charset: 'utf-8',
        );
        request.response.write(
          '<d:multistatus xmlns:d="DAV:">$listing</d:multistatus>',
        );
        await request.response.close();
      case 'MKCOL':
        if (!_directories.contains(_parent(path))) {
          await _finish(request, HttpStatus.conflict);
          return;
        }
        await _finish(
          request,
          _directories.add(path)
              ? HttpStatus.created
              : HttpStatus.methodNotAllowed,
        );
      case 'GET':
      case 'HEAD':
        final bytes = files[path];
        if (bytes == null) {
          await _finish(request, HttpStatus.notFound);
          return;
        }
        request.response.headers.contentType = ContentType.binary;
        request.response.headers.contentLength = bytes.length;
        if (!omitEtags.contains(path)) {
          request.response.headers.set(HttpHeaders.etagHeader, _etag(path)!);
        }
        if (request.method == 'GET') request.response.add(bytes);
        await request.response.close();
      case 'PUT':
        if (!_directories.contains(_parent(path))) {
          await _finish(request, HttpStatus.conflict);
          return;
        }
        if (request.headers.value(HttpHeaders.ifNoneMatchHeader) == '*' &&
            files.containsKey(path)) {
          await _finish(request, HttpStatus.preconditionFailed);
          return;
        }
        _putFile(path, body);
        await _finish(request, HttpStatus.created);
      case 'DELETE':
        beforeDelete?.call(path);
        final expected = request.headers.value(HttpHeaders.ifMatchHeader);
        final actual = _etag(path);
        if (expected != null &&
            (actual == null ||
                !(expected == '*' ||
                    expected
                        .split(',')
                        .map((tag) => tag.trim())
                        .contains(actual)))) {
          await _finish(request, HttpStatus.preconditionFailed);
          return;
        }
        _fileRevisions.remove(path);
        await _finish(
          request,
          files.remove(path) == null
              ? HttpStatus.notFound
              : HttpStatus.noContent,
        );
      case 'MOVE':
        final destination = Uri.tryParse(
          request.headers.value('destination') ?? '',
        );
        if (destination == null ||
            destination.host != '127.0.0.1' ||
            destination.port != server.port ||
            !destination.path.startsWith('$root/')) {
          await _finish(request, HttpStatus.badRequest);
          return;
        }
        final bytes = files[path];
        if (bytes == null) {
          await _finish(request, HttpStatus.notFound);
          return;
        }
        final targetPath = _path(destination);
        beforeMove?.call(targetPath);
        final replacing = files.containsKey(targetPath);
        final condition = request.headers.value('if');
        if ((replacing && request.headers.value('overwrite') == 'F') ||
            (condition != null &&
                !_matchesDestination(
                  condition,
                  destination,
                  _etag(targetPath),
                ))) {
          await _finish(request, HttpStatus.preconditionFailed);
          return;
        }
        files.remove(path);
        _fileRevisions.remove(path);
        _putFile(targetPath, bytes);
        await _finish(
          request,
          replacing ? HttpStatus.noContent : HttpStatus.created,
        );
      default:
        await _finish(request, HttpStatus.methodNotAllowed);
    }
  }

  String _propertyEntry(String path) {
    final directory = _directories.contains(path);
    final href = Uri(path: directory ? '$path/' : path).path;
    final type = directory ? '<d:collection/>' : '';
    final length = files[path]?.length ?? 0;
    final etag = omitEtags.contains(path) ? null : _etag(path);
    return '<d:response><d:href>$href</d:href><d:propstat><d:prop>'
        '<d:resourcetype>$type</d:resourcetype>'
        '<d:getcontentlength>$length</d:getcontentlength>'
        '${etag == null ? '' : '<d:getetag>$etag</d:getetag>'}'
        '</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>';
  }

  void _putFile(String path, List<int> bytes) {
    files[path] = bytes;
    _fileRevisions[path] = ++_nextRevision;
  }

  String? _etag(String path) {
    final revision = files.containsKey(path) ? _fileRevisions[path] : null;
    return revision == null ? null : '"fixture-$revision"';
  }

  static final _taggedCondition = RegExp(
    r'^<([^>]+)>\s*\(\s*\[("[^"]*")\]\s*\)$',
  );

  static bool _matchesDestination(String header, Uri target, String? etag) {
    final match = _taggedCondition.firstMatch(header.trim());
    return etag != null &&
        match != null &&
        Uri.tryParse(match.group(1)!) == target &&
        match.group(2) == etag;
  }

  static String _path(Uri uri) {
    final path = uri.path;
    return path.length > 1 && path.endsWith('/')
        ? path.substring(0, path.length - 1)
        : path;
  }

  static String _parent(String path) {
    final index = path.lastIndexOf('/');
    return index <= 0 ? '/' : path.substring(0, index);
  }

  static String _basicAuthorization((String, String) account) =>
      'Basic ${base64Encode(utf8.encode('${account.$1}:${account.$2}'))}';

  static Future<void> _finish(HttpRequest request, int status) async {
    request.response.statusCode = status;
    await request.response.close();
  }
}

Future<void> main() async {
  final fixture = await LoopbackWebDavFixture.start(port: 8788);
  stdout.writeln(
    'Synthetic WebDAV fixture listening at ${fixture.origin}/dav/',
  );
}
