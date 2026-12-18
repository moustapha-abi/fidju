import 'alert_models.dart';

/// Étape du parcours de l'alerte.
enum AlertPhase {
  /// Confirmation « Déclencher une alerte ? » : rien n'est parti.
  confirm,

  /// Envoi (ou mise en file) en cours : un second toucher est ignoré.
  sending,

  /// L'alerte est gardée dans la file locale, le cœur ne l'a pas encore reçue : elle part
  /// seule. Jamais présentée comme envoyée. Seulement quand la file locale est ouverte.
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
    this.offline = false,
    this.keepsOffline = false,
    this.screenOpen = false,
  });

  /// Course concernée, donnée à l'ouverture de la confirmation (ou lue dans la file).
  final String? rideId;

  final AlertPhase phase;

  /// Raison du dernier échec.
  final AlertFailure? failure;

  /// Vrai quand le téléphone dit n'avoir aucun réseau, tant que la confirmation est ouverte.
  /// Sans file locale, l'envoi est inactif ; avec elle ([keepsOffline]), il reste possible et
  /// l'alerte est gardée. Un échec d'appel ne le pose pas (c'est [failure]).
  final bool offline;

  /// La file locale est ouverte : l'alerte y est gardée sans réseau et part au retour du
  /// réseau. Faux : envoi direct, comme avant la file.
  final bool keepsOffline;

  /// La confirmation est ouverte. Fermée, l'alerte gardée, envoyée plus tard ou refusée reste
  /// lisible sur le suivi ([showsNotice]).
  final bool screenOpen;

  /// L'envoi (ou son renvoi) est possible : confirmation, ou échec qui ne tranche pas.
  bool get canSend =>
      (!offline || keepsOffline) &&
      rideId != null &&
      (phase == AlertPhase.confirm ||
          (phase == AlertPhase.failed && (failure?.canRetry ?? false)));

  /// Vrai si l'état de l'alerte doit se lire sur le suivi : gardée, envoyée plus tard ou
  /// refusée, tant que le passager ne l'a pas lue. Seulement avec la file locale.
  bool get showsNotice =>
      keepsOffline &&
      !screenOpen &&
      rideId != null &&
      (phase == AlertPhase.queued || phase == AlertPhase.sent || phase == AlertPhase.failed);

  AlertState copyWith({
    AlertPhase? phase,
    AlertFailure? failure,
    bool clearFailure = false,
    bool? offline,
    bool? screenOpen,
  }) => AlertState(
    rideId: rideId,
    phase: phase ?? this.phase,
    failure: clearFailure ? null : failure ?? this.failure,
    offline: offline ?? this.offline,
    keepsOffline: keepsOffline,
    screenOpen: screenOpen ?? this.screenOpen,
  );
}
