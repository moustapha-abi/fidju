import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/destination/landmark.dart';
import 'package:passager/features/ride/destination/landmark_store.dart';

import 'support.dart';

void main() {
  late Directory directory;
  late FileLandmarkStore store;

  setUp(() {
    directory = Directory.systemTemp.createTempSync('fidju-reperes');
    store = FileLandmarkStore(() async => directory);
  });
  tearDown(() => directory.deleteSync(recursive: true));

  File file() => File('${directory.path}${Platform.pathSeparator}${FileLandmarkStore.fileName}');

  test('aucune copie : null', () async {
    expect(await store.read(), isNull);
  });

  test('écrit puis relit la liste et la date', () async {
    final DateTime fetchedAt = DateTime.utc(2026, 11, 21, 8, 30);
    await store.write(StoredLandmarks(fetchedAt: fetchedAt, items: sampleLandmarks));

    final StoredLandmarks? read = await store.read();

    expect(read, isNotNull);
    expect(read!.fetchedAt, fetchedAt);
    expect(read.items.map((Landmark l) => l.id), sampleLandmarks.map((Landmark l) => l.id));
    expect(read.items.first.name, 'Marché Saint-Maur');
    expect(read.items.first.neighborhood, 'Kandé');
    expect(read.items.first.point, sampleLandmarks.first.point);
    expect(read.items.last.neighborhood, sampleLandmarks.last.neighborhood);
  });

  test('le fichier ne contient que des repères publics et une date', () async {
    await store.write(StoredLandmarks(fetchedAt: fixedNow, items: sampleLandmarks));

    final Map<String, Object?> json = jsonDecode(file().readAsStringSync()) as Map<String, Object?>;
    expect(json.keys.toSet(), <String>{'version', 'fetchedAt', 'items'});
    for (final Object? item in json['items']! as List<Object?>) {
      expect((item! as Map<String, Object?>).keys.toSet(), <String>{
        'id',
        'name',
        'neighborhood',
        'point',
      });
    }
    expect(File('${file().path}.tmp').existsSync(), isFalse);
  });

  test('un fichier illisible ou d\'une autre version est ignoré', () async {
    file().writeAsStringSync('{pas du json');
    expect(await store.read(), isNull);
    file().writeAsStringSync('{"version":99,"fetchedAt":"2026-11-21T08:00:00Z","items":[]}');
    expect(await store.read(), isNull);
    file().writeAsStringSync('{"version":1,"fetchedAt":"2026-11-21T08:00:00Z","items":[{"id":1}]}');
    expect(await store.read(), isNull);
  });

  test('une nouvelle écriture remplace la copie', () async {
    await store.write(StoredLandmarks(fetchedAt: fixedNow, items: sampleLandmarks));
    await store.write(StoredLandmarks(fetchedAt: fixedNow, items: sampleLandmarks.sublist(0, 2)));
    expect((await store.read())!.items, hasLength(2));
  });
}
