import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:chauffeur/features/hailed/hailed_controller.dart';
import 'package:chauffeur/features/hailed/hailed_gateway.dart';
import 'package:chauffeur/features/hailed/hailed_models.dart';
import 'package:chauffeur/features/hailed/hailed_state.dart';
import 'package:chauffeur/features/hailed/widgets/hailed_parts.dart';
import 'package:chauffeur/features/offer/offer_format.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeCashGateway, FakeNetworkStatus;
import '../ride/ride_fakes.dart' show FakeRideGateway;
import '../alert/alert_fakes.dart' show FakeAlertGateway;
import 'hailed_fakes.dart';

/// Parcours et écrans de la course hélée (L1-RID-03, partie mobile 1), téléphone en
/// portrait 360 × 800 dp.
void main() {
  setUpAll(DakarTime.ensureInitialized);

  final AppLocalizations fr = frTexts();

  Finder button(String label) => find.widgetWithText(RideButton, label);
  Finder outline(String label) => find.widgetWithText(HailedOutlineButton, label);

  /// Le bouton est entièrement dans l'écran de 360 × 800, sans défilement.
  void expectVisibleWithoutScrolling(WidgetTester tester, Finder finder, {double minHeight = 48}) {
    final Rect rect = tester.getRect(finder);
    expect(rect.top, greaterThanOrEqualTo(0));
    expect(rect.bottom, lessThanOrEqualTo(800));
    expect(rect.left, greaterThanOrEqualTo(0));
    expect(rect.right, lessThanOrEqualTo(360));
    expect(rect.height, greaterThanOrEqualTo(minHeight));
  }

  VoidCallback? onPressed(WidgetTester tester, Finder finder) =>
      tester.widget<TextButton>(find.descendant(of: finder, matching: find.byType(TextButton))).onPressed;

  FakeHailedGateway queuedCreation() =>
      FakeHailedGateway()..createAnswer = (() => const HailedQueued('k1'));

  group('« En course · hélée »', () {
    testWidgets('montre le statut, le départ, le montant dû et le mode servis par le cœur', (tester) async {
      await pumpHailed(tester, FakeHailedGateway());

      expect(find.text(fr.hailedStatusActive), findsOneWidget);
      expect(find.text(fr.hailedStarted('10:25')), findsOneWidget);
      expect(find.text(fr.hailedPickupTitle), findsOneWidget);
      expect(find.text(fr.hailedPickupValue), findsOneWidget);
      expect(find.text(fr.offerAmountLabel), findsOneWidget);
      expect(find.text(fr.offerAmountValue(formatXof(500))), findsOneWidget);
      expect(find.text(fr.hailedPriceFixed), findsOneWidget);
      expect(find.text(fr.offerPaymentLabel), findsOneWidget);
      expect(find.text(fr.offerPaymentCash), findsOneWidget);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
      // Aucune destination tant qu'elle n'est pas saisie : pas de texte inventé.
      expect(find.text(fr.hailedDropoffTitle), findsNothing);
    });

    testWidgets('le montant vient du cœur : un autre tarif est affiché tel quel', (tester) async {
      await pumpHailed(
        tester,
        FakeHailedGateway()..createAnswer = (() => HailedDone(hailedRide(amountDueXof: 650))),
      );

      expect(find.text(fr.offerAmountValue(formatXof(650))), findsOneWidget);
      expect(find.text(fr.offerAmountValue(formatXof(500))), findsNothing);
    });

    testWidgets('montant absent : aucune carte de montant inventée', (tester) async {
      await pumpHailed(
        tester,
        FakeHailedGateway()
          ..createAnswer = (() => HailedDone(hailedRide(amountDueXof: null, paymentMethod: null))),
      );

      expect(find.text(fr.offerAmountLabel), findsNothing);
      expect(find.textContaining('FCFA'), findsNothing);
    });

    testWidgets('« Terminer la course » : 96 dp, premier bouton, visible sans défiler', (tester) async {
      await pumpHailed(tester, FakeHailedGateway());

      expect(button(fr.rideComplete), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.rideComplete), minHeight: 96);
      expect(outline(fr.hailedAddDropoff), findsOneWidget);
      expectVisibleWithoutScrolling(tester, outline(fr.hailedAddDropoff), minHeight: 64);
      // Le geste principal passe avant l'action secondaire, jamais côte à côte.
      expect(
        tester.getTopLeft(button(fr.rideComplete)).dy,
        lessThan(tester.getTopLeft(outline(fr.hailedAddDropoff)).dy),
      );
      // « Alerte » est le dernier bouton, sous « Ajouter une destination » (L1-SAF-01).
      expect(find.text(fr.alertButton), findsOneWidget);
      expect(
        tester.getTopLeft(find.text(fr.alertButton)).dy,
        greaterThan(tester.getTopLeft(outline(fr.hailedAddDropoff)).dy),
      );
      // Hors de cette partie : ni carte, ni encaissement.
      expect(find.textContaining('Encaisser'), findsNothing);
    });

    testWidgets('texte à 130 % : les cartes s\'empilent et les boutons restent visibles', (tester) async {
      await pumpHailed(tester, FakeHailedGateway(), textScale: 1.3);

      expect(find.text(fr.offerAmountValue(formatXof(500))), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.rideComplete), minHeight: 96);
      expect(tester.takeException(), isNull);
    });

    testWidgets('« Terminer la course » enchaîne sur « Course terminée »', (tester) async {
      final FakeRideGateway rides = FakeRideGateway(ride: hailedRide());
      await pumpHailed(tester, FakeHailedGateway(), rides: rides);

      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();

      expect(rides.performed, hasLength(1));
      expect(rides.performed.single.$2, RideAction.complete);
      expect(find.text(fr.rideStatusCompleted), findsOneWidget);
      expect(find.text(fr.rideCompletedText), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    testWidgets('fin de course sans réseau : enregistrée sur le téléphone, jamais « terminée »', (tester) async {
      final FakeRideGateway rides = FakeRideGateway(ride: hailedRide())
        ..answer = ((RideAction _) => const RideActionQueued('c1'));
      await pumpHailed(tester, FakeHailedGateway(), rides: rides);

      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();

      expect(find.text(fr.rideQueuedCompleteTitle), findsOneWidget);
      expect(find.text(fr.rideStatusCompleted), findsNothing);
      // Course hélée confirmée, encore `EN_COURSE` côté cœur : « Alerte » reste offerte.
      expect(find.text(fr.alertButton), findsOneWidget);
    });

    testWidgets('création en file, pas confirmée par le cœur : pas d\'alerte', (tester) async {
      await pumpHailed(tester, queuedCreation());

      expect(find.text(fr.hailedQueuedTitle), findsOneWidget);
      expect(find.text(fr.alertButton), findsNothing);
    });

    testWidgets('fin de course incertaine : « Alerte » reste offerte, confirmation « Vous »', (tester) async {
      final FakeRideGateway rides = FakeRideGateway(ride: hailedRide())..performError = StateError('panne');
      await pumpHailed(tester, FakeHailedGateway(), rides: rides, alerts: FakeAlertGateway());

      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();
      expect(find.text(fr.rideUncertainTitle), findsOneWidget);
      expect(find.text(fr.alertButton), findsOneWidget);

      await tester.tap(find.text(fr.alertButton));
      await tester.pumpAndSettle();
      expect(find.text(fr.alertReceivesDriverOnly), findsOneWidget);
      expect(find.text(fr.alertReceivesPeople), findsNothing);
    });

    testWidgets('fin de course expirée : « Alerte » reste offerte, confirmation « Vous »', (tester) async {
      final FakeRideGateway rides = FakeRideGateway(ride: hailedRide())
        ..answer = ((RideAction _) => const RideActionQueued('c1'));
      await pumpHailed(tester, FakeHailedGateway(), rides: rides, alerts: FakeAlertGateway());

      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();
      rides.pending = null;
      await tester.tap(button(fr.rideRefresh));
      await tester.pumpAndSettle();
      expect(find.text(fr.rideExpiredTitle), findsOneWidget);
      expect(find.text(fr.alertButton), findsOneWidget);

      await tester.tap(find.text(fr.alertButton));
      await tester.pumpAndSettle();
      expect(find.text(fr.alertReceivesDriverOnly), findsOneWidget);
      expect(find.text(fr.alertReceivesPeople), findsNothing);
    });
  });

  group('attente et position', () {
    testWidgets('lecture de la position puis envoi : attente dite, aucun bouton', (tester) async {
      final FakeLocationReader reader = FakeLocationReader()..readGate = Completer<void>();
      final FakeHailedGateway gateway = FakeHailedGateway()..createGate = Completer<void>();
      await pumpHailed(tester, gateway, reader: reader, settle: false);

      expect(find.text(fr.hailedLocating), findsOneWidget);
      expect(find.byType(RideButton), findsNothing);

      reader.readGate!.complete();
      await tester.pump(const Duration(milliseconds: 100));
      expect(find.text(fr.hailedCreating), findsOneWidget);
      expect(find.byType(RideButton), findsNothing);

      gateway.createGate!.complete();
      await tester.pumpAndSettle();
      expect(find.text(fr.hailedStatusActive), findsOneWidget);
    });

    testWidgets('position illisible : titre et texte par cause, consigne gestionnaire, jamais de réglages', (tester) async {
      for (final (LocationFailure cause, String title, String text, bool manager)
          in <(LocationFailure, String, String, bool)>[
        (
          LocationFailure.denied,
          'Localisation non autorisée',
          'Ce téléphone n’a pas l’autorisation de lire sa position.',
          true,
        ),
        (
          LocationFailure.serviceDisabled,
          'Localisation coupée',
          'La localisation du téléphone est désactivée.',
          true,
        ),
        (
          LocationFailure.timeout,
          'Position introuvable',
          'Aucune position reçue à temps. Placez-vous à découvert si possible, puis réessayez.',
          false,
        ),
        (
          LocationFailure.unknown,
          'Position introuvable',
          'La position n’a pas pu être lue. Réessayez.',
          false,
        ),
      ]) {
        final FakeHailedGateway gateway = FakeHailedGateway();
        await pumpHailed(
          tester,
          gateway,
          reader: FakeLocationReader()..readError = LocationReadException(cause),
        );

        expect(find.text(title), findsOneWidget, reason: cause.name);
        expect(find.text(text), findsOneWidget, reason: cause.name);
        expect(
          find.text('Prévenez le gestionnaire de flotte.'),
          manager ? findsOneWidget : findsNothing,
          reason: cause.name,
        );
        expect(find.textContaining('réglages'), findsNothing, reason: cause.name);
        expect(find.textContaining('FIDJU ne voit plus'), findsNothing, reason: cause.name);
        expect(button(fr.hailedRetry), findsOneWidget);
        expect(outline(fr.hailedBackToService), findsOneWidget);
        expect(gateway.created, isEmpty);
      }
    });

    testWidgets('« Réessayer » crée la course une fois la position revenue', (tester) async {
      final FakeLocationReader reader = FakeLocationReader()
        ..readError = const LocationReadException(LocationFailure.timeout);
      final FakeHailedGateway gateway = FakeHailedGateway();
      await pumpHailed(tester, gateway, reader: reader);

      reader.readError = null;
      await tester.tap(button(fr.hailedRetry));
      await tester.pumpAndSettle();

      expect(find.text(fr.hailedStatusActive), findsOneWidget);
      expect(gateway.created, hasLength(1));
    });
  });

  group('sans réseau', () {
    testWidgets('« enregistrée sur le téléphone », jamais « en course » confirmée', (tester) async {
      final FakeHailedGateway gateway = queuedCreation();
      await pumpHailed(tester, gateway);

      expect(find.text(fr.hailedQueuedTitle), findsOneWidget);
      expect(find.text(fr.hailedQueuedText), findsOneWidget);
      expect(find.text(fr.hailedQueuedFinish), findsOneWidget);
      expect(find.text(fr.rideOfflineBanner), findsOneWidget);
      // Le cœur n'a rien confirmé : ni statut « En course », ni heure de démarrage, ni prix.
      expect(find.text(fr.hailedStatusActive), findsNothing);
      expect(find.text(fr.hailedStatusQueued), findsOneWidget);
      expect(find.textContaining('démarrée'), findsNothing);
      expect(find.textContaining('FCFA'), findsNothing);
      // La fin de course exige l'identifiant du cœur : le bouton est inactif, mais visible.
      expect(button(fr.rideComplete), findsOneWidget);
      expect(onPressed(tester, button(fr.rideComplete)), isNull);
      expectVisibleWithoutScrolling(tester, button(fr.rideComplete), minHeight: 96);
      expect(outline(fr.hailedAddDropoff), findsNothing);
      expect(gateway.created, hasLength(1));
    });

    testWidgets('retour du réseau : le cœur répond, l\'écran passe « En course · hélée »', (tester) async {
      final FakeHailedGateway gateway = queuedCreation();
      await pumpHailed(tester, gateway);

      gateway.emit('k1', HailedDone(hailedRide()));
      await tester.pumpAndSettle();

      expect(find.text(fr.hailedStatusActive), findsOneWidget);
      expect(find.text(fr.hailedQueuedTitle), findsNothing);
      expect(find.text(fr.offerAmountValue(formatXof(500))), findsOneWidget);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
      expect(onPressed(tester, button(fr.rideComplete)), isNotNull);
    });

    testWidgets('texte à 130 % : l\'écran « enregistrée » ne déborde pas', (tester) async {
      await pumpHailed(tester, queuedCreation(), textScale: 1.3);

      expect(find.text(fr.hailedQueuedTitle), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.rideComplete), minHeight: 96);
      expect(tester.takeException(), isNull);
    });
  });

  group('file purgée par âge (plus de 72 heures)', () {
    testWidgets('création disparue : message honnête et « Revenir au service », sans « Terminer la course »', (tester) async {
      final FakeHailedGateway gateway = queuedCreation();
      final FakeNetworkStatus network = FakeNetworkStatus();
      await pumpHailed(tester, gateway, network: network);
      expect(find.text(fr.hailedQueuedTitle), findsOneWidget);
      expect(onPressed(tester, button(fr.rideComplete)), isNull);

      gateway.pendingKey = null; // purgée par âge, aucun résultat publié
      network.changes.add(true);
      await tester.pumpAndSettle();

      expect(find.text(fr.hailedNotSentTitle), findsOneWidget);
      expect(find.text(fr.hailedNotSentText), findsOneWidget);
      // Rien n'est affirmé sur le serveur, ni course, ni prix, ni attente.
      expect(find.text(fr.hailedQueuedTitle), findsNothing);
      expect(find.text(fr.hailedStatusActive), findsNothing);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
      expect(button(fr.rideComplete), findsNothing);
      expect(button(fr.hailedBackToService), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.hailedBackToService), minHeight: 64);
      expect(onPressed(tester, button(fr.hailedBackToService)), isNotNull);
    });

    testWidgets('texte à 130 % : message et bouton visibles sans défiler', (tester) async {
      final FakeHailedGateway gateway = queuedCreation();
      final FakeNetworkStatus network = FakeNetworkStatus();
      await pumpHailed(tester, gateway, network: network, textScale: 1.3);

      gateway.pendingKey = null;
      network.changes.add(true);
      await tester.pumpAndSettle();

      expect(find.text(fr.hailedNotSentText), findsOneWidget);
      expectVisibleWithoutScrolling(tester, button(fr.hailedBackToService), minHeight: 64);
      expect(tester.takeException(), isNull);
    });

    testWidgets('destination disparue : message, la course continue, « Ajouter la destination » reste offert', (tester) async {
      final FakeHailedGateway gateway = FakeHailedGateway()
        ..dropoffAnswer = ((Landmark _) => const HailedQueued('d1'));
      final FakeNetworkStatus network = FakeNetworkStatus();
      await pumpHailed(tester, gateway, network: network);
      await tester.tap(outline(fr.hailedAddDropoff));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Gare routière'));
      await tester.pumpAndSettle();
      expect(find.text(fr.hailedDropoffQueuedNote), findsOneWidget);

      gateway.pendingDropoff = null;
      network.changes.add(true);
      await tester.pumpAndSettle();

      expect(find.text(fr.hailedDropoffRefusedTitle), findsOneWidget);
      expect(find.text(fr.hailedFailureDropoffNotSent), findsOneWidget);
      expect(find.text(fr.hailedDropoffQueuedNote), findsNothing);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
      expect(find.text(fr.hailedStatusActive), findsOneWidget);
      expect(outline(fr.hailedAddDropoff), findsOneWidget);
      expect(onPressed(tester, button(fr.rideComplete)), isNotNull);
    });
  });

  group('refus du cœur', () {
    testWidgets('409 service non ouvert, 409 course déjà en cours, 403, 401, 422 : messages en français', (tester) async {
      for (final (HailedFailure failure, String text) in <(HailedFailure, String)>[
        (HailedFailure.noOpenShift, fr.hailedFailureNoOpenShift),
        (HailedFailure.rideInProgress, fr.hailedFailureRideInProgress),
        (HailedFailure.forbidden, fr.hailedFailureForbidden),
        (HailedFailure.sessionRequired, fr.hailedFailureSessionRequired),
        (HailedFailure.refused, fr.hailedFailureRefused),
      ]) {
        await pumpHailed(
          tester,
          FakeHailedGateway()..createAnswer = (() => HailedRefused(failure, traceId: 'T-1')),
        );

        expect(find.text(fr.hailedRefusedTitle), findsOneWidget, reason: failure.name);
        expect(find.text(text), findsOneWidget, reason: failure.name);
        expect(find.text(fr.rideTrace('T-1')), findsOneWidget);
        expect(find.text(fr.hailedStatusActive), findsNothing);
        expect(button(fr.hailedBackToService), findsOneWidget);
      }
    });

    testWidgets('refus tardif après une création en file : la course n\'a pas été créée', (tester) async {
      final FakeHailedGateway gateway = queuedCreation();
      await pumpHailed(tester, gateway);

      gateway.emit('k1', const HailedRefused(HailedFailure.rideInProgress));
      await tester.pumpAndSettle();

      expect(find.text(fr.hailedRefusedTitle), findsOneWidget);
      expect(find.text(fr.hailedFailureRideInProgress), findsOneWidget);
      expect(find.text(fr.hailedQueuedTitle), findsNothing);
    });

    testWidgets('réponse illisible : état incertain, rien n\'est affirmé', (tester) async {
      await pumpHailed(
        tester,
        FakeHailedGateway()..createAnswer = (() => const HailedUnknown()),
      );

      expect(find.text(fr.hailedUncertainTitle), findsOneWidget);
      expect(find.text(fr.hailedUncertainText), findsOneWidget);
      expect(find.text(fr.hailedStatusActive), findsNothing);
      expect(find.text(fr.hailedRefusedTitle), findsNothing);
    });

    testWidgets('« Revenir au service » ramène au repos', (tester) async {
      final ProviderContainer c = await pumpHailed(
        tester,
        FakeHailedGateway()..createAnswer = (() => const HailedRefused(HailedFailure.noOpenShift)),
      );

      await tester.tap(button(fr.hailedBackToService));
      await tester.pumpAndSettle();

      expect(c.read(hailedControllerProvider).phase, HailedPhase.idle);
    });
  });

  group('destination facultative', () {
    testWidgets('« Ajouter la destination » propose les repères du cœur, « Plus tard » referme', (tester) async {
      final FakeHailedGateway gateway = FakeHailedGateway();
      await pumpHailed(tester, gateway);

      await tester.tap(outline(fr.hailedAddDropoff));
      await tester.pumpAndSettle();

      expect(find.text(fr.hailedDropoffPickerTitle), findsOneWidget);
      expect(find.text(fr.hailedDropoffPickerHint), findsOneWidget);
      for (final Landmark landmark in demoLandmarks) {
        expect(find.text(landmark.name), findsOneWidget);
        expectVisibleWithoutScrolling(
          tester,
          find.widgetWithText(HailedLandmarkRow, landmark.name),
          minHeight: 64,
        );
      }
      // Écran sans bouton jaune : la décision est le choix lui-même.
      expect(find.byType(RideButton), findsNothing);
      expect(outline(fr.hailedDropoffLater), findsOneWidget);

      await tester.tap(outline(fr.hailedDropoffLater));
      await tester.pumpAndSettle();
      expect(find.text(fr.hailedStatusActive), findsOneWidget);
      expect(gateway.dropoffs, isEmpty);
    });

    testWidgets('le repère choisi devient la destination, sans effet sur le prix', (tester) async {
      final FakeHailedGateway gateway = FakeHailedGateway();
      await pumpHailed(tester, gateway);
      await tester.tap(outline(fr.hailedAddDropoff));
      await tester.pumpAndSettle();

      await tester.tap(find.text('Marché Saint-Maur'));
      await tester.pumpAndSettle();

      expect(gateway.dropoffs.single.$2.name, 'Marché Saint-Maur');
      expect(find.text(fr.hailedDropoffTitle), findsOneWidget);
      expect(find.text('Marché Saint-Maur'), findsOneWidget);
      expect(find.text(fr.offerAmountValue(formatXof(500))), findsOneWidget);
      // La destination est ajoutée : le bouton disparaît.
      expect(outline(fr.hailedAddDropoff), findsNothing);
      expectVisibleWithoutScrolling(tester, button(fr.rideComplete), minHeight: 96);
    });

    testWidgets('sans réseau : destination « enregistrée sur le téléphone », prix inchangé', (tester) async {
      final FakeHailedGateway gateway = FakeHailedGateway()
        ..dropoffAnswer = ((Landmark _) => const HailedQueued('d1'));
      await pumpHailed(tester, gateway);
      await tester.tap(outline(fr.hailedAddDropoff));
      await tester.pumpAndSettle();

      await tester.tap(find.text('Gare routière'));
      await tester.pumpAndSettle();

      expect(find.text('Gare routière'), findsOneWidget);
      expect(find.text(fr.hailedDropoffQueuedNote), findsOneWidget);
      expect(find.text(fr.rideOfflineBanner), findsOneWidget);
      expect(find.text(fr.offerAmountValue(formatXof(500))), findsOneWidget);

      gateway.emit('d1', HailedDone(hailedRide(revision: 2, dropoffLabel: 'Gare routière')));
      await tester.pumpAndSettle();
      expect(find.text(fr.hailedDropoffQueuedNote), findsNothing);
      expect(find.text('Gare routière'), findsOneWidget);
    });

    testWidgets('lecture des repères impossible : message, « Réessayer », « Plus tard »', (tester) async {
      final FakeHailedGateway gateway = FakeHailedGateway()
        ..landmarksError = const NetworkUnavailable(NetworkFailure.unreachable);
      await pumpHailed(tester, gateway);

      await tester.tap(outline(fr.hailedAddDropoff));
      await tester.pumpAndSettle();

      expect(find.text(fr.hailedLandmarksFailedTitle), findsOneWidget);
      expect(find.text(fr.hailedFailureNetwork), findsOneWidget);

      gateway.landmarksError = null;
      await tester.tap(button(fr.hailedRetry));
      await tester.pumpAndSettle();
      expect(find.text(fr.hailedDropoffPickerTitle), findsOneWidget);
    });

    testWidgets('lecture des repères illisible ou refusée (403) : textes de la lecture, pas de « démarrer »', (tester) async {
      for (final (Object error, String text) in <(Object, String)>[
        (const UnexpectedHailedResponse(), fr.hailedFailureLandmarksUnexpected),
        (const ApiProblem(status: 403, code: 'FORBIDDEN'), fr.hailedFailureDropoffForbidden),
      ]) {
        await pumpHailed(tester, FakeHailedGateway()..landmarksError = error);

        await tester.tap(outline(fr.hailedAddDropoff));
        await tester.pumpAndSettle();

        expect(find.text(fr.hailedLandmarksFailedTitle), findsOneWidget);
        expect(find.text(text), findsOneWidget);
        expect(find.text(fr.hailedFailureUnexpected), findsNothing);
        expect(find.text(fr.hailedFailureForbidden), findsNothing);
      }
    });

    testWidgets('destination refusée en 403 : texte neutre, la course est déjà démarrée', (tester) async {
      final FakeHailedGateway gateway = FakeHailedGateway()
        ..dropoffAnswer = ((Landmark _) => const HailedRefused(HailedFailure.forbidden));
      await pumpHailed(tester, gateway);
      await tester.tap(outline(fr.hailedAddDropoff));
      await tester.pumpAndSettle();

      await tester.tap(find.text('Gare routière'));
      await tester.pumpAndSettle();

      expect(find.text(fr.hailedFailureDropoffForbidden), findsOneWidget);
      expect(find.text(fr.hailedFailureForbidden), findsNothing);
    });

    testWidgets('aucun repère : message, jamais de repère inventé', (tester) async {
      await pumpHailed(tester, FakeHailedGateway()..landmarkList = const <Landmark>[]);

      await tester.tap(outline(fr.hailedAddDropoff));
      await tester.pumpAndSettle();

      expect(find.text(fr.hailedLandmarksEmpty), findsOneWidget);
      expect(find.byType(HailedLandmarkRow), findsNothing);
    });

    testWidgets('destination refusée (hors zone) : message et référence, elle peut être refaite', (tester) async {
      final FakeHailedGateway gateway = FakeHailedGateway()
        ..dropoffAnswer = ((Landmark _) =>
            const HailedRefused(HailedFailure.outsideServiceArea, traceId: 'T-422'));
      await pumpHailed(tester, gateway);
      await tester.tap(outline(fr.hailedAddDropoff));
      await tester.pumpAndSettle();

      await tester.tap(find.text('Hôpital régional'));
      await tester.pumpAndSettle();

      expect(find.text(fr.hailedDropoffRefusedTitle), findsOneWidget);
      expect(find.text(fr.hailedFailureOutsideServiceArea), findsOneWidget);
      expect(find.text(fr.rideTrace('T-422')), findsOneWidget);
      expect(outline(fr.hailedAddDropoff), findsOneWidget);
      expect(find.text(fr.hailedStatusActive), findsOneWidget);
    });

    testWidgets('texte à 130 % : la liste défile, « Plus tard » reste visible', (tester) async {
      await pumpHailed(tester, FakeHailedGateway(), textScale: 1.3);

      await tester.tap(outline(fr.hailedAddDropoff));
      await tester.pumpAndSettle();

      expectVisibleWithoutScrolling(tester, outline(fr.hailedDropoffLater), minHeight: 64);
      expect(tester.takeException(), isNull);
    });
  });

  group('fin de course sans destination (choix ouvert, issue #151)', () {
    testWidgets('le refus du cœur est rendu tel quel avec un message clair, la destination peut être ajoutée', (tester) async {
      final FakeRideGateway rides = FakeRideGateway(ride: hailedRide())
        ..answer = ((RideAction _) => const RideActionRefused(RideFailure.dropoffRequired));
      await pumpHailed(tester, FakeHailedGateway(), rides: rides);

      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();

      expect(find.text(fr.hailedDropoffRequired), findsOneWidget);
      expect(find.text(fr.hailedStatusActive), findsOneWidget);
      expect(button(fr.rideComplete), findsOneWidget);
      expect(outline(fr.hailedAddDropoff), findsOneWidget);
      expect(find.text(fr.rideStatusCompleted), findsNothing);

      // La destination est ajoutée, puis la fin de course est refaite : une nouvelle action.
      rides.answer = null;
      await tester.tap(outline(fr.hailedAddDropoff));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Marché Saint-Maur'));
      await tester.pumpAndSettle();
      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();

      expect(rides.performed, hasLength(2));
      expect(find.text(fr.rideStatusCompleted), findsOneWidget);
    });
  });

  group('depuis « Disponible »', () {
    Finder hailedButton() => find.widgetWithText(ServiceButton, fr.hailedButton);

    testWidgets('« Course hélée » : geste clé de 96 dp, avant « Fermer mon service »', (tester) async {
      await pumpAvailable(tester, FakeHailedGateway(), reader: FakeLocationReader());

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(hailedButton(), findsOneWidget);
      expect(find.text(fr.hailedButtonCaption), findsOneWidget);
      expectVisibleWithoutScrolling(tester, hailedButton(), minHeight: 96);
      final Finder close = find.widgetWithText(ServiceButton, fr.serviceCloseShift);
      expectVisibleWithoutScrolling(tester, close, minHeight: 64);
      expect(tester.getTopLeft(hailedButton()).dy, lessThan(tester.getTopLeft(close).dy));
    });

    testWidgets('un seul toucher démarre la course : position, création, « En course · hélée »', (tester) async {
      final FakeHailedGateway gateway = FakeHailedGateway();
      await pumpAvailable(tester, gateway, reader: FakeLocationReader());

      await tester.tap(hailedButton());
      await tester.pumpAndSettle();

      expect(gateway.created, hasLength(1));
      expect(find.text(fr.hailedStatusActive), findsOneWidget);
      expect(find.text(fr.serviceAvailableTitle), findsNothing);
    });

    testWidgets('sans réseau : « enregistrée sur le téléphone », « Disponible » ne revient pas', (tester) async {
      final FakeHailedGateway gateway = queuedCreation();
      await pumpAvailable(tester, gateway, reader: FakeLocationReader());

      await tester.tap(hailedButton());
      await tester.pumpAndSettle();

      expect(find.text(fr.hailedQueuedTitle), findsOneWidget);
      expect(hailedButton(), findsNothing);
      expect(gateway.created, hasLength(1));
    });

    testWidgets('refus puis « Revenir au service » : retour à « Disponible »', (tester) async {
      final FakeHailedGateway gateway = FakeHailedGateway()
        ..createAnswer = (() => const HailedRefused(HailedFailure.noOpenShift));
      await pumpAvailable(tester, gateway, reader: FakeLocationReader());

      await tester.tap(hailedButton());
      await tester.pumpAndSettle();
      expect(find.text(fr.hailedFailureNoOpenShift), findsOneWidget);
      await tester.tap(button(fr.hailedBackToService));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    });

    testWidgets('lecteur de position non fourni par l\'app : « Position introuvable », rien n\'est créé', (tester) async {
      final FakeHailedGateway gateway = FakeHailedGateway();
      await pumpAvailable(tester, gateway);

      await tester.tap(hailedButton());
      await tester.pumpAndSettle();

      expect(find.text(fr.hailedPositionTitle), findsOneWidget);
      expect(gateway.created, isEmpty);
    });

    testWidgets('création purgée de la file : « Revenir au service » ramène à « Disponible »', (tester) async {
      final FakeHailedGateway gateway = queuedCreation();
      final FakeNetworkStatus network = FakeNetworkStatus();
      await pumpAvailable(tester, gateway, reader: FakeLocationReader(), network: network);
      await tester.tap(hailedButton());
      await tester.pumpAndSettle();
      expect(find.text(fr.hailedQueuedTitle), findsOneWidget);

      gateway.pendingKey = null;
      network.changes.add(true);
      await tester.pumpAndSettle();
      expect(find.text(fr.hailedNotSentTitle), findsOneWidget);

      await tester.tap(button(fr.hailedBackToService));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(find.text(fr.hailedNotSentTitle), findsNothing);
      expect(hailedButton(), findsOneWidget);
    });

    testWidgets('parcours complet : terminer, encaisser en espèces, « Je suis disponible », retour à « Disponible »', (tester) async {
      final FakeHailedGateway gateway = FakeHailedGateway();
      final FakeCashGateway cash = FakeCashGateway();
      final FakeRideGateway rides = FakeRideGateway(ride: hailedRide());
      await pumpAvailable(tester, gateway, reader: FakeLocationReader(), rides: rides, cash: cash);

      await tester.tap(hailedButton());
      await tester.pumpAndSettle();
      expect(find.text(fr.hailedStatusActive), findsOneWidget);

      await tester.tap(button(fr.rideComplete));
      await tester.pumpAndSettle();
      expect(find.text(fr.rideStatusCompleted), findsOneWidget);
      // Le cœur a terminé la course : la lecture fraîche de l'encaissement la voit `TERMINEE`.
      rides.ride = hailedRide(status: RideStatus.completed, revision: 5);

      await tester.tap(button(fr.rideCollectCash));
      await tester.pumpAndSettle();
      await tester.tap(button(fr.cashConfirm(fr.offerAmountValue(formatXof(500)))));
      await tester.pumpAndSettle();
      expect(cash.recorded, hasLength(1));
      expect(find.text(fr.cashPaidTitle), findsWidgets);
      // Le cœur a fait passer la course à PAYEE.
      rides.ride = hailedRide(status: RideStatus.paid, revision: 6);

      await tester.tap(button(fr.cashAvailable));
      await tester.pumpAndSettle();

      // Course hélée au repos : « Disponible » et son geste clé sont de retour.
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(hailedButton(), findsOneWidget);
      expect(find.text(fr.hailedStatusActive), findsNothing);
      expect(find.text(fr.rideStatusCompleted), findsNothing);
    });

    testWidgets('création restée en file avant un redémarrage : retrouvée à l\'affichage de « Disponible »', (tester) async {
      final FakeHailedGateway gateway = FakeHailedGateway()..pendingKey = 'k9';
      await pumpAvailable(tester, gateway);

      expect(find.text(fr.hailedQueuedTitle), findsOneWidget);
    });

    testWidgets('texte à 130 % : les deux boutons restent utilisables', (tester) async {
      await pumpAvailable(tester, FakeHailedGateway(), reader: FakeLocationReader(), textScale: 1.3);

      expect(hailedButton(), findsOneWidget);
      expect(tester.takeException(), isNull);
      await tester.tap(hailedButton());
      await tester.pumpAndSettle();
      expect(find.text(fr.hailedStatusActive), findsOneWidget);
    });
  });

  group('textes', () {
    test('« téléphone », jamais « tablette » (ADR 0058), français seul (ADR 0057)', () {
      final Map<String, Object?> arb =
          jsonDecode(File('lib/l10n/app_fr.arb').readAsStringSync()) as Map<String, Object?>;
      final Iterable<MapEntry<String, Object?>> hailed = arb.entries.where(
        (MapEntry<String, Object?> e) => e.key.startsWith('hailed') && e.value is String,
      );
      expect(hailed, isNotEmpty);
      for (final MapEntry<String, Object?> entry in hailed) {
        expect((entry.value! as String).toLowerCase(), isNot(contains('tablette')), reason: entry.key);
      }
      expect(AppLocalizations.supportedLocales, const <Locale>[Locale('fr')]);
    });
  });
}
