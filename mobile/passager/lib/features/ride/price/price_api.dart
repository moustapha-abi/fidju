import 'package:fidju_shared/fidju_shared.dart';

import 'price_estimate.dart';

/// Appel `createPriceEstimate` du contrat : le prix d'une course avant commande.
///
/// L'appel part **sans compte** (ADR 0061 décision 3, ADR 0063 décision 10) :
/// sans en-tête `Authorization` et sans `Idempotency-Key` (ignorée par le
/// cœur). Le cœur n'enregistre rien, et l'estimation n'est gardée nulle part sur
/// l'appareil (ADR 0068, point 6). L'appel avec jeton viendra avec la commande.
///
/// Ne lève que des [PriceFailure].
class PriceApi {
  /// Crée l'appel au-dessus du client d'API commun.
  const PriceApi(this._client, {this.runner});

  final ApiClient _client;

  /// Renouvellement des jetons sur `401` pour l'appel avec jeton (voir [SessionRequestRunner]).
  final SessionRequestRunner? runner;

  /// Demande le prix de la course [request]. Par défaut sans compte ; avec
  /// [authenticated], le jeton du passager est joint : seule une estimation ainsi
  /// demandée peut être reprise par `createPassengerRide` (contrat, schéma
  /// `PassengerRideCreate`). Avec jeton, le cœur exige une `Idempotency-Key`
  /// ([idempotencyKey], propre à l'estimation) ; sans jeton, aucune clé n'est jointe.
  Future<PriceEstimate> estimate(
    PriceRequest request, {
    bool authenticated = false,
    String? idempotencyKey,
  }) async {
    assert(!authenticated || idempotencyKey != null, 'Estimation avec jeton : clé requise.');
    // Contrôle actif aussi en version publiée : un code ne part jamais sans jeton.
    if (!authenticated && request.promoCode != null) {
      throw const PriceFailure(PriceFailureKind.failed);
    }
    try {
      Future<ApiResponse> send() => _client.post(
        ApiOperation.createPriceEstimate.path,
        body: request.toJson(),
        authenticated: authenticated,
        idempotencyKey: authenticated ? idempotencyKey : null,
      );
      final SessionRequestRunner? runner = this.runner;
      final ApiResponse response = authenticated && runner != null
          ? await runner.run(send)
          : await send();
      return PriceEstimate.fromJson(response.json);
    } on NetworkUnavailable catch (e) {
      throw PriceFailure(
        e.reason == NetworkFailure.unreachable ? PriceFailureKind.offline : PriceFailureKind.failed,
      );
    } on ApiProblem catch (e) {
      if (e.status == 422 && e.code == 'OUTSIDE_SERVICE_AREA') {
        throw const PriceFailure(PriceFailureKind.outsideZone);
      }
      if (e.status == 401 && authenticated) throw const PriceFailure(PriceFailureKind.unauthorized);
      if (e.status == 403 && e.code == 'ACCOUNT_DISABLED' && authenticated) {
        throw const PriceFailure(PriceFailureKind.accountDisabled);
      }
      // Sans code envoyé, un refus de code n'a pas de sens : échec général.
      if (e.status == 422 && request.promoCode != null) {
        final PriceFailureKind? refusal = switch (e.code) {
          'PROMO_CODE_INVALID' => PriceFailureKind.promoInvalid,
          'PROMO_CODE_EXHAUSTED' => PriceFailureKind.promoExhausted,
          'PROMO_CODE_PASSENGER_LIMIT_REACHED' => PriceFailureKind.promoPassengerLimit,
          _ => null,
        };
        if (refusal != null) throw PriceFailure(refusal);
      }
      // Avec un code envoyé, `429 RATE_LIMITED` dit que le compte a essayé trop de
      // codes refusés (contrat, « Limite des codes refusés, par compte »).
      if (e.status == 429 && e.code == 'RATE_LIMITED' && request.promoCode != null) {
        throw PriceFailure(PriceFailureKind.promoTooManyAttempts, retryAfter: e.retryAfter);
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
