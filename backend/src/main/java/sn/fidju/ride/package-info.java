/**
 * Module Courses : courses, cycle de statuts, événements de course.
 *
 * <p>Réalisé : course hélée ({@code POST /api/v1/driver/hailed-rides}, L1-RID-03, partie 1), course saisie par
 * l'opérateur ({@code POST /api/v1/operator/rides}, L1-RID-02, partie 2), annulation avec motif
 * ({@code POST /api/v1/rides/{rideId}/cancel}, L1-RID-04, partie 1), consultation d'une course
 * ({@code GET /api/v1/rides/{rideId}}) et liste des courses ({@code GET /api/v1/rides}). Chaque transition de statut,
 * création comprise, écrit une ligne du journal des événements de course (table {@code ride_events}, en ajout seul) et
 * publie {@link sn.fidju.ride.RideStatusChanged}.
 *
 * <p>API publique : l'événement {@link sn.fidju.ride.RideStatusChanged} et ses types ({@link sn.fidju.ride.RideStatus},
 * {@link sn.fidju.ride.RideOrigin}), selon {@code docs/conception/evenements-modules.md}, section 3.6. Dépôt, service,
 * contrôleur, règles, idempotence et corps de requête et de réponse restent en visibilité package.
 *
 * <p>Pas encore : commande depuis l'app passager ({@code createPassengerRide}, L1-RID-01) et lien d'une course à un
 * compte passager, destination et fin de course ({@code setRideDropoff}, {@code completeRide}), attribution
 * (L1-DSP-01 : une course saisie par l'opérateur reste en {@code RECHERCHE}), SMS au client (L1-NOT-01), messages
 * WebSocket, information du passager et du chauffeur à l'annulation, autres transitions, codes promotionnels (L1-PRC-02,
 * dont la libération à l'annulation), API publique {@code RideQueries}.
 *
 * <p>Dépend, par leur API publique, des modules Comptes (rôles du contrat), Chauffeurs ({@code ShiftQueries} : service
 * ouvert, verrouillé), Flotte (résumé du véhicule), Tarification (tarif en vigueur, ADR 0007 ; contrôle d'une
 * estimation, {@code PriceEstimates}) et Suivi (zone de service), et du paquet technique partagé
 * ({@code docs/conception/evenements-modules.md}, section 2).
 */
@ApplicationModule(
        displayName = "Courses",
        allowedDependencies = {"shared", "account", "driver", "fleet", "pricing", "tracking"})
package sn.fidju.ride;

import org.springframework.modulith.ApplicationModule;
