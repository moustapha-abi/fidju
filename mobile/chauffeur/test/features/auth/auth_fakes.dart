import 'dart:async';
import 'dart:convert';

import 'package:chauffeur/features/auth/auth_providers.dart';
import 'package:chauffeur/features/auth/driver_auth_config.dart';
import 'package:chauffeur/features/auth/driver_login_failure.dart';
import 'package:chauffeur/features/auth/login_web_view.dart';
import 'package:chauffeur/features/auth/network_probe.dart';
import 'package:chauffeur/features/auth/secure_screen.dart';
import 'package:chauffeur/features/auth/web_session_cleaner.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/planning/planning_gateway.dart';
import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;

import '../offer/offer_fakes.dart' show FakeNetwork;
import '../service/service_fakes.dart';

/// Valeurs fictives : aucune configuration de production.
final DriverAuthConfig testConfig = DriverAuthConfig.parse(
  origin: 'https://keycloak.exemple.test',
  clientId: 'fidju-tablette-test',
  redirectUri: 'sn.fidju.chauffeur:/retour-test',
);

/// Jeton non signé aux revendications choisies.
String driverJwt({
  String sub = 'chauffeur-1',
  String? azp = 'fidju-tablette-test',
  List<String> roles = const <String>['DRIVER'],
  String marker = 'a',
}) {
  String part(Map<String, Object?> json) => base64Url.encode(utf8.encode(jsonEncode(json))).replaceAll('=', '');
  return '${part(<String, Object?>{'alg': 'none'})}.'
      '${part(<String, Object?>{
        'sub': sub,
        'azp': ?azp,
        'realm_access': <String, Object?>{'roles': roles},
        'jti': marker,
      })}.signature-$marker';
}

SessionGrant grantFor(String accessToken, {String refreshToken = 'renouvellement-fictif'}) => SessionGrant(
  accessToken: accessToken,
  refreshToken: refreshToken,
  expiresIn: 300,
  refreshExpiresIn: 3600,
);

/// Journal commun des appels, pour vérifier leur ordre.
class CallLog {
  final List<String> events = <String>[];
}

class FakeProbe implements NetworkProbe {
  FakeProbe(this.log, {this.online = true});
  final CallLog log;
  bool online;
  int calls = 0;

  @override
  Future<bool> canReach(String host) async {
    calls++;
    log.events.add('reseau');
    return online;
  }
}

class FakeCleaner implements WebSessionCleaner {
  FakeCleaner(this.log);
  final CallLog log;
  int clears = 0;
  bool fail = false;

  @override
  Future<void> clear() async {
    clears++;
    log.events.add('efface');
    if (fail) throw StateError('effacement impossible');
  }
}

class FakeExchanger implements TabletCodeExchanger {
  FakeExchanger(this.log);
  final CallLog log;
  Object? failWith;
  SessionGrant? grant;

  /// Retient l'échange tant qu'il n'est pas terminé.
  Completer<void>? gate;
  final List<Map<String, String>> received = <Map<String, String>>[];

  @override
  Future<SessionGrant> exchange({
    required String code,
    required String codeVerifier,
    required Uri redirectUri,
  }) async {
    log.events.add('echange');
    await gate?.future;
    received.add(<String, String>{'code': code, 'verifier': codeVerifier, 'redirect': redirectUri.toString()});
    if (failWith != null) throw failWith!;
    return grant ?? grantFor(driverJwt());
  }
}

class FakeEnder implements SessionEnder {
  final List<String> ended = <String>[];

  @override
  Future<void> end(String refreshToken) async => ended.add(refreshToken);
}

class FakeSecure implements SecureScreen {
  final List<bool> calls = <bool>[];

  @override
  Future<void> setSecure({required bool secure}) async => calls.add(secure);
}

/// Session en mémoire : l'état de départ est fixé, `signIn` le fait passer à « connecté ».
class FakeSessionController extends SessionController {
  FakeSessionController(this.initial, {this.signInFails = false, this.gate});

  final SessionState initial;

  /// Retient la lecture de la session tant qu'il n'est pas terminé (démarrage).
  final Completer<void>? gate;
  final bool signInFails;
  final List<SessionGrant> signedIn = <SessionGrant>[];

  @override
  Future<SessionState> build() async {
    await gate?.future;
    return initial;
  }

  /// Fin de session constatée pendant que l'app tourne (renouvellement refusé, `403`…).
  void endWith(SessionEndReason reason) => state = AsyncData<SessionState>(SessionExpired(reason));

  /// Déconnexion volontaire.
  void leave() => state = const AsyncData<SessionState>(SessionSignedOut());

  @override
  Future<void> signIn(SessionGrant grant) async {
    if (signInFails) throw const SessionException('Ouverture impossible.');
    signedIn.add(grant);
    state = AsyncData<SessionState>(
      SessionSignedIn(userId: 'chauffeur-1', accessTokenExpiresAt: DateTime.utc(2030)),
    );
  }
}

SessionState signedInState() => SessionSignedIn(userId: 'chauffeur-1', accessTokenExpiresAt: DateTime.utc(2030));

/// Remplace la vue web (la page de Keycloak n'existe pas dans les tests) par un
/// emplacement neutre et garde les paramètres reçus.
class PlaceholderWebView {
  LoginWebViewParams? params;

  Widget build(BuildContext context, LoginWebViewParams p) {
    params = p;
    return const SizedBox.expand(key: ValueKey('vue-web-remplacee'));
  }
}

class AuthHarness {
  AuthHarness({
    SessionState? session,
    bool online = true,
    Completer<void>? sessionGate,
    bool signInFails = false,
    this.shiftGateway,
  }) : session = FakeSessionController(
        session ?? const SessionSignedOut(),
        gate: sessionGate,
        signInFails: signInFails,
      ) {
    probe = FakeProbe(log, online: online);
    cleaner = FakeCleaner(log);
    exchanger = FakeExchanger(log);
  }

  final CallLog log = CallLog();
  late final FakeProbe probe;
  late final FakeCleaner cleaner;
  late final FakeExchanger exchanger;
  final FakeEnder ender = FakeEnder();
  final FakeSecure secure = FakeSecure();
  final FakeSessionController session;
  final PlaceholderWebView webView = PlaceholderWebView();

  /// Passerelle du service ; une passerelle vide par défaut.
  final FakeShiftGateway? shiftGateway;

  List<Override> get overrides => <Override>[
    driverAuthConfigProvider.overrideWithValue(testConfig),
    networkProbeProvider.overrideWithValue(probe),
    webSessionCleanerProvider.overrideWithValue(cleaner),
    tabletCodeExchangerProvider.overrideWithValue(exchanger),
    sessionEnderProvider.overrideWithValue(ender),
    secureScreenProvider.overrideWithValue(secure),
    loginWebViewBuilderProvider.overrideWithValue(webView.build),
    sessionControllerProvider.overrideWith(() => session),
    // L'écran de service est la route protégée : ni file ni réseau réels.
    shiftGatewayProvider.overrideWithValue(shiftGateway ?? FakeShiftGateway()),
    closeGatewayProvider.overrideWithValue(FakeCloseGateway()),
    planningGatewayProvider.overrideWithValue(FakePlanningGateway()),
    networkStatusProvider.overrideWithValue(FakeNetwork()),
  ];
}
