import 'dart:async';
import 'dart:io';

import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'service_fakes.dart';

/// Captures des écrans d'ouverture du service (téléphone en portrait, 360 × 800 dp,
/// sans bandeau de débogage, données fictives).
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. Le dossier est celui de l'action `captures-tests` du workflow
/// `mobile-outillage.yml`. La carte de l'écran « Disponible » n'existe pas encore
/// (story suivante) : la capture montre le bloc d'état seul.
const bool capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String folder = '../../../../../docs/design/captures/2026-12-05-chauffeur-prise-service';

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
    await DakarTime.ensureInitialized();
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');

  Finder button(String label) => find.widgetWithText(ServiceButton, label);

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

  Future<void> toChecklist(WidgetTester tester) async {
    await tester.tap(button(fr.serviceStart));
    await tester.pumpAndSettle();
  }

  Future<void> toOdometer(WidgetTester tester) async {
    await toChecklist(tester);
    await tapAllChecklistPoints(tester, fr);
    await tester.tap(button(fr.serviceChecklistOk));
    await tester.pumpAndSettle();
  }

  testWidgets('capture hors service', (tester) async {
    await pumpService(tester, FakeShiftGateway(), boundaryKey: boundary);
    await shoot(tester, '01-hors-service');
  }, skip: !capture);

  testWidgets('capture hors service sans reseau', (tester) async {
    await pumpService(
      tester,
      FakeShiftGateway()..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
      // Le planning ne se lit pas non plus sans réseau : jamais « Aucun créneau ».
      planning: FakePlanningGateway()..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
      boundaryKey: boundary,
    );
    await shoot(tester, '02-hors-service-sans-reseau');
  }, skip: !capture);

  testWidgets('capture controle aucun point', (tester) async {
    await pumpService(tester, FakeShiftGateway(), boundaryKey: boundary);
    await toChecklist(tester);
    await shoot(tester, '03-controle-aucun-point');
  }, skip: !capture);

  testWidgets('capture controle deux points', (tester) async {
    await pumpService(tester, FakeShiftGateway(), boundaryKey: boundary);
    await toChecklist(tester);
    await tester.tap(find.text(fr.serviceCheckTiresAndBrakes));
    await tester.tap(find.text(fr.serviceCheckCleanCabin));
    await tester.pump();
    await shoot(tester, '04-controle-deux-points');
  }, skip: !capture);

  testWidgets('capture controle quatre points', (tester) async {
    await pumpService(tester, FakeShiftGateway(), boundaryKey: boundary);
    await toChecklist(tester);
    await tapAllChecklistPoints(tester, fr);
    await shoot(tester, '05-controle-quatre-points');
  }, skip: !capture);

  testWidgets('capture signalement indisponible', (tester) async {
    await pumpService(tester, FakeShiftGateway(), boundaryKey: boundary);
    await toChecklist(tester);
    await tester.tap(button(fr.serviceReportProblem));
    await tester.pumpAndSettle();
    await shoot(tester, '06-signaler-un-probleme');
  }, skip: !capture);

  testWidgets('capture kilometrage', (tester) async {
    await pumpService(tester, FakeShiftGateway(), boundaryKey: boundary);
    await toOdometer(tester);
    await typeKm(tester, '12486');
    await shoot(tester, '07-kilometrage');
  }, skip: !capture);

  testWidgets('capture kilometrage inferieur au dernier', (tester) async {
    final FakeShiftGateway gateway = FakeShiftGateway()
      ..answer = ((int km) => const ShiftRefused(ServiceFailure.odometerInvalid));
    await pumpService(tester, gateway, boundaryKey: boundary);
    await toOdometer(tester);
    await typeKm(tester, '12400');
    await tester.tap(button(fr.serviceOdometerValidate));
    await tester.pumpAndSettle();
    await shoot(tester, '08-kilometrage-inferieur-erreur');
  }, skip: !capture);

  testWidgets('capture avertissement releve eleve', (tester) async {
    await pumpService(tester, FakeShiftGateway(), boundaryKey: boundary);
    await toOdometer(tester);
    await typeKm(tester, '92480');
    await tester.tap(button(fr.serviceOdometerValidate));
    await tester.pumpAndSettle();
    await shoot(tester, '09-avertissement-releve-eleve');
  }, skip: !capture);

  testWidgets('capture envoi en cours', (tester) async {
    final FakeShiftGateway gateway = FakeShiftGateway()..gate = Completer<void>();
    await pumpService(tester, gateway, boundaryKey: boundary);
    await toOdometer(tester);
    await typeKm(tester, '12486');
    await tester.tap(button(fr.serviceOdometerValidate));
    await tester.pump(const Duration(milliseconds: 400));
    await shoot(tester, '10-envoi-en-cours');
    gateway.gate!.complete();
    await tester.pumpAndSettle();
  }, skip: !capture);

  testWidgets('capture ouverture en file sans reseau', (tester) async {
    final FakeShiftGateway gateway = FakeShiftGateway()..answer = ((int km) => const ShiftQueued('k1'));
    await pumpService(tester, gateway, boundaryKey: boundary);
    await toOdometer(tester);
    await typeKm(tester, '12486');
    await tester.tap(button(fr.serviceOdometerValidate));
    await tester.pumpAndSettle();
    await shoot(tester, '11-ouverture-enregistree-sans-reseau');
  }, skip: !capture);

  testWidgets('capture refus du coeur', (tester) async {
    final FakeShiftGateway gateway = FakeShiftGateway()
      ..answer = ((int km) => const ShiftRefused(ServiceFailure.vehicleInShift, traceId: 'DEMO-TRACE-0042'));
    await pumpService(tester, gateway, boundaryKey: boundary);
    await toOdometer(tester);
    await typeKm(tester, '12486');
    await tester.tap(button(fr.serviceOdometerValidate));
    await tester.pumpAndSettle();
    await shoot(tester, '12-refus-vehicule-en-service');
  }, skip: !capture);

  testWidgets('capture disponible', (tester) async {
    await pumpService(tester, FakeShiftGateway(), boundaryKey: boundary);
    await toOdometer(tester);
    await typeKm(tester, '12486');
    await tester.tap(button(fr.serviceOdometerValidate));
    await tester.pumpAndSettle();
    await shoot(tester, '13-disponible');
  }, skip: !capture);

  testWidgets('capture controle texte a 130 %', (tester) async {
    await pumpService(tester, FakeShiftGateway(), boundaryKey: boundary, textScale: 1.3);
    await toChecklist(tester);
    await shoot(tester, '14-controle-texte-130');
  }, skip: !capture);

  testWidgets('capture kilometrage texte a 130 %', (tester) async {
    await pumpService(tester, FakeShiftGateway(), boundaryKey: boundary, textScale: 1.3);
    await toOdometer(tester);
    await typeKm(tester, '12486');
    await shoot(tester, '15-kilometrage-texte-130');
  }, skip: !capture);

  testWidgets('capture etat incertain', (tester) async {
    final FakeShiftGateway gateway = FakeShiftGateway()..openError = StateError('panne');
    await pumpService(tester, gateway, boundaryKey: boundary);
    await toOdometer(tester);
    await typeKm(tester, '12486');
    await tester.tap(button(fr.serviceOdometerValidate));
    await tester.pumpAndSettle();
    await shoot(tester, '16-etat-incertain');
  }, skip: !capture);

  testWidgets('capture lecture impossible', (tester) async {
    await pumpService(tester, FakeShiftGateway()..loadError = StateError('illisible'), boundaryKey: boundary);
    await shoot(tester, '17-lecture-impossible');
  }, skip: !capture);

  testWidgets('capture controle texte a 130 % apres defilement', (tester) async {
    await pumpService(tester, FakeShiftGateway(), boundaryKey: boundary, textScale: 1.3);
    await toChecklist(tester);
    await tapAllChecklistPoints(tester, fr);
    expect(tester.getSize(button(fr.serviceChecklistOk)).height, greaterThanOrEqualTo(72));
    await shoot(tester, '18-controle-texte-130-quatre-points');
  }, skip: !capture);

  testWidgets('capture kilometrage vide', (tester) async {
    await pumpService(tester, FakeShiftGateway(), boundaryKey: boundary);
    await toOdometer(tester);
    await shoot(tester, '19-kilometrage-vide');
  }, skip: !capture);

  testWidgets('capture kilometrage hors reseau', (tester) async {
    await pumpService(
      tester,
      FakeShiftGateway()..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
      boundaryKey: boundary,
    );
    await toOdometer(tester);
    await typeKm(tester, '12486');
    await shoot(tester, '20-kilometrage-hors-reseau');
  }, skip: !capture);

  testWidgets('capture ouverture non envoyee', (tester) async {
    final FakeShiftGateway gateway = FakeShiftGateway()..answer = ((int km) => const ShiftQueued('k1'));
    await pumpService(tester, gateway, boundaryKey: boundary);
    await toOdometer(tester);
    await typeKm(tester, '12486');
    await tester.tap(button(fr.serviceOdometerValidate));
    await tester.pumpAndSettle();
    gateway.pendingKey = null;
    await tester.tap(button(fr.serviceRefresh));
    await tester.pumpAndSettle();
    await shoot(tester, '21-ouverture-non-envoyee');
  }, skip: !capture);
}
