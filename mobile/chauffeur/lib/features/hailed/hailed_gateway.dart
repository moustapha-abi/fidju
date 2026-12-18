import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/session_reads.dart';
import '../ride/ride_models.dart';
import 'hailed_models.dart';

/// Résultat d'une demande au cœur de la course hélée (création ou destination).
sealed class HailedResult {
  const HailedResult();
}

/// Le cœur a accepté (2xx, ou réponse mémorisée rejouée) : la course est rendue
/// telle que le cœur la voit.
final class HailedDone extends HailedResult {
  const HailedDone(this.ride);

  final DriverRide ride;
}

/// Le cœur a refusé définitivement (4xx) : rien n'a changé.
final class HailedRefused extends HailedResult {
  const HailedRefused(this.failure, {this.traceId});

  final HailedFailure failure;

  /// Identifiant de trace du cœur, à donner au support.
  final String? traceId;
}

/// Pas de réponse du cœur (coupure, panne, attente) : l'action est gardée sur le
/// téléphone et renvoyée avec sa clé d'idempotence. **Rien n'est confirmé** tant que
/// le cœur n'a pas répondu.
final class HailedQueued extends HailedResult {
  const HailedQueued([this.idempotencyKey]);

  /// Clé de l'action gardée : seul son résultat concerne l'action en attente.
  final String? idempotencyKey;
}

/// L'état est inconnu : la réponse est illisible, l'action a pu être acceptée. Ni
/// « acceptée » ni « refusée ».
final class HailedUnknown extends HailedResult {
  const HailedUnknown();
}

/// Accès de la course hélée au cœur. Remplaçable en test ([hailedGatewayProvider]).
abstract interface class HailedGateway {
  /// Crée la course hélée (`createHailedRide`) au départ [latitude], [longitude] : par
  /// la file locale, avec une `Idempotency-Key` générée une seule fois. Ne lève pas
  /// pour une coupure ou un refus : ils sont rendus par [HailedResult].
  Future<HailedResult> create({
    required double latitude,
    required double longitude,
    required DateTime occurredAt,
  });

  /// Enregistre la destination [landmark] de la course [rideId] (`setRideDropoff`),
  /// par la file locale.
  Future<HailedResult> setDropoff(
    String rideId,
    Landmark landmark, {
    required DateTime occurredAt,
  });

  /// Lit les repères (`listLandmarks`, toutes les pages). Lève [NetworkUnavailable]
  /// sans réseau, [ApiProblem] si le cœur refuse, [UnexpectedHailedResponse] si la
  /// réponse n'a pas la forme du contrat.
  Future<List<Landmark>> landmarks();

  /// Clé de la création de course hélée restée dans la file du téléphone, `null`
  /// s'il n'y en a pas (ou sans session).
  Future<String?> pendingCreateKey();

  /// Clé de la destination de la course [rideId] restée dans la file du téléphone,
  /// `null` s'il n'y en a pas (envoyée, refusée, purgée par âge, ou sans session).
  Future<String?> pendingDropoffKey(String rideId);

  /// Résultat de l'action restée en file sous [idempotencyKey], rendu quand le cœur
  /// répond (retour du réseau). Le résultat d'une autre action est ignoré.
  Stream<HailedResult> queuedOutcomes(String idempotencyKey);
}

/// Réponse du cœur qui n'a pas la forme du contrat : l'app n'en déduit rien.
class UnexpectedHailedResponse implements Exception {
  const UnexpectedHailedResponse();

  @override
  String toString() => 'UnexpectedHailedResponse';
}

/// Lecture et file d'actions utilisées par [ApiHailedGateway] ; la version réelle
/// ([OutboxHailedTransport]) s'appuie sur le socle, les tests fournissent un faux.
abstract interface class HailedTransport {
  /// Lecture directe (jamais mise en file).
  Future<ApiResponse> get(String path, {Map<String, String>? query});

  /// Enregistre l'action sur le téléphone puis tente l'envoi (file locale,
  /// `Idempotency-Key` générée une fois).
  Future<EnqueueResult> enqueue({
    required ApiOperation operation,
    required String path,
    Object? body,
    DateTime? occurredAt,
  });

  /// Résultats définitifs des actions de la file.
  Stream<OutboxOutcome> get outcomes;

  /// Clé de l'action en attente de [operation] au chemin concret [path] pour
  /// l'utilisateur courant, `null` s'il n'y en a pas.
  Future<String?> pendingKey(ApiOperation operation, {required String path});
}

/// [HailedTransport] du socle : client d'API de la session et file locale.
class OutboxHailedTransport implements HailedTransport {
  const OutboxHailedTransport({required this.client, required this.outbox, required this.reads});

  final ApiClient client;
  final OutboxRepository outbox;

  /// Lectures sous la gestion de session (`401`, `403 TABLET_REVOKED` : fin de session).
  final SessionReads reads;

  @override
  Future<ApiResponse> get(String path, {Map<String, String>? query}) =>
      reads.get(client, path, query: query);

  @override
  Future<EnqueueResult> enqueue({
    required ApiOperation operation,
    required String path,
    Object? body,
    DateTime? occurredAt,
  }) => outbox.enqueue(operation: operation, path: path, body: body, occurredAt: occurredAt);

  @override
  Stream<OutboxOutcome> get outcomes => outbox.outcomes;

  @override
  Future<String?> pendingKey(ApiOperation operation, {required String path}) =>
      outbox.pendingKeyFor(operation, path: path);
}

/// Course hélée d'après le contrat : `createHailedRide`, `setRideDropoff` et
/// `listLandmarks` (`docs/api/openapi.yaml`). Aucune route inventée.
class ApiHailedGateway implements HailedGateway {
  const ApiHailedGateway(this._transport);

  final HailedTransport _transport;

  /// Taille de page demandée (maximum du contrat).
  static const int pageSize = 100;

  /// Garde-fou : nombre de pages au-delà duquel la réponse est jugée incohérente.
  static const int maxPages = 20;

  /// Chemin concret de `setRideDropoff` pour la course [rideId].
  static String dropoffPath(String rideId) =>
      ApiOperation.setRideDropoff.path.replaceFirst('{rideId}', Uri.encodeComponent(rideId));

  @override
  Future<HailedResult> create({
    required double latitude,
    required double longitude,
    required DateTime occurredAt,
  }) => _enqueue(
    operation: ApiOperation.createHailedRide,
    path: ApiOperation.createHailedRide.path,
    body: <String, Object>{
      'pickup': <String, Object>{'lat': latitude, 'lng': longitude},
      'occurredAt': occurredAt.toUtc().toIso8601String(),
    },
    occurredAt: occurredAt,
  );

  @override
  Future<HailedResult> setDropoff(
    String rideId,
    Landmark landmark, {
    required DateTime occurredAt,
  }) => _enqueue(
    operation: ApiOperation.setRideDropoff,
    path: dropoffPath(rideId),
    body: <String, Object>{
      'dropoff': landmark.toPlaceJson(),
      'occurredAt': occurredAt.toUtc().toIso8601String(),
    },
    occurredAt: occurredAt,
  );

  Future<HailedResult> _enqueue({
    required ApiOperation operation,
    required String path,
    required Object body,
    required DateTime occurredAt,
  }) async {
    final EnqueueResult result;
    try {
      result = await _transport.enqueue(
        operation: operation,
        path: path,
        body: body,
        occurredAt: occurredAt,
      );
    } on OutboxRefusedException {
      // Aucune session ouverte (ou expirée) : rien n'est enregistré ni envoyé.
      return const HailedRefused(HailedFailure.sessionRequired);
    }
    return _fromEnqueue(result);
  }

  HailedResult _fromEnqueue(EnqueueResult result) => switch (result) {
    Sent(:final ApiResponse response) => _done(response),
    Rejected(:final ApiProblem problem) => HailedRefused(
      hailedFailureFromProblem(problem),
      traceId: problem.traceId,
    ),
    Queued(:final String? idempotencyKey) => HailedQueued(idempotencyKey),
  };

  /// 2xx sans course lisible : ni acceptée ni refusée, l'état est inconnu.
  HailedResult _done(ApiResponse response) {
    final DriverRide? ride = DriverRide.tryParse(response.json);
    return ride == null ? const HailedUnknown() : HailedDone(ride);
  }

  @override
  Future<List<Landmark>> landmarks() async {
    final Map<String, Landmark> byId = <String, Landmark>{};
    final Set<String> seenCursors = <String>{};
    String? cursor;
    for (int page = 0; page < maxPages; page++) {
      final ApiResponse response = await _transport.get(
        ApiOperation.listLandmarks.path,
        query: <String, String>{'limit': '$pageSize', 'cursor': ?cursor},
      );
      final Object? json = response.json;
      if (json is! Map<String, Object?>) throw const UnexpectedHailedResponse();
      final Object? items = json['items'];
      if (items is! List<Object?>) throw const UnexpectedHailedResponse();
      for (final Object? item in items) {
        final Landmark? landmark = Landmark.tryParse(item);
        if (landmark != null) byId[landmark.id] = landmark;
      }
      final Object? next = json['nextCursor'];
      if (next == null) return byId.values.toList(growable: false);
      if (next is! String || next.isEmpty || !seenCursors.add(next)) {
        throw const UnexpectedHailedResponse();
      }
      cursor = next;
    }
    throw const UnexpectedHailedResponse();
  }

  @override
  Future<String?> pendingCreateKey() => _transport.pendingKey(
    ApiOperation.createHailedRide,
    path: ApiOperation.createHailedRide.path,
  );

  @override
  Future<String?> pendingDropoffKey(String rideId) =>
      _transport.pendingKey(ApiOperation.setRideDropoff, path: dropoffPath(rideId));

  @override
  Stream<HailedResult> queuedOutcomes(String idempotencyKey) =>
      // Pas de générateur `async*` : une annulation pendant son `await for` n'aboutit
      // qu'au `yield` suivant, et l'attente de `cancel()` pourrait ne jamais finir.
      _transport.outcomes
          // Seul le résultat de cette action compte, jamais celui d'une autre.
          .where((OutboxOutcome outcome) => outcome.idempotencyKey == idempotencyKey)
          .expand<HailedResult>(
            (OutboxOutcome outcome) => switch (outcome.result) {
              Sent() || Rejected() => <HailedResult>[_fromEnqueue(outcome.result)],
              Queued() => const <HailedResult>[],
            },
          );
}

/// Accès au cœur de la course hélée. Par défaut, le client d'API et la file locale
/// du socle (`outboxApiClientProvider`, `outboxRepositoryProvider`) que l'app
/// fournit avec la session ; les tests remplacent ce provider par un faux.
final Provider<HailedGateway> hailedGatewayProvider = Provider<HailedGateway>(
  (Ref ref) => ApiHailedGateway(
    OutboxHailedTransport(
      client: ref.watch(outboxApiClientProvider),
      outbox: ref.watch(outboxRepositoryProvider),
      reads: ref.watch(sessionReadsProvider),
    ),
  ),
);

/// Lecture de la position du téléphone pour le départ de la course hélée.
///
/// **Fournie par l'app seulement quand les positions sont allumées à la compilation**
/// (`DriverPositionConfig`, `chauffeurAppOverrides`) : c'est alors le lecteur du suivi
/// (`trackingLocationReaderProvider`). Éteintes (par défaut, ADR 0087), elle n'est pas
/// fournie : la lecture échoue (« Position introuvable »), aucune autorisation n'est
/// demandée et aucune course n'est créée : jamais de position inventée.
final Provider<LocationReader> hailedLocationReaderProvider = Provider<LocationReader>(
  (Ref ref) => throw UnimplementedError(
    'hailedLocationReaderProvider doit être fourni par l\'app (L1-TRK-01, partie mobile)',
  ),
);

/// Horloge de la course hélée (heure du geste sur le téléphone), remplaçable en test.
final Provider<DateTime Function()> hailedClockProvider = Provider<DateTime Function()>(
  (Ref ref) => DateTime.now,
);

/// Durée maximale de la lecture de la position de départ.
const Duration hailedPositionTimeLimit = Duration(seconds: 10);
