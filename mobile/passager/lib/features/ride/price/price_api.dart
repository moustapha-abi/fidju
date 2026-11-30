import 'package:fidju_shared/fidju_shared.dart';

import 'price_estimate.dart';

/// Appel `createPriceEstimate` du contrat : le prix d'une course avant commande.
///
/// Sans compte (le cas de l'écran du prix, ADR 0061 décision 3 et ADR 0063
/// décision 10), l'appel part **sans en-tête `Authorization`** et sans
/// `Idempotency-Key` (ignorée par le cœur) : le cœur n'enregistre rien. Avec un
/// compte ([signedIn]), le jeton est joint et `Idempotency-Key` est obligatoire ;
/// elle est neuve à chaque appel, car une estimation n'est pas une action de la
/// file locale (ADR 0068, point 6) : elle n'est enregistrée nulle part sur l'appareil.
///
/// Ne lève que des [PriceFailure].
class PriceApi {
  /// Crée l'appel au-dessus du client d'API commun.
  const PriceApi(this._client);

  final ApiClient _client;

  /// Demande le prix de la course [request].
  Future<PriceEstimate> estimate(PriceRequest request, {bool signedIn = false}) async {
    try {
      final ApiResponse response = await _client.post(
        ApiOperation.createPriceEstimate.path,
        body: request.toJson(),
        idempotencyKey: signedIn ? IdempotencyKey.generate() : null,
        authenticated: signedIn,
      );
      return PriceEstimate.fromJson(response.json);
    } on NetworkUnavailable catch (e) {
      throw PriceFailure(
        e.reason == NetworkFailure.unreachable ? PriceFailureKind.offline : PriceFailureKind.failed,
      );
    } on ApiProblem catch (e) {
      if (e.status == 422 && e.code == 'OUTSIDE_SERVICE_AREA') {
        throw const PriceFailure(PriceFailureKind.outsideZone);
      }
      if (e.status == 429) {
        throw PriceFailure(PriceFailureKind.rateLimited, retryAfter: e.retryAfter);
      }
      throw const PriceFailure(PriceFailureKind.failed);
    } on FormatException {
      throw const PriceFailure(PriceFailureKind.failed);
    }
  }
}
