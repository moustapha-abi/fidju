import 'dart:async';

import 'package:chauffeur/features/alert/alert_gateway.dart';
import 'package:chauffeur/features/alert/alert_models.dart';
import 'package:chauffeur/features/alert/alert_screen.dart';
import 'package:chauffeur/features/alert/alert_state.dart';
import 'package:chauffeur/features/alert/widgets/alert_button.dart';
import 'package:chauffeur/features/alert/widgets/alert_status_strip.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/features/ride/widgets/ride_scaffold.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart' show ProviderContainer, UncontrolledProviderScope;
import 'package:flutter_test/flutter_test.dart';

import 'alert_fakes.dart';

/// Bouton « Alerte » de la course et écrans de l'alerte du chauffeur (L1-SAF-01, partie
/// chauffeur 1), téléphone en portrait 360 × 800 dp.
void main() {
  final AppLocalizations fr = frTexts();

  Finder danger(String label) => find.widgetWithText(AlertDangerButton, label);
  Finder service(String label) => find.widgetWithText(ServiceButton, label);

  VoidCallback? onPressed(WidgetTester tester, Finder finder) => tester
      .widget<TextButton>(find.descendant(of: finder, matching: find.byType(TextButton)))
      .onPressed;

  /// Le bouton est entièrement dans l'écran de 360 × 800, sans défilement.
  void expectVisibleWithoutScrolling(WidgetTester tester, Finder finder, {double minHeight = 48}) {
    final Rect rect = tester.getRect(finder);
    expect(rect.top, greaterThanOrEqualTo(0));
    expect(rect.bottom, lessThanOrEqualTo(800));
    expect(rect.left, greaterThanOrEqualTo(0));
    expect(rect.right, lessThanOrEqualTo(360));
    expect(rect.height, greaterThanOrEqualTo(minHeight));
  }

  group('bouton « Alerte » de la course', () {
    testWidgets('« En course » : rouge, 64 dp, dernier bouton de l\'écran', (tester) async {
      final FakeAlertGateway gateway = FakeAlertGateway();
      await pumpAlert(tester, gateway, open: false);

      expect(danger(fr.alertButton), findsOneWidget);
      expectVisibleWithoutScrolling(tester, danger(fr.alertButton), minHeight: 64);
      final TextButton button = tester.widget<TextButton>(
        find.descendant(of: danger(fr.alertButton), matching: find.byType(TextButton)),
      );
      expect(button.style!.backgroundColor!.resolve(<WidgetState>{}), FidjuColors.red);
      expect(
        tester.getTopLeft(danger(fr.alertButton)).dy,
        greaterThan(tester.getTopLeft(find.widgetWithText(RideButton, fr.rideComplete)).dy),
        reason: '« Alerte » reste le dernier bouton',
      );
      // Il ouvre la confirmation : rien n'est envoyé au toucher.
      expect(gateway.sent, isEmpty);
    });

    for (final RideStatus status in <RideStatus>[RideStatus.accepted, RideStatus.onSite]) {
      testWidgets('absent quand la course est ${status.wire} (proposition 27 : en course seulement)', (
        tester,
      ) async {
        await pumpAlert(
          tester,
          FakeAlertGateway(),
          open: false,
          rides: FakeRideGateway(ride: demoRide(status: status)),
        );

        expect(find.byType(AlertDangerButton), findsNothing);
        expect(find.text(fr.alertButton), findsNothing);
      });
    }

    testWidgets('toucher « Alerte » ouvre la confirmation sans rien envoyer', (tester) async {
      final FakeAlertGateway gateway = FakeAlertGateway();
      await pumpAlert(tester, gateway);

      expect(find.byType(AlertScreen), findsOneWidget);
      expect(find.text(fr.alertConfirmTitle), findsOneWidget);
      expect(gateway.sent, isEmpty);
    });
  });

  group('confirmation', () {
    testWidgets('dit ce que l\'opérateur reçoit', (tester) async {
      await pumpAlert(tester, FakeAlertGateway());

      expect(find.text(fr.alertConfirmTitle), findsOneWidget);
      expect(find.text(fr.alertConfirmText), findsOneWidget);
      // La confirmation ne nomme pas la position (jointe quand elle est connue) : écran inchangé.
      expect(find.textContaining('position'), findsNothing);
      expect(find.text(fr.alertReceivesRide), findsOneWidget);
      expect(find.text(fr.alertReceivesPeople), findsOneWidget);
      expect(find.text(fr.alertOfflineBanner), findsNothing);
      expect(find.text(fr.alertOfflineReason), findsNothing);
    });

    testWidgets('course hélée : « Vous » seul, aucun passager n\'est nommé', (tester) async {
      await pumpHailedAlert(tester, FakeAlertGateway());

      expect(find.text(fr.alertConfirmTitle), findsOneWidget);
      expect(find.text(fr.alertReceivesDriverOnly), findsOneWidget);
      expect(find.text(fr.alertReceivesRide), findsOneWidget);
      expect(find.text(fr.alertReceivesPeople), findsNothing);
      expect(find.textContaining('passager'), findsNothing);
    });

    testWidgets('course attribuée : « Vous et le passager »', (tester) async {
      await pumpAlert(tester, FakeAlertGateway());

      expect(find.text(fr.alertReceivesPeople), findsOneWidget);
      expect(find.text(fr.alertReceivesDriverOnly), findsNothing);
    });

    testWidgets('« Envoyer l\'alerte » : 96 dp, visible sans défiler ; « Annuler » : 64 dp', (
      tester,
    ) async {
      await pumpAlert(tester, FakeAlertGateway());

      expectVisibleWithoutScrolling(tester, danger(fr.alertSend), minHeight: 96);
      expectVisibleWithoutScrolling(tester, service(fr.alertCancel), minHeight: 64);
      expect(onPressed(tester, danger(fr.alertSend)), isNotNull);
    });

    testWidgets('« Annuler » revient à la course sans rien envoyer', (tester) async {
      final FakeAlertGateway gateway = FakeAlertGateway();
      await pumpAlert(tester, gateway);

      await tester.tap(service(fr.alertCancel));
      await tester.pumpAndSettle();

      expectOnRide(fr);
      expect(gateway.sent, isEmpty);
    });

    testWidgets('le geste « retour » du système revient à la course sans rien envoyer', (
      tester,
    ) async {
      final FakeAlertGateway gateway = FakeAlertGateway();
      await pumpAlert(tester, gateway);

      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();

      expectOnRide(fr);
      expect(gateway.sent, isEmpty);
    });

    testWidgets('texte à 130 % : le bouton d\'envoi reste visible et touchable', (tester) async {
      await pumpAlert(tester, FakeAlertGateway(), textScale: 1.3);

      expect(tester.takeException(), isNull);
      expectVisibleWithoutScrolling(tester, danger(fr.alertSend), minHeight: 96);
    });
  });

  group('texte de la confirmation selon l\'origine de la course (reprise, L1-SAF-01)', () {
    const NetworkUnavailable offline = NetworkUnavailable(NetworkFailure.unreachable);

    for (final (RideOrigin origin, bool hailedText) in <(RideOrigin, bool)>[
      (RideOrigin.hailed, true),
      (RideOrigin.app, false),
      (RideOrigin.dispatcher, false),
    ]) {
      final String texte = hailedText ? '« Vous » seul' : '« Vous et le passager »';

      testWidgets('${origin.name}, lue par le cœur, sans drapeau : $texte', (tester) async {
        await pumpAlert(
          tester,
          FakeAlertGateway(),
          rides: FakeRideGateway(
            ride: demoRide(status: RideStatus.inProgress, revision: 4, origin: origin),
          ),
        );

        expect(find.text(fr.alertReceivesDriverOnly), hailedText ? findsOneWidget : findsNothing);
        expect(find.text(fr.alertReceivesPeople), hailedText ? findsNothing : findsOneWidget);
      });

      testWidgets('${origin.name}, reprise hors réseau, sans drapeau : $texte', (tester) async {
        final DriverRide resumed = demoRide(
          status: RideStatus.inProgress,
          revision: 4,
          origin: origin,
        );
        await pumpAlert(
          tester,
          FakeAlertGateway(),
          rides: FakeRideGateway(ride: resumed)..loadError = offline,
          initialRide: resumed,
        );

        expect(find.text(fr.alertReceivesDriverOnly), hailedText ? findsOneWidget : findsNothing);
        expect(find.text(fr.alertReceivesPeople), hailedText ? findsNothing : findsOneWidget);
      });
    }

    testWidgets('origine absente, sans drapeau : « Vous et le passager » (comportement d\'avant)', (
      tester,
    ) async {
      await pumpAlert(
        tester,
        FakeAlertGateway(),
        rides: FakeRideGateway(
          ride: demoRide(status: RideStatus.inProgress, revision: 4, origin: null),
        ),
      );

      expect(find.text(fr.alertReceivesPeople), findsOneWidget);
      expect(find.text(fr.alertReceivesDriverOnly), findsNothing);
    });

    testWidgets('origine absente, drapeau posé par l\'écran « Course hélée » : « Vous » seul', (
      tester,
    ) async {
      await pumpAlert(
        tester,
        FakeAlertGateway(),
        hailed: true,
        rides: FakeRideGateway(
          ride: demoRide(status: RideStatus.inProgress, revision: 4, origin: null),
        ),
      );

      expect(find.text(fr.alertReceivesDriverOnly), findsOneWidget);
      expect(find.text(fr.alertReceivesPeople), findsNothing);
    });

    testWidgets('origine connue et drapeau contradictoires : l\'origine du cœur prime', (
      tester,
    ) async {
      await pumpAlert(
        tester,
        FakeAlertGateway(),
        hailed: true,
        rides: FakeRideGateway(
          ride: demoRide(status: RideStatus.inProgress, revision: 4, origin: RideOrigin.app),
        ),
      );

      expect(find.text(fr.alertReceivesPeople), findsOneWidget);
      expect(find.text(fr.alertReceivesDriverOnly), findsNothing);
    });

    testWidgets('l\'origine arrive écran d\'alerte ouvert : le texte passe à « Vous » seul', (
      tester,
    ) async {
      final ProviderContainer container = await pumpAlert(
        tester,
        FakeAlertGateway(),
        rides: FakeRideGateway(
          ride: demoRide(status: RideStatus.inProgress, revision: 4, origin: null),
        ),
      );
      expect(find.text(fr.alertReceivesPeople), findsOneWidget);

      container
          .read(rideControllerProvider.notifier)
          .onLiveRide(
            demoRide(status: RideStatus.inProgress, revision: 5, origin: RideOrigin.hailed),
          );
      await tester.pumpAndSettle();

      expect(find.byType(AlertScreen), findsOneWidget);
      expect(find.text(fr.alertReceivesDriverOnly), findsOneWidget);
      expect(find.text(fr.alertReceivesPeople), findsNothing);
    });

    testWidgets('un message direct sans origine, écran ouvert, ne rend pas le « passager »', (
      tester,
    ) async {
      final ProviderContainer container = await pumpAlert(
        tester,
        FakeAlertGateway(),
        rides: FakeRideGateway(
          ride: demoRide(status: RideStatus.inProgress, revision: 4, origin: RideOrigin.hailed),
        ),
      );
      expect(find.text(fr.alertReceivesDriverOnly), findsOneWidget);

      container
          .read(rideControllerProvider.notifier)
          .onLiveRide(demoRide(status: RideStatus.inProgress, revision: 5, origin: null));
      await tester.pumpAndSettle();

      expect(find.text(fr.alertReceivesDriverOnly), findsOneWidget);
      expect(find.text(fr.alertReceivesPeople), findsNothing);
    });
  });

  group('envoi', () {
    testWidgets('« Envoyer l\'alerte » : « Alerte envoyée » sur la réponse du cœur', (tester) async {
      final FakeAlertGateway gateway = FakeAlertGateway();
      await pumpAlert(tester, gateway);

      await tester.tap(danger(fr.alertSend));
      await tester.pumpAndSettle();

      expect(gateway.sent, hasLength(1));
      expect(find.text(fr.alertSentPill), findsOneWidget);
      expect(find.text(fr.alertSentTitle), findsOneWidget);
      expect(find.text(fr.alertSentText), findsOneWidget);
      // Ne promet aucun rappel et n'offre pas d'appel (partie suivante).
      expect(find.textContaining('vous appelle'), findsNothing);
      expect(find.textContaining('Appeler'), findsNothing);
      expectVisibleWithoutScrolling(tester, find.widgetWithText(RideButton, fr.alertBackToRide), minHeight: 64);
    });

    testWidgets('pendant l\'envoi : bouton inactif, « Annuler » inactif, pas encore « envoyée »', (
      tester,
    ) async {
      final FakeAlertGateway gateway = FakeAlertGateway()..gate = Completer<void>();
      await pumpAlert(tester, gateway);

      await tester.tap(danger(fr.alertSend));
      await tester.pump(const Duration(milliseconds: 200));

      expect(danger(fr.alertSending), findsOneWidget);
      expect(onPressed(tester, danger(fr.alertSending)), isNull);
      expect(onPressed(tester, service(fr.alertCancel)), isNull);
      expect(find.text(fr.alertSentPill), findsNothing);

      gateway.gate!.complete();
      await tester.pumpAndSettle();
      expect(find.text(fr.alertSentPill), findsOneWidget);
    });

    testWidgets('un double toucher n\'envoie qu\'une alerte', (tester) async {
      final FakeAlertGateway gateway = FakeAlertGateway()..gate = Completer<void>();
      await pumpAlert(tester, gateway);

      await tester.tap(danger(fr.alertSend));
      await tester.pump();
      await tester.tap(find.byType(AlertDangerButton).first, warnIfMissed: false);
      await tester.pump();

      expect(gateway.sent, hasLength(1));
      gateway.gate!.complete();
      await tester.pumpAndSettle();
      expect(gateway.sent, hasLength(1));
    });

    testWidgets('« Revenir à la course » ferme l\'écran ; la course est inchangée', (tester) async {
      await pumpAlert(tester, FakeAlertGateway());
      await tester.tap(danger(fr.alertSend));
      await tester.pumpAndSettle();

      await tester.tap(find.widgetWithText(RideButton, fr.alertBackToRide));
      await tester.pumpAndSettle();

      expectOnRide(fr);
      // Le bouton Alerte est inchangé (proposition 28 : question ouverte).
      expect(danger(fr.alertButton), findsOneWidget);
    });
  });

  group('erreurs', () {
    testWidgets('409 RIDE_NOT_ACTIVE : « non envoyée », jamais « envoyée », pas de renvoi', (
      tester,
    ) async {
      final FakeAlertGateway gateway = FakeAlertGateway()
        ..answer = (() => const AlertRefused(AlertFailure.notActive, traceId: 'tr-409'));
      await pumpAlert(tester, gateway);

      await tester.tap(danger(fr.alertSend));
      await tester.pumpAndSettle();

      expect(find.text(fr.alertFailedTitle), findsOneWidget);
      expect(find.text(fr.alertFailureNotActive), findsOneWidget);
      expect(find.text(fr.serviceTrace('tr-409')), findsOneWidget);
      expect(find.text(fr.alertSentPill), findsNothing);
      expect(find.text(fr.alertRetry), findsNothing);
      expect(service(fr.alertBackToRide), findsOneWidget);
    });

    for (final (failure, text) in <(AlertFailure, String Function(AppLocalizations))>[
      (AlertFailure.forbidden, (AppLocalizations l) => l.alertFailureForbidden),
      (AlertFailure.sessionRequired, (AppLocalizations l) => l.alertFailureSessionRequired),
      (AlertFailure.notFound, (AppLocalizations l) => l.alertFailureNotFound),
      (AlertFailure.refused, (AppLocalizations l) => l.alertFailureRefused),
    ]) {
      testWidgets('refus ${failure.name} : le message dit que l\'alerte n\'est pas partie', (
        tester,
      ) async {
        final FakeAlertGateway gateway = FakeAlertGateway()..answer = (() => AlertRefused(failure));
        await pumpAlert(tester, gateway);

        await tester.tap(danger(fr.alertSend));
        await tester.pumpAndSettle();

        expect(find.text(fr.alertFailedTitle), findsOneWidget);
        expect(find.text(text(fr)), findsOneWidget);
        expect(find.text(fr.alertSentPill), findsNothing);
        expect(find.text(fr.alertRetry), findsNothing);
      });
    }

    testWidgets('succès hors 201 : « envoi non confirmé », « Réessayer » crée une nouvelle demande', (
      tester,
    ) async {
      final FakeAlertGateway gateway = FakeAlertGateway()..answer = (() => const AlertUnconfirmed());
      await pumpAlert(tester, gateway);

      await tester.tap(danger(fr.alertSend));
      await tester.pumpAndSettle();

      expect(find.text(fr.alertUncertainTitle), findsOneWidget);
      expect(find.text(fr.alertFailureUnexpected), findsOneWidget);
      expect(find.text(fr.alertSentPill), findsNothing);
      expectVisibleWithoutScrolling(tester, service(fr.alertRetry), minHeight: 72);

      gateway.answer = null;
      await tester.tap(service(fr.alertRetry));
      await tester.pumpAndSettle();

      expect(gateway.sent, hasLength(2));
      expect(find.text(fr.alertSentPill), findsOneWidget);
    });

    testWidgets('« Revenir à la course » après un envoi non confirmé ne renvoie rien', (tester) async {
      final FakeAlertGateway gateway = FakeAlertGateway()..answer = (() => const AlertUnconfirmed());
      await pumpAlert(tester, gateway);
      await tester.tap(danger(fr.alertSend));
      await tester.pumpAndSettle();

      await tester.tap(service(fr.alertBackToRide));
      await tester.pumpAndSettle();

      expectOnRide(fr);
      expect(gateway.sent, hasLength(1));
    });

    testWidgets('erreur interne : rien n\'est affirmé', (tester) async {
      final FakeAlertGateway gateway = FakeAlertGateway()..error = StateError('boum');
      await pumpAlert(tester, gateway);

      await tester.tap(danger(fr.alertSend));
      await tester.pumpAndSettle();

      expect(find.text(fr.alertFailureUnexpected), findsOneWidget);
      expect(find.text(fr.alertSentPill), findsNothing);
    });
  });

  group('sans réseau : l\'alerte est gardée sur le téléphone', () {
    testWidgets('confirmation : bandeau, raison écrite, « Envoyer l\'alerte » reste actif', (tester) async {
      final FakeAlertGateway gateway = FakeAlertGateway();
      await pumpAlert(tester, gateway, network: FakeNetworkStatus()..online = false);

      expect(find.text(fr.alertOfflineBanner), findsOneWidget);
      expect(find.text(fr.alertOfflineReason), findsOneWidget);
      // Le texte ne dit plus que l'alerte n'est pas gardée : elle l'est.
      expect(find.textContaining('pas gardée'), findsNothing);
      expect(find.textContaining('mise en file'), findsOneWidget);
      expect(onPressed(tester, danger(fr.alertSend)), isNotNull);
      expectVisibleWithoutScrolling(tester, danger(fr.alertSend), minHeight: 96);
    });

    testWidgets('« Annuler » sans réseau revient à la course sans rien enregistrer', (tester) async {
      final FakeAlertGateway gateway = FakeAlertGateway();
      await pumpAlert(tester, gateway, network: FakeNetworkStatus()..online = false);

      await tester.tap(service(fr.alertCancel));
      await tester.pumpAndSettle();

      expectOnRide(fr);
      expect(gateway.sent, isEmpty);
    });

    testWidgets('envoi sans réseau : « en attente d\'envoi », jamais « envoyée », pas d\'appel', (tester) async {
      final FakeAlertGateway gateway = FakeAlertGateway()
        ..answer = (() => const AlertQueued('cle-1'));
      await pumpAlert(tester, gateway, network: FakeNetworkStatus()..online = false);

      await tester.tap(danger(fr.alertSend));
      await tester.pumpAndSettle();

      expect(gateway.created, hasLength(1));
      expect(find.text(fr.alertQueuedPill), findsOneWidget);
      expect(find.text(fr.alertQueuedTitle), findsOneWidget);
      expect(find.text(fr.alertQueuedTextOffline), findsOneWidget);
      expect(find.text(fr.alertSentPill), findsNothing);
      expect(find.text(fr.alertSentTitle), findsNothing);
      expect(find.textContaining('Appel'), findsNothing);
      expect(find.textContaining('position'), findsNothing);
      expectVisibleWithoutScrolling(tester, find.widgetWithText(RideButton, fr.alertBackToRide), minHeight: 64);
    });

    testWidgets('avec réseau mais retenue par la file : même écran, texte sans « retour du réseau »', (
      tester,
    ) async {
      final FakeAlertGateway gateway = FakeAlertGateway()
        ..answer = (() => const AlertQueued('cle-1'));
      await pumpAlert(tester, gateway);

      await tester.tap(danger(fr.alertSend));
      await tester.pumpAndSettle();

      expect(find.text(fr.alertQueuedTitle), findsOneWidget);
      expect(find.text(fr.alertQueuedTextOnline), findsOneWidget);
      expect(find.text(fr.alertSentPill), findsNothing);
    });

    testWidgets('le retour du réseau puis la réponse du cœur : « Alerte envoyée » seulement alors', (
      tester,
    ) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      final FakeAlertGateway gateway = FakeAlertGateway()
        ..answer = (() => const AlertQueued('cle-1'));
      await pumpAlert(tester, gateway, network: network);
      await tester.tap(danger(fr.alertSend));
      await tester.pumpAndSettle();

      network.changes.add(true);
      await tester.pumpAndSettle();
      // Le réseau est revenu mais le cœur n'a pas encore répondu.
      expect(find.text(fr.alertQueuedTitle), findsOneWidget);
      expect(find.text(fr.alertSentPill), findsNothing);

      gateway.finish('cle-1', const AlertSent());
      await tester.pumpAndSettle();

      expect(find.text(fr.alertSentPill), findsOneWidget);
      expect(find.text(fr.alertQueuedTitle), findsNothing);
      expect(gateway.created, hasLength(1));
    });

    testWidgets('refus du cœur à l\'écran d\'attente : « non envoyée »', (tester) async {
      final FakeAlertGateway gateway = FakeAlertGateway()
        ..answer = (() => const AlertQueued('cle-1'));
      await pumpAlert(tester, gateway);
      await tester.tap(danger(fr.alertSend));
      await tester.pumpAndSettle();

      gateway.finish('cle-1', const AlertRefused(AlertFailure.notActive, traceId: 'tr-9'));
      await tester.pumpAndSettle();

      expect(find.text(fr.alertFailedTitle), findsOneWidget);
      expect(find.text(fr.alertFailureNotActive), findsOneWidget);
      expect(find.text(fr.alertSentPill), findsNothing);
    });

    testWidgets('« Revenir à la course » : l\'alerte reste gardée, le bandeau le dit sur la course', (
      tester,
    ) async {
      final FakeAlertGateway gateway = FakeAlertGateway()
        ..answer = (() => const AlertQueued('cle-1'));
      await pumpAlert(tester, gateway, network: FakeNetworkStatus()..online = false);
      await tester.tap(danger(fr.alertSend));
      await tester.pumpAndSettle();

      await tester.tap(find.widgetWithText(RideButton, fr.alertBackToRide));
      await tester.pumpAndSettle();

      expectOnRide(fr);
      expect(find.byType(AlertStatusStrip), findsOneWidget);
      expect(find.text(fr.alertQueuedTitle), findsOneWidget);
      expect(find.text(fr.alertStripQueuedText), findsOneWidget);
      expect(find.text(fr.alertSentTitle), findsNothing);
      // La course reste utilisable : « Terminer la course » et « Alerte » sont là.
      expect(find.text(fr.rideComplete), findsOneWidget);
      expect(danger(fr.alertButton), findsOneWidget);
      expect(gateway.created, hasLength(1));
    });

    testWidgets('toucher « Alerte » avec une alerte gardée : l\'état est retrouvé, aucune seconde alerte', (
      tester,
    ) async {
      final FakeAlertGateway gateway = FakeAlertGateway()
        ..answer = (() => const AlertQueued('cle-1'));
      await pumpAlert(tester, gateway);
      await tester.tap(danger(fr.alertSend));
      await tester.pumpAndSettle();
      await tester.tap(find.widgetWithText(RideButton, fr.alertBackToRide));
      await tester.pumpAndSettle();

      await tester.tap(find.widgetWithText(TextButton, fr.alertButton));
      await tester.pumpAndSettle();

      expect(find.text(fr.alertQueuedTitle), findsOneWidget);
      expect(find.text(fr.alertConfirmTitle), findsNothing);
      expect(find.text(fr.alertSend), findsNothing);
      expect(gateway.created, hasLength(1));
      expect(gateway.inQueue, hasLength(1));
    });
  });

  group('bandeau de l\'alerte sur la course', () {
    testWidgets('envoyée plus tard : « Alerte envoyée à l\'opérateur », « Compris » le retire', (
      tester,
    ) async {
      final FakeAlertGateway gateway = FakeAlertGateway()
        ..answer = (() => const AlertQueued('cle-1'));
      await pumpAlert(tester, gateway);
      await tester.tap(danger(fr.alertSend));
      await tester.pumpAndSettle();
      await tester.tap(find.widgetWithText(RideButton, fr.alertBackToRide));
      await tester.pumpAndSettle();

      gateway.finish('cle-1', const AlertSent());
      await tester.pumpAndSettle();

      expect(find.text(fr.alertSentTitle), findsOneWidget);
      expect(find.text(fr.alertQueuedTitle), findsNothing);

      await tester.tap(find.text(fr.alertStripSeen));
      await tester.pumpAndSettle();

      expect(find.byType(AlertStatusStrip), findsNothing);
    });

    testWidgets('refus définitif écran fermé : « Alerte non envoyée » et la raison, sans bloquer la course', (
      tester,
    ) async {
      final FakeAlertGateway gateway = FakeAlertGateway()
        ..answer = (() => const AlertQueued('cle-1'));
      await pumpAlert(tester, gateway);
      await tester.tap(danger(fr.alertSend));
      await tester.pumpAndSettle();
      await tester.tap(find.widgetWithText(RideButton, fr.alertBackToRide));
      await tester.pumpAndSettle();

      gateway.finish('cle-1', const AlertRefused(AlertFailure.notActive));
      await tester.pumpAndSettle();

      expect(find.text(fr.alertFailedTitle), findsOneWidget);
      expect(find.text(fr.alertFailureNotActive), findsOneWidget);
      expect(find.text(fr.alertSentTitle), findsNothing);
      expect(find.text(fr.rideComplete), findsOneWidget);
      expect(tester.widget<RideButton>(find.widgetWithText(RideButton, fr.rideComplete)).onPressed, isNotNull);
    });

    testWidgets('alerte gardée avant un redémarrage : la course le dit dès l\'ouverture', (tester) async {
      final FakeAlertGateway gateway = FakeAlertGateway()..keep(demoRideId, 'cle-1');
      await pumpAlert(tester, gateway, open: false);

      expect(find.byType(AlertStatusStrip), findsOneWidget);
      expect(find.text(fr.alertQueuedTitle), findsOneWidget);
      expect(find.text(fr.alertSentTitle), findsNothing);
    });

    testWidgets('sans alerte, pas de bandeau', (tester) async {
      await pumpAlert(tester, FakeAlertGateway(), open: false);

      expect(find.byType(AlertStatusStrip), findsNothing);
    });

    testWidgets('« Compris » fait au moins 48 dp', (tester) async {
      final FakeAlertGateway gateway = FakeAlertGateway()
        ..answer = (() => const AlertQueued('cle-1'));
      await pumpAlert(tester, gateway);
      await tester.tap(danger(fr.alertSend));
      await tester.pumpAndSettle();
      await tester.tap(find.widgetWithText(RideButton, fr.alertBackToRide));
      await tester.pumpAndSettle();
      gateway.finish('cle-1', const AlertSent());
      await tester.pumpAndSettle();

      final Rect rect = tester.getRect(find.widgetWithText(TextButton, fr.alertStripSeen));
      expect(rect.height, greaterThanOrEqualTo(48));
      expect(rect.width, greaterThanOrEqualTo(48));
    });
  });

  group('relecture design : bandeau, ordre, textes', () {
    Future<ProviderContainer> queuedBackOffline(WidgetTester tester, FakeRideGateway rides) async {
      final FakeAlertGateway gateway = FakeAlertGateway()
        ..answer = (() => const AlertQueued('cle-1'));
      final ProviderContainer container = await pumpAlert(
        tester,
        gateway,
        rides: rides,
        network: FakeNetworkStatus()..online = false,
      );
      await tester.tap(danger(fr.alertSend));
      await tester.pumpAndSettle();
      await tester.tap(find.widgetWithText(RideButton, fr.alertBackToRide));
      await tester.pumpAndSettle();
      rides.loadError = const NetworkUnavailable(NetworkFailure.timeout);
      await container.read(rideControllerProvider.notifier).reload();
      await tester.pumpAndSettle();
      return container;
    }

    testWidgets('course hors réseau : le bandeau d\'alerte est AU-DESSUS de « Hors réseau »', (tester) async {
      await queuedBackOffline(
        tester,
        FakeRideGateway(ride: demoRide(status: RideStatus.inProgress, revision: 4)),
      );

      expect(find.text(fr.rideOfflineBanner), findsOneWidget);
      expect(find.byType(AlertStatusStrip), findsOneWidget);
      expect(
        tester.getTopLeft(find.byType(AlertStatusStrip)).dy,
        lessThan(tester.getTopLeft(find.text(fr.rideOfflineBanner)).dy),
      );
    });

    testWidgets('bandeau d\'alerte affiché : la course a l\'indice de défilement', (tester) async {
      await pumpAlert(tester, FakeAlertGateway()..keep(demoRideId, 'cle-1'), open: false);

      expect(find.byType(AlertStatusStrip), findsOneWidget);
      expect(tester.widget<RideScaffold>(find.byType(RideScaffold)).scrollHint, isTrue);
    });

    testWidgets('sans bandeau d\'alerte : pas d\'indice imposé', (tester) async {
      await pumpAlert(tester, FakeAlertGateway(), open: false);

      expect(tester.widget<RideScaffold>(find.byType(RideScaffold)).scrollHint, isFalse);
    });

    testWidgets('sans réseau : la confirmation dit « recevra » sans « aussitôt »', (tester) async {
      await pumpAlert(tester, FakeAlertGateway(), network: FakeNetworkStatus()..online = false);

      expect(find.text(fr.alertConfirmTextOffline), findsOneWidget);
      expect(find.text(fr.alertConfirmText), findsNothing);
      expect(fr.alertConfirmTextOffline, isNot(contains('aussitôt')));
      expect(fr.alertConfirmText, contains('aussitôt'));
    });

    testWidgets('en attente : « Gardez le téléphone allumé. » sur l\'écran hors réseau et sur le bandeau', (
      tester,
    ) async {
      final FakeAlertGateway gateway = FakeAlertGateway()
        ..answer = (() => const AlertQueued('cle-1'));
      await pumpAlert(tester, gateway, network: FakeNetworkStatus()..online = false);
      await tester.tap(danger(fr.alertSend));
      await tester.pumpAndSettle();
      expect(find.text(fr.alertQueuedTextOffline), findsOneWidget);
      expect(fr.alertQueuedTextOffline, endsWith('Gardez le téléphone allumé.'));
      expect(fr.alertQueuedTextOnline, isNot(contains('Gardez')));

      await tester.tap(find.widgetWithText(RideButton, fr.alertBackToRide));
      await tester.pumpAndSettle();
      expect(fr.alertStripQueuedText, endsWith('Gardez le téléphone allumé.'));
      expect(find.text(fr.alertStripQueuedText), findsOneWidget);
    });

    testWidgets('envoi non confirmé sur la course : le bandeau invite à toucher « Alerte »', (tester) async {
      // Gardée sur le téléphone, écran fermé ; l'issue de l'envoi tardif est inconnue.
      final FakeAlertGateway gateway = FakeAlertGateway()
        ..answer = (() => const AlertQueued('cle-1'));
      await pumpAlert(tester, gateway);
      await tester.tap(danger(fr.alertSend));
      await tester.pumpAndSettle();
      await tester.tap(find.widgetWithText(RideButton, fr.alertBackToRide));
      await tester.pumpAndSettle();
      gateway.finish('cle-1', const AlertUnconfirmed());
      await tester.pumpAndSettle();

      expect(find.text(fr.alertStripUnconfirmed), findsOneWidget);
      expect(fr.alertStripUnconfirmed, contains('\u00a0Alerte\u00a0'));
      expect(danger(fr.alertButton), findsOneWidget, reason: 'le bouton cité est bien là');
    });

    for (final bool canResend in <bool>[true, false]) {
      testWidgets('bandeau « non confirmé », bouton Alerte ${canResend ? 'offert' : 'absent (Disponible)'}', (
        tester,
      ) async {
        await tester.pumpWidget(
          UncontrolledProviderScope(
            container: alertContainer(FakeAlertGateway()),
            child: MaterialApp(
              theme: FidjuTheme.light(tablet: true),
              locale: const Locale('fr'),
              supportedLocales: AppLocalizations.supportedLocales,
              localizationsDelegates: AppLocalizations.localizationsDelegates,
              home: Scaffold(
                body: AlertStatusStrip(
                  canResend: canResend,
                  state: const AlertState(
                    rideId: demoRideId,
                    phase: AlertPhase.failed,
                    failure: AlertFailure.unexpected,
                  ),
                ),
              ),
            ),
          ),
        );

        expect(find.text(fr.alertStripUnconfirmed), canResend ? findsOneWidget : findsNothing);
        expect(find.text(fr.alertStripUnconfirmedNoButton), canResend ? findsNothing : findsOneWidget);
        expect(fr.alertStripUnconfirmedNoButton, isNot(contains('Touchez')));
      });
    }
  });
}
