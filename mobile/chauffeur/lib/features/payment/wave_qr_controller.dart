import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../ride/ride_controller.dart' show rideControllerProvider;
import '../ride/ride_gateway.dart';
import '../ride/ride_models.dart';
import '../service/service_controller.dart' show serviceControllerProvider;
import 'cash_gateway.dart' show cashGatewayProvider;
import 'cash_models.dart' show CashPayment;
import 'wave_qr_availability.dart';
import 'wave_qr_gateway.dart';
import 'wave_qr_state.dart';

/// Déclaration « payé par Wave » d'une course `TERMINEE`, par le code QR fixe du
/// marchand (ADR 0081 et 0082, `declareWaveQrPayment`).
///
/// Règles :
/// - le montant envoyé est le montant dû lu au cœur (`amountDueXof`), entier, ni plus ni
///   moins : aucune saisie de montant, aucune référence de transaction ;
/// - un seul toucher déclare, sans confirmation (proposition 43) ;
/// - la déclaration est enregistrée sur le téléphone puis envoyée, avec une clé
///   d'idempotence générée une fois par la file et gardée aux renvois ; elle n'est jamais
///   renvoyée par un second toucher : une seule demande à la fois ;
/// - sans réponse du cœur, la déclaration est « en file » (`Payée · en file`) ; le
///   résultat tardif n'est lu que s'il porte la clé de cette demande ;
/// - « déclaré » : le texte ne dit jamais « confirmé ».
class WaveQrController extends Notifier<WaveQrState> {
  StreamSubscription<WaveQrResult>? _queuedWatch;
  String? _queuedKey;
  StreamSubscription<bool>? _networkWatch;

  /// Change à chaque ouverture : une réponse arrivée après un changement de course est
  /// ignorée.
  int _generation = 0;

  /// Vrai tant que l'écran « Paiement par Wave » est affiché : un refus du réglage inactif
  /// reçu écran quitté est alors annoncé sur l'accueil. Simple drapeau, sans état.
  bool screenOpen = false;

  /// Course vue `PAYEE` par l'écran de la course pendant l'ouverture (file en lecture).
  DriverRide? _paidElsewhere;

  @override
  WaveQrState build() {
    ref.watch(waveQrGatewayProvider);
    ref.watch(rideGatewayProvider);
    ref.onDispose(() {
      unawaited(_queuedWatch?.cancel());
      unawaited(_networkWatch?.cancel());
    });
    // `invalidate` relance `build()` sur la MÊME instance : les champs privés survivent.
    // Tout est remis à zéro, et la génération avance pour qu'une réponse partie avant
    // le rebuild (envoi en vol, lecture, file) soit ignorée.
    _generation++;
    _queuedWatch = null;
    _queuedKey = null;
    _networkWatch = null;
    _paidElsewhere = null;
    _listenNetwork();
    return const WaveQrState();
  }

  /// Vrai si le retour du réseau est suivi : seulement alors, « Actualiser » peut être
  /// inactif hors réseau.
  bool get watchesNetwork => _networkWatch != null;

  void _listenNetwork() {
    try {
      _networkWatch = ref
          .read(networkStatusProvider)
          .onlineChanges
          .listen(
            _onOnlineChanged,
            onError: (Object _) {
              unawaited(_networkWatch?.cancel());
              _networkWatch = null;
              if (ref.mounted) state = state.copyWith(offline: false);
            },
          );
    } on Object {
      _networkWatch = null;
    }
  }

  void _onOnlineChanged(bool online) {
    if (!online || !ref.mounted) return;
    if (state.offline) state = state.copyWith(offline: false);
    if (state.phase == WaveQrPhase.queued) unawaited(refresh());
  }

  WaveQrGateway get _gateway => ref.read(waveQrGatewayProvider);

  RideGateway get _rides => ref.read(rideGatewayProvider);

  bool _current(int generation) => ref.mounted && generation == _generation;

  /// Ouvre la déclaration de [ride], la course telle que l'écran précédent l'a lue.
  ///
  /// Une déclaration de cette course encore dans la file du téléphone (écran recréé,
  /// application relancée) est retrouvée AVANT d'afficher le geste : son résultat est
  /// suivi par sa clé et le bouton n'est pas réactivé.
  Future<void> open(DriverRide ride) async {
    final int generation = ++_generation;
    _stopWatching();
    _paidElsewhere = null;
    state = WaveQrState(ride: ride);
    String? key;
    try {
      key = await _gateway.pendingKey(ride.id);
    } on Object {
      key = null;
    }
    if (!_current(generation)) return;
    // Sans réseau, l'écran le dit dès l'ouverture : la déclaration partira au retour du
    // réseau (maquette 04).
    final bool offline = await _isOffline();
    if (!_current(generation)) return;
    if (key != null && ride.status == RideStatus.completed) {
      state = WaveQrState(ride: _paidElsewhere ?? ride, phase: WaveQrPhase.queued, offline: offline);
      _watch(key);
      return;
    }
    // Un encaissement en espèces de la course déjà en file : pas de seconde action.
    if (key == null &&
        _paidElsewhere == null &&
        ride.status == RideStatus.completed &&
        await _cashQueued(ride.id)) {
      if (!_current(generation)) return;
      // La course vue payée pendant la lecture de la file l'emporte.
      if (_paidElsewhere == null) {
        state = WaveQrState(ride: ride, phase: WaveQrPhase.cashQueued);
        return;
      }
    }
    if (!_current(generation)) return;
    final DriverRide? paid = _paidElsewhere;
    if (paid != null || ride.status != RideStatus.completed) {
      _settle(paid ?? ride);
      return;
    }
    await _readFresh(ride, generation, offline: offline);
  }

  /// Le geste « Le passager a payé par Wave » se rend après une lecture réussie de la
  /// course : la course reçue de l'écran précédent a pu être payée depuis (déclaration
  /// déjà faite, retour Android, autre appareil). Sans réseau, la course la plus récente
  /// connue du téléphone tranche (payée : aucun geste ; `TERMINEE` sans paiement en file :
  /// geste, qui part dans la file locale). Un refus ou une erreur du cœur laisse
  /// « Actualiser » seul ; une panne du point de jeton de Keycloak (`TokenRefreshUnavailable` :
  /// 5xx, 408, 429, réponse illisible, assertion impossible à signer, `invalid_client` ou `unauthorized_client`,
  /// ADR 0040, point 7) n'est pas un refus : elle se traite comme l'absence de réseau (un délai
  /// dépassé ou une coupure donne déjà `NetworkUnavailable`).
  Future<void> _readFresh(DriverRide ride, int generation, {required bool offline}) async {
    WaveQrFailure failure = WaveQrFailure.unexpected;
    String? traceId;
    bool unreachable = false;
    try {
      final DriverRide fresh = await _rides.loadRide(ride.id);
      if (!_current(generation)) return;
      _settle(_paidElsewhere ?? fresh);
      if (state.phase == WaveQrPhase.paid) _notifyPaid(ride.id);
      if (offline && state.phase == WaveQrPhase.ready) state = state.copyWith(offline: true);
      return;
    } on NetworkUnavailable {
      unreachable = true;
    } on TokenRefreshUnavailable {
      unreachable = true;
    } on ApiProblem catch (problem) {
      // Refus ou erreur du cœur (401, 403, 404, 5xx...) : rien n'est affirmé, pas de geste.
      failure = waveQrFailureFromProblem(problem);
      traceId = problem.traceId;
    } on Object {
      failure = WaveQrFailure.unexpected;
    }
    if (unreachable) {
      if (!_current(generation)) return;
      // Pas de réseau (coupure, délai dépassé), ou point de jeton de Keycloak en panne
      // (`TokenRefreshUnavailable` : 5xx, 408, 429, réponse illisible, assertion impossible à signer, `invalid_client` ou `unauthorized_client`,
      // ADR 0040, point 7, jamais un refus) : la file locale doit
      // rester utilisable. La protection contre un second paiement se rabat sur la course
      // la plus récente connue du téléphone. Un vrai refus arrive en `ApiProblem`.
      _settle(_paidElsewhere ?? _latestLocal(ride));
      if (state.phase == WaveQrPhase.paid) _notifyPaid(ride.id);
      if (offline && state.phase == WaveQrPhase.ready) state = state.copyWith(offline: true);
      return;
    }
    if (!_current(generation)) return;
    final DriverRide? paid = _paidElsewhere;
    if (paid != null) {
      _settle(paid);
      return;
    }
    state = WaveQrState(
      ride: ride,
      phase: WaveQrPhase.notDeclarable,
      readFailure: failure,
      traceId: traceId,
      offline: offline,
    );
  }

  /// La course la plus récente connue du téléphone, pour [received] reçue à l'ouverture :
  /// celle de l'écran de la course si elle est payée (`paymentRecorded` après un succès),
  /// sinon [received].
  DriverRide _latestLocal(DriverRide received) {
    try {
      final DriverRide? local = ref.read(rideControllerProvider).ride;
      if (local != null && local.id == received.id && local.status == RideStatus.paid) return local;
    } on Object {
      // Écran de la course indisponible : la course reçue fait foi.
    }
    return received;
  }

  /// Le cœur a enregistré le paiement de la course (ou la dit déjà payée) : l'écran de la
  /// course la voit payée, que cet écran se ferme par « Je suis disponible » ou par le
  /// retour Android.
  void _notifyPaid(String rideId) {
    try {
      ref.read(rideControllerProvider.notifier).paymentRecorded(rideId);
    } on Object {
      // Écran de la course indisponible : la prochaine ouverture relit la course.
    }
  }

  /// Vrai si un encaissement en espèces de la course est encore dans la file du téléphone.
  /// File illisible : faux.
  Future<bool> _cashQueued(String rideId) async {
    try {
      return await ref.read(cashGatewayProvider).pendingKey(rideId) != null;
    } on Object {
      return false;
    }
  }

  /// L'écran de la course a vu la course `PAYEE` (paiement Wave en ligne abouti, ou course
  /// réglée autrement) pendant que la déclaration est ouverte : plus aucun geste de
  /// paiement, jamais. L'écran dit que la course est déjà payée, sans mode ni montant
  /// affirmés. Une déclaration envoyée, en file ou incertaine garde son suivi par clé, mais
  /// la course payée est retenue : le geste ne revient pas.
  void ridePaidElsewhere(DriverRide paid) {
    if (!ref.mounted || paid.status != RideStatus.paid) return;
    _clearNotice(paid.id);
    if (paid.id != state.ride?.id) return;
    switch (state.phase) {
      case WaveQrPhase.loading:
        _paidElsewhere = paid;
      case WaveQrPhase.ready ||
          WaveQrPhase.notDeclarable ||
          WaveQrPhase.cashQueued ||
          WaveQrPhase.refused ||
          WaveQrPhase.expired:
        _stopWatching();
        state = WaveQrState(ride: paid, phase: WaveQrPhase.paid);
      case WaveQrPhase.sending || WaveQrPhase.queued || WaveQrPhase.uncertain:
        state = state.copyWith(ride: paid);
      case WaveQrPhase.paid:
        break;
    }
  }

  /// La course lue, sans déclaration en attente : l'écran suit son statut.
  void _settle(DriverRide ride) {
    final WaveQrPhase phase = switch (ride.status) {
      RideStatus.paid => WaveQrPhase.paid,
      RideStatus.completed when ride.amountDueXof != null => WaveQrPhase.ready,
      _ => WaveQrPhase.notDeclarable,
    };
    state = WaveQrState(ride: ride, phase: phase);
  }

  /// « Le passager a payé par Wave » : déclare le montant dû entier, en un toucher.
  Future<void> declare() async {
    final DriverRide? ride = state.ride;
    // Sans effet hors de l'écran prêt (ou de la déclaration non envoyée, à refaire).
    if ((state.phase != WaveQrPhase.ready && state.phase != WaveQrPhase.expired) || ride == null) return;
    final int? amount = ride.amountDueXof;
    if (ride.status != RideStatus.completed || amount == null) return;
    final int generation = _generation;
    state = state.copyWith(
      phase: WaveQrPhase.sending,
      sentAmountXof: amount,
      clearFailure: true,
      clearReadFailure: true,
    );
    final WaveQrResult result;
    try {
      result = await _gateway.declare(ride.id, amountXof: amount, occurredAt: ref.read(rideClockProvider)());
    } on Object {
      if (!_current(generation)) return;
      // Erreur interne : la déclaration a pu être mise en file, on n'affirme rien.
      state = state.copyWith(phase: WaveQrPhase.uncertain, clearFailure: true);
      return;
    }
    final bool offline = result is WaveQrQueued && await _isOffline();
    if (!_current(generation)) return;
    _apply(result, offline: offline);
  }

  Future<bool> _isOffline() async {
    try {
      return !(await ref.read(networkStatusProvider).isOnline);
    } on Object {
      return false;
    }
  }

  void _apply(WaveQrResult result, {bool offline = false}) {
    switch (result) {
      case WaveQrDone(:final CashPayment payment):
        _stopWatching();
        state = WaveQrState(ride: state.ride, phase: WaveQrPhase.paid, payment: payment);
        _notifyPaid(state.ride?.id ?? payment.rideId);
      case WaveQrQueued(:final String? idempotencyKey):
        if (idempotencyKey == null) {
          // Sans clé, la demande ne peut pas être suivie : rien n'est affirmé.
          state = state.copyWith(phase: WaveQrPhase.uncertain, clearFailure: true);
          return;
        }
        state = state.copyWith(
          phase: WaveQrPhase.queued,
          offline: offline,
          clearFailure: true,
          clearReadFailure: true,
        );
        _watch(idempotencyKey);
      case WaveQrUnknown():
        state = state.copyWith(phase: WaveQrPhase.uncertain, clearFailure: true);
      case WaveQrRefused(:final WaveQrFailure failure, :final String? traceId):
        _stopWatching();
        // Réglage du cœur inactif (ADR 0089) : le refus fait foi pour le reste du service,
        // même si la déclaration vient de la file et que le chauffeur a quitté l'écran.
        if (failure == WaveQrFailure.providerNotAvailable) {
          _markProviderRefused();
        }
        if (state.ride?.status == RideStatus.paid) {
          // Course vue payée entre-temps : aucun refus ni geste ne s'affiche.
          state = WaveQrState(ride: state.ride, phase: WaveQrPhase.paid);
          return;
        }
        if (failure == WaveQrFailure.alreadyCompleted) {
          // Course déjà payée : l'état payé, pas une erreur bloquante. Le mode et le
          // montant payés ne sont pas connus ici : rien n'en est affirmé.
          state = WaveQrState(ride: state.ride, phase: WaveQrPhase.paid);
          final String? rideId = state.ride?.id;
          if (rideId != null) _notifyPaid(rideId);
          return;
        }
        // L'avis « la course n'est pas payée » seulement une fois la course exclue payée : les
        // chemins qui la disent payée (course vue payée, `alreadyCompleted`) sont sortis plus haut.
        if (failure == WaveQrFailure.providerNotAvailable && !screenOpen && !_knownPaid(state.ride)) {
          final DriverRide? refused = state.ride;
          if (refused != null) _announceRefusal(refused);
        }
        state = state.copyWith(
          phase: WaveQrPhase.refused,
          offline: false,
          failure: failure,
          traceId: traceId,
          clearTraceId: traceId == null,
          clearReadFailure: true,
        );
    }
  }

  /// Retient, pour le service courant, que le cœur n'accepte plus la déclaration. Sans
  /// service lu, rien n'est retenu : le bouton n'est de toute façon pas offert.
  void _markProviderRefused() {
    try {
      final String? shiftId = ref.read(serviceControllerProvider).shift?.id;
      if (shiftId != null) ref.read(waveQrRefusedShiftProvider.notifier).mark(shiftId);
    } on Object {
      // Service illisible : le bouton reste masqué faute de service lu.
    }
  }

  /// Course connue payée du contrôleur : retenue payée (`_paidElsewhere`), vue payée, état
  /// payé, ou vue payée par l'écran de la course.
  bool _knownPaid(DriverRide? ride) {
    if (ride == null) return false;
    if (ride.status == RideStatus.paid || state.phase == WaveQrPhase.paid) return true;
    final DriverRide? elsewhere = _paidElsewhere;
    if (elsewhere != null && elsewhere.id == ride.id) return true;
    try {
      final DriverRide? seen = ref.read(rideControllerProvider).ride;
      return seen != null && seen.id == ride.id && seen.status == RideStatus.paid;
    } on Object {
      return false;
    }
  }

  void _clearNotice(String rideId) {
    try {
      ref.read(waveQrRefusedNoticeProvider.notifier).clear(rideId: rideId);
    } on Object {
      // Avis illisible : rien à retirer.
    }
  }

  /// Écran quitté (« Je suis disponible », retour) : l'accueil dit que la déclaration n'a pas
  /// été enregistrée.
  void _announceRefusal(DriverRide ride) {
    try {
      final WaveQrRefusedRide refused = WaveQrRefusedRide(
        rideId: ride.id,
        amountXof: ride.amountDueXof,
        completedAt: ride.completedAt,
      );
      ref.read(waveQrRefusedNoticeProvider.notifier).show(refused);
    } on Object {
      // Avis impossible : le bouton reste masqué, rien d'autre.
    }
  }

  void _onQueuedOutcome(WaveQrResult result) {
    // Seule une déclaration restée en file attend un résultat tardif.
    if (state.phase != WaveQrPhase.queued) return;
    _apply(result);
  }

  /// « Actualiser » : relit la course. Un échec de lecture n'efface rien.
  Future<void> refresh() async {
    final DriverRide? ride = state.ride;
    if (ride == null || state.phase == WaveQrPhase.loading || state.phase == WaveQrPhase.sending) return;
    final int generation = _generation;
    if (state.phase == WaveQrPhase.uncertain) {
      // La déclaration a pu être mise en file malgré l'erreur : avant de rouvrir le geste
      // (qui créerait une seconde action sous une autre clé), la file est lue.
      String? key;
      try {
        key = await _gateway.pendingKey(ride.id);
      } on Object {
        key = null;
      }
      if (!_current(generation)) return;
      final bool offline = key != null && await _isOffline();
      if (!_current(generation)) return;
      if (key != null && state.phase == WaveQrPhase.uncertain) {
        state = state.copyWith(
          phase: WaveQrPhase.queued,
          offline: offline,
          clearFailure: true,
          clearReadFailure: true,
        );
        _watch(key);
      }
    }
    // L'encaissement en file a pu partir ou disparaître. Même sorti de la file, l'état
    // bloquant reste jusqu'à une relecture réussie de la course : elle seule tranche (payée,
    // ou `TERMINEE` et geste rendu). Un échec de lecture garde le blocage.
    bool releaseCash = false;
    if (state.phase == WaveQrPhase.cashQueued) {
      releaseCash = !await _cashQueued(ride.id);
      if (!_current(generation)) return;
    }
    // La file est lue AVANT le cœur : une déclaration déjà partie (donc enregistrée) est
    // retrouvée par la lecture de la course, et une déclaration disparue sans résultat
    // n'est jamais confondue avec elle.
    final String? trackedKey = _queuedKey;
    final bool keyGone = trackedKey != null && await _leftQueue(ride.id);
    if (!_current(generation)) return;
    try {
      final DriverRide fresh = await _rides.loadRide(ride.id);
      if (!_current(generation)) return;
      _onFreshRide(fresh, releaseCash: releaseCash);
      if (keyGone && _queuedKey == trackedKey) _expireWaiting();
    } on NetworkUnavailable {
      if (!_current(generation)) return;
      final bool offline = state.phase == WaveQrPhase.queued ? await _isOffline() : state.offline;
      if (!_current(generation)) return;
      state = state.copyWith(offline: offline, readFailure: WaveQrFailure.network);
    } on ApiProblem catch (problem) {
      if (!_current(generation)) return;
      state = state.copyWith(
        readFailure: waveQrFailureFromProblem(problem),
        traceId: problem.traceId,
        clearTraceId: problem.traceId == null,
      );
    } on Object {
      if (!_current(generation)) return;
      state = state.copyWith(readFailure: WaveQrFailure.unexpected);
    }
  }

  Future<bool> _leftQueue(String rideId) async {
    try {
      return await _gateway.pendingKey(rideId) == null;
    } on Object {
      return false;
    }
  }

  /// La déclaration suivie a quitté la file sans résultat vu : aucun résultat ne viendra.
  /// Si la course n'est toujours pas payée, l'attente se termine sans rien affirmer et le
  /// chauffeur peut refaire le geste, avec une nouvelle demande.
  void _expireWaiting() {
    final DriverRide? ride = state.ride;
    if (state.phase != WaveQrPhase.queued || ride == null) return;
    if (ride.status != RideStatus.completed) return;
    _stopWatching();
    state = state.copyWith(
      phase: WaveQrPhase.expired,
      offline: false,
      clearSentAmount: true,
      clearFailure: true,
      clearReadFailure: true,
    );
  }

  /// Course relue : une révision inférieure à celle déjà appliquée est ignorée.
  void _onFreshRide(DriverRide fresh, {bool releaseCash = false}) {
    final DriverRide? known = state.ride;
    final int? knownRevision = known?.revision;
    final int? freshRevision = fresh.revision;
    if (known != null &&
        known.id == fresh.id &&
        knownRevision != null &&
        freshRevision != null &&
        freshRevision < knownRevision) {
      state = state.copyWith(offline: false, clearReadFailure: true);
      return;
    }
    if (fresh.status == RideStatus.paid) {
      // Déjà payée (déclaration partie, ou course réglée autrement) : si la déclaration
      // vient d'être enregistrée, son mode et son montant restent affichés.
      _stopWatching();
      state = WaveQrState(ride: fresh, phase: WaveQrPhase.paid, payment: state.payment);
      _clearNotice(fresh.id);
      _notifyPaid(fresh.id);
      return;
    }
    switch (state.phase) {
      case WaveQrPhase.paid:
        state = state.copyWith(offline: false, clearReadFailure: true);
      case WaveQrPhase.cashQueued when releaseCash:
        // L'encaissement a quitté la file et la course est relue : elle tranche.
        _stopWatching();
        _settle(fresh);
      case WaveQrPhase.queued || WaveQrPhase.sending || WaveQrPhase.cashQueued:
        state = state.copyWith(ride: fresh, offline: false, clearReadFailure: true);
      case WaveQrPhase.refused when state.failure == WaveQrFailure.amountMismatch:
        // Montant dû modifié : l'écran prêt revient avec le nouveau montant et la ligne de
        // vérification, l'ancien montant déclaré est effacé.
        _stopWatching();
        _settle(fresh);
        if (state.phase == WaveQrPhase.ready) state = state.copyWith(amountChanged: true);
      case WaveQrPhase.loading ||
          WaveQrPhase.ready ||
          WaveQrPhase.uncertain ||
          WaveQrPhase.refused ||
          WaveQrPhase.expired ||
          WaveQrPhase.notDeclarable:
        _stopWatching();
        _settle(fresh);
    }
  }

  void _watch(String? idempotencyKey) {
    _stopWatching();
    if (idempotencyKey == null) return;
    final String? rideId = state.ride?.id;
    if (rideId == null) return;
    _queuedKey = idempotencyKey;
    _queuedWatch = _gateway.queuedOutcomes(idempotencyKey, rideId: rideId).listen(_onQueuedOutcome);
  }

  void _stopWatching() {
    unawaited(_queuedWatch?.cancel());
    _queuedWatch = null;
    _queuedKey = null;
  }
}

/// État de la déclaration « payé par Wave ».
final NotifierProvider<WaveQrController, WaveQrState> waveQrControllerProvider =
    NotifierProvider<WaveQrController, WaveQrState>(WaveQrController.new);
