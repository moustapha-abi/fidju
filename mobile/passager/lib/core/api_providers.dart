import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

/// Client Keycloak public de l'app passager (`infra/keycloak/realm-fidju.json`).
const String passengerKeycloakClientId = 'fidju-passenger-app';

/// Adresse du cœur, lue par `--dart-define=FIDJU_API_BASE_URL` (https obligatoire
/// hors debug : sans adresse valide, l'app refuse de démarrer).
final Provider<ApiConfig> apiConfigProvider = Provider<ApiConfig>(
  (Ref ref) => ApiConfig.fromEnvironment(),
);

/// Émetteur Keycloak, lu par `--dart-define=FIDJU_KEYCLOAK_ISSUER`.
final Provider<KeycloakConfig> keycloakConfigProvider = Provider<KeycloakConfig>(
  (Ref ref) => KeycloakConfig.fromEnvironment(clientId: passengerKeycloakClientId),
);

/// Client d'API de l'app : le jeton de la session est joint aux appels
/// authentifiés.
final Provider<ApiClient> apiClientProvider = Provider<ApiClient>((Ref ref) {
  final ApiClient client = ApiClient(
    config: ref.watch(apiConfigProvider),
    tokens: ref.watch(sessionAccessTokenSourceProvider),
  );
  ref.onDispose(client.close);
  return client;
});

/// Branche la session de `fidju_shared` sur le client Keycloak public de l'app
/// passager : renouvellement des jetons et fin de session.
final passengerSessionOverrides = [
  tokenRefresherProvider.overrideWith(
    (Ref ref) => PublicClientTokenRefresher(config: ref.watch(keycloakConfigProvider)),
  ),
  sessionEnderProvider.overrideWith(
    (Ref ref) => KeycloakSessionEnder(config: ref.watch(keycloakConfigProvider)),
  ),
];
