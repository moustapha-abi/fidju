import 'cancel_models.dart';

/// Étape du parcours d'annulation.
enum CancelPhase {
  /// Choix de la raison, ou annulation non confirmée ([CancelState.doubt]) : rien de
  /// définitif n'est connu.
  choosing,

  /// Envoi en cours : la liste et les deux boutons sont verrouillés.
  sending,

  /// Le cœur a répondu `200`.
  done,

  /// `409 RIDE_NOT_CANCELLABLE` : « Annulation impossible ».
  notCancellable,

  /// Refus 401, 403, 404, 400 : [CancelState.refusal] dit lequel.
  refused,
}

/// État du parcours d'annulation.
///
/// Porte la raison choisie : elle reste en mémoire, n'est écrite dans aucun journal
/// (aucun `toString` ne la reprend) et n'est jamais persistée.
class CancelState {
  const CancelState({
    this.rideId,
    this.reason,
    this.reasonLabel,
    this.phase = CancelPhase.choosing,
    this.doubt,
    this.refusal,
    this.resent = false,
    this.offline = false,
  });

  /// Course concernée ; `null` : aucun parcours ouvert (état de repos ou purgé).
  final String? rideId;

  /// Raison choisie ; `null` tant que le passager n'a rien touché.
  final CancelReason? reason;

  /// Libellé de la raison, tel qu'il est envoyé comme motif.
  final String? reasonLabel;

  final CancelPhase phase;

  /// Annulation non confirmée : la demande est partie, sa réponse n'est pas arrivée.
  /// La raison est verrouillée et le renvoi garde la même clé d'idempotence.
  final CancelDoubtCause? doubt;

  /// Refus à dire quand [phase] vaut [CancelPhase.refused].
  final CancelRefusal? refusal;

  /// Vrai quand le refus ([CancelPhase.notCancellable] ou [CancelPhase.refused]) a été
  /// reçu au renvoi d'une annulation non confirmée : le premier envoi a pu aboutir.
  final bool resent;

  /// Vrai quand le téléphone dit n'avoir aucun réseau. Un échec d'appel ne le pose pas :
  /// le téléphone peut se croire connecté sans joindre le cœur.
  final bool offline;

  /// Une annulation non confirmée est à dire : titre « Annulation non confirmée ».
  bool get uncertain => doubt != null && phase == CancelPhase.choosing;

  /// La liste des raisons ne bouge plus (envoi en cours ou doute gardé).
  bool get locked => phase == CancelPhase.sending || doubt != null;

  /// Seul endroit où se décide si une raison peut être touchée.
  bool get canChoose => rideId != null && phase == CancelPhase.choosing && doubt == null;

  /// Seul endroit où se décide si « Confirmer l'annulation » (ou « Réessayer l'envoi »)
  /// peut partir : une raison choisie, aucun envoi en cours, du réseau.
  bool get canConfirm =>
      rideId != null && phase == CancelPhase.choosing && reason != null && !offline;

  /// « Retour au suivi » est actif sauf pendant l'envoi.
  bool get canGoBack => phase != CancelPhase.sending;

  CancelState copyWith({
    CancelReason? reason,
    String? reasonLabel,
    CancelPhase? phase,
    CancelDoubtCause? doubt,
    bool clearDoubt = false,
    CancelRefusal? refusal,
    bool? resent,
    bool? offline,
  }) => CancelState(
    rideId: rideId,
    reason: reason ?? this.reason,
    reasonLabel: reasonLabel ?? this.reasonLabel,
    phase: phase ?? this.phase,
    doubt: clearDoubt ? null : doubt ?? this.doubt,
    refusal: refusal ?? this.refusal,
    resent: resent ?? this.resent,
    offline: offline ?? this.offline,
  );

  @override
  String toString() => 'CancelState(phase: ${phase.name})';
}
