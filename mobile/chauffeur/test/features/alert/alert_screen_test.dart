import 'dart:async';

import 'package:chauffeur/features/alert/alert_gateway.dart';
import 'package:chauffeur/features/alert/alert_models.dart';
import 'package:chauffeur/features/alert/alert_screen.dart';
import 'package:chauffeur/features/alert/widgets/alert_button.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart' show ProviderContainer;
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
      // Aucune position n'est transmise par l'app : la ligne n'existe pas.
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

    testWidgets('pas de réponse du cœur : « envoi non confirmé », « Réessayer » renvoie la même clé', (
      tester,
    ) async {
      final FakeAlertGateway gateway = FakeAlertGateway()
        ..answer = (() => const AlertRetry(AlertFailure.network));
      await pumpAlert(tester, gateway);

      await tester.tap(danger(fr.alertSend));
      await tester.pumpAndSettle();

      expect(find.text(fr.alertUncertainTitle), findsOneWidget);
      expect(find.text(fr.alertFailureNetwork), findsOneWidget);
      expect(find.text(fr.alertSentPill), findsNothing);
      expectVisibleWithoutScrolling(tester, service(fr.alertRetry), minHeight: 72);

      gateway.answer = null;
      await tester.tap(service(fr.alertRetry));
      await tester.pumpAndSettle();

      expect(gateway.sent, hasLength(2));
      expect(gateway.sent[1].$2, gateway.sent[0].$2);
      expect(find.text(fr.alertSentPill), findsOneWidget);
    });

    testWidgets('« Revenir à la course » après un envoi non confirmé ne renvoie rien', (tester) async {
      final FakeAlertGateway gateway = FakeAlertGateway()
        ..answer = (() => const AlertRetry(AlertFailure.serverBusy));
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

  group('sans réseau (la mise en file est une partie suivante)', () {
    testWidgets('confirmation : bandeau, raison, envoi inactif, « Annuler » possible', (tester) async {
      final FakeAlertGateway gateway = FakeAlertGateway();
      await pumpAlert(tester, gateway, network: FakeNetworkStatus()..online = false);

      expect(find.text(fr.alertOfflineBanner), findsOneWidget);
      expect(find.text(fr.alertOfflineReason), findsOneWidget);
      // Ne promet ni file ni envoi au retour du réseau.
      expect(find.textContaining('mise en file'), findsNothing);
      expect(onPressed(tester, danger(fr.alertSend)), isNull);
      expectVisibleWithoutScrolling(tester, danger(fr.alertSend), minHeight: 96);

      await tester.tap(danger(fr.alertSend), warnIfMissed: false);
      await tester.pumpAndSettle();
      expect(gateway.sent, isEmpty);

      await tester.tap(service(fr.alertCancel));
      await tester.pumpAndSettle();
      expectOnRide(fr);
    });

    testWidgets('le retour du réseau réactive « Envoyer l\'alerte »', (tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpAlert(tester, FakeAlertGateway(), network: network);
      expect(onPressed(tester, danger(fr.alertSend)), isNull);

      network.changes.add(true);
      await tester.pumpAndSettle();

      expect(onPressed(tester, danger(fr.alertSend)), isNotNull);
      expect(find.text(fr.alertOfflineBanner), findsNothing);
    });

    testWidgets('l\'envoi inactif porte un libellé et un contour : pas seulement une couleur', (
      tester,
    ) async {
      await pumpAlert(tester, FakeAlertGateway(), network: FakeNetworkStatus()..online = false);

      final TextButton button = tester.widget<TextButton>(
        find.descendant(of: danger(fr.alertSend), matching: find.byType(TextButton)),
      );
      final BorderSide? side = button.style!.side!.resolve(<WidgetState>{});
      expect(side!.width, greaterThan(0));
      expect(find.text(fr.alertSend), findsOneWidget);
    });

    testWidgets('échec sans réponse puis réseau absent : « Réessayer » inactif, raison écrite', (
      tester,
    ) async {
      final FakeNetworkStatus network = FakeNetworkStatus();
      final FakeAlertGateway gateway = FakeAlertGateway()
        ..answer = (() => const AlertRetry(AlertFailure.network));
      await pumpAlert(tester, gateway, network: network);
      await tester.tap(danger(fr.alertSend));
      await tester.pumpAndSettle();

      network.changes.add(false);
      await tester.pumpAndSettle();

      expect(onPressed(tester, service(fr.alertRetry)), isNull);
      expect(find.text(fr.alertOfflineReason), findsOneWidget);
      expect(gateway.sent, hasLength(1));
    });
  });
}
