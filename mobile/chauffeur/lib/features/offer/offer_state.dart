import 'offer_models.dart';

/// Écran affiché par l'écran de la course proposée.
enum OfferPhase {
  /// Lecture de la proposition en attente.
  loading,

  /// La lecture a échoué (ou pas de réseau) : rien n'est affirmé.
  loadFailed,

  /// Aucune proposition en attente (`204`).
  none,

  /// Proposition en attente de réponse, avec son temps restant.
  offered,

  /// Réponse en cours d'envoi au cœur.
  sending,

  /// Le cœur a attribué la course au chauffeur : [OfferState.rideId] est rempli.
  accepted,

  /// Le cœur a pris le refus en compte.
  declined,

  /// Délai de réponse écoulé (horloge locale recalée sur le serveur, ou `OFFER_EXPIRED`).
  expired,

  /// Déjà traitée, retirée ou inconnue : la course n'est plus proposée à ce chauffeur.
  unavailable,

  /// Le cœur a enregistré l'annulation de la course par le chauffeur (L1-RID-04) : retour à
  /// Disponible avec son message.
  rideCancelled,
}

/// État de l'écran de la course proposée.
class OfferState {
  const OfferState({
    this.phase = OfferPhase.loading,
    this.offer,
    this.remaining = Duration.zero,
    this.offline = false,
    this.gesture,
    this.failure,
    this.traceId,
    this.rideId,
    this.acceptPending = false,
    this.retryWait = false,
  });

  final OfferPhase phase;

  /// Proposition affichée (phases [OfferPhase.offered] et [OfferPhase.sending]).
  final DispatchOffer? offer;

  /// Temps restant pour répondre, jamais négatif.
  final Duration remaining;

  /// Vrai quand le téléphone n'a pas de réseau ou n'a pas joint le cœur : les deux
  /// boutons sont inactifs et l'écran dit pourquoi (propositions 15 et 16 du design).
  final bool offline;

  /// Geste en cours d'envoi ([OfferPhase.sending]).
  final OfferGesture? gesture;

  /// Dernier refus ou échec à écrire sur l'écran.
  final OfferFailure? failure;

  /// Identifiant de trace du dernier refus du cœur, à donner au support.
  final String? traceId;

  /// Course attribuée, une fois l'acceptation confirmée par le cœur.
  final String? rideId;

  /// Vrai quand une acceptation est partie sans réponse (coupure, délai dépassé, 5xx) :
  /// le cœur a pu l'enregistrer. Tant que ce n'est pas tranché par un rejeu avec la même
  /// clé, la proposition n'expire pas en local et « Refuser » est inactif.
  final bool acceptPending;

  /// Vrai tant que le délai demandé par le cœur (`Retry-After`) n'est pas passé : ni
  /// « Accepter », ni « Refuser » ne repartent avant.
  final bool retryWait;

  /// Vrai quand l'écran de la course proposée remplace l'écran Disponible.
  bool get isOffering => phase == OfferPhase.offered || phase == OfferPhase.sending;

  /// Fin de proposition à transmettre à l'écran Disponible, `null` tant que la
  /// proposition est ouverte ou acceptée.
  OfferOutcome? get outcome => switch (phase) {
    OfferPhase.none => OfferOutcome.none,
    OfferPhase.declined => OfferOutcome.declined,
    OfferPhase.expired => OfferOutcome.expired,
    OfferPhase.unavailable => OfferOutcome.unavailable,
    OfferPhase.rideCancelled => OfferOutcome.rideCancelled,
    _ => null,
  };

  /// Part du délai restant, de 1 (début) à 0 (écoulé).
  double get remainingShare {
    final DispatchOffer? current = offer;
    if (current == null) return 0;
    final int window = current.window.inMilliseconds;
    if (window <= 0) return 0;
    return (remaining.inMilliseconds / window).clamp(0.0, 1.0);
  }

  /// Vrai quand « Accepter » peut partir : proposition ouverte, réseau présent, et
  /// chauffeur encore disponible d'après le cœur.
  bool get canAccept =>
      phase == OfferPhase.offered &&
      !offline &&
      !retryWait &&
      failure != OfferFailure.driverNotAvailable;

  /// Vrai quand « Refuser » peut partir.
  bool get canDecline =>
      phase == OfferPhase.offered && !offline && !retryWait && !acceptPending;

  OfferState copyWith({
    OfferPhase? phase,
    DispatchOffer? offer,
    Duration? remaining,
    bool? offline,
    OfferGesture? gesture,
    bool clearGesture = false,
    OfferFailure? failure,
    bool clearFailure = false,
    String? traceId,
    String? rideId,
    bool? acceptPending,
    bool? retryWait,
  }) => OfferState(
    phase: phase ?? this.phase,
    offer: offer ?? this.offer,
    remaining: remaining ?? this.remaining,
    offline: offline ?? this.offline,
    gesture: clearGesture ? null : gesture ?? this.gesture,
    failure: clearFailure ? null : failure ?? this.failure,
    traceId: clearFailure ? null : traceId ?? this.traceId,
    rideId: rideId ?? this.rideId,
    acceptPending: acceptPending ?? this.acceptPending,
    retryWait: retryWait ?? this.retryWait,
  );
}
