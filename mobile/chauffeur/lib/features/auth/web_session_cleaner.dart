import 'package:fidju_shared/fidju_shared.dart';
import 'package:webview_flutter/webview_flutter.dart';

/// Efface la session de la vue web : cookies, stockage web, cache et données de
/// formulaire (ADR 0055, règle 4 e).
abstract interface class WebSessionCleaner {
  Future<void> clear();
}

/// Effacement réel, par `webview_flutter`. Ces effacements valent pour tout
/// le processus : une vue web créée pour l'occasion suffit.
class WebViewSessionCleaner implements WebSessionCleaner {
  const WebViewSessionCleaner();

  @override
  Future<void> clear() async {
    await WebViewCookieManager().clearCookies();
    final WebViewController controller = WebViewController();
    await controller.clearCache();
    await controller.clearLocalStorage();
  }
}

/// Branche l'effacement sur les changements de session : à chaque déconnexion
/// (fin de service, « Ce n'est pas moi », autre compte) et à chaque fin de
/// session sans action du chauffeur (expiration, révocation).
///
/// À ajouter à `userScopeListenersProvider`, à côté de la file locale.
class WebSessionScopeListener implements UserScopeListener {
  const WebSessionScopeListener(this._cleaner);

  final WebSessionCleaner _cleaner;

  @override
  Future<void> onUserChanged() => _cleaner.clear();

  @override
  Future<void> onSessionExpired() => _cleaner.clear();
}
