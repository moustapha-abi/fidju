import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../app_router.dart';
import '../../core/router_locations.dart';
import '../account/account_deletion_controller.dart';
import '../account/account_routes.dart';
import '../cancel/cancel_route.dart';
import '../ride/order/order_controller.dart';
import '../ride/tracking/tracking_route.dart';
import 'return_location.dart';

/// Une session terminée sans que le passager l'ait demandé ouvre l'écran du numéro,
/// avec la raison (L1-ACC-01, ADR 0086 : « retour à l'écran du numéro quand la session
/// a pris fin »).
///
/// - Quand la session passe à [SessionExpired] : à la lecture du démarrage (30 jours ou
///   90 jours écoulés, jetons illisibles) comme en cours d'usage (refus de Keycloak).
///   Jamais pour [SessionSignedOut] (première installation, déconnexion volontaire), ni
///   pour un compte désactivé : son message reste celui des écrans concernés.
/// - L'écran s'ouvre par `push`, au-dessus de l'écran courant, avec cet écran pour route
///   de retour : le passager qui revient en arrière retrouve destination et prix sans
///   compte (ADR 0061, décision 3). L'écran d'annulation, qui n'existe qu'au-dessus du
///   suivi, a le suivi pour route de retour.
/// - Une seule fois par fin de session, et jamais si l'écran du numéro est déjà affiché
///   (le flux de « Commander » l'ouvre lui-même). Une commande en cours d'envoi quand la
///   session prend fin attend cette connexion (`OrderController`, phase `awaitingLogin`) et
///   repart seule, une fois ; si le passager revient en arrière sans se connecter, elle est
///   abandonnée.
///   Une nouvelle session ouverte, puis terminée, ouvre de nouveau l'écran.
/// - Au démarrage, le routeur n'est monté qu'une fois la session lue : l'écran n'est
///   ouvert qu'une fois que le routeur a sa configuration, sinon la pile n'aurait pas
///   d'accueil dessous.
///
/// À surveiller depuis l'application (`ref.watch`).
final Provider<void> sessionEndLoginProvider = Provider<void>((Ref ref) {
  // Cette fin de session a déjà été traitée (écran ouvert, ou rien à ouvrir).
  bool handled = false;
  ref.listen<AsyncValue<SessionState>>(sessionControllerProvider, (
    AsyncValue<SessionState>? previous,
    AsyncValue<SessionState> next,
  ) {
    final SessionState? session = next.value;
    if (session == null) return;
    if (session is! SessionExpired) {
      handled = false;
      return;
    }
    if (handled) return;
    handled = true;
    if (_opensLogin(session)) _afterNextFrame(() => _openLogin(ref));
  }, fireImmediately: true);
});

/// Vrai pour une fin de session qui ramène à l'écran du numéro : toutes, sauf le compte
/// désactivé, que reconnecter ne règle pas.
bool _opensLogin(SessionState? session) =>
    session is SessionExpired && session.reason != SessionEndReason.accountDisabled;

void _afterNextFrame(VoidCallback callback) {
  final WidgetsBinding binding = WidgetsBinding.instance;
  binding.addPostFrameCallback((Duration _) => callback());
  binding.ensureVisualUpdate();
}

void _openLogin(Ref ref) {
  if (!ref.mounted) return;
  // La session a pu être reprise (ou finir autrement) pendant l'attente.
  if (!_opensLogin(ref.read(sessionControllerProvider).value)) return;
  // La suppression du compte décide elle-même de l'écran à montrer (L1-ACC-03).
  if (ref.read(accountDeletionProvider.notifier).ownsSessionEnd) return;
  final GoRouter router = ref.read(appRouterProvider);
  final List<String> paths = openPaths(router);
  if (paths.isEmpty) {
    // Routeur pas encore monté (écran d'attente de la session) : un `push` ici laisserait
    // une pile sans accueil. Réessai à l'image suivante, tant que la fin de session dure.
    _afterNextFrame(() => _openLogin(ref));
    return;
  }
  if (paths.contains(loginLocation)) return;
  final Future<void> closed = router.push<void>(loginLocationFor(_returnPathFor(paths.last)));
  // Fermé par un retour en arrière sans connexion : une commande en attente de cette
  // connexion est abandonnée (elle ne repartirait pas à une connexion sans rapport).
  unawaited(
    closed.then((_) {
      if (ref.mounted) ref.read(orderProvider.notifier).abandonLogin();
    }),
  );
}

/// Route à rejoindre après la connexion : l'écran courant, sauf l'annulation, qui ne
/// vit qu'au-dessus du suivi, et la suppression du compte, qui ramène à « Compte ».
String _returnPathFor(String current) => switch (current) {
  cancelRoutePath => trackingRoutePath,
  accountDeletionRoutePath => accountRoutePath,
  _ => current,
};
