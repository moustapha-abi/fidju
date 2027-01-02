/**
 * Module Courses : courses, cycle de statuts, événements de course.
 *
 * <p>Réalisé : course hélée ({@code POST /api/v1/driver/hailed-rides}, L1-RID-03, partie 1), course saisie par
 * l'opérateur ({@code POST /api/v1/operator/rides}, L1-RID-02, partie 2), course commandée depuis l'app passager
 * ({@code POST /api/v1/rides}, {@code createPassengerRide}, L1-RID-01, partie « cœur » : compte du passager sur la
 * course, migration V39), annulation avec motif
 * ({@code POST /api/v1/rides/{rideId}/cancel}, L1-RID-04, partie 1), arrivée au point de prise en charge et démarrage
 * de la course par le chauffeur ({@code POST /api/v1/rides/{rideId}/arrive} et {@code POST /api/v1/rides/{rideId}/start},
 * L1-RID-04, partie 3a), fin de course par le chauffeur ({@code POST /api/v1/rides/{rideId}/complete}, L1-RID-04,
 * partie 3b : passage aussitôt à {@code PAYEE} si le montant dû est nul), consultation d'une course
 * ({@code GET /api/v1/rides/{rideId}}), journal de ses transitions ({@code GET /api/v1/rides/{rideId}/events}) et liste des
 * courses ({@code GET /api/v1/rides}), y compris en rôle {@code PASSENGER} (L1-RID-01, partie « lecture » : le passager
 * ne lit que les courses de son compte, en vue minimisée, et reçoit {@code 404} pour toute autre) ; bascule en dispatch
 * opérateur, file des demandes sans chauffeur ({@code GET /api/v1/dispatch/unassigned-rides}) et attribution manuelle
 * ({@code PUT /api/v1/dispatch/rides/{rideId}/assignment}) (L1-DSP-02, partie 1) ; liste des repères locaux
 * ({@code GET /api/v1/places/landmarks}, L1-RID-02, partie 4a : table {@code landmarks} en lecture seule, remplie par
 * la migration V20). Chaque transition de statut,
 * création comprise, écrit une ligne du journal des événements de course (table {@code ride_events}, en ajout seul),
 * publie {@link sn.fidju.ride.RideStatusChanged} et, après validation de la transaction, le message
 * {@code RIDE_STATUS_CHANGED} sur {@code /topic/fleet/rides} (L1-RID-04, {@code docs/api/websocket.md}, section 3.2 ;
 * {@link sn.fidju.ride.RideRealtimeMessages}). La destination d'une course hélée en cours ({@code setRideDropoff},
 * L1-RID-03) n'est pas une transition : ni ligne de journal ni {@link sn.fidju.ride.RideStatusChanged}, mais
 * {@code revision} avance et le message {@code RIDE_UPDATED} ({@code changes = ["dropoff"]}) part sur le même sujet.
 *
 * <p>API publique : l'événement {@link sn.fidju.ride.RideStatusChanged} et ses types ({@link sn.fidju.ride.RideStatus},
 * {@link sn.fidju.ride.RideOrigin}), selon {@code docs/conception/evenements-modules.md}, section 3.6 ; la bascule en
 * dispatch opérateur ({@link sn.fidju.ride.RideAssignment#handOverToOperator}) et l'attribution au chauffeur qui accepte une
 * proposition ({@link sn.fidju.ride.RideAssignment#assign}, {@code RECHERCHE} → {@code ACCEPTEE}, auteur le chauffeur,
 * L1-DSP-01, partie 4b), appelées par le module {@code dispatch} ;
 * la course à payer, verrouillée, et le passage à {@code PAYEE} sur un paiement réussi
 * ({@link sn.fidju.ride.RidePaymentUpdates}), appelés par le module {@code payment} dans sa transaction (L1-PAY-01,
 * partie 1 : prix final, heure du paiement et dernier paiement, colonnes de la migration V21) ; les courses
 * {@code TERMINEE} sans paiement réussi ({@link sn.fidju.ride.RideQueries#findUnpaidRides}), lues par le module
 * {@code payment} pour la liste « Courses non payées » ({@code listUnpaidRides}, L1-PAY-02, partie 1), dans la vue
 * {@code Ride} de {@code getRide} ; le statut et le départ d'une course
 * ({@link sn.fidju.ride.RideQueries#findSearch}, lus par le module {@code dispatch} pour chercher un chauffeur, L1-DSP-01,
 * partie 4a) ; ce qu'une proposition montre au chauffeur ({@link sn.fidju.ride.RideQueries#findOffered}) et la course
 * vue par son chauffeur ({@link sn.fidju.ride.RideQueries#findForDriver}, pour le rejeu d'une acceptation, partie 4b) ;
 * le statut et les personnes d'une course
 * ({@link sn.fidju.ride.RideQueries#findParties}, identifiants seulement), lus par le module {@code safety}
 * ({@code triggerSafetyAlert}, L1-SAF-01, partie 1 ; le compte passager y vaut {@code null} pour une course hélée ou
 * saisie par l'opérateur).
 * Implémente les SPI {@link sn.fidju.driver.DriverRideActivity} (course active d'un chauffeur) et
 * {@link sn.fidju.driver.ShiftRideStatistics} (courses d'un service pour son récapitulatif : terminées ou payées par
 * origine, annulées, terminées sans paiement réussi) du module Chauffeurs.
 * Implémente aussi la SPI {@link sn.fidju.tracking.VehiclePositionObserver} du module Suivi : {@code DRIVER_POSITION}
 * sur {@code /topic/rides/{rideId}/driver-position} (L1-RID-04, partie position du chauffeur), pour la course
 * {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE} du service qui envoie la position, avec le temps d'arrivée
 * estimé au départ ({@code pickupEtaSeconds}, {@link sn.fidju.tracking.RoutingService}) de {@code ACCEPTEE} à
 * {@code SUR_PLACE} seulement, {@code null} si l'itinéraire n'est pas calculable ; ni vitesse, ni précision, ni
 * identifiant du service ; rien avant l'acceptation, rien après la fin. Implémente enfin la SPI
 * {@link sn.fidju.account.RideRealtimeAccess} du module Comptes : autorisation de cet abonnement STOMP (le passager de
 * la course seulement, de {@code ACCEPTEE} à {@code EN_COURSE} ; le personnel du back-office pour toute course
 * existante ; pour {@code /topic/rides/{rideId}/status}, le passager de la course à tout statut). Publie enfin {@code RIDE_STATUS_CHANGED} et {@code RIDE_UPDATED} sur
 * {@code /topic/rides/{rideId}/status} (L1-RID-04, partie statut de la course), en même temps et dans le même message
 * que sur {@code /topic/fleet/rides} (même {@code messageId}), sous deux vues remises chacune aux seules sessions de sa
 * catégorie (back-office, passager : {@link sn.fidju.ride.RideRealtimeMessages}, section 3.4 de {@code websocket.md}) ; l'abonnement y est ouvert à
 * {@code OPERATOR}, {@code FLEET_MANAGER} et {@code SUPPORT} (toute course) et au passager de la course (sa course, à tout statut).
 * Dépôt, service, contrôleurs, règles, idempotence et corps de requête et de réponse restent en visibilité package.
 *
 * <p>Échéance du paiement mobile (L1-PAY-02, partie 4, migration V43) : à {@code completeRide}, une course dont le mode
 * prévu est mobile ({@code WAVE}, {@code ORANGE_MONEY}) et dont le montant dû n'est pas nul reçoit
 * {@code mobilePaymentDeadlineAt} = heure de fin de course + délai d'attente en vigueur à cet instant
 * ({@link sn.fidju.ride.RideRules#mobilePaymentDeadline}) ; sans délai saisi, elle reste {@code null}, et la première
 * saisie ne la pose jamais après coup. Le délai est lu par la SPI {@link sn.fidju.ride.MobilePaymentTimeouts}, que le
 * module {@code payment} implémente : {@code payment} dépend déjà de {@code ride}, la dépendance inverse est interdite,
 * donc l'interface vit dans {@code ride} (comme les SPI de {@code driver}) et aucun cycle n'apparaît.
 *
 * <p>Message {@code PAYMENT_TIMEOUT} (L1-PAY-02, partie 5, migration V51) : à l'échéance {@code mobilePaymentDeadlineAt}
 * d'une course {@code TERMINEE} sans paiement réussi, la tâche {@code PaymentTimeoutSchedule} (pause technique
 * {@code fidju.ride.payment-timeout.interval}, 5 s par défaut) fait émettre par {@code PaymentTimeoutEmission} un
 * message {@code PAYMENT_TIMEOUT} sur {@code /topic/fleet/rides} et {@code /topic/rides/{rideId}/status} (sous les deux
 * vues, back-office et passager), une seule fois par course : marqueur {@code ride_payment_timeouts} (clé primaire), course
 * verrouillée en {@code FOR UPDATE SKIP LOCKED}. La course n'est pas modifiée ({@code version} et {@code revision}
 * inchangées). Le statut de la dernière tentative de paiement ({@code lastPaymentStatus}) est lu par la SPI
 * {@link sn.fidju.ride.LastPaymentStatuses}, que {@code payment} implémente (même raison que
 * {@code MobilePaymentTimeouts}). Une course sans échéance n'émet rien.
 *
 * <p>L1-PAY-02, {@code PAYMENT_AWAITED} ({@code websocket.md}, section 3.4) : à la fin de course, après le
 * {@code RIDE_STATUS_CHANGED} vers {@code TERMINEE} et avec la même {@code revision}, {@code RideService#complete}
 * publie {@code PAYMENT_AWAITED} ({@code RideRealtimeMessages#paymentAwaited}) sur {@code /topic/rides/{rideId}/status}
 * seulement, dans la vue du back-office, pour toute course dont le montant dû n'est pas nul (espèces comprises, avec
 * {@code deadlineAt} à {@code null}) ; rien pour un montant dû nul, qui passe directement à {@code PAYEE}.
 *
 * <p>L1-PAY-02, {@code PAYMENT_RECEIVED} ({@code websocket.md}, section 3.4) : quand {@code RidePaymentUpdates#applySucceededPayment}
 * fait passer la course à {@code PAYEE}, {@code RideRealtimeMessages#paymentReceived} publie {@code PAYMENT_RECEIVED} sur
 * {@code /topic/rides/{rideId}/status} seulement, dans la vue du back-office, avant le {@code RIDE_STATUS_CHANGED} vers
 * {@code PAYEE} et à la même {@code revision}. Le module {@code payment} transmet le paiement
 * ({@code RidePaymentUpdates.PaymentMessage}, sans motif d'écart ni lien de paiement). Une course qui n'est pas
 * {@code TERMINEE} n'émet rien.
 *
 * <p>Chauffeur de la course (L1-RID-04, partie cœur ; issue #714, ADR 0033) : {@code Ride.driver} est lu dans
 * {@link sn.fidju.account.UserDirectory} par {@code RideDrivers}. Vue du back-office : {@code id}, {@code firstName},
 * {@code lastName}, jamais la note. Vue du passager de la course : {@code id}, {@code firstName} et {@code averageRating}
 * pendant {@code ACCEPTEE}, {@code SUR_PLACE} et {@code EN_COURSE} seulement, jamais le nom de famille ni le numéro à
 * appeler ; la note est lue par l'API publique du module Chauffeurs ({@link sn.fidju.driver.DriverRatings#averageAt},
 * le calcul de {@code listDrivers}), {@code null} sous le seuil. {@code null} pour le chauffeur, pour une course sans
 * chauffeur, pour un chauffeur inconnu de l'annuaire et, pour le passager, dans tout autre statut.
 *
 * <p>Partage du trajet (L1-RID-04, partie 1 ; issue #822) : {@code POST /api/v1/rides/{rideId}/share-links}
 * ({@code createRideShareLink}, table {@code ride_share_links}, V72). Le SMS au proche passe par la SPI
 * {@link sn.fidju.ride.RideShareLinkSms}, que {@code notification} implémente. Suivi public par le lien :
 * {@code GET /api/v1/shared-rides/{shareToken}} ({@code getSharedRide}), sans jeton d'accès ; arrêt à {@code expiresAt},
 * 15 minutes après {@code TERMINEE} ou {@code ANNULEE}, et dès la demande de suppression du compte du passager
 * ({@link sn.fidju.account.PassengerDeletionRequests}) ; position du service de la course lue par
 * {@link sn.fidju.tracking.PositionQueries} ; jeton retiré du chemin avant tout journal.
 *
 * <p>Réalisé aussi : effacement à l'échéance des données d'un compte passager ({@code RidePassengerDataEraser}, SPI
 * {@link sn.fidju.account.PassengerDataEraser}, L1-ACC-03) : courses et événements détachés du compte, liens de partage
 * supprimés, réponses mémorisées supprimées ou expurgées.
 *
 * <p>Pas encore : messages à l'abonné du chauffeur proposé (L1-DSP-01, suite), SMS au
 * client et notification du chauffeur attribué (L1-NOT-01), autres messages WebSocket ({@code PAYMENT_STATUS_CHANGED}, vues du passager et du chauffeur
 * sur {@code /topic/rides/{rideId}/status}), information du passager et du chauffeur
 * à chaque transition, autres transitions, code promotionnel sur le reçu (L1-PAY-04), autres
 * lectures de l'API publique {@code RideQueries} (données du reçu, contact du client), recherche
 * de lieux ({@code searchPlaces}, qui attend le géocodeur auto-hébergé), contrôle du
 * {@code landmarkId} d'un lieu de course.
 *
 * <p>Dépend, par leur API publique, des modules Comptes (rôles du contrat), Chauffeurs ({@code ShiftQueries} : service
 * ouvert, verrouillé ; {@code DriverAvailability} : chauffeur disponible, verrouillé ; {@code DriverRatings} : note moyenne), Flotte (résumé du véhicule),
 * Tarification (tarif en vigueur, ADR 0007 ; contrôle d'une estimation, {@code PriceEstimates} ; usages des codes
 * promotionnels, {@code PromoCodeRedemptions}) et Suivi (zone de
 * service), et du paquet technique partagé ({@code docs/conception/evenements-modules.md}, section 2).
 */
@ApplicationModule(
        displayName = "Courses",
        allowedDependencies = {"shared", "account", "driver", "fleet", "pricing", "tracking"})
package sn.fidju.ride;

import org.springframework.modulith.ApplicationModule;
