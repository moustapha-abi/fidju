import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

/// Coupure du réseau survenue AVANT que la requête ne parte : le jeton d'accès devait être
/// renouvelé, ou son renouvellement après un `401` a échoué. Le cœur n'a rien reçu, ni rien
/// enregistré. C'est une [NetworkUnavailable] pour tout le code qui ne distingue pas : lectures,
/// file locale et écrans la traitent comme avant. Seul un envoi direct dont l'issue compte
/// (réponse à une proposition) s'en sert pour ne pas dire « envoyée » (issue #699).
class RequestNotSent extends NetworkUnavailable {
  const RequestNotSent(super.reason);
}

/// [AccessTokenSource] du client d'API : une coupure du réseau pendant le renouvellement du jeton
/// devient une [RequestNotSent], puisque la requête n'est alors pas partie.
class UnsentAwareTokenSource implements AccessTokenSource {
  const UnsentAwareTokenSource(this._inner);

  final AccessTokenSource _inner;

  @override
  Future<String?> accessToken() async {
    try {
      return await _inner.accessToken();
    } on RequestNotSent {
      rethrow;
    } on NetworkUnavailable catch (unavailable) {
      throw RequestNotSent(unavailable.reason);
    }
  }
}

/// Appels directs du cœur (jamais mis en file) sous la gestion de session du socle : les
/// lectures et les envois directs (réponse à une proposition, annulation, signalement).
///
/// Chaque appel passe par [SessionRequestRunner] : un `401` provoque un seul renouvellement
/// des jetons puis un seul nouvel essai ; encore refusé, la session prend fin (écran « session
/// expirée »). Un `403 ACCOUNT_DISABLED`, `TABLET_REVOKED` ou `TABLET_IDENTITY_REQUIRED` la
/// termine sans nouvel essai (écran « Ce téléphone est désactivé » pour `TABLET_REVOKED`). Un
/// autre `403` (course refusée), un `404`, un `409`, un `5xx` ou une coupure remontent tels
/// quels et ne touchent pas à la session. Même règle que l'envoi de la file et des positions
/// (`SessionCurrentUserSource.runAs`).
///
/// Un envoi rejoué après le renouvellement est la MÊME requête : même chemin, même corps, même
/// clé d'idempotence (le runner rappelle la fonction reçue, qui les a capturés une fois).
///
/// Une issue du runner n'existait pas pour un appel direct et est ramenée à ce que les écrans
/// traitent déjà : [SessionChanged] (déconnexion, expiration ou autre compte pendant l'appel)
/// devient un `401`. C'est ce que dit le runner quand il refuse de rejouer sous une autre
/// session ; les écrans arrêtent leurs relectures automatiques sur un `401` et sont vidés à
/// chaque fin de session. La réponse tardive d'un envoi n'est jamais montrée au chauffeur suivant :
/// annulation et signalement sont vidés par `ServiceScopeListener`, la réponse à une proposition
/// compare l'époque de la session prise à l'envoi (`offerSessionEpochProvider`) à l'époque courante.
///
/// Les autres exceptions du renouvellement remontent telles quelles, en particulier
/// [TokenRefreshUnavailable] (point de jeton en panne, 5xx, assertion impossible à signer,
/// ADR 0040, point 7) : la session n'est PAS terminée. Pour une lecture, chaque écran la traite
/// comme toute panne inattendue de lecture (« Lecture impossible » et « Actualiser », état
/// gardé, relecture automatique non arrêtée), et non comme une coupure du réseau. Exception : à
/// l'ouverture de « Encaisser en espèces » et de « Paiement par Wave », cette panne est traitée
/// comme l'absence de réseau (geste offert avec le montant de la dernière lecture de la course,
/// action gardée en file, issue #699). Pour un envoi direct, la passerelle la range dans son
/// résultat « renvoyable avec la même clé » (jamais « pas de réseau », jamais un refus). Elle
/// couvre aussi `invalid_client` et `unauthorized_client` (ADR 0040, point 7). Un vrai refus
/// garde son comportement.
///
/// [send] sert aux envois dont l'issue compte pour le chauffeur : une coupure du réseau pendant le
/// renouvellement du jeton, avant que la requête ne parte, y remonte en [RequestNotSent] (le cœur
/// n'a rien reçu), distincte d'une coupure pendant l'envoi lui-même (issue incertaine).
class SessionReads {
  const SessionReads(this._runner);

  final SessionRequestRunner _runner;

  /// `GET` de [path] (avec [query] éventuelle) sous la gestion de session.
  Future<ApiResponse> get(ApiClient client, String path, {Map<String, String>? query}) =>
      run(() => client.get(path, query: query));

  /// Exécute [request] (lecture ou envoi) sous la gestion de session (voir la description de
  /// la classe). [request] peut être rappelée une fois : elle ne doit rien générer à chaque
  /// appel (clé d'idempotence, corps).
  Future<T> run<T>(Future<T> Function() request) async {
    try {
      return await _runner.run(request);
    } on SessionChanged {
      throw const ApiProblem(status: 401);
    }
  }

  /// Comme [run], pour un envoi direct dont le chauffeur doit savoir s'il est parti : une coupure
  /// survenue avant le départ de la requête (jeton à renouveler, renouvellement après un `401`)
  /// remonte en [RequestNotSent]. Une coupure ou un délai dépassé pendant l'envoi lui-même reste
  /// une [NetworkUnavailable] ordinaire : le cœur a pu enregistrer l'action.
  Future<T> send<T>(Future<T> Function() request) async {
    // Vrai dès que la requête elle-même a échoué faute de réseau, après son départ.
    bool leftTheDevice = false;
    try {
      return await run(() async {
        try {
          return await request();
        } on RequestNotSent {
          rethrow;
        } on NetworkUnavailable {
          leftTheDevice = true;
          rethrow;
        }
      });
    } on RequestNotSent {
      rethrow;
    } on NetworkUnavailable catch (unavailable) {
      // Hors de la requête : le renouvellement des jetons après un `401` a échoué.
      if (leftTheDevice) rethrow;
      throw RequestNotSent(unavailable.reason);
    }
  }
}

/// Appels directs du cœur de l'app, adossés à la session. Les tests de passerelle remplacent la
/// passerelle entière ; l'assemblage de `main()` n'a rien à surcharger.
final Provider<SessionReads> sessionReadsProvider = Provider<SessionReads>(
  (Ref ref) => SessionReads(ref.watch(sessionRequestRunnerProvider)),
);
