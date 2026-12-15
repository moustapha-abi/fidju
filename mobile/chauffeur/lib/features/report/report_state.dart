import 'report_gateway.dart';

/// Écran d'où le signalement a été ouvert, et statut de la course rappelé sur l'écran.
enum ReportOrigin {
  /// « Course payée » : pastille verte « Payée ».
  paid,

  /// « Disponible » après l'annulation de la course par le chauffeur : pastille grise
  /// « Annulée ».
  cancelled,
}

/// Écran affiché par le parcours de signalement.
enum ReportPhase {
  /// Saisie du texte, bouton « Envoyer le signalement ».
  editing,

  /// Envoi du signalement au cœur : champ verrouillé, « Revenir à la course » inactif.
  sending,

  /// Le cœur a enregistré le signalement : l'écran se ferme, l'appelant affiche son message.
  done,

  /// Refus 409, 403 ou 404 : gabarit « formulaire », « Rien n'a été envoyé. ».
  declined,
}

/// État du parcours de signalement.
///
/// Porte le texte saisi, donnée personnelle possible (un commentaire sur une personne) : il
/// reste en mémoire seulement, est vidé à la fermeture de l'écran et à la fin de session, et
/// n'apparaît dans aucun journal (aucun `toString` ne le reprend). Aucune identité du
/// passager n'est portée par l'état.
class ReportState {
  const ReportState({
    this.rideId,
    this.origin = ReportOrigin.paid,
    this.pickupLabel,
    this.text = '',
    this.phase = ReportPhase.editing,
    this.online = true,
    this.failure,
    this.decline,
    this.traceId,
    this.textLocked = false,
    this.declineUnconfirmed = false,
  });

  /// Course signalée ; `null` : aucun parcours ouvert (état de repos ou purgé).
  final String? rideId;

  final ReportOrigin origin;

  /// Lieu de prise en charge, rappelé sur l'écran ; `null` s'il n'est pas connu.
  final String? pickupLabel;

  /// Texte saisi, tel que tapé (jamais journalisé, jamais persisté).
  final String text;

  final ReportPhase phase;

  /// Faux quand le téléphone n'a pas de réseau (état du système, ou cœur non joint).
  final bool online;

  /// Dernier échec à écrire sur l'écran de saisie.
  final ReportFailure? failure;

  /// Refus à afficher en gabarit « formulaire » (phase [ReportPhase.declined]).
  final ReportDecline? decline;

  /// Identifiant de trace du cœur, à donner au support.
  final String? traceId;

  /// Vrai tant qu'une demande attend une réponse définitive du cœur (coupure, délai
  /// dépassé, panne) : le texte ne change plus, le renvoi repart avec le même texte et la
  /// même clé.
  final bool textLocked;

  /// Vrai quand le refus en gabarit « formulaire » est arrivé au renvoi d'un envoi non
  /// confirmé : le premier envoi a pu être enregistré, l'écran ne dit pas « Rien n'a été
  /// envoyé. ».
  final bool declineUnconfirmed;

  /// Texte sans les espaces de bord : c'est lui qui est envoyé, et lui qui compte pour
  /// « vide » (un texte fait seulement d'espaces est vide).
  String get trimmedText => text.trim();

  bool get textEmpty => trimmedText.isEmpty;

  /// Nombre de caractères saisis, compté comme le contrat et le cœur (points de code).
  int get length => reportLength(text);

  /// Seul endroit où se décide si « Envoyer le signalement » peut partir.
  ///
  /// Décision du product owner titulaire (15 décembre 2026) : le signalement exige le
  /// réseau. Sans réseau, l'envoi est inactif et rien n'est gardé sur le téléphone ni mis
  /// en « Actions en attente d'envoi ».
  bool get canSend => rideId != null && phase == ReportPhase.editing && online && !textEmpty;

  /// Vrai quand l'envoi est inactif à cause du réseau, et non du texte.
  bool get blockedByNetwork => !online && phase == ReportPhase.editing;

  ReportState copyWith({
    String? text,
    ReportPhase? phase,
    bool? online,
    ReportFailure? failure,
    ReportDecline? decline,
    String? traceId,
    bool clearFailure = false,
    bool? textLocked,
    bool? declineUnconfirmed,
  }) => ReportState(
    rideId: rideId,
    origin: origin,
    pickupLabel: pickupLabel,
    text: text ?? this.text,
    phase: phase ?? this.phase,
    online: online ?? this.online,
    failure: clearFailure ? null : failure ?? this.failure,
    decline: clearFailure ? null : decline ?? this.decline,
    traceId: clearFailure ? null : traceId ?? this.traceId,
    textLocked: textLocked ?? this.textLocked,
    declineUnconfirmed: declineUnconfirmed ?? this.declineUnconfirmed,
  );

  @override
  String toString() => 'ReportState(phase: ${phase.name})';
}
