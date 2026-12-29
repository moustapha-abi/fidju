import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/alert/alert_controller.dart';
import 'package:passager/features/alert/alert_gateway.dart';
import 'package:passager/features/alert/alert_models.dart';
import 'package:passager/features/alert/alert_sent_screen.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../../support/capture_fonts.dart';
import '../ride/order/support.dart' show FakeSession, pumpFrames;
import '../ride/tracking/support.dart';
import 'alert_fakes.dart';

void main() {
  final AppLocalizations fr = frTexts();
  late FakeAlertGateway gateway;

  // Vraie police Outfit : les tests utilisent sinon Ahem, dont chaque lettre est aussi
  // large que le corps (à 200 %, la raison d'indisponibilité y prendrait presque toute la
  // hauteur de l'écran, loin de la réalité). Les mesures « atteignable au bas » portent sur la vraie mise
  // en page.
  setUpAll(loadCaptureFonts);

  setUp(() => gateway = FakeAlertGateway());

  const ValueKey<String> reasonKey = ValueKey<String>('alert-send-reason');
  final Finder inactiveSend = find.descendant(
    of: find.byKey(const ValueKey<String>('alert-send')),
    matching: find.byType(TextButton),
  );

  Finder dialogText(String text) =>
      find.descendant(of: find.byKey(const ValueKey<String>('alert-dialog')), matching: find.text(text));

  group('bouton Alerte du suivi', () {
    for (final String status in <String>['ACCEPTEE', 'SUR_PLACE', 'EN_COURSE']) {
      testWidgets('visible en $status, rouge, libellé blanc, 48 dp au moins', (
        WidgetTester tester,
      ) async {
        await pumpAlertTracking(tester, gateway: gateway, status: status);

        expect(find.byKey(alertButtonKey), findsOneWidget);
        expect(find.text(fr.alertButton), findsOneWidget);
        final TextButton button = tester.widget<TextButton>(
          find.descendant(of: find.byKey(alertButtonKey), matching: find.byType(TextButton)),
        );
        expect(button.style!.backgroundColor!.resolve(<WidgetState>{}), FidjuColors.red);
        expect(button.style!.foregroundColor!.resolve(<WidgetState>{}), FidjuColors.white);
        final Size size = tester.getSize(find.descendant(
          of: find.byKey(alertButtonKey),
          matching: find.byType(TextButton),
        ));
        expect(size.height, greaterThanOrEqualTo(48));
        expect(size.width, greaterThanOrEqualTo(48));
        // Rien ne part tant que le passager n'a pas confirmé.
        expect(gateway.sent, isEmpty);
      });
    }

    for (final String status in <String>[
      'DEMANDEE',
      'RECHERCHE',
      'DISPATCH_OPERATEUR',
      'TERMINEE',
      'PAYEE',
      'ANNULEE',
    ]) {
      testWidgets('absent en $status', (WidgetTester tester) async {
        await pumpAlertTracking(tester, gateway: gateway, status: status);

        expect(find.byKey(alertButtonKey), findsNothing);
        expect(find.text(fr.alertButton), findsNothing);
      });
    }

    testWidgets('disparaît quand la course n\'est plus active', (WidgetTester tester) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(status: 'EN_COURSE', revision: 3, driver: driverJson()),
          trackedRideJson(status: 'TERMINEE', revision: 4),
        ]);
      await pumpAlertTracking(tester, gateway: gateway, backend: backend);
      expect(find.byKey(alertButtonKey), findsOneWidget);

      await elapse(tester, pollInterval);

      expect(find.byKey(alertButtonKey), findsNothing);
    });
  });

  group('confirmation', () {
    testWidgets('s\'ouvre sans rien envoyer, avec les deux choix', (WidgetTester tester) async {
      await pumpAlertTracking(tester, gateway: gateway);

      await openAlert(tester);

      expect(find.byKey(const ValueKey<String>('alert-dialog')), findsOneWidget);
      expect(dialogText(fr.alertConfirmTitle), findsOneWidget);
      expect(dialogText(fr.alertConfirmText), findsOneWidget);
      expect(find.byKey(const ValueKey<String>('alert-send')), findsOneWidget);
      expect(find.text(fr.alertSend), findsOneWidget);
      expect(find.text(fr.alertCancel), findsOneWidget);
      expect(gateway.sent, isEmpty);
      // Le texte ne promet aucun rappel.
      expect(find.textContaining('rappel'), findsNothing);
    });

    testWidgets('« Annuler » ferme la fenêtre sans aucun appel', (WidgetTester tester) async {
      await pumpAlertTracking(tester, gateway: gateway);
      await openAlert(tester);

      await tapInDialog(tester, 'alert-cancel');

      expect(find.byKey(const ValueKey<String>('alert-dialog')), findsNothing);
      expect(find.byType(AlertSentScreen), findsNothing);
      expect(find.byKey(alertButtonKey), findsOneWidget);
      expect(gateway.sent, isEmpty);
    });

    testWidgets('sans réseau : « Oui, envoyer l\'alerte » est inactif et le dit', (
      WidgetTester tester,
    ) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpAlertTracking(tester, gateway: gateway, network: network);

      await openAlert(tester);

      expect(tester.widget<TextButton>(inactiveSend).onPressed, isNull);
      expect(find.text(fr.alertOfflineReason), findsOneWidget);
      // La raison se lit à 16 px au moins (charte), pas à la taille du composant partagé.
      expect(tester.widget<Text>(find.byKey(reasonKey)).style!.fontSize, greaterThanOrEqualTo(16));
      // Aucune promesse d'envoi ultérieur.
      expect(find.textContaining('partira'), findsNothing);
      expect(find.textContaining('retour du réseau'), findsNothing);
      expect(gateway.sent, isEmpty);

      // Annuler reste possible.
      await tapInDialog(tester, 'alert-cancel');
      expect(find.byKey(const ValueKey<String>('alert-dialog')), findsNothing);
    });

    testWidgets('le retour du réseau réactive l\'envoi', (WidgetTester tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpAlertTracking(tester, gateway: gateway, network: network);
      await openAlert(tester);

      network.changes.add(true);
      await pumpFrames(tester);

      final FidjuButton send = tester.widget<FidjuButton>(
        find.byKey(const ValueKey<String>('alert-send')),
      );
      expect(send.onPressed, isNotNull);
      expect(find.text(fr.alertOfflineReason), findsNothing);
    });

    testWidgets('pendant l\'envoi : bouton occupé, un second toucher est ignoré', (
      WidgetTester tester,
    ) async {
      gateway.gate = Completer<void>();
      await pumpAlertTracking(tester, gateway: gateway);
      await openAlert(tester);

      await tapInDialog(tester, 'alert-send');

      expect(find.text(fr.alertSending), findsOneWidget);
      expect(find.byKey(const ValueKey<String>('alert-cancel')), findsNothing);
      expect(tester.widget<TextButton>(inactiveSend).onPressed, isNull);
      expect(find.byType(AlertSentScreen), findsNothing);
      expect(gateway.sent, hasLength(1));

      gateway.gate!.complete();
      await pumpFrames(tester);
      expect(find.byType(AlertSentScreen), findsOneWidget);
      expect(gateway.sent, hasLength(1));
    });
  });

  group('fin de session pendant la fenêtre', () {
    testWidgets('la session se ferme : la fenêtre se ferme, rien n\'est envoyé', (
      WidgetTester tester,
    ) async {
      final ProviderContainer container = await pumpAlertTracking(tester, gateway: gateway);
      await openAlert(tester);
      expect(find.byKey(const ValueKey<String>('alert-dialog')), findsOneWidget);

      (container.read(sessionControllerProvider.notifier) as FakeSession).closeSession();
      await pumpFrames(tester);

      expect(find.byKey(const ValueKey<String>('alert-dialog')), findsNothing);
      expect(container.read(alertControllerProvider).rideId, isNull);
      expect(gateway.sent, isEmpty);
    });

    testWidgets('un autre compte se connecte : la fenêtre se ferme, l\'état est vidé', (
      WidgetTester tester,
    ) async {
      final ProviderContainer container = await pumpAlertTracking(tester, gateway: gateway);
      await openAlert(tester);

      (container.read(sessionControllerProvider.notifier) as FakeSession).openSession(
        userId: 'u-2',
      );
      await pumpFrames(tester);

      expect(find.byKey(const ValueKey<String>('alert-dialog')), findsNothing);
      expect(container.read(alertControllerProvider).rideId, isNull);
      expect(gateway.sent, isEmpty);
    });
  });

  group('envoi', () {
    testWidgets('201 : « Alerte envoyée », puis « Retour au suivi »', (
      WidgetTester tester,
    ) async {
      await pumpAlertTracking(tester, gateway: gateway);
      await openAlert(tester);

      await tapInDialog(tester, 'alert-send');

      expect(gateway.sent, hasLength(1));
      expect(gateway.sent.single.$1, rideId);
      expect(find.byType(AlertSentScreen), findsOneWidget);
      expect(find.text(fr.alertSentTitle), findsOneWidget);
      expect(find.text(fr.alertSentText), findsOneWidget);
      expect(find.byKey(const ValueKey<String>('alert-dialog')), findsNothing);
      // Ni « Appeler l'opérateur » ni promesse de rappel.
      expect(find.textContaining('Appeler'), findsNothing);
      expect(find.textContaining('rappel'), findsNothing);

      await tester.tap(find.byKey(const ValueKey<String>('alert-back-to-tracking')));
      await pumpFrames(tester);

      expect(find.byType(AlertSentScreen), findsNothing);
      expect(find.byKey(alertButtonKey), findsOneWidget);
    });

    testWidgets('une seconde alerte reste possible, avec une autre clé', (
      WidgetTester tester,
    ) async {
      await pumpAlertTracking(tester, gateway: gateway);
      await openAlert(tester);
      await tapInDialog(tester, 'alert-send');
      await tester.tap(find.byKey(const ValueKey<String>('alert-back-to-tracking')));
      await pumpFrames(tester);

      await openAlert(tester);
      expect(dialogText(fr.alertConfirmTitle), findsOneWidget);
      await tapInDialog(tester, 'alert-send');

      expect(find.byType(AlertSentScreen), findsOneWidget);
      expect(gateway.sent, hasLength(2));
      expect(gateway.sent[1].$2, isNot(gateway.sent[0].$2));
    });

    testWidgets('coupure : jamais « envoyée », renvoi avec la MÊME clé, sans seconde alerte', (
      WidgetTester tester,
    ) async {
      gateway.answer = () => const AlertRetry(AlertFailure.network);
      await pumpAlertTracking(tester, gateway: gateway);
      await openAlert(tester);

      await tapInDialog(tester, 'alert-send');

      expect(find.byType(AlertSentScreen), findsNothing);
      expect(find.text(fr.alertSentTitle), findsNothing);
      expect(dialogText(fr.alertUncertainTitle), findsOneWidget);
      expect(dialogText(fr.alertFailureNetwork), findsOneWidget);
      expect(find.text(fr.alertRetry), findsOneWidget);

      gateway.answer = null;
      await tapInDialog(tester, 'alert-send');

      expect(gateway.sent, hasLength(2));
      expect(gateway.sent[1].$2, gateway.sent[0].$2);
      expect(find.byType(AlertSentScreen), findsOneWidget);
    });

    testWidgets('coupure, « Retour au suivi » puis nouveau geste : la même clé repart', (
      WidgetTester tester,
    ) async {
      gateway.answer = () => const AlertRetry(AlertFailure.serverBusy);
      await pumpAlertTracking(tester, gateway: gateway);
      await openAlert(tester);
      await tapInDialog(tester, 'alert-send');
      await tapInDialog(tester, 'alert-cancel');
      expect(find.byKey(const ValueKey<String>('alert-dialog')), findsNothing);

      gateway.answer = null;
      await openAlert(tester);
      await tapInDialog(tester, 'alert-send');

      expect(gateway.sent[1].$2, gateway.sent[0].$2);
      expect(find.byType(AlertSentScreen), findsOneWidget);
    });

    testWidgets('succès hors 201 : résultat non confirmé, jamais « envoyée »', (
      WidgetTester tester,
    ) async {
      gateway.answer = () => const AlertUnconfirmed();
      await pumpAlertTracking(tester, gateway: gateway);
      await openAlert(tester);

      await tapInDialog(tester, 'alert-send');

      expect(find.byType(AlertSentScreen), findsNothing);
      expect(find.text(fr.alertSentTitle), findsNothing);
      expect(dialogText(fr.alertUncertainTitle), findsOneWidget);
      expect(dialogText(fr.alertFailureUnexpected), findsOneWidget);
    });

    testWidgets('4xx définitif : alerte non envoyée, pas de renvoi proposé', (
      WidgetTester tester,
    ) async {
      gateway.answer = () => const AlertRefused(AlertFailure.forbidden);
      await pumpAlertTracking(tester, gateway: gateway);
      await openAlert(tester);

      await tapInDialog(tester, 'alert-send');

      expect(find.byType(AlertSentScreen), findsNothing);
      expect(dialogText(fr.alertFailedTitle), findsOneWidget);
      expect(dialogText(fr.alertFailureForbidden), findsOneWidget);
      expect(find.byKey(const ValueKey<String>('alert-send')), findsNothing);
      expect(find.text(fr.alertBackToTracking), findsOneWidget);
    });

    testWidgets('409 RIDE_NOT_ACTIVE : message clair, course relue, retour au suivi', (
      WidgetTester tester,
    ) async {
      gateway.answer = () => const AlertRefused(AlertFailure.notActive);
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(status: 'EN_COURSE', revision: 3, driver: driverJson()),
          trackedRideJson(status: 'TERMINEE', revision: 4),
        ]);
      await pumpAlertTracking(tester, gateway: gateway, backend: backend);
      await openAlert(tester);
      final int readsBefore = backend.rideCalls.length;

      await tapInDialog(tester, 'alert-send');

      expect(find.byType(AlertSentScreen), findsNothing);
      expect(dialogText(fr.alertFailedTitle), findsOneWidget);
      expect(dialogText(fr.alertFailureNotActive), findsOneWidget);
      expect(find.byKey(const ValueKey<String>('alert-send')), findsNothing);
      expect(backend.rideCalls.length, greaterThan(readsBefore), reason: 'la course est relue');

      await tapInDialog(tester, 'alert-cancel');

      expect(find.byKey(const ValueKey<String>('alert-dialog')), findsNothing);
      expect(find.text(fr.trackingCompletedTitle), findsOneWidget);
      expect(find.byKey(alertButtonKey), findsNothing);
      expect(gateway.sent, hasLength(1));
    });

    testWidgets('erreur interne : rien n\'est affirmé, le renvoi reste possible', (
      WidgetTester tester,
    ) async {
      gateway.error = StateError('boum');
      await pumpAlertTracking(tester, gateway: gateway);
      await openAlert(tester);

      await tapInDialog(tester, 'alert-send');

      expect(find.byType(AlertSentScreen), findsNothing);
      expect(dialogText(fr.alertUncertainTitle), findsOneWidget);
      expect(find.byKey(const ValueKey<String>('alert-send')), findsOneWidget);
    });

    testWidgets('texte à 200 %, sans réseau : la raison et « Annuler » sont atteignables au bas', (
      WidgetTester tester,
    ) async {
      await pumpAlertTracking(
        tester,
        gateway: gateway,
        network: FakeNetworkStatus()..online = false,
        textScale: 2,
      );
      await openAlert(tester);

      await scrollAlertDialogToBottom(tester);

      expect(fitsInFrame(tester, find.text(fr.alertOfflineReason)), isTrue);
      expect(fitsInFrame(tester, find.byKey(const ValueKey<String>('alert-cancel'))), isTrue);
      expect(tester.takeException(), isNull);
    });

    testWidgets('texte à 200 % : « Annuler » est atteignable au bas de la confirmation', (
      WidgetTester tester,
    ) async {
      await pumpAlertTracking(tester, gateway: gateway, textScale: 2);
      await openAlert(tester);

      await scrollAlertDialogToBottom(tester);

      expect(fitsInFrame(tester, find.byKey(const ValueKey<String>('alert-send'))), isTrue);
      expect(fitsInFrame(tester, find.byKey(const ValueKey<String>('alert-cancel'))), isTrue);
    });

    testWidgets('texte à 200 % : la confirmation défile, les deux choix restent atteignables', (
      WidgetTester tester,
    ) async {
      await pumpAlertTracking(tester, gateway: gateway, textScale: 2);

      await openAlert(tester);
      await tapInDialog(tester, 'alert-send');

      expect(tester.takeException(), isNull);
      expect(find.byType(AlertSentScreen), findsOneWidget);
    });
  });
}
