import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'receipt_gateway.dart';
import 'receipt_models.dart';

/// Compte connecté, ou `null` sans session.
String? receiptUserId(AsyncValue<SessionState> session) => switch (session.value) {
  SessionSignedIn(:final String userId) => userId,
  _ => null,
};

/// État du reçu consulté.
class ReceiptState {
  const ReceiptState({this.rideId, this.receipt, this.loading = false, this.failure});

  final String? rideId;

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
/// fin de session ou un autre compte l'efface.
class ReceiptController extends Notifier<ReceiptState> {
  /// Numéro de la dernière lecture : la réponse d'une lecture dépassée est ignorée.
  int _request = 0;

  @override
  ReceiptState build() {
    ref.watch(sessionControllerProvider.select(receiptUserId));
    return const ReceiptState();
  }

  /// Lit, ou relit, le reçu de la course [rideId]. Sans effet pendant une lecture de la même
  /// course.
  Future<void> load(String rideId) async {
    final String? user = receiptUserId(ref.read(sessionControllerProvider));
    if (user == null) {
      state = ReceiptState(rideId: rideId, failure: ReceiptFailure.session);
      return;
    }
    final bool sameRide = state.rideId == rideId;
    if (sameRide && state.loading) return;
    final Receipt? kept = sameRide ? state.receipt : null;
    final int request = ++_request;
    state = ReceiptState(rideId: rideId, receipt: kept, loading: true);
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
      ReceiptLoaded(:final Receipt receipt) => ReceiptState(rideId: rideId, receipt: receipt),
      ReceiptFailed(:final ReceiptFailure failure) => ReceiptState(
        rideId: rideId,
        receipt: failure.keepsLoadedReceipt ? kept : null,
        failure: failure,
      ),
    };
  }
}

/// Gardé après la fermeture de l'écran, pour que le reçu déjà chargé se relise sans réseau.
final NotifierProvider<ReceiptController, ReceiptState> receiptProvider =
    NotifierProvider<ReceiptController, ReceiptState>(ReceiptController.new);
