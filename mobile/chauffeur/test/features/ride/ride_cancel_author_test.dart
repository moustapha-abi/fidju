import 'dart:io';

import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:flutter_test/flutter_test.dart';

import 'ride_fakes.dart';

/// Auteur de l'annulation lu dans `Ride.cancellation` (L1-RID-04, proposition 60 du design,
/// choix 2) : le rôle seulement, jamais le motif (conformité, ADR 0084).
void main() {
  group('auteur de l\'annulation', () {
    test('PASSENGER et OPERATOR sont nommés', () {
      expect(cancelledRide(role: 'PASSENGER').cancelledBy, RideCancelAuthor.passenger);
      expect(cancelledRide(role: 'OPERATOR').cancelledBy, RideCancelAuthor.operator);
    });

    test('tout autre rôle, ou un rôle inconnu de cette version, ne donne aucun auteur', () {
      for (final String role in <String>[
        'DRIVER',
        'FLEET_MANAGER',
        'SUPPORT',
        'ADMIN',
        'SYSTEM',
        'ROLE_DU_FUTUR',
        '',
        'passenger',
      ]) {
        expect(cancelledRide(role: role).cancelledBy, isNull, reason: role);
      }
    });

    test('annulation absente ou illisible : aucun auteur, sans erreur', () {
      expect(cancelledRide(role: null).cancelledBy, isNull);
      for (final Object? cancellation in <Object?>[
        'PASSENGER',
        42,
        <Object?>[],
        <String, Object?>{},
        <String, Object?>{'cancelledBy': 'PASSENGER'},
        <String, Object?>{'cancelledBy': <String, Object?>{}},
        <String, Object?>{
          'cancelledBy': <String, Object?>{'role': 7},
        },
        <String, Object?>{
          'cancelledBy': <String, Object?>{'role': null},
        },
      ]) {
        final DriverRide? ride = DriverRide.tryParse(<String, Object?>{
          'id': demoRideId,
          'status': 'ANNULEE',
          'revision': 4,
          'cancellation': cancellation,
        });
        expect(ride, isNotNull, reason: '$cancellation');
        expect(ride!.status, RideStatus.cancelled);
        expect(ride.cancelledBy, isNull, reason: '$cancellation');
      }
    });

    test('une course non annulée n\'a pas d\'auteur', () {
      final DriverRide? ride = DriverRide.tryParse(<String, Object?>{
        'id': demoRideId,
        'status': 'ACCEPTEE',
        'revision': 3,
      });
      expect(ride!.cancelledBy, isNull);
    });

    test('un message sans annulation garde l\'auteur déjà connu de la même course annulée', () {
      final DriverRide known = cancelledRide(role: 'OPERATOR', revision: 9);
      final DriverRide later = demoRide(status: RideStatus.cancelled, revision: 10);

      expect(later.keepingOriginOf(known).cancelledBy, RideCancelAuthor.operator);
      // Autre course, ou course connue non annulée : rien n'est repris.
      expect(
        demoRide(id: 'autre', status: RideStatus.cancelled).keepingOriginOf(known).cancelledBy,
        isNull,
      );
      expect(
        later.keepingOriginOf(demoRide(cancelledBy: RideCancelAuthor.operator)).cancelledBy,
        isNull,
      );
      // L'auteur du nouveau message prime.
      expect(
        cancelledRide(role: 'PASSENGER', revision: 10).keepingOriginOf(known).cancelledBy,
        RideCancelAuthor.passenger,
      );
    });
  });

  group('le motif n\'est jamais lu', () {
    test('rien de la course lue ne contient le motif servi par le cœur', () {
      final DriverRide ride = cancelledRide(reason: 'MOTIF-SECRET-A-NE-JAMAIS-LIRE');

      // Tous les champs de la course, un par un : aucun ne porte le motif.
      final List<Object?> fields = <Object?>[
        ride.id,
        ride.status,
        ride.passengerName,
        ride.pickupLabel,
        ride.pickupEtaSeconds,
        ride.dropoffLabel,
        ride.amountDueXof,
        ride.paymentMethod,
        ride.paymentStatus,
        ride.mobilePaymentDeadlineAt,
        ride.revision,
        ride.origin,
        ride.cancelledBy,
      ];
      for (final Object? field in fields) {
        expect('$field', isNot(contains('MOTIF')));
      }
      expect(ride.cancelledBy, RideCancelAuthor.passenger);
    });

    test('le code qui lit la course ne nomme jamais le champ du motif', () {
      // Garde-fou : une lecture du champ `reason` dans le code du parcours de la course
      // est une régression de conformité. Le test lit les sources du paquet.
      for (final String path in <String>[
        'lib/features/ride/ride_models.dart',
        'lib/features/ride/ride_live.dart',
        'lib/features/ride/ride_gateway.dart',
        'lib/features/ride/ride_controller.dart',
        'lib/features/ride/ride_state.dart',
        'lib/features/ride/ride_screen.dart',
        'lib/features/offer/offer_controller.dart',
        'lib/features/offer/offer_host.dart',
      ]) {
        final String source = File(path).readAsStringSync();
        expect(source, isNot(contains("'reason'")), reason: path);
        expect(source, isNot(contains('"reason"')), reason: path);
        expect(source, isNot(contains('.reason')), reason: path);
      }
    });
  });
}
