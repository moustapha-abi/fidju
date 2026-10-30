/**
 * Module Suivi : zones (L1-TRK-03, partie 1). Plus tard : positions GPS, alertes.
 *
 * <p>API publique : {@link sn.fidju.tracking.ServiceZones} (appartenance d'un point à la zone de service), pour
 * l'estimation du prix ({@code pricing}) et la commande ({@code ride}). Service, dépôt, contrôleur des routes
 * {@code /api/v1/zones}, règles de saisie et corps de requête et de réponse restent en visibilité package.
 *
 * <p>Pas encore : positions (L1-TRK-01), alerte de sortie de zone et de circulation hors service (parties suivantes de
 * L1-TRK-03), tablette silencieuse.
 *
 * <p>Ne dépend pour l'instant d'aucun module du domaine, seulement du paquet technique partagé ; {@code account},
 * {@code fleet} et {@code driver} s'ajouteront avec les positions ({@code docs/conception/evenements-modules.md},
 * section 2).
 */
@ApplicationModule(displayName = "Suivi", allowedDependencies = "shared")
package sn.fidju.tracking;

import org.springframework.modulith.ApplicationModule;
