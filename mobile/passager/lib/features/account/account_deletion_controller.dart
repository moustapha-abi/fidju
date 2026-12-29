import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../ride/destination/destination_providers.dart';
import '../ride/price/price_providers.dart';
import 'account_deletion_state.dart';
import 'account_gateway.dart';
import 'account_local_wipe.dart';

/// Suppression du compte passager (L1-ACC-03 ; contrat, `requestMyAccountDeletion`).
///
/// - La demande part en appel direct, jamais en file locale (question 111, option A) : sans
///   réseau, rien n'est envoyé ni gardé.
/// - Une `Idempotency-Key` par tentative, gardée en mémoire seulement, réutilisée à chaque renvoi
///   tant que le cœur n'a pas rendu de refus définitif.
/// - « Compte supprimé » n'est dit que sur `202`, premier ou rejoué.
/// - **Doute** : après un envoi sans réponse, seule une acceptation ou un refus motivé le lève. Si
///   la session prend alors fin (`401` puis renouvellement refusé, ou `403 ACCOUNT_DISABLED`),
///   les données locales sont effacées et l'app revient à l'écran du numéro.
/// - Effacement : jetons et dernier compte connu (déconnexion), file locale du compte, trajet en
///   cours de choix.
///
/// [onSession] est appelé par `accountDeletionGuardProvider`, surveillé à la racine de l'app.
class AccountDeletionController extends Notifier<DeletionState> {
  String? _key;

  /// Compte de la tentative et du doute.
  String? _userId;

  /// Avance à chaque remise à zéro : une réponse partie avant est ignorée.
  int _generation = 0;

  @override
  DeletionState build() => const DeletionState();

  AccountGateway get _gateway => ref.read(accountGatewayProvider);

  String? get _signedInUser {
    final SessionState? session = ref.read(sessionControllerProvider).value;
    return session is SessionSignedIn ? session.userId : null;
  }

  /// Vrai quand la suppression décide elle-même de l'écran à montrer si la session prend fin :
  /// l'ouverture automatique de l'écran du numéro ne doit pas passer par-dessus.
  bool get ownsSessionEnd =>
      state.doubt ||
      state.phase == DeletionPhase.sending ||
      state.phase == DeletionPhase.wiping ||
      state.phase == DeletionPhase.closed;

  /// Le passager touche « Supprimer mon compte » : un refus ou une erreur passés sont oubliés,
  /// un doute reste (avec sa clé).
  void open() {
    if (state.phase == DeletionPhase.sending || state.phase == DeletionPhase.wiping) return;
    final bool doubt = state.doubt && _userId == _signedInUser;
    if (!doubt) _key = null;
    state = DeletionState(doubt: doubt);
  }

  void onSession(SessionState? session) {
    if (session == null) return;
    final bool busy =
        state.phase == DeletionPhase.sending || state.phase == DeletionPhase.wiping;
    if (session is SessionSignedIn) {
      // Un renouvellement republie le même compte : rien à faire.
      final bool other = _userId != null && _userId != session.userId;
      final bool finished =
          state.phase == DeletionPhase.done || state.phase == DeletionPhase.closed;
      if (!busy && (other || finished)) _reset();
      return;
    }
    // Pendant l'envoi, la réponse décide (un `202` peut suivre la fermeture des sessions).
    if (busy) return;
    if (session is SessionExpired && state.doubt) {
      _close(wipe: true);
      return;
    }
    if (state.phase == DeletionPhase.done || state.phase == DeletionPhase.closed) return;
    _reset();
  }

  void _reset() {
    _generation++;
    _key = null;
    _userId = null;
    // Pas de notification inutile : cette méthode est aussi atteinte à la première lecture de la
    // session, pendant l'initialisation de la garde.
    if (state.phase != DeletionPhase.confirming || state.failed || state.doubt) {
      state = const DeletionState();
    }
  }

  /// « Supprimer définitivement » ou « Réessayer la suppression ».
  Future<void> confirm() async {
    if (state.phase != DeletionPhase.confirming) return;
    final String? userId = _signedInUser;
    if (userId == null) return;
    if (_userId != null && _userId != userId) _reset();
    final bool doubt = state.doubt;
    final bool failed = state.failed;
    final int generation = _generation;
    // Posé avant tout `await` : un second toucher est ignoré.
    state = DeletionState(phase: DeletionPhase.sending, doubt: doubt);
    bool online;
    try {
      online = await ref.read(networkStatusProvider).isOnline;
    } on Object {
      online = true;
    }
    if (!ref.mounted || generation != _generation) return;
    if (!online) {
      state = DeletionState(doubt: doubt, failed: failed);
      return;
    }
    _userId = userId;
    final String key = _key ??= IdempotencyKey.generate();
    DeletionResult result;
    try {
      result = await _gateway.requestDeletion(idempotencyKey: key);
    } on Object {
      result = const DeletionUnconfirmed();
    }
    if (!ref.mounted || generation != _generation) return;
    final bool signedIn = _signedInUser == userId;
    switch (result) {
      case DeletionAccepted(:final int? delayDays):
        _key = null;
        state = const DeletionState(phase: DeletionPhase.wiping);
        await _wipe(userId);
        if (!ref.mounted) return;
        state = DeletionState(phase: DeletionPhase.done, delayDays: delayDays);
      case DeletionRefusedForRide(:final bool unpaid):
        // Refus mémorisé avec la clé : la prochaine demande en prend une nouvelle.
        _key = null;
        state = DeletionState(
          phase: unpaid ? DeletionPhase.rideUnpaid : DeletionPhase.rideInProgress,
        );
      case DeletionAlreadyRequested():
        await _close(wipe: true);
      case DeletionUnconfirmed():
        if (signedIn) {
          state = const DeletionState(doubt: true);
        } else {
          await _close(wipe: true);
        }
      case DeletionFailed(:final bool keyKept):
        if (!signedIn) {
          await _close(wipe: doubt);
          return;
        }
        if (!keyKept && !doubt) _key = null;
        state = DeletionState(failed: true, doubt: doubt);
    }
  }

  /// Retour à la connexion sans rien confirmer.
  Future<void> _close({required bool wipe}) async {
    final String? userId = _userId;
    _key = null;
    // Lu avant l'effacement : la déconnexion remplace l'état de la session, motif compris.
    final SessionState? session = ref.read(sessionControllerProvider).value;
    final bool disabled =
        session is SessionExpired && session.reason == SessionEndReason.accountDisabled;
    // Posé avant tout `await` : [ownsSessionEnd] doit déjà être vrai.
    state = DeletionState(phase: DeletionPhase.wiping, accountDisabled: disabled);
    if (wipe && userId != null) await _wipe(userId);
    if (!ref.mounted) return;
    state = DeletionState(phase: DeletionPhase.closed, accountDisabled: disabled);
  }

  Future<void> _wipe(String userId) async {
    final String? current = _signedInUser;
    // La session d'un autre compte n'est jamais fermée.
    if (current == null || current == userId) {
      try {
        await ref.read(sessionControllerProvider.notifier).signOut();
      } on Object {
        // Jetons déjà refusés par le cœur : l'effacement du reste continue.
      }
    }
    try {
      await ref.read(accountLocalWipeProvider)(userId);
    } on Object {
      // Au mieux : rien n'est journalisé.
    }
    if (!ref.mounted) return;
    ref.invalidate(destinationSelectionProvider);
    ref.invalidate(paymentChoiceProvider);
  }
}

final NotifierProvider<AccountDeletionController, DeletionState> accountDeletionProvider =
    NotifierProvider<AccountDeletionController, DeletionState>(AccountDeletionController.new);
