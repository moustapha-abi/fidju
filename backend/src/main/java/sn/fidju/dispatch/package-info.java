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
 * <p>L1-DSP-01, partie 2 : paramètres d'attribution (rayon de recherche, délai de réponse, nombre de tentatives).
 * Routes {@code GET} et {@code PUT /api/v1/admin/dispatch/settings} ({@code DispatchSettingsController}), stockage
 * en une seule ligne ({@code dispatch_settings}, migration V32) sans aucune valeur par défaut, et journal des
 * modifications ({@code dispatch_settings_changes} : qui, quand, anciennes et nouvelles valeurs). L'{@code Idempotency-Key},
 * facultative sur {@code PUT}, est mémorisée quand elle est envoyée ({@code DispatchIdempotency}, table
 * {@code dispatch_idempotent_requests} de la migration V32, conservée 30 jours, ADR 0047) : un renvoi tardif d'une
 * ancienne saisie n'efface pas une saisie plus récente. API publique de
 * lecture : {@link sn.fidju.dispatch.DispatchSettingsService#current()} (vide tant que rien n'a été saisi), pas encore
 * utilisée : la bascule de l'ADR 0039 ne la consulte pas.
 *
 * <p>Pas encore : attribution automatique (L1-DSP-01 : classement par temps d'arrivée, rayon, propositions
 * successives, lecture de {@link sn.fidju.driver.DriverAvailability}), messages {@code /user/queue/dispatch/offers}.
 *
 * <p>Dépend, par son API publique, du module Courses ({@link sn.fidju.ride.RideStatusChanged},
 * {@link sn.fidju.ride.RideAssignment}). La dépendance au module Chauffeurs, prévue par
 * {@code docs/conception/evenements-modules.md} (section 2), reste déclarée pour L1-DSP-01. Dépend aussi du paquet
 * technique partagé (identifiants, horloge). Seule API publique : {@link sn.fidju.dispatch.DispatchSettingsService}
 * et {@link sn.fidju.dispatch.DispatchSettings}.
 */
@ApplicationModule(displayName = "Attribution", allowedDependencies = {"ride", "driver", "shared"})
package sn.fidju.dispatch;

import org.springframework.modulith.ApplicationModule;
