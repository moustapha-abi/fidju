import 'dart:async';

import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/features/service/widgets/service_scaffold.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'service_captures_test.dart' show capture, loadFonts;
import 'service_fakes.dart';

/// Captures des écrans de fermeture du service (téléphone en portrait, 360 × 800 dp,
/// sans bandeau de débogage, données fictives).
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. Le dossier est celui de l'action `captures-tests` du workflow
/// `mobile-outillage.yml`. La carte de l'écran « Disponible » n'existe pas encore
/// (story suivante) : la capture montre le bloc d'état seul.
const String folder = '../../../../../docs/design/captures/2026-12-05-chauffeur-fin-service';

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

  /// Écran « Disponible » d'un service ouvert depuis 07:04, véhicule « Tricycle 02 ».
  Future<ProviderContainer> pumpAvailable(
    WidgetTester tester,
    FakeCloseGateway close, {
    FakeSignOut? signOut,
    double textScale = 1.0,
  }) => pumpService(
    tester,
    FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
    boundaryKey: boundary,
    close: close,
    signOut: signOut,
    textScale: textScale,
  );

  Future<void> toOdometer(WidgetTester tester) async {
    await tester.tap(button(fr.serviceCloseShift));
    await tester.pumpAndSettle();
  }

  Future<void> validate(WidgetTester tester, String km) async {
    await typeKm(tester, km);
    await tester.tap(button(fr.serviceOdometerValidate));
    await tester.pumpAndSettle();
  }

  testWidgets('capture disponible avec fermer mon service', (tester) async {
    await pumpAvailable(tester, FakeCloseGateway());
    await shoot(tester, '01-disponible-fermer-mon-service');
  }, skip: !capture);

  testWidgets('capture kilometrage de fin vide', (tester) async {
    await pumpAvailable(tester, FakeCloseGateway());
    await toOdometer(tester);
    await shoot(tester, '02-kilometrage-fin-vide');
  }, skip: !capture);

  testWidgets('capture kilometrage de fin saisi', (tester) async {
    await pumpAvailable(tester, FakeCloseGateway());
    await toOdometer(tester);
    await typeKm(tester, '12538');
    await shoot(tester, '03-kilometrage-fin-saisi');
  }, skip: !capture);

  testWidgets('capture avertissement releve eleve', (tester) async {
    await pumpAvailable(tester, FakeCloseGateway());
    await toOdometer(tester);
    await validate(tester, '92486');
    await shoot(tester, '04-avertissement-releve-eleve');
  }, skip: !capture);

  testWidgets('capture releve inferieur au debut', (tester) async {
    final FakeCloseGateway close = FakeCloseGateway()
      ..answer = ((int km) => const CloseRefused(CloseFailure.odometerInvalid));
    await pumpAvailable(tester, close);
    await toOdometer(tester);
    await validate(tester, '12400');
    await shoot(tester, '05-releve-inferieur-erreur');
  }, skip: !capture);

  testWidgets('capture envoi en cours', (tester) async {
    final FakeCloseGateway close = FakeCloseGateway()..gate = Completer<void>();
    await pumpAvailable(tester, close);
    await toOdometer(tester);
    await typeKm(tester, '12538');
    await tester.tap(button(fr.serviceOdometerValidate));
    await tester.pump(const Duration(milliseconds: 400));
    await shoot(tester, '06-envoi-en-cours');
    close.gate!.complete();
    await tester.pumpAndSettle();
  }, skip: !capture);

  testWidgets('capture service ferme avec courses non payees', (tester) async {
    // Deux courses terminées non payées : la ligne « Terminées non payées » est en attention.
    final FakeCloseGateway close = FakeCloseGateway()
      ..answer = ((int km) => ShiftClosed(demoSummary(unpaid: 2, endKm: km)));
    await pumpAvailable(tester, close);
    await toOdometer(tester);
    await validate(tester, '12538');
    await shoot(tester, '07-service-ferme-recapitulatif');
  }, skip: !capture);

  testWidgets('capture service ferme toutes courses payees', (tester) async {
    final FakeCloseGateway close = FakeCloseGateway()
      ..answer = ((int km) => ShiftClosed(demoSummary(unpaid: 0, endKm: km)));
    await pumpAvailable(tester, close);
    await toOdometer(tester);
    await validate(tester, '12538');
    await shoot(tester, '08-service-ferme-toutes-payees');
  }, skip: !capture);

  testWidgets('capture deconnexion en cours', (tester) async {
    final FakeSignOut signOut = FakeSignOut()..gate = Completer<void>();
    await pumpAvailable(tester, FakeCloseGateway(), signOut: signOut);
    await toOdometer(tester);
    await typeKm(tester, '12538');
    await tester.tap(button(fr.serviceOdometerValidate));
    // La fin de session part seule dès la réponse du cœur ; la porte la retient
    // (pas de pumpAndSettle : l'indicateur d'attente ne s'arrête jamais).
    await tester.pump(const Duration(milliseconds: 400));
    await tester.pump(const Duration(milliseconds: 400));
    await shoot(tester, '09-deconnexion-en-cours');
    signOut.gate!.complete();
    await tester.pump();
  }, skip: !capture);

  testWidgets('capture refus course en cours', (tester) async {
    final FakeCloseGateway close = FakeCloseGateway()
      ..answer = ((int km) => const CloseRefused(CloseFailure.rideInProgress, traceId: 'DEMO-TRACE-0042'));
    await pumpAvailable(tester, close);
    await toOdometer(tester);
    await validate(tester, '12538');
    await shoot(tester, '10-refus-course-en-cours');
  }, skip: !capture);

  testWidgets('capture refus paiement wave en attente', (tester) async {
    final FakeCloseGateway close = FakeCloseGateway()
      ..answer = ((int km) => const CloseRefused(CloseFailure.wavePaymentPending, traceId: 'DEMO-TRACE-0043'));
    await pumpAvailable(tester, close);
    await toOdometer(tester);
    await validate(tester, '12538');
    await shoot(tester, '11-refus-paiement-wave-en-attente');
  }, skip: !capture);

  testWidgets('capture fermeture enregistree sans reseau', (tester) async {
    final FakeCloseGateway close = FakeCloseGateway()..answer = ((int km) => const CloseQueued('k1'));
    await pumpAvailable(tester, close);
    await toOdometer(tester);
    await validate(tester, '12538');
    await shoot(tester, '12-fermeture-enregistree-sans-reseau');
  }, skip: !capture);

  testWidgets('capture refus au renvoi', (tester) async {
    final FakeCloseGateway close = FakeCloseGateway()..answer = ((int km) => const CloseQueued('k1'));
    await pumpAvailable(tester, close);
    await toOdometer(tester);
    await validate(tester, '12538');
    close.emit('k1', const CloseRefused(CloseFailure.wavePaymentPending, traceId: 'DEMO-TRACE-0044'));
    await tester.pumpAndSettle();
    await shoot(tester, '13-refus-au-renvoi-paiement-wave');
  }, skip: !capture);

  testWidgets('capture etat incertain', (tester) async {
    final FakeCloseGateway close = FakeCloseGateway()..closeError = StateError('panne');
    await pumpAvailable(tester, close);
    await toOdometer(tester);
    await validate(tester, '12538');
    await shoot(tester, '14-etat-incertain');
  }, skip: !capture);

  testWidgets('capture fermeture non envoyee', (tester) async {
    final FakeCloseGateway close = FakeCloseGateway()..answer = ((int km) => const CloseQueued('k1'));
    await pumpAvailable(tester, close);
    await toOdometer(tester);
    await validate(tester, '12538');
    close
      ..pendingKey = null
      ..summary = demoOpenSummary();
    await tester.tap(button(fr.serviceRefresh));
    await tester.pumpAndSettle();
    await shoot(tester, '15-fermeture-non-envoyee');
  }, skip: !capture);

  testWidgets('capture recapitulatif texte a 130 %', (tester) async {
    await pumpAvailable(tester, FakeCloseGateway(), textScale: 1.3);
    await toOdometer(tester);
    await validate(tester, '12538');
    expect(tester.getSize(button(fr.closeFinish)).height, greaterThanOrEqualTo(72));
    await shoot(tester, '16-recapitulatif-texte-130');
  }, skip: !capture);

  testWidgets('capture refus wave texte a 130 %', (tester) async {
    final FakeCloseGateway close = FakeCloseGateway()
      ..answer = ((int km) => const CloseRefused(CloseFailure.wavePaymentPending));
    await pumpAvailable(tester, close, textScale: 1.3);
    await toOdometer(tester);
    await validate(tester, '12538');
    await shoot(tester, '17-refus-paiement-wave-texte-130');
  }, skip: !capture);

  testWidgets('capture recapitulatif defile jusqu en bas', (tester) async {
    // Le bas du récapitulatif : horaire, kilométrage, remise créée et référence.
    final FakeCloseGateway close = FakeCloseGateway()
      ..answer = ((int km) => ShiftClosed(demoSummary(unpaid: 2, endKm: km)));
    await pumpAvailable(tester, close);
    await toOdometer(tester);
    await validate(tester, '12538');
    final ScrollableState scroller = tester.state<ScrollableState>(
      find.descendant(of: find.byType(ServiceScaffold), matching: find.byType(Scrollable)).first,
    );
    expect(scroller.position.maxScrollExtent, greaterThan(0));
    scroller.position.jumpTo(scroller.position.maxScrollExtent);
    await tester.pump();
    await tester.pump();
    await shoot(tester, '18-recapitulatif-bas');
  }, skip: !capture);
}
