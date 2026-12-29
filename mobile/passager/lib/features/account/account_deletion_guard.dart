import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../app_router.dart';
import '../auth/return_location.dart';
import 'account_deletion_controller.dart';
import 'account_deletion_state.dart';

/// Relie la suppression du compte à la session et au routeur, écran ouvert ou non (L1-ACC-03).
///
/// À surveiller depuis l'application (`ref.watch`), avant l'ouverture automatique de l'écran du
/// numéro.
final Provider<void> accountDeletionGuardProvider = Provider<void>((Ref ref) {
  ref.listen<AsyncValue<SessionState>>(sessionControllerProvider, (
    AsyncValue<SessionState>? previous,
    AsyncValue<SessionState> next,
  ) => ref.read(accountDeletionProvider.notifier).onSession(next.value), fireImmediately: true);
  ref.listen<DeletionPhase>(accountDeletionProvider.select((DeletionState s) => s.phase), (
    DeletionPhase? previous,
    DeletionPhase next,
  ) {
    // Sans confirmation : écran du numéro, sans « Compte supprimé », pile remise à zéro.
    if (next == DeletionPhase.closed) ref.read(appRouterProvider).go(loginLocationFor('/'));
  });
});
