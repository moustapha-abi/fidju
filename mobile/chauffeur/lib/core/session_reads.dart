import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

/// Lectures directes du cœur (jamais mises en file) sous la gestion de session du socle.
///
/// Chaque lecture passe par [SessionRequestRunner] : un `401` provoque un seul renouvellement
/// des jetons puis un seul nouvel essai ; encore refusée, la session prend fin (écran « session
/// expirée »). Un `403 ACCOUNT_DISABLED`, `TABLET_REVOKED` ou `TABLET_IDENTITY_REQUIRED` la
/// termine sans nouvel essai (écran « Ce téléphone est désactivé » pour `TABLET_REVOKED`). Un
/// autre `403` (course refusée), un `404`, un `5xx` ou une coupure remontent tels quels et ne
/// touchent pas à la session. Même règle que l'envoi de la file et des positions
/// (`SessionCurrentUserSource.runAs`).
///
/// Une issue du runner n'existait pas pour une lecture et est ramenée à ce que les écrans
/// traitent déjà : [SessionChanged] (déconnexion, expiration ou autre compte pendant la
/// lecture) devient un `401`. C'est ce que dit le runner quand il refuse de rejouer sous une
/// autre session ; les écrans arrêtent leurs relectures automatiques sur un `401` et sont vidés
/// à chaque fin de session.
///
/// Les autres exceptions du renouvellement remontent telles quelles, en particulier
/// [TokenRefreshUnavailable] (point de jeton en panne, 5xx, assertion impossible à signer,
/// ADR 0040, point 7) : la session n'est PAS terminée, et chaque écran la traite comme toute
/// panne inattendue de lecture (« Lecture impossible » et « Actualiser », état gardé, relecture
/// automatique non arrêtée), et non comme une coupure du réseau. Exception : à l'ouverture de
/// « Encaisser en espèces » et de « Paiement par Wave », cette panne est traitée comme l'absence de
/// réseau (geste offert avec le montant de la dernière lecture de la course, action gardée en file,
/// issue #699). Elle couvre aussi `invalid_client` et `unauthorized_client` (ADR 0040, point 7). Un
/// vrai refus garde son comportement.
class SessionReads {
  const SessionReads(this._runner);

  final SessionRequestRunner _runner;

  /// `GET` de [path] (avec [query] éventuelle) sous la gestion de session.
  Future<ApiResponse> get(ApiClient client, String path, {Map<String, String>? query}) =>
      run(() => client.get(path, query: query));

  /// Exécute [read] sous la gestion de session (voir la description de la classe).
  Future<T> run<T>(Future<T> Function() read) async {
    try {
      return await _runner.run(read);
    } on SessionChanged {
      throw const ApiProblem(status: 401);
    }
  }
}

/// Lectures du cœur de l'app, adossées à la session. Les tests de passerelle remplacent la
/// passerelle entière ; l'assemblage de `main()` n'a rien à surcharger.
final Provider<SessionReads> sessionReadsProvider = Provider<SessionReads>(
  (Ref ref) => SessionReads(ref.watch(sessionRequestRunnerProvider)),
);
