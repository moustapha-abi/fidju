/**
 * Module Comptes : comptes, connexion par SMS, rôles.
 *
 * <p>API publique : liste des rôles {@link sn.fidju.account.Role} ; code SMS de connexion du passager
 * ({@link sn.fidju.account.OtpService}, {@link sn.fidju.account.OtpRequestCreated},
 * {@link sn.fidju.account.VerifiedPhoneNumber}, {@link sn.fidju.account.OtpException} et son code
 * {@link sn.fidju.account.OtpErrorCode}) ; SPI {@link sn.fidju.account.DriverOwnRatingProvider} (note du chauffeur dans
 * son propre profil, {@code getMyProfile}), implémentée par le module Chauffeurs ; {@link sn.fidju.account.PassengerLoginAvailability} (un émetteur de jetons du
 * passager est-il configuré ? lu par la sécurité pour garder {@code verifyOtp} fermée sans clé de signature du ticket) ; annuaire des comptes {@link sn.fidju.account.UserDirectory} et
 * {@link sn.fidju.account.DirectoryUser} (L1-ACC-02), avec la liste des comptes chauffeurs triée par nom
 * ({@link sn.fidju.account.UserDirectory#findDriversByName}, {@link sn.fidju.account.DriverSelection}), lue par le
 * module Chauffeurs pour {@code listDrivers} (L1-DSP-02) ; SPI {@link sn.fidju.account.AccountDeactivationGuard}
 * (chauffeur en course, refus de sa désactivation par {@code 409 RIDE_IN_PROGRESS}), implémentée par le module
 * Chauffeurs ; suppression du compte passager (L1-ACC-03) : événement {@link sn.fidju.account.PassengerAccountDeactivated},
 * SPI {@link sn.fidju.account.PassengerDeletionGuard} (course qui bloque la suppression), implémentée par le module
 * Courses, événement {@link sn.fidju.account.PassengerAccountErased} et SPI {@link sn.fidju.account.PassengerDataEraser}
 * (effacement à l'échéance des données tenues par les autres modules, implémentée par {@code ride}, {@code safety}, {@code notification}, {@code pricing} et {@code payment} ; si l'une manque, le cœur refuse de démarrer avec l'effacement ouvert), et {@link sn.fidju.account.ActivePassengerLock} (commande d'une course sérialisée avec la suppression,
 * {@link sn.fidju.account.PassengerAccountDisabledException}) ; SPI {@link sn.fidju.account.RideRealtimeAccess} (course lue à chaque abonnement STOMP à
 * {@code /topic/rides/{rideId}/driver-position} : passager de la course et statut, existence de la course pour le
 * back-office ; pour {@code /topic/rides/{rideId}/status}, existence de la course pour le back-office et passager de la course, à tout statut, avec la catégorie de l'abonnement fixée à l'abonnement), implémentée par le module Courses, qui tient les courses ; SPI {@link sn.fidju.account.OtpSender} (envoi du code de connexion, avec {@link sn.fidju.account.LoginCode}
 * et {@link sn.fidju.account.OtpSendException}), implémentée par le module Notifications. Entités, dépôts, paramètres, routes d'administration des comptes
 * et client d'administration Keycloak restent en visibilité package ; la vérification des jetons est dans le
 * sous-paquet interne {@code security}.
 *
 * <p>N'importe aucune classe du module Notifications : le code part par la SPI {@link sn.fidju.account.OtpSender}, y
 * compris le refus de la politique d'envoi des SMS réels (ADR 0062, décision 4), traduit en {@link
 * sn.fidju.account.OtpSendException}.
 *
 * <p>La sécurité ({@code security}, contrôles d'entrée des jetons {@code DRIVER} et {@code TABLET}, ADR 0040) lit la
 * fiche de la tablette appelante par l'API publique du module Flotte ({@link sn.fidju.fleet.TabletDirectory},
 * {@link sn.fidju.fleet.TabletIdentity}), jamais par ses classes internes ; elle pose la tablette admise sur la requête
 * ({@link sn.fidju.shared.CallingTablet}). Elle contrôle aussi les trames STOMP reçues ({@code docs/api/websocket.md},
 * sections 1 et 4) : jeton à la trame {@code CONNECT}, mêmes contrôles que l'API REST, autorisation de chaque
 * {@code SUBSCRIBE}, refus de toute trame {@code SEND}. Elle refuse enfin, sur l'API REST comme à la trame
 * {@code CONNECT}, le jeton d'un compte désactivé ({@code 403 ACCOUNT_DISABLED}), d'après l'annuaire du module relu à
 * chaque requête, et à chaque trame {@code SUBSCRIBE}. Elle tient le registre des sessions STOMP ouvertes par compte
 * ({@code security.AccountSessions}, interne au module) : la désactivation d'un compte et la modification de ses rôles
 * ferment ses sessions, après la validation (ou la fin) de la transaction.
 */
@ApplicationModule(displayName = "Comptes")
package sn.fidju.account;

import org.springframework.modulith.ApplicationModule;
