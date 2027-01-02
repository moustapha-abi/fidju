/**
 * Module Sécurité : bouton d'alerte, notation, signalements.
 *
 * <p>Réalisé : déclenchement d'une alerte de sécurité par le passager ou le chauffeur d'une course active
 * ({@code POST /api/v1/safety/alerts}, {@code triggerSafetyAlert}, L1-SAF-01, partie 1, issue #291). Le module porte la
 * route et la règle (course {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE}, appelant passager de la course ou
 * chauffeur attribué), l'idempotence ({@code safety_idempotent_requests}, migration V31, conservation de 30 jours) ; il
 * ne tient pas le registre des alertes : l'alerte {@code SAFETY} est créée dans le module Suivi, qui la publie sur
 * {@code /topic/alerts}, la sert à {@code listAlerts} et {@code getAlert} et reçoit son accusé de réception.
 *
 * <p>Alerte de sécurité gardée (ADR 0093) : la création d'une alerte par le chauffeur, et le rejeu idempotent d'un
 * succès, ferment l'alerte {@code HELD_SAFETY_ALERT} en cours de son téléphone ({@link
 * sn.fidju.tracking.AlertRegistry#closeHeldSafetyAlert}).
 *
 * <p>Réalisé aussi : notation d'une course par son passager et par son chauffeur ({@code POST /api/v1/safety/ratings},
 * {@code rateRide}, L1-SAF-02, partie 1, issue #421 ; table {@code ratings}, migration V42). Le passager note le chauffeur
 * attribué, le chauffeur attribué note le passager, une fois par auteur et par course, une fois la course {@code TERMINEE}
 * ou {@code PAYEE} ; l'idempotence réutilise {@code safety_idempotent_requests} ; l'heure est celle du serveur. Le module
 * implémente la SPI {@link sn.fidju.driver.DriverRatingProvider} du module Chauffeurs ({@code DriverRatingTotals}) : pour
 * un chauffeur et une fenêtre, le nombre et la somme des notes reçues des passagers, rien d'autre ; la fenêtre, le seuil
 * et l'arrondi (ADR 0033) sont appliqués par le module Chauffeurs. Durée de conservation des notes :
 * {@code fidju.safety.ratings.retention} (12 mois), comparée à la fenêtre au démarrage ({@code SafetyRatingRetention}). Purge des notes et de leurs commentaires 12 mois après leur enregistrement, par une passe
 * chaque nuit à minuit dans le fuseau métier ({@code SafetyRatingPurge}, L1-SAF-02, partie 3 ; ADR 0033).
 *
 * <p>Réalisé aussi : signalement d'un problème après la course ({@code POST /api/v1/safety/reports},
 * {@code reportRideIssue}, L1-SAF-02, partie 4, issue #421 ; table {@code ride_reports}, migration V49). Le passager
 * de la course signale un problème sur la course ou le chauffeur, le chauffeur attribué signale le passager (mêmes
 * contrôles d'appartenance que {@code rateRide} : {@code 404} pour toute autre personne), une fois la course
 * {@code TERMINEE}, {@code PAYEE} ou {@code ANNULEE} après attribution d'un chauffeur ({@code 409 RIDE_NOT_FINISHED}
 * sinon) ; description de 1 à 2000 caractères, jamais journalisée ; le nombre de signalements par course et par auteur
 * n'est pas limité ; l'idempotence réutilise {@code safety_idempotent_requests} ; l'heure est celle du serveur. Le
 * traitement par le support relève du lot 2. Purge des signalements 12 mois après leur dépôt, par la même passe de minuit
 * que les notes ({@code SafetyRatingPurge}, même durée {@code fidju.safety.ratings.retention}).
 *
 * <p>Dépend, par leur API publique seulement ({@code docs/conception/evenements-modules.md}, section 2), du module Courses
 * ({@link sn.fidju.ride.RideQueries#findParties} : statut, passager, chauffeur, véhicule de la course), du module Suivi
 * ({@link sn.fidju.tracking.AlertRegistry#openSafetyAlert}, {@link sn.fidju.tracking.AlertEscalations}), du module
 * Notifications ({@link sn.fidju.notification.SafetyEscalationSms}) et du module Comptes (rôles du contrat), du module Chauffeurs
 * (SPI {@link sn.fidju.driver.DriverRatingProvider} et règle {@link sn.fidju.driver.DriverRatingPolicy}) ; du paquet technique
 * partagé (tablette appelante, identifiants). Contrôleur, service, règles, idempotence et corps de requête restent en
 * visibilité package.
 *
 * <p>Minimisation (issue #59, constat C25) : l'alerte ne porte que des identifiants de compte et le prénom du passager,
 * relu dans l'annuaire à chaque lecture ; aucun nom de famille, aucun numéro ; la position est celle que l'appareil
 * envoie au déclenchement (la position suivie ensuite est celle de la tablette) ; les journaux ne montrent ni position,
 * ni nom, ni numéro.
 *
 * <p>Réalisé aussi : paramètres d'escalade des alertes ({@code GET} et {@code PUT /api/v1/admin/safety/settings},
 * {@code getSafetySettings}, {@code updateSafetySettings}, L1-SAF-01, partie 2b-1 ; tables
 * {@code safety_escalation_settings} et {@code safety_escalation_settings_changes}, migration V46). Délai sans accusé
 * de réception et de 1 à 3 numéros destinataires, sans doublon, remplacés ensemble ; {@code 404 SAFETY_SETTINGS_NOT_SET}
 * tant que rien n'est saisi, aucune valeur par défaut ; lecture pour {@code OPERATOR} et {@code ADMIN}, modification
 * pour {@code ADMIN} seul ; journal de chaque modification (auteur, heure UTC, délais, nombres de numéros, numéros
 * masqués seulement), exposé par aucune route ; idempotence facultative par {@code Idempotency-Key}. Les numéros sont
 * une donnée personnelle : jamais en clair dans un journal, un message d'erreur ou le journal des modifications. Le
 * module en offre la lecture à la suite, {@link sn.fidju.safety.SafetyEscalationSettingsService#current()}, que lit la
 * tâche d'envoi du SMS d'escalade.
 *
 * <p>Réalisé aussi : SMS d'escalade d'une alerte non accusée (L1-SAF-01, parties 2b-2a et 2b-2b ; tables
 * {@code safety_alert_escalations}, V47, et {@code safety_alert_escalation_outcomes}, V48 ; colonne
 * {@code alerts.escalated_by_sms_at}, V48). L'échéance est fixée à la création de l'alerte (création + délai en vigueur) ;
 * une tâche planifiée ({@code SafetyEscalationRunner}, cadence {@code fidju.safety.escalation.poll-interval}, 10 secondes
 * par défaut) traite les échéances passées sans issue, y compris très en retard : l'alerte encore ouverte reçoit le SMS
 * d'escalade, envoyé par le module Notifications ({@link sn.fidju.notification.SafetyEscalationSms}) aux numéros en
 * vigueur au moment de l'envoi, puis le module Suivi pose {@code escalatedBySmsAt}
 * ({@link sn.fidju.tracking.AlertEscalations}) et publie {@code ALERT_UPDATED} ; une alerte accusée ou fermée à
 * l'échéance ne reçoit rien. Un seul envoi par alerte, même avec plusieurs instances (verrou de ligne de l'alerte).
 *
 * <p>Réalisé aussi : effacement à l'échéance des données d'un compte passager ({@code SafetyPassengerDataEraser}, SPI
 * {@link sn.fidju.account.PassengerDataEraser}, L1-ACC-03) : notes, signalements et alertes détachés du compte,
 * commentaires effacés, réponses mémorisées supprimées ou expurgées.
 *
 * <p>Pas encore (parties suivantes de L1-SAF-01 et questions ouvertes de l'issue #291) : compte rendu structuré de
 * l'alerte, durée de conservation des alertes {@code SAFETY} ;
 * {@code PassengerRatingProvider}.
 */
@ApplicationModule(
        displayName = "Sécurité",
        allowedDependencies = {"shared", "account", "driver", "ride", "tracking", "notification"})
package sn.fidju.safety;

import org.springframework.modulith.ApplicationModule;
