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
 * <p>Jetons push (L1-NOT-01, partie 1, issue #372) : {@code PUT} et {@code DELETE
 * /api/v1/notifications/devices/{installationId}} ({@code registerPushDevice}, {@code unregisterPushDevice}), rôles
 * {@code PASSENGER} et {@code DRIVER}, {@code Idempotency-Key} obligatoire (table {@code notification_idempotent_requests},
 * migration V35, conservation de 30 jours). Une installation est rattachée à un seul compte (table {@code push_devices}) ;
 * une installation d'un autre compte n'est reprise qu'avec le jeton déjà enregistré (sinon {@code 409}) ; le jeton FCM n'est jamais renvoyé ni journalisé. Contrôleur, service, règles et idempotence restent en visibilité
 * package. Pas encore : envoi des notifications FCM et SMS de secours (partie 2), durée de conservation des installations.
 *
 * <p>Dépend du paquet technique partagé et de l'API publique du module Comptes ({@code notification → account}, jamais
 * l'inverse : la SPI {@link sn.fidju.account.OtpSender} inverse la dépendance). Les rôles de l'appelant
 * des routes de jetons push restent lus par leur nom d'autorité.
 */
@ApplicationModule(displayName = "Notifications", allowedDependencies = {"shared", "account"})
package sn.fidju.notification;

import org.springframework.modulith.ApplicationModule;
