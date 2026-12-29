/**
 * Module Tarification : tarif unique de la course (L1-PRC-01, ADR 0007) et estimation du prix avant commande
 * (L1-RID-02, partie 1), et administration des codes promotionnels (L1-PRC-02, partie 1).
 *
 * <p>API publique, pour les modules {@code ride} et {@code dispatch} :
 *
 * <ul>
 *   <li>{@link sn.fidju.pricing.FareService#currentFare()} et le type {@link sn.fidju.pricing.CurrentFare}
 *       (identifiant et montant de la version du tarif en vigueur) ;
 *   <li>{@link sn.fidju.pricing.PriceEstimates#check} et le type {@link sn.fidju.pricing.EstimateCheck} : contrôle d'une
 *       estimation à la création d'une course (non expirée, tarif inchangé depuis, même numéro de client), avec le prix
 *       annoncé, la réduction et le montant dû.
 * </ul>
 *
 * <p>Entités, dépôts, services internes ({@code FareAdministration} : modification et historique du tarif ;
 * {@code EstimateService} : création d'une estimation ; {@code EstimateIdempotency}), contrôleurs des routes
 * {@code /api/v1/pricing/fare}, {@code /api/v1/admin/pricing/fare}, {@code /api/v1/admin/pricing/fares} et
 * {@code /api/v1/pricing/estimates}, paramètres ({@code fidju.pricing}), corps de requête et de réponse restent en
 * visibilité package.
 *
 * <p>Conservation : les estimations ({@code price_estimates}) sont supprimées 24 heures après leur échéance
 * ({@code PriceEstimatePurge}, {@code fidju.pricing.estimates.retention} ; ADR 0035, point 3), les réponses mémorisées
 * 24 heures après leur création ({@code PricingIdempotentResponsePurge}).
 *
 * <p>Pas encore : usage d'un code promotionnel à la commande (L1-PRC-02 : tout code saisi est refusé,
 * {@code PROMO_CODE_INVALID}), distance,
 * durée et tracé du trajet (OSRM) dans l'estimation.
 *
 * <p>Dépend du paquet technique partagé et de l'API publique du module {@code tracking}
 * ({@link sn.fidju.tracking.ServiceZones} : zone de service).
 */
@ApplicationModule(
        displayName = "Tarification",
        allowedDependencies = {"shared", "tracking"})
package sn.fidju.pricing;

import org.springframework.modulith.ApplicationModule;
