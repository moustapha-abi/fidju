import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/rides/my_rides_models.dart';

import 'my_rides_fakes.dart';

void main() {
  test('chaque statut du contrat a son badge ; un statut inconnu reste sans action', () {
    for (final (String api, MyRideStatus status) in <(String, MyRideStatus)>[
      ('DEMANDEE', MyRideStatus.searching),
      ('RECHERCHE', MyRideStatus.searching),
      ('DISPATCH_OPERATEUR', MyRideStatus.searching),
      ('ACCEPTEE', MyRideStatus.accepted),
      ('SUR_PLACE', MyRideStatus.arrived),
      ('EN_COURSE', MyRideStatus.inProgress),
      ('TERMINEE', MyRideStatus.unpaid),
      ('PAYEE', MyRideStatus.paid),
      ('ANNULEE', MyRideStatus.cancelled),
      ('AUTRE', MyRideStatus.unknown),
    ]) {
      final MyRide ride = myRide(status: api);
      expect(ride.status, status, reason: api);
      expect(ride.hasReceipt, api == 'PAYEE', reason: api);
      expect(
        ride.openRide != null,
        !<String>['PAYEE', 'ANNULEE', 'AUTRE'].contains(api),
        reason: api,
      );
      expect(ride.paidPriceXof, api == 'PAYEE' ? 500 : null, reason: api);
    }
  });

  test('remboursée seulement quand tout le montant payé est remboursé', () {
    expect(myRide(refunded: 500).status, MyRideStatus.refunded);
    expect(myRide(refunded: 500).hasReceipt, isTrue);
    expect(myRide(refunded: 500).paidPriceXof, 500);
    // Payée en deux parts, une seule remboursée.
    expect(myRide(refunded: 200).status, MyRideStatus.paid);
    expect(myRide(refunded: 0).status, MyRideStatus.paid);
    expect(myRide(refunded: 0, finalPrice: null).status, MyRideStatus.paid);
  });

  test('course anonymisée : ni lieux ni action, le reçu reste', () {
    final MyRide paid = myRide(anonymized: true);
    expect(paid.anonymized, isTrue);
    expect(paid.pickup, isNull);
    expect(paid.dropoff, isNull);
    expect(paid.hasReceipt, isTrue);
    expect(myRide(anonymized: true, status: 'TERMINEE').openRide, isNull);
    expect(myRide(anonymized: true, status: 'RECHERCHE').openRide, isNull);
  });

  test('annulation : seuls le passager, le chauffeur et l\'opérateur sont nommés', () {
    for (final (String role, MyRideCanceller? by) in <(String, MyRideCanceller?)>[
      ('PASSENGER', MyRideCanceller.passenger),
      ('DRIVER', MyRideCanceller.driver),
      ('OPERATOR', MyRideCanceller.operator),
      ('SYSTEM', null),
    ]) {
      expect(myRide(status: 'ANNULEE', cancelledBy: role).cancelledBy, by, reason: role);
    }
  });

  test('course sans identifiant, statut ou date : refusée', () {
    for (final String key in <String>['id', 'status', 'createdAt']) {
      expect(
        () => MyRide.fromJson(myRideJson()..remove(key)),
        throwsFormatException,
        reason: key,
      );
    }
  });
}
