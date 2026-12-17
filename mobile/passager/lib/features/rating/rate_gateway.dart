import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/api_providers.dart';
import 'rate_models.dart';

/// Code du refus « course déjà notée » (`409`).
const String ratingAlreadySubmittedCode = 'RATING_ALREADY_SUBMITTED';

/// Code du refus « course non terminée » (`409`).
const String rideNotFinishedCode = 'RIDE_NOT_FINISHED';

/// Résultat d'un envoi de note.
sealed class RateResult {
  const RateResult();
}

/// Le cœur a répondu `201` : la note est enregistrée (réponse rejouée sous la même clé
/// comprise). La note rendue par le cœur n'est pas lue : l'écran rappelle celle du passager.
final class RateDone extends RateResult {
  const RateDone();
}

/// Refus définitif du cœur : la clé de cet envoi est épuisée.
final class RateRefused extends RateResult {
  const RateRefused(this.refusal);

  final RateRefusal refusal;
}

/// Pas de réponse utilisable (coupure, délai, panne passagère, requête déjà en cours,
/// succès hors `201`) : le cœur a pu enregistrer la note. Le renvoi, avec la MÊME clé, le
/// dira.
final class RateUnconfirmed extends RateResult {
  const RateUnconfirmed(this.cause);

  final RateDoubtCause cause;
}

/// Accès de l'écran de note au cœur. Remplaçable en test ([rateGatewayProvider]).
///
/// La note part en APPEL DIRECT, jamais en file locale (proposition 62 du design, choix 2,
/// option prudente : exception à l'ADR 0014).
abstract interface class RateGateway {
  /// Envoie la note [score] (1 à 5) de la course [rideId], avec [comment] s'il y en a un
  /// (jamais vide ni blanc : l'appelant l'omet). [idempotencyKey] est générée une fois par
  /// essai par l'appelant et réutilisée telle quelle au renvoi du même essai. Ne lève pas
  /// pour une coupure ou un refus : ils sont rendus par [RateResult].
  Future<RateResult> rate(
    String rideId, {
    required int score,
    String? comment,
    required String idempotencyKey,
  });
}

/// Appel direct utilisé par [ApiRateGateway] ; les tests fournissent un faux.
abstract interface class RateTransport {
  /// Écriture directe, avec sa clé d'idempotence. Aucune mise en file.
  Future<ApiResponse> post(String path, {required Object body, required String idempotencyKey});
}

/// [RateTransport] de l'app : client d'API du passager. Sur `401`, la session renouvelle ses
/// jetons et rejoue l'appel TEL QUEL, donc avec la même clé.
class ApiRateTransport implements RateTransport {
  const ApiRateTransport(this.client, {this.runner});

  final ApiClient client;
  final SessionRequestRunner? runner;

  @override
  Future<ApiResponse> post(String path, {required Object body, required String idempotencyKey}) {
    Future<ApiResponse> send() => client.post(path, body: body, idempotencyKey: idempotencyKey);
    final SessionRequestRunner? runner = this.runner;
    return runner != null ? runner.run(send) : send();
  }
}

/// Refus définitif rangé pour l'interface. Un code inconnu de cette version donne
/// [RateRefusal.refused] (contrat `ErrorCode`).
RateRefusal rateRefusalFromProblem(ApiProblem problem) {
  if (problem.status == 409) {
    switch (problem.code) {
      case ratingAlreadySubmittedCode:
        return RateRefusal.alreadyRated;
      case rideNotFinishedCode:
        return RateRefusal.notFinished;
    }
    return RateRefusal.refused;
  }
  switch (problem.code) {
    case 'UNAUTHENTICATED':
      return RateRefusal.sessionRequired;
    case 'FORBIDDEN':
    case 'ACCOUNT_DISABLED':
      return RateRefusal.forbidden;
    case 'RESOURCE_NOT_FOUND':
      return RateRefusal.notFound;
  }
  return switch (problem.status) {
    401 => RateRefusal.sessionRequired,
    403 => RateRefusal.forbidden,
    404 => RateRefusal.notFound,
    _ => RateRefusal.refused,
  };
}

/// Note d'après le contrat : `rateRide` (`docs/api/openapi.yaml`).
///
/// Le corps porte `rideId`, `score` et, s'il y en a un, `comment` : rien d'autre. Aucune
/// note ni aucun commentaire n'est écrit dans une exception ou un journal.
class ApiRateGateway implements RateGateway {
  const ApiRateGateway(this._transport);

  final RateTransport _transport;

  @override
  Future<RateResult> rate(
    String rideId, {
    required int score,
    String? comment,
    required String idempotencyKey,
  }) async {
    final ApiResponse response;
    try {
      response = await _transport.post(
        ApiOperation.rateRide.path,
        body: <String, Object>{
          'rideId': rideId,
          'score': score,
          if (comment != null) 'comment': comment,
        },
        idempotencyKey: idempotencyKey,
      );
    } on NetworkUnavailable {
      // Coupure ou délai dépassé : le cœur a pu enregistrer la note sans que la réponse
      // arrive. Jamais « pas enregistrée ».
      return const RateUnconfirmed(RateDoubtCause.network);
    } on ApiProblem catch (problem) {
      // Redirection ou délai d'attente (408) : le cœur a pu recevoir et traiter la note.
      if (problem.status == 408 || (problem.status >= 300 && problem.status <= 399)) {
        return const RateUnconfirmed(RateDoubtCause.network);
      }
      if (problem.canRetryWithSameKey) {
        return RateUnconfirmed(
          problem.code == ApiProblem.keyInProgress
              ? RateDoubtCause.inProgress
              : RateDoubtCause.serverBusy,
        );
      }
      return RateRefused(rateRefusalFromProblem(problem));
    }
    // Seul `201` dit que la note est enregistrée : jamais « enregistrée » sans lui.
    if (response.status != 201) return const RateUnconfirmed(RateDoubtCause.network);
    return const RateDone();
  }
}

/// Accès au cœur de la note : le client d'API de l'app et l'enveloppe de session. Aucune
/// file locale. Les tests remplacent ce provider par un faux.
final Provider<RateGateway> rateGatewayProvider = Provider<RateGateway>(
  (Ref ref) => ApiRateGateway(
    ApiRateTransport(
      ref.watch(apiClientProvider),
      runner: ref.watch(sessionRequestRunnerProvider),
    ),
  ),
);
