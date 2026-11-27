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
 * <p>SMS de secours (L1-NOT-01, partie 3) : quand le push d'une étape n'a atteint aucun appareil du passager (aucune
 * installation, jeton invalide, échec), {@code RideStepSms} envoie un SMS pour {@code ACCEPTEE} et {@code SUR_PLACE}
 * (jamais {@code TERMINEE}), au numéro lu par {@link sn.fidju.account.UserDirectory}, après {@code SmsSendPolicy} et par
 * {@code SmsGateway.sendRideStep}. Un SMS au plus par course et par étape (table {@code ride_sms_notifications},
 * migration V44). Textes dans {@code notification/sms-messages.properties}, sans accent ({@code SmsAlphabet}).
 *
 * <p>SMS au client d'une course saisie par l'opérateur (L1-RID-02 et L1-NOT-01, partie 4, issue #443) : l'écouteur
 * {@code RideCustomerSms} envoie les mêmes textes pour {@code ACCEPTEE} et {@code SUR_PLACE} d'une course d'origine
 * {@code OPERATEUR}, au numéro saisi par l'opérateur, lu par {@link sn.fidju.ride.RideQueries#findOperatorCustomerPhone}
 * (l'événement ne porte pas le numéro). Même registre {@code SmsFallbackLedger}, même politique d'envoi, mêmes garanties
 * (jamais retenté, aucun effet sur la transition). Déduplication propre aux courses saisies par l'opérateur : le SMS
 * {@code ACCEPTEE} est envoyé à chaque transition vers cette étape, clé = version de l'événement (table
 * {@code ride_customer_sms_acceptances}, migration V49 ; décision du product owner titulaire du 28 novembre 2026), de
 * sorte qu'une réattribution renvoie un SMS et qu'un événement rejoué n'en envoie qu'un ; le SMS {@code SUR_PLACE} reste
 * limité à un par course (V44). Le SMS de secours des courses {@code APP} est inchangé (un par course et par étape).
 *
 * <p>Dépend du paquet technique partagé, de l'API publique du module Comptes ({@code notification → account}, jamais
 * l'inverse : la SPI {@link sn.fidju.account.OtpSender} inverse la dépendance) et de l'événement du module Courses
 * ({@code notification → ride}, {@link sn.fidju.ride.RideStatusChanged}). Les rôles de l'appelant des routes de jetons
 * push restent lus par leur nom d'autorité.
 */
@ApplicationModule(displayName = "Notifications", allowedDependencies = {"shared", "account", "ride"})
package sn.fidju.notification;

import org.springframework.modulith.ApplicationModule;
