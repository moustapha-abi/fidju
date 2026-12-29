import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;

import '../data/local/local_databases.dart';
import '../features/account/account_local_wipe.dart';
import '../features/alert/alert_queue.dart';
import '../features/receipt/receipt_sms_queue.dart';
import '../features/receipt/receipt_sms_sender.dart';
import 'api_providers.dart';
import 'outbox_config.dart';

/// Surcharges de la file locale de l'app passager (ADR 0014, point 7), à ajouter à celles de
/// `main()`. Sans base ouverte ([databases] `null`), aucune : la file n'existe pas, et l'alerte
/// garde son fonctionnement direct (`alertQueueProvider` reste vide).
///
/// Avec la base : réglages de [passengerOutboxConfig], compte courant lu dans la session du
/// socle (une action n'est envoyée que sous la session de son auteur), client d'API de l'app,
/// écouteur de session de la file (purge au changement de compte, mise à l'écart à
/// l'expiration), file de l'alerte de sécurité et demande du reçu par SMS.
List<Override> passengerOutboxOverrides(LocalDatabases? databases) {
  if (databases == null) return const <Override>[];
  return <Override>[
    ...localDatabasesOverrides(databases),
    outboxConfigProvider.overrideWithValue(passengerOutboxConfig),
    currentUserSourceProvider.overrideWith((Ref ref) => ref.watch(sessionCurrentUserSourceProvider)),
    outboxApiClientProvider.overrideWith((Ref ref) => ref.watch(apiClientProvider)),
    userScopeListenersProvider.overrideWith(
      (Ref ref) => <UserScopeListener>[OutboxUserScopeListener(ref)],
    ),
    // Suppression du compte (L1-ACC-03) : plus aucune action de ce compte, mises à l'écart
    // comprises (la session a pu prendre fin avant l'effacement).
    accountLocalWipeProvider.overrideWith(
      (Ref ref) =>
          (String userId) => ref.read(outboxRepositoryProvider).purgeUser(userId),
    ),
    receiptSmsSenderProvider.overrideWith(
      (Ref ref) => OutboxReceiptSmsSender(ref.watch(outboxRepositoryProvider)),
    ),
    alertQueueProvider.overrideWith(
      (Ref ref) => OutboxAlertQueue(
        outbox: ref.watch(outboxRepositoryProvider),
        maxAge: ref.watch(outboxConfigProvider).maxAge,
        now: ref.watch(outboxClockProvider),
      ),
    ),
  ];
}

/// Relie la file locale aux changements de session (ADR 0014, point 7 et arbitrage 3) :
/// changement de compte ou déconnexion, les actions du compte précédent sont purgées ; session
/// expirée, elles sont mises à l'écart (ni envoyées ni montrées) jusqu'à la reconnexion de leur
/// auteur ou les 72 heures. Aucune exception ne reprend d'identifiant ni de contenu d'action.
class OutboxUserScopeListener implements UserScopeListener {
  const OutboxUserScopeListener(this._ref);

  final Ref _ref;

  @override
  Future<void> onUserChanged() => _ref.read(outboxRepositoryProvider).onUserChanged(null);

  @override
  Future<void> onSessionExpired() => _ref.read(outboxRepositoryProvider).onCurrentSessionExpired();
}

/// Attente avant le premier nouvel essai d'une libération qui a échoué ; elle double à
/// chaque essai. Remplaçable en test.
final Provider<Duration> outboxReleaseRetryDelayProvider = Provider<Duration>(
  (Ref ref) => const Duration(seconds: 5),
);

/// Nombre de nouveaux essais d'une libération qui a échoué (5 s, 10 s, 20 s, 40 s). Au-delà,
/// les actions restent gardées : le prochain démarrage de l'app refait la libération.
const int outboxReleaseMaxRetries = 4;

/// Vie de la file pendant que l'app tourne : relance au démarrage, au retour du réseau et par
/// cycles réguliers (`OutboxRunner`), et, à chaque connexion, libération des actions de ce
/// compte mises à l'écart puis envoi aussitôt, avec leurs clés d'origine. Une libération qui
/// échoue est refaite ([outboxReleaseMaxRetries]) tant que le même compte est connecté. Lu par
/// [OutboxHost].
final Provider<void> outboxLifecycleProvider = Provider<void>((Ref ref) {
  final OutboxRepository repository = ref.watch(outboxRepositoryProvider);
  final Duration retryDelay = ref.watch(outboxReleaseRetryDelayProvider);
  ref.watch(outboxRunnerProvider);
  bool disposed = false;
  ref.onDispose(() => disposed = true);
  bool signedInAs(String userId) {
    if (disposed) return false;
    final SessionState? now = ref.read(sessionControllerProvider).value;
    return now is SessionSignedIn && now.userId == userId;
  }

  ref.listen<AsyncValue<SessionState>>(sessionControllerProvider, (
    AsyncValue<SessionState>? previous,
    AsyncValue<SessionState> next,
  ) {
    final SessionState? now = next.value;
    if (now is! SessionSignedIn) return;
    final SessionState? before = previous?.value;
    // Un renouvellement de jeton republie la session sans changer de compte.
    if (before is SessionSignedIn && before.userId == now.userId) return;
    final String userId = now.userId;
    unawaited(_releaseFor(repository, userId, retryDelay, () => signedInAs(userId)));
  }, fireImmediately: true);
});

/// Libère les actions de [userId] et lance un envoi ; en cas d'échec, recommence après une
/// attente qui double, et abandonne dès que [stillCurrent] est faux. Rien n'est journalisé.
Future<void> _releaseFor(
  OutboxRepository repository,
  String userId,
  Duration firstDelay,
  bool Function() stillCurrent,
) async {
  Duration wait = firstDelay;
  for (int attempt = 0; attempt <= outboxReleaseMaxRetries; attempt++) {
    if (!stillCurrent()) return;
    try {
      await repository.onUserChanged(userId);
      await repository.process(force: true);
      return;
    } on Object {
      // Aucune donnée d'action dans les journaux.
    }
    if (attempt == outboxReleaseMaxRetries) return;
    await Future<void>.delayed(wait);
    wait *= 2;
  }
}

/// Relance de l'alerte gardée au retour de l'app au premier plan : l'app n'envoie rien en
/// arrière-plan. L'attente croissante est sautée, jamais un `Retry-After` reçu du cœur.
final Provider<Future<void> Function()> outboxForegroundRetryProvider =
    Provider<Future<void> Function()>(
      (Ref ref) => () async {
        try {
          await ref.read(outboxRepositoryProvider).retryIndependentNow();
        } on Object {
          // La file reste maîtresse de ses essais : rien n'est journalisé.
        }
      },
    );

/// Place la vie de la file dans l'arbre de l'app (`main.dart`), seulement quand la base est
/// ouverte. Absent des tests des écrans, qui n'ont donc ni minuteur ni écoute du réseau.
///
/// La file ne démarre qu'une fois la session lue : son premier cycle purge les actions de plus
/// de 72 heures, et le suivi de l'alerte, qui attend la session, doit les avoir lues avant pour
/// dire au passager que son alerte n'est pas partie.
class OutboxHost extends ConsumerStatefulWidget {
  const OutboxHost({super.key, required this.child});

  final Widget child;

  @override
  ConsumerState<OutboxHost> createState() => _OutboxHostState();
}

class _OutboxHostState extends ConsumerState<OutboxHost> {
  late final AppLifecycleListener _lifecycle;

  /// La file a démarré (session lue).
  bool _started = false;

  @override
  void initState() {
    super.initState();
    _lifecycle = AppLifecycleListener(
      onResume: () {
        if (_started) unawaited(ref.read(outboxForegroundRetryProvider)());
      },
    );
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final bool readingSession = ref.watch(
      sessionControllerProvider.select(
        (AsyncValue<SessionState> session) => !session.hasValue && !session.hasError,
      ),
    );
    if (!readingSession) {
      ref.watch(outboxLifecycleProvider);
      _started = true;
    }
    return widget.child;
  }
}
