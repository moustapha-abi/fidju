/**
 * Module Sécurité : bouton d'alerte, notation, signalements.
 *
 * <p>Réalisé : déclenchement d'une alerte de sécurité par le passager ou le chauffeur d'une course active
 * ({@code POST /api/v1/safety/alerts}, {@code triggerSafetyAlert}, L1-SAF-01, partie 1, issue #291). Le module porte la
 * route et la règle (course {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE}, appelant passager de la course ou
 * chauffeur attribué), l'idempotence ({@code safety_idempotent_requests}, migration V31, conservation de 30 jours) ; il
 * ne tient pas le registre des alertes : l'alerte {@code SAFETY} est créée dans le module Suivi, qui la publie sur
 * {@code /topic/alerts}, la sert à {@code listAlerts} et {@code getAlert} et reçoit son accusé de réception.
 *
 * <p>Dépend, par leur API publique seulement ({@code docs/conception/evenements-modules.md}, section 2), du module Courses
 * ({@link sn.fidju.ride.RideQueries#findParties} : statut, passager, chauffeur, véhicule de la course), du module Suivi
 * ({@link sn.fidju.tracking.AlertRegistry#openSafetyAlert}) et du module Comptes (rôles du contrat) ; du paquet technique
 * partagé (tablette appelante, identifiants). Contrôleur, service, règles, idempotence et corps de requête restent en
 * visibilité package.
 *
 * <p>Minimisation (issue #59, constat C25) : l'alerte ne porte que des identifiants de compte et le prénom du passager,
 * relu dans l'annuaire à chaque lecture ; aucun nom de famille, aucun numéro ; la position est celle que l'appareil
 * envoie au déclenchement (la position suivie ensuite est celle de la tablette) ; les journaux ne montrent ni position,
 * ni nom, ni numéro.
 *
 * <p>Pas encore (parties suivantes de L1-SAF-01 et questions ouvertes de l'issue #291) : SMS d'escalade en l'absence
 * d'accusé de réception, paramètres d'escalade ({@code getSafetySettings}, {@code updateSafetySettings} : délai
 * d'accusé, destinataires), compte rendu structuré de l'alerte, durée de conservation des alertes {@code SAFETY} ;
 * notation ({@code rateRide}, L1-SAF-02) et signalement ({@code reportRideIssue}) ; {@code PassengerRatingProvider} et
 * {@code DriverRatingProvider}.
 */
@ApplicationModule(
        displayName = "Sécurité",
        allowedDependencies = {"shared", "account", "ride", "tracking"})
package sn.fidju.safety;

import org.springframework.modulith.ApplicationModule;
