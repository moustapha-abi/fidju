import 'package:chauffeur/features/service/shift_models.dart';
import 'package:flutter_test/flutter_test.dart';

/// `Shift.currentRideId` (contrat 3.23.0) : la course du chauffeur à reprendre après un
/// redémarrage. Un champ absent (cœur plus ancien) vaut `null`.
void main() {
  const String rideId = '0192b6f0-7777-7000-8000-000000000007';

  Map<String, Object?> shiftJson({Object? currentRideId = _absent}) => <String, Object?>{
    'id': '11111111-2222-4333-8444-555555555555',
    'status': 'OPEN',
    'startedAt': '2026-12-10T08:00:00Z',
    'startOdometerKm': 12486,
    'vehicle': <String, Object?>{'plateNumber': 'ZG-0000-A', 'fleetNumber': '2'},
    if (!identical(currentRideId, _absent)) 'currentRideId': currentRideId,
  };

  test('identifiant renseigné : lu tel quel', () {
    expect(Shift.tryParse(shiftJson(currentRideId: rideId))!.currentRideId, rideId);
  });

  test('null : pas de course en cours', () {
    expect(Shift.tryParse(shiftJson(currentRideId: null))!.currentRideId, isNull);
  });

  test('champ absent (cœur plus ancien) : lu comme null, le service reste lisible', () {
    final Shift? shift = Shift.tryParse(shiftJson());

    expect(shift, isNotNull);
    expect(shift!.currentRideId, isNull);
    expect(shift.startOdometerKm, 12486);
  });

  test('valeur mal typée ou vide : lue comme null', () {
    expect(Shift.tryParse(shiftJson(currentRideId: 12))!.currentRideId, isNull);
    expect(Shift.tryParse(shiftJson(currentRideId: ''))!.currentRideId, isNull);
  });
}

const Object _absent = Object();
