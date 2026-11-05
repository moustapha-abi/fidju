/**
 * Module Comptes : comptes, connexion par SMS, rôles.
 *
 * <p>API publique : liste des rôles {@link sn.fidju.account.Role} ; code SMS de connexion du passager
 * ({@link sn.fidju.account.OtpService}, {@link sn.fidju.account.OtpRequestCreated},
 * {@link sn.fidju.account.VerifiedPhoneNumber}, {@link sn.fidju.account.OtpException} et son code
 * {@link sn.fidju.account.OtpErrorCode}) ; annuaire des comptes {@link sn.fidju.account.UserDirectory} et
 * {@link sn.fidju.account.DirectoryUser} (L1-ACC-02), avec la liste des comptes chauffeurs triée par nom
 * ({@link sn.fidju.account.UserDirectory#findDriversByName}, {@link sn.fidju.account.DriverSelection}), lue par le
 * module Chauffeurs pour {@code listDrivers} (L1-DSP-02). Entités, dépôts, paramètres, routes d'administration des comptes
 * et client d'administration Keycloak restent en visibilité package ; la vérification des jetons est dans le
 * sous-paquet interne {@code security}.
 *
 * <p>Envoie les SMS par l'API publique du module Notifications ({@link sn.fidju.notification.SmsGateway}).
 *
 * <p>La sécurité ({@code security}, contrôles d'entrée des jetons {@code DRIVER} et {@code TABLET}, ADR 0040) lit la
 * fiche de la tablette appelante par l'API publique du module Flotte ({@link sn.fidju.fleet.TabletDirectory},
 * {@link sn.fidju.fleet.TabletIdentity}), jamais par ses classes internes ; elle pose la tablette admise sur la requête
 * ({@link sn.fidju.shared.CallingTablet}).
 */
@ApplicationModule(displayName = "Comptes")
package sn.fidju.account;

import org.springframework.modulith.ApplicationModule;
