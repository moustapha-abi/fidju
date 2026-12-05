/// Descripteur d'une opération du contrat `docs/api/openapi.yaml`.
///
/// Chaque appel écrit à la main déclare le sien ; un test de conformité lit le
/// contrat et échoue si [operationId], [method] ou [path] n'y figurent pas
/// ensemble (ADR 0055, décision 2).
class ApiOperation {
  const ApiOperation({
    required this.operationId,
    required this.method,
    required this.path,
  });

  /// `operationId` du contrat.
  final String operationId;

  /// Méthode HTTP en majuscules : `GET`, `POST`, `PUT`, `PATCH` ou `DELETE`.
  final String method;

  /// Chemin tel qu'écrit sous `paths` du contrat, par exemple `/api/v1/me`.
  final String path;

  /// Vrai pour les méthodes de modification, qui portent `Idempotency-Key`.
  bool get isModification => method != 'GET';

  static const ApiOperation requestOtp = ApiOperation(
    operationId: 'requestOtp',
    method: 'POST',
    path: '/api/v1/auth/otp/requests',
  );

  /// Sans `Idempotency-Key`, choix délibéré du contrat (la réponse porte les
  /// jetons) : malgré `isModification`, aucune clé n'est jointe ni mise en file.
  static const ApiOperation verifyOtp = ApiOperation(
    operationId: 'verifyOtp',
    method: 'POST',
    path: '/api/v1/auth/otp/verifications',
  );

  static const ApiOperation getMyProfile = ApiOperation(
    operationId: 'getMyProfile',
    method: 'GET',
    path: '/api/v1/me',
  );

  static const ApiOperation listLandmarks = ApiOperation(
    operationId: 'listLandmarks',
    method: 'GET',
    path: '/api/v1/places/landmarks',
  );

  static const ApiOperation createPriceEstimate = ApiOperation(
    operationId: 'createPriceEstimate',
    method: 'POST',
    path: '/api/v1/pricing/estimates',
  );

  static const ApiOperation createPassengerRide = ApiOperation(
    operationId: 'createPassengerRide',
    method: 'POST',
    path: '/api/v1/rides',
  );

  static const ApiOperation listRides = ApiOperation(
    operationId: 'listRides',
    method: 'GET',
    path: '/api/v1/rides',
  );

  /// Prise de service du chauffeur (L1-DRV-01). Porte `Idempotency-Key` ; le
  /// véhicule n'est pas dans le corps, il est déduit du jeton de la tablette.
  static const ApiOperation openShift = ApiOperation(
    operationId: 'openShift',
    method: 'POST',
    path: '/api/v1/driver/shifts',
  );

  /// Service ouvert du chauffeur (`200`), ou `204` s'il n'y en a pas.
  static const ApiOperation getCurrentShift = ApiOperation(
    operationId: 'getCurrentShift',
    method: 'GET',
    path: '/api/v1/driver/shifts/current',
  );

  /// Configuration de la tablette : véhicule associé et, pour le rôle `DRIVER`,
  /// dernier relevé kilométrique valide (`lastOdometerKm`).
  static const ApiOperation getTabletReportingConfig = ApiOperation(
    operationId: 'getTabletReportingConfig',
    method: 'GET',
    path: '/api/v1/tracking/reporting-config',
  );

  /// Fermeture du service du chauffeur (L1-DRV-01) : relevé de fin, remise de
  /// caisse créée par le cœur, récapitulatif en réponse. Porte `Idempotency-Key`.
  /// Le chemin a un paramètre : à la mise en file, passer le chemin réel
  /// (`/api/v1/driver/shifts/<id>/close`) à `OutboxRepository.enqueue(path:)`.
  static const ApiOperation closeShift = ApiOperation(
    operationId: 'closeShift',
    method: 'POST',
    path: '/api/v1/driver/shifts/{shiftId}/close',
  );

  /// Récapitulatif d'un service, ouvert ou fermé. Chemin à paramètre : voir [closeShift].
  static const ApiOperation getShiftSummary = ApiOperation(
    operationId: 'getShiftSummary',
    method: 'GET',
    path: '/api/v1/shifts/{shiftId}/summary',
  );

  /// Toutes les opérations déclarées par le client. Chaque partie suivante du
  /// socle et chaque écran y ajoute les siennes ; le test de conformité les
  /// vérifie toutes.
  static const List<ApiOperation> declared = <ApiOperation>[
    requestOtp,
    verifyOtp,
    getMyProfile,
    listLandmarks,
    createPriceEstimate,
    createPassengerRide,
    listRides,
    openShift,
    getCurrentShift,
    getTabletReportingConfig,
    closeShift,
    getShiftSummary,
  ];

  @override
  String toString() => '$operationId ($method $path)';
}
