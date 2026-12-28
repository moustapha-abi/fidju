import 'package:fidju_shared/fidju_shared.dart';

import '../features/alert/alert_gateway.dart' show triggerSafetyAlertOperation;

/// Réglages de la file locale du téléphone chauffeur : seul endroit de l'app où ils
/// sont écrits (`outboxConfigProvider` les lit par `chauffeurAppOverrides`).
///
/// VALEURS PROPOSÉES, EN ATTENTE DE LA DÉCISION DU PRODUCT OWNER (issue #674, question 2).
/// Seul l'âge maximal est décidé : 72 heures (ADR 0014, arbitrage 1). Les autres valeurs
/// sont des choix de prudence, à confirmer ou à remplacer ici, sans autre changement :
///
/// - [OutboxConfig.baseBackoff], 5 s : attente avant le deuxième essai après une coupure
///   ou une panne du cœur. Assez courte pour qu'un tunnel ou un trou de réseau de quelques
///   secondes ne retarde pas l'encaissement ; le retour du réseau relance de toute façon
///   la file sans attendre (`OutboxRunner`, `force`).
/// - [OutboxConfig.maxBackoff], 5 min : plafond de l'attente doublée à chaque échec (5 s,
///   10 s, 20 s ... 5 min). Au-delà, un chauffeur croirait l'action perdue ; en deçà, huit
///   téléphones insistant sur un cœur en panne le chargeraient inutilement.
/// - [OutboxConfig.defaultRetryAfter], 30 s : attente quand le cœur répond 409
///   (`IDEMPOTENCY_REQUEST_IN_PROGRESS`, première requête encore en cours) ou 429 sans
///   `Retry-After`. Laisse à la première requête le temps de finir sans rester muet.
/// - [OutboxConfig.cycleInterval], 30 s : intervalle des cycles réguliers de la file, en
///   filet quand ni le réseau ni une connexion ne la relancent. Un cycle ne lit que la base
///   locale tant que rien n'est dû ; le coût en batterie est négligeable.
///
/// [OutboxConfig.independentOperations] : l'alerte de sécurité (`triggerSafetyAlert`) n'attend pas
/// les actions de course créées avant elle (retenues par un 503, un 429, une coupure), mais les
/// actions créées après elle l'attendent : une fin de course ne double jamais une alerte en échec.
/// Sa clé, son compte, son âge maximal et ses règles d'erreur sont ceux de la file.
///
/// [OutboxConfig.countExpiredHeldActions] : les actions gardées supprimées à 72 heures sont
/// comptées pour le signalement au gestionnaire de flotte (ADR 0092).
///
/// Le suivi des positions (`positionTrackerProvider`) reprend les mêmes attentes et le
/// même âge maximal quand il sera branché.
const OutboxConfig chauffeurOutboxConfig = OutboxConfig(
  maxAge: Duration(hours: 72),
  baseBackoff: Duration(seconds: 5),
  maxBackoff: Duration(minutes: 5),
  defaultRetryAfter: Duration(seconds: 30),
  cycleInterval: Duration(seconds: 30),
  independentOperations: <ApiOperation>[triggerSafetyAlertOperation],
  countExpiredHeldActions: true,
);
