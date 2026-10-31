/**
 * Module Suivi : zones (L1-TRK-03, partie 1) ; réception et stockage des positions envoyées en service (L1-TRK-01,
 * partie 1). Plus tard : positions hors service (rôle {@code TABLET}), dernière position par véhicule, purge, alertes.
 *
 * <p>API publique : {@link sn.fidju.tracking.ServiceZones} (appartenance d'un point à la zone de service), pour
 * l'estimation du prix ({@code pricing}) et la commande ({@code ride}). Service, dépôts, contrôleurs des routes
 * {@code /api/v1/zones} et {@code /api/v1/tracking/positions}, idempotence, règles de saisie et corps de requête et de
 * réponse restent en visibilité package.
 *
 * <p>Pas encore : positions hors service et classement par heures d'ouverture (rôle {@code TABLET}, authentification de
 * la tablette non tranchée), routes de dernière position, SPI {@code VehiclePositionObserver} et message
 * {@code VEHICLE_POSITION} (module {@code ride} et WebSocket absents), purge par catégorie (partie 2), alertes de sortie
 * de zone et de circulation hors service (parties suivantes de L1-TRK-03), tablette silencieuse.
 *
 * <p>Dépend du module Chauffeurs par son API publique ({@link sn.fidju.driver.ShiftQueries},
 * {@link sn.fidju.driver.ShiftPeriod}) pour rattacher un lot au service du chauffeur, et du paquet technique partagé.
 * {@code account} et {@code fleet} s'ajouteront avec les routes qui en ont besoin
 * ({@code docs/conception/evenements-modules.md}, section 2).
 */
@ApplicationModule(displayName = "Suivi", allowedDependencies = {"shared", "driver"})
package sn.fidju.tracking;

import org.springframework.modulith.ApplicationModule;
