import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:http/http.dart' as http;

import '../features/auth/tablet_token_client.dart';

/// Adresse du cœur : fournie par `main()` après lecture de
/// `--dart-define=FIDJU_API_BASE_URL` (une valeur invalide arrête l'app avant `runApp`).
final Provider<ApiConfig> apiConfigProvider = Provider<ApiConfig>(
  (Ref ref) => throw StateError('apiConfigProvider doit être fourni par main().'),
);

/// Transport HTTP du client d'API : `null` pour celui du système, remplacé par
/// une doublure dans les tests.
final Provider<http.Client?> apiHttpClientProvider = Provider<http.Client?>((Ref ref) => null);

/// Client d'API de l'app : le jeton de la session est joint à chaque appel.
final Provider<ApiClient> apiClientProvider = Provider<ApiClient>((Ref ref) {
  final ApiClient client = ApiClient(
    config: ref.watch(apiConfigProvider),
    httpClient: ref.watch(apiHttpClientProvider),
    tokens: ref.watch(sessionAccessTokenSourceProvider),
  );
  ref.onDispose(client.close);
  return client;
});

/// Signature de l'assertion du client de la tablette (Keystore, ADR 0040). Sans
/// implémentation fournie, le renouvellement échoue en panne passagère.
final Provider<ClientAssertionSigner> clientAssertionSignerProvider = Provider<ClientAssertionSigner>(
  (Ref ref) => const UnconfiguredClientAssertionSigner(),
);
