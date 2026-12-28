import 'dart:async';

import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_screen.dart';
import 'package:chauffeur/features/ride/ride_state.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/semantics.dart' show SemanticsNode;
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'ride_fakes.dart';

void main() {
  final AppLocalizations fr = frTexts();

  Finder button(String label) => find.widgetWithText(RideButton, label);

  /// Le bouton est entièrement dans l'écran de 360 × 800, sans défilement.
  void expectVisibleWithoutScrolling(WidgetTester tester, Finder finder, {double minHeight = 72}) {
    final Rect rect = tester.getRect(finder);
    expect(rect.top, greaterThanOrEqualTo(0));
    expect(rect.bottom, lessThanOrEqualTo(800));
    expect(rect.left, greaterThanOrEqualTo(0));
    expect(rect.right, lessThanOrEqualTo(360));
    expect(rect.height, greaterThanOrEqualTo(minHeight));
  }

  group('« Vers le passager »', () {
    testWidgets('montre le statut, le lieu, le passager et le temps estimé', (tester) async {
      await pumpRide(tester, FakeRideGateway());

      expect(find.text(fr.rideStatusToPassenger), findsOneWidget);
      expect(find.text(fr.ridePickupTitle), findsOneWidget);
      expect(find.text('Boucotte, près de la pharmacie'), findsOneWidget);
      expect(find.text(fr.ridePassenger('Awa')), findsOneWidget);
      expect(find.text(fr.rideEta(4)), findsOneWidget);
      expect(find.text('Passager : Awa'), findsOneWidget);
      expect(find.text('Arrivée estimée dans 4 min'), findsOneWidget);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
    });

    testWidgets('« Je suis arrivé » est le geste principal, visible sans défiler, à 72 dp', (tester) async {
      await pumpRide(tester, FakeRideGateway());

      expect(button(fr.rideArrive), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.rideArrive));
      // « Annuler la course » est le seul autre geste (L1-RID-04), secondaire, 64 dp, visible
      // sans défiler. Hors périmètre de cette partie : l'appel du passager.
      expect(find.byType(RideButton), findsNWidgets(2));
      expect(button(fr.cancelRideButton), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.cancelRideButton), minHeight: 64);
      expect(find.textContaining('Appeler'), findsNothing);
      expect(find.textContaining('Passager absent'), findsNothing);
    });

    testWidgets('texte à 130 % : le bouton principal reste visible sans défiler', (tester) async {
      await pumpRide(tester, FakeRideGateway(), textScale: 1.3);

      expect(button(fr.rideArrive), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.rideArrive));
      expect(tester.takeException(), isNull);
    });

    testWidgets('sans nom, sans libellé, sans estimation : aucun texte inventé', (tester) async {
      await pumpRide(
        tester,
        FakeRideGateway(ride: demoRide(name: null, label: null, etaSeconds: null)),
      );

      expect(find.text(fr.ridePickupUnknown), findsOneWidget);
      expect(find.textContaining('Passager'), findsNothing);
      expect(find.textContaining('Arrivée estimée'), findsNothing);
    });

    testWidgets('toucher « Je suis arrivé » envoie une seule demande et passe à « Sur place »', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway();
      await pumpRide(tester, gateway);

      await tester.tap(button(fr.rideArrive));
      await tester.pumpAndSettle();

      expect(gateway.performed.single.$2, RideAction.arrive);
      expect(find.text(fr.rideStatusOnSite), findsOneWidget);
      expect(button(fr.rideStart), findsOneWidget);
    });

    testWidgets('envoi en cours : bouton inactif et libellé d’envoi, un second toucher est sans effet', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway()..gate = Completer<void>();
      await pumpRide(tester, gateway);

      await tester.tap(button(fr.rideArrive));
      await tester.pump(const Duration(milliseconds: 100));

      final Finder sending = button(fr.rideArriveSending);
      expect(sending, findsOneWidget);
      expect(tester.widget<RideButton>(sending).onPressed, isNull);
      expect(tester.widget<RideButton>(sending).busy, isTrue);
      await tester.tap(sending, warnIfMissed: false);
      await tester.pump();
      expect(gateway.performed, hasLength(1));

      gateway.gate!.complete();
      await tester.pumpAndSettle();
      expect(find.text(fr.rideStatusOnSite), findsOneWidget);
    });

    testWidgets('sans réseau : « enregistrée sur le téléphone », la course reste « Vers le passager »', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway()
        ..answer = (RideAction _) => const RideActionQueued('k1');
      await pumpRide(tester, gateway);

      await tester.tap(button(fr.rideArrive));
      await tester.pumpAndSettle();

      expect(find.text(fr.rideQueuedArriveTitle), findsOneWidget);
      expect(find.text(fr.rideQueuedArriveText), findsOneWidget);
      expect(find.text(fr.rideOfflineBanner), findsOneWidget);
      // Jamais de passage simulé à « Sur place ».
      expect(find.text(fr.rideStatusToPassenger), findsOneWidget);
      expect(find.text(fr.rideStatusOnSite), findsNothing);
      expect(button(fr.rideStart), findsNothing);
      expect(button(fr.rideArrive), findsNothing);
      expectVisibleWithoutScrolling(tester, button(fr.rideRefresh));
    });

    testWidgets('action disparue de la file sans résultat : « non prise en compte », le geste est de nouveau possible', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway()
        ..answer = (RideAction _) => const RideActionQueued('k1');
      await pumpRide(tester, gateway);
      await tester.tap(button(fr.rideArrive));
      await tester.pumpAndSettle();
      expect(find.text(fr.rideQueuedArriveTitle), findsOneWidget);

      gateway.pending = null;
      await tester.tap(button(fr.rideRefresh));
      await tester.pumpAndSettle();

      expect(find.text(fr.rideExpiredTitle), findsOneWidget);
      expect(find.text(fr.rideExpiredArriveText), findsOneWidget);
      // Pictogramme d'alerte, pas d'information : l'action n'a pas abouti.
      expect(find.byIcon(Icons.error_outline), findsOneWidget);
      expect(find.byIcon(Icons.info_outline), findsNothing);
      expect(find.text(fr.rideQueuedArriveTitle), findsNothing);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
      // Jamais présenté comme un succès : la course reste « Vers le passager ».
      expect(find.text(fr.rideStatusToPassenger), findsOneWidget);
      expect(find.text(fr.rideStatusOnSite), findsNothing);
      expect(button(fr.rideArrive), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.rideArrive));
    });

    testWidgets('résultat tardif de la file : « Sur place » seulement quand le cœur accepte', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway()
        ..answer = (RideAction _) => const RideActionQueued('k1');
      await pumpRide(tester, gateway);
      await tester.tap(button(fr.rideArrive));
      await tester.pumpAndSettle();

      gateway.emit('autre', RideActionDone(demoRide(status: RideStatus.onSite, revision: 4)));
      await tester.pumpAndSettle();
      expect(find.text(fr.rideStatusOnSite), findsNothing);

      gateway.emit('k1', RideActionDone(demoRide(status: RideStatus.onSite, revision: 4)));
      await tester.pumpAndSettle();
      expect(find.text(fr.rideStatusOnSite), findsOneWidget);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
    });

    testWidgets('refus du cœur : message en clair, référence du support, « Actualiser »', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway()
        ..answer = (RideAction _) =>
            const RideActionRefused(RideFailure.invalidTransition, traceId: 'T-409');
      await pumpRide(tester, gateway);

      await tester.tap(button(fr.rideArrive));
      await tester.pumpAndSettle();

      expect(find.text(fr.rideRefusedTitle), findsOneWidget);
      expect(find.text(fr.rideFailureInvalidTransition), findsOneWidget);
      expect(find.text(fr.rideTrace('T-409')), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.rideRefresh));

      // Course annulée entre-temps : « Actualiser » le dit.
      gateway.ride = demoRide(status: RideStatus.cancelled, revision: 4);
      await tester.tap(button(fr.rideRefresh));
      await tester.pumpAndSettle();
      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);
      expect(find.byType(RideButton), findsNothing);
    });

    testWidgets('course annulée, sans action : marge basse d’au moins 20 dp sous le texte', (tester) async {
      await pumpRide(tester, FakeRideGateway(ride: demoRide(status: RideStatus.cancelled)));

      final Rect text = tester.getRect(find.text(fr.rideClosedCancelledText));
      final Rect scroll = tester.getRect(find.byType(SingleChildScrollView).last);
      expect(scroll.bottom - text.bottom, greaterThanOrEqualTo(20));
    });

    testWidgets('état incertain : n’affirme ni « arrivé » ni « refusé »', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway()..performError = StateError('panne');
      await pumpRide(tester, gateway);

      await tester.tap(button(fr.rideArrive));
      await tester.pumpAndSettle();

      expect(find.text(fr.rideUncertainTitle), findsOneWidget);
      expect(find.text(fr.rideUncertainArriveText), findsOneWidget);
      expect(find.text(fr.rideRefusedTitle), findsNothing);
      expect(button(fr.rideRefresh), findsOneWidget);
    });
  });

  group('« Sur place »', () {
    testWidgets('montre le statut et la consigne ; « Démarrer la course » est visible sans défiler', (tester) async {
      await pumpRide(tester, FakeRideGateway(ride: demoRide(status: RideStatus.onSite)));

      expect(find.text(fr.rideStatusOnSite), findsOneWidget);
      expect(find.text(fr.rideOnSiteTitle), findsOneWidget);
      expect(find.text(fr.rideOnSiteHint), findsOneWidget);
      expect(button(fr.rideStart), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.rideStart));
      // « Passager absent : annuler » est le seul autre geste (L1-RID-04), secondaire, 64 dp.
      expect(find.byType(RideButton), findsNWidgets(2));
      expect(button(fr.cancelAbsentButton), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.cancelAbsentButton), minHeight: 64);
      expect(find.text(fr.cancelRideButton), findsNothing);
    });

    testWidgets('texte à 130 % : le bouton principal reste visible sans défiler', (tester) async {
      await pumpRide(
        tester,
        FakeRideGateway(ride: demoRide(status: RideStatus.onSite)),
        textScale: 1.3,
      );

      expectVisibleWithoutScrolling(tester, button(fr.rideStart));
      expect(tester.takeException(), isNull);
    });

    testWidgets('« Démarrer la course » envoie le départ', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway(ride: demoRide(status: RideStatus.onSite));
      await pumpRide(tester, gateway);

      await tester.tap(button(fr.rideStart));
      await tester.pumpAndSettle();

      expect(gateway.performed.single.$2, RideAction.start);
      // La course est en cours : l'écran « En course » prend le relais.
      expect(find.text(fr.rideStatusInProgress), findsOneWidget);
      expect(button(fr.rideComplete), findsOneWidget);
    });

    testWidgets('sans réseau : « départ enregistré sur le téléphone », la course reste « Sur place »', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway(ride: demoRide(status: RideStatus.onSite))
        ..answer = (RideAction _) => const RideActionQueued('k2');
      await pumpRide(tester, gateway);

      await tester.tap(button(fr.rideStart));
      await tester.pumpAndSettle();

      expect(find.text(fr.rideQueuedStartTitle), findsOneWidget);
      expect(find.text(fr.rideQueuedStartText), findsOneWidget);
      expect(find.text(fr.rideOfflineBanner), findsOneWidget);
      expect(find.text(fr.rideStatusOnSite), findsOneWidget);
      expect(button(fr.rideStart), findsNothing);
    });
  });

  group('lecture de la course', () {
    testWidgets('lecture en cours : message de lecture', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway()..loadGate = Completer<void>();
      await pumpRide(tester, gateway, settle: false);

      expect(find.text(fr.rideLoading), findsOneWidget);
      expect(find.byType(RideButton), findsNothing);

      gateway.loadGate!.complete();
      await tester.pumpAndSettle();
      expect(find.text(fr.rideStatusToPassenger), findsOneWidget);
    });

    testWidgets('lecture impossible : message, « Actualiser » relit la course', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway()
        ..loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await pumpRide(tester, gateway);

      expect(find.text(fr.rideLoadFailedTitle), findsOneWidget);
      expect(find.text(fr.rideFailureNetwork), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.rideRefresh));
      // Sans course lue, aucune action de course n'est proposée.
      expect(button(fr.rideArrive), findsNothing);

      gateway.loadError = null;
      await tester.tap(button(fr.rideRefresh));
      await tester.pumpAndSettle();
      expect(find.text(fr.rideStatusToPassenger), findsOneWidget);
    });

    testWidgets('course refusée par le cœur : raison et référence', (tester) async {
      await pumpRide(
        tester,
        FakeRideGateway()
          ..loadError = const ApiProblem(status: 404, code: 'RESOURCE_NOT_FOUND', traceId: 'T-404'),
      );

      expect(find.text(fr.rideFailureNotFound), findsOneWidget);
      expect(find.text(fr.rideTrace('T-404')), findsOneWidget);
    });

    testWidgets('annulation reçue puis lecture en 5xx : « Course annulée » reste, sans bandeau ni message (#642)', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway();
      final ProviderContainer container = await pumpRide(tester, gateway);
      final RideController controller = container.read(rideControllerProvider.notifier);

      controller.onLiveRide(demoRide(status: RideStatus.cancelled, revision: 5));
      gateway.loadError = const ApiProblem(status: 503, code: 'SERVICE_UNAVAILABLE');
      await controller.reload();
      await tester.pumpAndSettle();

      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);
      expect(find.text(fr.rideLoadFailedTitle), findsNothing);
      expect(find.text(fr.rideFailureUnexpected), findsNothing);
      expect(find.text(fr.rideOfflineBanner), findsNothing);

      // L'écran « annulée » n'offre pas « Actualiser » : c'est le suivi (retour du réseau,
      // relecture périodique) qui relit.
      gateway.loadError = null;
      await controller.reload();
      await tester.pumpAndSettle();
      // La lecture rend une course plus ancienne : l'annulation reçue reste.
      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
    });

    testWidgets('« Vers le passager » puis lecture en 5xx : course gardée, message, « Actualiser », aucun bandeau (#642)', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway();
      final ProviderContainer container = await pumpRide(tester, gateway);
      expect(find.textContaining('Arrivée estimée'), findsOneWidget);

      gateway.loadError = const ApiProblem(status: 503, code: 'SERVICE_UNAVAILABLE');
      await container.read(rideControllerProvider.notifier).reload();
      await tester.pumpAndSettle();

      // Le temps estimé n'est plus à jour : il disparaît aussi sans le bandeau.
      expect(find.textContaining('Arrivée estimée'), findsNothing);
      expect(find.text(fr.rideStatusToPassenger), findsOneWidget);
      expect(find.text(fr.rideFailureUnexpected), findsOneWidget);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
      expect(button(fr.rideArrive), findsOneWidget);
      expect(button(fr.rideRefresh), findsOneWidget);

      gateway.loadError = null;
      await tester.ensureVisible(button(fr.rideRefresh));
      await tester.tap(button(fr.rideRefresh));
      await tester.pumpAndSettle();
      expect(find.text(fr.rideFailureUnexpected), findsNothing);
      expect(button(fr.rideRefresh), findsNothing);
      expect(button(fr.rideArrive), findsOneWidget);
    });

    testWidgets('5xx puis absence de réponse : bandeau « Hors réseau », sans le message de lecture', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway();
      final ProviderContainer container = await pumpRide(tester, gateway);
      final RideController controller = container.read(rideControllerProvider.notifier);

      gateway.loadError = const ApiProblem(status: 503);
      await controller.reload();
      gateway.loadError = const NetworkUnavailable(NetworkFailure.timeout);
      await controller.reload();
      await tester.pumpAndSettle();

      expect(find.text(fr.rideOfflineBanner), findsOneWidget);
      expect(find.text(fr.rideFailureUnexpected), findsNothing);
      expect(button(fr.rideRefresh), findsNothing);
      expect(button(fr.rideArrive), findsOneWidget);
    });

    testWidgets('« Sur place » puis réponse illisible : « Actualiser » aussi', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway(ride: demoRide(status: RideStatus.onSite));
      final ProviderContainer container = await pumpRide(tester, gateway);

      gateway.loadError = const UnexpectedRideResponse();
      await container.read(rideControllerProvider.notifier).reload();
      await tester.pumpAndSettle();

      expect(find.text(fr.rideFailureUnexpected), findsOneWidget);
      expect(button(fr.rideStart), findsOneWidget);
      expect(button(fr.rideRefresh), findsOneWidget);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
    });

    testWidgets('annulation reçue puis lecture refusée (404) : l\'erreur s\'affiche, pas la course', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway();
      final ProviderContainer container = await pumpRide(tester, gateway);
      final RideController controller = container.read(rideControllerProvider.notifier);

      controller.onLiveRide(demoRide(status: RideStatus.cancelled, revision: 5));
      gateway.loadError = const ApiProblem(status: 404, code: 'RESOURCE_NOT_FOUND');
      await controller.reload();
      await tester.pumpAndSettle();

      expect(find.text(fr.rideLoadFailedTitle), findsOneWidget);
      expect(find.text(fr.rideFailureNotFound), findsOneWidget);
      expect(find.text(fr.rideClosedCancelledTitle), findsNothing);
    });

    testWidgets('« Actualiser » sans réseau depuis l’écran prêt : la course reste, le bandeau apparaît', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway();
      final ProviderContainer container = await pumpRide(tester, gateway);
      expect(find.text(fr.rideEta(4)), findsOneWidget);

      gateway.loadError = const NetworkUnavailable(NetworkFailure.timeout);
      await container.read(rideControllerProvider.notifier).reload();
      await tester.pumpAndSettle();

      expect(container.read(rideControllerProvider).phase, RidePhase.ready);
      expect(find.text(fr.rideOfflineBanner), findsOneWidget);
      // Le temps estimé n'est plus à jour : il disparaît.
      expect(find.textContaining('Arrivée estimée'), findsNothing);
      expect(button(fr.rideArrive), findsOneWidget);
    });

    testWidgets('aucun identifiant de compte ni numéro du passager à l’écran', (tester) async {
      await pumpRide(tester, FakeRideGateway());

      expect(find.textContaining('+221'), findsNothing);
      expect(find.textContaining(demoRideId), findsNothing);
    });
  });

  group('écran rouvert avec une action en file', () {
    testWidgets('« enregistrée sur le téléphone », aucun bouton d’action, résultat tardif appliqué', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway()
        ..pending = const PendingRideAction(action: RideAction.arrive, idempotencyKey: 'k1');
      await pumpRide(tester, gateway);

      expect(find.text(fr.rideQueuedArriveTitle), findsOneWidget);
      expect(find.text(fr.rideStatusToPassenger), findsOneWidget);
      expect(button(fr.rideArrive), findsNothing);
      expect(button(fr.rideStart), findsNothing);
      expect(button(fr.rideRefresh), findsOneWidget);

      gateway.emit('k1', RideActionDone(demoRide(status: RideStatus.onSite, revision: 4)));
      await tester.pumpAndSettle();

      expect(find.text(fr.rideStatusOnSite), findsOneWidget);
      expect(button(fr.rideStart), findsOneWidget);
    });

    testWidgets('lecture refusée par le cœur pendant l’attente : l’attente reste, sans libellé contradictoire', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway()
        ..pending = const PendingRideAction(action: RideAction.arrive, idempotencyKey: 'k1');
      await pumpRide(tester, gateway);
      gateway.loadError = const ApiProblem(status: 503, traceId: 'T-503');

      await tester.tap(button(fr.rideRefresh));
      await tester.pumpAndSettle();

      expect(find.text(fr.rideQueuedArriveTitle), findsOneWidget);
      expect(find.text(fr.rideQueuedKeepOn), findsOneWidget);
      // Ni libellé d'échec ni sa référence de support sous « sera envoyée au retour ».
      expect(find.textContaining(fr.rideFailureRefused), findsNothing);
      expect(find.text(fr.rideTrace('T-503')), findsNothing);
      expect(button(fr.rideArrive), findsNothing);
    });

    testWidgets('transition invalide ou introuvable pendant l’attente : aucun libellé d’échec', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway()
        ..pending = const PendingRideAction(action: RideAction.arrive, idempotencyKey: 'k1');
      await pumpRide(tester, gateway);

      for (final (int status, String code, String label) in <(int, String, String)>[
        (409, 'INVALID_RIDE_TRANSITION', fr.rideFailureInvalidTransition),
        (404, 'RESOURCE_NOT_FOUND', fr.rideFailureNotFound),
        (403, 'FORBIDDEN', fr.rideFailureForbidden),
        (401, 'UNAUTHENTICATED', fr.rideFailureSessionRequired),
      ]) {
        gateway.loadError = ApiProblem(status: status, code: code);
        await tester.tap(button(fr.rideRefresh));
        await tester.pumpAndSettle();

        expect(find.text(fr.rideQueuedArriveTitle), findsOneWidget);
        expect(find.text(label), findsNothing);
        expect(find.text(fr.rideQueuedKeepOn), findsOneWidget);
      }
    });

    testWidgets('lecture illisible pendant l’attente : texte, libellé d’échec, consigne, dans cet ordre', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway()
        ..pending = const PendingRideAction(action: RideAction.arrive, idempotencyKey: 'k1');
      await pumpRide(tester, gateway);
      gateway.loadError = StateError('illisible');

      await tester.tap(button(fr.rideRefresh));
      await tester.pumpAndSettle();

      final Finder text = find.text(fr.rideQueuedArriveText);
      final Finder failure = find.text(fr.rideFailureUnexpected);
      final Finder keepOn = find.text(fr.rideQueuedKeepOn);
      expect(text, findsOneWidget);
      expect(failure, findsOneWidget);
      expect(keepOn, findsOneWidget);
      expect(tester.getTopLeft(text).dy, lessThan(tester.getTopLeft(failure).dy));
      expect(tester.getTopLeft(failure).dy, lessThan(tester.getTopLeft(keepOn).dy));
      // Le libellé est un paragraphe à part : plus appuyé que la consigne.
      final TextStyle failureStyle = tester.widget<Text>(failure).style!;
      expect(failureStyle.color, FidjuColors.white);
      expect(failureStyle.fontWeight, FontWeight.w600);
    });

    test('libellé d’échec en file : seuls network et unexpected s’affichent', () {
      for (final RideFailure failure in RideFailure.values) {
        final String? label = queuedReadFailureText(fr, failure);
        switch (failure) {
          case RideFailure.network:
            expect(label, fr.rideFailureNetworkQueued);
            // Ne répète pas « Pas de réseau », déjà dit par le texte de l'attente.
            expect(label, isNot(contains('Pas de réseau')));
          case RideFailure.unexpected:
            expect(label, fr.rideFailureUnexpected);
          default:
            expect(label, isNull, reason: '$failure');
        }
      }
      expect(queuedReadFailureText(fr, null), isNull);
    });
  });

  group('« Course annulée » par le passager ou l\'opérateur (L1-RID-04)', () {
    Future<ProviderContainer> pumpCancelled(
      WidgetTester tester, {
      RideCancelAuthor? by,
      String? label = 'Boucotte, près de la pharmacie',
      double textScale = 1.0,
      FakeRideGateway? gateway,
      VoidCallback? onAvailable,
    }) => pumpRide(
      tester,
      gateway ??
          FakeRideGateway(
            ride: demoRide(status: RideStatus.cancelled, cancelledBy: by, label: label),
          ),
      textScale: textScale,
      onAvailable: onAvailable ?? () {},
    );

    testWidgets('annulée par le passager : sa phrase, le repère en texte, un seul geste de 72 dp', (tester) async {
      await pumpCancelled(tester, by: RideCancelAuthor.passenger);

      expect(find.text(fr.rideStatusCancelled), findsOneWidget);
      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);
      expect(find.text('Le passager a annulé la course.'), findsOneWidget);
      expect(find.text(fr.rideCancelledByOperator), findsNothing);
      expect(find.text(fr.rideClosedCancelledText), findsNothing);
      expect(find.text('Prise en charge\u00a0: Boucotte, près de la pharmacie'), findsOneWidget);
      // Un seul bouton, « Je suis disponible », jaune, 72 dp au moins, visible sans défiler.
      expect(find.byType(RideButton), findsOneWidget);
      expect(button(fr.cashAvailable), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.cashAvailable));
      // Ni la position ni le nom du passager, ni la référence de la course.
      expect(find.textContaining('Awa'), findsNothing);
      expect(find.byIcon(Icons.cancel_outlined), findsNothing);
      expect(find.textContaining('MOTIF'), findsNothing);
    });

    testWidgets('annulée par un opérateur : « Un opérateur FIDJU a annulé la course. »', (tester) async {
      await pumpCancelled(tester, by: RideCancelAuthor.operator);

      expect(find.text('Un opérateur FIDJU a annulé la course.'), findsOneWidget);
      expect(find.text(fr.rideCancelledByPassenger), findsNothing);
      expect(find.text(fr.rideClosedCancelledText), findsNothing);
    });

    testWidgets('autre rôle ou rôle inconnu : « Cette course a été annulée. »', (tester) async {
      for (final String role in <String>['DRIVER', 'SUPPORT', 'SYSTEM', 'ROLE_DU_FUTUR']) {
        // Écran neuf à chaque tour : un autre conteneur ne rouvre pas la course d'un écran déjà là.
        await tester.pumpWidget(const SizedBox());
        await pumpCancelled(
          tester,
          gateway: FakeRideGateway(ride: cancelledRide(id: demoRideId, role: role)),
        );

        expect(find.text('Cette course a été annulée.'), findsOneWidget, reason: role);
        expect(find.text(fr.rideCancelledByPassenger), findsNothing, reason: role);
        expect(find.text(fr.rideCancelledByOperator), findsNothing, reason: role);
        expect(find.textContaining('MOTIF'), findsNothing, reason: role);
        expect(button(fr.cashAvailable), findsOneWidget, reason: role);
      }
    });

    testWidgets('« Je suis disponible » appelle onAvailable, une fois par toucher', (tester) async {
      int taps = 0;
      await pumpCancelled(tester, by: RideCancelAuthor.passenger, onAvailable: () => taps++);

      await tester.tap(button(fr.cashAvailable));
      await tester.pumpAndSettle();

      expect(taps, 1);
    });

    testWidgets('sans appelant, l\'écran n\'offre aucun geste', (tester) async {
      await pumpRide(tester, FakeRideGateway(ride: demoRide(status: RideStatus.cancelled)));

      expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);
      expect(find.byType(RideButton), findsNothing);
    });

    testWidgets('lieu de prise en charge absent : la ligne n\'est pas écrite, rien n\'est inventé', (tester) async {
      await pumpCancelled(tester, by: RideCancelAuthor.passenger, label: null);

      expect(find.textContaining('Prise en charge'), findsNothing);
      expect(find.text(fr.ridePickupUnknown), findsNothing);
      expect(find.text(fr.rideCancelledByPassenger), findsOneWidget);
    });

    testWidgets('sans réseau : « Hors réseau » seul, sans lien ni phrase d\'envoi, et le geste reste actif', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway(
        ride: demoRide(status: RideStatus.cancelled, cancelledBy: RideCancelAuthor.passenger),
      );
      int taps = 0;
      final ProviderContainer container = await pumpCancelled(
        tester,
        gateway: gateway,
        onAvailable: () => taps++,
      );
      expect(find.text(fr.rideCancelledOffline), findsNothing);

      gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await container.read(rideControllerProvider.notifier).reload();
      await tester.pumpAndSettle();

      expect(find.text('Hors réseau'), findsOneWidget);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
      expect(find.text(fr.queueSee), findsNothing);
      expect(find.text(fr.rideCancelledByPassenger), findsOneWidget);
      expect(tester.widget<RideButton>(button(fr.cashAvailable)).onPressed, isNotNull);
      await tester.tap(button(fr.cashAvailable));
      await tester.pumpAndSettle();
      expect(taps, 1, reason: 'le geste est local : il ne demande pas de réseau');
    });

    testWidgets('lecteur d\'écran : titre et phrase de l\'auteur dans une seule région vive, pastille muette', (tester) async {
      final SemanticsHandle handle = tester.ensureSemantics();
      await pumpCancelled(tester, by: RideCancelAuthor.passenger);

      final SemanticsNode title = tester.getSemantics(find.text(fr.rideClosedCancelledTitle));
      final SemanticsNode who = tester.getSemantics(find.text(fr.rideCancelledByPassenger));
      final SemanticsNode pill = tester.getSemantics(find.text(fr.rideStatusCancelled));

      expect(who.id, title.id, reason: 'une seule annonce');
      expect(title.label, contains(fr.rideClosedCancelledTitle));
      expect(title.label, contains(fr.rideCancelledByPassenger));
      expect(title.flagsCollection.isLiveRegion, isTrue);
      expect(pill.id, isNot(title.id));
      expect(pill.flagsCollection.isLiveRegion, isFalse);
      handle.dispose();
    });

    testWidgets('texte à 130 % : tout est lisible, le bouton reste visible sans défiler', (tester) async {
      for (final RideCancelAuthor? by in <RideCancelAuthor?>[
        RideCancelAuthor.passenger,
        RideCancelAuthor.operator,
        null,
      ]) {
        await tester.pumpWidget(const SizedBox());
        await pumpCancelled(tester, by: by, textScale: 1.3);

        expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);
        expectVisibleWithoutScrolling(tester, button(fr.cashAvailable));
        expect(tester.takeException(), isNull);
      }
    });
  });
}
