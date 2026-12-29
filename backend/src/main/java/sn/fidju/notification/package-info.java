/**
 * Module Notifications : push FCM, SMS, gabarits en français seul (ADR 0057).
 *
 * <p>API publique : {@link sn.fidju.notification.SafetyEscalationSms} (SMS d'escalade d'une alerte de sécurité, voir
 * plus bas), avec son compte rendu {@link sn.fidju.notification.SafetyEscalationSms.Result}. Le module implémente la SPI {@link sn.fidju.account.OtpSender} définie par le module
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
 * package. Pas encore : durée de conservation des installations.
 *
 * <p>Notifications push des étapes (L1-NOT-01, partie 2) : l'écouteur {@code RideStepPush} reçoit {@link
 * sn.fidju.ride.RideStatusChanged} ; pour une course d'origine {@code APP} avec passager, {@code ACCEPTEE}, {@code
 * SUR_PLACE} et {@code TERMINEE} envoient un message à chaque installation de l'app passager, une seule fois par
 * {@code rideId} et {@code version} (table {@code ride_push_notifications}, migration V40). Texte fixe en français
 * ({@code notification/push-messages.properties}), sans donnée personnelle. Le port {@code PushSender} a trois
 * implémentations choisies par {@code fidju.notification.push.provider} : faux fournisseur ({@code fake}, profil {@code
 * dev} et tests), FCM HTTP v1 ({@code fcm}, compte de service hors du dépôt) et aucun envoi (défaut). Un jeton que FCM
 * déclare invalide supprime l'installation. Rien de cela n'est public.
 *
 * <p>Suppression du compte passager (L1-ACC-03) : {@code PassengerDeletionPushListener} reçoit {@link
 * sn.fidju.account.PassengerAccountDeactivated} et supprime les installations du compte ; un compte désactivé ne reçoit
 * plus de push ni de SMS de course et ne peut plus enregistrer d'installation
 * ({@link sn.fidju.account.ActivePassengerLock}). {@code NotificationPassengerDataEraser} implémente la SPI
 * {@link sn.fidju.account.PassengerDataEraser}.
 *
 * <p>SMS de secours (L1-NOT-01, partie 3) : quand le push d'une étape n'a atteint aucun appareil du passager (aucune
 * installation, jeton invalide, échec), {@code RideStepSms} envoie un SMS pour {@code ACCEPTEE} et {@code SUR_PLACE}
 * (jamais {@code TERMINEE}), au numéro lu par {@link sn.fidju.account.UserDirectory}, après {@code SmsSendPolicy} et par
 * {@code SmsGateway.sendRideStep}. Un SMS au plus par course et par étape (table {@code ride_sms_notifications},
 * migration V44). Textes dans {@code notification/sms-messages.properties}, sans accent ({@code SmsAlphabet}).
 *
 * <p>SMS d'escalade d'une alerte de sécurité non accusée (L1-SAF-01, partie 2b-2b) : le module {@code safety} décide de
 * l'échéance et des destinataires et appelle {@link sn.fidju.notification.SafetyEscalationSms#send} avec les numéros en
 * vigueur ; {@code SafetyEscalationSmsSender} envoie un SMS par numéro, après {@code SmsSendPolicy}, par
 * {@code SmsGateway.sendSafetyEscalation}, et rend le nombre de SMS remis et d'échecs, sans rien lever. Texte fixe,
 * {@code safety.escalation} et {@code safety.escalation.fleet} dans {@code notification/sms-messages.properties} : sans
 * accent ({@code SmsAlphabet}), sans position, sans nom, sans numéro de téléphone, sans identifiant de course ; seul le
 * numéro de flotte du tricycle peut y figurer, une fois contrôlé (alphabet, 160 caractères : sinon texte sans numéro). Aucun journal du numéro en clair ni du texte.
 *
 * <p>SMS au client d'une course saisie par l'opérateur (L1-RID-02 et L1-NOT-01, partie 4, issue #443) : l'écouteur
 * {@code RideCustomerSms} envoie les mêmes textes pour {@code ACCEPTEE} et {@code SUR_PLACE} d'une course d'origine
 * {@code OPERATEUR}, au numéro saisi par l'opérateur, lu par {@link sn.fidju.ride.RideQueries#findOperatorCustomerPhone}
 * (l'événement ne porte pas le numéro). Même registre {@code SmsFallbackLedger}, même politique d'envoi, mêmes garanties
 * (un SMS par course et par étape, jamais retenté, aucun effet sur la transition).
 *
 * <p>SMS du reçu (L1-PAY-04, partie 2) : l'écouteur {@code ReceiptSms} reçoit {@link
 * sn.fidju.payment.RideReceiptSmsRequested}, lit {@link sn.fidju.payment.ReceiptQueries} et envoie au numéro de la
 * course ({@link sn.fidju.ride.RideQueries#findReceiptRecipient}). {@code ReceiptSmsTexts} implémente
 * {@link sn.fidju.payment.ReceiptSmsChannel} : texte saisi par mode de paiement, sans valeur par défaut. Un SMS au plus
 * par demande (table {@code receipt_sms_notifications}, V71).
 *
 * <p>SMS du lien de partage du trajet (L1-RID-04) : {@code RideShareLinkSmsSender} implémente la SPI
 * {@link sn.fidju.ride.RideShareLinkSms} ; texte {@code fidju.notification.sms.share-link-text}, sans valeur par défaut.
 *
 * <p>Dépend du paquet technique partagé, de l'API publique du module Comptes ({@code notification → account}, jamais
 * l'inverse : la SPI {@link sn.fidju.account.OtpSender} inverse la dépendance) et de l'événement du module Courses
 * ({@code notification → ride}, {@link sn.fidju.ride.RideStatusChanged}). Les rôles de l'appelant des routes de jetons
 * push restent lus par leur nom d'autorité.
 */
@ApplicationModule(displayName = "Notifications", allowedDependencies = {"shared", "account", "ride", "payment"})
package sn.fidju.notification;

import org.springframework.modulith.ApplicationModule;
