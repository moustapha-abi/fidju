/**
 * Module Notifications : push FCM, SMS, gabarits FR et WO.
 *
 * <p>API publique : passerelle SMS {@link sn.fidju.notification.SmsGateway} et le code qu'elle transporte
 * ({@link sn.fidju.notification.LoginCode}). Aucun fournisseur SMS réel n'est encore choisi (action humaine L0-H9) :
 * seule l'implémentation factice, qui n'envoie rien, existe ({@code fidju.notification.sms.provider=fake}, valeur
 * par défaut).
 *
 * <p>Ne dépend que du paquet technique partagé.
 */
@ApplicationModule(displayName = "Notifications", allowedDependencies = "shared")
package sn.fidju.notification;

import org.springframework.modulith.ApplicationModule;
