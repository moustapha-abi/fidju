import 'dart:async';

import 'package:chauffeur/features/offer/offer_format.dart';
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'ride_fakes.dart';

/// Écrans « En course » et « Course terminée » (L1-RID-04, partie chauffeur 2).
void main() {
  final AppLocalizations fr = frTexts();

  Finder button(String label) => find.widgetWithText(RideButton, label);

  FakeRideGateway inProgressGateway({
    String? dropoffLabel = 'Marché Saint-Maur',
    int? amount = 500,
  }) => FakeRideGateway(
    ride: demoRide(
      status: RideStatus.inProgress,
      revision: 4,
      dropoffLabel: dropoffLabel,
      amountDueXof: amount,
    ),
  );

  DriverRide completed({int revision = 5, int? amount = 500}) =>
      demoRide(
        status: RideStatus.completed,
        revision: revision,
        amountDueXof: amount,
        // Mode espèces : l'attente du paiement Wave (L1-PAY-02) est testée à part.
        paymentMethod: OfferPaymentMethod.cash,
      );

  /// Le bouton est entièrement dans l'écran de 360 × 800, sans défilement.
  void expectVisibleWithoutScrolling(WidgetTester tester, Finder finder, {double minHeight = 72}) {
    final Rect rect = tester.getRect(finder);
    expect(rect.top, greaterThanOrEqualTo(0));
    expect(rect.bottom, lessThanOrEqualTo(800));
    expect(rect.left, greaterThanOrEqualTo(0));
    expect(rect.right, lessThanOrEqualTo(360));
    expect(rect.height, greaterThanOrEqualTo(minHeight));
  }

  group('« En course »', () {
    testWidgets('montre le statut, l’arrivée, le montant dû et le mode servis par le cœur', (tester) async {
      await pumpRide(tester, inProgressGateway());

      expect(find.text(fr.rideStatusInProgress), findsOneWidget);
      expect(find.text(fr.rideDropoffTitle), findsOneWidget);
      expect(find.text('Marché Saint-Maur'), findsOneWidget);
      expect(find.text(fr.offerAmountLabel), findsOneWidget);
      expect(find.text(fr.offerAmountValue('500')), findsOneWidget);
      expect(find.text('500\u00a0FCFA'), findsOneWidget);
      expect(find.text(fr.offerPaymentLabel), findsOneWidget);
      expect(find.text(fr.offerPaymentWave), findsOneWidget);
      expect(find.text(fr.offerPaymentAfterRide), findsOneWidget);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
      // Le passager n'est pas montré pendant la course (maquette c_encourse).
      expect(find.textContaining('Awa'), findsNothing);
    });

    testWidgets('« Terminer la course » : geste principal, 96 dp, visible sans défiler', (tester) async {
      await pumpRide(tester, inProgressGateway());

      expect(button(fr.rideComplete), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.rideComplete), minHeight: 96);
      expect(find.byType(RideButton), findsOneWidget);
      // « Alerte » est le dernier bouton (L1-SAF-01) ; hors de cette partie : ni appel du
      // passager, ni annulation, ni carte.
      expect(find.text(fr.alertButton), findsOneWidget);
      expect(find.textContaining('Appeler'), findsNothing);
      expect(find.textContaining('Annuler'), findsNothing);
      expect(find.textContaining('Encaisser'), findsNothing);
    });

    testWidgets('mode de paiement espèces', (tester) async {
      await pumpRide(
        tester,
        FakeRideGateway(
          ride: demoRide(
            status: RideStatus.inProgress,
            revision: 4,
            paymentMethod: OfferPaymentMethod.cash,
          ),
        ),
      );

      expect(find.text(fr.offerPaymentCash), findsOneWidget);
      expect(find.text(fr.offerPaymentWave), findsNothing);
    });

    testWidgets('course hélée sans destination : « Destination non précisée »', (tester) async {
      await pumpRide(tester, inProgressGateway(dropoffLabel: null));

      expect(find.text(fr.rideDropoffUnknown), findsOneWidget);
    });

    testWidgets('montant absent : aucune carte de montant inventée', (tester) async {
      await pumpRide(tester, inProgressGateway(amount: null));

      expect(find.text(fr.offerAmountLabel), findsNothing);
      expect(find.textContaining('FCFA'), findsNothing);
      expect(button(fr.rideComplete), findsOneWidget);
    });

    testWidgets('texte à 130 % : les cartes s’empilent et le bouton reste visible sans défiler', (tester) async {
      await pumpRide(tester, inProgressGateway(), textScale: 1.3);

      expect(find.text(fr.offerAmountValue(formatXof(500))), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.rideComplete), minHeight: 96);
      expect(tester.takeException(), isNull);
    });

    testWidgets('sans réseau : bandeau « Hors réseau », la course reste « En course »', (tester) async {
      final FakeRideGateway gateway = inProgressGateway();
      final ProviderContainer container = await pumpRide(tester, gateway);

      gateway.loadError = const NetworkUnavailable(NetworkFailure.timeout);
      await container.read(rideControllerProvider.notifier).reload();
      await tester.pumpAndSettle();

      expect(find.text(fr.rideOfflineBanner), findsOneWidget);
      expect(find.text(fr.rideStatusInProgress), findsOneWidget);
      expect(button(fr.rideComplete), findsOneWidget);
    });

    testWidgets('envoi en cours : libellé d’envoi, bouton inactif, un seul envoi', (tester) async {
      final FakeRideGateway gateway = inProgressGateway()..gate = Completer<void>();
      await pumpRide(tester, gateway);

      await tester.tap(button(fr.rideComplete));
      await tester.pump(const Duration(milliseconds: 400));

      expect(button(fr.rideCompleteSending), findsOneWidget);
      final TextButton inner = tester.widget<TextButton>(
        find.descendant(of: button(fr.rideCompleteSending), matching: find.byType(TextButton)),
      );
      expect(inner.onPressed, isNull);
      await tester.tap(button(fr.rideCompleteSending), warnIfMissed: false);
      expect(gateway.performed, hasLength(1));
      expect(gateway.performed.single.$2, RideAction.complete);

      gateway.gate!.complete();
      await tester.pumpAndSettle();
    });

    testWidgets('le cœur accepte : « Course terminée » avec le montant dû servi et « Encaisser en espèces »', (tester) async {
      final FakeRideGateway gateway = inProgressGateway()
        ..answer = (RideAction _) => RideActionDone(completed(amount: 500));
      await pumpRide(tester, gateway);

      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();

      expect(find.text(fr.rideStatusCompleted), findsOneWidget);
      expect(find.text(fr.offerAmountValue('500')), findsOneWidget);
      expect(find.text(fr.offerPaymentAfterRide), findsNothing);
      expect(find.text(fr.rideCompletedText), findsOneWidget);
      expect(find.text(fr.rideStatusInProgress), findsNothing);
      // Choix du mode : l'encaissement en espèces (L1-PAY-01) et « Paiement par Wave »
      // (QR fixe du marchand, #562). Pas de paiement en deux parts.
      expect(find.byType(RideButton), findsNWidgets(2));
      expect(button(fr.rideCollectCash), findsOneWidget);
      expect(button(fr.waveQrTitle), findsOneWidget);
    });

    testWidgets('sans réseau : « fin de course enregistrée sur le téléphone », jamais « terminée »', (tester) async {
      final FakeRideGateway gateway = inProgressGateway()
        ..answer = (RideAction _) => const RideActionQueued('k3');
      await pumpRide(tester, gateway);

      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();

      expect(find.text(fr.rideQueuedCompleteTitle), findsOneWidget);
      expect(find.text(fr.rideQueuedCompleteText), findsOneWidget);
      expect(find.text(fr.rideQueuedKeepOn), findsOneWidget);
      expect(find.text(fr.rideOfflineBanner), findsOneWidget);
      expect(find.text(fr.rideStatusInProgress), findsOneWidget);
      expect(find.text(fr.rideStatusCompleted), findsNothing);
      expect(button(fr.rideComplete), findsNothing);
      expect(button(fr.rideRefresh), findsOneWidget);
      // La course est encore `EN_COURSE` côté cœur : « Alerte » reste offerte, en dernier.
      expect(find.text(fr.alertButton), findsOneWidget);
    });

    testWidgets('résultat tardif de la même clé : « Course terminée »', (tester) async {
      final FakeRideGateway gateway = inProgressGateway()
        ..answer = (RideAction _) => const RideActionQueued('k3');
      await pumpRide(tester, gateway);
      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();

      gateway.emit('autre', RideActionDone(completed()));
      await tester.pumpAndSettle();
      expect(find.text(fr.rideQueuedCompleteTitle), findsOneWidget);

      gateway.emit('k3', RideActionDone(completed()));
      await tester.pumpAndSettle();

      expect(find.text(fr.rideStatusCompleted), findsOneWidget);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
    });

    testWidgets('fin de course non prise en compte : le geste peut être refait', (tester) async {
      final FakeRideGateway gateway = inProgressGateway()
        ..answer = (RideAction _) => const RideActionQueued('k3');
      await pumpRide(tester, gateway);
      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();

      gateway.pending = null;
      await tester.tap(button(fr.rideRefresh));
      await tester.pumpAndSettle();

      expect(find.text(fr.rideExpiredTitle), findsOneWidget);
      expect(find.text(fr.rideExpiredCompleteText), findsOneWidget);
      expect(button(fr.rideComplete), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.rideComplete), minHeight: 96);
      expect(find.text(fr.alertButton), findsOneWidget);
    });

    testWidgets('refus du cœur : code en clair et référence du support, course inchangée', (tester) async {
      final FakeRideGateway gateway = inProgressGateway()
        ..answer = (RideAction _) =>
            const RideActionRefused(RideFailure.invalidTransition, traceId: 'DEMO-TRACE-0042');
      await pumpRide(tester, gateway);

      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();

      expect(find.text(fr.rideRefusedTitle), findsOneWidget);
      expect(find.text(fr.rideFailureInvalidTransition), findsOneWidget);
      expect(find.text(fr.rideTrace('DEMO-TRACE-0042')), findsOneWidget);
      expect(find.text(fr.rideStatusCompleted), findsNothing);
      expect(button(fr.rideRefresh), findsOneWidget);
    });

    testWidgets('refus « destination manquante » : texte dédié', (tester) async {
      final FakeRideGateway gateway = inProgressGateway(dropoffLabel: null)
        ..answer = (RideAction _) =>
            const RideActionRefused(RideFailure.dropoffRequired, traceId: 'T-422');
      await pumpRide(tester, gateway);

      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();

      expect(find.text(fr.rideFailureDropoffRequired), findsOneWidget);
      expect(find.text(fr.rideTrace('T-422')), findsOneWidget);
    });

    testWidgets('état incertain : texte dédié et « Actualiser » seul, puis la course relue', (tester) async {
      final FakeRideGateway gateway = inProgressGateway()..performError = StateError('panne');
      await pumpRide(tester, gateway);

      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();

      expect(find.text(fr.rideUncertainTitle), findsOneWidget);
      expect(find.text(fr.rideUncertainCompleteText), findsOneWidget);
      expect(button(fr.rideComplete), findsNothing);
      expect(button(fr.rideRefresh), findsOneWidget);
      expect(find.text(fr.alertButton), findsOneWidget);

      // Le cœur avait accepté la fin de course : la relecture le montre.
      gateway.ride = completed();
      await tester.tap(button(fr.rideRefresh));
      await tester.pumpAndSettle();
      expect(find.text(fr.rideStatusCompleted), findsOneWidget);
      // Course terminée : plus d'alerte.
      expect(find.text(fr.alertButton), findsNothing);
    });

    testWidgets('hors « En course » (fin de course enregistrée ailleurs que sur EN_COURSE) : pas d\'alerte', (tester) async {
      await pumpRide(tester, FakeRideGateway(ride: demoRide(status: RideStatus.onSite, revision: 3)));

      expect(find.text(fr.alertButton), findsNothing);
    });

    testWidgets('lecture impossible : « Actualiser » seul, jamais « Terminer la course »', (tester) async {
      await pumpRide(
        tester,
        inProgressGateway()..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
      );

      expect(find.text(fr.rideLoadFailedTitle), findsOneWidget);
      expect(button(fr.rideComplete), findsNothing);
      expect(button(fr.rideRefresh), findsOneWidget);
    });

    testWidgets('course annulée entre-temps : « Course annulée »', (tester) async {
      await pumpRide(tester, FakeRideGateway(ride: demoRide(status: RideStatus.cancelled)));

      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);
      expect(find.byType(RideButton), findsNothing);
    });

    testWidgets('texte à 130 % : fin de course en file lisible, « Actualiser » visible', (tester) async {
      final FakeRideGateway gateway = inProgressGateway()
        ..answer = (RideAction _) => const RideActionQueued('k3');
      await pumpRide(tester, gateway, textScale: 1.3);
      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();

      expectVisibleWithoutScrolling(tester, button(fr.rideRefresh));
      expect(tester.takeException(), isNull);
    });
  });

  group('« Course terminée »', () {
    testWidgets('course TERMINEE : pastille, montant dû du cœur, « Encaisser en espèces » en 96 dp', (tester) async {
      await pumpRide(tester, FakeRideGateway(ride: completed(amount: 500)));

      expect(find.text(fr.rideStatusCompleted), findsOneWidget);
      expect(find.text(fr.offerAmountLabel), findsOneWidget);
      expect(find.text(fr.offerAmountValue(formatXof(500))), findsOneWidget);
      expect(find.text(fr.offerPaymentAfterRide), findsNothing);
      expect(find.text(fr.rideCompletedText), findsOneWidget);
      expect(find.byType(RideButton), findsNWidgets(2));
      expect(button(fr.rideCollectCash), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.rideCollectCash), minHeight: 96);
      expect(button(fr.waveQrTitle), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.waveQrTitle), minHeight: 72);
      expect(find.text(fr.offerPaymentCash), findsOneWidget);
      // Le paiement « une partie par Wave » n'est pas proposé (contrat non écrit).
      expect(find.textContaining('partie'), findsNothing);
    });

    testWidgets('course PAYEE (montant dû nul) : rien à encaisser, aucun montant réclamé', (tester) async {
      await pumpRide(
        tester,
        FakeRideGateway(
          ride: demoRide(status: RideStatus.paid, revision: 6, amountDueXof: 0),
        ),
      );

      expect(find.text(fr.rideStatusPaid), findsOneWidget);
      expect(find.text(fr.rideStatusCompleted), findsNothing);
      expect(find.text(fr.ridePaidText), findsOneWidget);
      expect(find.text(fr.offerAmountLabel), findsNothing);
      expect(find.byType(RideButton), findsNothing);
    });

    testWidgets('texte à 130 % : aucune erreur de mise en page', (tester) async {
      await pumpRide(tester, FakeRideGateway(ride: completed(amount: 500)), textScale: 1.3);

      expect(find.text(fr.rideCompletedText), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    testWidgets('aucun identifiant de compte ni numéro du passager à l’écran', (tester) async {
      await pumpRide(tester, FakeRideGateway(ride: completed()));

      expect(find.textContaining('+221'), findsNothing);
      expect(find.textContaining(demoRideId), findsNothing);
      expect(find.textContaining('Awa'), findsNothing);
    });
  });
}
