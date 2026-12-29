import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'receipt_controller.dart' show receiptUserId;
import 'receipt_sms_sender.dart';

enum ReceiptSmsPhase { idle, sending, kept, sent, refused }

/// État de la demande du reçu par SMS de la course consultée.
class ReceiptSmsState {
  const ReceiptSmsState({
    this.rideId,
    this.ownerId,
    this.phase = ReceiptSmsPhase.idle,
    this.wait,
    this.failure,
    this.maskedPhone,
  });

  final String? rideId;
  final String? ownerId;
  final ReceiptSmsPhase phase;

  /// Présent pour [ReceiptSmsPhase.kept].
  final ReceiptSmsWait? wait;

  /// Présent pour [ReceiptSmsPhase.refused].
  final ReceiptSmsFailure? failure;

  /// Numéro masqué de [ReceiptSmsPhase.sent].
  final String? maskedPhone;

  @override
  String toString() => 'ReceiptSmsState(${phase.name})';
}

/// Demande du reçu par SMS (L1-PAY-04). Une seule demande à la fois : un second toucher pendant
/// l'envoi ou pendant l'attente en file ne crée rien. Une demande acceptée reste « envoyée »
/// pour sa course tant que la session dure. Tout est oublié à la fin de la session
/// ([endSession]) ; la file locale garde ses propres règles.
class ReceiptSmsController extends Notifier<ReceiptSmsState> {
  StreamSubscription<ReceiptSmsKept?>? _kept;
  StreamSubscription<ReceiptSmsOutcome>? _outcomes;

  /// Clé de la demande suivie.
  String? _key;

  /// Résultats définitifs reçus, par clé : l'un peut précéder le retour de l'envoi.
  final Map<String, ReceiptSmsResult> _settled = <String, ReceiptSmsResult>{};

  /// Courses dont l'envoi est accepté, avec le numéro masqué rendu.
  final Map<String, String?> _sentRides = <String, String?>{};

  /// Course de chaque clé suivie : son résultat peut arriver écran ouvert sur une autre.
  final Map<String, String> _rideOfKey = <String, String>{};

  /// Avance à chaque course ouverte et à chaque oubli : une réponse antérieure est ignorée.
  int _generation = 0;

  /// Avance à chaque fin de session : rien d'antérieur n'est retenu.
  int _session = 0;

  @override
  ReceiptSmsState build() {
    ref.onDispose(_cancel);
    return const ReceiptSmsState();
  }

  void _cancel() {
    unawaited(_kept?.cancel());
    unawaited(_outcomes?.cancel());
    _kept = null;
    _outcomes = null;
  }

  /// La session du compte prend fin ([accountDisabled] : compte désactivé). Une demande en
  /// cours ou gardée d'un compte désactivé est dite refusée, sans promettre d'envoi.
  void endSession({required bool accountDisabled}) {
    final ReceiptSmsState last = state;
    final bool refused =
        accountDisabled &&
        (last.phase == ReceiptSmsPhase.sending || last.phase == ReceiptSmsPhase.kept);
    _session++;
    _sentRides.clear();
    _rideOfKey.clear();
    _reset();
    if (refused) {
      state = ReceiptSmsState(
        rideId: last.rideId,
        ownerId: last.ownerId,
        phase: ReceiptSmsPhase.refused,
        failure: ReceiptSmsFailure.forbidden,
      );
    }
  }

  void _reset() {
    _generation++;
    _cancel();
    _key = null;
    _settled.clear();
    state = const ReceiptSmsState();
  }

  /// Écran du reçu ouvert sur la course [rideId] : retrouve une demande encore gardée ou déjà
  /// acceptée. Un refus déjà lu revient au repos ; un envoi en cours est conservé.
  void open(String rideId) {
    final String? user = receiptUserId(ref.read(sessionControllerProvider));
    if (user == null) return;
    if (state.rideId == rideId && state.ownerId == user && state.phase == ReceiptSmsPhase.sending) {
      return;
    }
    _reset();
    state = _sentRides.containsKey(rideId)
        ? ReceiptSmsState(
            rideId: rideId,
            ownerId: user,
            phase: ReceiptSmsPhase.sent,
            maskedPhone: _sentRides[rideId],
          )
        : ReceiptSmsState(rideId: rideId, ownerId: user);
    final ReceiptSmsSender sender = ref.read(receiptSmsSenderProvider);
    // Les résultats sont écoutés avant la file, pour qu'aucun ne se perde.
    _outcomes = sender.outcomes.listen(_onOutcome, onError: (Object _) {});
    _kept = sender.watch(rideId).listen(_onKept, onError: (Object _) {});
  }

  Future<void> send() async {
    final String? rideId = state.rideId;
    final String? user = receiptUserId(ref.read(sessionControllerProvider));
    if (rideId == null || user == null || user != state.ownerId) return;
    if (state.phase == ReceiptSmsPhase.sending ||
        state.phase == ReceiptSmsPhase.kept ||
        state.phase == ReceiptSmsPhase.sent) {
      return;
    }
    final int generation = _generation;
    final int session = _session;
    _key = null;
    state = ReceiptSmsState(rideId: rideId, ownerId: user, phase: ReceiptSmsPhase.sending);
    final ReceiptSmsResult result = await ref.read(receiptSmsSenderProvider).send(rideId);
    if (!ref.mounted || session != _session) return;
    // Acceptée : retenue même si une autre course a été ouverte entre-temps.
    if (result is ReceiptSmsSent) _sentRides[rideId] = result.maskedPhone;
    if (result is ReceiptSmsKept) _rideOfKey[result.idempotencyKey] = rideId;
    if (generation != _generation) return;
    if (result is ReceiptSmsKept) {
      _key = result.idempotencyKey;
      _apply(_settled[result.idempotencyKey] ?? result);
    } else {
      _apply(result);
    }
  }

  void _onKept(ReceiptSmsKept? kept) {
    if (state.phase == ReceiptSmsPhase.sending) return;
    if (kept == null) {
      _onGone();
      return;
    }
    final ReceiptSmsResult? settled = _settled[kept.idempotencyKey];
    // Résultat déjà appliqué à la demande suivie : un événement en retard ne change rien.
    if (settled != null && _key == kept.idempotencyKey) return;
    _key = kept.idempotencyKey;
    final String? rideId = state.rideId;
    if (rideId != null) _rideOfKey[kept.idempotencyKey] = rideId;
    // Demande retrouvée dont le résultat est arrivé avant elle : rattachée, puis appliqué.
    _apply(settled ?? kept);
  }

  /// La demande gardée a quitté la file sans résultat connu (âge maximal dépassé) : retour au
  /// repos, le passager peut la refaire. La clé reste suivie, un résultat encore en route est
  /// appliqué. En fin de session, c'est [endSession] qui décide.
  void _onGone() {
    if (state.phase != ReceiptSmsPhase.kept) return;
    if (receiptUserId(ref.read(sessionControllerProvider)) != state.ownerId) return;
    state = ReceiptSmsState(rideId: state.rideId, ownerId: state.ownerId);
  }

  void _onOutcome(ReceiptSmsOutcome outcome) {
    _settled[outcome.idempotencyKey] = outcome.result;
    final String? sentRide = _rideOfKey[outcome.idempotencyKey];
    final ReceiptSmsResult result = outcome.result;
    if (sentRide != null && result is ReceiptSmsSent) _sentRides[sentRide] = result.maskedPhone;
    if (outcome.idempotencyKey != _key || state.phase == ReceiptSmsPhase.sending) return;
    _apply(outcome.result);
  }

  void _apply(ReceiptSmsResult result) {
    final String? rideId = state.rideId;
    final String? owner = state.ownerId;
    if (rideId != null && result is ReceiptSmsSent) _sentRides[rideId] = result.maskedPhone;
    state = switch (result) {
      ReceiptSmsSent(:final String? maskedPhone) => ReceiptSmsState(
        rideId: rideId,
        ownerId: owner,
        phase: ReceiptSmsPhase.sent,
        maskedPhone: maskedPhone,
      ),
      ReceiptSmsKept(:final ReceiptSmsWait wait) => ReceiptSmsState(
        rideId: rideId,
        ownerId: owner,
        phase: ReceiptSmsPhase.kept,
        wait: wait,
      ),
      ReceiptSmsRefused(:final ReceiptSmsFailure failure) => ReceiptSmsState(
        rideId: rideId,
        ownerId: owner,
        phase: ReceiptSmsPhase.refused,
        failure: failure,
      ),
    };
  }
}

/// Gardé après la fermeture de l'écran : un envoi en cours ou gardé reste suivi.
final NotifierProvider<ReceiptSmsController, ReceiptSmsState> receiptSmsProvider =
    NotifierProvider<ReceiptSmsController, ReceiptSmsState>(ReceiptSmsController.new);
