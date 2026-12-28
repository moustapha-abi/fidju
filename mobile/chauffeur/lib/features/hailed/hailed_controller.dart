import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../report/lost_report.dart';
import '../ride/ride_controller.dart';
import '../ride/ride_models.dart';
import '../ride/ride_state.dart';
import '../service/service_controller.dart' show serviceControllerProvider;
import 'hailed_gateway.dart';
import 'hailed_models.dart';
import 'hailed_state.dart';

/// Lecture de la position qui a échoué, rangée pour l'interface.
class _PositionFailed implements Exception {
  const _PositionFailed(this.failure);

  final HailedPositionFailure failure;
}

/// Course hélée (L1-RID-03) : démarrage en un geste depuis « Disponible », écran « En
/// course · hélée », destination facultative choisie parmi les repères, puis fin de
/// course par le parcours de la course (`RideController`).
///
/// Règles :
/// - le départ est la position lue sur le téléphone au moment du geste, jamais une
///   position inventée : sans position, aucune course n'est créée ;
/// - la création passe par la file locale (`Idempotency-Key` générée une seule fois,
///   donc aucun doublon en cas de renvoi) ; **la course n'est « en course » que si
///   le cœur l'a rendue** ; sans réponse, l'écran dit seulement « enregistrée sur le
///   téléphone » ;
/// - le prix et le mode de paiement affichés sont ceux que le cœur a rendus
///   (`amountDueXof`, `paymentMethod`) : rien n'est calculé ni codé ici ;
/// - un second toucher pendant la lecture, l'envoi ou l'attente n'envoie rien ;
/// - une création ou une destination qui quitte la file sans résultat (purge par âge)
///   est détectée au retour du réseau : l'écran le dit sans rien affirmer sur le
///   serveur et propose de revenir au service (création) ou de refaire la destination.
class HailedController extends Notifier<HailedState> {
  /// Suit le résultat de la création restée en file, et d'elle seule.
  StreamSubscription<HailedResult>? _createWatch;

  /// Suit le résultat de la destination restée en file, et d'elle seule.
  StreamSubscription<HailedResult>? _dropoffWatch;

  /// Clé de la création suivie par [_createWatch], `null` sans attente suivie.
  String? _createKey;

  /// Clé de la destination suivie par [_dropoffWatch], `null` sans attente suivie.
  String? _dropoffKey;

  /// Suit le retour du réseau (`NetworkStatus.onlineChanges` du socle), seulement
  /// tant qu'une action reste en file : au retour du réseau, la file est relue.
  StreamSubscription<bool>? _networkWatch;

  /// Change à chaque démarrage ou sortie : une réponse arrivée après est ignorée.
  int _generation = 0;

  @override
  HailedState build() {
    // L'écran de la course hélée (ou de son refus) qui apparaît ou quitte l'écran relance le solde
    // d'un service fermé ailleurs (`ServiceController.retrySettle`).
    listenSelf((HailedState? previous, HailedState next) {
      if (previous != null && previous.phase != next.phase && ref.exists(serviceControllerProvider)) {
        ref.read(serviceControllerProvider.notifier).retrySettle();
      }
      // Course hélée commencée (ou gardée pour envoi) : l'avis d'un signalement resté sans
      // suite est retiré (L1-SAF-02, proposition 66). L'état initial est au repos.
      if (previous?.phase != next.phase &&
          (next.phase == HailedPhase.active || next.phase == HailedPhase.queued)) {
        ref.read(lostReportProvider.notifier).clear();
      }
    });
    ref.onDispose(() {
      unawaited(_createWatch?.cancel());
      unawaited(_dropoffWatch?.cancel());
      unawaited(_networkWatch?.cancel());
    });
    // `invalidate` relance `build()` sur la MÊME instance : les champs privés survivent.
    // Clés et abonnements remis à zéro, génération avancée (réponses en vol ignorées).
    _generation++;
    _createWatch = null;
    _dropoffWatch = null;
    _createKey = null;
    _dropoffKey = null;
    _networkWatch = null;
    return const HailedState();
  }

  // Lus à l'usage, jamais dans `build` : l'écran « Disponible » observe cet état
  // avant que le socle (client d'API, file locale) soit fourni.
  HailedGateway get _gateway => ref.read(hailedGatewayProvider);

  bool _current(int generation) => ref.mounted && generation == _generation;

  /// « Course hélée » : lit la position, puis crée la course. Sans effet hors de
  /// l'écran « Disponible » (une seule demande à la fois).
  Future<void> start() async {
    if (state.phase != HailedPhase.idle) return;
    final int generation = ++_generation;
    final DateTime startedAt = ref.read(hailedClockProvider)();
    state = const HailedState(phase: HailedPhase.locating);
    final LocationFix fix;
    try {
      fix = await _readPosition();
    } on _PositionFailed catch (error) {
      if (!_current(generation)) return;
      state = HailedState(phase: HailedPhase.positionFailed, positionFailure: error.failure);
      return;
    }
    if (!_current(generation)) return;
    state = HailedState(phase: HailedPhase.creating, startedAt: startedAt);
    final HailedResult result;
    try {
      result = await _gateway.create(
        latitude: fix.latitude,
        longitude: fix.longitude,
        occurredAt: startedAt,
      );
    } on Object {
      if (!_current(generation)) return;
      // Erreur interne : la création a pu être mise en file, on n'affirme rien.
      state = HailedState(phase: HailedPhase.uncertain, startedAt: startedAt);
      return;
    }
    if (!_current(generation)) return;
    _applyCreate(result);
  }

  /// « Réessayer » après un échec de lecture de la position : repart du repos.
  Future<void> retry() async {
    if (state.phase != HailedPhase.positionFailed) return;
    _generation++;
    state = const HailedState();
    await start();
  }

  Future<LocationFix> _readPosition() async {
    final LocationReader reader;
    try {
      reader = ref.read(hailedLocationReaderProvider);
    } on Object {
      // Aucun lecteur de position fourni par l'app : pas de position inventée.
      throw const _PositionFailed(HailedPositionFailure.unavailable);
    }
    try {
      LocationAccess access = await reader.checkAccess();
      if (access == LocationAccess.notGranted) access = await reader.requestAccess();
      if (access != LocationAccess.granted) {
        throw const _PositionFailed(HailedPositionFailure.denied);
      }
      return await reader.read(timeLimit: hailedPositionTimeLimit);
    } on _PositionFailed {
      rethrow;
    } on LocationReadException catch (error) {
      throw _PositionFailed(switch (error.failure) {
        LocationFailure.denied => HailedPositionFailure.denied,
        LocationFailure.serviceDisabled => HailedPositionFailure.serviceDisabled,
        LocationFailure.timeout => HailedPositionFailure.timeout,
        LocationFailure.unknown => HailedPositionFailure.unavailable,
      });
    } on Object {
      throw const _PositionFailed(HailedPositionFailure.unavailable);
    }
  }

  void _applyCreate(HailedResult result) {
    final DateTime? startedAt = state.startedAt;
    switch (result) {
      case HailedDone(:final DriverRide ride):
        _stopCreateWatch();
        // Seule une course `EN_COURSE` est la course hélée démarrée : tout autre
        // statut est une réponse inattendue, rien n'est affirmé.
        state = ride.status == RideStatus.inProgress
            ? HailedState(phase: HailedPhase.active, ride: ride, startedAt: startedAt)
            : HailedState(phase: HailedPhase.uncertain, startedAt: startedAt);
      case HailedQueued(:final String? idempotencyKey):
        state = HailedState(phase: HailedPhase.queued, startedAt: startedAt, offline: true);
        _watchCreate(idempotencyKey);
      case HailedUnknown():
        _stopCreateWatch();
        state = HailedState(phase: HailedPhase.uncertain, startedAt: startedAt);
      case HailedRefused(:final HailedFailure failure, :final String? traceId):
        _stopCreateWatch();
        state = _refusedState(failure, traceId, startedAt);
        // `409 NO_OPEN_SHIFT` : le service a pu être fermé ailleurs alors que « Disponible » est
        // affiché. Le service est relu une fois ; sans service ouvert, « Retour » mène à l'accueil
        // « Hors service ».
        if (failure == HailedFailure.noOpenShift && ref.exists(serviceControllerProvider)) {
          unawaited(ref.read(serviceControllerProvider.notifier).recheckOpenShift());
        }
    }
  }

  HailedState _refusedState(HailedFailure failure, String? traceId, DateTime? startedAt) =>
      HailedState(phase: HailedPhase.refused, failure: failure, traceId: traceId, startedAt: startedAt);

  /// Reprend une création restée dans la file du téléphone avant un redémarrage :
  /// appelée quand l'écran « Disponible » s'affiche. Sans effet si une course hélée est
  /// déjà suivie ; file illisible : « Disponible » reste proposé.
  Future<void> attach() async {
    if (state.phase != HailedPhase.idle) return;
    final String? key;
    try {
      key = await _gateway.pendingCreateKey();
    } on Object {
      return;
    }
    if (!ref.mounted || state.phase != HailedPhase.idle || key == null) return;
    state = const HailedState(phase: HailedPhase.queued, offline: true);
    _watchCreate(key);
  }

  void _onCreateOutcome(HailedResult result) {
    // Seule une création restée en file attend un résultat tardif.
    if (state.phase != HailedPhase.queued) return;
    _applyCreate(result);
  }

  /// Retour à « Disponible » après un échec ou un refus (aucune course n'a été
  /// confirmée), ou après la fin de la course (« Je suis disponible »).
  void leave() {
    _generation++;
    _stopCreateWatch();
    _stopDropoffWatch();
    state = const HailedState();
  }

  /// « Ajouter la destination » : lit les repères et les propose. La destination est
  /// facultative et sans effet sur le prix.
  Future<void> openDropoff() async {
    if (!_canEditDropoff) return;
    final int generation = _generation;
    state = state.copyWith(
      dropoffStep: DropoffStep.loading,
      landmarks: const <Landmark>[],
      clearDropoffFailure: true,
    );
    try {
      final List<Landmark> landmarks = await _gateway.landmarks();
      if (!_current(generation) || state.dropoffStep != DropoffStep.loading) return;
      state = state.copyWith(dropoffStep: DropoffStep.choosing, landmarks: landmarks);
    } on NetworkUnavailable {
      if (!_current(generation) || state.dropoffStep != DropoffStep.loading) return;
      state = state.copyWith(
        dropoffStep: DropoffStep.loadFailed,
        dropoffFailure: HailedFailure.network,
      );
    } on ApiProblem catch (problem) {
      if (!_current(generation) || state.dropoffStep != DropoffStep.loading) return;
      state = state.copyWith(
        dropoffStep: DropoffStep.loadFailed,
        dropoffFailure: hailedFailureFromProblem(problem),
        dropoffTraceId: problem.traceId,
      );
    } on Object {
      if (!_current(generation) || state.dropoffStep != DropoffStep.loading) return;
      state = state.copyWith(
        dropoffStep: DropoffStep.loadFailed,
        dropoffFailure: HailedFailure.unexpected,
      );
    }
  }

  /// « Plus tard » : referme la liste des repères sans rien envoyer.
  void closeDropoff() {
    if (state.dropoffStep == DropoffStep.loading || state.dropoffStep == DropoffStep.sending) return;
    if (state.dropoffStep == DropoffStep.queued) return;
    state = state.copyWith(
      dropoffStep: DropoffStep.none,
      landmarks: const <Landmark>[],
      clearDropoffFailure: true,
    );
  }

  /// Vrai si la fin de course est lancée et que le cœur n'a pas (encore) refusé : la
  /// destination ne peut plus être saisie, la course est en train de se terminer.
  bool get _finishInFlight =>
      state.finishing && ref.read(rideControllerProvider).phase != RidePhase.refused;

  /// Vrai si la destination peut être saisie : course confirmée `EN_COURSE`, fin de
  /// course pas lancée (ou refusée par le cœur), aucune saisie déjà en cours ni en file.
  bool get _canEditDropoff {
    final DriverRide? ride = state.ride;
    return state.phase == HailedPhase.active &&
        ride != null &&
        ride.status == RideStatus.inProgress &&
        !_finishInFlight &&
        (state.dropoffStep == DropoffStep.none ||
            state.dropoffStep == DropoffStep.refused ||
            state.dropoffStep == DropoffStep.loadFailed ||
            state.dropoffStep == DropoffStep.choosing);
  }

  /// Le chauffeur touche un repère : la destination part par la file locale
  /// (`setRideDropoff`). Le prix ne change pas.
  Future<void> chooseDropoff(Landmark landmark) async {
    final DriverRide? ride = state.ride;
    if (state.dropoffStep != DropoffStep.choosing || ride == null || !_canEditDropoff) return;
    final int generation = _generation;
    state = state.copyWith(
      dropoffStep: DropoffStep.sending,
      chosen: landmark,
      clearDropoffFailure: true,
    );
    final HailedResult result;
    try {
      result = await _gateway.setDropoff(
        ride.id,
        landmark,
        occurredAt: ref.read(hailedClockProvider)(),
      );
    } on Object {
      if (!_current(generation)) return;
      state = state.copyWith(
        dropoffStep: DropoffStep.refused,
        clearChosen: true,
        dropoffFailure: HailedFailure.unexpected,
      );
      return;
    }
    if (!_current(generation)) return;
    _applyDropoff(result);
  }

  void _applyDropoff(HailedResult result) {
    switch (result) {
      case HailedDone(:final DriverRide ride):
        _stopDropoffWatch();
        state = state.copyWith(
          dropoffStep: DropoffStep.none,
          ride: _newer(state.ride, ride),
          offline: false,
          landmarks: const <Landmark>[],
          clearChosen: true,
          clearDropoffFailure: true,
        );
      case HailedQueued(:final String? idempotencyKey):
        state = state.copyWith(
          dropoffStep: DropoffStep.queued,
          offline: true,
          landmarks: const <Landmark>[],
          clearDropoffFailure: true,
        );
        _watchDropoff(idempotencyKey);
      case HailedUnknown():
        _stopDropoffWatch();
        state = state.copyWith(
          dropoffStep: DropoffStep.refused,
          clearChosen: true,
          dropoffFailure: HailedFailure.unexpected,
        );
      case HailedRefused(:final HailedFailure failure, :final String? traceId):
        _stopDropoffWatch();
        state = state.copyWith(
          dropoffStep: DropoffStep.refused,
          clearChosen: true,
          dropoffFailure: failure,
          dropoffTraceId: traceId,
        );
    }
  }

  /// La course rendue la plus récente (`revision`, jeton d'ordre du contrat) ; sans
  /// comparaison possible, celle que le cœur vient de rendre.
  DriverRide _newer(DriverRide? known, DriverRide incoming) {
    final int? knownRevision = known?.revision;
    final int? incomingRevision = incoming.revision;
    if (known == null ||
        known.id != incoming.id ||
        knownRevision == null ||
        incomingRevision == null) {
      return incoming;
    }
    return incomingRevision >= knownRevision ? incoming : known;
  }

  void _onDropoffOutcome(HailedResult result) {
    // Seule une destination restée en file attend un résultat tardif.
    if (state.dropoffStep != DropoffStep.queued) return;
    _applyDropoff(result);
  }

  /// « Terminer la course » : la fin de course suit le parcours de la course
  /// (`RideController.complete`, file locale, `Idempotency-Key`), puis l'écran
  /// « Course terminée ». Le cœur refuse de terminer sans destination (`422
  /// DROPOFF_REQUIRED`) : ce refus est rendu tel quel, la destination peut alors être
  /// ajoutée puis la fin de course refaite.
  Future<void> finish() async {
    final DriverRide? ride = state.ride;
    if (state.phase != HailedPhase.active || ride == null || ride.status != RideStatus.inProgress) {
      return;
    }
    if (state.dropoffStep == DropoffStep.sending) return;
    final RideController rides = ref.read(rideControllerProvider.notifier);
    // Une fin de course déjà lancée n'est refaite qu'après un refus du cœur.
    if (_finishInFlight) return;
    // La liste des repères se referme ; une destination restée en file reste suivie.
    final bool listOpen = state.dropoffStep != DropoffStep.queued;
    state = state.copyWith(
      finishing: true,
      dropoffStep: listOpen ? DropoffStep.none : null,
      landmarks: const <Landmark>[],
    );
    rides.begin(ride);
    await rides.complete();
  }

  void _watchCreate(String? idempotencyKey) {
    _stopCreateWatch();
    if (idempotencyKey == null) return;
    _createKey = idempotencyKey;
    _createWatch = _gateway.queuedOutcomes(idempotencyKey).listen(_onCreateOutcome);
    _listenNetwork();
  }

  void _stopCreateWatch() {
    unawaited(_createWatch?.cancel());
    _createWatch = null;
    _createKey = null;
    _releaseNetwork();
  }

  void _watchDropoff(String? idempotencyKey) {
    _stopDropoffWatch();
    if (idempotencyKey == null) return;
    _dropoffKey = idempotencyKey;
    _dropoffWatch = _gateway.queuedOutcomes(idempotencyKey).listen(_onDropoffOutcome);
    _listenNetwork();
  }

  void _stopDropoffWatch() {
    unawaited(_dropoffWatch?.cancel());
    _dropoffWatch = null;
    _dropoffKey = null;
    _releaseNetwork();
  }

  void _listenNetwork() {
    if (_networkWatch != null) return;
    try {
      _networkWatch = ref
          .read(networkStatusProvider)
          .onlineChanges
          .listen(
            _onOnlineChanged,
            // Source de réseau en panne : on ne s'y fie plus.
            onError: (Object _) {
              unawaited(_networkWatch?.cancel());
              _networkWatch = null;
            },
          );
    } on Object {
      _networkWatch = null;
    }
  }

  /// Le retour du réseau n'est plus suivi quand plus aucune action n'attend en file.
  void _releaseNetwork() {
    if (_createKey != null || _dropoffKey != null) return;
    unawaited(_networkWatch?.cancel());
    _networkWatch = null;
  }

  void _onOnlineChanged(bool online) {
    if (online && ref.mounted) unawaited(checkQueue());
  }

  /// Relit la file du téléphone (retour du réseau) : une création ou une destination
  /// suivie qui a quitté la file **sans résultat** (purge par âge de `OutboxProcessor`,
  /// plus de 72 heures) ne sera jamais envoyée et aucun résultat ne viendra. L'attente
  /// se termine alors par un état explicite, sans rien affirmer sur le serveur ; un
  /// résultat arrivé ensuite n'est plus appliqué. File illisible : l'attente est gardée.
  Future<void> checkQueue() async {
    final int generation = _generation;
    final String? createKey = state.phase == HailedPhase.queued ? _createKey : null;
    if (createKey != null && await _createLeftQueue(createKey)) {
      // Un résultat tout juste publié arrive dans le tour d'événements qui suit la
      // sortie de la file : on le laisse passer avant de conclure à une disparition.
      await Future<void>.delayed(Duration.zero);
      if (_current(generation) && _createKey == createKey && state.phase == HailedPhase.queued) {
        _stopCreateWatch();
        state = HailedState(phase: HailedPhase.notSent, startedAt: state.startedAt);
      }
    }
    final String? dropoffKey = state.dropoffStep == DropoffStep.queued ? _dropoffKey : null;
    final String? rideId = state.ride?.id;
    if (dropoffKey != null && rideId != null && await _dropoffLeftQueue(rideId, dropoffKey)) {
      await Future<void>.delayed(Duration.zero);
      if (_current(generation) &&
          _dropoffKey == dropoffKey &&
          state.dropoffStep == DropoffStep.queued) {
        _stopDropoffWatch();
        // La course continue : la destination peut être ajoutée de nouveau.
        state = state.copyWith(
          dropoffStep: DropoffStep.refused,
          offline: false,
          clearChosen: true,
          dropoffFailure: HailedFailure.dropoffNotSent,
        );
      }
    }
  }

  /// Vrai si la création [key] n'est plus dans la file. File illisible : faux.
  Future<bool> _createLeftQueue(String key) async {
    try {
      return await _gateway.pendingCreateKey() != key;
    } on Object {
      return false;
    }
  }

  /// Vrai si la destination [key] de la course [rideId] n'est plus dans la file.
  /// File illisible : faux.
  Future<bool> _dropoffLeftQueue(String rideId, String key) async {
    try {
      return await _gateway.pendingDropoffKey(rideId) != key;
    } on Object {
      return false;
    }
  }
}

/// État de la course hélée.
final NotifierProvider<HailedController, HailedState> hailedControllerProvider =
    NotifierProvider<HailedController, HailedState>(HailedController.new);
