import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'alert_gateway.dart';
import 'alert_models.dart';

/// Alerte gardée dans la file locale, lue pour l'écran et le suivi.
class PendingAlert {
  const PendingAlert({required this.idempotencyKey, required this.rideId, required this.createdAt});

  final String idempotencyKey;
  final String rideId;

  /// Heure de mise en file (UTC).
  final DateTime createdAt;
}

/// Résultat définitif d'une alerte de la file : [AlertSent] ou [AlertRefused].
class AlertOutcome {
  const AlertOutcome(this.idempotencyKey, this.result);

  final String idempotencyKey;
  final AlertResult result;
}

/// Alerte du passager par la file locale (ADR 0014, point 4) : elle y est enregistrée avec sa
/// clé d'idempotence AVANT tout envoi, puis la file l'envoie, au premier essai comme aux
/// suivants, avec cette même clé. Aucun envoi direct à côté, donc une seule alerte par geste.
/// Remplaçable en test ([alertQueueProvider]).
abstract interface class AlertQueue {
  /// Demande l'alerte de la course [rideId]. Si une alerte de cette course est déjà dans la
  /// file (double toucher, redémarrage, réponse perdue), elle est rendue telle quelle
  /// ([AlertQueued], même clé) : aucune seconde alerte n'est créée. Ne lève pas pour une
  /// coupure ou un refus : ils sont rendus par [AlertResult].
  Future<AlertResult> send(String rideId);

  /// Alertes gardées dans la file du compte courant (premier envoi de la liste aussitôt à
  /// l'abonnement). Celles d'un autre compte et celles mises à l'écart n'y figurent pas.
  Stream<List<PendingAlert>> watchPending();

  /// Résultats définitifs des alertes de la file (ceux des autres actions sont écartés).
  Stream<AlertOutcome> get outcomes;

  /// Relance tout de suite l'envoi des alertes gardées, avec leur clé ; un `Retry-After` reçu
  /// du cœur reste respecté. Ne lève pas.
  Future<void> retryNow();

  /// Vrai si une alerte mise en file à [createdAt] a dépassé l'âge maximal de la file.
  bool isExpired(DateTime createdAt);
}

/// Vrai si [action] est une alerte de sécurité de la file.
bool isAlertAction(OutboxPendingAction action) =>
    action.method == triggerSafetyAlertOperation.method &&
    action.path == triggerSafetyAlertOperation.path;

/// [AlertQueue] du socle : file locale de la session. Le corps de l'alerte ne porte que
/// `rideId` (la position n'est pas jointe).
class OutboxAlertQueue implements AlertQueue {
  const OutboxAlertQueue({required this.outbox, required this.maxAge, required this.now});

  final OutboxRepository outbox;

  /// Âge maximal d'une action de la file (`OutboxConfig.maxAge`).
  final Duration maxAge;
  final DateTime Function() now;

  @override
  Future<AlertResult> send(String rideId) async {
    // Une alerte de cette course déjà dans la file : retrouvée, jamais recréée. Une lecture
    // qui échoue lève : l'appelant n'affirme rien.
    final String? existing = await outbox.pendingKeyForBody(
      triggerSafetyAlertOperation,
      bodyMatches: (Object? body) => body is Map<String, Object?> && body['rideId'] == rideId,
    );
    if (existing != null) {
      unawaited(retryNow());
      return AlertQueued(existing);
    }
    final EnqueueResult result;
    try {
      result = await outbox.enqueue(
        operation: triggerSafetyAlertOperation,
        body: <String, Object>{'rideId': rideId},
      );
    } on OutboxRefusedException {
      // Aucune session ouverte (ou expirée) : rien n'est enregistré ni envoyé.
      return const AlertRefused(AlertFailure.sessionRequired);
    }
    return switch (result) {
      Sent(:final ApiResponse response) => _sent(response),
      Rejected(:final ApiProblem problem) => AlertRefused(alertFailureFromProblem(problem)),
      Queued(:final String? idempotencyKey) => AlertQueued(idempotencyKey),
    };
  }

  // Seul `201` dit que l'alerte existe : jamais « envoyée » sans lui.
  static AlertResult _sent(ApiResponse response) =>
      response.status == 201 ? const AlertSent() : const AlertUnconfirmed();

  @override
  Future<void> retryNow() async {
    try {
      await outbox.retryIndependentNow();
    } on Object {
      // La file reste maîtresse de ses essais : rien n'est affirmé ici.
    }
  }

  @override
  Stream<List<PendingAlert>> watchPending() => outbox.watchPendingActions().map(
    (List<OutboxPendingAction> actions) => <PendingAlert>[
      for (final OutboxPendingAction action in actions)
        if (isAlertAction(action)) ?_pendingOf(action),
    ],
  );

  /// Une alerte sans course lisible ne compte pas : rien n'est deviné.
  static PendingAlert? _pendingOf(OutboxPendingAction action) {
    final Object? body = action.body;
    if (body is! Map<String, Object?>) return null;
    final Object? rideId = body['rideId'];
    if (rideId is! String || rideId.isEmpty) return null;
    return PendingAlert(
      idempotencyKey: action.idempotencyKey,
      rideId: rideId,
      createdAt: action.createdAt,
    );
  }

  @override
  Stream<AlertOutcome> get outcomes =>
      // Pas de générateur `async*` : une annulation pendant son `await for` n'aboutit
      // qu'au `yield` suivant.
      outbox.outcomes.expand<AlertOutcome>(
        (OutboxOutcome outcome) => switch (outcome.result) {
          Sent(:final ApiResponse response) => <AlertOutcome>[
            AlertOutcome(outcome.idempotencyKey, _sent(response)),
          ],
          Rejected(:final ApiProblem problem) => <AlertOutcome>[
            AlertOutcome(outcome.idempotencyKey, AlertRefused(alertFailureFromProblem(problem))),
          ],
          Queued() => const <AlertOutcome>[],
        },
      );

  @override
  bool isExpired(DateTime createdAt) => now().toUtc().difference(createdAt.toUtc()) > maxAge;
}

/// File de l'alerte. `null` par défaut : sans base locale (elle ne s'est pas ouverte) ou dans
/// les tests des écrans, l'alerte garde son envoi direct (`alertGatewayProvider`). `main.dart`
/// la branche avec la base, par `passengerOutboxOverrides`.
final Provider<AlertQueue?> alertQueueProvider = Provider<AlertQueue?>((Ref ref) => null);
