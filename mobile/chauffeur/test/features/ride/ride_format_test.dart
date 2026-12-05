import 'package:chauffeur/features/ride/ride_format.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  group('etaMinutes', () {
    test('arrondi vers le haut, jamais 0', () {
      expect(etaMinutes(0), 1);
      expect(etaMinutes(1), 1);
      expect(etaMinutes(60), 1);
      expect(etaMinutes(61), 2);
      expect(etaMinutes(240), 4);
      expect(etaMinutes(241), 5);
    });
  });

  group('RideStatus', () {
    test('chaque statut du contrat est reconnu, un statut inconnu ne l’est pas', () {
      for (final String wire in <String>[
        'DEMANDEE',
        'RECHERCHE',
        'DISPATCH_OPERATEUR',
        'ACCEPTEE',
        'SUR_PLACE',
        'EN_COURSE',
        'TERMINEE',
        'PAYEE',
        'ANNULEE',
      ]) {
        expect(RideStatus.fromWire(wire)?.wire, wire);
      }
      expect(RideStatus.fromWire('INCONNU'), isNull);
      expect(RideStatus.fromWire(null), isNull);
    });
  });

  group('DriverRide.tryParse', () {
    test('rien n’est lu hors du contrat : pas de numéro, pas d’identifiant de compte', () {
      final DriverRide? ride = DriverRide.tryParse(<String, Object?>{
        'id': 'r1',
        'status': 'SUR_PLACE',
        'passenger': <String, Object?>{'displayName': '  Awa  ', 'phoneNumber': '+221770000000'},
        'pickupEtaSeconds': -5,
      });

      expect(ride, isNotNull);
      expect(ride!.passengerName, 'Awa');
      expect(ride.pickupEtaSeconds, isNull);
      expect(ride.pickupLabel, isNull);
    });

    test('valeur qui n’est pas une course : null', () {
      expect(DriverRide.tryParse('x'), isNull);
      expect(DriverRide.tryParse(<String, Object?>{'id': '', 'status': 'ACCEPTEE'}), isNull);
      expect(DriverRide.tryParse(<String, Object?>{'id': 'r1', 'status': 7}), isNull);
    });
  });
}
