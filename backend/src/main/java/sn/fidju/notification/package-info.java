/**
 * Module Notifications : push FCM, SMS, gabarits en français seul (ADR 0057).
 *
 * <p>API publique : aucune classe. Le module implémente la SPI {@link sn.fidju.account.OtpSender} définie par le module
 * Comptes (envoi du code SMS de connexion, ADR 0010 : passagers seuls) ; l'adaptateur {@code SmsOtpSender} applique la
 * politique d'envoi des SMS réels {@code SmsSendPolicy} (liste fermée de numéros, plafond quotidien : ADR 0062,
 * décision 4) puis la passerelle {@code SmsGateway}, et traduit {@code SmsDeliveryException} (refus de la politique ou
 * panne du fournisseur) en {@link sn.fidju.account.OtpSendException}. Passerelle, politique, exception, gabarit du SMS
 * et alphabet restent en visibilité package. Le fournisseur SMS est LAfricaMobile (ADR 0061 et 0062) : son adaptateur
 * ({@code fidju.notification.sms.provider=lafricamobile}, paramètres {@code fidju.notification.sms.lafricamobile.*})
 * côtoie l'implémentation factice, qui n'envoie rien ({@code provider=fake}, valeur par défaut).
 *
 * <p>Dépend du paquet technique partagé et de l'API publique du module Comptes ({@code notification → account}, jamais
 * l'inverse : la SPI {@link sn.fidju.account.OtpSender} inverse la dépendance).
 */
@ApplicationModule(displayName = "Notifications", allowedDependencies = {"shared", "account"})
package sn.fidju.notification;

import org.springframework.modulith.ApplicationModule;
