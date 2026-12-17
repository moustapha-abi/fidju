import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

/// Renouvelle la session à l'ouverture de l'app et à chaque retour au premier plan
/// (L1-ACC-01, ADR 0086 ; contrat, « Durée de session » : « l'app renouvelle ses jetons à
/// chaque ouverture, dès que le réseau le permet, même si le jeton d'accès est encore
/// valable »).
///
/// Keycloak compte les 30 jours d'inactivité depuis le dernier renouvellement, pas depuis
/// l'ouverture de l'app : un passager qui ouvre l'app sans rien demander au cœur perdrait sa
/// session sans cela.
///
/// - Le renouvellement est **forcé**, jeton d'accès valable ou non : au démarrage, une fois
///   la session lue, et à chaque retour au premier plan. Pas juste après une connexion (les
///   jetons sont neufs). `SessionController.accessToken()` ne renouvelle que sous la marge
///   de 60 s, il ne convient pas : on appelle `renewAfterUnauthorized`, qui renouvelle
///   d'office, partage le renouvellement en cours avec les appels au cœur (un seul à la
///   fois), rend faux si la session est finie ou absente et lève sur une panne passagère.
///   Son nom dit « après un 401 », son rôle ici est seulement de forcer ; l'époque et la
///   version sont relevées juste avant l'appel (après la lecture de la session), donc la
///   méthode ne prend jamais le raccourci « déjà renouvelé ».
/// - Aucun jeton n'est lu, gardé ni journalisé.
/// - Une panne passagère (réseau, serveur) n'affiche rien et ne ferme pas la session : le
///   renouvellement repart au retour du réseau ou à l'ouverture suivante. Le réseau n'est
///   écouté qu'après une panne, et seul un retour (un état « hors ligne » vu, puis « en
///   ligne ») relance : l'état courant émis à l'abonnement ne relance pas, sinon un Keycloak
///   en panne et un réseau actif feraient une boucle sans pause.
/// - Un refus de Keycloak ou un jeton de renouvellement échu ferme la session, comme pour tout
///   autre appel : `sessionEndLoginProvider` ouvre alors l'écran du numéro.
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

  /// L'app a été masquée (`hidden`, `paused`) depuis le dernier retour au premier plan.
  bool _hidden = false;

  void start() {
    // Un vrai passage en arrière-plan : `hidden` ou `paused`. `inactive` puis `resumed` (volet
    // de notifications, demande d'autorisation du système) n'est pas une ouverture de l'app.
    _lifecycle = AppLifecycleListener(
      onHide: () => _hidden = true,
      onResume: () {
        if (!_hidden) return;
        _hidden = false;
        _renew();
      },
    );
    _ref.listen<AsyncValue<SessionState>>(sessionControllerProvider, (
      AsyncValue<SessionState>? previous,
      AsyncValue<SessionState> next,
    ) {
      final SessionState? session = next.value;
      if (session is SessionSignedIn) {
        // Session lue au démarrage seulement : ni après une connexion (jetons neufs), ni à
        // chaque renouvellement, qui republie lui aussi une session ouverte.
        if (previous?.value == null) _renew();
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
      final SessionController session = _ref.read(sessionControllerProvider.notifier);
      await _ref.read(sessionControllerProvider.future);
      // Relevées juste avant l'appel : la version courante évite le raccourci « déjà renouvelé ».
      await session.renewAfterUnauthorized(epoch: session.sessionEpoch, version: session.tokenVersion);
    } on Object {
      // Panne passagère : la session est gardée, rien n'est affiché. Un refus définitif
      // n'arrive pas ici : le contrôleur ferme la session et rend faux.
      failed = true;
    }
    _running = false;
    if (_disposed) return;
    if (!failed) {
      // Renouvelée : plus rien à attendre du réseau.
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
          // L'état courant est émis à l'abonnement : seul un retour (hors ligne, puis en ligne) compte.
          .skipWhile((bool online) => online)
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
