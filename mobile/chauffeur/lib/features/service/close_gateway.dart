import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'shift_gateway.dart';
import 'shift_models.dart';
import 'shift_summary.dart';

/// Raison d'un refus ou d'un échec de la fermeture, rangée pour l'interface (le
/// texte vient du fichier de traduction).
enum CloseFailure {
  /// Validation sans aucun chiffre saisi (contrôle local, rien n'est envoyé).
  odometerMissing,

  /// `422 ODOMETER_INVALID` : relevé inférieur au kilométrage de début.
  odometerInvalid,

  /// `409 RIDE_IN_PROGRESS` : une course est en cours.
  rideInProgress,

  /// `409 WAVE_PAYMENT_PENDING` : le paiement Wave d'une course du service est
  /// en attente (ADR 0061, point 6).
  wavePaymentPending,

  /// `404 RESOURCE_NOT_FOUND` : service inconnu de ce téléphone.
  shiftNotFound,

  /// `409 NO_OPEN_SHIFT` : le service est déjà fermé (par le gestionnaire, ADR 0021). Jamais
  /// montré comme un échec de la fermeture : le contrôleur relit le service.
  shiftAlreadyClosed,

  /// `401` ou aucune session ouverte : reconnexion nécessaire.
  sessionRequired,

  /// `403 TABLET_REVOKED` ou `403 TABLET_IDENTITY_REQUIRED`.
  tabletRefused,

  /// `403 ACCOUNT_DISABLED`.
  accountDisabled,

  /// Autre refus du cœur (code inconnu de cette version, validation).
  refused,

  /// Réponse inattendue ou erreur interne : rien n'est affirmé.
  unexpected,
}

/// Résultat d'une demande de fermeture de service.
sealed class CloseShiftResult {
  const CloseShiftResult();
}

/// Le cœur a accepté : le service est fermé et la remise de caisse créée
/// (`200`, ou réponse mémorisée rejouée).
final class ShiftClosed extends CloseShiftResult {
  const ShiftClosed(this.summary);

  final ShiftSummary summary;
}

/// Course désignée par le refus `409 WAVE_PAYMENT_PENDING` (`PendingWaveRide` du
/// contrat, depuis 3.22.0). Aucune donnée du passager ; aucun identifiant lisible :
/// l'identifiant n'est jamais affiché.
class PendingWaveRide {
  const PendingWaveRide({
    required this.rideId,
    required this.amountDueXof,
    this.mobilePaymentDeadlineAt,
  });

  /// Identifiant de la course (`rideId`), à passer à l'encaissement en espèces.
  final String rideId;

  /// Montant dû en francs CFA entiers (`amountDueXof`), tel que servi par le cœur.
  final int amountDueXof;

  /// Échéance du délai d'attente Wave (`mobilePaymentDeadlineAt`), en UTC ; `null`
  /// si le cœur n'en donne pas (le type du contrat est nullable).
  final DateTime? mobilePaymentDeadlineAt;

  /// Lit une entrée de `pendingWaveRides` ; `null` si elle n'a pas la forme du contrat
  /// (identifiant vide ou mal typé, montant absent, négatif ou non entier).
  static PendingWaveRide? tryParse(Object? json) {
    if (json is! Map<String, Object?>) return null;
    final Object? id = json['rideId'];
    final Object? amount = json['amountDueXof'];
    if (id is! String || id.isEmpty || amount is! int || amount < 0) return null;
    final Object? deadline = json['mobilePaymentDeadlineAt'];
    return PendingWaveRide(
      rideId: id,
      amountDueXof: amount,
      mobilePaymentDeadlineAt: deadline is String ? DateTime.tryParse(deadline)?.toUtc() : null,
    );
  }
}

/// Courses désignées par le refus [problem] (`pendingWaveRides` du schéma
/// `ShiftCloseProblem`). Liste vide si le refus n'est pas `WAVE_PAYMENT_PENDING`, si le
/// champ est absent ou vide, ou si UNE seule entrée est illisible : l'app ne sait alors
/// pas combien de courses sont en attente et n'en désigne aucune (comportement sans
/// encaissement proposé).
List<PendingWaveRide> pendingWaveRidesFromProblem(ApiProblem problem) {
  if (problem.code != 'WAVE_PAYMENT_PENDING') return const <PendingWaveRide>[];
  final Object? raw = problem.body?['pendingWaveRides'];
  if (raw is! List<Object?>) return const <PendingWaveRide>[];
  final List<PendingWaveRide> rides = <PendingWaveRide>[];
  for (final Object? item in raw) {
    final PendingWaveRide? ride = PendingWaveRide.tryParse(item);
    if (ride == null) return const <PendingWaveRide>[];
    rides.add(ride);
  }
  return List<PendingWaveRide>.unmodifiable(rides);
}

/// Le cœur a refusé définitivement (4xx) : le service reste ouvert.
final class CloseRefused extends CloseShiftResult {
  const CloseRefused(this.failure, {this.traceId, this.pendingWaveRides = const <PendingWaveRide>[]});

  final CloseFailure failure;

  /// Identifiant de trace du cœur, à donner au support.
  final String? traceId;

  /// Courses désignées par `409 WAVE_PAYMENT_PENDING` ; vide pour tout autre refus ou
  /// quand le champ manque.
  final List<PendingWaveRide> pendingWaveRides;
}

/// Pas de réponse du cœur : la demande est gardée sur le téléphone derrière les
/// actions déjà en file, et renvoyée avec sa clé d'idempotence. **Le service
/// n'est pas fermé** tant que le cœur ne l'a pas accepté.
final class CloseQueued extends CloseShiftResult {
  const CloseQueued([this.idempotencyKey]);

  /// Clé de l'action gardée : seul son résultat concerne la fermeture en attente.
  final String? idempotencyKey;
}

/// L'état est inconnu : réponse illisible ou erreur interne, la fermeture a pu
/// être envoyée ou mise en file. Seule une relecture du service tranche.
final class CloseUnknown extends CloseShiftResult {
  const CloseUnknown();
}

/// Codes d'erreur de `closeShift` rangés pour l'interface. Un code inconnu de
/// cette version donne [CloseFailure.refused] (les clients tolèrent un code
/// inconnu, contrat `ErrorCode`).
CloseFailure closeFailureFromProblem(ApiProblem problem) {
  switch (problem.code) {
    case 'RIDE_IN_PROGRESS':
      return CloseFailure.rideInProgress;
    case 'WAVE_PAYMENT_PENDING':
      return CloseFailure.wavePaymentPending;
    case 'ODOMETER_INVALID':
      return CloseFailure.odometerInvalid;
    case 'RESOURCE_NOT_FOUND':
      return CloseFailure.shiftNotFound;
    case 'NO_OPEN_SHIFT':
      return CloseFailure.shiftAlreadyClosed;
    case 'TABLET_REVOKED':
    case 'TABLET_IDENTITY_REQUIRED':
      return CloseFailure.tabletRefused;
    case 'ACCOUNT_DISABLED':
      return CloseFailure.accountDisabled;
  }
  if (problem.status == 404) return CloseFailure.shiftNotFound;
  if (problem.status == 401) return CloseFailure.sessionRequired;
  return CloseFailure.refused;
}

/// Accès de la fermeture du service au cœur. Remplaçable en test
/// ([closeGatewayProvider]).
abstract interface class CloseGateway {
  /// Demande la fermeture du service [shiftId]. Ne lève pas pour une coupure ou
  /// un refus : ils sont rendus par [CloseShiftResult].
  Future<CloseShiftResult> closeShift({
    required String shiftId,
    required int endOdometerKm,
    required DateTime occurredAt,
  });

  /// Résultat de la fermeture du service [shiftId] restée en file sous
  /// [idempotencyKey], rendu quand le cœur répond (retour du réseau). Le résultat
  /// d'une autre action est ignoré ; un récapitulatif d'un autre service donne
  /// [CloseUnknown].
  Stream<CloseShiftResult> queuedOutcomes(String idempotencyKey, String shiftId);

  /// Clé de la fermeture du service [shiftId] encore en file sur le téléphone
  /// (enregistrée avant un redémarrage), `null` s'il n'y en a pas.
  Future<String?> pendingCloseKey(String shiftId);

  /// Identifiant du service dont une fermeture est encore en file pour le compte
  /// courant (lu dans le chemin de l'action), `null` s'il n'y en a pas. Sert à
  /// suivre la fermeture dès le démarrage, avant de savoir si un service est ouvert.
  Future<String?> pendingCloseShiftId();

  /// Récapitulatif du service (`getShiftSummary`), `null` si la réponse n'a pas la
  /// forme du contrat ou concerne un autre service. Lève [NetworkUnavailable] sans réseau et [ApiProblem] si
  /// le cœur refuse.
  Future<ShiftSummary?> readSummary(String shiftId);

  /// Dernier relevé valide du véhicule (`lastOdometerKm` de
  /// `getTabletReportingConfig`), relu avant la saisie du relevé de fin ; `null`
  /// si le cœur n'en rend aucun. Lève [NetworkUnavailable] sans réseau et
  /// [ApiProblem] si le cœur refuse.
  Future<int?> readLastOdometerKm();
}

/// Chemin réel de `closeShift` pour le service [shiftId].
String closeShiftPath(String shiftId) => '/api/v1/driver/shifts/$shiftId/close';

/// Chemin réel de `getShiftSummary` pour le service [shiftId].
String shiftSummaryPath(String shiftId) => '/api/v1/shifts/$shiftId/summary';

/// Fermeture du service d'après le contrat : `closeShift` et `getShiftSummary`
/// (`docs/api/openapi.yaml`).
class ApiCloseGateway implements CloseGateway {
  const ApiCloseGateway(this._transport);

  final ShiftTransport _transport;

  @override
  Future<CloseShiftResult> closeShift({
    required String shiftId,
    required int endOdometerKm,
    required DateTime occurredAt,
  }) async {
    final EnqueueResult result;
    try {
      result = await _transport.enqueue(
        operation: ApiOperation.closeShift,
        path: closeShiftPath(shiftId),
        body: <String, Object>{
          'endOdometerKm': endOdometerKm,
          'occurredAt': occurredAt.toUtc().toIso8601String(),
        },
        occurredAt: occurredAt,
      );
    } on OutboxRefusedException {
      // Aucune session ouverte (ou expirée) : rien n'est enregistré ni envoyé.
      return const CloseRefused(CloseFailure.sessionRequired);
    }
    return _map(result, shiftId);
  }

  CloseShiftResult _map(EnqueueResult result, String shiftId) => switch (result) {
    Sent(:final ApiResponse response) => _closed(response, shiftId),
    Rejected(:final ApiProblem problem) =>
      _refused(problem),
    Queued(:final String? idempotencyKey) => CloseQueued(idempotencyKey),
  };

  CloseRefused _refused(ApiProblem problem) => CloseRefused(
    closeFailureFromProblem(problem),
    traceId: problem.traceId,
    pendingWaveRides: pendingWaveRidesFromProblem(problem),
  );

  /// `200` sans récapitulatif lisible, récapitulatif d'un service resté ouvert ou
  /// d'un autre service : ni fermé ni refusé, l'état est inconnu.
  CloseShiftResult _closed(ApiResponse response, String shiftId) {
    final ShiftSummary? summary = ShiftSummary.tryParse(response.json);
    if (summary == null || !summary.closed || summary.shiftId != shiftId) return const CloseUnknown();
    return ShiftClosed(summary);
  }

  @override
  Future<String?> pendingCloseKey(String shiftId) =>
      _transport.pendingKey(ApiOperation.closeShift, path: closeShiftPath(shiftId));

  @override
  Future<String?> pendingCloseShiftId() async {
    final String? path = await _transport.pendingPath(
      ApiOperation.closeShift,
      matches: _closePath.hasMatch,
    );
    return path == null ? null : _closePath.firstMatch(path)?.group(1);
  }

  static final RegExp _closePath = RegExp(r'^/api/v1/driver/shifts/([^/]+)/close$');

  @override
  Stream<CloseShiftResult> queuedOutcomes(String idempotencyKey, String shiftId) async* {
    await for (final OutboxOutcome outcome in _transport.outcomes) {
      // Seul le résultat de cette fermeture compte, jamais celui d'une autre action
      // (un encaissement ou une fin de course rejoués avant elle, par exemple).
      if (outcome.idempotencyKey != idempotencyKey) continue;
      switch (outcome.result) {
        case Sent(:final ApiResponse response):
          yield _closed(response, shiftId);
        case Rejected(:final ApiProblem problem):
          yield _refused(problem);
        case Queued():
          break;
      }
    }
  }

  @override
  Future<ShiftSummary?> readSummary(String shiftId) async {
    final ApiResponse response = await _transport.get(
      ApiOperation.getShiftSummary,
      path: shiftSummaryPath(shiftId),
    );
    if (response.status != 200) return null;
    // Le récapitulatif d'un autre service n'est jamais pris pour celui-ci.
    final ShiftSummary? summary = ShiftSummary.tryParse(response.json);
    return summary != null && summary.shiftId == shiftId ? summary : null;
  }

  @override
  Future<int?> readLastOdometerKm() async {
    final ApiResponse response = await _transport.get(ApiOperation.getTabletReportingConfig);
    if (response.status != 200) return null;
    return TabletInfo.fromJson(response.json).lastOdometerKm;
  }
}

/// Accès de la fermeture au cœur. Par défaut, le client d'API et la file locale du
/// socle (comme [shiftGatewayProvider]) ; les tests remplacent ce provider.
final Provider<CloseGateway> closeGatewayProvider = Provider<CloseGateway>(
  (Ref ref) => ApiCloseGateway(
    ProviderShiftTransport(ref),
  ),
);

/// Fin de la session du chauffeur (ADR 0010) : efface les jetons, termine la
/// session Keycloak. Remplaçable en test.
final Provider<Future<void> Function()> driverSignOutProvider = Provider<Future<void> Function()>(
  (Ref ref) => () => ref.read(sessionControllerProvider.notifier).signOut(),
);
