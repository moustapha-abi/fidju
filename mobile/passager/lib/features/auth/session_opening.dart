import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

/// Renouvelle la session à l'ouverture de l'app et à chaque retour au premier plan
/// (L1-ACC-01, ADR 0086 : « renouvellement à l'ouverture de l'app »).
///
/// Keycloak compte les 30 jours d'inactivité depuis le dernier renouvellement, pas
/// depuis l'ouverture de l'app : un passager qui ouvre l'app sans rien demander au
/// cœur perdrait sa session sans cela.
///
/// - Le renouvellement est celui de `SessionController.accessToken()` : il ne part que
///   si le jeton d'accès expire dans moins de `SessionConfig.refreshMargin` (60 s). Le
///   jeton d'accès vit 5 minutes : un jeton encore valable prouve un renouvellement
///   récent, rien ne part. Un seul renouvellement à la fois, partagé avec tout appel
///   au cœur qui part en même temps. Aucune durée ni boucle n'est ajoutée ici.
/// - La valeur rendue (un jeton) n'est ni gardée ni journalisée.
/// - Une panne passagère (réseau, serveur) n'affiche rien et ne ferme pas la session :
///   le renouvellement repart au retour du réseau (une fois par retour) ou à
///   l'ouverture suivante. Le réseau n'est écouté qu'après une panne.
/// - Un refus de Keycloak ou un jeton de renouvellement échu ferme la session, comme
///   pour tout autre appel : `sessionEndLoginProvider` ouvre alors l'écran du numéro.
///
/// À surveiller depuis l'application (`ref.watch`).
final Provider<void> sessionOpeningProvider = Provider<void>((Ref ref) {
  final _SessionOpening opening = _SessionOpening(ref);
  ref.onDispose(opening.dispose);
  opening.start();
});

class _SessionOpening {
  _SessionOpening(this._ref);

  final Ref _ref;
  AppLifecycleListener? _lifecycle;
  StreamSubscription<bool>? _network;

  /// Un renouvellement lancé ici est en cours : un retour au premier plan pendant ce
  /// temps n'en lance pas un second.
  bool _running = false;
  bool _disposed = false;

  void start() {
    _lifecycle = AppLifecycleListener(onResume: _renew);
    _ref.listen<AsyncValue<SessionState>>(sessionControllerProvider, (
      AsyncValue<SessionState>? previous,
      AsyncValue<SessionState> next,
    ) {
      final SessionState? session = next.value;
      if (session is SessionSignedIn) {
        // Première session connue ouverte (lecture au démarrage, ou connexion) : pas à
        // chaque renouvellement, qui republie lui aussi une session ouverte.
        if (previous?.value is! SessionSignedIn) _renew();
      } else if (session != null) {
        // Session fermée : plus rien à renouveler, plus rien à attendre.
        _stopWaitingForNetwork();
      }
    }, fireImmediately: true);
  }

  void dispose() {
    _disposed = true;
    _lifecycle?.dispose();
    _lifecycle = null;
    _stopWaitingForNetwork();
  }

  void _renew() {
    if (_disposed || _running) return;
    if (_ref.read(sessionControllerProvider).value is! SessionSignedIn) return;
    _running = true;
    unawaited(_run());
  }

  Future<void> _run() async {
    bool failed = false;
    try {
      await _ref.read(sessionControllerProvider.notifier).accessToken();
    } on Object {
      // Panne passagère : la session est gardée, rien n'est affiché. Un refus définitif
      // n'arrive pas ici : le contrôleur ferme la session et rend `null`.
      failed = true;
    }
    _running = false;
    if (_disposed) return;
    if (!failed) {
      // Renouvelée (ou jeton encore valable) : plus rien à attendre du réseau.
      _stopWaitingForNetwork();
    } else if (_ref.read(sessionControllerProvider).value is SessionSignedIn) {
      _waitForNetwork();
    }
  }

  /// Au retour du réseau, une seule fois : l'abonnement se défait avant de relancer.
  void _waitForNetwork() {
    if (_network != null) return;
    try {
      _network = _ref
          .read(networkStatusProvider)
          .onlineChanges
          .where((bool online) => online)
          .listen((bool _) {
            _stopWaitingForNetwork();
            _renew();
          }, onError: (Object _) {});
    } on Object {
      // État du réseau illisible : le renouvellement repart à l'ouverture suivante.
    }
  }

  void _stopWaitingForNetwork() {
    final StreamSubscription<bool>? network = _network;
    _network = null;
    if (network != null) unawaited(network.cancel());
  }
}
