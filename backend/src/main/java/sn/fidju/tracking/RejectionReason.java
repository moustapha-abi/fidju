package sn.fidju.tracking;

/**
 * Motif du rejet d'un point d'un lot ({@code PositionBatchResult.rejected[].reason} du contrat). Un point rejeté n'est
 * pas conservé.
 */
enum RejectionReason {
    /** Point hors de la période du service indiqué. */
    OUTSIDE_SHIFT_PERIOD,
    /** Point hors service mesuré en dehors des heures d'ouverture (rôle {@code TABLET}, pas encore réalisé). */
    OUTSIDE_OPERATING_HOURS,
    /** Point incomplet ou hors des bornes du schéma {@code PositionPoint}. */
    INVALID_POINT,
    /** Heure de mesure postérieure à l'heure du serveur. */
    TIMESTAMP_IN_FUTURE,
    /** Source autre que {@code TABLET}. */
    SOURCE_NOT_ALLOWED,
    /** Point mesuré avant l'association en cours de la tablette appelante à son véhicule (ADR 0040, point 11). */
    BEFORE_TABLET_ASSOCIATION
}
