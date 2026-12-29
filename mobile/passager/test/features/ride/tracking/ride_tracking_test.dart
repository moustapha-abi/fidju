import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/order/order_controller.dart';
import 'package:passager/features/ride/order/ride_api.dart';
import 'package:passager/features/ride/price/price_providers.dart';
import 'package:passager/features/ride/price/xof_format.dart';
import 'package:passager/features/ride/tracking/ride_tracking.dart';
import 'package:passager/features/ride/tracking/tracked_ride.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../../alert/alert_fakes.dart' show FakeNetworkStatus;
import '../order/support.dart' show FakeSession, listedRide, pumpFrames, rideId, ridePage;
import '../price/support.dart';
import 'support.dart';

final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

const ValueKey<String> _title = ValueKey<String>('tracking-status');

void main() {
  group('TrackedRide.fromJson', () {
    test('lit le statut, la révision, le montant dû, le chauffeur et le véhicule', () {
      final TrackedRide ride = TrackedRide.fromJson(
        trackedRideJson(
          status: 'SUR_PLACE',
          revision: 7,
          method: 'CASH',
          due: 700,
          driver: driverJson(rating: 4.8),
          vehicle: vehicleJson(),
        ),
      );

      expect(ride.id, rideId);
      expect(ride.status, 'SUR_PLACE');
      expect(ride.stage, TrackingStage.arrived);
      expect(ride.revision, 7);
      expect(ride.amountDueXof, 700);
      expect(ride.paymentMethod, PassengerPaymentMethod.cash);
      expect(ride.destinationName, 'Gare routière');
      expect(ride.driver!.firstName, 'Modou');
      expect(ride.driver!.averageRating, 4.8);
      expect(ride.vehicle!.plateNumber, 'ZG-0000-A');
      expect(ride.vehicle!.fleetNumber, '2');
      expect(ride.anonymized, isFalse);
    });

    test('chaque statut du contrat donne son étape', () {
      const Map<String, TrackingStage> expected = <String, TrackingStage>{
        'DEMANDEE': TrackingStage.searching,
        'RECHERCHE': TrackingStage.searching,
        'DISPATCH_OPERATEUR': TrackingStage.operatorDispatch,
        'ACCEPTEE': TrackingStage.accepted,
        'SUR_PLACE': TrackingStage.arrived,
        'EN_COURSE': TrackingStage.inProgress,
        'TERMINEE': TrackingStage.completed,
        'PAYEE': TrackingStage.paid,
        'ANNULEE': TrackingStage.cancelled,
        'AUTRE': TrackingStage.unknown,
      };
      for (final MapEntry<String, TrackingStage> entry in expected.entries) {
        expect(
          TrackedRide.fromJson(trackedRideJson(status: entry.key)).stage,
          entry.value,
          reason: entry.key,
        );
      }
    });

    test('la note est lue entière ou décimale, et absente ou nulle vaut null', () {
      expect(
        TrackedRide.fromJson(trackedRideJson(driver: driverJson(rating: 5))).driver!.averageRating,
        5.0,
      );
      expect(
        TrackedRide.fromJson(trackedRideJson(driver: driverJson(rating: null))).driver!.averageRating,
        isNull,
      );
      final Map<String, Object?> withoutField = driverJson()..remove('averageRating');
      expect(
        TrackedRide.fromJson(trackedRideJson(driver: withoutField)).driver!.averageRating,
        isNull,
      );
    });

    test('course anonymisée : sans départ ni arrivée, sans erreur', () {
      final TrackedRide ride = TrackedRide.fromJson(
        trackedRideJson(status: 'EN_COURSE', anonymized: true),
      );

      expect(ride.anonymized, isTrue);
      expect(ride.destinationName, isNull);
      expect(ride.stage, TrackingStage.inProgress);
    });

    test('un chauffeur ou un véhicule illisible est ignoré, le statut reste', () {
      final TrackedRide ride = TrackedRide.fromJson(
        trackedRideJson(
          driver: <String, Object?>{'id': driverId},
          vehicle: <String, Object?>{'id': 'x'},
        ),
      );

      expect(ride.driver, isNull);
      expect(ride.vehicle, isNull);
      expect(ride.status, 'ACCEPTEE');
    });

    test('un champ requis absent est refusé', () {
      for (final String field in <String>['id', 'status', 'revision', 'amountDueXof', 'paymentMethod']) {
        final Map<String, Object?> json = trackedRideJson()..remove(field);
        expect(() => TrackedRide.fromJson(json), throwsFormatException, reason: field);
      }
      expect(() => TrackedRide.fromJson('pas une course'), throwsFormatException);
    });

    test('la course commandée sert de point de départ, de révision 0', () {
      final TrackedRide seed = TrackedRide.fromPlaced(placedRide);

      expect(seed.revision, 0);
      expect(seed.stage, TrackingStage.searching);
      expect(seed.amountDueXof, 500);
      expect(seed.destinationName, 'Gare routière');
    });
  });

  group('formatRating', () {
    test('la valeur reçue avec une virgule, sans arrondi', () {
      expect(formatRating(4.8), '4,8');
      expect(formatRating(5), '5,0');
      expect(formatRating(1), '1,0');
      expect(formatRating(4.75), '4,75');
    });
  });

  group('RideApi.getRide', () {
    test('GET /api/v1/rides/{rideId} avec le jeton, et lit la course', () async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(trackedRideJson(status: 'EN_COURSE', revision: 3));

      final TrackedRide ride = await RideApi(backend.client).getRide(rideId);

      expect(backend.rideCalls.single.path, '/api/v1/rides/$rideId');
      expect(ride.status, 'EN_COURSE');
      expect(ride.revision, 3);
    });

    test('chaque échec est classé, sans donnée de la course', () async {
      for (final (Object failure, TrackingFailureKind kind) in <(Object, TrackingFailureKind)>[
        (const NetworkUnavailable(NetworkFailure.unreachable), TrackingFailureKind.offline),
        (const NetworkUnavailable(NetworkFailure.timeout), TrackingFailureKind.failed),
        (problem(500), TrackingFailureKind.failed),
        (<String, Object?>{'id': rideId}, TrackingFailureKind.failed),
        (problem(401), TrackingFailureKind.sessionExpired),
        (problem(403, code: 'ACCOUNT_DISABLED'), TrackingFailureKind.accountDisabled),
        (problem(403), TrackingFailureKind.forbidden),
        (problem(404, code: 'RESOURCE_NOT_FOUND'), TrackingFailureKind.notFound),
        (problem(429), TrackingFailureKind.rateLimited),
      ]) {
        final TrackingBackend backend = TrackingBackend()..rideScript.add(failure);
        try {
          await RideApi(backend.client).getRide(rideId);
          fail('une erreur était attendue');
        } on TrackingFailure catch (e) {
          expect(e.kind, kind);
          expect(e.toString(), 'TrackingFailure(${kind.name})');
        }
      }
    });
  });

  group('suivi : étapes', () {
    testWidgets('départ sur la course commandée : « Recherche d\'un chauffeur… »', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(const NetworkUnavailable(NetworkFailure.unreachable));

      await pumpTracking(tester, backend: backend);

      expect(find.text(fr.trackingSearchingTitle), findsOneWidget);
      expect(find.text('Gare routière'), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    testWidgets('RECHERCHE puis ACCEPTEE : étapes, bandeau et carte du chauffeur', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(
          trackedRideJson(driver: driverJson(rating: 4.8), vehicle: vehicleJson()),
        );
      final SemanticsHandle semantics = tester.ensureSemantics();

      await pumpTracking(tester, backend: backend);

      expect(find.text(fr.trackingSearchingTitle), findsNothing);
      expect(find.descendant(of: find.byKey(_title), matching: find.text(fr.trackingAcceptedTitle)), findsOneWidget);
      expect(find.text(fr.trackingStepAccepted), findsOneWidget);
      expect(find.text(fr.trackingStepArrived), findsOneWidget);
      expect(find.text(fr.trackingStepInProgress), findsOneWidget);
      expect(
        find.bySemanticsLabel(
          fr.trackingStepSemantics('1', fr.trackingStepAccepted, fr.trackingStepCurrent),
        ),
        findsOneWidget,
      );
      expect(
        find.bySemanticsLabel(
          fr.trackingStepSemantics('2', fr.trackingStepArrived, fr.trackingStepUpcoming),
        ),
        findsOneWidget,
      );
      expect(find.text('Modou'), findsOneWidget);
      expect(find.text('M'), findsOneWidget, reason: 'avatar à la seule initiale (ADR 0018)');
      expect(find.text(fr.trackingVehicle('2', 'ZG-0000-A')), findsOneWidget);
      expect(find.text(fr.trackingSummary(formatXofNumber(500), fr.pricePaymentWave)), findsOneWidget);
      expect(tester.takeException(), isNull);
      semantics.dispose();
    });

    testWidgets('ACCEPTEE, SUR_PLACE, EN_COURSE : le statut suit les relectures', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(revision: 2, driver: driverJson()),
          trackedRideJson(status: 'SUR_PLACE', revision: 3, driver: driverJson()),
          trackedRideJson(status: 'EN_COURSE', revision: 4, driver: driverJson()),
        ]);
      final SemanticsHandle semantics = tester.ensureSemantics();
      await pumpTracking(tester, backend: backend);

      Finder title(String text) =>
          find.descendant(of: find.byKey(_title), matching: find.text(text));
      expect(title(fr.trackingAcceptedTitle), findsOneWidget);

      await elapse(tester, pollInterval);
      expect(title(fr.trackingArrivedTitle), findsOneWidget);
      expect(
        find.bySemanticsLabel(
          fr.trackingStepSemantics('1', fr.trackingStepAccepted, fr.trackingStepDone),
        ),
        findsOneWidget,
      );
      expect(
        find.bySemanticsLabel(
          fr.trackingStepSemantics('2', fr.trackingStepArrived, fr.trackingStepCurrent),
        ),
        findsOneWidget,
      );

      await elapse(tester, pollInterval);
      expect(title(fr.trackingInProgressToTitle('Gare routière')), findsOneWidget);
      expect(
        find.bySemanticsLabel(
          fr.trackingStepSemantics('3', fr.trackingStepInProgress, fr.trackingStepCurrent),
        ),
        findsOneWidget,
      );
      expect(backend.rideCalls, hasLength(3));
      expect(tester.takeException(), isNull);
      semantics.dispose();
    });

    testWidgets('l\'étape annoncée est une région vivante', (WidgetTester tester) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(trackedRideJson(driver: driverJson()));

      await pumpTracking(tester, backend: backend);

      final Finder live = find.byWidgetPredicate(
        (Widget w) => w is Semantics && w.properties.liveRegion == true,
      );
      expect(
        find.descendant(of: live, matching: find.text(fr.trackingAcceptedTitle)),
        findsOneWidget,
      );
    });

    testWidgets('une révision plus ancienne ou égale est ignorée', (WidgetTester tester) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(status: 'EN_COURSE', revision: 5),
          trackedRideJson(revision: 3),
          trackedRideJson(status: 'SUR_PLACE', revision: 5),
        ]);
      await pumpTracking(tester, backend: backend);
      expect(find.text(fr.trackingStepInProgress), findsOneWidget);

      await elapse(tester, pollInterval);
      await elapse(tester, pollInterval);

      expect(backend.rideCalls, hasLength(3));
      expect(
        find.descendant(
          of: find.byKey(_title),
          matching: find.text(fr.trackingInProgressToTitle('Gare routière')),
        ),
        findsOneWidget,
      );
    });

    testWidgets('DISPATCH_OPERATEUR : message d\'attente de l\'opérateur, pas la recherche', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(trackedRideJson(status: 'DISPATCH_OPERATEUR'));

      await pumpTracking(tester, backend: backend);

      expect(find.text('Tous les tricycles sont occupés'), findsOneWidget);
      expect(
        find.text(
          'Un opérateur FIDJU a reçu votre demande et vous attribue le prochain '
          'tricycle libre. Restez sur cet écran, nous vous prévenons.',
        ),
        findsOneWidget,
      );
      expect(find.text(fr.trackingOperatorDispatchTitle), findsOneWidget);
      expect(find.text(fr.trackingSearchingTitle), findsNothing);
      // Récapitulatif de la course et aucun bouton d'appel (aucun numéro servi).
      expect(find.byKey(const ValueKey<String>('tracking-summary')), findsOneWidget);
      expect(find.text('Gare routière'), findsOneWidget);
      expect(find.byType(FilledButton), findsNothing);
      expect(find.byType(OutlinedButton), findsNothing);
    });

    for (final String status in <String>['DEMANDEE', 'RECHERCHE']) {
      testWidgets('$status : « Recherche d\'un chauffeur… » inchangé', (
        WidgetTester tester,
      ) async {
        final TrackingBackend backend = TrackingBackend()
          ..rideScript.add(trackedRideJson(status: status));

        await pumpTracking(tester, backend: backend);

        expect(find.text(fr.trackingSearchingTitle), findsOneWidget);
        expect(find.text(fr.trackingSearchingText), findsOneWidget);
        expect(find.text(fr.trackingOperatorDispatchTitle), findsNothing);
      });
    }

    testWidgets('DISPATCH_OPERATEUR, puis plus de réseau : le message reste avec le bandeau', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(status: 'DISPATCH_OPERATEUR'),
          const NetworkUnavailable(NetworkFailure.unreachable),
        ]);

      await pumpTracking(tester, backend: backend);
      await elapse(tester, pollInterval);

      expect(find.text(fr.trackingOffline), findsOneWidget);
      expect(find.text(fr.trackingOperatorDispatchTitle), findsOneWidget);
    });

    testWidgets('la relecture fait passer RECHERCHE, DISPATCH_OPERATEUR puis ACCEPTEE', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(status: 'RECHERCHE', revision: 1),
          trackedRideJson(status: 'DISPATCH_OPERATEUR', revision: 2),
          trackedRideJson(
            status: 'ACCEPTEE',
            revision: 3,
            driver: driverJson(),
            vehicle: vehicleJson(),
          ),
        ]);

      await pumpTracking(tester, backend: backend);
      expect(find.text(fr.trackingSearchingTitle), findsOneWidget);

      await elapse(tester, pollInterval);
      expect(find.text(fr.trackingOperatorDispatchTitle), findsOneWidget);
      expect(find.text(fr.trackingSearchingTitle), findsNothing);

      await elapse(tester, pollInterval);
      expect(find.text(fr.trackingAcceptedTitle), findsOneWidget);
      expect(find.text(fr.trackingOperatorDispatchTitle), findsNothing);
    });

    testWidgets('statut inconnu : un message, pas d\'écran vide', (WidgetTester tester) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(trackedRideJson(status: 'NOUVEAU_STATUT'));

      await pumpTracking(tester, backend: backend);

      expect(find.text(fr.trackingUnknownStatus), findsOneWidget);
      expect(find.byKey(const ValueKey<String>('tracking-summary')), findsOneWidget);
    });
  });

  group('suivi : note du chauffeur (ADR 0033)', () {
    Future<void> showAccepted(WidgetTester tester, Object? rating) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(
          trackedRideJson(
            driver: driverJson(rating: rating as num?),
            vehicle: vehicleJson(),
          ),
        );
      await pumpTracking(tester, backend: backend);
    }

    testWidgets('note non nulle : « 4,8 » et l\'étoile, annoncée « Note moyenne 4,8 sur 5 »', (
      WidgetTester tester,
    ) async {
      final SemanticsHandle semantics = tester.ensureSemantics();

      await showAccepted(tester, 4.8);

      expect(find.text('4,8'), findsOneWidget);
      expect(find.byIcon(Icons.star_rounded), findsOneWidget);
      expect(find.text(fr.trackingDriverNew), findsNothing);
      expect(find.bySemanticsLabel(fr.trackingDriverRatingSemantics('4,8')), findsOneWidget);
      expect(fr.trackingDriverRatingSemantics('4,8'), 'Note moyenne 4,8 sur 5');
      semantics.dispose();
    });

    testWidgets('note entière : « 5,0 »', (WidgetTester tester) async {
      await showAccepted(tester, 5);

      expect(find.text('5,0'), findsOneWidget);
      expect(find.text('5'), findsNothing);
    });

    testWidgets('note nulle : « Nouveau chauffeur », sans moyenne', (WidgetTester tester) async {
      await showAccepted(tester, null);

      expect(find.text(fr.trackingDriverNew), findsOneWidget);
      expect(find.byKey(const ValueKey<String>('tracking-rating')), findsNothing);
      expect(find.byIcon(Icons.star_rounded), findsNothing);
    });

    testWidgets('« Nouveau chauffeur » sur les trois écrans de suivi', (WidgetTester tester) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(revision: 2, driver: driverJson(rating: null)),
          trackedRideJson(status: 'SUR_PLACE', revision: 3, driver: driverJson(rating: null)),
          trackedRideJson(status: 'EN_COURSE', revision: 4, driver: driverJson(rating: null)),
        ]);
      await pumpTracking(tester, backend: backend);
      expect(find.text(fr.trackingDriverNew), findsOneWidget);

      await elapse(tester, pollInterval);
      expect(find.text(fr.trackingDriverNew), findsOneWidget);

      await elapse(tester, pollInterval);
      expect(find.text(fr.trackingDriverNew), findsOneWidget);
    });

    testWidgets('la valeur reçue n\'est ni recalculée ni arrondie', (WidgetTester tester) async {
      await showAccepted(tester, 4.75);

      expect(find.text('4,75'), findsOneWidget);
    });

    testWidgets('sans chauffeur servi : pas de carte, ni « Nouveau chauffeur » ni note', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()..rideScript.add(trackedRideJson());

      await pumpTracking(tester, backend: backend);

      expect(find.byKey(const ValueKey<String>('tracking-driver')), findsNothing);
      expect(find.text(fr.trackingDriverNew), findsNothing);
      expect(find.text(fr.trackingAcceptedTitle), findsOneWidget);
    });

    testWidgets('véhicule seul : la carte garde un nom neutre, sans note', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(trackedRideJson(vehicle: vehicleJson(fleet: null)));

      await pumpTracking(tester, backend: backend);

      expect(find.byKey(const ValueKey<String>('tracking-driver')), findsOneWidget);
      expect(find.text(fr.trackingDriverFallback), findsOneWidget);
      expect(find.text(fr.trackingVehiclePlate('ZG-0000-A')), findsOneWidget);
      expect(find.text(fr.trackingDriverNew), findsNothing);
    });

    testWidgets('à l\'arrivée (TERMINEE), plus de carte du chauffeur', (WidgetTester tester) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(
          trackedRideJson(status: 'TERMINEE', driver: driverJson(rating: null)),
        );

      await pumpTracking(tester, backend: backend);

      expect(find.byKey(const ValueKey<String>('tracking-driver')), findsNothing);
      expect(find.text(fr.trackingDriverNew), findsNothing);
    });
  });

  group('suivi : course terminée', () {
    testWidgets('TERMINEE : arrivée et montant dû, prix annoncé', (WidgetTester tester) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(trackedRideJson(status: 'TERMINEE', revision: 5, due: 1500));

      await pumpTracking(tester, backend: backend);

      expect(find.text(fr.trackingCompletedTitle), findsOneWidget);
      expect(find.text(fr.trackingAmountDueLabel), findsOneWidget);
      expect(find.text(fr.priceAmount(formatXofNumber(1500))), findsOneWidget);
      expect(find.text(fr.priceOfferFixed), findsOneWidget);
      expect(find.text('Gare routière'), findsOneWidget);
      // Wave : le paiement en ligne et le repli en espèces sont proposés (L1-PAY-02).
      expect(find.text(fr.wavePay(fr.priceAmount(formatXofNumber(1500)))), findsOneWidget);
      expect(find.text(fr.wavePayCash), findsOneWidget);
      expect(find.byType(StatusBanner), findsNothing);
    });

    testWidgets('TERMINEE en espèces : la consigne de paiement', (WidgetTester tester) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(trackedRideJson(status: 'TERMINEE', method: 'CASH', due: 500));

      await pumpTracking(tester, backend: backend);

      expect(
        find.text(fr.trackingCashInstruction(fr.priceAmount(formatXofNumber(500)))),
        findsOneWidget,
      );
    });

    testWidgets('TERMINEE puis PAYEE : la relecture continue jusqu\'à la course payée', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(status: 'TERMINEE', revision: 5),
          trackedRideJson(status: 'PAYEE', revision: 6),
        ]);
      await pumpTracking(
        tester,
        backend: backend,
        overrides: <Override>[networkStatusProvider.overrideWithValue(FakeNetworkStatus())],
      );
      expect(find.text(fr.trackingCompletedTitle), findsOneWidget);

      await elapse(tester, pollInterval);
      expect(find.text(fr.trackingPaidTitle), findsOneWidget);
      expect(find.text(fr.trackingPaidText), findsOneWidget);

      // Course close : plus de relecture.
      await elapse(tester, pollInterval * 3);
      expect(backend.rideCalls, hasLength(2));
    });
  });

  group('suivi : course annulée', () {
    testWidgets('ANNULEE reçue pendant le suivi : message clair, retour à l\'accueil', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(driver: driverJson(), revision: 2),
          trackedRideJson(status: 'ANNULEE', revision: 3),
        ]);
      final ProviderContainer container = await pumpTracking(tester, backend: backend);
      expect(find.text(fr.trackingStepAccepted), findsOneWidget);

      await elapse(tester, pollInterval);

      expect(find.text(fr.trackingCancelledTitle), findsOneWidget);
      expect(find.text(fr.trackingCancelledText), findsOneWidget);
      expect(find.text(fr.trackingStepAccepted), findsNothing);
      expect(find.byType(CircularProgressIndicator), findsNothing);
      // Course close : plus de relecture.
      await elapse(tester, pollInterval * 3);
      expect(backend.rideCalls, hasLength(2));

      await tester.tap(find.text(fr.trackingBackHome));
      await pumpFrames(tester);

      expect(find.text('accueil'), findsOneWidget);
      expect(container.read(orderProvider).ride, isNull);
      expect(container.read(orderProvider).phase, OrderPhase.idle);
    });

    testWidgets('ANNULEE d\'une course anonymisée : le même message, sans erreur', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(trackedRideJson(status: 'ANNULEE', anonymized: true));

      await pumpTracking(tester, backend: backend);

      expect(find.text(fr.trackingCancelledTitle), findsOneWidget);
      expect(tester.takeException(), isNull);
    });
  });

  group('suivi : course annulée, qui a annulé (L1-RID-04)', () {
    Finder inLiveRegion(String text) => find.ancestor(
      of: find.text(text),
      matching: find.byWidgetPredicate(
        (Widget w) => w is Semantics && w.properties.liveRegion == true,
      ),
    );

    Future<void> pumpCancelled(WidgetTester tester, Object? cancellation, {double scale = 1}) {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(trackedRideJson(status: 'ANNULEE', cancellation: cancellation));
      return pumpTracking(tester, backend: backend, textScale: scale);
    }

    testWidgets('DRIVER : la ligne du chauffeur, puis « Rien ne vous a été débité. »', (
      WidgetTester tester,
    ) async {
      final SemanticsHandle semantics = tester.ensureSemantics();
      await pumpCancelled(tester, cancellationJson('DRIVER'));

      expect(find.text('Course annulée'), findsOneWidget);
      expect(find.text('Votre chauffeur a annulé la course.'), findsOneWidget);
      expect(find.text('Rien ne vous a été débité.'), findsOneWidget);
      expect(find.text("Retour à l'accueil"), findsOneWidget);
      final double lead = tester.getTopLeft(find.text(fr.trackingCancelledByDriver)).dy;
      expect(lead, lessThan(tester.getTopLeft(find.text(fr.trackingCancelledText)).dy));
      expect(lead, greaterThan(tester.getTopLeft(find.text(fr.trackingCancelledTitle)).dy));
      // Lue par le lecteur d'écran, dans la région en direct qui annonce le changement.
      expect(inLiveRegion(fr.trackingCancelledByDriver), findsWidgets);
      expect(find.bySemanticsLabel(RegExp('Votre chauffeur a annulé')), findsOneWidget);
      semantics.dispose();
    });

    testWidgets('OPERATOR : la ligne de l\'opérateur', (WidgetTester tester) async {
      await pumpCancelled(tester, cancellationJson('OPERATOR'));

      expect(find.text('Un opérateur FIDJU a annulé la course.'), findsOneWidget);
      expect(find.text(fr.trackingCancelledByDriver), findsNothing);
      expect(find.text(fr.trackingCancelledText), findsOneWidget);
      expect(inLiveRegion(fr.trackingCancelledByOperator), findsWidgets);
    });

    final Map<String, Object?> noRole = <String, Object?>{
      'cancelledBy': <String, Object?>{'userId': null},
    };
    final Map<String, Object?> cases = <String, Object?>{
      'PASSENGER': cancellationJson('PASSENGER'),
      'FLEET_MANAGER': cancellationJson('FLEET_MANAGER'),
      'SUPPORT': cancellationJson('SUPPORT'),
      'ADMIN': cancellationJson('ADMIN'),
      'SYSTEM': cancellationJson('SYSTEM'),
      'rôle inconnu': cancellationJson('ROBOT'),
      'rôle en minuscules': cancellationJson('driver'),
      'rôle absent': noRole,
      'rôle illisible': <String, Object?>{
        'cancelledBy': <String, Object?>{'role': 7},
      },
      'auteur illisible': <String, Object?>{'cancelledBy': 'DRIVER'},
      'cancellation illisible': 'DRIVER',
      'cancellation absente': null,
    };
    for (final MapEntry<String, Object?> entry in cases.entries) {
      testWidgets('${entry.key} : écran inchangé, aucune ligne en plus, aucune erreur', (
        WidgetTester tester,
      ) async {
        await pumpCancelled(tester, entry.value);

        expect(find.text(fr.trackingCancelledTitle), findsOneWidget);
        expect(find.text(fr.trackingCancelledText), findsOneWidget);
        expect(find.text(fr.trackingCancelledByDriver), findsNothing);
        expect(find.text(fr.trackingCancelledByOperator), findsNothing);
        expect(find.text(fr.trackingBackHome), findsOneWidget);
        expect(tester.takeException(), isNull);
      });
    }

    testWidgets('course anonymisée sans motif ni auteur lisible : écran actuel', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(
          trackedRideJson(
            status: 'ANNULEE',
            anonymized: true,
            cancellation: cancellationJson('PASSENGER', reason: null),
          ),
        );
      await pumpTracking(tester, backend: backend);

      expect(find.text(fr.trackingCancelledText), findsOneWidget);
      expect(find.text(fr.trackingCancelledByDriver), findsNothing);
      expect(tester.takeException(), isNull);
    });

    testWidgets('course anonymisée annulée par le chauffeur, sans motif : la ligne reste', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(
          trackedRideJson(
            status: 'ANNULEE',
            anonymized: true,
            cancellation: cancellationJson('DRIVER', reason: null),
          ),
        );
      await pumpTracking(tester, backend: backend);

      expect(find.text(fr.trackingCancelledByDriver), findsOneWidget);
      expect(find.text(fr.trackingCancelledText), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    test('le statut n\'est jamais perdu par une annulation illisible', () {
      for (final Object? bad in <Object?>[null, 3, 'x', <Object?>[], <String, Object?>{}]) {
        final TrackedRide ride = TrackedRide.fromJson(
          trackedRideJson(status: 'ANNULEE', revision: 5, cancellation: bad),
        );
        expect(ride.stage, TrackingStage.cancelled);
        expect(ride.revision, 5);
        expect(ride.cancelledBy, isNull);
      }
    });

    test('le motif n\'est ni lu, ni gardé, ni exposé par toString', () {
      final TrackedRide ride = TrackedRide.fromJson(
        trackedRideJson(status: 'ANNULEE', cancellation: cancellationJson('DRIVER')),
      );

      expect(ride.cancelledBy, CancellationAuthor.driver);
      expect(ride.toString(), 'TrackedRide(ANNULEE)');
      expect(ride.toString(), isNot(contains(cancellationReasonProbe)));
    });

    testWidgets('motif distinctif dans le JSON : absent de l\'écran, comme tout nom du chauffeur', (
      WidgetTester tester,
    ) async {
      final SemanticsHandle semantics = tester.ensureSemantics();
      for (final String role in <String>['DRIVER', 'OPERATOR']) {
        await pumpCancelled(tester, cancellationJson(role));

        expect(find.textContaining(cancellationReasonProbe), findsNothing);
        expect(find.textContaining('NOM-SECRET'), findsNothing);
        expect(find.bySemanticsLabel(RegExp(cancellationReasonProbe)), findsNothing);
        expect(find.text('Modou'), findsNothing);
        await tester.pumpWidget(const SizedBox());
      }
      semantics.dispose();
    });

    for (final double scale in <double>[1.3, 2]) {
      testWidgets('texte à ${(scale * 100).round()} % : sans débordement, les deux lignes lisibles', (
        WidgetTester tester,
      ) async {
        for (final String role in <String>['DRIVER', 'OPERATOR']) {
          await pumpCancelled(tester, cancellationJson(role), scale: scale);

          expect(tester.takeException(), isNull, reason: role);
          expect(find.text(fr.trackingCancelledText), findsOneWidget);
          expect(find.text(fr.trackingBackHome), findsOneWidget);
          await tester.pumpWidget(const SizedBox());
        }
      });
    }

    testWidgets('acceptée puis annulée par relecture : la ligne apparaît ; un état plus ancien ne la retire pas', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(driver: driverJson(), revision: 2),
          trackedRideJson(
            status: 'ANNULEE',
            revision: 3,
            cancellation: cancellationJson('DRIVER'),
          ),
        ]);
      final ProviderContainer container = await pumpTracking(tester, backend: backend);
      expect(find.text(fr.trackingCancelledByDriver), findsNothing);

      await elapse(tester, pollInterval);
      expect(find.text(fr.trackingCancelledByDriver), findsOneWidget);

      container
          .read(rideTrackingProvider.notifier)
          .applyRide(TrackedRide.fromJson(trackedRideJson(revision: 2, driver: driverJson())));
      await pumpFrames(tester);

      expect(find.text(fr.trackingCancelledByDriver), findsOneWidget);
      expect(find.text(fr.trackingCancelledText), findsOneWidget);
    });
  });

  group('suivi : réseau dégradé', () {
    testWidgets('sans réseau : le dernier statut connu reste, avec un bandeau', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(status: 'EN_COURSE', revision: 4, driver: driverJson()),
          const NetworkUnavailable(NetworkFailure.unreachable),
        ]);
      await pumpTracking(tester, backend: backend);
      expect(find.byKey(const ValueKey<String>('tracking-offline')), findsNothing);

      await elapse(tester, pollInterval);

      expect(find.text(fr.trackingOffline), findsOneWidget);
      expect(
        find.descendant(
          of: find.byKey(_title),
          matching: find.text(fr.trackingInProgressToTitle('Gare routière')),
        ),
        findsOneWidget,
      );
      expect(find.text('Modou'), findsOneWidget);
      expect(find.text(fr.trackingNoRide), findsNothing);
      expect(tester.takeException(), isNull);
    });

    testWidgets('dès le départ sans réseau : la course commandée reste affichée', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(const NetworkUnavailable(NetworkFailure.unreachable));

      await pumpTracking(tester, backend: backend);

      expect(find.text(fr.trackingOffline), findsOneWidget);
      expect(find.text(fr.trackingSearchingTitle), findsOneWidget);
    });

    testWidgets('au retour du réseau : le bandeau disparaît, le statut avance', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          const NetworkUnavailable(NetworkFailure.unreachable),
          problem(503),
          trackedRideJson(status: 'SUR_PLACE', revision: 3, driver: driverJson()),
        ]);
      await pumpTracking(tester, backend: backend);
      expect(find.text(fr.trackingOffline), findsOneWidget);

      await elapse(tester, pollInterval);
      // Une panne du cœur n'est pas une absence de réseau : un autre message.
      expect(find.text(fr.trackingOffline), findsNothing);
      expect(find.text(fr.trackingUnavailable), findsOneWidget);

      await elapse(tester, pollInterval);
      expect(find.text(fr.trackingOffline), findsNothing);
      expect(find.text(fr.trackingUnavailable), findsNothing);
      expect(find.text(fr.trackingArrivedTitle), findsOneWidget);
    });

    testWidgets('réponse illisible : le dernier statut est gardé, sans plantage', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(<String, Object?>{'id': rideId});

      await pumpTracking(tester, backend: backend);

      expect(find.text(fr.trackingUnavailable), findsOneWidget);
      expect(find.text(fr.trackingOffline), findsNothing);
      expect(find.text(fr.trackingSearchingTitle), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    testWidgets('une seule relecture à la fois', (WidgetTester tester) async {
      final Completer<ApiResponse> held = Completer<ApiResponse>();
      final TrackingBackend backend = TrackingBackend()..rideScript.add(held);
      await pumpTracking(tester, backend: backend);
      expect(backend.rideCalls, hasLength(1));

      await elapse(tester, pollInterval * 3);
      expect(backend.rideCalls, hasLength(1), reason: 'la première lecture n\'est pas rendue');

      held.complete(
        ApiResponse(
          status: 200,
          headers: const <String, String>{},
          json: trackedRideJson(revision: 2, driver: driverJson()),
        ),
      );
      await pumpFrames(tester);
      expect(find.text(fr.trackingAcceptedTitle), findsOneWidget);
    });

    testWidgets('la course suivie change pendant une lecture : la réponse est écartée', (
      WidgetTester tester,
    ) async {
      final Completer<ApiResponse> held = Completer<ApiResponse>();
      final TrackingBackend backend = TrackingBackend()..rideScript.add(held);
      final ProviderContainer container = await pumpTracking(tester, backend: backend);

      container.read(orderProvider.notifier).finish();
      held.complete(
        ApiResponse(
          status: 200,
          headers: const <String, String>{},
          json: trackedRideJson(status: 'EN_COURSE', revision: 9),
        ),
      );
      await pumpFrames(tester);

      expect(container.read(rideTrackingProvider).ride, isNull);
      expect(find.text(fr.trackingNoRide), findsOneWidget);
    });

    testWidgets('la session change pendant une lecture : son échec est écarté', (
      WidgetTester tester,
    ) async {
      final Completer<ApiResponse> held = Completer<ApiResponse>();
      final TrackingBackend backend = TrackingBackend()..rideScript.add(held);
      final ProviderContainer container = await pumpTracking(tester, backend: backend);
      final FakeSession session = container.read(sessionControllerProvider.notifier) as FakeSession;

      session.epoch++;
      held.completeError(problem(404, code: 'RESOURCE_NOT_FOUND'));
      await pumpFrames(tester);

      expect(container.read(rideTrackingProvider).issue, isNull);
      expect(container.read(rideTrackingProvider).ride, isNotNull);
      expect(find.text(fr.trackingNotFoundTitle), findsNothing);
      await tester.pumpWidget(const SizedBox());
    });
  });

  group('suivi : arrêt et espacement de la relecture', () {
    testWidgets('401 répété : message de reconnexion, la relecture s\'arrête', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()..rideScript.add(problem(401));

      await pumpTracking(tester, backend: backend);

      expect(find.text(fr.trackingSessionExpired), findsOneWidget);
      expect(find.text(fr.priceOrderLogin), findsOneWidget);
      expect(tester.getSize(find.byType(FidjuButton)).height, greaterThanOrEqualTo(48));
      expect(find.text(fr.trackingOffline), findsNothing);
      // La lecture, le renouvellement des jetons, puis un seul nouvel essai.
      final int calls = backend.rideCalls.length;
      expect(calls, 2);
      await elapse(tester, pollInterval * 3);
      expect(backend.rideCalls, hasLength(calls));
      // La session s'est vraiment fermée : la course est vidée, le motif reste dit.
      expect(find.text(fr.trackingSessionExpired), findsOneWidget);
      expect(find.text(fr.trackingSearchingTitle), findsNothing);
    });

    testWidgets('401 définitif, session réellement fermée : bandeau et « Se connecter » restent', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()..rideScript.add(problem(401));

      final ProviderContainer container = await pumpTracking(tester, backend: backend);

      final FakeSession session = container.read(sessionControllerProvider.notifier) as FakeSession;
      expect(session.ended, <SessionEndReason>[SessionEndReason.unauthorized]);
      expect(container.read(sessionControllerProvider).value, isA<SessionExpired>());
      expect(container.read(rideTrackingProvider).ride, isNull);
      expect(container.read(rideTrackingProvider).issue, TrackingIssue.sessionExpired);
      expect(find.text(fr.trackingSessionExpired), findsOneWidget);
      expect(find.text(fr.priceOrderLogin), findsOneWidget);
      expect(find.text(fr.trackingNoRide), findsOneWidget);
    });

    testWidgets('403 ACCOUNT_DISABLED, session réellement fermée : bandeau et retour à l\'accueil', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(problem(403, code: 'ACCOUNT_DISABLED'));

      final ProviderContainer container = await pumpTracking(tester, backend: backend);

      final FakeSession session = container.read(sessionControllerProvider.notifier) as FakeSession;
      expect(session.ended, <SessionEndReason>[SessionEndReason.accountDisabled]);
      expect(container.read(rideTrackingProvider).ride, isNull);
      expect(container.read(rideTrackingProvider).issue, TrackingIssue.accountDisabled);
      expect(find.text(fr.trackingAccountDisabled), findsOneWidget);
      expect(find.text(fr.trackingBackHome), findsOneWidget);
      expect(find.text(fr.trackingNoRide), findsOneWidget);
    });

    testWidgets('session expirée puis reconnexion, même compte : sa course est reprise', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          problem(401),
          problem(401),
          trackedRideJson(driver: driverJson(), vehicle: vehicleJson()),
        ])
        ..listScript.add(ridePage(<Map<String, Object?>>[listedRide(status: 'ACCEPTEE')]));
      final ProviderContainer container = await pumpTracking(tester, backend: backend);
      expect(find.text(fr.trackingSessionExpired), findsOneWidget);
      expect(backend.rideCalls, hasLength(2));

      (container.read(sessionControllerProvider.notifier) as FakeSession).openSession();
      await pumpFrames(tester);

      expect(backend.listCalls, hasLength(1));
      expect(backend.rideCalls, hasLength(3));
      expect(container.read(rideTrackingProvider).issue, isNull);
      expect(container.read(rideTrackingProvider).ride, isNotNull);
      expect(find.text(fr.trackingSessionExpired), findsNothing);
      expect(find.text(fr.trackingAcceptedTitle), findsOneWidget);
      expect(find.text('Modou'), findsOneWidget);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('reconnexion avec un autre compte : sa course, jamais celle de l\'ancien', (
      WidgetTester tester,
    ) async {
      const String otherRideId = 'c0ffee00-9999-4222-8333-444455556666';
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          trackedRideJson(
            driver: driverJson(firstName: 'Modou'),
            vehicle: vehicleJson(plate: 'ZG-1111-A'),
          ),
          trackedRideJson(
            id: otherRideId,
            driver: driverJson(firstName: 'Awa'),
            vehicle: vehicleJson(plate: 'ZG-2222-B'),
          ),
        ])
        ..listScript.add(
          ridePage(<Map<String, Object?>>[
            <String, Object?>{...listedRide(status: 'ACCEPTEE'), 'id': otherRideId},
          ]),
        );
      final ProviderContainer container = await pumpTracking(tester, backend: backend);
      expect(find.text('Modou'), findsOneWidget);
      expect(find.textContaining('ZG-1111-A'), findsOneWidget);

      final FakeSession session = container.read(sessionControllerProvider.notifier) as FakeSession;
      await session.endBecause(SessionEndReason.unauthorized);
      session.openSession(userId: 'u-2');
      // Image par image : l'ancien prénom et l'ancienne plaque n'apparaissent plus.
      for (int frame = 0; frame < 30; frame++) {
        await tester.pump(const Duration(milliseconds: 16));
        expect(find.text('Modou'), findsNothing, reason: 'image $frame');
        expect(find.textContaining('ZG-1111-A'), findsNothing, reason: 'image $frame');
      }

      expect(backend.listCalls, hasLength(1));
      expect(container.read(rideTrackingProvider).ride?.id, otherRideId);
      expect(find.text('Awa'), findsOneWidget);
      expect(find.textContaining('ZG-2222-B'), findsOneWidget);
      expect(find.text(fr.trackingSessionExpired), findsNothing);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('connexion directe d\'un autre compte : aucune image avec l\'ancienne course', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(
          trackedRideJson(
            driver: driverJson(firstName: 'Modou'),
            vehicle: vehicleJson(plate: 'ZG-1111-A'),
          ),
        )
        ..listScript.add(ridePage(const <Map<String, Object?>>[]));
      final ProviderContainer container = await pumpTracking(tester, backend: backend);
      expect(find.text('Modou'), findsOneWidget);

      (container.read(sessionControllerProvider.notifier) as FakeSession).openSession(
        userId: 'u-2',
      );
      for (int frame = 0; frame < 30; frame++) {
        await tester.pump(const Duration(milliseconds: 16));
        expect(find.text('Modou'), findsNothing, reason: 'image $frame');
        expect(find.textContaining('ZG-1111-A'), findsNothing, reason: 'image $frame');
      }
      expect(find.text(fr.trackingNoRide), findsOneWidget);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('reconnexion avec un autre compte sans course : « Aucune course en cours »', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          problem(401),
          problem(401),
          trackedRideJson(driver: driverJson(firstName: 'Modou')),
        ])
        ..listScript.add(ridePage(const <Map<String, Object?>>[]));
      final ProviderContainer container = await pumpTracking(tester, backend: backend);
      expect(find.text(fr.trackingSessionExpired), findsOneWidget);
      final int calls = backend.rideCalls.length;

      (container.read(sessionControllerProvider.notifier) as FakeSession).openSession(
        userId: 'u-2',
      );
      await pumpFrames(tester);

      expect(backend.listCalls, hasLength(1));
      expect(backend.rideCalls, hasLength(calls), reason: 'l\'ancienne course n\'est pas relue');
      expect(container.read(rideTrackingProvider).ride, isNull);
      expect(container.read(orderProvider).ride, isNull);
      expect(find.text(fr.trackingNoRide), findsOneWidget);
      expect(find.text(fr.trackingSessionExpired), findsNothing);
      expect(find.text('Modou'), findsNothing);
      expect(find.text(fr.trackingBackHome), findsOneWidget);
      expect(find.text(fr.priceOrderLogin), findsNothing);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('403 ACCOUNT_DISABLED : message du compte désactivé, la relecture s\'arrête', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(problem(403, code: 'ACCOUNT_DISABLED'));

      await pumpTracking(tester, backend: backend);

      expect(find.text(fr.trackingAccountDisabled), findsOneWidget);
      expect(find.text(fr.trackingBackHome), findsOneWidget);
      expect(find.text(fr.trackingOffline), findsNothing);
      await elapse(tester, pollInterval * 3);
      expect(backend.rideCalls, hasLength(1));
    });

    testWidgets('403 et 404 : « Course introuvable », retour à l\'accueil, plus de relecture', (
      WidgetTester tester,
    ) async {
      for (final ApiProblem failure in <ApiProblem>[
        problem(403),
        problem(404, code: 'RESOURCE_NOT_FOUND'),
      ]) {
        final TrackingBackend backend = TrackingBackend()..rideScript.add(failure);
        final ProviderContainer container = await pumpTracking(tester, backend: backend);

        expect(find.text(fr.trackingNotFoundTitle), findsOneWidget, reason: '${failure.status}');
        expect(find.text(fr.trackingNotFoundText), findsOneWidget);
        expect(find.text(fr.trackingOffline), findsNothing);
        await elapse(tester, pollInterval * 3);
        expect(backend.rideCalls, hasLength(1), reason: '${failure.status}');

        await tester.tap(find.text(fr.trackingBackHome));
        await pumpFrames(tester);
        expect(find.text('accueil'), findsOneWidget);
        expect(container.read(orderProvider).ride, isNull);
        await tester.pumpWidget(const SizedBox());
      }
    });

    testWidgets('429 : les relectures sont espacées, puis reprennent', (WidgetTester tester) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.addAll(<Object>[
          problem(429),
          trackedRideJson(revision: 2, driver: driverJson()),
        ]);
      await pumpTracking(tester, backend: backend);
      expect(backend.rideCalls, hasLength(1));
      expect(find.text(fr.trackingUnavailable), findsOneWidget);
      expect(find.text(fr.trackingOffline), findsNothing);

      await elapse(tester, pollInterval);
      await elapse(tester, pollInterval);
      await elapse(tester, pollInterval);
      expect(backend.rideCalls, hasLength(1), reason: 'trois tours sautés');

      await elapse(tester, pollInterval);
      expect(backend.rideCalls, hasLength(2));
      expect(find.text(fr.trackingUnavailable), findsNothing);
      expect(find.text(fr.trackingAcceptedTitle), findsOneWidget);
    });

    testWidgets('fin de session : la relecture s\'arrête et la course suivie est vidée', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(trackedRideJson(driver: driverJson()));
      final ProviderContainer container = await pumpTracking(tester, backend: backend);
      expect(find.text('Modou'), findsOneWidget);
      final int calls = backend.rideCalls.length;

      (container.read(sessionControllerProvider.notifier) as FakeSession).closeSession();
      await pumpFrames(tester);

      expect(container.read(rideTrackingProvider).ride, isNull);
      expect(find.text('Modou'), findsNothing);
      expect(find.text(fr.trackingNoRide), findsOneWidget);
      await elapse(tester, pollInterval * 3);
      expect(backend.rideCalls, hasLength(calls));
    });

    testWidgets('l\'écran fermé, plus aucune relecture ni minuteur', (WidgetTester tester) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(trackedRideJson(driver: driverJson()));
      await pumpTracking(tester, backend: backend);
      final int calls = backend.rideCalls.length;

      await tester.pumpWidget(const SizedBox());
      await tester.pump(pollInterval * 3);

      expect(backend.rideCalls, hasLength(calls));
    });

    testWidgets('TERMINEE : « Retour à l\'accueil » arrête la relecture et remet la commande à zéro', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(trackedRideJson(status: 'TERMINEE', revision: 5));
      final ProviderContainer container = await pumpTracking(tester, backend: backend);

      await tester.tap(find.text(fr.trackingBackHome));
      await pumpFrames(tester);

      expect(find.text('accueil'), findsOneWidget);
      expect(container.read(orderProvider).ride, isNull);
      expect(container.read(orderProvider).phase, OrderPhase.idle);
      final int calls = backend.rideCalls.length;
      await elapse(tester, pollInterval * 3);
      expect(backend.rideCalls, hasLength(calls));
    });
  });

  group('suivi : données personnelles', () {
    testWidgets('le numéro de contact du chauffeur n\'est pas lu ni affiché', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(trackedRideJson(driver: driverJson(), vehicle: vehicleJson()));

      await pumpTracking(tester, backend: backend);

      expect(find.text('Modou'), findsOneWidget);
      expect(find.textContaining('221'), findsNothing);
      expect(find.textContaining('000000000'), findsNothing);
    });
  });

  group('suivi : course anonymisée', () {
    testWidgets('EN_COURSE sans départ ni arrivée : ni erreur ni écran vide', (
      WidgetTester tester,
    ) async {
      // Course commandée sans nom d'arrivée, puis relue anonymisée.
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(
          trackedRideJson(
            status: 'EN_COURSE',
            anonymized: true,
            driver: driverJson(rating: 4.8),
            vehicle: vehicleJson(),
          ),
        );

      await pumpTracking(tester, backend: backend);

      expect(find.text(fr.trackingInProgressTitle), findsOneWidget);
      expect(find.text('Gare routière'), findsNothing);
      expect(find.byIcon(Icons.flag_outlined), findsNothing);
      expect(find.text(fr.trackingSummary(formatXofNumber(500), fr.pricePaymentWave)), findsOneWidget);
      expect(find.text('4,8'), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    testWidgets('TERMINEE anonymisée : le montant dû reste', (WidgetTester tester) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(trackedRideJson(status: 'TERMINEE', anonymized: true, due: 800));

      await pumpTracking(tester, backend: backend);

      expect(find.text(fr.priceAmount(formatXofNumber(800))), findsOneWidget);
      expect(tester.takeException(), isNull);
    });
  });

  group('suivi : mise en page et accessibilité', () {
    testWidgets('texte à 200 % : sans débordement, sur tous les écrans de suivi', (
      WidgetTester tester,
    ) async {
      for (final String status in <String>['ACCEPTEE', 'SUR_PLACE', 'EN_COURSE', 'TERMINEE', 'ANNULEE']) {
        final TrackingBackend backend = TrackingBackend()
          ..rideScript.add(
            trackedRideJson(
              status: status,
              driver: driverJson(rating: 4.8),
              vehicle: vehicleJson(),
              method: 'CASH',
            ),
          );

        await pumpTracking(tester, backend: backend, textScale: 2);

        expect(tester.takeException(), isNull, reason: status);
        await tester.pumpWidget(const SizedBox());
      }
    });

    testWidgets('le bouton de retour à l\'accueil a une zone tactile d\'au moins 48 dp', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = TrackingBackend()
        ..rideScript.add(trackedRideJson(status: 'ANNULEE'));

      await pumpTracking(tester, backend: backend);

      final Size size = tester.getSize(find.byType(FidjuButton));
      expect(size.height, greaterThanOrEqualTo(48));
      expect(size.width, greaterThanOrEqualTo(48));
    });
  });
}
