import 'alert_models.dart';

/// Écran affiché par le parcours de l'alerte.
enum AlertPhase {
  /// Confirmation « Déclencher une alerte ? » : rien n'est parti. Aussi l'état de repos,
  /// sans course ([AlertState.rideId] `null`).
  confirm,

  /// Enregistrement dans la file puis envoi en cours : un second toucher est ignoré.
  sending,

  /// L'alerte est gardée dans la file locale, le cœur ne l'a pas encore reçue : elle part
  /// seule. Jamais présentée comme envoyée.
  queued,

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
    this.screenOpen = false,
  });

  /// Course concernée, donnée à l'ouverture de l'écran (ou lue dans la file au démarrage).
  final String? rideId;

  final AlertPhase phase;

  /// Raison du dernier échec.
  final AlertFailure? failure;

  /// Identifiant de trace du dernier refus du cœur.
  final String? traceId;

  /// Vrai quand le téléphone dit n'avoir aucun réseau, tant que l'écran d'alerte est ouvert :
  /// il ne bloque plus rien (l'alerte est gardée), il change seulement le texte.
  final bool offline;

  /// L'écran d'alerte est ouvert. Fermé, l'état de l'alerte gardée, envoyée plus tard ou
  /// refusée reste visible sur la course ([showsNotice]).
  final bool screenOpen;

  /// Vrai si le chauffeur peut toucher « Envoyer l'alerte » (ou « Réessayer l'envoi »).
  bool get canSend =>
      rideId != null &&
      (phase == AlertPhase.confirm || (phase == AlertPhase.failed && (failure?.canRetry ?? false)));

  /// Vrai si l'état de l'alerte doit se lire en dehors de l'écran d'alerte : gardée, envoyée
  /// ou refusée pendant que le chauffeur était ailleurs, tant qu'il ne l'a pas lue.
  bool get showsNotice =>
      !screenOpen &&
      rideId != null &&
      (phase == AlertPhase.queued || phase == AlertPhase.sent || phase == AlertPhase.failed);

  AlertState copyWith({
    AlertPhase? phase,
    AlertFailure? failure,
    String? traceId,
    bool clearFailure = false,
    bool? offline,
    bool? screenOpen,
  }) => AlertState(
    rideId: rideId,
    phase: phase ?? this.phase,
    failure: clearFailure ? null : failure ?? this.failure,
    // Une référence n'appartient qu'à son échec.
    traceId: clearFailure ? null : traceId ?? this.traceId,
    offline: offline ?? this.offline,
    screenOpen: screenOpen ?? this.screenOpen,
  );
}
