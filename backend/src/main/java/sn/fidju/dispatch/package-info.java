/**
 * Module Attribution : recherche et proposition aux chauffeurs, bascule opérateur.
 *
 * <p>L1-DSP-02, partie 1 : bascule en dispatch opérateur. Les routes de la file des demandes sans chauffeur et de
 * l'attribution manuelle sont servies par le module Courses, qui rend le schéma {@code Ride} et tient la transition.
 *
 * <p>L1-DSP-01, partie 2 : paramètres d'attribution (rayon de recherche, délai de réponse, nombre de tentatives).
 * Routes {@code GET} et {@code PUT /api/v1/admin/dispatch/settings} ({@code DispatchSettingsController}), stockage
 * en une seule ligne ({@code dispatch_settings}, migration V32) sans aucune valeur par défaut, et journal des
 * modifications ({@code dispatch_settings_changes} : qui, quand, anciennes et nouvelles valeurs). L'{@code Idempotency-Key},
 * facultative sur {@code PUT}, est mémorisée quand elle est envoyée ({@code DispatchIdempotency}, table
 * {@code dispatch_idempotent_requests} de la migration V32, conservée 30 jours, ADR 0047) : un renvoi tardif d'une
 * ancienne saisie n'efface pas une saisie plus récente. API publique de lecture :
 * {@link sn.fidju.dispatch.DispatchSettingsService#current()} (vide tant que rien n'a été saisi).
 *
 * <p>L1-DSP-01, partie 4a : attribution automatique ({@code DispatchAttribution}, lancée par l'écouteur
 * {@code OperatorHandover} quand une course entre en {@code RECHERCHE}). Les chauffeurs disponibles
 * ({@link sn.fidju.driver.DriverAvailability}) dont la dernière position en service est dans le rayon paramétré
 * ({@link sn.fidju.tracking.PositionQueries}) et, quand le délai « tablette silencieuse » est fixé, reçue dans ce délai
 * (décision du 21 novembre 2026) sont classés par temps d'arrivée OSRM
 * ({@link sn.fidju.tracking.RoutingService}) ; la course est proposée au premier (table {@code dispatch_offers},
 * migration V34, une ligne par proposition ; événement {@link sn.fidju.dispatch.DispatchOfferMade}). Sans réponse dans
 * le délai paramétré, la proposition expire ({@code OfferExpiry}, tâche planifiée) et la course est proposée au
 * suivant ; faute de candidat, tentatives épuisées ou panne du service d'itinéraires, la course passe en
 * {@code DISPATCH_OPERATEUR} (auteur {@code SYSTEM}). <strong>Paramètres jamais saisis</strong> : bascule aussitôt chez
 * l'opérateur (ADR 0039, point 2, étendu par l'ADR 0063, décision 5) ; la règle « faute de candidat » du dossier de
 * conception, section 6, s'applique dès la première saisie. Une course qui quitte la recherche (annulée, attribuée à
 * la main) voit sa proposition en attente retirée.
 *
 * <p>L1-DSP-01, partie 4b : réponses du chauffeur à une proposition ({@code DispatchOfferController}, rôle
 * {@code DRIVER}, depuis la tablette du véhicule de la proposition). {@code GET /api/v1/dispatch/offers/current} rend la
 * proposition en attente et dans son délai (204 sinon). {@code POST /api/v1/dispatch/offers/{offerId}/accept} : dans le
 * délai, la course passe de {@code RECHERCHE} à {@code ACCEPTEE}, attribuée au chauffeur, à son véhicule et à son
 * service ouvert par le module Courses ({@link sn.fidju.ride.RideAssignment#assign}, transition journalisée, auteur le
 * chauffeur) ; la proposition est close {@code ACCEPTED}. {@code POST .../decline} : la proposition est close
 * {@code DECLINED} et la course est proposée au candidat suivant, ou bascule chez l'opérateur (candidats ou tentatives
 * épuisés, ou paramètres jamais saisis) ; le chauffeur qui refuse n'est pas reproposé, le statut de la course ne change
 * pas, le motif est contrôlé mais pas conservé. Refus : {@code 404 RESOURCE_NOT_FOUND} (proposition inconnue, d'un autre
 * chauffeur ou d'un autre véhicule), {@code 409 OFFER_EXPIRED} (échéance atteinte, y compris pour un refus),
 * {@code 409 OFFER_ALREADY_ANSWERED} (déjà acceptée, refusée ou retirée, ou course sortie de la recherche),
 * {@code 409 DRIVER_NOT_AVAILABLE}. {@code Idempotency-Key} obligatoire : réponses et refus métier mémorisés avec la clé
 * ({@code DispatchIdempotency}), l'acceptation rejouée relisant la course dans son état actuel (ADR 0019).
 * Acceptation, refus, expiration et retrait passent l'un après l'autre sous le verrou consultatif du module : une seule
 * issue.
 *
 * <p>L1-DSP-01, partie 4c : messages temps réel au chauffeur destinataire, sur sa destination personnelle
 * {@code /user/queue/dispatch/offers} ({@code docs/api/websocket.md}, section 3.6), par {@code DispatchRealtime} et le
 * composant partagé {@code RealtimePublisher} (envoi après validation de la transaction, rien si elle est annulée).
 * {@code DISPATCH_OFFER} à chaque proposition créée par l'attribution automatique ({@code data.offer} : la vue
 * {@code DispatchOffer} de {@code getCurrentDispatchOffer}, sans identifiant ni numéro du passager, ADR 0069, décision 3) ;
 * {@code DISPATCH_OFFER_CLOSED} ({@code offerId}, {@code rideId}, {@code status}) à chaque fermeture : {@code EXPIRED}
 * (expiration), {@code WITHDRAWN} (course retirée de la recherche, ou course plus en recherche à l'acceptation),
 * {@code ACCEPTED} et {@code DECLINED} (réponse du chauffeur). La destination est résolue par le nom du principal de la
 * session, l'identifiant du compte du chauffeur : un autre chauffeur ne reçoit rien. Pour le même chauffeur, seules
 * les sessions dont la tablette est associée au véhicule de la proposition la reçoivent (règle « Tablette appelante » du
 * contrat) : le véhicule de la proposition est porté par le message ({@code RealtimeAudience.VEHICLE_HEADER}, jamais écrit
 * dans la trame) et filtré au canal sortant par le contrôle d'accès STOMP du module Comptes, refus par défaut. Le véhicule d'une
 * session est fixé au {@code CONNECT} : quand l'association d'une tablette change ({@code TabletAssociationChanged}, module
 * Flotte), le module Comptes ferme les sessions de cette tablette ({@code TOKEN_EXPIRED}) et le client se reconnecte avec le
 * véhicule courant ; plus aucune proposition de l'ancien véhicule n'est livrée.
 *
 * <p>L1-DSP-02, message {@code RIDE_ASSIGNED} : course attribuée à la main par l'opérateur
 * ({@code assignRideManually}, transition {@code DISPATCH_OPERATEUR} → {@code ACCEPTEE} d'un opérateur). Même file, même
 * filtrage par véhicule que les propositions. {@code ManualAssignmentNotice} écoute {@link sn.fidju.ride.RideStatusChanged}
 * après la validation de la transaction d'attribution (qu'il ne peut donc pas annuler : un échec attrapé est journalisé et sans effet, sans reprise ; seul un arrêt du cœur avant la fin de l'écouteur le fait reprendre par le registre de publications, pendant une heure, l'envoi exigeant que la course soit encore {@code ACCEPTEE}), et lit la vue du chauffeur, dans une nouvelle transaction en lecture seule, par
 * {@link sn.fidju.ride.RideQueries#findForDriver} (sans {@code passenger.id}, ADR 0069) : {@code data} porte
 * {@code rideId}, {@code revision} (celle de cette vue), {@code assignedBy} ({@code userId}, {@code role}) et {@code ride}.
 * Envoyé après validation de la transaction, au seul chauffeur attribué et aux sessions de la tablette du véhicule ;
 * rien si l'attribution est refusée (404, 409), annulée, ou rejouée avec la même {@code Idempotency-Key} (aucune
 * transition, donc aucun événement). Pas encore : notification push du chauffeur (L1-NOT-01). Question ouverte, non tranchée : écarter un tricycle dont une alerte {@code OUT_OF_ZONE} est ouverte.
 *
 * <p>Dépend, par leur API publique, du module Courses ({@link sn.fidju.ride.RideStatusChanged},
 * {@link sn.fidju.ride.RideAssignment}, {@link sn.fidju.ride.RideQueries}), du module Chauffeurs
 * ({@link sn.fidju.driver.DriverAvailability}) et du module Suivi ({@link sn.fidju.tracking.PositionQueries},
 * {@link sn.fidju.tracking.RoutingService}), selon {@code docs/conception/evenements-modules.md}, section 2. Dépend aussi
 * du paquet technique partagé (identifiants, horloge). API publique : {@link sn.fidju.dispatch.DispatchSettingsService},
 * {@link sn.fidju.dispatch.DispatchSettings} et {@link sn.fidju.dispatch.DispatchOfferMade}.
 */
@ApplicationModule(displayName = "Attribution", allowedDependencies = {"ride", "driver", "tracking", "shared"})
package sn.fidju.dispatch;

import org.springframework.modulith.ApplicationModule;
