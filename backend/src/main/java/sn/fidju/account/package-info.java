/**
 * Module Comptes : comptes, connexion par SMS, rôles.
 *
 * <p>API publique : liste des rôles {@link sn.fidju.account.Role} ; code SMS de connexion du passager
 * ({@link sn.fidju.account.OtpService}, {@link sn.fidju.account.OtpRequestCreated},
 * {@link sn.fidju.account.VerifiedPhoneNumber}, {@link sn.fidju.account.OtpException} et son code
 * {@link sn.fidju.account.OtpErrorCode}). Entités, dépôts et paramètres restent en visibilité package ; la
 * vérification des jetons est dans le sous-paquet interne {@code security}.
 *
 * <p>Envoie les SMS par l'API publique du module Notifications ({@link sn.fidju.notification.SmsGateway}).
 */
@ApplicationModule(displayName = "Comptes")
package sn.fidju.account;

import org.springframework.modulith.ApplicationModule;
