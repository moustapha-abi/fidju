import 'dart:io';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/core/first_launch.dart';

void main() {
  late Directory dir;

  setUp(() {
    dir = Directory.systemTemp.createTempSync('fidju_first_launch_');
    addTearDown(() => dir.deleteSync(recursive: true));
  });

  test('absent au départ, présent une fois posé', () async {
    final FileFirstLaunchMarker marker = FileFirstLaunchMarker(() async => dir);

    expect(await marker.isSet(), isFalse);
    await marker.set();
    expect(await marker.isSet(), isTrue);
    // Un nouveau lancement (nouvelle instance) le retrouve.
    expect(await FileFirstLaunchMarker(() async => dir).isSet(), isTrue);
  });

  test('le fichier ne contient que la version de format', () async {
    await FileFirstLaunchMarker(() async => dir).set();

    final File file = File('${dir.path}${Platform.pathSeparator}$firstLaunchMarkerFileName');
    expect(file.readAsStringSync(), '1');
  });

  test('les surcharges de l’app branchent le contrôle du premier lancement', () {
    final ProviderContainer container = ProviderContainer(
      overrides: passengerSessionAndFirstLaunchOverrides(),
    );
    addTearDown(container.dispose);

    expect(container.read(tokenStoreProvider), isA<FirstLaunchTokenStore>());
  });

  test('main.dart utilise la liste de surcharges testée', () {
    expect(
      File('lib/main.dart').readAsStringSync(),
      contains('passengerSessionAndFirstLaunchOverrides()'),
    );
  });

  test('pose le marqueur même si le dossier n’existe pas encore', () async {
    final Directory missing = Directory('${dir.path}${Platform.pathSeparator}support');
    final FileFirstLaunchMarker marker = FileFirstLaunchMarker(() async => missing);

    await marker.set();

    expect(await marker.isSet(), isTrue);
  });
}
