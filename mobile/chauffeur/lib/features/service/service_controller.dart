import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../offer/offer_controller.dart' show offerResumeRideIdProvider;
import '../queue/queue_gateway.dart' show queueGatewayProvider;
import '../report/lost_report.dart';
import 'close_controller.dart';
import 'close_gateway.dart';
import 'close_state.dart';
import 'closed_recap.dart' show closedRecapProvider;
import 'service_state.dart';
import 'service_to_settle_store.dart';
import 'shift_gateway.dart';
import 'shift_models.dart';

/// Service fermé ailleurs dont la fin de session reste à faire : son identifiant, et le service lu quand
/// il l'a été (véhicule et relevé de début du récapitulatif ; absent après un redémarrage).
class _ToSettle {
  const _ToSettle(this.id, [this.shift]);

  final String id;
  final Shift? shift;
}

/// Parcours d'ouverture du service : accueil « Hors service », contrôle avant
/// service, kilométrage, envoi au cœur, puis « Disponible ».
///
/// Règles :
/// - le téléphone ne coche jamais un point à la place du chauffeur, et le
///   passage au kilométrage est refusé tant que chaque point n'est pas touché
///   (ADR 0060, point 1) ;
/// - un relevé supérieur de plus de 300 km au dernier relevé déclenche un
///   avertissement, jamais un refus (ADR 0060, point 2) ;
/// - « Disponible » n'apparaît que sur la réponse du cœur ; sans réponse,
///   l'ouverture est seulement enregistrée sur le téléphone (ADR 0014, point 4).
class ServiceController extends Notifier<ServiceState> {
  /// Relevé confirmé par « C'est bien ça » : l'avertissement n'est pas reposé.
  bool _highReadingConfirmed = false;

  /// Suit le résultat de l'ouverture restée en file, et d'elle seule.
  StreamSubscription<OpenShiftResult>? _queuedWatch;

  /// Clé de l'ouverture suivie : sert à voir si elle a quitté la file sans résultat.
  String? _queuedKey;

  /// Relecture du dernier relevé lancée à l'entrée de la saisie. La validation
  /// l'attend : aucun avertissement n'est calculé sur une valeur en cours de relecture.
  Future<void>? _readingRefresh;

  /// Vrai pendant le chargement du démarrage, tant que le résultat d'une ouverture
  /// vue en file est suivi : il est alors accepté même hors de la phase d'attente.
  bool _loadWatching = false;

  /// Un résultat de l'ouverture suivie est arrivé pendant le chargement.
  bool _outcomeDuringLoad = false;

  /// Avancé à chaque (re)construction : une lecture lancée sous une session précédente
  /// (déconnexion, autre compte) n'applique jamais sa réponse, ni son échec, à la suivante,
  /// même quand `ref.mounted` est redevenu vrai.
  int _generation = 0;

  /// Rang du dernier chargement lancé : seul le dernier remet [_loadWatching] à faux. Un
  /// chargement dépassé par un autre (« Actualiser », relecture au retour du réseau) ne
  /// coupe pas le suivi du résultat que le chargement en cours attend.
  int _loadSeq = 0;

  /// Suit le retour du réseau tant que le service n'a pas pu être lu au démarrage
  /// (accueil sans service lu). `null` hors de ce cas.
  StreamSubscription<bool>? _networkWatch;

  /// Un retour du réseau est arrivé, abonnement ouvert, pendant une lecture en cours.
  /// Consommé à la fin de cette lecture (une seule relecture par signal) ; remis à zéro
  /// à chaque reconstruction, donc jamais appliqué après la fin de session.
  bool _onlineDuringLoad = false;

  /// Le réseau est revenu pendant l'ouverture du service (contrôle du véhicule, kilométrage,
  /// envoi, refus) alors que le service n'avait pas pu être lu. La relecture n'a pas lieu à ce
  /// moment : elle remplacerait l'écran que le chauffeur est en train de remplir. Elle est faite
  /// au retour à l'accueil ([cancelOpening]), une seule fois par signal. Remis à zéro à chaque
  /// reconstruction, à chaque nouvelle ouverture, à chaque lecture et dès que le relevé est relu
  /// (la lecture faite à l'entrée du kilométrage a déjà tenu compte du signal).
  bool _onlineInFlow = false;

  /// Une relecture de [recheckOpenShift] est en cours : un second refus reçu pendant elle n'en
  /// lance pas une autre. Remis à zéro à chaque reconstruction (fin de session).
  bool _rechecking = false;

  /// Terme du dernier `Retry-After` reçu à une lecture du service, et délai alors demandé.
  /// Jusqu'à ce terme, aucune lecture du service ne part ([_readBlocked]). Remis à zéro à
  /// chaque reconstruction (fin de session).
  DateTime? _readNotBefore;
  Duration _readWait = Duration.zero;

  /// Service dont le cœur a dit qu'il n'est plus ouvert (fermé ailleurs) et dont la fin de session
  /// reste à faire : « service à solder ». Gardé en mémoire tant qu'une course est à l'écran ou qu'une
  /// action attend dans la file ; l'essai est relancé par les événements qui lèvent l'obstacle (course
  /// close, file vidée), jamais par un délai. Effacé à la fin de session, à l'ouverture d'un autre
  /// service et dès que l'accueil ne montre plus ce service. L'identifiant est aussi gardé sur le
  /// téléphone ([ServiceToSettleStore]) pour qu'un redémarrage de l'app reprenne le solde ([_restoreSettle]).
  _ToSettle? _toSettle;

  /// Essai de [_trySettle] en cours ; un événement reçu pendant lui en commande un autre à son retour.
  Future<SettleOutcome>? _settleInFlight;
  bool _settleAgain = false;

  StreamSubscription<List<OutboxPendingAction>>? _settleQueueWatch;

  /// Identifiant du service à solder, `null` s'il n'y en a pas : sert à écarter la réponse tardive
  /// d'un service qui n'est plus celui de l'écran.
  String? get shiftToSettleId => _toSettle?.id;

  bool _current(int generation) => ref.mounted && generation == _generation;

  @override
  ServiceState build() {
    // Service fermé, ailleurs compris, ou remplacé : l'avis d'un signalement resté sans
    // suite est effacé (L1-SAF-02, proposition 66). L'état initial (lecture en cours) est
    // écarté : rien n'est modifié pendant la construction.
    listenSelf((ServiceState? previous, ServiceState next) {
      final String? shiftId = previous?.shift?.id;
      if (previous == null || shiftId == null || next.phase == ServicePhase.loading) return;
      if (next.shift?.id != shiftId || (next.shiftClosed && !previous.shiftClosed)) {
        ref.read(lostReportProvider.notifier).clear();
      }
    });
    _generation++;
    _onlineDuringLoad = false;
    _onlineInFlow = false;
    _rechecking = false;
    _readNotBefore = null;
    _settleInFlight = null;
    _clearSettle();
    // Rien du chauffeur d'avant ne survit à la reconstruction : ni son relevé confirmé,
    // ni la relecture du relevé qu'il avait lancée, ni le suivi de son ouverture en file.
    _highReadingConfirmed = false;
    _readingRefresh = null;
    ref.watch(shiftGatewayProvider);
    ref.onDispose(() {
      // `invalidate` (fin de session) exécute ce rappel tout de suite mais ne passe
      // `ref.mounted` à faux qu'à la destruction réelle, et `build` ne tourne qu'à la
      // relecture suivante : la génération avance donc ici, pour qu'une réponse arrivée
      // entre l'invalidation et la reconstruction soit déjà tenue pour tardive.
      _generation++;
      unawaited(_queuedWatch?.cancel());
      _queuedWatch = null;
      _queuedKey = null;
      _stopNetworkWatch();
      _clearSettle();
    });
    // Lue à part : un stockage lent ou illisible ne retarde jamais la lecture du service.
    unawaited(_restoreSettle());
    unawaited(_load());
    return const ServiceState();
  }

  ShiftGateway get _gateway => ref.read(shiftGatewayProvider);

  /// Le cœur a-t-il demandé d'attendre avant de relire le service ? Le délai restant ne
  /// dépasse jamais le délai demandé (horloge reculée).
  bool get _readBlocked {
    final DateTime? until = _readNotBefore;
    if (until == null) return false;
    final Duration left = until.difference(ref.read(serviceClockProvider)());
    if (left > Duration.zero && left <= _readWait) return true;
    _readNotBefore = null;
    return false;
  }

  /// Note le `Retry-After` d'une lecture du service refusée (positif seulement : nul, négatif
  /// ou absent, il ne change rien).
  void _noteReadProblem(ApiProblem problem) {
    final Duration? wait = problem.retryAfter;
    if (wait == null || wait <= Duration.zero) return;
    _readWait = wait;
    _readNotBefore = ref.read(serviceClockProvider)().add(wait);
  }

  /// Lit le service ouvert, le véhicule et le dernier relevé.
  Future<void> _load() async {
    final int generation = _generation;
    final int seq = ++_loadSeq;
    // Cette lecture tient compte d'un retour du réseau arrivé pendant l'ouverture.
    _onlineInFlow = false;
    _outcomeDuringLoad = false;
    _loadWatching = false;
    try {
      await _loadBody();
    } finally {
      // Un chargement dépassé (un autre l'a suivi, ou la session a changé) ne touche
      // ni au suivi ni au retour du réseau de celui qui l'a remplacé.
      if (seq == _loadSeq) {
        _loadWatching = false;
        if (_current(generation)) {
          _syncNetworkWatch();
          // Le réseau est revenu pendant cette lecture, qui a échoué faute de réseau :
          // une relecture, une seule (le signal est consommé, jamais de boucle).
          final bool networkBack = _onlineDuringLoad;
          _onlineDuringLoad = false;
          if (networkBack && _serviceUnread) unawaited(reload());
          // Un service fermé ailleurs attendait cette lecture (« Actualiser », retour du réseau).
          if (_toSettle != null) _retrySettle();
        }
      }
    }
  }

  bool get _serviceUnread => state.phase == ServicePhase.offDuty && state.contextUnavailable;

  /// Le retour du réseau n'est suivi que tant que l'accueil n'a pas de service lu :
  /// l'abonnement naît à la fin du chargement qui l'a laissé tel, et s'éteint dès qu'un
  /// chargement aboutit autrement ou que le contrôleur est détruit (fin de session).
  void _syncNetworkWatch() {
    // Le signal est aussi gardé quand une ouverture attend en file sans service lu : si le cœur la
    // refuse au renvoi, « Retour » relit le service au lieu de laisser « Impossible de lire ».
    if (!_serviceUnread && !(state.phase == ServicePhase.queued && state.contextUnavailable)) {
      _stopNetworkWatch();
      return;
    }
    if (_networkWatch != null) return;
    final int generation = _generation;
    try {
      _networkWatch = ref
          .read(networkStatusProvider)
          .onlineChanges
          .listen(
            (bool online) => _onOnlineChanged(online, generation),
            // Un état du réseau illisible ne bloque pas le chauffeur : « Actualiser » reste.
            onError: (Object _) => _stopNetworkWatch(),
          );
    } on Object {
      _networkWatch = null;
    }
  }

  void _stopNetworkWatch() {
    unawaited(_networkWatch?.cancel());
    _networkWatch = null;
  }

  /// Retour du réseau : une relecture, seulement depuis l'accueil sans service lu. Une
  /// relecture déjà lancée (« Actualiser ») a posé la phase de chargement : pas de second
  /// chargement en même temps, mais le signal est gardé pour la fin de cette lecture, qui
  /// relira une fois si elle laisse l'accueil sans service lu.
  void _onOnlineChanged(bool online, int generation) {
    if (!online || !_current(generation)) return;
    if (state.phase == ServicePhase.loading) {
      _onlineDuringLoad = true;
      return;
    }
    if (_serviceUnread) {
      unawaited(reload());
      return;
    }
    // Ouverture en cours sans service lu : le signal est gardé pour le retour à l'accueil.
    if (state.contextUnavailable && _inOpeningFlow) _onlineInFlow = true;
  }

  /// Règle commune (ADR 0065) : une lecture RÉUSSIE qui ne trouve aucun service ouvert efface le
  /// service lu plus tôt, que le suivi des positions lit, sauf si une ouverture vient d'être
  /// acceptée pendant cette lecture (phase « Disponible » : ce service-là est le bon).
  bool _clearsShift(ServiceContext read) => read.openShift == null && state.phase != ServicePhase.available;

  /// Le cœur a dit « aucun service ouvert » (refus `NO_OPEN_SHIFT` d'une action, points rejetés
  /// hors de la période du service) alors que le téléphone est sur « Disponible » : le service
  /// a pu être fermé ailleurs (par le gestionnaire, ADR 0021). Relit le service UNE fois, par le
  /// chemin de la lecture du démarrage ([ShiftGateway.loadContext]), et applique le résultat comme
  /// [applyShiftRead]. Sans effet hors de « Disponible », pour un autre service que [shiftId] s'il est
  /// donné, ou pendant une relecture déjà lancée. Une lecture qui échoue n'affirme rien et n'est pas
  /// répétée ; une réponse tardive (fin de session, autre service affiché entre-temps) n'est jamais
  /// appliquée.
  Future<void> recheckOpenShift({String? shiftId}) async {
    final Shift? shown = state.shift;
    if (state.phase != ServicePhase.available || shown == null || state.shiftClosed) return;
    if (shiftId != null && shiftId != shown.id) return;
    if (_rechecking || _readBlocked) return;
    _rechecking = true;
    final int generation = _generation;
    try {
      final ServiceContext context = await _gateway.loadContext();
      if (!_current(generation)) return;
      applyShiftRead(context, shiftIdAtStart: shown.id);
    } on ApiProblem catch (problem) {
      if (_current(generation)) _noteReadProblem(problem);
    } on Object {
      // Lecture impossible : rien n'est affirmé sur le service.
    } finally {
      if (_current(generation)) _rechecking = false;
    }
  }

  /// Applique à « Disponible » une lecture RÉUSSIE du service faite par un autre chemin (relecture
  /// de la course en cours au retour au premier plan ou du réseau, relecture après un refus).
  /// [shiftIdAtStart] est le service affiché AU DÉPART de la lecture : si l'écran en montre un autre
  /// à l'arrivée de la réponse, elle est écartée. Sans service ouvert, le service lu plus tôt est
  /// clos : la mesure des positions s'arrête tout de suite (`shiftClosed`, ADR 0065) et le service
  /// est mis « à solder » ([_trySettle]). Un service ouvert, ou un écran autre que « Disponible »,
  /// ne change rien. La file des actions n'est ni modifiée ici ni vidée, les positions déjà gardées
  /// partent comme avant.
  void applyShiftRead(ServiceContext context, {required String shiftIdAtStart}) {
    final Shift? shown = state.shift;
    if (state.phase != ServicePhase.available || shown == null || shown.id != shiftIdAtStart) return;
    if (context.openShift != null || state.shiftClosed) return;
    state = state.copyWith(context: context, contextUnavailable: false, clearFailure: true);
    markClosedElsewhere(shown);
  }

  /// [shift] est fermé (le cœur l'a dit par une lecture du service ou du récapitulatif) : la mesure des
  /// positions s'arrête, le service est « à solder » et [_trySettle] est lancé. Sans effet si un autre
  /// service est déjà à solder, si l'écran montre un autre service que [shift], ou hors de « Disponible »
  /// et de l'accueil « Hors service ».
  void markClosedElsewhere(Shift shift) {
    if (_toSettle != null) return;
    final Shift? shown = state.shift;
    if (shown != null) {
      if (state.phase != ServicePhase.available || shown.id != shift.id || state.shiftClosed) return;
      _toSettle = _ToSettle(shown.id, shown);
      state = state.copyWith(clearFailure: true, shiftClosed: true);
    } else if (state.phase == ServicePhase.offDuty) {
      _toSettle = _ToSettle(shift.id, shift);
    } else {
      return;
    }
    _rememberSettle(shift.id);
    unawaited(_trySettle());
  }

  /// Le cœur a refusé la fermeture du service [shiftId] (`409 NO_OPEN_SHIFT`) alors que ce téléphone ne
  /// l'a pas lu (fermeture reprise de la file hors réseau après un redémarrage) : le service est fermé et
  /// la fin de session reste à faire. Sur l'accueil « Hors service » sans service lu, il devient « à
  /// solder » comme par [markClosedElsewhere] ; ailleurs seule la trace du téléphone est gardée, pour qu'un
  /// redémarrage ne laisse pas la session ouverte.
  void markShiftToSettle(String shiftId) {
    if (_toSettle != null) return;
    _rememberSettle(shiftId);
    if (state.shift != null || state.phase != ServicePhase.offDuty) return;
    _toSettle = _ToSettle(shiftId);
    unawaited(_trySettle());
  }

  /// Après un redémarrage (à chaque construction) : reprend le service à solder gardé sur le téléphone
  /// pour CE compte. L'essai de solde ([_runSettle]) attend la fin de la lecture du service, puis dit où en
  /// est le solde : récapitulatif puis fin de session, ou abandon si le service n'est pas fermé. Une trace
  /// illisible ou d'un autre compte n'est jamais appliquée.
  Future<void> _restoreSettle() async {
    final int generation = _generation;
    String? shiftId;
    try {
      shiftId = await ref.read(serviceToSettleStoreProvider).read();
    } on Object {
      // Trace illisible : rien n'est repris, l'accueil n'est ni bloqué ni changé.
      return;
    }
    if (shiftId == null || !_current(generation) || _toSettle != null) return;
    _toSettle = _ToSettle(shiftId);
    _retrySettle();
  }

  void _rememberSettle(String shiftId) {
    if (ref.mounted) unawaited(ref.read(serviceToSettleStoreProvider).write(shiftId));
  }

  /// Le service n'est plus à solder (soldé, service pas fermé, autre service ouvert) : plus rien à garder
  /// en mémoire ni sur le téléphone. Seulement quand la réponse concerne encore la session courante.
  void _forgetSettle() {
    _clearSettle();
    if (ref.mounted) unawaited(ref.read(serviceToSettleStoreProvider).clear());
  }

  /// « Prendre mon service » : tant qu'un service fermé ailleurs est à solder, l'ouverture ne démarre
  /// pas (la session serait celle du chauffeur d'avant). L'appui relance l'essai :
  /// - une action attend dans la file : [StartOutcome.showQueue], l'écran existant « En attente d'envoi » ;
  /// - récapitulatif illisible : l'accueil dit « Votre service » (lecture impossible), « Actualiser »
  ///   relance l'essai ; si l'accueil le disait déjà, l'appui relit le service ;
  /// - sinon le résultat est à l'écran (récapitulatif, fin de session).
  Future<StartOutcome> requestStart() async {
    if (_toSettle == null) {
      startOpening();
      return StartOutcome.handled;
    }
    if (state.phase != ServicePhase.offDuty) return StartOutcome.handled;
    if (state.contextUnavailable) {
      unawaited(reload());
      return StartOutcome.handled;
    }
    final SettleOutcome outcome = await _trySettle();
    return outcome == SettleOutcome.waitingQueue ? StartOutcome.showQueue : StartOutcome.handled;
  }

  /// Solde le service fermé ailleurs : « Hors service » puis récapitulatif et fin de session (ADR 0010),
  /// dans cet ordre et seulement quand rien ne reste à faire :
  /// - une course ou son paiement est à l'écran : l'écran « Disponible » reste (la course et
  ///   « Encaisser en espèces » restent atteignables), la mesure est déjà arrêtée ;
  /// - une fermeture est en cours (saisie du kilométrage de fin comprise) : elle a son chemin ;
  /// - une action attend dans la file : elle part d'abord, la fin de session la supprimerait
  ///   (ADR 0014, point 4) ;
  /// - le récapitulatif est illisible : le service reste à solder, l'accueil le dit.
  /// Dans ces cas l'essai est relancé par l'événement qui lève l'obstacle ([retrySettle], file vidée,
  /// « Actualiser », retour du réseau). Seule une lecture qui dit le service pas fermé l'abandonne.
  Future<SettleOutcome> _trySettle() {
    final Future<SettleOutcome>? running = _settleInFlight;
    if (running != null) {
      _settleAgain = true;
      return running;
    }
    final Future<SettleOutcome> run = _runSettle();
    _settleInFlight = run;
    unawaited(
      run.whenComplete(() {
        if (identical(_settleInFlight, run)) _settleInFlight = null;
      }),
    );
    return run;
  }

  Future<SettleOutcome> _runSettle() async {
    final _ToSettle? shift = _toSettle;
    if (shift == null) return SettleOutcome.done;
    // La trace est arrivée (ou le service appris fermé) pendant une ouverture : jamais effacée pour cela.
    // - avant tout envoi (contrôle, kilométrage, refus, ouverture expirée) : le parcours est abandonné par
    //   le chemin de « Retour » et le solde reprend à l'accueil ;
    // - ouverture partie (envoi, en file, incertaine) : le service reste à solder, la trace reste ; seule la
    //   réponse du cœur tranche ([_apply] : service ouvert accepté = trace effacée ; refus ou fin de lecture
    //   = nouvel essai).
    switch (state.phase) {
      case ServicePhase.checklist ||
          ServicePhase.odometer ||
          ServicePhase.odometerWarning ||
          ServicePhase.refused ||
          ServicePhase.expired:
        cancelOpening();
      case ServicePhase.sending || ServicePhase.queued || ServicePhase.uncertain:
        return SettleOutcome.waitingClose;
      default:
    }
    final bool stillShown = state.shift?.id == shift.id && state.shiftClosed;
    final bool alreadyOff = state.shift == null && state.phase == ServicePhase.offDuty;
    // Relecture du service en cours, ou échouée (« Actualiser » relit) : le service reste à solder et
    // la lecture réussie relance l'essai à sa fin ([_load]).
    if (state.phase == ServicePhase.loading || state.phase == ServicePhase.loadFailed) {
      return SettleOutcome.waitingClose;
    }
    if (!stillShown && !alreadyOff) {
      _forgetSettle();
      return SettleOutcome.done;
    }
    if (driverRideOnScreen(ref)) {
      _watchSettle();
      return SettleOutcome.waitingRide;
    }
    if (stillShown) {
      // Un service lu ouvert est rendu sans la configuration du téléphone : sans le véhicule du
      // service, l'accueil dirait « Aucun véhicule » et « Prendre mon service », inactif,
      // n'ouvrirait plus l'écran « En attente d'envoi ».
      final VehicleInfo? vehicle = state.shift?.vehicle ?? shift.shift?.vehicle;
      state = state.copyWith(
        phase: ServicePhase.offDuty,
        clearShift: true,
        context: state.context.tablet.vehicle == null && vehicle != null
            ? ServiceContext(tablet: TabletInfo(vehicle: vehicle))
            : null,
      );
    }
    final int generation = _generation;
    SettleOutcome outcome;
    try {
      outcome = await ref.read(closeControllerProvider.notifier).settleClosedElsewhere(shift.id, shift: shift.shift);
    } on Object {
      outcome = SettleOutcome.unreadable;
    }
    if (!_current(generation) || _toSettle?.id != shift.id) return outcome;
    final bool again = _settleAgain;
    _settleAgain = false;
    switch (outcome) {
      case SettleOutcome.done:
        _clearSettle();
        // Récapitulatif montré : la fin de session efface la trace (`ServiceScopeListener`) ; tant qu'elle
        // n'a pas abouti, la trace reste. Sans récapitulatif (service pas fermé), elle est effacée ici.
        if (ref.read(closedRecapProvider) == null) unawaited(ref.read(serviceToSettleStoreProvider).clear());
      case SettleOutcome.unreadable:
        // Rien n'est affirmé : « Votre service » (lecture impossible) avec « Actualiser » et le retour du
        // réseau, qui relancent l'essai ; le service reste à solder.
        if (state.phase == ServicePhase.offDuty && state.shift == null) {
          state = state.copyWith(contextUnavailable: true);
          _syncNetworkWatch();
        }
      case SettleOutcome.waitingRide || SettleOutcome.waitingQueue || SettleOutcome.waitingClose:
        // L'essai qui s'achève n'est plus « en cours » : l'événement reçu pendant lui en lance un autre.
        _settleInFlight = null;
        if (again) unawaited(_trySettle());
        _watchSettle();
    }
    return outcome;
  }

  /// La course, son paiement, son écran de refus ou la fermeture vient d'apparaître ou de quitter l'écran :
  /// appelé par `OfferController`, `HailedController` et `CloseController` (le sens contraire créerait une
  /// dépendance circulaire entre les fournisseurs). Relance l'essai du service à solder, s'il y en a un,
  /// hors de la notification en cours.
  void retrySettle() {
    if (_toSettle != null) _retrySettle();
  }

  void _retrySettle() => scheduleMicrotask(() => unawaited(_trySettle()));

  /// Relance [_trySettle] quand la file se vide (à la fermeture de ce service près, qui n'empêche pas la
  /// fin). Abonnement ouvert une seule fois par service à solder, fermé par [_clearSettle] ; la course
  /// qui quitte l'écran relance l'essai par [retrySettle].
  void _watchSettle() {
    final _ToSettle? shift = _toSettle;
    if (shift == null || _settleQueueWatch != null) return;
    try {
      final String ownClose = closeShiftPath(shift.id);
      _settleQueueWatch = ref.read(queueGatewayProvider).watchPending().listen((List<OutboxPendingAction> pending) {
        if (pending.every((OutboxPendingAction action) => action.path == ownClose)) _retrySettle();
      }, onError: (Object _) {});
    } on Object {
      // File illisible : seuls les événements de la course relancent l'essai.
    }
  }

  void _clearSettle() {
    _toSettle = null;
    _settleAgain = false;
    unawaited(_settleQueueWatch?.cancel());
    _settleQueueWatch = null;
  }

  /// Le chauffeur est dans le parcours d'ouverture : contrôle, kilométrage, envoi, refus, ou
  /// ouverture en attente (qui peut encore être refusée au renvoi).
  bool get _inOpeningFlow => switch (state.phase) {
    ServicePhase.queued ||
    ServicePhase.checklist ||
    ServicePhase.odometer ||
    ServicePhase.odometerWarning ||
    ServicePhase.sending ||
    ServicePhase.refused => true,
    _ => false,
  };

  /// La file est lue AVANT le cœur et le résultat de son ouverture suivi dès cet
  /// instant : une ouverture acceptée pendant les lectures réseau est alors
  /// captée, au lieu d'être perdue (la clé quitte la file alors que le cœur lu
  /// plus tôt répondait « pas de service »).
  Future<void> _loadBody() async {
    final int generation = _generation;
    String? initialKey;
    String? queuedCloseShiftId;
    try {
      // L'heure d'ouverture s'affiche en heure de Dakar (ADR 0015).
      await DakarTime.ensureInitialized();
      initialKey = await _pendingOpeningKey();
      // Une fermeture en file est repérée AVANT la lecture du service : si son renvoi
      // aboutit pendant les lectures, `getCurrentShift` ne rend plus aucun service
      // et seul ce repérage permet de retrouver le récapitulatif.
      queuedCloseShiftId = await _pendingCloseShiftId();
      if (!_current(generation)) return;
      if (initialKey != null) {
        _loadWatching = true;
        _watchQueued(initialKey);
      }
      final ServiceContext context = await _gateway.loadContext();
      if (!_current(generation)) return;
      if (_outcomeDuringLoad) {
        _keepContext(context);
        return;
      }
      final Shift? open = context.openShift;
      if (open != null) {
        _stopQueuedWatch();
        // Course en cours retrouvée (`Shift.currentRideId`, L1-RID-04) : publiée AVANT
        // l'affichage de Disponible, dont l'hôte la reprend avant de lire une proposition.
        ref.read(offerResumeRideIdProvider.notifier).set(open.currentRideId);
        state = state.copyWith(
          context: context,
          contextUnavailable: false,
          clearFailure: true,
          shift: open,
          phase: ServicePhase.available,
        );
        return;
      }
      // Pas de service ouvert : une ouverture enregistrée avant un redémarrage
      // peut encore attendre dans la file du téléphone.
      final String? pendingKey = await _pendingOpeningKey();
      if (!_current(generation)) return;
      if (_outcomeDuringLoad) {
        _keepContext(context);
        return;
      }
      if (pendingKey == null && initialKey != null) {
        // L'ouverture a quitté la file pendant les lectures sans qu'aucun résultat
        // n'ait été vu : même logique que « Actualiser » en attente.
        await _settleLeftQueue(context);
        return;
      }
      // Le cœur ne rend aucun service ouvert : celui lu plus tôt (clos depuis, par le
      // gestionnaire par exemple) n'est plus le service courant. Il ne reste pas dans l'état,
      // que lit le suivi des positions : rien n'est plus mesuré (ADR 0065, décision 1).
      state = state.copyWith(
        context: context,
        contextUnavailable: false,
        clearFailure: true,
        clearShift: true,
        phase: pendingKey != null ? ServicePhase.queued : ServicePhase.offDuty,
      );
      if (pendingKey == null) {
        _stopQueuedWatch();
        final String? closeShiftId = queuedCloseShiftId;
        if (closeShiftId != null) {
          // Pas de service ouvert alors qu'une fermeture attendait : le cœur l'a peut-être
          // déjà acceptée. Le récapitulatif du service tranche (voir le contrôleur).
          unawaited(ref.read(closeControllerProvider.notifier).settleQueuedAtStart(closeShiftId));
        }
      } else if (pendingKey != _queuedKey) {
        _watchQueued(pendingKey);
      }
    } on NetworkUnavailable {
      if (!_current(generation) || _outcomeDuringLoad) return;
      // Sans réseau, le chauffeur peut préparer l'ouverture : elle sera mise en
      // file (véhicule et dernier relevé inconnus, aucun avertissement possible).
      // Sauf si une ouverture attend déjà : aucune seconde demande n'est proposée.
      // Une ouverture vue en file au début puis disparue reste en attente : sans
      // réseau, rien n'est tranché.
      final String? pendingKey = await _pendingOpeningKey() ?? initialKey;
      if (!_current(generation) || _outcomeDuringLoad) return;
      final String? closeShiftId = queuedCloseShiftId;
      if (closeShiftId != null) {
        // Une fermeture attend dans la file alors que le service ne peut pas être
        // relu : aucune ouverture n'est proposée, l'attente de la fermeture est
        // affichée et son résultat tardif suivi.
        await ref.read(closeControllerProvider.notifier).resumeQueuedAtStart(closeShiftId);
        if (!_current(generation) || _outcomeDuringLoad) return;
      }
      state = state.copyWith(
        phase: pendingKey != null ? ServicePhase.queued : ServicePhase.offDuty,
        contextUnavailable: true,
        clearFailure: true,
      );
      if (pendingKey == null) {
        _stopQueuedWatch();
      } else if (pendingKey != _queuedKey) {
        _watchQueued(pendingKey);
      }
    } on ApiProblem catch (problem) {
      if (!_current(generation)) return;
      // Le délai vaut même si le résultat de l'ouverture est arrivé entre-temps.
      _noteReadProblem(problem);
      if (_outcomeDuringLoad) return;
      _stopQueuedWatch();
      state = state.copyWith(
        phase: ServicePhase.loadFailed,
        failure: failureFromProblem(problem),
        traceId: problem.traceId,
      );
    } on Object {
      if (!_current(generation) || _outcomeDuringLoad) return;
      _stopQueuedWatch();
      state = state.copyWith(phase: ServicePhase.loadFailed, failure: ServiceFailure.unexpected);
    }
  }

  /// Un résultat de l'ouverture suivie est arrivé pendant le chargement et a déjà
  /// été appliqué : on garde seulement le contexte lu.
  void _keepContext(ServiceContext context) {
    state = state.copyWith(context: context, contextUnavailable: false, clearShift: _clearsShift(context));
  }

  /// L'ouverture suivie a quitté la file sans résultat vu. Une relecture du
  /// service tranche : ouvert, « Disponible » ; pas ouvert, « non envoyée »
  /// (aucun résultat ne viendra) ; lecture impossible, l'attente reste affichée.
  Future<void> _settleLeftQueue(ServiceContext first) async {
    final int generation = _generation;
    ServiceContext? again;
    try {
      again = await _gateway.loadContext();
    } on ApiProblem catch (problem) {
      // `again` reste vide, l'attente est conservée.
      if (_current(generation)) _noteReadProblem(problem);
    } on Object {
      // Relecture impossible : `again` reste vide, l'attente est conservée.
    }
    if (!_current(generation) || _outcomeDuringLoad) return;
    if (again == null) {
      // La première lecture a réussi sans service ouvert : il est effacé même si la seconde échoue.
      state = state.copyWith(
        phase: ServicePhase.queued,
        context: first,
        contextUnavailable: false,
        clearFailure: true,
        clearShift: true,
      );
      return;
    }
    _stopQueuedWatch();
    final Shift? open = again.openShift;
    state = state.copyWith(
      phase: open != null ? ServicePhase.available : ServicePhase.expired,
      shift: open,
      clearShift: open == null,
      context: again,
      contextUnavailable: false,
      clearFailure: true,
    );
  }

  void _stopQueuedWatch() {
    unawaited(_queuedWatch?.cancel());
    _queuedWatch = null;
    _queuedKey = null;
  }

  /// Clé de l'ouverture encore en file pour l'utilisateur courant. Une file
  /// illisible ne bloque pas l'accueil : `null`.
  Future<String?> _pendingOpeningKey() async {
    try {
      return await _gateway.pendingOpeningKey();
    } on Object {
      return null;
    }
  }

  /// Service dont une fermeture est encore en file pour le compte courant. Une file
  /// illisible ne bloque pas l'accueil : `null`.
  Future<String?> _pendingCloseShiftId() async {
    try {
      return await ref.read(closeGatewayProvider).pendingCloseShiftId();
    } on Object {
      return null;
    }
  }

  /// Suit le résultat de l'ouverture restée en file sous [idempotencyKey].
  void _watchQueued(String? idempotencyKey) {
    unawaited(_queuedWatch?.cancel());
    _queuedKey = idempotencyKey;
    _queuedWatch = idempotencyKey == null ? null : _gateway.queuedOutcomes(idempotencyKey).listen(_onQueuedOutcome);
  }

  /// Relit l'état : après un échec de lecture, ou pour savoir si une ouverture
  /// restée en file a abouti. Sans effet pendant un `Retry-After` : l'écran garde
  /// l'état connu, la lecture suivante (geste, retour du réseau) part après le terme.
  Future<void> reload() async {
    if (_readBlocked) return;
    if (state.phase == ServicePhase.queued) {
      await _reloadQueued();
      return;
    }
    state = state.copyWith(phase: ServicePhase.loading, clearFailure: true);
    await _load();
  }

  /// Relit l'état d'une ouverture en attente. La file est lue avant le cœur : une
  /// action déjà partie (donc acceptée) est alors retrouvée par la lecture du
  /// service, et une action disparue sans résultat n'est jamais confondue avec
  /// elle. Sans réponse du cœur, ou avec une file illisible, l'attente reste affichée.
  Future<void> _reloadQueued() async {
    final int generation = _generation;
    // Cette lecture tient compte d'un retour du réseau déjà arrivé.
    _onlineInFlow = false;
    try {
      final String? pending = await _gateway.pendingOpeningKey();
      if (!_current(generation) || state.phase != ServicePhase.queued) return;
      final ServiceContext context = await _gateway.loadContext();
      if (!_current(generation) || state.phase != ServicePhase.queued) return;
      final Shift? open = context.openShift;
      if (open != null) {
        state = state.copyWith(phase: ServicePhase.available, shift: open, context: context);
      } else if (pending == null) {
        // Le cœur n'a pas de service ouvert et l'action n'est plus en file (purgée
        // après 72 h hors réseau) : aucun résultat ne viendra. On n'affirme pas
        // qu'elle sera renvoyée.
        unawaited(_queuedWatch?.cancel());
        _queuedWatch = null;
        _queuedKey = null;
        state = state.copyWith(
          phase: ServicePhase.expired,
          context: context,
          contextUnavailable: false,
          clearFailure: true,
          clearShift: true,
        );
      } else {
        // Ouverture encore en file et aucun service ouvert : le service lu plus tôt est clos.
        state = state.copyWith(context: context, contextUnavailable: false, clearShift: _clearsShift(context));
        // Une autre ouverture attend sous une autre clé : c'est elle qu'on suit.
        if (pending != _queuedKey) _watchQueued(pending);
      }
    } on ApiProblem catch (problem) {
      // L'ouverture reste en attente.
      if (_current(generation)) _noteReadProblem(problem);
    } on Object {
      // Rien de nouveau : l'ouverture reste en attente.
    }
    // Un service à solder attendait cette relecture : ouverture purgée (« expirée », sans autre geste que
    // « Prendre mon service », bloqué), service neuf rendu (l'ancien n'est plus à solder) ou service clos.
    if (_current(generation) && _toSettle != null) _retrySettle();
  }

  /// « Prendre mon service » : ouvre le contrôle avant service, tous points à faire.
  /// Aussi proposé quand l'ouverture enregistrée n'a jamais été envoyée.
  void startOpening() {
    if (state.phase != ServicePhase.offDuty && state.phase != ServicePhase.expired) return;
    // Une fermeture du compte attend en file : le service est ouvert, aucune
    // ouverture n'est acceptée.
    final CloseState close = ref.read(closeControllerProvider);
    if (close.phase == ClosePhase.queued || close.queuedAside) return;
    _highReadingConfirmed = false;
    // Un service fermé ailleurs est encore à solder : l'ouverture n'est pas ouverte sous ce compte
    // (voir [requestStart]).
    if (_toSettle != null) return;
    _onlineInFlow = false;
    state = state.copyWith(
      phase: ServicePhase.checklist,
      checked: const <ChecklistPoint>{},
      odometerDigits: '',
      clearFailure: true,
    );
  }

  /// Retour à l'accueil depuis le contrôle ou la saisie (rien n'est envoyé).
  void cancelOpening() {
    if (state.phase != ServicePhase.checklist &&
        state.phase != ServicePhase.odometer &&
        state.phase != ServicePhase.odometerWarning &&
        state.phase != ServicePhase.refused &&
        state.phase != ServicePhase.expired) {
      return;
    }
    state = state.copyWith(
      phase: ServicePhase.offDuty,
      checked: const <ChecklistPoint>{},
      odometerDigits: '',
      clearFailure: true,
    );
    // Le réseau est revenu pendant l'ouverture et le service n'a pas été relu depuis : il
    // l'est maintenant, avant que l'accueil ne reste sur « Votre service » faute de lecture.
    if (_onlineInFlow && state.contextUnavailable) {
      _onlineInFlow = false;
      unawaited(reload());
    }
  }

  /// Le chauffeur touche un point : il le marque vérifié, ou retire sa marque.
  void togglePoint(ChecklistPoint point) {
    if (state.phase != ServicePhase.checklist) return;
    final Set<ChecklistPoint> next = <ChecklistPoint>{...state.checked};
    if (!next.remove(point)) next.add(point);
    state = state.copyWith(checked: next);
  }

  /// « Tout est en ordre » : sans effet tant que chaque point n'est pas touché.
  void confirmChecklist() {
    if (state.phase != ServicePhase.checklist || !state.allChecked) return;
    state = state.copyWith(phase: ServicePhase.odometer, clearFailure: true);
    _readingRefresh = _refreshReading();
  }

  /// Relit le dernier relevé à l'entrée de la saisie : il a pu changer depuis le
  /// démarrage (correction au back-office). Un échec réseau garde la valeur connue
  /// du démarrage, sans rien afficher ; ne lève jamais. Pas de lecture pendant un
  /// `Retry-After`.
  Future<void> _refreshReading() async {
    if (_readBlocked) return;
    final int generation = _generation;
    // Cette lecture tient compte d'un retour du réseau déjà arrivé : un échec n'en réclame
    // pas une autre, le prochain retour du réseau en gardera une.
    _onlineInFlow = false;
    try {
      final ServiceContext fresh = await _gateway.loadContext();
      if (!_current(generation)) return;
      final Shift? open = fresh.openShift;
      if (open != null) {
        state = state.copyWith(phase: ServicePhase.available, shift: open, context: fresh);
      } else if (_clearsShift(fresh)) {
        // Lecture réussie sans service ouvert, même si le chauffeur a quitté la saisie entre-temps.
        state = state.copyWith(context: fresh, contextUnavailable: false, clearShift: true);
      }
    } on ApiProblem catch (problem) {
      if (_current(generation)) _noteReadProblem(problem);
    } on Object {
      // Rien de nouveau : le relevé connu au démarrage reste affiché.
    }
  }

  /// Ajoute un chiffre au relevé saisi.
  void typeDigit(String digit) {
    if (state.phase != ServicePhase.odometer) return;
    if (digit.length != 1 || !'0123456789'.contains(digit)) return;
    if (state.odometerDigits.length >= odometerMaxDigits) return;
    // Pas de zéros de tête : « 0 » seul reste « 0 », « 07 » devient « 7 ».
    final String next = state.odometerDigits == '0' ? digit : '${state.odometerDigits}$digit';
    state = state.copyWith(odometerDigits: next, clearFailure: true);
    _highReadingConfirmed = false;
  }

  /// Efface le dernier chiffre.
  void eraseDigit() {
    if (state.phase != ServicePhase.odometer || state.odometerDigits.isEmpty) return;
    state = state.copyWith(
      odometerDigits: state.odometerDigits.substring(0, state.odometerDigits.length - 1),
      clearFailure: true,
    );
    _highReadingConfirmed = false;
  }

  /// « Valider le kilométrage » : avertit si l'écart est élevé, sinon envoie.
  Future<void> validateOdometer() async {
    if (state.phase != ServicePhase.odometer) return;
    if (state.odometerKm == null) {
      state = state.copyWith(failure: ServiceFailure.odometerMissing);
      return;
    }
    final int generation = _generation;
    // La relecture du dernier relevé finit avant toute décision d'avertir : elle
    // peut aussi montrer un service déjà ouvert, ou le chauffeur peut avoir quitté
    // la saisie pendant l'attente (ou la session avoir pris fin : rien n'est alors
    // décidé ni envoyé pour le chauffeur suivant).
    final Future<void>? reading = _readingRefresh;
    if (reading != null) {
      await reading;
      if (!_current(generation) || state.phase != ServicePhase.odometer) return;
      if (state.odometerKm == null) {
        // Relevé effacé pendant l'attente.
        state = state.copyWith(failure: ServiceFailure.odometerMissing);
        return;
      }
    }
    if (state.odometerIsHigh && !_highReadingConfirmed) {
      state = state.copyWith(phase: ServicePhase.odometerWarning, clearFailure: true);
      return;
    }
    await _submit();
  }

  /// « Corriger » : retour à la saisie, relevé conservé.
  void correctOdometer() {
    if (state.phase != ServicePhase.odometerWarning) return;
    state = state.copyWith(phase: ServicePhase.odometer, clearFailure: true);
  }

  /// « C'est bien ça » : le chauffeur confirme le relevé élevé, il est envoyé.
  Future<void> confirmHighOdometer() async {
    if (state.phase != ServicePhase.odometerWarning) return;
    _highReadingConfirmed = true;
    state = state.copyWith(phase: ServicePhase.odometer);
    await _submit();
  }

  /// Retour à la saisie après un refus du cœur, relevé conservé.
  void retryAfterRefusal() {
    if (state.phase != ServicePhase.refused) return;
    state = state.copyWith(phase: ServicePhase.odometer, clearFailure: true);
  }

  Future<void> _submit() async {
    final int? km = state.odometerKm;
    if (km == null || state.phase == ServicePhase.sending) return;
    state = state.copyWith(phase: ServicePhase.sending, clearFailure: true);
    // Réponse tardive : si la session a fini, ou si un autre chauffeur s'est connecté
    // avant elle, elle n'est appliquée ni à son écran ni à son état. L'action n'est pas
    // touchée ici : gardée sous le compte qui l'a envoyée si la session expire ; supprimée
    // à la déconnexion volontaire et après 72 heures (ADR 0014, point 7).
    final int generation = _generation;
    final OpenShiftResult result;
    try {
      result = await _gateway.openShift(startOdometerKm: km, occurredAt: ref.read(serviceClockProvider)());
    } on Object {
      if (!_current(generation)) return;
      // Erreur interne : l'ouverture a pu être mise en file, on n'affirme rien.
      state = state.copyWith(phase: ServicePhase.uncertain, clearFailure: true);
      return;
    }
    if (!_current(generation)) return;
    _apply(result);
  }

  void _onQueuedOutcome(OpenShiftResult result) {
    // Seule une ouverture restée en file attend un résultat tardif, y compris
    // pendant le chargement du démarrage qui l'a retrouvée.
    if (state.phase != ServicePhase.queued && !_loadWatching) return;
    if (_loadWatching) _outcomeDuringLoad = true;
    unawaited(_queuedWatch?.cancel());
    _queuedWatch = null;
    _apply(result);
  }

  void _apply(OpenShiftResult result) {
    switch (result) {
      case ShiftOpened(:final Shift shift):
        _forgetSettle();
        state = state.copyWith(phase: ServicePhase.available, shift: shift, clearFailure: true);
      case ShiftQueued(:final String? idempotencyKey):
        state = state.copyWith(phase: ServicePhase.queued, clearFailure: true);
        _watchQueued(idempotencyKey);
      case ShiftUnknown():
        state = state.copyWith(phase: ServicePhase.uncertain, clearFailure: true);
      case ShiftRefused(:final ServiceFailure failure, :final String? traceId):
        // Un relevé trop bas se corrige sur la saisie ; les autres refus ont leur écran.
        state = state.copyWith(
          phase: failure == ServiceFailure.odometerInvalid ? ServicePhase.odometer : ServicePhase.refused,
          failure: failure,
          traceId: traceId,
        );
    }
    // Un service à solder attendait la réponse de cette ouverture : un refus ramène à l'accueil et au solde.
    if (_toSettle != null) _retrySettle();
  }
}

/// État du parcours d'ouverture du service.
final NotifierProvider<ServiceController, ServiceState> serviceControllerProvider =
    NotifierProvider<ServiceController, ServiceState>(ServiceController.new);
