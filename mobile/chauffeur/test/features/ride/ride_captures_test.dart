import 'dart:async';
import 'dart:io';

import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'ride_fakes.dart';

/// Captures des écrans « Vers le passager » et « Sur place » (téléphone en
/// portrait, 360 × 800 dp, sans bandeau de débogage, données fictives).
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. Le dossier est celui de l'action `captures-tests` du workflow
/// `mobile-outillage.yml`. La carte de la maquette n'existe pas encore (partie
/// suivante) : les captures montrent le panneau noir et le haut de l'écran sans carte.
const bool capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String folder = '../../../../../docs/design/captures/2026-12-05-chauffeur-course-vers-passager';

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

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');

  Finder button(String label) => find.widgetWithText(RideButton, label);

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

  FakeRideGateway queuedGateway({RideStatus status = RideStatus.accepted, String key = 'k1'}) =>
      FakeRideGateway(ride: demoRide(status: status))
        ..answer = ((RideAction _) => RideActionQueued(key));

  testWidgets('capture vers le passager', (tester) async {
    await pumpRide(tester, FakeRideGateway(), boundaryKey: boundary);
    await shoot(tester, '01-vers-le-passager');
  }, skip: !capture);

  testWidgets('capture vers le passager sans nom ni estimation', (tester) async {
    await pumpRide(
      tester,
      FakeRideGateway(ride: demoRide(name: null, etaSeconds: null)),
      boundaryKey: boundary,
    );
    await shoot(tester, '02-vers-le-passager-sans-nom');
  }, skip: !capture);

  testWidgets('capture vers le passager envoi en cours', (tester) async {
    final FakeRideGateway gateway = FakeRideGateway()..gate = Completer<void>();
    await pumpRide(tester, gateway, boundaryKey: boundary);
    await tester.tap(button(fr.rideArrive));
    await tester.pump(const Duration(milliseconds: 400));
    await shoot(tester, '03-vers-le-passager-envoi-en-cours');
    gateway.gate!.complete();
    await tester.pumpAndSettle();
  }, skip: !capture);

  testWidgets('capture arrivee enregistree sans reseau', (tester) async {
    await pumpRide(tester, queuedGateway(), boundaryKey: boundary);
    await tester.tap(button(fr.rideArrive));
    await tester.pumpAndSettle();
    await shoot(tester, '04-arrivee-enregistree-sans-reseau');
  }, skip: !capture);

  testWidgets('capture sur place', (tester) async {
    await pumpRide(
      tester,
      FakeRideGateway(ride: demoRide(status: RideStatus.onSite)),
      boundaryKey: boundary,
    );
    await shoot(tester, '05-sur-place');
  }, skip: !capture);

  testWidgets('capture sur place envoi en cours', (tester) async {
    final FakeRideGateway gateway = FakeRideGateway(ride: demoRide(status: RideStatus.onSite))
      ..gate = Completer<void>();
    await pumpRide(tester, gateway, boundaryKey: boundary);
    await tester.tap(button(fr.rideStart));
    await tester.pump(const Duration(milliseconds: 400));
    await shoot(tester, '06-sur-place-envoi-en-cours');
    gateway.gate!.complete();
    await tester.pumpAndSettle();
  }, skip: !capture);

  testWidgets('capture depart enregistre sans reseau', (tester) async {
    await pumpRide(
      tester,
      queuedGateway(status: RideStatus.onSite, key: 'k2'),
      boundaryKey: boundary,
    );
    await tester.tap(button(fr.rideStart));
    await tester.pumpAndSettle();
    await shoot(tester, '07-depart-enregistre-sans-reseau');
  }, skip: !capture);

  testWidgets('capture refus transition invalide', (tester) async {
    final FakeRideGateway gateway = FakeRideGateway()
      ..answer = ((RideAction _) =>
          const RideActionRefused(RideFailure.invalidTransition, traceId: 'DEMO-TRACE-0042'));
    await pumpRide(tester, gateway, boundaryKey: boundary);
    await tester.tap(button(fr.rideArrive));
    await tester.pumpAndSettle();
    await shoot(tester, '08-refus-transition-invalide');
  }, skip: !capture);

  testWidgets('capture course annulee', (tester) async {
    await pumpRide(
      tester,
      FakeRideGateway(ride: demoRide(status: RideStatus.cancelled)),
      boundaryKey: boundary,
    );
    await shoot(tester, '09-course-annulee');
  }, skip: !capture);

  testWidgets('capture etat incertain', (tester) async {
    final FakeRideGateway gateway = FakeRideGateway()..performError = StateError('panne');
    await pumpRide(tester, gateway, boundaryKey: boundary);
    await tester.tap(button(fr.rideArrive));
    await tester.pumpAndSettle();
    await shoot(tester, '10-etat-incertain');
  }, skip: !capture);

  testWidgets('capture lecture impossible', (tester) async {
    await pumpRide(
      tester,
      FakeRideGateway()..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
      boundaryKey: boundary,
    );
    await shoot(tester, '11-lecture-impossible');
  }, skip: !capture);

  testWidgets('capture vers le passager texte a 130 %', (tester) async {
    await pumpRide(tester, FakeRideGateway(), boundaryKey: boundary, textScale: 1.3);
    await shoot(tester, '12-vers-le-passager-texte-130');
  }, skip: !capture);

  testWidgets('capture sur place texte a 130 %', (tester) async {
    await pumpRide(
      tester,
      FakeRideGateway(ride: demoRide(status: RideStatus.onSite)),
      boundaryKey: boundary,
      textScale: 1.3,
    );
    await shoot(tester, '13-sur-place-texte-130');
  }, skip: !capture);

  testWidgets('capture arrivee enregistree texte a 130 %', (tester) async {
    await pumpRide(tester, queuedGateway(), boundaryKey: boundary, textScale: 1.3);
    await tester.tap(button(fr.rideArrive));
    await tester.pumpAndSettle();
    await shoot(tester, '14-arrivee-enregistree-texte-130');
  }, skip: !capture);

  testWidgets('capture lecture en cours', (tester) async {
    final FakeRideGateway gateway = FakeRideGateway()..loadGate = Completer<void>();
    await pumpRide(tester, gateway, boundaryKey: boundary, settle: false);
    await shoot(tester, '15-lecture-en-cours');
    gateway.loadGate!.complete();
    await tester.pumpAndSettle();
  }, skip: !capture);

  testWidgets('capture arrivee non prise en compte', (tester) async {
    final FakeRideGateway gateway = queuedGateway();
    await pumpRide(tester, gateway, boundaryKey: boundary);
    await tester.tap(button(fr.rideArrive));
    await tester.pumpAndSettle();
    // L'action quitte la file sans résultat : « Actualiser » le constate.
    gateway.pending = null;
    await tester.tap(button(fr.rideRefresh));
    await tester.pumpAndSettle();
    await shoot(tester, '16-arrivee-non-prise-en-compte');
  }, skip: !capture);

  testWidgets('capture depart non pris en compte', (tester) async {
    final FakeRideGateway gateway = queuedGateway(status: RideStatus.onSite, key: 'k2');
    await pumpRide(tester, gateway, boundaryKey: boundary);
    await tester.tap(button(fr.rideStart));
    await tester.pumpAndSettle();
    gateway.pending = null;
    await tester.tap(button(fr.rideRefresh));
    await tester.pumpAndSettle();
    await shoot(tester, '17-depart-non-pris-en-compte');
  }, skip: !capture);

  testWidgets('capture arrivee en file avec echec de lecture', (tester) async {
    final FakeRideGateway gateway = queuedGateway();
    await pumpRide(tester, gateway, boundaryKey: boundary);
    await tester.tap(button(fr.rideArrive));
    await tester.pumpAndSettle();
    // Un premier échec du cœur porte la référence du support ; la relecture
    // suivante, illisible, garde cette référence avec son libellé « unexpected ».
    gateway.loadError = const ApiProblem(status: 503, traceId: 'DEMO-TRACE-0042');
    await tester.tap(button(fr.rideRefresh));
    await tester.pumpAndSettle();
    gateway.loadError = StateError('illisible');
    await tester.tap(button(fr.rideRefresh));
    await tester.pumpAndSettle();
    await shoot(tester, '18-arrivee-en-file-echec-de-lecture');
  }, skip: !capture);

  testWidgets('capture depart en file avec echec de lecture', (tester) async {
    final FakeRideGateway gateway = queuedGateway(status: RideStatus.onSite, key: 'k2');
    await pumpRide(tester, gateway, boundaryKey: boundary);
    await tester.tap(button(fr.rideStart));
    await tester.pumpAndSettle();
    gateway.loadError = StateError('illisible');
    await tester.tap(button(fr.rideRefresh));
    await tester.pumpAndSettle();
    await shoot(tester, '19-depart-en-file-echec-de-lecture');
  }, skip: !capture);
}
