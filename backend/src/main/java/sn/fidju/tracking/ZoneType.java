package sn.fidju.tracking;

/**
 * Schéma {@code ZoneType} du contrat : {@code SERVICE}, zone de service (géofence) ; {@code FORBIDDEN}, zone interdite
 * (modélisée, aucun traitement au lot 1). Pas de zone de tarif (ADR 0007).
 */
enum ZoneType {
    SERVICE,
    FORBIDDEN
}
