import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:url_launcher/url_launcher.dart';

import '../ride/tracking/ride_tracking.dart';
import '../ride/tracking/tracked_ride.dart';
import 'wave_payment_gateway.dart';
import 'wave_payment_models.dart';

/// Ouvre l'adresse de paiement dans l'app Wave ou le navigateur du système, jamais dans une
/// vue web intégrée (proposition 77). Remplacé dans les tests.
final Provider<Future<bool> Function(Uri)> checkoutOpenerProvider =
    Provider<Future<bool> Function(Uri)>(
      (Ref ref) =>
          (Uri uri) => launchUrl(uri, mode: LaunchMode.externalApplication),
    );

/// Générateur des clés d'idempotence du paiement, remplaçable en test.
final Provider<String Function()> paymentKeyGeneratorProvider = Provider<String Function()>(
  (Ref ref) => IdempotencyKey.generate,
);

/// Heure du téléphone, comparée à l'échéance servie par le cœur. Remplaçable en test.
final Provider<DateTime Function()> paymentClockProvider = Provider<DateTime Function()>(
  (Ref ref) => DateTime.now,
);

/// Où en est le paiement Wave de la course terminée.
enum WaveStep {
  /// Rien de lancé : écran d'arrivée.
  idle,

  /// Lecture des paiements avant d'afficher un état.
  checking,

  /// La lecture a échoué : aucun état n'est deviné.
  readFailed,

  /// Demande en cours et ouverture de Wave.
  opening,

  /// En attente de la confirmation reçue par le cœur.
  pending,

  /// `409 PAYMENT_IN_PROGRESS`.
  alreadyPending,

  /// Le téléphone n'a pas ouvert l'adresse.
  notOpened,

  /// Réponse non reçue : le renvoi porte la même clé.
  uncertain,

  /// `502 PAYMENT_PROVIDER_ERROR`.
  providerError,

  /// Paiement Wave en ligne fermé.
  closed,

  /// Course non payable.
  notPayable,

  /// `FAILED`.
  refused,

  /// `CANCELLED` ou `EXPIRED`.
  abandoned,

  /// `PENDING` dont la session a dépassé son échéance à l'heure du téléphone : l'ancienne
  /// adresse n'est plus rouverte, une nouvelle demande est proposée.
  expired,

  /// Le passager paie en espèces : le chauffeur confirme.
  cash,

  /// `409 PAYMENT_ALREADY_COMPLETED`.
  alreadyPaid,
}

/// État du paiement, tenu en mémoire seulement. Ni adresse de paiement ni clé n'y figurent.
class WavePaymentState {
  const WavePaymentState({
    this.rideId,
    this.step = WaveStep.idle,
    this.confirmingCash = false,
    this.deadlinePassed = false,
    this.pastDue = false,
  });

  final String? rideId;
  final WaveStep step;

  /// La confirmation « Payer en espèces ? » est ouverte.
  final bool confirmingCash;

  /// L'échéance du délai d'attente servie par le cœur est passée.
  final bool deadlinePassed;

  /// En attente, échéance de la session passée à l'heure du téléphone, mais le cœur la dit
  /// encore en cours : une nouvelle demande reste proposée à côté de la réouverture.
  final bool pastDue;

  WavePaymentState copyWith({
    WaveStep? step,
    bool? confirmingCash,
    bool? deadlinePassed,
    bool? pastDue,
  }) => WavePaymentState(
    rideId: rideId,
    step: step ?? this.step,
    confirmingCash: confirmingCash ?? this.confirmingCash,
    deadlinePassed: deadlinePassed ?? this.deadlinePassed,
    pastDue: pastDue ?? this.pastDue,
  );
}

/// Paiement Wave en ligne après la course (L1-PAY-02, proposition 77).
///
/// - Une clé d'idempotence par demande, gardée tant que le cœur n'a pas répondu
///   définitivement. Rien n'est mis en file : sans réseau, aucune demande ne part.
/// - Le retour depuis Wave ne prouve rien : les paiements sont relus. La course ne passe à
///   `PAYEE` que par le cœur.
/// - Aucun encaissement n'est déclaré : en espèces, seul le mode prévu change.
/// - Tant qu'une demande attend, les paiements sont relus au rythme technique du suivi
///   ([trackingPollIntervalProvider]).
/// - La liste des paiements n'applique pas l'expiration : une session `PENDING` échue à l'heure
///   du téléphone (`expiresAt`) n'est plus rouverte, et une nouvelle demande part avec une
///   nouvelle clé. Si le cœur contredit le téléphone (session qu'il vient de créer ou `409`),
///   le cœur fait foi et les deux gestes restent offerts.
class WavePaymentController extends Notifier<WavePaymentState> {
  /// Étapes qu'une relecture ne doit pas remplacer quand aucune demande n'est en attente.
  static const Set<WaveStep> _refusalSteps = <WaveStep>{
    WaveStep.uncertain,
    WaveStep.providerError,
    WaveStep.closed,
    WaveStep.notPayable,
  };

  String? _key;
  Uri? _checkoutUrl;

  /// Dernière attente connue (demande peut-être en cours chez Wave), `null` quand le cœur ou le
  /// passager l'a close. Une lecture en échec ne l'efface pas : une erreur réseau ne prouve pas
  /// l'absence de demande.
  WaveStep? _knownWait;

  /// Change à chaque geste du passager et à la fermeture de l'écran : une réponse plus ancienne
  /// est ignorée.
  int _generation = 0;
  /// Geste pendant lequel une lecture est en cours ; `null` sans lecture.
  int? _readingGeneration;
  bool _active = false;
  bool _paused = false;
  Timer? _poll;
  Timer? _deadlineTimer;
  DateTime? _deadline;

  /// Session `PENDING` suivie : son identifiant et son échéance.
  String? _sessionId;
  DateTime? _sessionExpiresAt;
  Timer? _sessionTimer;

  /// Paiement échu à l'heure du téléphone, mais que le cœur dit encore en cours.
  String? _heldByCoreId;

  /// Un `409 PAYMENT_IN_PROGRESS` attend la lecture qui nomme le paiement concerné.
  bool _coreSaysInProgress = false;

  @override
  WavePaymentState build() {
    ref.onDispose(_cancelTimers);
    ref.listen(sessionControllerProvider, (
      AsyncValue<SessionState>? previous,
      AsyncValue<SessionState> next,
    ) {
      final SessionState? session = next.value;
      if (session == null || session is SessionSignedIn) return;
      _forget();
      _cancelTimers();
      state = const WavePaymentState();
    });
    return const WavePaymentState();
  }

  bool get _offline => ref.read(rideTrackingProvider).issue == TrackingIssue.offline;

  /// L'écran de paiement de [ride] s'ouvre.
  void attach(TrackedRide ride) {
    if (!ref.mounted) return;
    _active = true;
    _paused = false;
    if (state.rideId != ride.id) {
      _forget();
      state = WavePaymentState(rideId: ride.id);
    } else if (state.step == WaveStep.opening) {
      // Écran fermé pendant la demande, dont la réponse a été ignorée.
      _set(state.copyWith(step: _knownWait ?? WaveStep.uncertain));
    }
    _watchDeadline(ride.mobilePaymentDeadlineAt);
    unawaited(reload(check: true));
  }

  /// L'écran se ferme : plus de minuteur, l'adresse de paiement est oubliée et les réponses
  /// attendues n'ouvriront rien (la course a pu être payée entre-temps). Ne touche pas à l'état
  /// (appelé pendant la libération des widgets).
  void detach() {
    _active = false;
    _generation++;
    _checkoutUrl = null;
    _cancelTimers();
  }

  /// La course a changé côté cœur (nouvelle révision) : échéance et paiements sont relus.
  void rideChanged(TrackedRide ride) {
    if (!ref.mounted || !_active || state.rideId != ride.id) return;
    _watchDeadline(ride.mobilePaymentDeadlineAt);
    unawaited(reload());
  }

  /// L'app repasse en arrière-plan : la relecture périodique s'arrête.
  void pause() {
    _paused = true;
    _poll?.cancel();
    _poll = null;
  }

  /// Retour dans l'app (depuis Wave ou non).
  void resume() {
    if (!ref.mounted || !_active) return;
    _paused = false;
    // Avant toute lecture : sans réseau, l'échéance s'applique aussi.
    _checkSession();
    // La demande a répondu et Wave s'ouvre : le retour se relit sans attendre le système.
    if (state.step == WaveStep.opening && _checkoutUrl != null) {
      _set(state.copyWith(step: WaveStep.pending));
    }
    unawaited(reload(check: state.step != WaveStep.idle));
  }

  /// Relit les paiements. [check] : montre « Vérification du paiement » avant le résultat.
  Future<void> reload({bool check = false}) async {
    if (!ref.mounted || !_active || _readingGeneration == _generation) return;
    final String? rideId = state.rideId;
    final WaveStep previous = state.step;
    if (rideId == null ||
        previous == WaveStep.opening ||
        previous == WaveStep.cash ||
        previous == WaveStep.alreadyPaid) {
      return;
    }
    if (_offline) {
      if (previous == WaveStep.checking) {
        _set(state.copyWith(step: _knownWait ?? WaveStep.idle));
      }
      return;
    }
    final int generation = _generation;
    _readingGeneration = generation;
    if (check) _set(state.copyWith(step: WaveStep.checking));
    PaymentsResult result;
    try {
      result = await ref.read(wavePaymentGatewayProvider).list(rideId);
    } on Object {
      result = const PaymentsUnavailable();
    } finally {
      if (_readingGeneration == generation) _readingGeneration = null;
    }
    if (!ref.mounted || generation != _generation || state.rideId != rideId) return;
    switch (result) {
      case PaymentsUnavailable(:final bool offline):
        if (!check && previous != WaveStep.checking) return;
        final bool keep = _refusalSteps.contains(previous);
        final WaveStep fallback = offline || _offline ? WaveStep.idle : WaveStep.readFailed;
        // Une attente connue est gardée : elle maintient la confirmation avant les espèces.
        _set(state.copyWith(step: keep ? previous : _knownWait ?? fallback));
      case PaymentsLoaded(:final List<RidePayment> payments):
        _apply(payments, previous);
    }
  }

  void _apply(List<RidePayment> payments, WaveStep previous) {
    final List<RidePayment> waves = payments.where((RidePayment p) => p.isOnlineWave).toList();
    if (waves.any((RidePayment p) => p.status == RidePaymentStatus.succeeded)) {
      // Payé : la course relue passera à `PAYEE`, qui change d'écran.
      _key = null;
      _checkoutUrl = null;
      _set(state.copyWith(step: WaveStep.pending));
      unawaited(ref.read(rideTrackingProvider.notifier).reload());
      return;
    }
    final RidePayment? last = waves.isEmpty ? null : waves.last;
    final bool keep = _refusalSteps.contains(previous);
    switch (last?.status) {
      case null:
        // Après `409 PAYMENT_IN_PROGRESS`, une liste sans ce paiement ne rouvre pas « Payer ».
        final bool stay = keep || previous == WaveStep.alreadyPending;
        _forgetSession();
        _set(state.copyWith(step: stay ? previous : WaveStep.idle));
      case RidePaymentStatus.pending:
        _watchSession(last!);
        if (_coreSaysInProgress && _pastDue(last.expiresAt)) _heldByCoreId = last.id;
        _coreSaysInProgress = false;
        if (_pastDue(last.expiresAt) && _heldByCoreId != last.id) {
          _checkoutUrl = null;
          // Une nouvelle demande restée sans réponse garde son écran et sa clé.
          if (keep) {
            _set(state.copyWith(step: previous));
          } else {
            _key = null;
            _set(state.copyWith(step: WaveStep.expired));
          }
          return;
        }
        _key = null;
        _checkoutUrl = last.checkoutUrl;
        final bool same = previous == WaveStep.notOpened || previous == WaveStep.alreadyPending;
        _set(state.copyWith(step: same ? previous : WaveStep.pending));
      case RidePaymentStatus.failed:
        _checkoutUrl = null;
        _forgetSession();
        _set(state.copyWith(step: keep ? previous : WaveStep.refused));
      case RidePaymentStatus.cancelled || RidePaymentStatus.expired:
        _checkoutUrl = null;
        _forgetSession();
        _set(state.copyWith(step: keep ? previous : WaveStep.abandoned));
      case RidePaymentStatus.succeeded || RidePaymentStatus.unknown:
        _set(state.copyWith(step: WaveStep.readFailed));
    }
  }

  bool _pastDue(DateTime? expiresAt) =>
      expiresAt != null && !expiresAt.isAfter(ref.read(paymentClockProvider)());

  /// Suit l'échéance de la session [payment], pour qu'elle s'applique même sans lecture.
  void _watchSession(RidePayment payment) {
    _sessionId = payment.id;
    _sessionExpiresAt = payment.expiresAt;
    _sessionTimer?.cancel();
    _sessionTimer = null;
    final DateTime? expiresAt = payment.expiresAt;
    if (expiresAt == null || _pastDue(expiresAt)) return;
    _sessionTimer = Timer(expiresAt.difference(ref.read(paymentClockProvider)()), () {
      if (ref.mounted) _checkSession();
    });
  }

  /// Si la session suivie est échue, son adresse est oubliée et l'attente prend fin à l'écran.
  void _checkSession() {
    if (!_pastDue(_sessionExpiresAt) || _sessionId == _heldByCoreId) return;
    _checkoutUrl = null;
    const Set<WaveStep> waits = <WaveStep>{
      WaveStep.pending,
      WaveStep.alreadyPending,
      WaveStep.notOpened,
    };
    if (waits.contains(state.step)) {
      _set(state.copyWith(step: WaveStep.expired));
    } else if (waits.contains(_knownWait)) {
      // Lecture ou ouverture en cours : l'attente à restaurer n'est plus la même.
      _knownWait = WaveStep.expired;
    }
  }

  void _forgetSession() {
    _sessionTimer?.cancel();
    _sessionTimer = null;
    _sessionId = null;
    _sessionExpiresAt = null;
  }

  /// « Payer avec Wave », « Réessayer avec Wave » et « Réessayer » : une demande de paiement.
  Future<void> pay() async {
    final String? rideId = state.rideId;
    if (rideId == null || state.step == WaveStep.opening || _offline) return;
    final int generation = ++_generation;
    final String key = _key ??= ref.read(paymentKeyGeneratorProvider)();
    _set(state.copyWith(step: WaveStep.opening));
    CheckoutResult result;
    try {
      result = await ref
          .read(wavePaymentGatewayProvider)
          .initiate(rideId, idempotencyKey: key);
    } on Object {
      result = const CheckoutUnconfirmed();
    }
    if (!ref.mounted) return;
    if (generation != _generation) {
      // Réponse obsolète : rien ne s'ouvre. Un refus définitif épuise tout de même la clé.
      if (result is CheckoutRefused && _key == key) _key = null;
      return;
    }
    switch (result) {
      case CheckoutCreated(:final RidePayment payment, :final bool replayed):
        _key = null;
        if (replayed) {
          // Réponse mémorisée : l'état actuel du paiement est relu avant d'ouvrir.
          _set(state.copyWith(step: WaveStep.pending));
          await reload(check: true);
          if (!ref.mounted || generation != _generation) return;
          if (state.step == WaveStep.pending && _checkoutUrl != null) await reopen();
        } else if (payment.status == RidePaymentStatus.pending) {
          _watchSession(payment);
          // Le cœur vient de la créer : une échéance déjà passée vient de l'heure du téléphone.
          if (_pastDue(payment.expiresAt)) _heldByCoreId = payment.id;
          _checkoutUrl = payment.checkoutUrl;
          await _open();
        } else {
          _apply(<RidePayment>[payment], WaveStep.opening);
        }
      case CheckoutProviderError():
        _set(state.copyWith(step: WaveStep.providerError));
      case CheckoutUnconfirmed():
        _set(state.copyWith(step: WaveStep.uncertain));
      case CheckoutRefused(:final CheckoutRefusal refusal):
        _key = null;
        switch (refusal) {
          case CheckoutRefusal.inProgress:
            _coreSaysInProgress = true;
            _set(state.copyWith(step: WaveStep.alreadyPending));
            await reload();
          case CheckoutRefusal.alreadyCompleted:
            _paidAlready();
          case CheckoutRefusal.providerClosed:
            _set(state.copyWith(step: WaveStep.closed));
          case CheckoutRefusal.notPayable:
            _set(state.copyWith(step: WaveStep.notPayable));
        }
    }
  }

  /// « Ouvrir Wave à nouveau » : la même adresse, sans nouvelle demande.
  Future<void> reopen() async {
    if (!_active || state.step == WaveStep.opening || _offline) return;
    _checkSession();
    if (state.step == WaveStep.expired) return;
    if (_checkoutUrl == null) {
      final int generation = _generation;
      await reload(check: true);
      const Set<WaveStep> openable = <WaveStep>{
        WaveStep.pending,
        WaveStep.alreadyPending,
        WaveStep.notOpened,
      };
      if (!ref.mounted || generation != _generation) return;
      if (!openable.contains(state.step) || _checkoutUrl == null) return;
    }
    _generation++;
    _set(state.copyWith(step: WaveStep.opening));
    await _open();
  }

  Future<void> _open() async {
    // Jamais d'ouverture externe quand l'écran de paiement est fermé.
    if (!_active) return;
    final Uri? url = _checkoutUrl;
    final int generation = _generation;
    bool opened = false;
    // Seule une adresse https est ouverte.
    if (url != null && url.scheme == 'https') {
      try {
        opened = await ref.read(checkoutOpenerProvider)(url);
      } on Object {
        // L'erreur du système peut reprendre l'adresse : elle n'est ni gardée ni journalisée.
        opened = false;
      }
    }
    if (!ref.mounted || generation != _generation || state.step != WaveStep.opening) return;
    _set(state.copyWith(step: opened ? WaveStep.pending : WaveStep.notOpened));
  }

  /// « Actualiser » : relit la course puis les paiements.
  Future<void> refreshRide() async {
    await ref.read(rideTrackingProvider.notifier).reload();
    if (!ref.mounted || state.step != WaveStep.notPayable) return;
    _set(state.copyWith(step: WaveStep.idle));
    await reload(check: true);
  }

  /// Ouvre la confirmation, quand une demande Wave peut être en attente.
  void askCash() => _set(state.copyWith(confirmingCash: true));

  /// « Attendre la confirmation ».
  void cancelCash() => _set(state.copyWith(confirmingCash: false));

  /// Paiement en espèces : le mode prévu passe à Espèces, ce qui annule la demande Wave en
  /// attente. Sans réseau, rien n'est envoyé ni mis en file (proposition 77, choix 3).
  Future<void> chooseCash() async {
    final String? rideId = state.rideId;
    if (rideId == null || state.step == WaveStep.cash) return;
    _generation++;
    _key = null;
    _checkoutUrl = null;
    _set(state.copyWith(step: WaveStep.cash, confirmingCash: false));
    if (_offline) return;
    CashChoiceResult result;
    try {
      result = await ref
          .read(wavePaymentGatewayProvider)
          .chooseCash(rideId, idempotencyKey: ref.read(paymentKeyGeneratorProvider)());
    } on Object {
      result = const CashUnconfirmed();
    }
    // La fermeture de l'écran ne fait pas perdre la réponse : le suivi reçoit le nouveau mode.
    if (!ref.mounted || state.rideId != rideId || state.step != WaveStep.cash) return;
    switch (result) {
      case CashChosen(:final TrackedRide ride):
        ref.read(rideTrackingProvider.notifier).applyRide(ride);
      case CashAlreadyPaid():
        _paidAlready();
      case CashUnconfirmed():
        // L'écran garde la consigne : l'encaissement par le chauffeur annule la demande Wave.
        break;
    }
  }

  void _paidAlready() {
    _set(state.copyWith(step: WaveStep.alreadyPaid, confirmingCash: false));
    unawaited(ref.read(rideTrackingProvider.notifier).reload());
  }

  void _set(WavePaymentState value) {
    final bool waiting =
        value.step == WaveStep.pending || value.step == WaveStep.alreadyPending;
    final WavePaymentState next = value.copyWith(
      pastDue: waiting && _sessionId == _heldByCoreId && _pastDue(_sessionExpiresAt),
    );
    state = next;
    switch (next.step) {
      case WaveStep.pending ||
          WaveStep.alreadyPending ||
          WaveStep.notOpened ||
          WaveStep.expired:
        _knownWait = next.step;
      // Lecture ou ouverture en cours : rien de nouveau sur la demande.
      case WaveStep.checking || WaveStep.opening:
        break;
      default:
        _knownWait = null;
    }
    if (!_active || _paused || !waiting) {
      _poll?.cancel();
      _poll = null;
      return;
    }
    _poll ??= Timer.periodic(
      ref.read(trackingPollIntervalProvider),
      (Timer timer) => unawaited(reload()),
    );
  }

  void _watchDeadline(DateTime? deadline) {
    if (deadline != null && deadline == _deadline) return;
    _deadlineTimer?.cancel();
    _deadlineTimer = null;
    _deadline = deadline;
    final Duration? left = deadline?.difference(ref.read(paymentClockProvider)());
    final bool passed = left != null && left <= Duration.zero;
    if (passed != state.deadlinePassed) _set(state.copyWith(deadlinePassed: passed));
    if (left == null || passed) return;
    _deadlineTimer = Timer(left, () {
      if (ref.mounted) _set(state.copyWith(deadlinePassed: true));
    });
  }

  void _forget() {
    _generation++;
    _key = null;
    _checkoutUrl = null;
    _knownWait = null;
    _deadline = null;
    _forgetSession();
    _heldByCoreId = null;
    _coreSaysInProgress = false;
  }

  void _cancelTimers() {
    _poll?.cancel();
    _poll = null;
    _deadlineTimer?.cancel();
    _deadlineTimer = null;
    _deadline = null;
    // L'échéance de la session est gardée : elle est revérifiée avant toute réouverture.
    _sessionTimer?.cancel();
    _sessionTimer = null;
  }
}

/// Paiement Wave de la course terminée.
final NotifierProvider<WavePaymentController, WavePaymentState> wavePaymentProvider =
    NotifierProvider<WavePaymentController, WavePaymentState>(WavePaymentController.new);
