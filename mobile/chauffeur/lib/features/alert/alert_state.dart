import 'alert_models.dart';

/// Écran affiché par le parcours de l'alerte.
enum AlertPhase {
  /// Confirmation « Déclencher une alerte ? » : rien n'est parti.
  confirm,

  /// Envoi en cours : un second toucher est ignoré.
  sending,

  /// Le cœur a répondu `201`.
  sent,

  /// L'alerte n'est pas partie, ou pas sûrement : [AlertState.failure] dit pourquoi.
  failed,
}

/// État du parcours de l'alerte.
class AlertState {
  const AlertState({
    this.rideId,
    this.phase = AlertPhase.confirm,
    this.failure,
    this.traceId,
    this.offline = false,
  });

  /// Course concernée, donnée à l'ouverture de l'écran.
  final String? rideId;

  final AlertPhase phase;

  /// Raison du dernier échec.
  final AlertFailure? failure;

  /// Identifiant de trace du dernier refus du cœur.
  final String? traceId;

  /// Vrai quand le téléphone dit n'avoir aucun réseau : l'envoi est inactif. Un échec
  /// d'appel ne le pose pas (c'est [failure]) : le téléphone peut se croire connecté
  /// sans joindre le cœur, et l'envoi reste alors possible.
  final bool offline;

  /// L'envoi (ou son renvoi) est possible : confirmation, ou échec qui ne tranche pas.
  bool get canSend =>
      !offline &&
      rideId != null &&
      (phase == AlertPhase.confirm ||
          (phase == AlertPhase.failed && (failure?.canRetry ?? false)));

  AlertState copyWith({
    AlertPhase? phase,
    AlertFailure? failure,
    String? traceId,
    bool clearFailure = false,
    bool? offline,
  }) => AlertState(
    rideId: rideId,
    phase: phase ?? this.phase,
    failure: clearFailure ? null : failure ?? this.failure,
    // Une référence n'appartient qu'à son échec.
    traceId: clearFailure ? null : traceId ?? this.traceId,
    offline: offline ?? this.offline,
  );
}
