/**
 * Module Tarification : tarif unique de la course (L1-PRC-01, ADR 0007).
 *
 * <p>API publique : {@link sn.fidju.pricing.FareService#currentFare()} et le type {@link sn.fidju.pricing.CurrentFare}
 * (identifiant et montant de la version du tarif en vigueur), pour les modules {@code ride} et {@code dispatch}.
 * Entité, dépôt, service d'administration ({@code FareAdministration} : modification et historique), contrôleur des
 * routes {@code /api/v1/pricing/fare}, {@code /api/v1/admin/pricing/fare} et
 * {@code /api/v1/admin/pricing/fares}, corps de requête et de réponse restent en visibilité package.
 *
 * <p>Pas encore : estimation du prix ({@code /api/v1/pricing/estimates}), zones de service, codes promotionnels.
 *
 * <p>Ne dépend d'aucun module du domaine, seulement du paquet technique partagé.
 */
@ApplicationModule(displayName = "Tarification", allowedDependencies = "shared")
package sn.fidju.pricing;

import org.springframework.modulith.ApplicationModule;
