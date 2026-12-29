import 'package:fidju_shared/fidju_shared.dart';

import '../features/alert/alert_gateway.dart' show triggerSafetyAlertOperation;

/// Réglages de la file locale du téléphone passager : seul endroit de l'app où ils sont
/// écrits (`passengerOutboxOverrides` les fournit à `outboxConfigProvider`).
///
/// Mêmes valeurs que l'app chauffeur (`chauffeurOutboxConfig`). Elles sont décidées : âge
/// maximal 72 heures (ADR 0014, arbitrage 1) ; rythme des renvois choisi par le product owner
/// titulaire le 16 décembre 2026 (#678, question 2, réponse « A » de « 678 A A ») :
///
/// - [OutboxConfig.baseBackoff], 5 s : attente avant le deuxième essai ; le retour du réseau
///   relance de toute façon la file sans attendre.
/// - [OutboxConfig.maxBackoff], 5 min : plafond de l'attente doublée à chaque échec.
/// - [OutboxConfig.defaultRetryAfter], 30 s : attente quand le cœur répond 409
///   (`IDEMPOTENCY_REQUEST_IN_PROGRESS`) ou 429 sans `Retry-After`.
/// - [OutboxConfig.cycleInterval], 30 s : cycles réguliers de la file, en filet.
///
/// [OutboxConfig.independentOperations] : l'alerte de sécurité (`triggerSafetyAlert`) est
/// déclarée indépendante comme côté chauffeur, pour qu'aucune action plus ancienne retenue
/// (la demande du reçu par SMS, `sendRideReceiptSms`) ne la fasse attendre. Sa clé, son
/// compte, son âge maximal et ses règles d'erreur sont ceux de la file.
///
/// [OutboxConfig.finalOnRateLimit] : la demande du reçu par SMS n'est pas renvoyée après un
/// `429` (limite par course ou envoi fermé) ; le passager la refait lui-même (choix 1 A du
/// titulaire sur la PR #865, 29 décembre 2026).
const OutboxConfig passengerOutboxConfig = OutboxConfig(
  maxAge: Duration(hours: 72),
  baseBackoff: Duration(seconds: 5),
  maxBackoff: Duration(minutes: 5),
  defaultRetryAfter: Duration(seconds: 30),
  cycleInterval: Duration(seconds: 30),
  independentOperations: <ApiOperation>[triggerSafetyAlertOperation],
  finalOnRateLimit: <ApiOperation>[ApiOperation.sendRideReceiptSms],
);
