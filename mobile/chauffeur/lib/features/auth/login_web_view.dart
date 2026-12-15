import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/widgets.dart';
import 'package:webview_flutter/webview_flutter.dart';
import 'package:webview_flutter_android/webview_flutter_android.dart';

import 'driver_login_failure.dart';
import 'login_navigation_policy.dart';

/// Réglages de la vue web de connexion (ADR 0055, règles 4 a, 4 b, 4 f et 4 g).
class LoginWebViewSettings {
  const LoginWebViewSettings({required this.debuggingEnabled});

  /// Drapeau explicite de développement (`--dart-define=FIDJU_WEBVIEW_DEBUG=true`),
  /// faux par défaut. Il ne suffit pas : le débogage exige aussi une compilation
  /// de débogage.
  static const bool developmentFlag = bool.fromEnvironment('FIDJU_WEBVIEW_DEBUG');

  /// Réglages d'une version donnée. Le débogage de la vue web est coupé par
  /// défaut, y compris dans une compilation de débogage : l'APK de recette est
  /// compilé en débogage et le débogage y est interdit (ADR 0055, règle 4 g).
  /// Il ne s'active que si la compilation est de débogage ET que le drapeau
  /// explicite [developmentFlag] est passé.
  factory LoginWebViewSettings.forBuild({
    bool debugMode = kDebugMode,
    bool explicitFlag = developmentFlag,
  }) => LoginWebViewSettings(debuggingEnabled: debugMode && explicitFlag);

  /// Le JavaScript de la page est actif : la bascule « Afficher » du mot de passe
  /// est le script du thème Keycloak (ADR 0059). Ce n'est pas une interface au
  /// sens de la règle 4 a : aucun canal ne relie la page au code de l'app, et
  /// l'app n'exécute aucun script dans la page ni ne lit son contenu.
  bool get pageScriptEnabled => true;

  /// Aucune interface JavaScript entre la page et l'app (règle 4 a).
  bool get hasScriptBridge => false;

  /// Aucune nouvelle fenêtre (règle 4 c).
  bool get allowsNewWindows => false;

  /// La vue web est exclue de la saisie automatique d'Android (règle 4 f) :
  /// `MainActivity` l'impose à toute l'activité (voir
  /// `mobile/scripts/appliquer-reglages-plateforme.sh`).
  bool get excludedFromAutofill => true;

  final bool debuggingEnabled;
}

/// Décide des navigations de la vue web et rapporte les échecs. Sans dépendance à
/// `webview_flutter`, pour être testée directement.
class LoginWebViewGate {
  LoginWebViewGate({required this.policy, required this.onReturn, required this.onFailure});

  final LoginNavigationPolicy policy;

  /// Appelée avec l'adresse de retour interceptée (jamais chargée).
  final void Function(Uri returnUrl) onReturn;

  /// Appelée pour une erreur de certificat ou de chargement du document principal.
  final void Function(DriverLoginFailure failure) onFailure;

  /// Vrai si la navigation est admise. Refusés : cadres intégrés et nouvelles
  /// fenêtres (`isMainFrame` faux), schémas autres que https, toute adresse hors
  /// liste blanche, adresse de retour (interceptée à la place).
  bool allowNavigation(String url, {required bool isMainFrame}) {
    if (!isMainFrame) return false;
    final Uri? uri = Uri.tryParse(url);
    if (uri == null) return false;
    switch (policy.decideMainFrame(uri)) {
      case MainFrameDecision.allow:
        return true;
      case MainFrameDecision.returnAddress:
        onReturn(uri);
        return false;
      case MainFrameDecision.deny:
        return false;
    }
  }

  /// Erreur de certificat : le chargement est annulé, jamais ignoré.
  void sslError() => onFailure(DriverLoginFailure.insecureConnection);

  /// Réponse HTTP d'erreur du serveur (500 et plus) à [requestUri]. Seules comptent celles
  /// d'une adresse du document principal (page de Keycloak) : l'erreur d'une
  /// sous-ressource (feuille de style, script, image) n'est pas un échec de
  /// connexion. Sans cela, une panne 500, 502 ou 503 laisserait la page d'erreur
  /// du serveur sans le bouton natif « Réessayer ».
  void httpError({required Uri? requestUri, required int? status}) {
    if (requestUri == null || status == null || status < 500) return;
    if (policy.decideMainFrame(requestUri) != MainFrameDecision.allow) return;
    onFailure(DriverLoginFailure.serverError);
  }

  /// Erreur de chargement du document principal (réseau coupé en route).
  void loadError({required bool isMainFrame}) {
    if (isMainFrame) onFailure(DriverLoginFailure.noNetwork);
  }
}

/// Transmet à Android le réglage d'inspection du contenu web, `false` compris.
/// [enable] est remplaçable pour les tests.
Future<void> applyWebViewDebugging(
  LoginWebViewSettings settings, {
  Future<void> Function(bool enabled) enable = AndroidWebViewController.enableDebugging,
}) => enable(settings.debuggingEnabled);

/// Paramètres de la fabrique de la vue web.
class LoginWebViewParams {
  const LoginWebViewParams({
    required this.initialUrl,
    required this.policy,
    required this.onReturn,
    required this.onFailure,
  });

  final Uri initialUrl;
  final LoginNavigationPolicy policy;
  final void Function(Uri returnUrl) onReturn;
  final void Function(DriverLoginFailure failure) onFailure;
}

typedef LoginWebViewBuilder = Widget Function(BuildContext context, LoginWebViewParams params);

/// Fabrique réelle de la vue web.
Widget buildLoginWebView(BuildContext context, LoginWebViewParams params) => LoginWebView(params: params);

/// Vue web intégrée qui affiche la page de connexion de Keycloak, sans barre
/// d'adresse. Le code Dart n'exécute aucun script dans la page et n'en lit rien.
class LoginWebView extends StatefulWidget {
  const LoginWebView({super.key, required this.params});

  final LoginWebViewParams params;

  @override
  State<LoginWebView> createState() => _LoginWebViewState();
}

class _LoginWebViewState extends State<LoginWebView> {
  late final WebViewController _controller;
  late final LoginWebViewGate _gate;

  @override
  void initState() {
    super.initState();
    _gate = LoginWebViewGate(
      policy: widget.params.policy,
      onReturn: widget.params.onReturn,
      onFailure: widget.params.onFailure,
    );
    final LoginWebViewSettings settings = LoginWebViewSettings.forBuild();
    final WebViewController controller = WebViewController()
      ..setJavaScriptMode(JavaScriptMode.unrestricted)
      ..setBackgroundColor(FidjuColors.white)
      ..setNavigationDelegate(
        NavigationDelegate(
          onNavigationRequest: (NavigationRequest request) =>
              _gate.allowNavigation(request.url, isMainFrame: request.isMainFrame)
              ? NavigationDecision.navigate
              : NavigationDecision.prevent,
          onSslAuthError: (SslAuthError error) {
            unawaited(error.cancel());
            _gate.sslError();
          },
          onHttpError: (HttpResponseError error) =>
              _gate.httpError(requestUri: error.request?.uri, status: error.response?.statusCode),
          onWebResourceError: (WebResourceError error) =>
              _gate.loadError(isMainFrame: error.isForMainFrame ?? true),
        ),
      );
    // La page ne demande ni position, ni caméra, ni micro : toute demande est refusée.
    unawaited(controller.platform.setOnPlatformPermissionRequest(
      (PlatformWebViewPermissionRequest request) => request.deny(),
    ));
    final Object platform = controller.platform;
    if (platform is AndroidWebViewController) {
      // Toujours appelé, avec `false` par défaut : une app Android débogable
      // active sinon l'inspection de la vue web d'elle-même. Appelé avant tout
      // chargement.
      unawaited(applyWebViewDebugging(settings));
      // Ni fichiers locaux, ni fournisseurs de contenu (content://) : la page de
      // connexion n'en a pas besoin (règle 4 b). Géolocalisation refusée.
      unawaited(platform.setAllowFileAccess(false));
      unawaited(platform.setAllowContentAccess(false));
      unawaited(platform.setGeolocationPermissionsPromptCallbacks(
        onShowPrompt: (GeolocationPermissionsRequestParams _) async =>
            const GeolocationPermissionsResponse(allow: false, retain: false),
      ));
    }
    _controller = controller;
    unawaited(controller.loadRequest(widget.params.initialUrl));
  }

  @override
  Widget build(BuildContext context) => WebViewWidget(controller: _controller);
}
