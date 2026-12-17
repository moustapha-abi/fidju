import 'rate_models.dart';

/// Nombre maximal de caractères (points de code) du commentaire (contrat `RatingCreate`).
const int rateCommentMaxLength = 1000;

/// Étape de la note.
enum RatePhase {
  /// Saisie, ou note non confirmée ([RateState.doubt]) : rien de définitif n'est connu.
  editing,

  /// Envoi en cours : étoiles, champ et les deux boutons sont verrouillés.
  sending,

  /// Le cœur a répondu `201`.
  saved,

  /// Refus définitif : [RateState.refusal] dit lequel.
  refused,
}

/// État de la note de la course « payée ».
///
/// Porte la note et le commentaire : ils restent en mémoire, ne sont écrits dans aucun
/// journal (aucun `toString` ne les reprend) et ne sont jamais persistés.
class RateState {
  const RateState({
    this.rideId,
    this.score,
    this.comment = '',
    this.phase = RatePhase.editing,
    this.doubt,
    this.refusal,
    this.resent = false,
    this.offline = false,
  });

  /// Course notée ; `null` : aucune course payée suivie.
  final String? rideId;

  /// Étoiles choisies, de 1 à 5 ; `null` tant que le passager n'a rien touché.
  final int? score;

  /// Commentaire tel que saisi (vide, ou blanc, ou non : l'envoi omet un commentaire blanc).
  final String comment;

  final RatePhase phase;

  /// Note non confirmée : la requête est partie, sa réponse n'est pas arrivée. Étoiles et
  /// commentaire sont verrouillés et le renvoi garde la même clé d'idempotence.
  final RateDoubtCause? doubt;

  /// Refus à dire quand [phase] vaut [RatePhase.refused].
  final RateRefusal? refusal;

  /// Vrai quand le refus a été reçu au renvoi d'une note non confirmée : le premier envoi a
  /// pu aboutir.
  final bool resent;

  /// Vrai quand le téléphone dit n'avoir aucun réseau. Un échec d'appel ne le pose pas : le
  /// téléphone peut se croire connecté sans joindre le cœur.
  final bool offline;

  /// « Note non confirmée » est à dire.
  bool get uncertain => doubt != null && phase == RatePhase.editing;

  /// Étoiles et champ ne bougent plus (envoi en cours ou doute gardé).
  bool get locked => phase == RatePhase.sending || doubt != null;

  /// Seul endroit où se décide si une étoile ou le commentaire peut changer.
  bool get canEdit => rideId != null && phase == RatePhase.editing && doubt == null;

  /// Seul endroit où se décide si « Envoyer et terminer » (ou « Réessayer l'envoi ») peut
  /// partir : une note choisie, aucun envoi en cours, du réseau.
  bool get canSend => rideId != null && phase == RatePhase.editing && score != null && !offline;

  /// « Retour à l'accueil » est actif sauf pendant l'envoi.
  bool get canGoBack => phase != RatePhase.sending;

  RateState copyWith({
    int? score,
    String? comment,
    RatePhase? phase,
    RateDoubtCause? doubt,
    bool clearDoubt = false,
    RateRefusal? refusal,
    bool? resent,
    bool? offline,
  }) => RateState(
    rideId: rideId,
    score: score ?? this.score,
    comment: comment ?? this.comment,
    phase: phase ?? this.phase,
    doubt: clearDoubt ? null : doubt ?? this.doubt,
    refusal: refusal ?? this.refusal,
    resent: resent ?? this.resent,
    offline: offline ?? this.offline,
  );

  @override
  String toString() => 'RateState(phase: ${phase.name})';
}
