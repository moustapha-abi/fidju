import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../service/open_shift.dart';
import '../tracking/location_updates.dart';
import '../tracking/tracking_providers.dart';

/// Position déjà connue, rendue tout de suite ; `null` quand il n'y en a pas.
typedef AlertPositionSource = LocationFix? Function();

/// Position jointe à l'alerte (L1-SAF-01) : la dernière position du suivi du service
/// (`SafetyAlertCreate.position`, arbitrage du 25 octobre 2026).
///
/// Aucune lecture du GPS, aucune demande d'autorisation, aucune attente : position absente,
/// refusée ou GPS coupé, l'alerte part sans position. Rien n'est lu quand les positions sont
/// éteintes à la compilation (ADR 0087) ni hors service ouvert (ADR 0065, décision 1).
/// Aucune coordonnée n'est écrite dans un journal.
final Provider<AlertPositionSource> alertPositionProvider = Provider<AlertPositionSource>(
  (Ref ref) => () {
    try {
      // Lève tant que les positions sont éteintes : le lecteur n'est alors pas touché.
      ref.read(trackingConfigRefreshIntervalProvider);
      if (ref.read(openShiftIdProvider) == null) return null;
      final LocationReader reader = ref.read(trackingLocationReaderProvider);
      return switch (reader) {
        final LocationUpdates updates => updates.recentFix,
        _ => null,
      };
    } on Object {
      return null;
    }
  },
);
