import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'cash_models.dart' show CashPayment;

/// Raison d'un refus ou d'un échec de la déclaration « payé par Wave », rangée pour
/// l'interface : le texte vient du fichier de traduction.
enum WaveQrFailure {
  /// `409 PAYMENT_ALREADY_COMPLETED` : la course est déjà payée (espèces, Wave en ligne
  /// ou déclaration précédente). Pas une erreur bloquante : l'écran montre l'état payé.
  alreadyCompleted,

  /// `409 PAYMENT_NOT_ALLOWED_IN_STATUS` : la course n'est plus `TERMINEE`.
  notAllowedInStatus,

  /// `422 PAYMENT_AMOUNT_MISMATCH` : le montant dû a changé depuis la lecture de la course.
  amountMismatch,

  /// `422 PAYMENT_PROVIDER_NOT_AVAILABLE` : le réglage du cœur « paiement Wave par QR fixe
  /// actif » est inactif (ADR 0089). Rien n'est enregistré, la course reste `TERMINEE` et non
  /// payée, l'encaissement en espèces reste possible. Le refus fait foi : le bouton n'est plus
  /// offert pour la suite du service.
  providerNotAvailable,

  /// `404` : course inconnue, d'un autre chauffeur ou d'un autre véhicule.
  notFound,

  /// `403` (rôle, compte désactivé, téléphone révoqué).
  forbidden,

  /// `401` ou aucune session ouverte : reconnexion nécessaire.
  sessionRequired,

  /// Autre refus du cœur (code inconnu de cette version).
  refused,

  /// Aucune réponse du cœur à la lecture de la course (coupure, délai dépassé).
  network,

  /// Réponse inattendue ou erreur interne : rien n'est affirmé.
  unexpected,
}

/// Résultat d'une demande de déclaration.
sealed class WaveQrResult {
  const WaveQrResult();
}

/// Le cœur a enregistré la déclaration (`201`, ou réponse mémorisée rejouée).
final class WaveQrDone extends WaveQrResult {
  const WaveQrDone(this.payment);

  final CashPayment payment;
}

/// Le cœur a refusé définitivement (4xx) : rien n'est enregistré, sauf
/// [WaveQrFailure.alreadyCompleted] (la course était déjà payée).
final class WaveQrRefused extends WaveQrResult {
  const WaveQrRefused(this.failure, {this.traceId});

  final WaveQrFailure failure;

  /// Identifiant de trace du cœur, à donner au support.
  final String? traceId;
}

/// Pas de réponse du cœur : la déclaration est gardée sur le téléphone et renvoyée
/// avec sa clé d'idempotence, générée une seule fois.
final class WaveQrQueued extends WaveQrResult {
  const WaveQrQueued([this.idempotencyKey]);

  final String? idempotencyKey;
}

/// État inconnu : réponse de succès sans paiement réussi lisible. Seule une relecture
/// de la course tranche.
final class WaveQrUnknown extends WaveQrResult {
  const WaveQrUnknown();
}

/// Accès de l'écran « Paiement par Wave » au cœur. Remplaçable en test
/// ([waveQrGatewayProvider]). La lecture de la course passe par `RideGateway`.
abstract interface class WaveQrGateway {
  /// Déclare la course [rideId] payée par Wave pour [amountXof] (`declareWaveQrPayment`).
  /// Ne lève pas pour une coupure ou un refus : ils sont rendus par [WaveQrResult].
  Future<WaveQrResult> declare(String rideId, {required int amountXof, required DateTime occurredAt});

  /// Clé de la déclaration de la course [rideId] encore dans la file du téléphone,
  /// `null` s'il n'y en a pas (ou sans session).
  Future<String?> pendingKey(String rideId);

  /// Résultat de la déclaration restée en file sous [idempotencyKey], rendu quand le
  /// cœur répond. Le résultat d'une autre action est ignoré.
  Stream<WaveQrResult> queuedOutcomes(String idempotencyKey, {required String rideId});
}

/// File d'envoi utilisée par [ApiWaveQrGateway] ; la version réelle
/// ([OutboxWaveQrTransport]) s'appuie sur le socle, les tests fournissent un faux.
abstract interface class WaveQrTransport {
  /// Enregistre l'action sur le téléphone puis tente l'envoi (clé d'idempotence
  /// générée une fois), au chemin concret [path].
  Future<EnqueueResult> enqueue({required String path, required Object? body, required DateTime occurredAt});

  /// Résultats définitifs des actions de la file.
  Stream<OutboxOutcome> get outcomes;

  /// Clé de la déclaration en attente au chemin [path], `null` s'il n'y en a pas.
  Future<String?> pendingKey(String path);
}

/// [WaveQrTransport] du socle : file locale de la session.
class OutboxWaveQrTransport implements WaveQrTransport {
  const OutboxWaveQrTransport({required this.outbox});

  final OutboxRepository outbox;

  @override
  Future<EnqueueResult> enqueue({required String path, required Object? body, required DateTime occurredAt}) =>
      outbox.enqueue(
        operation: ApiOperation.declareWaveQrPayment,
        path: path,
        body: body,
        occurredAt: occurredAt,
      );

  @override
  Stream<OutboxOutcome> get outcomes => outbox.outcomes;

  @override
  Future<String?> pendingKey(String path) =>
      outbox.pendingKeyFor(ApiOperation.declareWaveQrPayment, path: path);
}

/// Codes d'erreur de `declareWaveQrPayment` rangés pour l'interface. Un code inconnu de
/// cette version donne [WaveQrFailure.refused] (les clients tolèrent un code inconnu,
/// contrat `ErrorCode`). Aucun code n'existe au contrat pour une déclaration reçue
/// après la fermeture du service (question 79) : ce cas tombe dans `refused`.
WaveQrFailure waveQrFailureFromProblem(ApiProblem problem) {
  switch (problem.code) {
    case 'PAYMENT_ALREADY_COMPLETED':
      return WaveQrFailure.alreadyCompleted;
    case 'PAYMENT_NOT_ALLOWED_IN_STATUS':
      return WaveQrFailure.notAllowedInStatus;
    case 'PAYMENT_AMOUNT_MISMATCH':
      return WaveQrFailure.amountMismatch;
    case 'PAYMENT_PROVIDER_NOT_AVAILABLE':
      return WaveQrFailure.providerNotAvailable;
    case 'RESOURCE_NOT_FOUND':
      return WaveQrFailure.notFound;
    case 'FORBIDDEN':
    case 'ACCOUNT_DISABLED':
    case 'TABLET_REVOKED':
    case 'TABLET_IDENTITY_REQUIRED':
      return WaveQrFailure.forbidden;
    case 'UNAUTHENTICATED':
      return WaveQrFailure.sessionRequired;
  }
  return switch (problem.status) {
    401 => WaveQrFailure.sessionRequired,
    403 => WaveQrFailure.forbidden,
    404 => WaveQrFailure.notFound,
    _ => WaveQrFailure.refused,
  };
}

/// Déclaration « payé par Wave » d'après le contrat : `declareWaveQrPayment`
/// (`docs/api/openapi.yaml`, `POST /api/v1/rides/{rideId}/payments/wave-qr`).
class ApiWaveQrGateway implements WaveQrGateway {
  const ApiWaveQrGateway(this._transport);

  final WaveQrTransport _transport;

  /// Chemin concret de la déclaration de la course [rideId].
  static String pathFor(String rideId) =>
      ApiOperation.declareWaveQrPayment.path.replaceFirst('{rideId}', Uri.encodeComponent(rideId));

  @override
  Future<WaveQrResult> declare(
    String rideId, {
    required int amountXof,
    required DateTime occurredAt,
  }) async {
    final EnqueueResult result;
    try {
      result = await _transport.enqueue(
        path: pathFor(rideId),
        // Corps du contrat (`WaveQrPaymentDeclaration`) : le montant dû entier et
        // l'heure du geste. Aucune référence de transaction, aucune donnée du passager.
        body: <String, Object>{
          'amountXof': amountXof,
          'occurredAt': occurredAt.toUtc().toIso8601String(),
        },
        occurredAt: occurredAt,
      );
    } on OutboxRefusedException {
      // Aucune session ouverte (ou expirée) : rien n'est enregistré ni envoyé.
      return const WaveQrRefused(WaveQrFailure.sessionRequired);
    }
    return switch (result) {
      Sent(:final ApiResponse response) => _done(response, rideId),
      Rejected(:final ApiProblem problem) => WaveQrRefused(
        waveQrFailureFromProblem(problem),
        traceId: problem.traceId,
      ),
      Queued(:final String? idempotencyKey) => WaveQrQueued(idempotencyKey),
    };
  }

  /// Réponse de succès sans paiement réussi lisible : l'état est inconnu.
  WaveQrResult _done(ApiResponse response, String rideId) {
    final CashPayment? payment = CashPayment.tryParse(response.json, rideId: rideId);
    return payment == null ? const WaveQrUnknown() : WaveQrDone(payment);
  }

  @override
  Future<String?> pendingKey(String rideId) => _transport.pendingKey(pathFor(rideId));

  @override
  Stream<WaveQrResult> queuedOutcomes(String idempotencyKey, {required String rideId}) =>
      // Pas de générateur `async*` (voir `ApiCashGateway.queuedOutcomes`).
      _transport.outcomes
          .where((OutboxOutcome outcome) => outcome.idempotencyKey == idempotencyKey)
          .expand<WaveQrResult>(
            (OutboxOutcome outcome) => switch (outcome.result) {
              Sent(:final ApiResponse response) => <WaveQrResult>[_done(response, rideId)],
              Rejected(:final ApiProblem problem) => <WaveQrResult>[
                WaveQrRefused(waveQrFailureFromProblem(problem), traceId: problem.traceId),
              ],
              Queued() => const <WaveQrResult>[],
            },
          );
}

/// Accès au cœur de l'écran « Paiement par Wave ». Par défaut, la file locale du socle ;
/// les tests remplacent ce provider par un faux.
final Provider<WaveQrGateway> waveQrGatewayProvider = Provider<WaveQrGateway>(
  (Ref ref) => ApiWaveQrGateway(OutboxWaveQrTransport(outbox: ref.watch(outboxRepositoryProvider))),
);
