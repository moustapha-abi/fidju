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
 * <p>Ne dépend que du paquet technique partagé.
 */
@ApplicationModule(displayName = "Notifications", allowedDependencies = "shared")
package sn.fidju.notification;

import org.springframework.modulith.ApplicationModule;
