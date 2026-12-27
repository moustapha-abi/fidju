import 'dart:io';

import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'ride_fakes.dart';
import 'ride_map_fakes.dart';

/// Captures de la carte de « Vers le passager » (L1-RID-04, 360 × 800 dp, données fictives).
/// Le fond est factice (la carte native ne se dessine pas en test) ; le repère, l'attribution,
/// le bandeau et le message sont ceux de l'app.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true`.
const bool capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String folder = '../../../../../docs/design/captures/2026-12-27-chauffeur-vers-passager-carte';

/// Racine du SDK Flutter : variable `FLUTTER_ROOT` (posée par `flutter test`, donc
/// aussi en CI), sinon dossier du `flutter` trouvé dans le PATH.
String flutterRoot() {
  final String? env = Platform.environment['FLUTTER_ROOT'];
  if (env != null && env.isNotEmpty) return env;
  for (final String dir in (Platform.environment['PATH'] ?? '').split(':')) {
    final File exe = File('$dir/flutter');
    if (dir.isNotEmpty && exe.existsSync()) return File(exe.resolveSymbolicLinksSync()).parent.parent.path;
  }
  throw StateError('SDK Flutter introuvable : définir FLUTTER_ROOT.');
}

Future<void> loadFonts() async {
  final FontLoader loader = FontLoader(FidjuTheme.fontFamily);
  for (final int weight in <int>[400, 500, 600, 700, 800]) {
    loader.addFont(
      Future<ByteData>.value(
        ByteData.sublistView(File('../shared/fonts/Outfit-$weight.ttf').readAsBytesSync()),
      ),
    );
  }
  await loader.load();
  // Pictogrammes Material : sinon des carrés vides dans les captures.
  final FontLoader icons = FontLoader('MaterialIcons')
    ..addFont(
      Future<ByteData>.value(
        ByteData.sublistView(
          File('${flutterRoot()}/bin/cache/artifacts/material_fonts/MaterialIcons-Regular.otf')
              .readAsBytesSync(),
        ),
      ),
    );
  await icons.load();
}

void main() {
  setUpAll(() async {
    if (capture) await loadFonts();
  });

  const Key boundary = ValueKey<String>('capture');

  Future<void> shoot(WidgetTester tester, String name) async {
    await tester.runAsync(() async {
      final BuildContext context = tester.element(find.byKey(boundary));
      await precacheImage(
        const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
        context,
      );
    });
    await tester.pump();
    expect(tester.takeException(), isNull);
    await expectLater(find.byKey(boundary), matchesGoldenFile('$folder/$name.png'));
  }

  Future<void> scene(
    WidgetTester tester,
    String name, {
    bool point = true,
    bool failing = false,
    bool offline = false,
    double textScale = 1.0,
  }) async {
    final FakeRideGateway gateway = FakeRideGateway(
      ride: demoRide(point: point ? demoPickup : null),
    );
    final FakeRideMap fake = FakeRideMap()..failing = failing;
    final ProviderContainer container = await pumpRide(
      tester,
      gateway,
      boundaryKey: boundary,
      textScale: textScale,
      overrides: fake.overrides,
    );
    if (offline) {
      gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await container.read(rideControllerProvider.notifier).reload();
      await tester.pumpAndSettle();
    }
    await shoot(tester, name);
  }

  testWidgets('capture carte', (tester) => scene(tester, '01-carte'), skip: !capture);
  testWidgets(
    'capture carte indisponible',
    (tester) => scene(tester, '02-carte-indisponible', failing: true),
    skip: !capture,
  );
  testWidgets(
    'capture course sans point',
    (tester) => scene(tester, '03-course-sans-point', point: false),
    skip: !capture,
  );
  testWidgets(
    'capture hors reseau',
    (tester) => scene(tester, '04-hors-reseau', offline: true),
    skip: !capture,
  );
  testWidgets(
    'capture texte 130',
    (tester) => scene(tester, '05-carte-texte-130', textScale: 1.3),
    skip: !capture,
  );
  testWidgets(
    'capture hors reseau texte 130',
    (tester) => scene(tester, '06-hors-reseau-texte-130', offline: true, textScale: 1.3),
    skip: !capture,
  );
  testWidgets(
    'capture indisponible hors reseau',
    (tester) => scene(tester, '07-indisponible-hors-reseau', failing: true, offline: true),
    skip: !capture,
  );
}
