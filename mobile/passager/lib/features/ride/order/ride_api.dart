import 'package:fidju_shared/fidju_shared.dart';

import '../destination/landmark.dart';
import '../price/price_providers.dart';
import '../tracking/tracked_ride.dart';
import 'order_models.dart';

/// Appel `createPassengerRide` du contrat : commander la course.
///
/// L'appel porte le jeton du passager et une `Idempotency-Key` choisie par
/// l'appelant, inchangée à chaque renvoi de la même commande. Le mode de
/// paiement est une intention : rien n'est débité (ADR 0009). Les points
/// partent dans le corps seulement : aucun n'est écrit dans un texte, un
/// journal ou une exception (ADR 0068, point 6).
///
/// Ne lève que des [OrderFailure].
class RideApi {
  /// Crée l'appel au-dessus du client d'API commun.
  const RideApi(this._client, {this.runner});

  final ApiClient _client;

  /// Sur `401` : un renouvellement des jetons, puis un seul nouvel essai avec la
  /// même clé. Fin de session sur `401` définitif et `403 ACCOUNT_DISABLED`.
  final SessionRequestRunner? runner;

  /// Commande la course. [priceEstimateId] est celui d'une estimation demandée
  /// avec le jeton du passager.
  Future<PlacedRide> createPassengerRide({
    required String idempotencyKey,
    required String priceEstimateId,
    required GeoPoint pickup,
    required DestinationSelection destination,
    required PassengerPaymentMethod paymentMethod,
  }) async {
    try {
      Future<ApiResponse> send() => _client.post(
        ApiOperation.createPassengerRide.path,
        idempotencyKey: idempotencyKey,
        body: <String, Object?>{
          'priceEstimateId': priceEstimateId,
          'pickup': <String, Object?>{'point': pickup.toJson()},
          'dropoff': <String, Object?>{
            'point': destination.point.toJson(),
            'label': destination.name,
            'landmarkId': destination.id,
          },
          'paymentMethod': paymentMethod.apiValue,
        },
      );
      final SessionRequestRunner? runner = this.runner;
      final ApiResponse response = runner != null ? await runner.run(send) : await send();
      return PlacedRide.fromJson(response.json, destinationName: destination.name);
    } on NetworkUnavailable catch (e) {
      throw OrderFailure(
        e.reason == NetworkFailure.unreachable ? OrderFailureKind.offline : OrderFailureKind.failed,
      );
    } on ApiProblem catch (e) {
      throw OrderFailure(_classify(e));
    } on FormatException {
      // 201 illisible : la course existe peut-être ; le renvoi avec la même clé la rend.
      throw const OrderFailure(OrderFailureKind.failed);
    }
  }

  /// Statuts d'une course ouverte que le suivi sait afficher, donc que l'app
  /// reprend au lancement : de `DEMANDEE` à `EN_COURSE`, et `TERMINEE` (course
  /// terminée et pas encore payée, ADR 0009) seulement si c'est la course la plus
  /// récente de la liste. `PAYEE` et `ANNULEE` sont closes : rien à reprendre.
  static const Set<String> resumableStatuses = <String>{
    'DEMANDEE',
    'RECHERCHE',
    'DISPATCH_OPERATEUR',
    'ACCEPTEE',
    'SUR_PLACE',
    'EN_COURSE',
    'TERMINEE',
  };

  /// Nombre de courses lues par [findOpenRide]. Une seule course est active par
  /// passager (ADR 0069) et la liste est triée de la plus récente à la plus
  /// ancienne : la course active, s'il y en a une, est la plus récente. Deux
  /// courses suffisent, sans lire l'historique du passager plus qu'il ne faut.
  static const int openRideLookupLimit = 2;

  /// Appel `listRides` : la course à reprendre du passager (statut de [resumableStatuses]), ou `null`.
  ///
  /// Le contrat répète le paramètre `status` pour filtrer ; le client d'API ne
  /// sait pas répéter une clé, la liste est donc lue sans filtre (les plus
  /// récentes seulement) et les statuts de [resumableStatuses] sont retenus ici. Une course
  /// illisible (mode de paiement hors WAVE et CASH, champ manquant) est ignorée.
  ///
  /// Ne lève que des [OrderFailure].
  Future<PlacedRide?> findOpenRide() async {
    try {
      Future<ApiResponse> send() => _client.get(
        ApiOperation.listRides.path,
        query: <String, String>{'limit': '$openRideLookupLimit'},
      );
      final SessionRequestRunner? runner = this.runner;
      final ApiResponse response = runner != null ? await runner.run(send) : await send();
      final Object? json = response.json;
      final Object? items = json is Map<String, Object?> ? json['items'] : null;
      if (items is! List<Object?>) throw const FormatException('page de courses invalide');
      for (int index = 0; index < items.length; index++) {
        final Object? item = items[index];
        if (item is! Map<String, Object?> || !resumableStatuses.contains(item['status'])) continue;
        // Une course terminée n'est reprise que si c'est la plus récente : derrière une
        // course plus récente (annulée, payée), elle est une ancienne course restée impayée,
        // pas celle que le passager vient de faire.
        if (item['status'] == 'TERMINEE' && index > 0) continue;
        try {
          return PlacedRide.fromJson(item);
        } on FormatException {
          continue;
        }
      }
      return null;
    } on NetworkUnavailable catch (e) {
      throw OrderFailure(
        e.reason == NetworkFailure.unreachable ? OrderFailureKind.offline : OrderFailureKind.failed,
      );
    } on ApiProblem catch (e) {
      throw OrderFailure(_classify(e));
    } on FormatException {
      throw const OrderFailure(OrderFailureKind.failed);
    }
  }

  /// Appel `listRides` filtré sur `status=TERMINEE` : la course terminée et pas encore
  /// payée, qui bloque une nouvelle commande (ADR 0071, décision 1), ou `null`. Une
  /// course plus récente (annulée, payée) ne la cache pas. La plus récente suffit.
  /// Une course illisible (Orange Money) est refusée ([OrderFailureKind.rejected]) :
  /// la relire ne changerait rien, contrairement à une page illisible.
  ///
  /// Ne lève que des [OrderFailure].
  Future<PlacedRide?> findUnpaidRide() async {
    try {
      Future<ApiResponse> send() => _client.get(
        ApiOperation.listRides.path,
        query: <String, String>{'status': 'TERMINEE', 'limit': '1'},
      );
      final SessionRequestRunner? runner = this.runner;
      final ApiResponse response = runner != null ? await runner.run(send) : await send();
      final Object? json = response.json;
      final Object? items = json is Map<String, Object?> ? json['items'] : null;
      if (items is! List<Object?>) throw const FormatException('page de courses invalide');
      for (final Object? item in items) {
        if (item is Map<String, Object?> && item['status'] == 'TERMINEE') {
          try {
            return PlacedRide.fromJson(item);
          } on FormatException {
            throw const OrderFailure(OrderFailureKind.rejected);
          }
        }
      }
      return null;
    } on NetworkUnavailable catch (e) {
      throw OrderFailure(
        e.reason == NetworkFailure.unreachable ? OrderFailureKind.offline : OrderFailureKind.failed,
      );
    } on ApiProblem catch (e) {
      throw OrderFailure(_classify(e));
    } on FormatException {
      throw const OrderFailure(OrderFailureKind.failed);
    }
  }

  /// Appel `getRide` : relit la course du passager pour le suivi. Une course
  /// anonymisée est rendue sans erreur (départ absent, arrivée `null`). Aucune
  /// donnée de la course n'est écrite dans une exception.
  ///
  /// Ne lève que des [TrackingFailure] pour les échecs de réseau, du cœur ou de
  /// lecture.
  Future<TrackedRide> getRide(String rideId) async {
    try {
      Future<ApiResponse> send() => _client.get(
        ApiOperation.getRide.path.replaceFirst('{rideId}', Uri.encodeComponent(rideId)),
      );
      final SessionRequestRunner? runner = this.runner;
      final ApiResponse response = runner != null ? await runner.run(send) : await send();
      return TrackedRide.fromJson(response.json);
    } on NetworkUnavailable catch (e) {
      throw TrackingFailure(
        e.reason == NetworkFailure.unreachable
            ? TrackingFailureKind.offline
            : TrackingFailureKind.failed,
      );
    } on ApiProblem catch (e) {
      throw TrackingFailure(_classifyRead(e));
    } on FormatException {
      throw const TrackingFailure(TrackingFailureKind.failed);
    }
  }

  static TrackingFailureKind _classifyRead(ApiProblem problem) {
    if (problem.status == 401) return TrackingFailureKind.sessionExpired;
    if (problem.status == 403) {
      return problem.code == 'ACCOUNT_DISABLED'
          ? TrackingFailureKind.accountDisabled
          : TrackingFailureKind.forbidden;
    }
    if (problem.status == 404) return TrackingFailureKind.notFound;
    if (problem.status == 429) return TrackingFailureKind.rateLimited;
    return TrackingFailureKind.failed;
  }

  static OrderFailureKind _classify(ApiProblem problem) {
    switch (problem.code) {
      case 'PASSENGER_RIDE_ALREADY_OPEN':
        return OrderFailureKind.rideAlreadyOpen;
      case 'OUTSIDE_SERVICE_AREA':
        return OrderFailureKind.outsideZone;
      case 'ESTIMATE_EXPIRED':
      case 'RESOURCE_NOT_FOUND':
        return OrderFailureKind.estimateExpired;
      case 'PAYMENT_PROVIDER_NOT_AVAILABLE':
        return OrderFailureKind.paymentUnavailable;
      case 'ACCOUNT_DISABLED':
        return OrderFailureKind.accountDisabled;
      case 'PROMO_CODE_INVALID':
      case 'PROMO_CODE_EXHAUSTED':
      case 'PROMO_CODE_PASSENGER_LIMIT_REACHED':
        return OrderFailureKind.promoRefused;
    }
    return switch (problem.kind) {
      ApiErrorKind.authRequired => OrderFailureKind.sessionExpired,
      ApiErrorKind.retryAfter => OrderFailureKind.busy,
      ApiErrorKind.retryNow || ApiErrorKind.unknown => OrderFailureKind.failed,
      ApiErrorKind.userFixable || ApiErrorKind.definitive => OrderFailureKind.rejected,
    };
  }
}
