import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/day_counters.dart';
import 'package:chauffeur/features/service/shift_summary.dart';
import 'package:flutter_riverpod/misc.dart' show Override;

import 'service_fakes.dart';

/// Récapitulatif d'un service ouvert (`getShiftSummary`) : [rides] courses et [cash]
/// FCFA d'espèces à remettre.
ShiftSummary countersSummary({int rides = 5, int cash = 3500, bool closed = false, String? shiftId}) =>
    ShiftSummary(
      shiftId: shiftId ?? demoShift().id,
      closed: closed,
      startedAt: demoNow,
      rideCount: rides,
      heleeRideCount: 1,
      cancelledRideCount: 0,
      cashCollectedXof: cash,
      mobileMoneyCollectedXof: 500,
      unpaidRideCount: 0,
    );

/// Compteurs qui connaissent déjà le service ouvert, comme après l'écran
/// « Disponible » : « Course payée » relit alors ce service.
class SeededDayCounters extends DayCountersController {
  @override
  DayCounters build() => DayCounters(shiftId: demoShift().id);
}

/// Faux accès au cœur pour les compteurs, avec le service déjà connu.
List<Override> seededCounters(FakeCloseGateway close) => <Override>[
  closeGatewayProvider.overrideWithValue(close),
  dayCountersProvider.overrideWith(SeededDayCounters.new),
];
