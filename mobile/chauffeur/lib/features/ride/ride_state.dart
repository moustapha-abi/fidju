import 'ride_models.dart';

/// Écran affiché par le parcours de la course : « Vers le passager », « Sur place »,
/// « En course » et « Course terminée ».
enum RidePhase {
  /// Lecture de la course.
  loading,

  /// La lecture a échoué ou le cœur l'a refusée : rien n'est affirmé.
  loadFailed,

  /// Course lue, `ACCEPTEE` (« Vers le passager »), `SUR_PLACE` (« Sur place ») ou
  /// `EN_COURSE` (« En course »).
  ready,

  /// Envoi de l'action au cœur.
  sending,

  /// Action enregistrée sur le téléphone, pas encore acceptée par le cœur : la
  /// course garde son statut.
  queued,

  /// État inconnu : la réponse est illisible ou une erreur interne est survenue,
  /// l'action a pu partir. Seule « Actualiser » (relecture de la course) tranche.
  uncertain,

  /// Le cœur a refusé l'action : la course n'a pas changé de statut.
  refused,

  /// L'action enregistrée sur le téléphone a quitté la file sans résultat (refus
  /// manqué, purge) : elle n'a pas été acceptée, la course garde son statut et le
  /// geste peut être refait.
  expired,

  /// Le cœur a rendu la course `TERMINEE` (ou `PAYEE`) : « Course terminée ». Le
  /// montant dû est celui du cœur ; l'encaissement vient ensuite (L1-PAY-01).
  completed,

  /// La course n'est à aucune des étapes de ces écrans (annulée, pas encore
  /// attribuée…).
  closed,
}

/// État du parcours.
class RideState {
  const RideState({
    this.rideId,
    this.phase = RidePhase.loading,
    this.ride,
    this.action,
    this.failure,
    this.traceId,
    this.offline = false,
    this.waveStage,
    this.paidAfterWait = false,
    this.readFailed = false,
    this.rereadPending = false,
    this.waveStopCause,
  });

  /// Course suivie, donnée à l'ouverture de l'écran.
  final String? rideId;

  final RidePhase phase;

  /// Dernière course lue ou rendue par le cœur.
  final DriverRide? ride;

  /// Action en cours d'envoi, en file, incertaine ou refusée.
  final RideAction? action;

  /// Raison du dernier refus ou échec à afficher.
  final RideFailure? failure;

  /// Identifiant de trace du dernier refus du cœur.
  final String? traceId;

  /// Vrai quand le dernier échange avec le cœur n'a pas eu de réponse : le
  /// bandeau « Hors réseau » est affiché et le temps d'arrivée estimé retiré.
  final bool offline;

  /// Étape du paiement Wave d'une course `TERMINEE` en mode Wave (L1-PAY-02) ; `null`
  /// hors de ce cas. Calculée à partir de la course du cœur et de l'heure du
  /// téléphone par `waveStageOf`.
  final RideWaveStage? waveStage;

  /// Vrai quand la course lue `PAYEE` était, sur cet écran, en attente d'un paiement
  /// Wave : « Course payée » est alors affiché avec « Je suis disponible ».
  final bool paidAfterWait;

  /// Vrai quand la dernière lecture a obtenu une mauvaise réponse du cœur (5xx, réponse
  /// illisible, erreur interne) alors qu'une course est connue : elle reste à l'écran, avec le
  /// message et « Actualiser », sans le bandeau « Hors réseau » (le téléphone a du réseau). Remis à
  /// faux par une lecture réussie, un refus définitif ou une absence de réponse (bandeau).
  final bool readFailed;

  /// Vrai tant qu'aucune lecture n'a réussi depuis l'échec d'une lecture (5xx, illisible, délai
  /// dépassé, coupure) sur une course connue : l'hôte relit à intervalle régulier, sans attendre
  /// le message [readFailed] ni le bandeau « Hors réseau ». Remis à faux par une lecture réussie
  /// ou un refus définitif (401, 403, 404).
  final bool rereadPending;

  /// Vrai quand la relecture du paiement Wave s'est arrêtée sur un refus définitif du cœur
  /// (401, 403, 404) : l'écran le dit et offre « Actualiser », l'encaissement reste possible.
  /// Remis à faux par une lecture réussie ; une autre course, la fin de session ou la sortie de
  /// l'étape Wave (course payée, annulée) le remettent à zéro avec l'état.
  bool get waveReadStopped => waveStopCause != null;

  /// Cause de l'arrêt (dernier refus définitif lu, puis, si « Actualiser » échoue ensuite, la
  /// dernière réponse : réseau ou erreur du cœur) : le message de l'écran est `failureText` de
  /// cette cause. `null` : relecture non arrêtée.
  final RideFailure? waveStopCause;

  RideState copyWith({
    RidePhase? phase,
    DriverRide? ride,
    RideAction? action,
    bool clearAction = false,
    RideFailure? failure,
    String? traceId,
    bool clearFailure = false,
    bool clearTraceId = false,
    bool? offline,
    RideWaveStage? waveStage,
    bool? paidAfterWait,
    bool? readFailed,
    bool? rereadPending,
    RideFailure? waveStopCause,
    bool clearWaveStop = false,
  }) => RideState(
    rideId: rideId,
    phase: phase ?? this.phase,
    ride: ride ?? this.ride,
    action: clearAction ? null : action ?? this.action,
    failure: clearFailure ? null : failure ?? this.failure,
    // Une référence n'appartient qu'à son échec : un nouvel échec sans référence
    // (`clearTraceId`) n'hérite jamais de celle du précédent.
    traceId: clearFailure || clearTraceId ? null : traceId ?? this.traceId,
    offline: offline ?? this.offline,
    waveStage: waveStage ?? this.waveStage,
    paidAfterWait: paidAfterWait ?? this.paidAfterWait,
    readFailed: readFailed ?? this.readFailed,
    rereadPending: rereadPending ?? this.rereadPending,
    waveStopCause: clearWaveStop ? null : waveStopCause ?? this.waveStopCause,
  );
}
