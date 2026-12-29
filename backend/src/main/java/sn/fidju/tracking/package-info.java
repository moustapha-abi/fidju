/**
 * Module Suivi : zones (L1-TRK-03, partie 1) ; réception et stockage des positions envoyées en service (L1-TRK-01,
 * partie 1) ; dernière position en service et état de chaque véhicule, vue « Flotte en direct » du back-office (routes
 * {@code /api/v1/tracking/vehicles/positions/latest} et {@code /api/v1/tracking/vehicles/{vehicleId}/positions/latest},
 * L1-TRK-01, partie 2a) ; registre des alertes et alerte « tablette silencieuse » (routes {@code /api/v1/alerts},
 * L1-TRK-02, partie 1) ; alerte « entretien dû » ({@code MAINTENANCE_DUE}), ouverte et fermée à la réception de
 * l'événement {@link sn.fidju.fleet.MaintenanceDueChanged} du module Flotte (L1-FLT-02, partie 6a) ; message temps réel
 * {@code VEHICLE_POSITION} sur {@code /topic/fleet/positions} (L1-TRK-01, partie temps réel), publié par le module
 * lui-même après validation du lot ({@code FleetPositionMessages}, par {@link sn.fidju.shared.RealtimePublisher}, sans
 * événement ni registre de publications), points en service seulement (ADR 0011) ; messages {@code ALERT_RAISED} et
 * {@code ALERT_UPDATED} sur {@code /topic/alerts} (L1-TRK-02), à la création et à chaque changement de statut d'une
 * alerte, avec la vue de {@code getAlert} ({@code AlertMessages}, même mécanisme), types réservés à certains rôles
 * jamais publiés sur cette destination ; alerte {@code SAFETY} ouverte à la demande du module {@code safety}
 * ({@code triggerSafetyAlert}, L1-SAF-01, partie 1) par {@link sn.fidju.tracking.AlertRegistry} : écrite au registre dans
 * la transaction de l'appelant, avec l'auteur du déclenchement et le compte du passager (colonnes de la migration V31,
 * identifiants seulement), publiée sur {@code /topic/alerts} après validation, lue, filtrée par rôle et accusée comme
 * les autres ; escalade par SMS d'une alerte {@code SAFETY} non accusée (L1-SAF-01, partie 2b-2b) : le module
 * {@code safety} verrouille l'alerte et lit son statut, puis y fait poser l'heure d'envoi du SMS
 * ({@code escalatedBySmsAt}, colonne de la migration V48) par {@link sn.fidju.tracking.AlertEscalations}, qui publie
 * {@code ALERT_UPDATED} ; paramètres de suivi ({@code getTrackingSettings} et {@code updateTrackingSettings},
 * {@code /api/v1/admin/tracking/settings}, L1-TRK-01, partie 1 : saisie et journal des modifications seulement ;
 * le cœur lit encore {@code fidju.tracking.*} pour la taille des lots et le délai de la tablette silencieuse, jusqu'à la
 * partie 2) ; signalement des actions gardées sur un téléphone pour un chauffeur déconnecté
 * ({@code reportHeldDriverActions}, rôle {@code TABLET}, ADR 0092, L1-DRV-01) et alerte {@code HELD_DRIVER_ACTIONS},
 * visible de {@code FLEET_MANAGER} seulement (migration V57), avec ses messages {@code ALERT_RAISED} et
 * {@code ALERT_UPDATED} sur {@code /topic/alerts/driver-activity} ({@code websocket.md}, section 3.8) ; alerte {@code HELD_SAFETY_ALERT}
 * (alerte de sécurité gardée, ADR 0093, migration V58), visible comme {@code SAFETY} sur {@code /topic/alerts}, fermée
 * par l'accusé de réception quand l'alerte gardée est perdue, et d'elle-même à l'arrivée de l'alerte réelle
 * ({@link sn.fidju.tracking.AlertRegistry#closeHeldSafetyAlert}). Plus tard : positions hors service (rôle {@code
 * TABLET}), purge, autres alertes.
 *
 * <p>API publique : {@link sn.fidju.tracking.ServiceZones} (appartenance d'un point à la zone de service), pour
 * l'estimation du prix ({@code pricing}) et la commande ({@code ride}) ; {@link sn.fidju.tracking.AlertRegistry}
 * (création de l'alerte {@code SAFETY}), pour le module {@code safety}, avec ses types
 * {@link sn.fidju.tracking.AlertRegistry.SafetyAlertOpening} et {@link sn.fidju.tracking.AlertRegistry.OpenedSafetyAlert} ;
 * {@link sn.fidju.tracking.AlertEscalations} (verrou et statut d'une alerte {@code SAFETY} à l'échéance de son escalade,
 * pose de l'heure d'envoi du SMS), pour le module {@code safety}.
 * Service, dépôts, contrôleurs des routes
 * {@code /api/v1/zones}, {@code /api/v1/tracking/positions} et {@code /api/v1/tracking/vehicles/...}, idempotence,
 * règles de saisie et corps de requête et de réponse restent en visibilité package.
 *
 * <p>L1-DSP-01, partie 4a : deux API publiques lues par le module {@code dispatch} pour chercher les chauffeurs d'une
 * course. {@link sn.fidju.tracking.PositionQueries} (véhicules dont la dernière position <strong>en service</strong>
 * du service ouvert donné est dans un rayon autour d'un point, PostGIS {@code ST_DWithin} ; ni position hors service,
 * ni position d'un service précédent du véhicule, ADR 0047 décision 2, n'en sort) et
 * {@link sn.fidju.tracking.RoutingService} (temps d'arrivée et distance d'itinéraire entre deux points, avec ses types
 * {@link sn.fidju.tracking.RoutingService.RouteEstimate} et {@link sn.fidju.tracking.RoutingUnavailableException}) : adaptateur
 * OSRM auto-hébergé ({@code fidju.routing.provider=osrm}, adresse {@code FIDJU_ROUTING_OSRM_BASE_URL}) et faux
 * fournisseur actif par défaut ({@code fake}), sans aucune journalisation de coordonnée.
 *
 * <p>SPI {@link sn.fidju.tracking.VehiclePositionObserver} (L1-RID-04, position du chauffeur) : à chaque lot qui apporte
 * un point en service plus récent que le dernier connu du véhicule (même règle que {@code VEHICLE_POSITION}), les
 * observateurs reçoivent une {@link sn.fidju.tracking.VehiclePositionUpdate} (véhicule, service du lot, heure de mesure,
 * point, cap ; ni vitesse ni précision), après la validation de la transaction du lot, hors transaction, hors registre
 * de publications et <strong>hors du fil de la requête</strong> ({@code VehiclePositionNotifier} : exécuteur borné,
 * {@code PerVehicleSerialExecutor}, une tâche à la fois par véhicule, la position la plus récente en attente remplace
 * l'ancienne, position abandonnée et journalisée sans coordonnée si l'exécuteur est saturé ; réglages
 * {@code fidju.tracking.position-observers.threads} et {@code queue-capacity}). Un observateur en échec n'affecte ni le
 * lot ni les autres. Le module
 * {@code ride} l'implémente pour {@code DRIVER_POSITION} ({@code /topic/rides/{rideId}/driver-position}).
 *
 * <p>Conservation des positions (L1-TRK-01, partie 2, ADR 0022) : deux purges horaires indépendantes de {@code vehicle_positions},
 * en {@code DELETE} borné (jamais {@code drop_chunks}), sans API publique. Les positions hors service sont supprimées
 * après 7 jours, sauf celles que protège une alerte {@code OFF_DUTY_MOVEMENT} ({@code OffDutyPositionPurge},
 * {@code fidju.tracking.off-duty-positions}). Les points bruts en service sont supprimés 3 mois après leur mesure
 * ({@code InServicePositionPurge}, {@code fidju.tracking.in-service-positions.retention}, {@link java.time.Period}
 * {@code P3M}, limite calculée en UTC comme l'anonymisation des courses), par lots, sans toucher aux points hors
 * service ; le journal ne donne que des nombres, jamais un identifiant ni une coordonnée. Aucun agrégat n'est produit
 * (ADR 0073, qui remplace sur ce point l'ADR 0022), et le dernier point de chaque véhicule n'est pas conservé au-delà
 * des 3 mois (question ouverte).
 *
 * <p>Pas encore : positions hors service et classement par heures d'ouverture (rôle {@code TABLET}, authentification de
 * la tablette non tranchée), alertes de sortie de zone et de
 * circulation hors service (parties suivantes de L1-TRK-03).
 *
 * <p>Alerte d'expiration du permis ({@code DRIVER_LICENSE_EXPIRING}, L1-DRV-03, migration V76), ouverte et fermée à la
 * réception de {@link sn.fidju.driver.DriverLicenseExpiryChanged}, publiée sur {@code /topic/alerts/driver-records}
 * ({@code FLEET_MANAGER} et {@code ADMIN}).
 *
 * <p>Dépend, par leur API publique seulement ({@code docs/conception/evenements-modules.md}, section 2), du module
 * Chauffeurs ({@link sn.fidju.driver.ShiftQueries}, {@link sn.fidju.driver.ShiftPeriod} pour rattacher un lot au service
 * du chauffeur et lire les services ouverts (tablette silencieuse) ; {@link sn.fidju.driver.DriverAvailability#dutyOfVehicles}, {@link sn.fidju.driver.VehicleDuty} pour le
 * service ouvert et la course en cours d'un véhicule), du module Flotte ({@link sn.fidju.fleet.FleetService} : véhicules
 * triés par immatriculation ; {@link sn.fidju.fleet.MaintenancePlanService} et son événement
 * {@link sn.fidju.fleet.MaintenanceDueChanged} : échéance d'un plan d'entretien, et nature des plans des alertes rendues,
 * {@code planLabels}, contrat 3.6.0), du module Comptes ({@link sn.fidju.account.UserDirectory} : prénom et nom du chauffeur)
 * et du paquet technique partagé. La course en cours vient du module Courses à travers la SPI
 * {@link sn.fidju.driver.DriverRideActivity} du module Chauffeurs : {@code tracking} ne dépend pas de {@code ride}, qui
 * dépend de lui.
 */
@ApplicationModule(displayName = "Suivi", allowedDependencies = {"shared", "driver", "fleet", "account"})
package sn.fidju.tracking;

import org.springframework.modulith.ApplicationModule;
