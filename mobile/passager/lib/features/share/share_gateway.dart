import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/api_providers.dart';

/// Résultat d'une demande de lien de partage.
sealed class ShareResult {
  const ShareResult();
}

/// Le cœur a répondu `201` : le lien existe ; [smsSent] dit si le SMS est parti, [url] est
/// l'adresse à partager, `null` si la réponse ne porte pas d'adresse web (rejeu d'un lien échu).
/// L'adresse porte le jeton : ni journalisée ni écrite sur l'appareil.
final class ShareCreated extends ShareResult {
  const ShareCreated({required this.smsSent, this.url});

  final bool smsSent;

  final String? url;
}

/// `409 RIDE_NOT_ACTIVE` : course terminée, payée ou annulée, aucun lien créé.
final class ShareRideNotActive extends ShareResult {
  const ShareRideNotActive();
}

/// `429` : trop de demandes. La même clé sert au réessai.
final class ShareRateLimited extends ShareResult {
  const ShareRateLimited();
}

/// `422 INVALID_PHONE_NUMBER`.
final class ShareInvalidPhone extends ShareResult {
  const ShareInvalidPhone();
}

/// Panne du cœur (`5xx` hors passerelle) : « L'envoi a échoué ». La même clé sert au réessai.
final class ShareServerError extends ShareResult {
  const ShareServerError();
}

/// Refus définitif (401, 403, 404, 400, autre 4xx) : la clé de cet envoi est épuisée.
final class ShareRefused extends ShareResult {
  const ShareRefused();
}

/// Pas de réponse utilisable (coupure, délai, passerelle, demande déjà en cours, succès
/// illisible) : le SMS a pu partir. Le réessai, avec la même clé, le dira.
final class ShareUnconfirmed extends ShareResult {
  const ShareUnconfirmed();
}

/// Accès de l'écran de partage au cœur. Remplaçable en test ([shareGatewayProvider]).
///
/// La demande part en APPEL DIRECT, jamais en file locale : sans réseau, rien n'est gardé ni
/// renvoyé (contrat, `createRideShareLink`, décision du 28 décembre 2026).
abstract interface class ShareGateway {
  /// Crée un lien pour la course [rideId] et demande son envoi par SMS à [recipientPhone].
  /// [idempotencyKey] est générée une fois par essai et réutilisée telle quelle au réessai.
  Future<ShareResult> sendBySms(
    String rideId, {
    required String recipientPhone,
    required String idempotencyKey,
  });

  /// Crée un lien pour la course [rideId] sans SMS (requête sans corps) : l'app le partage
  /// elle-même. [idempotencyKey] est propre à cette demande, jamais celle d'un SMS (le corps
  /// diffère).
  Future<ShareResult> createLink(String rideId, {required String idempotencyKey});
}

/// Partage d'après le contrat : `createRideShareLink` (`docs/api/openapi.yaml`). Ni le jeton,
/// ni l'adresse du lien, ni le numéro ne sont journalisés ni écrits sur l'appareil.
class ApiShareGateway implements ShareGateway {
  const ApiShareGateway(this.client, {this.runner});

  final ApiClient client;

  /// Sur `401`, la session renouvelle ses jetons et rejoue l'appel tel quel (même clé).
  final SessionRequestRunner? runner;

  @override
  Future<ShareResult> sendBySms(
    String rideId, {
    required String recipientPhone,
    required String idempotencyKey,
  }) => _create(rideId, <String, Object>{'recipientPhone': recipientPhone}, idempotencyKey);

  @override
  Future<ShareResult> createLink(String rideId, {required String idempotencyKey}) =>
      _create(rideId, null, idempotencyKey);

  Future<ShareResult> _create(String rideId, Object? body, String idempotencyKey) async {
    final String path = ApiOperation.createRideShareLink.path.replaceFirst(
      '{rideId}',
      Uri.encodeComponent(rideId),
    );
    try {
      Future<ApiResponse> send() => client.post(path, body: body, idempotencyKey: idempotencyKey);
      final SessionRequestRunner? runner = this.runner;
      final ApiResponse response = runner != null ? await runner.run(send) : await send();
      final Object? json = response.json;
      final Object? smsSent = json is Map<String, Object?> ? json['smsSent'] : null;
      final Object? url = json is Map<String, Object?> ? json['url'] : null;
      if (response.status != 201 || smsSent is! bool) return const ShareUnconfirmed();
      return ShareCreated(smsSent: smsSent, url: _webAddress(url));
    } on NetworkUnavailable {
      return const ShareUnconfirmed();
    } on ApiProblem catch (problem) {
      return _fromProblem(problem);
    }
  }

  /// Une adresse `http(s)` complète, sinon `null` : jamais autre chose n'est partagé.
  static String? _webAddress(Object? url) {
    if (url is! String) return null;
    final Uri? uri = Uri.tryParse(url);
    if (uri == null || !(uri.isScheme('https') || uri.isScheme('http'))) return null;
    return uri.host.isEmpty ? null : url;
  }

  static ShareResult _fromProblem(ApiProblem problem) {
    final int status = problem.status;
    if (status == 409 && problem.code == 'RIDE_NOT_ACTIVE') return const ShareRideNotActive();
    if (status == 409 && problem.code == ApiProblem.keyInProgress) {
      return const ShareUnconfirmed();
    }
    if (status == 429) return const ShareRateLimited();
    if (status == 422 && problem.code == 'INVALID_PHONE_NUMBER') return const ShareInvalidPhone();
    // Redirection, délai d'attente et passerelle : le cœur a pu traiter la demande.
    if (status == 408 || status == 502 || status == 504 || status < 400 || status > 599) {
      return const ShareUnconfirmed();
    }
    if (status >= 500) return const ShareServerError();
    return const ShareRefused();
  }
}

/// Accès au cœur du partage : le client d'API de l'app et l'enveloppe de session.
final Provider<ShareGateway> shareGatewayProvider = Provider<ShareGateway>(
  (Ref ref) => ApiShareGateway(
    ref.watch(apiClientProvider),
    runner: ref.watch(sessionRequestRunnerProvider),
  ),
);
