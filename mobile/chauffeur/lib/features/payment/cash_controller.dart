import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../ride/ride_controller.dart' show rideControllerProvider;
import '../ride/ride_gateway.dart';
import '../ride/ride_models.dart';
import 'cash_gateway.dart';
import 'cash_models.dart';
import 'cash_state.dart';
import 'wave_qr_availability.dart' show waveQrRefusedNoticeProvider;
import 'wave_qr_gateway.dart' show waveQrGatewayProvider;

/// Encaissement en espèces d'une course `TERMINEE` (L1-PAY-01, partie chauffeur 1).
///
/// Règles :
/// - le montant envoyé est le montant dû lu au cœur (`amountDueXof`), exactement ;
///   cette partie ne saisit aucun autre montant et ne demande aucun motif d'écart ;
/// - « Course payée » n'est affiché que si le cœur a enregistré l'encaissement (ou
///   dit que la course était déjà payée) : sans réponse du cœur, l'encaissement est
///   seulement enregistré sur le téléphone (ADR 0014, point 4) ;
/// - un encaissement en cours, en file ou incertain n'est jamais renvoyé par un
///   second toucher : une seule demande à la fois, une seule clé d'idempotence ;
/// - le résultat tardif d'un encaissement en file n'est lu que s'il porte la clé de
///   cette demande.
class CashController extends Notifier<CashState> {
  /// Suit le résultat de l'encaissement resté en file, et de lui seul.
  StreamSubscription<CashResult>? _queuedWatch;

  /// Clé de l'encaissement suivi par [_queuedWatch], `null` sans attente suivie.
  String? _queuedKey;

  /// Suit le retour du réseau (`NetworkStatus.onlineChanges` du socle). `null` sans
  /// source de réseau : « Actualiser » reste alors toujours actif.
  StreamSubscription<bool>? _networkWatch;

  /// Change à chaque ouverture : une réponse arrivée après un changement de course
  /// est ignorée.
  int _generation = 0;

  /// Course vue `PAYEE` par l'écran de la course pendant que [open] lit encore la file
  /// du téléphone : [open] l'applique au lieu de la course `TERMINEE` reçue.
  DriverRide? _paidElsewhere;

  /// Une relecture de [followPayment] est en cours : jamais deux à la fois.
  bool _following = false;

  @override
  CashState build() {
    ref.watch(cashGatewayProvider);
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
    _following = false;
    _listenNetwork();
    return const CashState();
  }

  /// Vrai si le retour du réseau est suivi : seulement alors, « Actualiser » peut être
  /// inactif hors réseau (le retour du réseau le réactive). Sans source de réseau,
  /// il resterait inactif pour toujours.
  bool get watchesNetwork => _networkWatch != null;

  void _listenNetwork() {
    try {
      _networkWatch = ref
          .read(networkStatusProvider)
          .onlineChanges
          .listen(
            _onOnlineChanged,
            // Source de réseau en panne : on ne s'y fie plus, « Actualiser » redevient actif.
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

  /// Retour du réseau : le bandeau « Hors réseau » se retire (« Actualiser » redevient
  /// actif) et, pour un encaissement en file, la course est relue une fois.
  void _onOnlineChanged(bool online) {
    if (!online || !ref.mounted) return;
    if (state.offline) state = state.copyWith(offline: false);
    if (state.phase == CashPhase.queued) unawaited(refresh());
  }

  CashGateway get _cash => ref.read(cashGatewayProvider);

  RideGateway get _rides => ref.read(rideGatewayProvider);

  bool _current(int generation) => ref.mounted && generation == _generation;

  /// Ouvre l'encaissement de [ride], la course telle que l'écran « Course terminée »
  /// vient de la lire.
  ///
  /// Un encaissement de cette course encore dans la file du téléphone (écran
  /// recréé, application relancée) est retrouvé AVANT d'afficher le geste : son
  /// résultat est suivi par sa clé et le bouton n'est pas réactivé.
  Future<void> open(DriverRide ride) async {
    final int generation = ++_generation;
    _stopWatching();
    _paidElsewhere = null;
    // Une relecture de suivi partie avant cette ouverture ne doit pas bloquer celles
    // de la nouvelle course : sa réponse est ignorée par la génération.
    _following = false;
    state = CashState(ride: ride);
    String? key;
    try {
      key = await _cash.pendingKey(ride.id);
    } on Object {
      // File illisible : on ouvre comme sans attente connue.
      key = null;
    }
    if (!_current(generation)) return;
    if (key != null && ride.status == RideStatus.completed) {
      final bool offline = await _isOffline();
      if (!_current(generation)) return;
      state = CashState(ride: ride, phase: CashPhase.queued, offline: offline);
      _watch(key);
      return;
    }
    // Une déclaration Wave de la course déjà en file : pas de seconde action.
    if (key == null && _paidElsewhere == null && ride.status == RideStatus.completed) {
      final bool waveQueued = await _waveQueued(ride.id);
      if (!_current(generation)) return;
      // La course vue payée pendant la lecture de la file l'emporte.
      if (waveQueued && _paidElsewhere == null) {
        state = CashState(ride: ride, phase: CashPhase.waveQueued);
        return;
      }
    }
    final DriverRide? paid = _paidElsewhere;
    if (paid != null || ride.status != RideStatus.completed) {
      _settle(paid ?? ride);
      return;
    }
    await _readFresh(ride, generation);
  }

  /// Le geste d'encaissement se rend après une lecture réussie de la course : la course
  /// reçue de l'écran précédent a pu être payée depuis (encaissement déjà fait, retour
  /// Android, autre appareil). Sans réseau, la course la plus récente connue du téléphone
  /// tranche (payée : aucun geste ; `TERMINEE` sans paiement en file : geste, qui part dans
  /// la file locale). Un refus ou une erreur du cœur laisse « Actualiser » seul ; une panne du
  /// point de jeton de Keycloak (`TokenRefreshUnavailable` : 5xx, 408, 429, réponse illisible,
  /// assertion impossible à signer, `invalid_client` ou `unauthorized_client`, ADR 0040, point 7) n'est pas un
  /// refus : elle se traite comme l'absence de réseau (un délai dépassé ou une coupure donne déjà
  /// `NetworkUnavailable`).
  Future<void> _readFresh(DriverRide ride, int generation) async {
    CashFailure failure = CashFailure.unexpected;
    String? traceId;
    bool unreachable = false;
    try {
      final DriverRide fresh = await _rides.loadRide(ride.id);
      if (!_current(generation)) return;
      _settle(_paidElsewhere ?? fresh);
      if (state.phase == CashPhase.paid) _notifyPaid(ride.id);
      return;
    } on NetworkUnavailable {
      unreachable = true;
    } on TokenRefreshUnavailable {
      unreachable = true;
    } on ApiProblem catch (problem) {
      // Refus ou erreur du cœur (401, 403, 404, 5xx...) : rien n'est affirmé, pas de geste.
      failure = cashFailureFromProblem(problem);
      traceId = problem.traceId;
    } on Object {
      failure = CashFailure.unexpected;
    }
    if (unreachable) {
      if (!_current(generation)) return;
      // Pas de réseau (coupure, délai dépassé), ou point de jeton de Keycloak en panne
      // (`TokenRefreshUnavailable` : 5xx, 408, 429, réponse illisible, assertion impossible à signer, `invalid_client` ou `unauthorized_client`,
      // ADR 0040, point 7, jamais un refus) : la file locale doit
      // rester utilisable. La protection contre un second paiement se rabat sur la course
      // la plus récente connue du téléphone. Un vrai refus (401 définitif, téléphone
      // révoqué, compte désactivé) arrive en `ApiProblem` et ne passe pas ici.
      final DriverRide local = _latestLocal(ride);
      _settle(_paidElsewhere ?? local);
      if (state.phase == CashPhase.paid) {
        _notifyPaid(ride.id);
      } else if (state.phase == CashPhase.ready) {
        final bool offline = await _isOffline();
        if (!_current(generation)) return;
        if (offline) state = state.copyWith(offline: true);
      }
      return;
    }
    if (!_current(generation)) return;
    final DriverRide? paid = _paidElsewhere;
    if (paid != null) {
      _settle(paid);
      return;
    }
    final bool offline = await _isOffline();
    if (!_current(generation)) return;
    state = CashState(
      ride: ride,
      phase: CashPhase.notCollectable,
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
      // Course encaissée : l'avis « déclaration refusée » de cette course n'a plus lieu d'être.
      ref.read(waveQrRefusedNoticeProvider.notifier).clear(rideId: rideId);
    } on Object {
      // Avis indisponible : sans effet sur l'encaissement.
    }
    try {
      ref.read(rideControllerProvider.notifier).paymentRecorded(rideId);
    } on Object {
      // Écran de la course indisponible : la prochaine ouverture relit la course.
    }
  }

  /// Vrai si une déclaration Wave de la course est encore dans la file du téléphone.
  /// File illisible : faux.
  Future<bool> _waveQueued(String rideId) async {
    try {
      return await ref.read(waveQrGatewayProvider).pendingKey(rideId) != null;
    } on Object {
      return false;
    }
  }

  /// L'écran de la course a vu la course `PAYEE` (paiement Wave arrivé) pendant que
  /// l'encaissement est ouvert : tant que ce téléphone n'a rien envoyé ni mis en file,
  /// la demande d'espèces se retire et l'écran dit que la course est déjà payée, sans
  /// mode ni montant affirmés. Un encaissement expiré (sorti de la file sans résultat)
  /// n'a plus rien d'en attente : le geste à refaire se retire aussi, la course étant
  /// payée. Un encaissement envoyé, en file, incertain ou refusé garde son flux : le
  /// cœur répond `PAYMENT_ALREADY_COMPLETED` au besoin.
  void ridePaidElsewhere(DriverRide paid) {
    if (!ref.mounted || paid.status != RideStatus.paid) return;
    if (paid.id != state.ride?.id) return;
    switch (state.phase) {
      case CashPhase.loading:
        _paidElsewhere = paid;
      case CashPhase.ready || CashPhase.notCollectable || CashPhase.waveQueued || CashPhase.expired:
        _settle(paid);
      case CashPhase.sending ||
          CashPhase.queued ||
          CashPhase.uncertain ||
          CashPhase.refused ||
          CashPhase.paid:
        break;
    }
  }

  /// Relecture régulière de la course quand aucun écran de la course ne la suit (écran
  /// ouvert depuis le refus de fermeture) : si le cœur la dit `PAYEE`, la demande
  /// d'espèces se retire comme pour [ridePaidElsewhere]. Sans effet hors des états où ce
  /// retrait est permis ; un échec de lecture (hors réseau, refus, erreur) ne change rien :
  /// la relecture suivante réessaie.
  Future<void> followPayment() async {
    final DriverRide? ride = state.ride;
    if (!ref.mounted || _following || ride == null) return;
    if (state.phase != CashPhase.ready &&
        state.phase != CashPhase.notCollectable &&
        state.phase != CashPhase.waveQueued &&
        state.phase != CashPhase.expired) {
      return;
    }
    _following = true;
    final int generation = _generation;
    try {
      final DriverRide fresh = await _rides.loadRide(ride.id);
      if (!_current(generation)) return;
      ridePaidElsewhere(fresh);
      // Le cœur dit la course payée et l'encaissement s'est réglé sur cet état : l'écran de
      // la course en est averti, comme sur les autres chemins. Sans boucle : l'écran de la
      // course n'appelle [ridePaidElsewhere] que sur un changement de sa course, et cet
      // appel est sans effet une fois l'encaissement payé.
      if (fresh.status == RideStatus.paid && state.phase == CashPhase.paid && state.ride?.id == fresh.id) {
        _notifyPaid(fresh.id);
      }
    } on Object {
      // Hors réseau, refus ou réponse illisible : l'état affiché reste.
    } finally {
      // Libéré sans condition de génération : un verrou resté pris arrêterait le suivi
      // sans bruit (réouverture pendant une relecture lente).
      if (ref.mounted) _following = false;
    }
  }

  /// La course lue, sans encaissement en attente : l'écran suit son statut.
  void _settle(DriverRide ride) {
    final CashPhase phase = switch (ride.status) {
      RideStatus.paid => CashPhase.paid,
      RideStatus.completed when ride.amountDueXof != null => CashPhase.ready,
      _ => CashPhase.notCollectable,
    };
    state = CashState(ride: ride, phase: phase);
  }

  /// « Confirmer `<montant>` FCFA encaissés » : encaisse le montant dû, ni plus ni moins.
  Future<void> confirm() async {
    final DriverRide? ride = state.ride;
    // Sans effet hors de l'écran prêt (ou de l'encaissement non envoyé, à refaire),
    // sur une course `TERMINEE` avec son montant dû : jamais deux demandes à la fois.
    if ((state.phase != CashPhase.ready && state.phase != CashPhase.expired) || ride == null) return;
    final int? amount = ride.amountDueXof;
    if (ride.status != RideStatus.completed || amount == null) return;
    final int generation = _generation;
    state = state.copyWith(
      phase: CashPhase.sending,
      sentAmountXof: amount,
      clearFailure: true,
      clearReadFailure: true,
    );
    final CashResult result;
    try {
      result = await _cash.record(ride.id, amountXof: amount, occurredAt: ref.read(rideClockProvider)());
    } on Object {
      if (!_current(generation)) return;
      // Erreur interne : l'encaissement a pu être mis en file, on n'affirme rien.
      state = state.copyWith(phase: CashPhase.uncertain, clearFailure: true);
      return;
    }
    // Une demande reste en file aussi pour une panne du serveur ou un renvoi en cours :
    // le bandeau « Hors réseau » suit l'état réel du réseau, pas la mise en file.
    final bool offline = result is CashQueued && await _isOffline();
    if (!_current(generation)) return;
    _apply(result, offline: offline);
  }

  /// Vrai seulement si la source de réseau dit qu'il n'y en a pas ; lecture en échec
  /// ou sans source : faux (« Actualiser » reste actif).
  Future<bool> _isOffline() async {
    try {
      return !(await ref.read(networkStatusProvider).isOnline);
    } on Object {
      return false;
    }
  }

  void _apply(CashResult result, {bool offline = false}) {
    switch (result) {
      case CashDone(:final CashPayment payment):
        _stopWatching();
        state = CashState(ride: state.ride, phase: CashPhase.paid, payment: payment);
        _notifyPaid(state.ride?.id ?? payment.rideId);
      case CashQueued(:final String? idempotencyKey):
        state = state.copyWith(
          phase: CashPhase.queued,
          offline: offline,
          clearFailure: true,
          clearReadFailure: true,
        );
        _watch(idempotencyKey);
      case CashUnknown():
        state = state.copyWith(phase: CashPhase.uncertain, clearFailure: true);
      case CashRefused(:final CashFailure failure, :final String? traceId):
        _stopWatching();
        if (failure == CashFailure.alreadyCompleted) {
          // Course déjà payée : l'état payé, pas une erreur bloquante. Le mode et le
          // montant payés ne sont pas connus ici : rien n'en est affirmé.
          state = CashState(ride: state.ride, phase: CashPhase.paid);
          final String? rideId = state.ride?.id;
          if (rideId != null) _notifyPaid(rideId);
          return;
        }
        state = state.copyWith(
          phase: CashPhase.refused,
          offline: false,
          failure: failure,
          traceId: traceId,
          clearTraceId: traceId == null,
          clearReadFailure: true,
        );
    }
  }

  void _onQueuedOutcome(CashResult result) {
    // Seul un encaissement resté en file attend un résultat tardif.
    if (state.phase != CashPhase.queued) return;
    _apply(result);
  }

  /// « Actualiser » : relit la course. Un échec de lecture n'efface rien : l'état
  /// courant reste affiché, avec le bandeau « Hors réseau » si le cœur n'a pas répondu.
  Future<void> refresh() async {
    final DriverRide? ride = state.ride;
    if (ride == null || state.phase == CashPhase.loading || state.phase == CashPhase.sending) return;
    final int generation = _generation;
    if (state.phase == CashPhase.uncertain) {
      // L'encaissement a pu être mis en file malgré l'erreur : avant de rouvrir le
      // geste (qui créerait une seconde action sous une autre clé), la file est lue.
      String? key;
      try {
        key = await _cash.pendingKey(ride.id);
      } on Object {
        key = null;
      }
      if (!_current(generation)) return;
      final bool offline = key != null && await _isOffline();
      if (!_current(generation)) return;
      if (key != null && state.phase == CashPhase.uncertain) {
        state = state.copyWith(
          phase: CashPhase.queued,
          offline: offline,
          clearFailure: true,
          clearReadFailure: true,
        );
        _watch(key);
      }
    }
    // La déclaration Wave en file a pu partir ou disparaître. Même sortie de la file,
    // l'état bloquant reste jusqu'à une relecture réussie de la course : elle seule tranche
    // (payée, ou `TERMINEE` et geste rendu). Un échec de lecture garde le blocage.
    bool releaseWave = false;
    if (state.phase == CashPhase.waveQueued) {
      releaseWave = !await _waveQueued(ride.id);
      if (!_current(generation)) return;
    }
    // La file est lue AVANT le cœur : un encaissement déjà parti (donc enregistré)
    // est alors retrouvé par la lecture de la course, et un encaissement disparu sans
    // résultat (refus manqué, purge par âge) n'est jamais confondu avec lui.
    final String? trackedKey = _queuedKey;
    final bool keyGone = trackedKey != null && await _leftQueue(ride.id);
    if (!_current(generation)) return;
    try {
      final DriverRide fresh = await _rides.loadRide(ride.id);
      if (!_current(generation)) return;
      _onFreshRide(fresh, releaseWave: releaseWave);
      if (keyGone && _queuedKey == trackedKey) _expireWaiting();
    } on NetworkUnavailable {
      if (!_current(generation)) return;
      // Le bandeau « Hors réseau » n'accompagne que l'encaissement en file : ailleurs,
      // l'échec de lecture est dit par son libellé et « Actualiser » reste possible.
      // `NetworkUnavailable` vient aussi d'un délai dépassé, réseau présent : le
      // bandeau suit alors l'état réel du réseau, jamais le seul échec de lecture.
      final bool offline = state.phase == CashPhase.queued ? await _isOffline() : state.offline;
      if (!_current(generation)) return;
      state = state.copyWith(offline: offline, readFailure: CashFailure.network);
    } on ApiProblem catch (problem) {
      if (!_current(generation)) return;
      state = state.copyWith(
        readFailure: cashFailureFromProblem(problem),
        traceId: problem.traceId,
        clearTraceId: problem.traceId == null,
      );
    } on Object {
      if (!_current(generation)) return;
      state = state.copyWith(readFailure: CashFailure.unexpected);
    }
  }

  /// Vrai si plus aucun encaissement de la course [rideId] n'est en file. File
  /// illisible : faux, l'attente est gardée.
  Future<bool> _leftQueue(String rideId) async {
    try {
      return await _cash.pendingKey(rideId) == null;
    } on Object {
      return false;
    }
  }

  /// L'encaissement suivi a quitté la file sans résultat vu : aucun résultat ne
  /// viendra. Si la course n'est toujours pas payée, l'attente se termine sans rien
  /// affirmer et le chauffeur peut refaire le geste, avec une nouvelle demande.
  void _expireWaiting() {
    final DriverRide? ride = state.ride;
    if (state.phase != CashPhase.queued || ride == null) return;
    if (ride.status != RideStatus.completed) return;
    _stopWatching();
    state = state.copyWith(
      phase: CashPhase.expired,
      offline: false,
      clearSentAmount: true,
      clearFailure: true,
      clearReadFailure: true,
    );
  }

  /// Course relue : une révision inférieure à celle déjà appliquée (`Ride.revision`,
  /// jeton d'ordre du contrat) est ignorée. Sans comparaison possible, on applique.
  void _onFreshRide(DriverRide fresh, {bool releaseWave = false}) {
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
      // Déjà payée (encaissement parti, ou course réglée autrement) : si l'encaissement
      // vient d'être enregistré, son mode et son montant restent affichés.
      _stopWatching();
      state = CashState(ride: fresh, phase: CashPhase.paid, payment: state.payment);
      _notifyPaid(fresh.id);
      return;
    }
    switch (state.phase) {
      case CashPhase.paid:
        // Un paiement enregistré ne se défait pas sur une lecture.
        state = state.copyWith(offline: false, clearReadFailure: true);
      case CashPhase.waveQueued when releaseWave:
        // La déclaration a quitté la file et la course est relue : elle tranche.
        _stopWatching();
        _settle(fresh);
      case CashPhase.queued || CashPhase.sending || CashPhase.waveQueued:
        // Rien n'a changé pour l'encaissement en attente : l'attente reste affichée.
        state = state.copyWith(ride: fresh, offline: false, clearReadFailure: true);
      case CashPhase.refused when state.failure == CashFailure.handoverValidated:
        // La remise de caisse est validée : relire la course n'y change rien.
        state = state.copyWith(ride: fresh, offline: false, clearReadFailure: true);
      case CashPhase.loading ||
          CashPhase.ready ||
          CashPhase.uncertain ||
          CashPhase.refused ||
          CashPhase.expired ||
          CashPhase.notCollectable:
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
    _queuedWatch = _cash.queuedOutcomes(idempotencyKey, rideId: rideId).listen(_onQueuedOutcome);
  }

  void _stopWatching() {
    unawaited(_queuedWatch?.cancel());
    _queuedWatch = null;
    _queuedKey = null;
  }
}

/// État de l'encaissement en espèces.
final NotifierProvider<CashController, CashState> cashControllerProvider =
    NotifierProvider<CashController, CashState>(CashController.new);
