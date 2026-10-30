package sn.fidju.pricing;

/**
 * Rôle de l'auteur d'une version du tarif ({@code Actor.role} du contrat, contrainte
 * {@code fares_created_by_role_ck}) : l'administrateur, seul autorisé à modifier le tarif, ou le système pour le tarif
 * initial de la migration V3.
 */
enum FareAuthorRole {
    ADMIN,
    SYSTEM
}
