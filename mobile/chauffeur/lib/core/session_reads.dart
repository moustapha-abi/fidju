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
/// Deux issues du runner n'existaient pas pour une lecture et sont ramenées à ce que les
/// écrans traitent déjà, sans message inventé :
/// - [SessionChanged] (déconnexion, expiration ou autre compte pendant la lecture) devient un
///   `401` : le jeton de cette requête n'est plus valable, c'est ce que dit le runner quand il
///   refuse de rejouer sous une autre session. Les écrans arrêtent leurs relectures
///   automatiques sur un `401`, et la réponse n'est jamais appliquée à la session suivante
///   (les contrôleurs sont vidés à chaque fin de session) ;
/// - [TokenRefreshUnavailable] (point de jeton injoignable, 5xx, assertion impossible à signer)
///   devient [NetworkUnavailable] : la session n'est PAS terminée, la lecture se refait au
///   retour du réseau comme pour toute coupure.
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
    } on TokenRefreshUnavailable {
      throw const NetworkUnavailable(NetworkFailure.unreachable);
    }
  }
}

/// Lectures du cœur de l'app, adossées à la session. Les tests de passerelle remplacent la
/// passerelle entière ; l'assemblage de `main()` n'a rien à surcharger.
final Provider<SessionReads> sessionReadsProvider = Provider<SessionReads>(
  (Ref ref) => SessionReads(ref.watch(sessionRequestRunnerProvider)),
);
