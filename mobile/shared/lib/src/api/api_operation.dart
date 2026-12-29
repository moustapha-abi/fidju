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

  /// Lecture d'une course. Le chemin garde `{rideId}`, comme au contrat : l'appelant
  /// le remplace par l'identifiant. Pour le chauffeur, `passenger.id` est absent (ADR 0069).
  static const ApiOperation getRide = ApiOperation(
    operationId: 'getRide',
    method: 'GET',
    path: '/api/v1/rides/{rideId}',
  );

  /// `ACCEPTEE` vers `SUR_PLACE`, chauffeur attribué. Porte `Idempotency-Key`.
  static const ApiOperation markRideArrived = ApiOperation(
    operationId: 'markRideArrived',
    method: 'POST',
    path: '/api/v1/rides/{rideId}/arrive',
  );

  /// `SUR_PLACE` vers `EN_COURSE`, chauffeur attribué. Porte `Idempotency-Key`.
  static const ApiOperation startRide = ApiOperation(
    operationId: 'startRide',
    method: 'POST',
    path: '/api/v1/rides/{rideId}/start',
  );

  /// `EN_COURSE` vers `TERMINEE` (ou `PAYEE` si le montant dû est nul), chauffeur
  /// attribué. Porte `Idempotency-Key`.
  static const ApiOperation completeRide = ApiOperation(
    operationId: 'completeRide',
    method: 'POST',
    path: '/api/v1/rides/{rideId}/complete',
  );

  /// Annulation de la course avec un motif obligatoire (`ACCEPTEE` ou `SUR_PLACE` pour le
  /// chauffeur, sinon `409 RIDE_NOT_CANCELLABLE`). Porte `Idempotency-Key`, obligatoire.
  /// L'app chauffeur l'envoie en appel direct, jamais en file locale.
  static const ApiOperation cancelRide = ApiOperation(
    operationId: 'cancelRide',
    method: 'POST',
    path: '/api/v1/rides/{rideId}/cancel',
  );

  /// Course hélée (L1-RID-03) : crée la course directement `EN_COURSE`, départ à la
  /// position du téléphone, sur le service ouvert du chauffeur (`DRIVER`). Porte
  /// `Idempotency-Key`.
  static const ApiOperation createHailedRide = ApiOperation(
    operationId: 'createHailedRide',
    method: 'POST',
    path: '/api/v1/driver/hailed-rides',
  );

  /// Destination d'une course hélée `EN_COURSE` (`DRIVER`), sans effet sur le prix.
  /// Chemin à paramètre : à la mise en file, passer le chemin réel. Porte
  /// `Idempotency-Key`.
  static const ApiOperation setRideDropoff = ApiOperation(
    operationId: 'setRideDropoff',
    method: 'PUT',
    path: '/api/v1/rides/{rideId}/dropoff',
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

  /// Lot de positions envoyé par le téléphone du tricycle (L1-TRK-01). Porte
  /// `Idempotency-Key` ; `shiftId` est obligatoire sous l'identité du chauffeur.
  static const ApiOperation submitPositions = ApiOperation(
    operationId: 'submitPositions',
    method: 'POST',
    path: '/api/v1/tracking/positions',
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

  /// Proposition de course en attente de réponse (`200`), ou `204` s'il n'y en a pas.
  static const ApiOperation getCurrentDispatchOffer = ApiOperation(
    operationId: 'getCurrentDispatchOffer',
    method: 'GET',
    path: '/api/v1/dispatch/offers/current',
  );

  /// Acceptation d'une proposition de course. Porte `Idempotency-Key`.
  static const ApiOperation acceptDispatchOffer = ApiOperation(
    operationId: 'acceptDispatchOffer',
    method: 'POST',
    path: '/api/v1/dispatch/offers/{offerId}/accept',
  );

  /// Refus d'une proposition de course. Porte `Idempotency-Key`.
  static const ApiOperation declineDispatchOffer = ApiOperation(
    operationId: 'declineDispatchOffer',
    method: 'POST',
    path: '/api/v1/dispatch/offers/{offerId}/decline',
  );

  /// Encaissement en espèces d'une course `TERMINEE` par le chauffeur attribué
  /// (L1-PAY-01). Porte `Idempotency-Key` ; la course est dans le corps
  /// (`rideId`), pas dans le chemin : toutes les demandes partagent ce chemin.
  static const ApiOperation recordCashPayment = ApiOperation(
    operationId: 'recordCashPayment',
    method: 'POST',
    path: '/api/v1/payments/cash',
  );

  /// Déclaration « payé par Wave » d'une course `TERMINEE` par le QR fixe du marchand
  /// (contrat 3.21.0, ADR 0081 et 0082). Porte `Idempotency-Key`. Chemin à paramètre :
  /// à la mise en file, passer le chemin réel (`/api/v1/rides/<id>/payments/wave-qr`)
  /// à `OutboxRepository.enqueue(path:)`.
  static const ApiOperation declareWaveQrPayment = ApiOperation(
    operationId: 'declareWaveQrPayment',
    method: 'POST',
    path: '/api/v1/rides/{rideId}/payments/wave-qr',
  );

  /// Planning du chauffeur connecté (`DRIVER`, L1-DRV-04) : page de créneaux triée par
  /// début croissant, sans `from` à partir de l'heure courante. Lecture seule.
  static const ApiOperation listMyPlannedShifts = ApiOperation(
    operationId: 'listMyPlannedShifts',
    method: 'GET',
    path: '/api/v1/driver/planned-shifts',
  );

  /// Signalement d'un problème après la course (`DRIVER` ou `PASSENGER`) : course `TERMINEE`,
  /// `PAYEE`, ou `ANNULEE` après attribution (sinon `409 RIDE_NOT_FINISHED`). La course est dans
  /// le corps (`rideId`), pas dans le chemin. Porte `Idempotency-Key`, obligatoire. L'app
  /// chauffeur l'envoie en appel direct, jamais en file locale.
  static const ApiOperation reportRideIssue = ApiOperation(
    operationId: 'reportRideIssue',
    method: 'POST',
    path: '/api/v1/safety/reports',
  );

  /// Le passager note la course : note de 1 à 5 et commentaire facultatif, course `TERMINEE` ou
  /// `PAYEE` (sinon `409 RIDE_NOT_FINISHED`) ; une note par personne et par course (`409
  /// RATING_ALREADY_SUBMITTED`). La course est dans le corps (`rideId`). Porte `Idempotency-Key`,
  /// obligatoire. L'app passager l'envoie en appel direct, jamais en file locale.
  static const ApiOperation rateRide = ApiOperation(
    operationId: 'rateRide',
    method: 'POST',
    path: '/api/v1/safety/ratings',
  );

  /// Enregistre ou renouvelle le jeton push de l'installation (L1-NOT-01). Porte
  /// `Idempotency-Key`. Chemin à paramètre : `installationId`.
  static const ApiOperation registerPushDevice = ApiOperation(
    operationId: 'registerPushDevice',
    method: 'PUT',
    path: '/api/v1/notifications/devices/{installationId}',
  );

  /// Retire l'installation du compte connecté (déconnexion). Porte `Idempotency-Key`.
  static const ApiOperation unregisterPushDevice = ApiOperation(
    operationId: 'unregisterPushDevice',
    method: 'DELETE',
    path: '/api/v1/notifications/devices/{installationId}',
  );

  /// Reçu d'une course `PAYEE` (L1-PAY-04) : le passager ne voit que ceux de ses courses.
  /// Lecture seule, chemin à paramètre ; course non payée : `409 RIDE_NOT_PAID`.
  static const ApiOperation getRideReceipt = ApiOperation(
    operationId: 'getRideReceipt',
    method: 'GET',
    path: '/api/v1/rides/{rideId}/receipt',
  );

  /// Envoie le reçu par SMS au numéro de la course, sans autre destinataire (L1-PAY-04).
  /// Chemin à paramètre : `rideId`. Sans corps ; porte `Idempotency-Key`, obligatoire.
  static const ApiOperation sendRideReceiptSms = ApiOperation(
    operationId: 'sendRideReceiptSms',
    method: 'POST',
    path: '/api/v1/rides/{rideId}/receipt/sms',
  );

  /// Lance le paiement Wave en ligne d'une course `TERMINEE` par son passager (L1-PAY-02). La
  /// course est dans le corps (`rideId`). Porte `Idempotency-Key`, obligatoire. L'app passager
  /// l'envoie en appel direct, jamais en file locale : la réponse porte une adresse à ouvrir
  /// tout de suite.
  static const ApiOperation initiateMobileMoneyPayment = ApiOperation(
    operationId: 'initiateMobileMoneyPayment',
    method: 'POST',
    path: '/api/v1/payments/mobile-money',
  );

  /// Tentatives de paiement d'une course, par date de création croissante. Lecture seule.
  static const ApiOperation listRidePayments = ApiOperation(
    operationId: 'listRidePayments',
    method: 'GET',
    path: '/api/v1/rides/{rideId}/payments',
  );

  /// Change le mode de paiement prévu ; un paiement mobile `PENDING` est alors annulé. Porte
  /// `Idempotency-Key`, obligatoire. Chemin à paramètre : `rideId`.
  static const ApiOperation changeRidePaymentMethod = ApiOperation(
    operationId: 'changeRidePaymentMethod',
    method: 'PUT',
    path: '/api/v1/rides/{rideId}/payment-method',
  );

  /// Délais affichés avant la suppression du compte passager (L1-ACC-03). Lecture seule.
  static const ApiOperation getAccountDeletionTerms = ApiOperation(
    operationId: 'getAccountDeletionTerms',
    method: 'GET',
    path: '/api/v1/me/deletion-terms',
  );

  /// Suppression du compte passager (L1-ACC-03). Porte `Idempotency-Key`, sans corps, envoyée en
  /// appel direct, jamais en file locale (question 111, option A).
  static const ApiOperation requestMyAccountDeletion = ApiOperation(
    operationId: 'requestMyAccountDeletion',
    method: 'POST',
    path: '/api/v1/me/deletion-request',
  );

  /// Lien de partage du trajet (L1-RID-04), envoyé par SMS quand le corps porte
  /// `recipientPhone`. Porte `Idempotency-Key`, obligatoire. Chemin à paramètre : `rideId`.
  /// L'app passager l'envoie en appel direct, jamais en file locale.
  static const ApiOperation createRideShareLink = ApiOperation(
    operationId: 'createRideShareLink',
    method: 'POST',
    path: '/api/v1/rides/{rideId}/share-links',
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
    getRide,
    markRideArrived,
    startRide,
    completeRide,
    cancelRide,
    createHailedRide,
    setRideDropoff,
    openShift,
    getCurrentShift,
    getTabletReportingConfig,
    submitPositions,
    closeShift,
    getShiftSummary,
    getCurrentDispatchOffer,
    acceptDispatchOffer,
    declineDispatchOffer,
    recordCashPayment,
    declareWaveQrPayment,
    listMyPlannedShifts,
    reportRideIssue,
    rateRide,
    registerPushDevice,
    unregisterPushDevice,
    getRideReceipt,
    sendRideReceiptSms,
    initiateMobileMoneyPayment,
    listRidePayments,
    changeRidePaymentMethod,
    getAccountDeletionTerms,
    requestMyAccountDeletion,
    createRideShareLink,
  ];

  @override
  String toString() => '$operationId ($method $path)';
}
