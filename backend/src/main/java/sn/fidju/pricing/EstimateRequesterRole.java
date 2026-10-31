package sn.fidju.pricing;

/**
 * Rôle de l'auteur d'une estimation ({@code x-roles} de {@code createPriceEstimate}, contrainte
 * {@code price_estimates_created_by_role_ck}).
 */
enum EstimateRequesterRole {
    PASSENGER,
    OPERATOR,
    DRIVER
}
