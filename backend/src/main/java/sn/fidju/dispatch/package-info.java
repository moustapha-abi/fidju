/**
 * Module Attribution : recherche et proposition aux chauffeurs, bascule opérateur.
 *
 * <p>L1-DSP-02, partie 1 : bascule en dispatch opérateur faute de chauffeur disponible ({@code OperatorHandover}, à
 * l'écoute de {@link sn.fidju.ride.RideStatusChanged} vers {@code RECHERCHE}). Les routes de la file des demandes sans
 * chauffeur et de l'attribution manuelle sont servies par le module Courses, qui rend le schéma {@code Ride} et tient la
 * transition.
 *
 * <p>Pas encore : attribution automatique (L1-DSP-01 : classement par temps d'arrivée, rayon, propositions
 * successives), paramètres d'attribution, messages {@code /user/queue/dispatch/offers}.
 *
 * <p>Dépend, par leur API publique, des modules Courses ({@link sn.fidju.ride.RideStatusChanged},
 * {@link sn.fidju.ride.RideAssignment}) et Chauffeurs ({@link sn.fidju.driver.DriverAvailability}), selon
 * {@code docs/conception/evenements-modules.md}, section 2. Aucune API publique au lot 1.
 */
@ApplicationModule(displayName = "Attribution", allowedDependencies = {"ride", "driver"})
package sn.fidju.dispatch;

import org.springframework.modulith.ApplicationModule;
