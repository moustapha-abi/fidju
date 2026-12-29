import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'receipt_gateway.dart';
import 'receipt_models.dart';
import 'receipt_sms_controller.dart';

/// Compte connecté, ou `null` sans session.
String? receiptUserId(AsyncValue<SessionState> session) => switch (session.value) {
  SessionSignedIn(:final String userId) => userId,
  _ => null,
};

/// État du reçu consulté.
class ReceiptState {
  const ReceiptState({
    this.rideId,
    this.ownerId,
    this.receipt,
    this.loading = false,
    this.failure,
  });

  final String? rideId;

  /// Compte pour qui le reçu a été demandé.
  final String? ownerId;

  /// Dernier reçu lu pour [rideId] ; gardé pendant une relecture ou une coupure.
  final Receipt? receipt;

  final bool loading;

  /// Échec de la dernière lecture.
  final ReceiptFailure? failure;

  @override
  String toString() => 'ReceiptState(loading: $loading, failure: ${failure?.name ?? '-'})';
}

/// Reçu de la course payée (L1-PAY-04).
///
/// Le reçu lu reste en mémoire tant que l'app tourne et que le même compte est connecté : il
/// reste consultable sans réseau. Il n'est jamais écrit sur l'appareil. Une déconnexion, une
/// fin de session ou un autre compte l'efface aussitôt ([receiptSessionGuardProvider]).
class ReceiptController extends Notifier<ReceiptState> {
  /// Numéro de la dernière lecture : la réponse d'une lecture dépassée est ignorée.
  int _request = 0;

  @override
  ReceiptState build() => const ReceiptState();

  /// Oublie le reçu gardé ; une lecture en cours sera ignorée.
  void clear() {
    _request++;
    state = const ReceiptState();
  }

  /// Lit, ou relit, le reçu de la course [rideId]. Sans effet pendant une lecture de la même
  /// course.
  Future<void> load(String rideId) async {
    final String? user = receiptUserId(ref.read(sessionControllerProvider));
    if (user == null) {
      state = ReceiptState(rideId: rideId, failure: ReceiptFailure.session);
      return;
    }
    final bool sameRide = state.rideId == rideId && state.ownerId == user;
    if (sameRide && state.loading) return;
    final Receipt? kept = sameRide ? state.receipt : null;
    final int request = ++_request;
    state = ReceiptState(rideId: rideId, ownerId: user, receipt: kept, loading: true);
    ReceiptResult result;
    try {
      result = await ref.read(receiptGatewayProvider).fetch(rideId);
    } on SessionChanged {
      result = const ReceiptFailed(ReceiptFailure.session);
    } on Object {
      result = const ReceiptFailed(ReceiptFailure.unavailable);
    }
    if (!ref.mounted ||
        request != _request ||
        receiptUserId(ref.read(sessionControllerProvider)) != user) {
      return;
    }
    state = switch (result) {
      ReceiptLoaded(:final Receipt receipt) => ReceiptState(
        rideId: rideId,
        ownerId: user,
        receipt: receipt,
      ),
      ReceiptFailed(:final ReceiptFailure failure) => ReceiptState(
        rideId: rideId,
        ownerId: user,
        receipt: failure.keepsLoadedReceipt ? kept : null,
        failure: failure,
      ),
    };
  }
}

/// Gardé après la fermeture de l'écran, pour que le reçu déjà chargé se relise sans réseau.
final NotifierProvider<ReceiptController, ReceiptState> receiptProvider =
    NotifierProvider<ReceiptController, ReceiptState>(ReceiptController.new);

/// Efface le reçu dès que le compte connecté s'en va (déconnexion, fin de session, autre
/// compte), écran du reçu ouvert ou non. Regardé par la racine de l'app (`app.dart`) : Riverpod
/// met en pause les abonnements d'un fournisseur que personne n'écoute, l'effacement ne peut
/// donc pas dépendre de [receiptProvider] lui-même.
final Provider<void> receiptSessionGuardProvider = Provider<void>((Ref ref) {
  ref.listen<String?>(sessionControllerProvider.select(receiptUserId), (
    String? previous,
    String? next,
  ) {
    if (previous != null && previous != next) {
      ref.read(receiptProvider.notifier).clear();
      final SessionState? session = ref.read(sessionControllerProvider).value;
      ref
          .read(receiptSmsProvider.notifier)
          .endSession(
            accountDisabled:
                session is SessionExpired && session.reason == SessionEndReason.accountDisabled,
          );
    }
  });
});
