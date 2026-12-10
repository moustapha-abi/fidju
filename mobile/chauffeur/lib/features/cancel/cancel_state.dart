import '../ride/ride_models.dart' show RideStatus;
import 'cancel_gateway.dart';

/// Écran affiché par le parcours d'annulation.
enum CancelPhase {
  /// Saisie du motif, bouton « Confirmer l'annulation ».
  editing,

  /// Envoi de l'annulation au cœur.
  sending,

  /// Le cœur a enregistré l'annulation : l'écran se ferme, l'appelant revient à Disponible.
  done,

  /// `409 RIDE_NOT_CANCELLABLE` : « Annulation impossible ».
  notCancellable,
}

/// État du parcours d'annulation.
///
/// Porte le motif saisi, donnée personnelle possible : il reste en mémoire seulement, est
/// vidé à la fermeture de l'écran et à la fin de session, et n'apparaît dans aucun journal
/// (aucun `toString` ne le reprend).
class CancelState {
  const CancelState({
    this.rideId,
    this.rideStatus,
    this.pickupLabel,
    this.passengerName,
    this.reason = '',
    this.phase = CancelPhase.editing,
    this.online = true,
    this.failure,
    this.traceId,
    this.reasonLocked = false,
  });

  /// Course à annuler ; `null` : aucun parcours ouvert (état de repos ou purgé).
  final String? rideId;

  /// Statut de la course à l'ouverture : `ACCEPTEE` (« Vers le passager ») ou `SUR_PLACE`.
  final RideStatus? rideStatus;

  /// Lieu de prise en charge et nom du passager, rappelés sur l'écran.
  final String? pickupLabel;
  final String? passengerName;

  /// Motif saisi, tel que tapé (jamais journalisé, jamais persisté).
  final String reason;

  final CancelPhase phase;

  /// Faux quand le téléphone n'a pas de réseau (état du système, ou cœur non joint).
  final bool online;

  /// Dernier échec à écrire sur l'écran de saisie.
  final CancelFailure? failure;

  /// Identifiant de trace du cœur, à donner au support.
  final String? traceId;

  /// Vrai tant qu'une demande attend une réponse définitive du cœur (coupure, délai dépassé,
  /// panne) : le motif ne change plus, le renvoi repart avec le même motif et la même clé.
  final bool reasonLocked;

  /// Motif sans les espaces de bord : c'est lui qui est envoyé, et lui qui compte pour
  /// « vide » (un motif fait seulement d'espaces est vide).
  String get trimmedReason => reason.trim();

  bool get reasonEmpty => trimmedReason.isEmpty;

  /// Course attendue sur place (`SUR_PLACE`) : le bouton d'entrée dit « Passager absent ».
  bool get onSite => rideStatus == RideStatus.onSite;

  /// Seul endroit où se décide si « Confirmer l'annulation » peut partir.
  ///
  /// CHOIX OUVERT (README du design, point 19) : l'annulation exige le réseau. Sans réseau,
  /// le bouton est inactif et rien n'est gardé sur le téléphone ni mis en « Actions en
  /// attente d'envoi ». Pour garder l'annulation en file, retirer `online` d'ici et
  /// remplacer la passerelle (voir [CancelGateway]).
  bool get canConfirm => rideId != null && phase == CancelPhase.editing && online && !reasonEmpty;

  /// Vrai quand le bouton est inactif à cause du réseau, et non du motif.
  bool get blockedByNetwork => !online && phase == CancelPhase.editing;

  CancelState copyWith({
    String? reason,
    CancelPhase? phase,
    bool? online,
    CancelFailure? failure,
    String? traceId,
    bool clearFailure = false,
    bool? reasonLocked,
  }) => CancelState(
    rideId: rideId,
    rideStatus: rideStatus,
    pickupLabel: pickupLabel,
    passengerName: passengerName,
    reason: reason ?? this.reason,
    phase: phase ?? this.phase,
    online: online ?? this.online,
    failure: clearFailure ? null : failure ?? this.failure,
    traceId: clearFailure ? null : traceId ?? this.traceId,
    reasonLocked: reasonLocked ?? this.reasonLocked,
  );

  @override
  String toString() => 'CancelState(phase: ${phase.name})';
}
