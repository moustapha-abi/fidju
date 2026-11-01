/**
 * Module Attribution : recherche et proposition aux chauffeurs, bascule opérateur.
 *
 * <p>L1-DSP-02, partie 1 : bascule en dispatch opérateur ({@code OperatorHandover}, à l'écoute de
 * {@link sn.fidju.ride.RideStatusChanged} vers {@code RECHERCHE}). Tant que l'attribution automatique (L1-DSP-01)
 * n'existe pas, toute course qui entre en {@code RECHERCHE} bascule aussitôt chez l'opérateur, même si un chauffeur est
 * disponible (décision du product owner du 1er novembre 2026) ; la règle « faute de candidat » reviendra avec
 * L1-DSP-01. Les routes de la file des demandes sans chauffeur et de l'attribution manuelle sont servies par le module
 * Courses, qui rend le schéma {@code Ride} et tient la transition.
 *
 * <p>Pas encore : attribution automatique (L1-DSP-01 : classement par temps d'arrivée, rayon, propositions
 * successives, lecture de {@link sn.fidju.driver.DriverAvailability}), paramètres d'attribution, messages
 * {@code /user/queue/dispatch/offers}.
 *
 * <p>Dépend, par son API publique, du module Courses ({@link sn.fidju.ride.RideStatusChanged},
 * {@link sn.fidju.ride.RideAssignment}). La dépendance au module Chauffeurs, prévue par
 * {@code docs/conception/evenements-modules.md} (section 2), reste déclarée pour L1-DSP-01. Aucune API publique au
 * lot 1.
 */
@ApplicationModule(displayName = "Attribution", allowedDependencies = {"ride", "driver"})
package sn.fidju.dispatch;

import org.springframework.modulith.ApplicationModule;
