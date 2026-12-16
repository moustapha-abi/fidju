import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

/// Relie la file locale aux changements de session (ADR 0014, point 7 et arbitrage 3).
///
/// Le socle prévient ses écouteurs sans dire quel compte est concerné ; ce lien rend à la
/// file ce qu'elle attend :
/// - changement de compte ou déconnexion : les actions pas encore isolées du compte
///   précédent sont purgées avant toute nouvelle action (`onUserChanged(null)`) ;
/// - session expirée : les actions en attente sont mises à l'écart, ni envoyées ni
///   montrées, jusqu'à la reconnexion de leur auteur ou les 72 heures. Le compte n'est pas
///   donné par le socle : la file n'en garde qu'un seul non isolé à la fois, on le relit.
///
/// Aucune exception ne reprend d'identifiant ni de contenu d'action.
class OutboxUserScopeListener implements UserScopeListener {
  const OutboxUserScopeListener(this._ref);

  final Ref _ref;

  @override
  Future<void> onUserChanged() => _ref.read(outboxRepositoryProvider).onUserChanged(null);

  @override
  Future<void> onSessionExpired() async {
    final OutboxRepository repository = _ref.read(outboxRepositoryProvider);
    final List<OutboxEntry> entries = await _ref.read(outboxStoreProvider).all();
    final Set<String> users = <String>{
      for (final OutboxEntry entry in entries)
        if (!entry.isolated) entry.userId,
    };
    for (final String userId in users) {
      await repository.onSessionExpired(userId);
    }
  }
}

/// Vie de la file locale pendant que l'app tourne : relance au démarrage, au retour du
/// réseau et par cycles réguliers (`OutboxRunner`), et, à chaque connexion d'un chauffeur,
/// libération de ses actions mises à l'écart puis envoi aussitôt, sous son nouveau jeton et
/// avec leurs clés d'origine. Sans cette libération, le compte d'une session expirée resterait
/// refusé et ses actions gardées sans jamais partir. Lu par [OutboxHost].
final Provider<void> outboxLifecycleProvider = Provider<void>((Ref ref) {
  final OutboxRepository repository = ref.watch(outboxRepositoryProvider);
  ref.watch(outboxRunnerProvider);
  ref.listen<AsyncValue<SessionState>>(sessionControllerProvider, (
    AsyncValue<SessionState>? previous,
    AsyncValue<SessionState> next,
  ) {
    final SessionState? now = next.value;
    if (now is! SessionSignedIn) return;
    final SessionState? before = previous?.value;
    // Un renouvellement de jeton republie la session sans changer de chauffeur.
    if (before is SessionSignedIn && before.userId == now.userId) return;
    unawaited(_releaseFor(repository, now.userId));
  }, fireImmediately: true);
});

Future<void> _releaseFor(OutboxRepository repository, String userId) async {
  try {
    await repository.onUserChanged(userId);
    await repository.process(force: true);
  } on Object {
    // Le prochain cycle réessaie ; rien n'est journalisé (aucune donnée d'action).
  }
}

/// Place la vie de la file dans l'arbre de l'app (`main.dart`), comme `TrackingHost` pour le
/// suivi. Absent des tests des écrans, qui n'ont donc ni minuteur ni écoute du réseau.
class OutboxHost extends ConsumerWidget {
  const OutboxHost({super.key, required this.child});

  final Widget child;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    ref.watch(outboxLifecycleProvider);
    return child;
  }
}
