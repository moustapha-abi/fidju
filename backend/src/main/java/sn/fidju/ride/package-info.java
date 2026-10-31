/**
 * Module Courses : courses, cycle de statuts, événements de course.
 *
 * <p>L1-RID-03, partie 1 : course hélée ({@code POST /api/v1/driver/hailed-rides}) et consultation d'une course
 * ({@code GET /api/v1/rides/{rideId}}). Chaque transition de statut, création comprise, écrit une ligne du journal des
 * événements de course (table {@code ride_events}, en ajout seul) et publie {@link sn.fidju.ride.RideStatusChanged}.
 *
 * <p>API publique : l'événement {@link sn.fidju.ride.RideStatusChanged} et ses types ({@link sn.fidju.ride.RideStatus},
 * {@link sn.fidju.ride.RideOrigin}), selon {@code docs/conception/evenements-modules.md}, section 3.6. Dépôt, service,
 * contrôleur, règles, idempotence et corps de requête et de réponse restent en visibilité package.
 *
 * <p>Pas encore : destination et fin de course ({@code setRideDropoff}, {@code completeRide}), liste des courses,
 * messages WebSocket, autres origines et transitions, API publique {@code RideQueries}.
 *
 * <p>Dépend, par leur API publique, des modules Comptes (rôles du contrat), Chauffeurs ({@code ShiftQueries} : service
 * ouvert, verrouillé), Flotte (résumé du véhicule), Tarification (tarif en vigueur, ADR 0007) et Suivi (zone de
 * service), et du paquet technique partagé ({@code docs/conception/evenements-modules.md}, section 2).
 */
@ApplicationModule(
        displayName = "Courses",
        allowedDependencies = {"shared", "account", "driver", "fleet", "pricing", "tracking"})
package sn.fidju.ride;

import org.springframework.modulith.ApplicationModule;
