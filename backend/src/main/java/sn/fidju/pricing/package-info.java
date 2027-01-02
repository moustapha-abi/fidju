/**
 * Module Tarification : tarif unique de la course (L1-PRC-01, ADR 0007) et estimation du prix avant commande
 * (L1-RID-02, partie 1), et codes promotionnels : administration, vérification à l'estimation et usages (L1-PRC-02).
 *
 * <p>API publique, pour les modules {@code ride} et {@code dispatch} :
 *
 * <ul>
 *   <li>{@link sn.fidju.pricing.FareService#currentFare()} et le type {@link sn.fidju.pricing.CurrentFare}
 *       (identifiant et montant de la version du tarif en vigueur) ;
 *   <li>{@link sn.fidju.pricing.PriceEstimates#check} et le type {@link sn.fidju.pricing.EstimateCheck} : contrôle d'une
 *       estimation à la création d'une course (non expirée, tarif inchangé depuis, même numéro de client), avec le prix
 *       annoncé, la réduction et le montant dû ;
 *   <li>{@link sn.fidju.pricing.PromoCodeRedemptions} et le type {@link sn.fidju.pricing.PromoCodeRedemption} :
 *       enregistrement de l'usage d'un code à la création d'une course, libération à son annulation
 *       ({@code docs/conception/evenements-modules.md}, section 3.5).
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
 * <p>Effacement à l'échéance des données d'un compte passager ({@code PricingPassengerDataEraser}, SPI
 * {@link sn.fidju.account.PassengerDataEraser}, L1-ACC-03) : estimations, essais refusés et réponses mémorisées du compte
 * supprimés, usages de codes détachés.
 *
 * <p>Pas encore : limite de tentatives sur le code saisi (tant qu'elle manque, les codes restent fermés par
 * {@code fidju.pricing.promo-codes.enabled}, faux par défaut), liste des usages
 * ({@code listPromoCodeRedemptions}), distance, durée et tracé du trajet (OSRM) dans l'estimation.
 *
 * <p>Dépend du paquet technique partagé, de l'API publique du module {@code account} (SPI
 * {@link sn.fidju.account.PassengerDataEraser}) et de celle du module {@code tracking}
 * ({@link sn.fidju.tracking.ServiceZones} : zone de service).
 */
@ApplicationModule(
        displayName = "Tarification",
        allowedDependencies = {"shared", "account", "tracking"})
package sn.fidju.pricing;

import org.springframework.modulith.ApplicationModule;
