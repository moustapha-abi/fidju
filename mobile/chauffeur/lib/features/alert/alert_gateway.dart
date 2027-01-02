import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'alert_models.dart';
import 'alert_position.dart';

/// `triggerSafetyAlert` (`docs/api/openapi.yaml`, `POST /api/v1/safety/alerts`),
/// rôles `PASSENGER` et `DRIVER`, `Idempotency-Key` obligatoire.
///
/// Toute alerte passe par la file locale chiffrée (ADR 0014, point 4) : elle y est
/// enregistrée avec sa clé d'idempotence AVANT tout envoi, puis la file l'envoie, au
/// premier essai comme aux suivants, avec cette même clé. Aucun envoi direct à côté
/// de la file : c'est ce qui garantit une seule alerte par geste.
const ApiOperation triggerSafetyAlertOperation = ApiOperation(
  operationId: 'triggerSafetyAlert',
  method: 'POST',
  path: '/api/v1/safety/alerts',
);

/// Résultat de la demande d'une alerte.
sealed class AlertResult {
  const AlertResult();
}

/// Le cœur a répondu `201` : l'alerte existe (ou réponse mémorisée rejouée).
final class AlertSent extends AlertResult {
  const AlertSent();
}

/// Le cœur a refusé définitivement (4xx) : aucune alerte créée, la clé est épuisée.
final class AlertRefused extends AlertResult {
  const AlertRefused(this.failure, {this.traceId});

  final AlertFailure failure;

  /// Identifiant de trace du cœur, à donner au support.
  final String? traceId;
}

/// L'alerte est gardée dans la file locale : pas de réseau, panne du cœur, requête déjà
/// en cours, envoi retenu derrière une autre action, ou alerte déjà en file pour cette
/// course. **Elle n'est pas envoyée** tant que le cœur n'a pas répondu `201`.
final class AlertQueued extends AlertResult {
  const AlertQueued([this.idempotencyKey]);

  /// Clé de l'alerte gardée : seul son résultat concerne cette alerte.
  final String? idempotencyKey;
}

/// Succès hors `201` : l'app n'en déduit rien et ne dit pas « envoyée ».
final class AlertUnconfirmed extends AlertResult {
  const AlertUnconfirmed();
}

/// Alerte gardée dans la file locale, lue pour l'écran et le suivi.
class PendingAlert {
  const PendingAlert({required this.idempotencyKey, required this.rideId, required this.createdAt});

  final String idempotencyKey;
  final String rideId;

  /// Heure de mise en file (UTC).
  final DateTime createdAt;
}

/// Résultat définitif d'une alerte de la file : [AlertSent], [AlertRefused] ou
/// [AlertUnconfirmed], jamais [AlertQueued].
class AlertOutcome {
  const AlertOutcome(this.idempotencyKey, this.result);

  final String idempotencyKey;
  final AlertResult result;
}

/// Accès de l'alerte au cœur, par la file locale. Remplaçable en test
/// ([alertGatewayProvider]).
abstract interface class AlertGateway {
  /// Demande l'alerte de la course [rideId]. Si une alerte de cette course est déjà dans la
  /// file (double toucher, redémarrage, réponse perdue), elle est rendue telle quelle
  /// ([AlertQueued], même clé) : aucune seconde alerte n'est créée. Sinon l'alerte est
  /// enregistrée dans la file, puis envoyée aussitôt.
  ///
  /// Ne lève pas pour une coupure ou un refus : ils sont rendus par [AlertResult].
  Future<AlertResult> send(String rideId);

  /// Alertes gardées dans la file du compte courant, relues à chaque changement de la file
  /// (premier envoi de la liste aussitôt à l'abonnement). Les actions d'un autre compte et
  /// les actions mises à l'écart n'y figurent pas.
  Stream<List<PendingAlert>> watchPending();

  /// Résultats définitifs des alertes de la file. Les résultats des autres actions de la file
  /// y figurent aussi ; l'appelant les reconnaît par la clé.
  Stream<AlertOutcome> get outcomes;

  /// Relance tout de suite l'envoi des alertes gardées, avec leur clé, sans attendre l'attente
  /// croissante de la file ; un `Retry-After` reçu du cœur reste respecté. Ne lève pas.
  Future<void> retryNow();
}

/// File d'envoi utilisée par [ApiAlertGateway] ; la version réelle ([OutboxAlertTransport])
/// s'appuie sur le socle, les tests fournissent un faux.
abstract interface class AlertTransport {
  /// Enregistre l'action sur le téléphone puis tente l'envoi (file locale,
  /// `Idempotency-Key` générée une fois).
  Future<EnqueueResult> enqueue({required Object? body});

  /// Clé de l'alerte en attente de la course [rideId] pour l'utilisateur courant, `null`
  /// s'il n'y en a pas.
  Future<String?> pendingKeyForRide(String rideId);

  /// Actions en attente de l'utilisateur courant.
  Stream<List<OutboxPendingAction>> watchPending();

  /// Résultats définitifs des actions de la file.
  Stream<OutboxOutcome> get outcomes;

  /// Relance tout de suite les alertes gardées (voir [AlertGateway.retryNow]).
  Future<void> retryNow();
}

/// [AlertTransport] du socle : file locale de la session.
class OutboxAlertTransport implements AlertTransport {
  const OutboxAlertTransport({required this.outbox});

  final OutboxRepository outbox;

  @override
  Future<EnqueueResult> enqueue({required Object? body}) =>
      outbox.enqueue(operation: triggerSafetyAlertOperation, body: body);

  @override
  Future<String?> pendingKeyForRide(String rideId) => outbox.pendingKeyForBody(
    triggerSafetyAlertOperation,
    bodyMatches: (Object? body) => body is Map<String, Object?> && body['rideId'] == rideId,
  );

  @override
  Stream<List<OutboxPendingAction>> watchPending() => outbox.watchPendingActions();

  @override
  Stream<OutboxOutcome> get outcomes => outbox.outcomes;

  @override
  Future<void> retryNow() async {
    await outbox.retryIndependentNow();
  }
}

/// Codes d'erreur de `triggerSafetyAlert` rangés pour l'interface. Un code inconnu
/// de cette version donne [AlertFailure.refused] (contrat `ErrorCode`).
AlertFailure alertFailureFromProblem(ApiProblem problem) {
  switch (problem.code) {
    case 'RIDE_NOT_ACTIVE':
      return AlertFailure.notActive;
    case 'UNAUTHENTICATED':
    case 'TABLET_IDENTITY_REQUIRED':
      return AlertFailure.sessionRequired;
    case 'FORBIDDEN':
    case 'ACCOUNT_DISABLED':
    case 'TABLET_REVOKED':
      return AlertFailure.forbidden;
    case 'RESOURCE_NOT_FOUND':
      return AlertFailure.notFound;
  }
  return switch (problem.status) {
    401 => AlertFailure.sessionRequired,
    403 => AlertFailure.forbidden,
    404 => AlertFailure.notFound,
    _ => AlertFailure.refused,
  };
}

/// Vrai si [action] est une alerte de sécurité de la file.
bool isAlertAction(OutboxPendingAction action) =>
    action.method == triggerSafetyAlertOperation.method &&
    action.path == triggerSafetyAlertOperation.path;

/// Alerte de sécurité d'après le contrat : `triggerSafetyAlert`.
class ApiAlertGateway implements AlertGateway {
  const ApiAlertGateway(this._transport, {this.position});

  final AlertTransport _transport;

  /// Position déjà connue au moment du geste ([alertPositionProvider]) ; absente ou `null` :
  /// l'alerte part sans position.
  final AlertPositionSource? position;

  @override
  Future<AlertResult> send(String rideId) async {
    // Lue avant toute attente : c'est la position du geste. Elle est enregistrée avec l'alerte
    // dans la file chiffrée et repart telle quelle (même corps, même `Idempotency-Key`).
    final Map<String, Object>? point = _point();
    // Une alerte de cette course déjà dans la file : on la retrouve, on n'en crée pas une
    // seconde. Une lecture de la file qui échoue lève : l'appelant n'affirme rien.
    final String? existing = await _transport.pendingKeyForRide(rideId);
    if (existing != null) {
      // Retrouvée : on la relance tout de suite plutôt que d'attendre l'attente croissante.
      unawaited(retryNow());
      return AlertQueued(existing);
    }
    final EnqueueResult result;
    try {
      result = await _transport.enqueue(
        body: <String, Object>{'rideId': rideId, 'position': ?point},
      );
    } on OutboxRefusedException {
      // Aucune session ouverte (ou expirée) : rien n'est enregistré ni envoyé.
      return const AlertRefused(AlertFailure.sessionRequired);
    }
    return switch (result) {
      Sent(:final ApiResponse response) => _sent(response),
      Rejected(:final ApiProblem problem) => _refused(problem),
      Queued(:final String? idempotencyKey) => AlertQueued(idempotencyKey),
    };
  }

  /// `Point` du contrat, `null` sans position lisible : rien ne retient l'alerte.
  Map<String, Object>? _point() {
    final LocationFix? fix;
    try {
      fix = position?.call();
    } on Object {
      return null;
    }
    if (fix == null || !fix.latitude.isFinite || !fix.longitude.isFinite) return null;
    return <String, Object>{'lat': fix.latitude, 'lng': fix.longitude};
  }

  // Seul `201` dit que l'alerte existe : jamais « envoyée » sans lui.
  static AlertResult _sent(ApiResponse response) =>
      response.status == 201 ? const AlertSent() : const AlertUnconfirmed();

  static AlertResult _refused(ApiProblem problem) =>
      AlertRefused(alertFailureFromProblem(problem), traceId: problem.traceId);

  @override
  Future<void> retryNow() async {
    try {
      await _transport.retryNow();
    } on Object {
      // La file reste maîtresse de ses essais : rien n'est affirmé ici.
    }
  }

  @override
  Stream<List<PendingAlert>> watchPending() => _transport.watchPending().map(
    (List<OutboxPendingAction> actions) => <PendingAlert>[
      for (final OutboxPendingAction action in actions)
        if (isAlertAction(action))
          ?_pendingOf(action),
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
      _transport.outcomes.expand<AlertOutcome>(
        (OutboxOutcome outcome) => switch (outcome.result) {
          Sent(:final ApiResponse response) => <AlertOutcome>[
            AlertOutcome(outcome.idempotencyKey, _sent(response)),
          ],
          Rejected(:final ApiProblem problem) => <AlertOutcome>[
            AlertOutcome(outcome.idempotencyKey, _refused(problem)),
          ],
          Queued() => const <AlertOutcome>[],
        },
      );
}

/// Accès au cœur de l'alerte. Par défaut, la file locale du socle
/// (`outboxRepositoryProvider`) que l'app fournit avec la session ; les tests remplacent ce
/// provider par un faux.
final Provider<AlertGateway> alertGatewayProvider = Provider<AlertGateway>(
  (Ref ref) => ApiAlertGateway(
    OutboxAlertTransport(outbox: ref.watch(outboxRepositoryProvider)),
    position: ref.watch(alertPositionProvider),
  ),
);
