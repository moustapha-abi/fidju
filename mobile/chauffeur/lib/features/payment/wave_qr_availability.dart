import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../ride/ride_controller.dart' show rideControllerProvider;
import '../ride/ride_models.dart';
import '../ride/ride_state.dart' show RideState;
import '../service/service_controller.dart';
import '../service/service_state.dart';

/// Service pour lequel le cœur a refusé la déclaration « payé par Wave » avec
/// `422 PAYMENT_PROVIDER_NOT_AVAILABLE` (réglage inactif, ADR 0089), `null` sinon.
///
/// Le refus du cœur fait foi : tant que ce service dure, le bouton n'est plus offert, même si
/// la valeur lue avec le service disait « actif » (réglage changé depuis). Un autre service
/// (autre identifiant) repart de la valeur que le cœur donne avec lui. Remis à zéro à la fin de
/// session et au changement de compte (`ServiceScopeListener`).
class WaveQrRefusedShift extends Notifier<String?> {
  @override
  String? build() => null;

  /// Retient le refus du cœur pour le service [shiftId].
  void mark(String shiftId) => state = shiftId;
}

final NotifierProvider<WaveQrRefusedShift, String?> waveQrRefusedShiftProvider =
    NotifierProvider<WaveQrRefusedShift, String?>(WaveQrRefusedShift.new);

/// Course dont la déclaration a été refusée, telle que l'avis de l'accueil la nomme : son
/// identifiant, son montant dû et l'heure de fin que le cœur a servis. Aucune donnée du
/// passager.
class WaveQrRefusedRide {
  const WaveQrRefusedRide({required this.rideId, this.amountXof, this.completedAt});

  final String rideId;

  /// Montant dû en francs CFA entiers (`amountDueXof`) ; `null` s'il n'est pas connu.
  final int? amountXof;

  /// Heure de fin de la course (`completedAt`) ; `null` si le cœur ne la sert pas.
  final DateTime? completedAt;
}

/// Course dont la déclaration, gardée sur le téléphone, a été refusée par le cœur
/// (`422 PAYMENT_PROVIDER_NOT_AVAILABLE`) alors que l'écran « Paiement par Wave » était déjà
/// quitté : l'accueil le dit (`WaveQrRefusedNoticeCard`) jusqu'à ce que le chauffeur marque
/// l'avis comme lu ou encaisse la course. `null` sans avis. En mémoire seulement (montant et
/// heure compris), remis à zéro à la fin de session et au changement de compte.
class WaveQrRefusedNotice extends Notifier<WaveQrRefusedRide?> {
  @override
  WaveQrRefusedRide? build() {
    // Course vue payée par l'écran de la course (paiement Wave en ligne abouti, relecture) :
    // la course n'est plus « non payée », l'avis qui la nomme disparaît.
    ref.listen<DriverRide?>(rideControllerProvider.select((RideState s) => s.ride), (DriverRide? _, DriverRide? next) {
      if (next != null && next.status == RideStatus.paid) clear(rideId: next.id);
    });
    return null;
  }

  /// Publie l'avis, sauf si l'écran de la course voit déjà cette course payée.
  void show(WaveQrRefusedRide ride) {
    if (_seenPaid(ride.rideId)) return;
    state = ride;
  }

  bool _seenPaid(String rideId) {
    try {
      final DriverRide? seen = ref.read(rideControllerProvider).ride;
      return seen != null && seen.id == rideId && seen.status == RideStatus.paid;
    } on Object {
      return false;
    }
  }

  /// Ferme l'avis ; [rideId] : seulement s'il concerne cette course.
  void clear({String? rideId}) {
    if (rideId == null || state?.rideId == rideId) state = null;
  }
}

final NotifierProvider<WaveQrRefusedNotice, WaveQrRefusedRide?> waveQrRefusedNoticeProvider =
    NotifierProvider<WaveQrRefusedNotice, WaveQrRefusedRide?>(WaveQrRefusedNotice.new);

/// Vrai si l'app offre le paiement Wave par le QR fixe du marchand (ADR 0089).
///
/// Il faut que le service ouvert, lu par `getCurrentShift` ou `openShift`, porte
/// `waveQrPaymentEnabled: true` et que le cœur n'ait pas refusé la déclaration pendant ce
/// service. Service pas lu (hors réseau, lecture échouée, session sans service, compte
/// changé) : faux, rien n'est offert. La valeur suit le service courant du chauffeur
/// courant : `ServiceController` est remis à zéro avec la session.
final Provider<bool> waveQrOfferedProvider = Provider<bool>((Ref ref) {
  final (String?, bool) shift = ref.watch(
    serviceControllerProvider.select((ServiceState s) => (s.shift?.id, s.shift?.waveQrPaymentEnabled ?? false)),
  );
  final String? shiftId = shift.$1;
  if (shiftId == null || !shift.$2) return false;
  return ref.watch(waveQrRefusedShiftProvider) != shiftId;
});
