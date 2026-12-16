import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/close_controller.dart';
import 'package:chauffeur/features/service/close_screen.dart';
import 'package:chauffeur/features/service/close_state.dart';
import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_screen.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/service/widgets/hourglass_icon.dart';
import 'package:chauffeur/features/service/widgets/offline_strip.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/features/service/widgets/service_notice.dart';
import 'package:chauffeur/features/service/widgets/service_scaffold.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'service_fakes.dart';

void main() {
  setUpAll(DakarTime.ensureInitialized);

  final AppLocalizations fr = frTexts();
  late FakeCloseGateway close;
  late FakeSignOut signOut;

  setUp(() {
    close = FakeCloseGateway();
    signOut = FakeSignOut();
  });

  Finder button(String label) => find.widgetWithText(ServiceButton, label);

  TextButton textButton(WidgetTester tester, String label) =>
      tester.widget<TextButton>(find.descendant(of: button(label), matching: find.byType(TextButton)));

  /// Écran « Disponible » d'un service déjà ouvert.
  Future<ProviderContainer> pumpAvailable(WidgetTester tester, {double textScale = 1.0}) => pumpService(
    tester,
    FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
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

  group('écran « Disponible »', () {
    testWidgets('« Fermer mon service » est proposé en action secondaire, de 64 dp au moins, sans défilement', (
      tester,
    ) async {
      await pumpAvailable(tester);

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(button(fr.serviceCloseShift), findsOneWidget);
      expect(tester.getSize(button(fr.serviceCloseShift)).height, greaterThanOrEqualTo(64));
      final Rect rect = tester.getRect(button(fr.serviceCloseShift));
      expect(rect.bottom, lessThanOrEqualTo(800));
      expect(textButton(tester, fr.serviceCloseShift).onPressed, isNotNull);
    });

    testWidgets('le bouton ouvre la saisie du kilométrage de fin, sans rien envoyer', (tester) async {
      await pumpAvailable(tester);

      await toOdometer(tester);

      expect(find.byType(CloseShiftView), findsOneWidget);
      expect(find.text(fr.serviceCloseOdometerTitle), findsOneWidget);
      expect(find.text(fr.closeOdometerStart('12\u00a0486\u00a0km')), findsOneWidget);
      expect(find.textContaining('Dernier relevé'), findsNothing);
      expect(find.text('Tricycle 02'), findsOneWidget);
      expect(close.closedWith, isEmpty);
    });

    testWidgets('dernier relevé relu : l’en-tête le dit, le début du service n’est plus affiché', (tester) async {
      close.lastKm = 12500;
      await pumpAvailable(tester);

      await toOdometer(tester);
      await tester.pumpAndSettle();

      expect(find.text(fr.closeOdometerLast('12\u00a0500\u00a0km')), findsOneWidget);
      expect(find.textContaining('Kilométrage de début'), findsNothing);
    });

    testWidgets('relevé refusé : la borne affichée est le dernier relevé relu', (tester) async {
      close.lastKm = 12500;
      close.answer = (int km) => const CloseRefused(CloseFailure.odometerInvalid);
      await pumpAvailable(tester);
      await toOdometer(tester);
      await tester.pumpAndSettle();
      await validate(tester, '12400');

      expect(find.text(fr.closeFailureOdometerInvalidLast('12\u00a0500\u00a0km')), findsOneWidget);
      // Le message porte la borne : le rappel de l'en-tête est masqué pour le pavé.
      expect(find.text(fr.closeOdometerLast('12\u00a0500\u00a0km')), findsNothing);
    });

    testWidgets('relevé refusé, dernier relevé inférieur au début : la borne affichée est le début', (
      tester,
    ) async {
      close.lastKm = 12100;
      close.answer = (int km) => const CloseRefused(CloseFailure.odometerInvalid);
      await pumpAvailable(tester);
      await toOdometer(tester);
      await tester.pumpAndSettle();
      await validate(tester, '12200');

      expect(find.text(fr.closeFailureOdometerInvalid('12 486 km')), findsOneWidget);
      expect(find.text(fr.closeFailureOdometerInvalidLast('12 100 km')), findsNothing);
    });

    testWidgets('« Revenir au service » ramène à « Disponible »', (tester) async {
      await pumpAvailable(tester);
      await toOdometer(tester);

      await tester.tap(button(fr.serviceCloseBackToService));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(find.byType(CloseShiftView), findsNothing);
    });

    testWidgets('le geste « retour » recule d’une étape et n’envoie rien', (tester) async {
      await pumpAvailable(tester);
      await toOdometer(tester);

      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(close.closedWith, isEmpty);
    });
  });

  group('kilométrage de fin', () {
    testWidgets('valider sans chiffre : message, rien n’est envoyé', (tester) async {
      await pumpAvailable(tester);
      await toOdometer(tester);

      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceFailureOdometerMissing), findsOneWidget);
      expect(close.closedWith, isEmpty);
    });

    testWidgets('la saisie s’affiche avec ses espaces insécables et le pavé fait 64 dp', (tester) async {
      await pumpAvailable(tester);
      await toOdometer(tester);

      await typeKm(tester, '12538');

      expect(find.text('12\u00a0538'), findsOneWidget);
      expect(tester.getSize(find.byKey(const ValueKey<String>('touche-5'))).height, greaterThanOrEqualTo(64));
      expect(tester.getSize(button(fr.serviceOdometerValidate)).height, greaterThanOrEqualTo(72));
    });

    testWidgets('plus de 300 km : avertissement avec dernier relevé, relevé saisi et écart', (tester) async {
      await pumpAvailable(tester);
      await toOdometer(tester);

      await validate(tester, '92486');

      expect(find.text(fr.serviceWarningTitle), findsOneWidget);
      expect(find.text('12\u00a0486\u00a0km'), findsOneWidget);
      expect(find.text('92\u00a0486\u00a0km'), findsOneWidget);
      expect(find.text(fr.serviceWarningGapKm('80\u00a0000\u00a0km')), findsOneWidget);
      expect(close.closedWith, isEmpty, reason: 'rien n’est envoyé avant le choix du chauffeur');
    });

    testWidgets('« Corriger » revient à la saisie ; « C’est bien ça » envoie, jamais de refus local', (tester) async {
      await pumpAvailable(tester);
      await toOdometer(tester);
      await validate(tester, '92486');

      await tester.tap(button(fr.serviceWarningFix));
      await tester.pumpAndSettle();
      expect(find.text(fr.serviceCloseOdometerTitle), findsOneWidget);
      expect(find.text('92\u00a0486'), findsOneWidget);

      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pumpAndSettle();
      await tester.tap(button(fr.serviceWarningConfirm));
      await tester.pumpAndSettle();

      expect(close.closedWith, <int>[92486]);
      expect(find.textContaining('Service fermé à'), findsOneWidget);
    });

    testWidgets('relevé inférieur au début : le cœur refuse, le chauffeur corrige sur la saisie', (tester) async {
      close.answer = (int km) => const CloseRefused(CloseFailure.odometerInvalid);
      await pumpAvailable(tester);
      await toOdometer(tester);

      await validate(tester, '12400');

      expect(close.closedWith, <int>[12400]);
      expect(find.text(fr.serviceCloseOdometerTitle), findsOneWidget);
      expect(find.text(fr.closeFailureOdometerInvalid('12\u00a0486\u00a0km')), findsOneWidget);
      expect(find.text('12\u00a0400'), findsOneWidget);
    });

    testWidgets('envoi en cours : message d’envoi, aucun bouton', (tester) async {
      close.gate = Completer<void>();
      await pumpAvailable(tester);
      await toOdometer(tester);
      await typeKm(tester, '12538');
      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pump(const Duration(milliseconds: 100));

      expect(find.text(fr.closeSending), findsOneWidget);
      expect(find.byType(ServiceButton), findsNothing);

      close.gate!.complete();
      await tester.pumpAndSettle();
    });
  });

  group('service fermé par le cœur', () {
    testWidgets('récapitulatif, remise créée automatiquement, aucun montant à saisir', (tester) async {
      await pumpAvailable(tester);
      await toOdometer(tester);

      await validate(tester, '12538');

      expect(find.text(fr.closeDoneTitle('15:02')), findsOneWidget);
      expect(find.text(fr.closeDoneHandover), findsOneWidget);
      expect(find.text(fr.closeDoneReference('A1B2C3D4')), findsOneWidget);
      expect(find.text(fr.closeRecapTitle), findsOneWidget);
      // Horaire et kilométrage : deux lignes « Début » et « Fin », sans flèche ni tiret.
      expect(find.text(fr.closeRecapStart), findsNWidgets(2));
      expect(find.text(fr.closeRecapEnd), findsNWidgets(2));
      expect(find.text('07:04'), findsOneWidget);
      expect(find.text('15:02'), findsWidgets);
      expect(find.text('12\u00a0486\u00a0km'), findsOneWidget);
      expect(find.text('12\u00a0538\u00a0km'), findsOneWidget);
      expect(find.textContaining('→'), findsNothing);
      expect(find.text('12'), findsOneWidget, reason: 'courses');
      expect(find.text('3'), findsOneWidget, reason: 'dont hélées');
      expect(find.text(fr.closeDoneCashLabel), findsOneWidget);
      expect(find.text('4\u00a0500\u00a0FCFA'), findsNWidgets(2), reason: 'ligne et encadré de la remise');
      expect(find.text('1\u00a0000\u00a0FCFA'), findsOneWidget);
      expect(find.text(fr.closeRecapUnpaidNote), findsOneWidget);
      // Le chauffeur ne saisit aucun montant : ni champ de saisie ni pavé.
      expect(find.byType(TextField), findsNothing);
      expect(find.byKey(const ValueKey<String>('touche-1')), findsNothing);
      expect(signOut.calls, 1, reason: 'déconnexion dès l’acceptation, sans geste');
      expect(button(fr.closeFinish), findsOneWidget);
    });

    testWidgets('toutes les courses payées : note « remise automatique »', (tester) async {
      close.answer = (int km) => ShiftClosed(demoSummary(unpaid: 0));
      await pumpAvailable(tester);
      await toOdometer(tester);

      await validate(tester, '12538');

      expect(find.text(fr.closeRecapHandoverAuto), findsOneWidget);
      expect(find.text(fr.closeRecapUnpaidNote), findsNothing);
    });

    testWidgets('la session prend fin sans geste ; le récapitulatif reste affiché après la déconnexion', (
      tester,
    ) async {
      await pumpAvailable(tester);
      await toOdometer(tester);

      await validate(tester, '12538');

      expect(signOut.calls, 1);
      expect(find.text(fr.closeRecapTitle), findsOneWidget);
      expect(find.text(fr.closeSignedOutHint), findsOneWidget);
      expect(textButton(tester, fr.closeFinish).onPressed, isNotNull);
    });

    testWidgets('pendant la fin de session : message d’attente et bouton inactif', (tester) async {
      signOut.gate = Completer<void>();
      await pumpAvailable(tester);
      await toOdometer(tester);
      await typeKm(tester, '12538');
      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 100));

      expect(signOut.calls, 1);
      expect(find.text(fr.closeSigningOut), findsOneWidget);
      expect(textButton(tester, fr.closeFinish).onPressed, isNull);

      // L'anneau d'attente tourne tant que la session n'est pas terminée : pas de pumpAndSettle.
      signOut.gate!.complete();
      await tester.pump();
      await tester.pump();
      expect(find.text(fr.closeSignedOutHint), findsOneWidget);
    });

    testWidgets('fin de session en échec : message d’échec visible, « Terminer » réessaie', (tester) async {
      signOut.fail = true;
      await pumpAvailable(tester);
      await toOdometer(tester);
      await validate(tester, '12538');

      expect(find.text(fr.closeSignOutFailed), findsOneWidget);
      expect(find.text(fr.closeRecapTitle), findsOneWidget);
      expect(textButton(tester, fr.closeFinish).onPressed, isNotNull);

      signOut.fail = false;
      await tester.tap(button(fr.closeFinish));
      await tester.pumpAndSettle();

      expect(signOut.calls, 2);
      expect(find.text(fr.closeSignedOutHint), findsOneWidget);
    });

    testWidgets('« Terminer » après la déconnexion efface le récapitulatif', (tester) async {
      await pumpAvailable(tester);
      await toOdometer(tester);
      await validate(tester, '12538');

      await tester.tap(button(fr.closeFinish));
      await tester.pumpAndSettle();

      expect(find.text(fr.closeRecapTitle), findsNothing);
      expect(find.text(fr.closeDoneHandover), findsNothing);
    });

    testWidgets('la fin de session vide l’état du service, pas le récapitulatif', (tester) async {
      final ProviderContainer container = await pumpAvailable(tester);
      await toOdometer(tester);
      await validate(tester, '12538');

      container
        ..invalidate(serviceControllerProvider)
        ..invalidate(closeControllerProvider);
      await tester.pumpAndSettle();

      expect(find.text(fr.closeRecapTitle), findsOneWidget);
      expect(find.text(fr.closeDoneTitle('15:02')), findsOneWidget);
    });

    testWidgets('le geste « retour » ne quitte pas le récapitulatif', (tester) async {
      await pumpAvailable(tester);
      await toOdometer(tester);
      await validate(tester, '12538');

      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();

      expect(find.text(fr.closeRecapTitle), findsOneWidget);
    });
  });

  group('fermeture refusée : service ouvert, chauffeur connecté', () {
    testWidgets('course en cours : refus en clair, retour à la course', (tester) async {
      close.answer = (int km) => const CloseRefused(CloseFailure.rideInProgress, traceId: 'DEMO-TRACE-7');
      await pumpAvailable(tester);
      await toOdometer(tester);

      await validate(tester, '12538');

      expect(find.text(fr.closeRefusedRideTitle), findsOneWidget);
      expect(find.text(fr.closeFailureRideInProgress), findsOneWidget);
      // Course en cours : l'information, pas le sablier du paiement Wave en attente.
      expect(find.byType(HourglassIcon), findsNothing);
      expect(find.text(fr.closeRefusedStaysOpen), findsOneWidget);
      expect(find.text(fr.serviceTrace('DEMO-TRACE-7')), findsOneWidget);
      expect(find.textContaining('Service fermé'), findsNothing);
      expect(signOut.calls, 0);

      await tester.tap(button(fr.closeRefusedRideBack));
      await tester.pumpAndSettle();
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    });

    testWidgets('paiement Wave en attente, aucune course désignée : refus en clair, aucun « Encaisser en espèces »', (
      tester,
    ) async {
      close.answer = (int km) => const CloseRefused(CloseFailure.wavePaymentPending);
      await pumpAvailable(tester);
      await toOdometer(tester);

      await validate(tester, '12538');

      expect(find.text(fr.closeRefusedTitle), findsOneWidget);
      expect(find.text(fr.closeFailureWavePaymentPending), findsOneWidget);
      // Prototype (`c_fin_wave`) : le sablier « attente » porte ce refus.
      expect(find.byType(HourglassIcon), findsOneWidget);
      expect(find.text(fr.closeRefusedWaveHint), findsOneWidget);
      expect(find.text(fr.closeRefusedStaysOpen), findsOneWidget);
      expect(find.textContaining('Encaisser'), findsNothing);
      expect(button(fr.serviceCloseBackToService), findsOneWidget);
      expect(signOut.calls, 0);
    });

    testWidgets('service introuvable, session finie, téléphone refusé : un texte chacun', (tester) async {
      for (final (CloseFailure failure, String text) in <(CloseFailure, String)>[
        (CloseFailure.shiftNotFound, fr.closeFailureShiftNotFound),
        (CloseFailure.sessionRequired, fr.closeFailureSessionRequired),
        (CloseFailure.tabletRefused, fr.closeFailureTabletRefused),
        (CloseFailure.accountDisabled, fr.serviceFailureAccountDisabled),
        (CloseFailure.refused, fr.closeFailureRefused),
      ]) {
        close = FakeCloseGateway()..answer = ((int km) => CloseRefused(failure));
        await pumpAvailable(tester);
        await toOdometer(tester);
        await validate(tester, '12538');

        expect(find.text(fr.closeRefusedTitle), findsOneWidget, reason: failure.name);
        expect(find.text(text), findsOneWidget, reason: failure.name);
        expect(find.text(fr.closeRefusedStaysOpen), findsOneWidget, reason: failure.name);
      }
    });
  });

  group('sans réseau', () {
    Future<void> toQueued(WidgetTester tester) async {
      close.answer = (int km) => const CloseQueued('k1');
      await pumpAvailable(tester);
      await toOdometer(tester);
      await validate(tester, '12538');
    }

    testWidgets('seulement « enregistrée sur le téléphone » : ni remise, ni « Service fermé », ni déconnexion', (
      tester,
    ) async {
      await toQueued(tester);

      expect(find.text(fr.closeQueuedTitle), findsOneWidget);
      expect(find.text(fr.closeQueuedText), findsOneWidget);
      expect(find.byType(OfflineStrip), findsOneWidget);
      expect(find.textContaining('Service fermé'), findsNothing);
      expect(find.textContaining('Remise de caisse'), findsNothing);
      expect(find.textContaining('Référence'), findsNothing);
      expect(find.textContaining('FCFA'), findsNothing, reason: 'aucun montant inventé');
      expect(button(fr.closeFinish), findsNothing);
      expect(signOut.calls, 0);
      expect(button(fr.serviceRefresh), findsOneWidget);
    });

    testWidgets('au retour du réseau, le cœur accepte : récapitulatif', (tester) async {
      await toQueued(tester);

      close.emit('k1', ShiftClosed(demoSummary()));
      await tester.pumpAndSettle();

      expect(find.text(fr.closeDoneTitle('15:02')), findsOneWidget);
      expect(signOut.calls, 1, reason: 'la session prend fin dès l’acceptation tardive du cœur');
    });

    testWidgets('rejouée puis refusée (Wave en attente) : service ouvert, refus affiché, rien de simulé', (
      tester,
    ) async {
      await toQueued(tester);

      close.emit('k1', const CloseRefused(CloseFailure.wavePaymentPending));
      await tester.pumpAndSettle();

      expect(find.text(fr.closeRefusedReplayTitle), findsOneWidget);
      expect(find.text(fr.closeRefusedReplayText), findsOneWidget);
      expect(find.text(fr.closeFailureWavePaymentPending), findsOneWidget);
      expect(find.text(fr.closeRefusedStaysOpen), findsOneWidget);
      expect(find.textContaining('Service fermé'), findsNothing);
      expect(signOut.calls, 0);

      await tester.tap(button(fr.serviceCloseBackToService));
      await tester.pumpAndSettle();
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    });

    testWidgets('« Actualiser » : fermeture acceptée entre-temps, récapitulatif', (tester) async {
      await toQueued(tester);
      close
        ..pendingKey = null
        ..summary = demoSummary();

      await tester.tap(button(fr.serviceRefresh));
      await tester.pumpAndSettle();

      expect(find.text(fr.closeDoneTitle('15:02')), findsOneWidget);
    });

    testWidgets('état incertain : « Actualiser » seulement, jamais « Réessayer »', (tester) async {
      close.closeError = StateError('panne');
      await pumpAvailable(tester);
      await toOdometer(tester);
      await validate(tester, '12538');

      expect(find.text(fr.serviceUncertainTitle), findsOneWidget);
      expect(find.text(fr.closeUncertainText), findsOneWidget);
      expect(button(fr.serviceRefresh), findsOneWidget);
      expect(button(fr.serviceRetry), findsNothing);
      expect(signOut.calls, 0);
    });

    testWidgets('fermeture restée en file avant un redémarrage : retrouvée sur « Disponible »', (tester) async {
      close.pendingKey = 'k-avant';
      await pumpAvailable(tester);
      await tester.pumpAndSettle();

      expect(find.text(fr.closeQueuedTitle), findsOneWidget);
      expect(button(fr.serviceCloseShift), findsNothing, reason: 'pas de seconde fermeture en file');
    });
  });

  group('fermeture en file, renvoyée avant la lecture du service (redémarrage)', () {
    Future<void> pumpOffDuty(WidgetTester tester) async {
      await pumpService(tester, FakeShiftGateway(), close: close, signOut: signOut);
      await tester.pumpAndSettle();
    }

    testWidgets('aucun service ouvert (204) et service fermé au récapitulatif : récapitulatif et fin de session', (
      tester,
    ) async {
      close
        ..pendingShiftId = demoShift().id
        ..summary = demoSummary();

      await pumpOffDuty(tester);

      expect(find.text(fr.closeDoneTitle('15:02')), findsOneWidget);
      expect(signOut.calls, 1);
    });

    testWidgets('service encore ouvert au récapitulatif : accueil « Hors service », session ouverte', (
      tester,
    ) async {
      close
        ..pendingShiftId = demoShift().id
        ..summary = demoOpenSummary();

      await pumpOffDuty(tester);

      expect(find.text(fr.serviceOffDutyTitle), findsOneWidget);
      expect(signOut.calls, 0);
    });

    testWidgets('récapitulatif illisible (coupure) : accueil « Hors service », rien n’est affirmé', (
      tester,
    ) async {
      close
        ..pendingShiftId = demoShift().id
        ..summaryError = const NetworkUnavailable(NetworkFailure.unreachable);

      await pumpOffDuty(tester);

      expect(find.text(fr.serviceOffDutyTitle), findsOneWidget);
      expect(signOut.calls, 0);
    });

    testWidgets('récapitulatif d’un autre service : ignoré', (tester) async {
      close
        ..pendingShiftId = '99999999-2222-4333-8444-555555555555'
        ..summary = demoSummary();

      await pumpOffDuty(tester);

      expect(find.text(fr.serviceOffDutyTitle), findsOneWidget);
      expect(signOut.calls, 0);
    });

    testWidgets('aucune fermeture en file : le récapitulatif n’est pas relu', (tester) async {
      close.summary = demoSummary();

      await pumpOffDuty(tester);

      expect(find.text(fr.serviceOffDutyTitle), findsOneWidget);
      expect(close.summaryReads, 0);
      expect(signOut.calls, 0);
    });
  });

  group('fermeture en file, redémarrage hors réseau (service illisible)', () {
    Future<void> pumpOffline(WidgetTester tester) async {
      close
        ..pendingShiftId = demoShift().id
        ..pendingKey = 'k-avant';
      final FakeShiftGateway gateway = FakeShiftGateway()
        ..loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await pumpService(tester, gateway, close: close, signOut: signOut);
      await tester.pumpAndSettle();
    }

    testWidgets('l’attente de la fermeture est affichée, sans « Prendre mon service »', (tester) async {
      await pumpOffline(tester);

      expect(find.text(fr.closeQueuedTitle), findsOneWidget);
      expect(find.text(fr.serviceOfflineBanner), findsOneWidget);
      expect(button(fr.serviceStart), findsNothing, reason: 'aucune ouverture derrière la fermeture');
      expect(button(fr.serviceRefresh), findsOneWidget);
      expect(signOut.calls, 0);
    });

    testWidgets('« Revenir au service » n’est pas proposé sans service lu : jamais « Prendre mon service »', (
      tester,
    ) async {
      await pumpOffline(tester);

      expect(button(fr.serviceCloseBackToService), findsNothing);
      expect(button(fr.serviceRefresh), findsOneWidget);

      // Même par appel direct : rien ne change, aucune ouverture n'est proposée.
      final ProviderContainer container = ProviderScope.containerOf(tester.element(find.byType(ServiceScreen)));
      container.read(closeControllerProvider.notifier).backToService();
      container.read(serviceControllerProvider.notifier).startOpening();
      await tester.pumpAndSettle();

      expect(find.text(fr.closeQueuedTitle), findsOneWidget);
      expect(button(fr.serviceStart), findsNothing);
    });

    testWidgets('au retour du réseau, le cœur accepte : récapitulatif et fin de session', (tester) async {
      await pumpOffline(tester);

      close.emit('k-avant', ShiftClosed(demoSummary()));
      await tester.pumpAndSettle();

      expect(find.text(fr.closeDoneTitle('15:02')), findsOneWidget);
      expect(signOut.calls, 1);
    });

    testWidgets('le cœur refuse au renvoi : refus affiché, service ouvert', (tester) async {
      await pumpOffline(tester);

      close.emit('k-avant', const CloseRefused(CloseFailure.wavePaymentPending));
      await tester.pumpAndSettle();

      expect(find.text(fr.closeRefusedReplayTitle), findsOneWidget);
      expect(find.text(fr.closeFailureWavePaymentPending), findsOneWidget);
      expect(find.text(fr.closeRefusedStaysOpen), findsOneWidget);
      expect(button(fr.serviceStart), findsNothing);
      expect(signOut.calls, 0);
    });

    testWidgets('« Actualiser » retrouve la fermeture acceptée : récapitulatif', (tester) async {
      await pumpOffline(tester);

      close.summary = demoSummary();
      await tester.tap(button(fr.serviceRefresh));
      await tester.pumpAndSettle();

      expect(find.text(fr.closeDoneTitle('15:02')), findsOneWidget);
      expect(signOut.calls, 1);
    });
  });

  group('lecture impossible et déconnexion', () {
    /// Ni file locale ni client d'API fournis : la lecture du service échoue. [pending] :
    /// nombre d'actions en attente lu avant la confirmation (0 par défaut).
    Future<void> pumpLoadFailed(WidgetTester tester, {Future<int> Function()? pending}) async {
      usePhonePortrait(tester);
      final ProviderContainer container = ProviderContainer(
        overrides: [
          closeGatewayProvider.overrideWithValue(close),
          driverSignOutProvider.overrideWithValue(signOut.call),
          pendingActionCountProvider.overrideWithValue(pending ?? () async => 0),
        ],
      );
      addTearDown(container.dispose);
      await tester.pumpWidget(
        UncontrolledProviderScope(
          container: container,
          child: MaterialApp(
            debugShowCheckedModeBanner: false,
            theme: FidjuTheme.light(tablet: true),
            locale: const Locale('fr'),
            supportedLocales: AppLocalizations.supportedLocales,
            localizationsDelegates: AppLocalizations.localizationsDelegates,
            home: const ServiceScreen(),
          ),
        ),
      );
      await tester.pumpAndSettle();
    }

    Finder inDialog(String label) => find.descendant(of: find.byType(Dialog), matching: button(label));

    testWidgets('lecture impossible plutôt qu’une erreur, et « Me déconnecter » demande confirmation', (tester) async {
      await pumpLoadFailed(tester);

      expect(find.text(fr.serviceLoadFailedTitle), findsOneWidget);
      expect(button(fr.serviceRefresh), findsOneWidget);
      expect(tester.getSize(button(fr.serviceSignOut)).height, greaterThanOrEqualTo(64));

      await tester.tap(button(fr.serviceSignOut));
      await tester.pumpAndSettle();

      // Rien n'est encore fait : la confirmation dit que le service reste ouvert.
      expect(find.text(fr.serviceSignOutConfirmText), findsOneWidget);
      expect(inDialog(fr.serviceSignOut), findsOneWidget);
      expect(inDialog(fr.serviceSignOutCancel), findsOneWidget);
      expect(signOut.calls, 0);

      await tester.tap(inDialog(fr.serviceSignOutCancel));
      await tester.pumpAndSettle();
      expect(find.text(fr.serviceSignOutConfirmText), findsNothing);
      expect(signOut.calls, 0);

      await tester.tap(button(fr.serviceSignOut));
      await tester.pumpAndSettle();
      await tester.tap(inDialog(fr.serviceSignOut));
      await tester.pumpAndSettle();

      expect(signOut.calls, 1);
      expect(find.text(fr.serviceSignOutFailed), findsNothing);
      expect(tester.takeException(), isNull);
    });

    testWidgets('si la fin de session échoue, le message d’échec s’affiche', (tester) async {
      signOut.fail = true;
      await pumpLoadFailed(tester);

      await tester.tap(button(fr.serviceSignOut));
      await tester.pumpAndSettle();
      await tester.tap(inDialog(fr.serviceSignOut));
      await tester.pumpAndSettle();

      expect(signOut.calls, 1);
      expect(find.text(fr.serviceSignOutFailedTitle), findsOneWidget);
      expect(find.text(fr.serviceSignOutFailed), findsOneWidget);
      expect(tester.takeException(), isNull);

      await tester.tap(inDialog(fr.serviceClose));
      await tester.pumpAndSettle();
      expect(find.text(fr.serviceSignOutFailed), findsNothing);
      expect(find.text(fr.serviceLoadFailedTitle), findsOneWidget);
    });

    group('actions en attente annoncées avant la confirmation (ADR 0014, point 7)', () {
      Future<void> openConfirmation(WidgetTester tester, {Future<int> Function()? pending}) async {
        await pumpLoadFailed(tester, pending: pending);
        await tester.tap(button(fr.serviceSignOut));
        await tester.pumpAndSettle();
      }

      testWidgets('aucune action en attente : pas d\'avertissement', (tester) async {
        await openConfirmation(tester);

        expect(find.text(fr.serviceSignOutConfirmText), findsOneWidget);
        expect(find.text(fr.serviceSignOutPending(1)), findsNothing);
        expect(find.text(fr.serviceSignOutPendingUnknown), findsNothing);
      });

      testWidgets('plusieurs actions : le nombre et la perte sont annoncés ; confirmer déconnecte quand même', (tester) async {
        await openConfirmation(tester, pending: () async => 3);

        expect(find.text(fr.serviceSignOutPending(3)), findsOneWidget);
        expect(fr.serviceSignOutPending(3), allOf(contains('3 actions'), contains('perdues')));
        expect(signOut.calls, 0);

        await tester.tap(inDialog(fr.serviceSignOut));
        await tester.pumpAndSettle();

        expect(signOut.calls, 1);
      });

      testWidgets('une action : singulier', (tester) async {
        await openConfirmation(tester, pending: () async => 1);

        expect(find.text(fr.serviceSignOutPending(1)), findsOneWidget);
        expect(fr.serviceSignOutPending(1), allOf(contains('1 action '), contains('perdue')));
      });

      testWidgets('annuler garde la session et la file : rien n\'est déconnecté', (tester) async {
        await openConfirmation(tester, pending: () async => 2);

        await tester.tap(inDialog(fr.serviceSignOutCancel));
        await tester.pumpAndSettle();

        expect(signOut.calls, 0);
        expect(find.text(fr.serviceSignOutPending(2)), findsNothing);
      });

      testWidgets('nombre illisible : avertissement prudent', (tester) async {
        await openConfirmation(tester, pending: () async => throw StateError('base illisible'));

        expect(find.text(fr.serviceSignOutPendingUnknown), findsOneWidget);
        expect(tester.takeException(), isNull);
        await tester.tap(inDialog(fr.serviceSignOut));
        await tester.pumpAndSettle();
        expect(signOut.calls, 1);
      });
    });
  });

  group('corrections de la relecture design', () {
    double top(WidgetTester tester, Finder finder) => tester.getTopLeft(finder.first).dy;

    Future<void> toRecap(WidgetTester tester, {double textScale = 1.0}) async {
      await pumpAvailable(tester, textScale: textScale);
      await toOdometer(tester);
      await validate(tester, '12538');
    }

    testWidgets('récapitulatif : le montant suit le titre, la ligne « non payées » est visible sans défiler', (
      tester,
    ) async {
      await toRecap(tester);

      final double title = top(tester, find.textContaining('Service fermé à'));
      final double cash = top(tester, find.text(fr.closeDoneCashLabel));
      final double rides = top(tester, find.text(fr.closeRecapRides));
      expect(cash, greaterThan(title));
      expect(cash, lessThan(rides), reason: 'le bloc jaune passe avant les lignes');
      expect(
        tester.getBottomLeft(find.text(fr.closeRecapUnpaid)).dy,
        lessThanOrEqualTo(tester.getTopLeft(button(fr.closeFinish)).dy),
        reason: 'visible au premier écran',
      );
    });

    testWidgets('récapitulatif à 130 % : la consigne défile, seul « Terminer » est fixe, le montant est visible', (
      tester,
    ) async {
      await toRecap(tester, textScale: 1.3);

      final Finder actionsScroller = find.ancestor(
        of: button(fr.closeFinish),
        matching: find.byType(SingleChildScrollView),
      );
      expect(actionsScroller, findsOneWidget);
      expect(
        find.descendant(of: actionsScroller, matching: find.text(fr.closeSignedOutHint)),
        findsNothing,
        reason: 'la consigne est dans la zone qui défile',
      );
      expect(find.text(fr.closeSignedOutHint), findsOneWidget);
      expect(
        tester.getBottomLeft(find.text('4\u00a0500\u00a0FCFA').first).dy,
        lessThanOrEqualTo(tester.getTopLeft(button(fr.closeFinish)).dy),
        reason: 'le montant est visible dès le premier écran',
      );
      expect(tester.takeException(), isNull);
    });

    testWidgets('horaire et kilométrage : Début puis Fin, valeurs à droite, jamais coupées', (tester) async {
      await toRecap(tester, textScale: 1.3);

      final Finder start = find.text('12\u00a0486\u00a0km');
      final Finder end = find.text('12\u00a0538\u00a0km');
      expect(start, findsOneWidget);
      expect(end, findsOneWidget);
      expect(top(tester, start), lessThan(top(tester, end)));
      expect(tester.getRect(start).right, closeTo(tester.getRect(end).right, 1));
      for (final Finder value in <Finder>[start, end, find.text('4\u00a0500\u00a0FCFA').first]) {
        expect(tester.widget<Text>(value).softWrap, isFalse, reason: 'un nombre ne se coupe jamais');
      }
      expect(find.textContaining('→'), findsNothing);
      expect(find.textContaining('–'), findsNothing);
      expect(tester.takeException(), isNull);
    });

    testWidgets('récapitulatif : la règle de la remise suit la ligne « non payées », avant les paiements', (
      tester,
    ) async {
      await toRecap(tester);

      final double unpaid = top(tester, find.text(fr.closeRecapUnpaid));
      final double note = top(tester, find.text(fr.closeRecapUnpaidNote));
      final double cash = top(tester, find.text(fr.closeRecapCash));
      expect(note, greaterThan(unpaid));
      expect(note, lessThan(cash), reason: 'la note est juste sous la ligne qu’elle explique');
      expect(find.text(fr.closeRecapHandoverAuto), findsNothing);
    });

    testWidgets('récapitulatif : une ombre signale la suite sous le pli, elle disparaît en bout de zone', (
      tester,
    ) async {
      await toRecap(tester);

      final ScrollableState scroller = tester.state<ScrollableState>(
        find.descendant(of: find.byType(ServiceScaffold), matching: find.byType(Scrollable)).first,
      );
      expect(scroller.position.maxScrollExtent, greaterThan(0), reason: 'le récapitulatif dépasse le pli');
      expect(find.byKey(const ValueKey<String>('scroll-hint')), findsOneWidget);

      scroller.position.jumpTo(scroller.position.maxScrollExtent);
      await tester.pump();
      await tester.pump();

      expect(find.byKey(const ValueKey<String>('scroll-hint')), findsNothing);
    });

    testWidgets('toutes payées : la ligne « non payées » vaut 0 et se distingue de l’autre cas', (tester) async {
      close.answer = (int km) => ShiftClosed(demoSummary(unpaid: 0));
      await toRecap(tester);

      expect(find.text(fr.closeRecapUnpaid), findsOneWidget);
      expect(find.text('0'), findsOneWidget);
      expect(find.text(fr.closeRecapHandoverAuto), findsOneWidget);
    });

    testWidgets('refus Wave : cause, consigne en graisse normale, ligne verte, puis la référence', (tester) async {
      close.answer = (int km) => const CloseRefused(CloseFailure.wavePaymentPending, traceId: 'DEMO-TRACE-9');
      await pumpAvailable(tester);
      await toOdometer(tester);
      await validate(tester, '12538');

      final double cause = top(tester, find.text(fr.closeFailureWavePaymentPending));
      final double hint = top(tester, find.text(fr.closeRefusedWaveHint));
      final double green = top(tester, find.text(fr.closeRefusedStaysOpen));
      final double trace = top(tester, find.text(fr.serviceTrace('DEMO-TRACE-9')));
      expect(cause, lessThan(hint));
      expect(hint, lessThan(green));
      expect(green, lessThan(trace), reason: 'la référence pour le support est en dernier');
      expect(tester.widget<Text>(find.text(fr.closeRefusedWaveHint)).style?.fontWeight, FontWeight.w400);
    });

    testWidgets('refus au renvoi : cause, consigne, ligne verte, puis la référence', (tester) async {
      close.answer = (int km) => const CloseQueued('k1');
      await pumpAvailable(tester);
      await toOdometer(tester);
      await validate(tester, '12538');
      close.emit('k1', const CloseRefused(CloseFailure.wavePaymentPending, traceId: 'DEMO-TRACE-10'));
      await tester.pumpAndSettle();

      final double cause = top(tester, find.text(fr.closeFailureWavePaymentPending));
      final double hint = top(tester, find.text(fr.closeRefusedWaveHint));
      final double green = top(tester, find.text(fr.closeRefusedStaysOpen));
      final double trace = top(tester, find.text(fr.serviceTrace('DEMO-TRACE-10')));
      expect(cause, lessThan(hint));
      expect(hint, lessThan(green));
      expect(green, lessThan(trace));
    });

    testWidgets('relevé de fin refusé : le pavé tient sans défiler, touches de 56 dp au moins', (tester) async {
      close.answer = (int km) => const CloseRefused(CloseFailure.odometerInvalid);
      await pumpAvailable(tester);
      await toOdometer(tester);
      await validate(tester, '12400');

      final Finder message = find.text(fr.closeFailureOdometerInvalid('12\u00a0486\u00a0km'));
      expect(message, findsOneWidget);
      expect(
        fr.closeFailureOdometerInvalid('12\u00a0486\u00a0km'),
        contains('prévenez le gestionnaire'),
        reason: 'l’issue suit la règle',
      );
      expect(tester.widget<Text>(message).style?.fontSize, greaterThanOrEqualTo(13));
      // Le message donne la valeur de référence : le rappel sous le titre est masqué.
      expect(find.text(fr.closeOdometerStart('12\u00a0486\u00a0km')), findsNothing);
      expect(find.textContaining('Dernier relevé'), findsNothing);
      expect(tester.getSize(find.byKey(const ValueKey<String>('touche-5'))).height, greaterThanOrEqualTo(56));
      final ScrollableState scroller = tester.state<ScrollableState>(
        find.descendant(of: find.byType(ServiceScaffold), matching: find.byType(Scrollable)).first,
      );
      expect(scroller.position.maxScrollExtent, 0, reason: 'le pavé et le message tiennent sans défiler');
      expect(tester.getSize(button(fr.serviceOdometerValidate)).height, greaterThanOrEqualTo(72));
      expect(tester.getSize(button(fr.serviceCloseBackToService)).height, greaterThanOrEqualTo(64));
    });

    testWidgets('« Revenir au service » (principal) et « Actualiser » (secondaire) sur la fermeture enregistrée', (
      tester,
    ) async {
      close.answer = (int km) => const CloseQueued('k1');
      await pumpAvailable(tester);
      await toOdometer(tester);
      await validate(tester, '12538');

      expect(tester.getSize(button(fr.serviceCloseBackToService)).height, greaterThanOrEqualTo(72));
      expect(tester.getSize(button(fr.serviceRefresh)).height, greaterThanOrEqualTo(64));
      expect(top(tester, button(fr.serviceCloseBackToService)), lessThan(top(tester, button(fr.serviceRefresh))));

      await tester.tap(button(fr.serviceCloseBackToService));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(close.closedWith, <int>[12538], reason: 'rien n’est annulé ni renvoyé');

      // « Fermer mon service » rouvre l'attente, sans seconde fermeture.
      await tester.tap(button(fr.serviceCloseShift));
      await tester.pumpAndSettle();
      expect(find.text(fr.closeQueuedTitle), findsOneWidget);
      expect(close.closedWith, <int>[12538]);
    });

    testWidgets('« Fermeture non envoyée » : icône noire sur jaune clair, pas rouge', (tester) async {
      close.answer = (int km) => const CloseQueued('k1');
      await pumpAvailable(tester);
      await toOdometer(tester);
      await validate(tester, '12538');
      close
        ..pendingKey = null
        ..summary = demoOpenSummary();
      await tester.tap(button(fr.serviceRefresh));
      await tester.pumpAndSettle();

      expect(find.text(fr.closeExpiredTitle), findsOneWidget);
      final Icon icon = tester.widget<Icon>(
        find.descendant(of: find.byType(ServiceRoundIcon), matching: find.byType(Icon)),
      );
      expect(icon.color, FidjuColors.black);
    });
  });

  group('accessibilité et textes', () {
    for (final double scale in <double>[1.3, 2.0]) {
      testWidgets('aucun débordement à ${(scale * 100).round()} % de taille de texte', (tester) async {
        await pumpAvailable(tester, textScale: scale);
        expect(tester.takeException(), isNull);
        await tester.tap(button(fr.serviceCloseShift), warnIfMissed: false);
        await tester.pumpAndSettle();
        expect(tester.takeException(), isNull);
        expect(find.byType(ServiceButton), findsWidgets);
      });
    }

    testWidgets('récapitulatif à 130 % : « Terminer » reste de 72 dp', (tester) async {
      await pumpAvailable(tester, textScale: 1.3);
      await tester.tap(button(fr.serviceCloseShift));
      await tester.pumpAndSettle();
      await typeKm(tester, '12538');
      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pumpAndSettle();

      expect(tester.getSize(button(fr.closeFinish)).height, greaterThanOrEqualTo(72));
      expect(tester.takeException(), isNull);
    });

    test('les textes de fermeture disent « téléphone », jamais « tablette » (ADR 0058)', () {
      final Map<String, Object?> arb =
          jsonDecode(File('lib/l10n/app_fr.arb').readAsStringSync()) as Map<String, Object?>;
      final Iterable<MapEntry<String, Object?>> texts = arb.entries.where(
        (MapEntry<String, Object?> e) => (e.key.startsWith('close') || e.key.startsWith('serviceClose')) && e.value is String,
      );
      expect(texts, isNotEmpty);
      for (final MapEntry<String, Object?> entry in texts) {
        expect((entry.value! as String).toLowerCase(), isNot(contains('tablette')), reason: entry.key);
      }
      expect(fr.closeSignedOutHint.toLowerCase(), contains('téléphone'));
    });

    test('chaque raison de refus de fermeture a son texte français', () {
      for (final CloseFailure failure in CloseFailure.values) {
        final String text = closeFailureText(fr, CloseState(shift: demoShift()).copyWith(failure: failure));
        expect(text, isNotEmpty, reason: failure.name);
        expect(text.toLowerCase(), isNot(contains('tablette')), reason: failure.name);
      }
    });
  });
}
