import '../ride/ride_models.dart';
import 'hailed_models.dart';

/// Étape de la course hélée affichée au chauffeur.
enum HailedPhase {
  /// Aucune course hélée en cours : l'écran « Disponible » est affiché.
  idle,

  /// Lecture de la position de départ.
  locating,

  /// Envoi de la création de course au cœur.
  creating,

  /// La position n'a pas pu être lue : aucune course n'est créée.
  positionFailed,

  /// Création enregistrée sur le téléphone, pas encore acceptée par le cœur : la
  /// course n'est **pas** confirmée, elle n'a ni identifiant ni prix.
  queued,

  /// État inconnu : la réponse est illisible ou une erreur interne est survenue, la
  /// course a pu être créée.
  uncertain,

  /// Le cœur a refusé la création : aucune course n'a été créée.
  refused,

  /// La création est restée en file sans réponse puis a disparu de la file (purge par
  /// âge) : elle ne sera plus envoyée. Rien n'est affirmé sur le serveur.
  notSent,

  /// Le cœur a rendu la course `EN_COURSE` : écran « En course · hélée ».
  active,
}

/// Étape de la saisie de la destination (pendant la course).
enum DropoffStep {
  /// Aucune saisie en cours.
  none,

  /// Lecture des repères.
  loading,

  /// Liste des repères affichée : le choix est l'action.
  choosing,

  /// Les repères n'ont pas pu être lus.
  loadFailed,

  /// Envoi de la destination au cœur.
  sending,

  /// Destination enregistrée sur le téléphone, pas encore acceptée par le cœur.
  queued,

  /// Le cœur a refusé la destination (ou l'état est incertain) : elle peut être
  /// refaite.
  refused,
}

/// État de la course hélée.
class HailedState {
  const HailedState({
    this.phase = HailedPhase.idle,
    this.ride,
    this.startedAt,
    this.failure,
    this.positionFailure,
    this.traceId,
    this.offline = false,
    this.dropoffStep = DropoffStep.none,
    this.landmarks = const <Landmark>[],
    this.chosen,
    this.dropoffFailure,
    this.dropoffTraceId,
    this.finishing = false,
  });

  final HailedPhase phase;

  /// Course rendue par le cœur (`EN_COURSE`) ; `null` tant qu'il n'a pas répondu.
  final DriverRide? ride;

  /// Heure du geste sur le téléphone (celle envoyée au cœur en `occurredAt`).
  final DateTime? startedAt;

  /// Raison du refus de la création (phase `refused`).
  final HailedFailure? failure;

  /// Raison de l'échec de la lecture de la position (phase `positionFailed`).
  final HailedPositionFailure? positionFailure;

  /// Identifiant de trace du dernier refus de la création.
  final String? traceId;

  /// Vrai quand une action est restée sur le téléphone faute de réponse du cœur :
  /// le bandeau « Hors réseau » est affiché.
  final bool offline;

  final DropoffStep dropoffStep;

  /// Repères lus (étape `choosing`).
  final List<Landmark> landmarks;

  /// Repère envoyé, ou enregistré sur le téléphone en attente du cœur.
  final Landmark? chosen;

  /// Raison du dernier échec de la destination (lecture des repères ou refus).
  final HailedFailure? dropoffFailure;

  /// Identifiant de trace du dernier refus de la destination.
  final String? dropoffTraceId;

  /// « Terminer la course » a été touché : la fin de course suit le parcours de la
  /// course (`RideController`), sauf refus « destination requise ».
  final bool finishing;

  HailedState copyWith({
    HailedPhase? phase,
    DriverRide? ride,
    DateTime? startedAt,
    bool? offline,
    DropoffStep? dropoffStep,
    List<Landmark>? landmarks,
    Landmark? chosen,
    bool clearChosen = false,
    HailedFailure? dropoffFailure,
    String? dropoffTraceId,
    bool clearDropoffFailure = false,
    bool? finishing,
  }) => HailedState(
    phase: phase ?? this.phase,
    ride: ride ?? this.ride,
    startedAt: startedAt ?? this.startedAt,
    failure: failure,
    positionFailure: positionFailure,
    traceId: traceId,
    offline: offline ?? this.offline,
    dropoffStep: dropoffStep ?? this.dropoffStep,
    landmarks: landmarks ?? this.landmarks,
    chosen: clearChosen ? null : chosen ?? this.chosen,
    dropoffFailure: clearDropoffFailure ? null : dropoffFailure ?? this.dropoffFailure,
    // Une référence n'appartient qu'à son échec : un nouvel échec sans référence
    // n'hérite jamais de celle du précédent.
    dropoffTraceId: clearDropoffFailure
        ? null
        : dropoffFailure != null
        ? dropoffTraceId
        : this.dropoffTraceId,
    finishing: finishing ?? this.finishing,
  );
}
