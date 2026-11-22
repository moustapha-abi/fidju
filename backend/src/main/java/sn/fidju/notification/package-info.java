/**
 * Module Notifications : push FCM, SMS, gabarits en français seul (ADR 0057).
 *
 * <p>API publique : passerelle SMS {@link sn.fidju.notification.SmsGateway} et le code qu'elle transporte
 * ({@link sn.fidju.notification.LoginCode}), politique d'envoi des SMS réels
 * {@link sn.fidju.notification.SmsSendPolicy} (liste fermée de numéros, plafond quotidien : ADR 0062, décision 4) et
 * {@link sn.fidju.notification.SmsDeliveryException}. Le fournisseur SMS est LAfricaMobile (ADR 0061 et 0062) : son
 * adaptateur ({@code fidju.notification.sms.provider=lafricamobile}, paramètres {@code
 * fidju.notification.sms.lafricamobile.*}) côtoie l'implémentation factice, qui n'envoie rien ({@code provider=fake},
 * valeur par défaut).
 *
 * <p>Jetons push (L1-NOT-01, partie 1, issue #372) : {@code PUT} et {@code DELETE
 * /api/v1/notifications/devices/{installationId}} ({@code registerPushDevice}, {@code unregisterPushDevice}), rôles
 * {@code PASSENGER} et {@code DRIVER}, {@code Idempotency-Key} obligatoire (table {@code notification_idempotent_requests},
 * migration V35, conservation de 30 jours). Une installation est rattachée à un seul compte (table {@code push_devices}) ;
 * une installation d'un autre compte n'est reprise qu'avec le jeton déjà enregistré (sinon {@code 409}) ; le jeton FCM n'est jamais renvoyé ni journalisé. Contrôleur, service, règles et idempotence restent en visibilité
 * package. Pas encore : envoi des notifications FCM et SMS de secours (partie 2), durée de conservation des installations.
 *
 * <p>Ne dépend que du paquet technique partagé : le module Comptes dépend de celui-ci (envoi du code SMS), donc les rôles
 * de l'appelant sont lus par leur nom d'autorité, sans l'énumération de {@code account}.
 */
@ApplicationModule(displayName = "Notifications", allowedDependencies = "shared")
package sn.fidju.notification;

import org.springframework.modulith.ApplicationModule;
