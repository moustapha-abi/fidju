/**
 * Module Comptes : comptes, connexion par SMS, rôles.
 *
 * <p>API publique : liste des rôles {@link sn.fidju.account.Role} ; code SMS de connexion du passager
 * ({@link sn.fidju.account.OtpService}, {@link sn.fidju.account.OtpRequestCreated},
 * {@link sn.fidju.account.VerifiedPhoneNumber}, {@link sn.fidju.account.OtpException} et son code
 * {@link sn.fidju.account.OtpErrorCode}) ; annuaire des comptes {@link sn.fidju.account.UserDirectory} et
 * {@link sn.fidju.account.DirectoryUser} (L1-ACC-02). Entités, dépôts, paramètres, routes d'administration des comptes
 * et client d'administration Keycloak restent en visibilité package ; la vérification des jetons est dans le
 * sous-paquet interne {@code security}.
 *
 * <p>Envoie les SMS par l'API publique du module Notifications ({@link sn.fidju.notification.SmsGateway}).
 */
@ApplicationModule(displayName = "Comptes")
package sn.fidju.account;

import org.springframework.modulith.ApplicationModule;
