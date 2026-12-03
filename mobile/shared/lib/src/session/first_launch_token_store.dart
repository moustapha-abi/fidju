import 'session_tokens.dart';
import 'token_store.dart';

/// Marqueur de premier lancement, rangé hors du stockage sécurisé (donc hors du
/// trousseau iOS, qui survit à la désinstallation). Ne porte aucune donnée
/// personnelle : il est présent ou absent.
abstract interface class FirstLaunchMarker {
  /// `true` si le marqueur a déjà été posé par un lancement précédent.
  Future<bool> isSet();

  /// Pose le marqueur.
  Future<void> set();
}

/// [TokenStore] qui efface la session héritée d'une installation précédente
/// avant sa première lecture (ADR 0066, story L1-ACC-04).
///
/// Au premier appel, quel qu'il soit :
/// 1. si le marqueur est présent, rien n'est effacé : la session est conservée ;
/// 2. sinon, les jetons (`fidju.session.tokens`) et le dernier utilisateur
///    connu (`fidju.session.last_user`) sont effacés, **puis** le marqueur est
///    posé.
///
/// Si le marqueur est illisible ou si l'effacement échoue, l'erreur est
/// propagée à l'appelant : la session n'est pas lue (le contrôleur de session
/// la traite comme « aucune session »), le marqueur n'est pas posé et la
/// préparation est retentée à l'appel suivant, puis au lancement suivant. Si
/// seule la pose du marqueur échoue, le magasin reste utilisable pour ce
/// lancement ; l'effacement sera refait au lancement suivant (le passager devra
/// se reconnecter : côté sûr, jamais une session héritée).
class FirstLaunchTokenStore implements TokenStore {
  FirstLaunchTokenStore({required this.inner, required this.marker});

  /// Magasin protégé (stockage sécurisé).
  final TokenStore inner;

  /// Marqueur de premier lancement.
  final FirstLaunchMarker marker;
  Future<void>? _ready;

  Future<void> _ensureReady() {
    final Future<void> ready = _ready ??= _prepare();
    return ready.catchError((Object error, StackTrace stack) {
      // Échec : le prochain appel recommence depuis le début.
      _ready = null;
      Error.throwWithStackTrace(error, stack);
    });
  }

  Future<void> _prepare() async {
    if (await marker.isSet()) return;
    await inner.clear();
    await inner.clearLastUserId();
    try {
      await marker.set();
    } on Object {
      // Marqueur non posé : l'effacement sera refait au prochain lancement.
    }
  }

  @override
  Future<SessionTokens?> read() async {
    await _ensureReady();
    return inner.read();
  }

  @override
  Future<void> write(SessionTokens tokens) async {
    await _ensureReady();
    return inner.write(tokens);
  }

  @override
  Future<void> clear() async {
    await _ensureReady();
    return inner.clear();
  }

  @override
  Future<String?> readLastUserId() async {
    await _ensureReady();
    return inner.readLastUserId();
  }

  @override
  Future<void> clearLastUserId() async {
    await _ensureReady();
    return inner.clearLastUserId();
  }
}
