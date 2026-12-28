import 'dart:io' show HttpDate;

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/session_reads.dart';
import 'offer_models.dart';

/// Résultat d'une réponse du chauffeur (« Accepter » ou « Refuser »).
///
/// La réponse part en appel direct, jamais en file locale (ADR 0076, point 5,
/// réserve R1) : sans réseau, rien n'est gardé sur le téléphone.
sealed class OfferAnswerResult {
  const OfferAnswerResult();
}

/// Le cœur a accepté (`200`, ou réponse mémorisée rejouée) : la course est au chauffeur.
final class OfferAccepted extends OfferAnswerResult {
  const OfferAccepted({this.rideId});

  /// Identifiant de la course rendue par le cœur ; `null` si la réponse n'est pas
  /// lisible (l'appelant retient alors celui de la proposition).
  final String? rideId;
}

/// Le cœur a pris le refus en compte (`200`).
final class OfferDeclined extends OfferAnswerResult {
  const OfferDeclined();
}

/// Le cœur a refusé définitivement (4xx) : la clé d'idempotence de ce geste est
/// épuisée, un nouveau geste en génère une autre.
final class OfferAnswerRefused extends OfferAnswerResult {
  const OfferAnswerRefused(this.failure, {this.traceId});

  final OfferFailure failure;

  /// Identifiant de trace du cœur, à donner au support.
  final String? traceId;
}

/// La réponse n'a pas abouti et peut être renvoyée avec la MÊME clé : coupure ou
/// délai dépassé ([offline]), ou panne passagère du cœur. Rien n'est gardé sur le
/// téléphone. ATTENTION : pour une acceptation, le cœur a pu l'enregistrer sans que la
/// réponse arrive (délai dépassé, 5xx) : le rejeu avec la même clé le dira.
final class OfferAnswerRetry extends OfferAnswerResult {
  const OfferAnswerRetry({
    required this.offline,
    this.inProgress = false,
    this.neverRecorded = false,
    this.traceId,
    this.retryAfter,
  });

  /// Vrai si le cœur n'a pas été joint (pas de réseau).
  final bool offline;

  /// Vrai si le cœur traite déjà une requête de même clé (`IDEMPOTENCY_REQUEST_IN_PROGRESS`).
  final bool inProgress;

  /// Vrai si le cœur n'a certainement rien enregistré : le renouvellement du jeton a échoué
  /// (point de jeton de Keycloak en panne, ou réseau coupé pendant ce renouvellement) après un
  /// `401`, ou avant tout envoi. Une acceptation
  /// n'est alors PAS « en suspens » : l'écran dit que la réponse n'est pas partie, sans rejeu
  /// automatique ; la clé est gardée. Avec [offline], c'est une coupure du réseau avant le départ
  /// de la requête : l'état « sans réseau » s'affiche, sans suspens.
  final bool neverRecorded;
  final String? traceId;

  /// Délai demandé par le cœur (`Retry-After`) avant de renvoyer, s'il l'a donné : le
  /// renvoi (automatique ou « Vérifier ») attend qu'il soit passé.
  final Duration? retryAfter;
}

/// Accès de l'écran de la course proposée au cœur. Remplaçable en test
/// ([offerGatewayProvider]).
abstract interface class OfferGateway {
  /// Lit la proposition en attente (`getCurrentDispatchOffer`) ; `null` sur `204`.
  /// Lève [NetworkUnavailable] sans réseau, [ApiProblem] si le cœur refuse,
  /// [UnexpectedOfferResponse] si la réponse n'a pas la forme du contrat.
  Future<CurrentOffer?> loadCurrent();

  /// Accepte la proposition [offerId]. [idempotencyKey] est générée une fois par
  /// geste par l'appelant et réutilisée telle quelle au renvoi du même geste. Ne
  /// lève pas pour une coupure ou un refus : ils sont rendus par [OfferAnswerResult].
  Future<OfferAnswerResult> accept(String offerId, {required String idempotencyKey});

  /// Refuse la proposition [offerId]. Mêmes règles que [accept]. Le motif n'est
  /// pas demandé au chauffeur (corps facultatif du contrat, rien n'est envoyé).
  Future<OfferAnswerResult> decline(String offerId, {required String idempotencyKey});
}

/// Réponse du cœur qui n'a pas la forme du contrat : l'app n'en déduit rien.
class UnexpectedOfferResponse implements Exception {
  const UnexpectedOfferResponse();

  @override
  String toString() => 'UnexpectedOfferResponse';
}

/// Appels directs utilisés par [ApiOfferGateway] ; la version réelle
/// ([ApiOfferTransport]) s'appuie sur le client d'API du socle, les tests
/// fournissent un faux.
abstract interface class OfferTransport {
  /// Lecture directe.
  Future<ApiResponse> get(String path);

  /// Écriture directe, avec sa clé d'idempotence. Aucune mise en file.
  Future<ApiResponse> post(String path, {required String idempotencyKey});
}

/// [OfferTransport] du socle : client d'API de la session.
class ApiOfferTransport implements OfferTransport {
  const ApiOfferTransport(this.client, {required this.reads});

  final ApiClient client;

  /// Lectures ET envois sous la gestion de session (`401`, `403 TABLET_REVOKED` : fin de
  /// session). L'envoi rejoué après un renouvellement garde sa clé d'idempotence et son corps.
  final SessionReads reads;

  @override
  Future<ApiResponse> get(String path) => reads.get(client, path);

  @override
  Future<ApiResponse> post(String path, {required String idempotencyKey}) =>
      reads.send(() => client.post(path, idempotencyKey: idempotencyKey));
}

/// Codes d'erreur d'`acceptDispatchOffer` et `declineDispatchOffer` rangés pour
/// l'interface. Un code inconnu de cette version donne [OfferFailure.refused] (les
/// clients tolèrent un code inconnu, contrat `ErrorCode`).
OfferFailure offerFailureFromProblem(ApiProblem problem) {
  switch (problem.code) {
    case 'OFFER_EXPIRED':
      return OfferFailure.expired;
    case 'OFFER_ALREADY_ANSWERED':
      return OfferFailure.alreadyAnswered;
    case 'DRIVER_NOT_AVAILABLE':
      return OfferFailure.driverNotAvailable;
    case 'RESOURCE_NOT_FOUND':
      return OfferFailure.notFound;
    case 'UNAUTHENTICATED':
    case 'TABLET_IDENTITY_REQUIRED':
      return OfferFailure.sessionRequired;
    case 'FORBIDDEN':
    case 'ACCOUNT_DISABLED':
    case 'TABLET_REVOKED':
      return OfferFailure.forbidden;
  }
  return switch (problem.status) {
    401 => OfferFailure.sessionRequired,
    403 => OfferFailure.forbidden,
    404 => OfferFailure.notFound,
    _ => OfferFailure.refused,
  };
}

/// Attribution automatique d'après le contrat : `getCurrentDispatchOffer`,
/// `acceptDispatchOffer` et `declineDispatchOffer` (`docs/api/openapi.yaml`).
class ApiOfferGateway implements OfferGateway {
  const ApiOfferGateway(this._transport);

  final OfferTransport _transport;

  /// Chemin concret d'une opération du contrat dont le chemin porte `{offerId}`.
  static String pathFor(ApiOperation operation, String offerId) =>
      operation.path.replaceFirst('{offerId}', Uri.encodeComponent(offerId));

  @override
  Future<CurrentOffer?> loadCurrent() async {
    final ApiResponse response = await _transport.get(ApiOperation.getCurrentDispatchOffer.path);
    if (response.status == 204) return null;
    final DispatchOffer? offer = DispatchOffer.tryParse(response.json);
    if (offer == null) throw const UnexpectedOfferResponse();
    return CurrentOffer(offer: offer, serverTime: _serverTime(response.headers));
  }

  /// Heure du serveur lue dans `Date` (clés en minuscules), `null` si illisible.
  static DateTime? _serverTime(Map<String, String> headers) {
    final String? value = headers['date'];
    if (value == null) return null;
    try {
      return HttpDate.parse(value).toUtc();
    } on Exception {
      return null;
    }
  }

  @override
  Future<OfferAnswerResult> accept(String offerId, {required String idempotencyKey}) =>
      _answer(ApiOperation.acceptDispatchOffer, offerId, idempotencyKey);

  @override
  Future<OfferAnswerResult> decline(String offerId, {required String idempotencyKey}) =>
      _answer(ApiOperation.declineDispatchOffer, offerId, idempotencyKey);

  Future<OfferAnswerResult> _answer(
    ApiOperation operation,
    String offerId,
    String idempotencyKey,
  ) async {
    final ApiResponse response;
    try {
      response = await _transport.post(
        pathFor(operation, offerId),
        idempotencyKey: idempotencyKey,
      );
    } on RequestNotSent {
      // Coupure pendant le renouvellement du jeton, avant tout envoi : le cœur n'a rien reçu.
      // État « sans réseau » validé (le réseau est bien coupé), jamais « réponse envoyée » : ni
      // suspens ni rejeu automatique, la clé est gardée. L'indicateur se réaligne sur le réseau
      // à chaque seconde de la minuterie : le bouton revient dès que le réseau est de retour.
      return const OfferAnswerRetry(offline: true, neverRecorded: true);
    } on NetworkUnavailable {
      return const OfferAnswerRetry(offline: true);
    } on TokenRefreshUnavailable {
      // Point de jeton de Keycloak en panne (ADR 0040, point 7) : la session reste ouverte et
      // le geste se renvoie avec la même clé. Le cœur n'a rien enregistré (`401` ou aucun envoi).
      return const OfferAnswerRetry(offline: false, neverRecorded: true);
    } on ApiProblem catch (problem) {
      if (problem.canRetryWithSameKey) {
        return OfferAnswerRetry(
          offline: false,
          inProgress: problem.code == ApiProblem.keyInProgress,
          traceId: problem.traceId,
          retryAfter: problem.retryAfter,
        );
      }
      return OfferAnswerRefused(offerFailureFromProblem(problem), traceId: problem.traceId);
    }
    if (operation == ApiOperation.declineDispatchOffer) return const OfferDeclined();
    return OfferAccepted(rideId: _rideId(response.json));
  }

  /// Identifiant de la course dans le `Ride` rendu, `null` s'il n'est pas lisible.
  static String? _rideId(Object? json) {
    if (json is! Map<String, Object?>) return null;
    final Object? id = json['id'];
    return id is String && id.isNotEmpty ? id : null;
  }
}

/// Accès au cœur de l'écran de la course proposée. Par défaut, le client d'API de
/// la session (`outboxApiClientProvider`) que l'app fournit ; aucune file locale.
/// Les tests remplacent ce provider par un faux.
final Provider<OfferGateway> offerGatewayProvider = Provider<OfferGateway>(
  (Ref ref) => ApiOfferGateway(
    ApiOfferTransport(ref.watch(outboxApiClientProvider), reads: ref.watch(sessionReadsProvider)),
  ),
);
