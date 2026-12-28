import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../report/report_controller.dart';
import '../report/report_state.dart';
import '../ride/ride_controller.dart';
import '../ride/ride_live.dart';
import '../ride/ride_models.dart';
import '../ride/ride_screen.dart';
import '../ride/ride_state.dart' show RidePhase, RideState;
import 'offer_controller.dart';
import 'offer_live.dart';
import 'offer_messages.dart';
import 'offer_models.dart';
import 'offer_screen.dart';
import 'offer_state.dart';
import 'widgets/offer_load_failure_notice.dart';

/// Durée d'affichage du message de fin de proposition (refusée, délai écoulé, plus
/// disponible) sur l'écran Disponible, avant le retour automatique.
///
/// Décision du product owner titulaire du 6 décembre 2026 (PR #560, réponse « B ») :
/// 8 secondes, sur recommandation de l'agent `design` (lecture en plein soleil, texte
/// agrandi ; le message ne bloque aucun geste). Aucune autre valeur n'est écrite dans le
/// code.
const Duration offerNoticeDuration = Duration(seconds: 8);

/// Hôte de l'écran Disponible pour les propositions de course (L1-DSP-01, parties
/// chauffeur 2 et 3 : rattrapage REST, puis direct par STOMP).
///
/// - direct : si un client STOMP est branché ([offerLiveClientProvider]), l'hôte s'abonne à
///   `/user/queue/dispatch/offers` tant qu'il est affiché (service ouvert) et s'en désabonne
///   à sa fermeture ; `DISPATCH_OFFER` et `DISPATCH_OFFER_CLOSED` passent par les mêmes
///   règles que le rattrapage ([OfferController.onLiveOffer], [OfferController.onLiveClosed]) ;
///   `RIDE_ASSIGNED` (course attribuée par l'opérateur, déjà acceptée) ouvre la course à
///   « Vers le passager » ([OfferController.onLiveAssigned]) ;
///   à chaque `CONNECTED`, le rattrapage REST est relancé (contrat, section 5) ; le retour
///   du réseau relance aussi une reconnexion en attente ;
/// - statut de la course ouverte (L1-RID-04) : tant qu'une course est ouverte à l'écran
///   (acceptée, attribuée par l'opérateur ou reprise), l'hôte est abonné à
///   `/topic/rides/{rideId}/status` de CETTE course, et d'elle seule : le changement de course
///   ferme l'ancien abonnement et ouvre le nouveau ; le retour à Disponible, l'annulation par le
///   chauffeur et la destruction de l'hôte le ferment. Il reste ouvert sur « Course terminée »
///   (cycle du paiement, section 3.4) jusqu'au retour à Disponible. Les messages du statut se
///   fusionnent par `revision` ([OfferController.onLiveRide], [RideController.onLiveRide]), si bien qu'une
///   annulation reçue en direct ferme la course à l'écran. L'abonnement est ouvert AVANT la
///   relecture de la course par `getRide` (section 5) : l'écran relit à son ouverture, après
///   l'abonnement ; un client pas encore connecté envoie l'abonnement au `CONNECTED`, qui relit
///   la course ouverte ;
/// - reprise après un redémarrage (L1-RID-04) : si le service ouvert porte une course en
///   cours (`Shift.currentRideId`, [offerResumeRideIdProvider]), l'hôte s'abonne à
///   `/topic/rides/{rideId}/status` AVANT la connexion, puis la course est relue par `getRide`
///   au `CONNECTED` seulement (abonnement envoyé avant le signal) ; `ACCEPTEE`, `SUR_PLACE` ou
///   `EN_COURSE` ouvrent `RideScreen`, sans lire de proposition. Sans client du direct, ou si
///   le direct est arrêté (refus, plus de session), la course est relue par REST seule ; le
///   `CONNECTED` suivant relit alors la course ouverte. La course relue est transmise à
///   `RideScreen` comme état initial ; direct injoignable (tentatives en attente) : la course est
///   relue par REST ; abonnement de course abandonné après les refus du cœur : course ouverte
///   relue à chaque `CONNECTED`, au retour du réseau, à la reprise de l'app et à intervalle
///   régulier (l'abandon ne vaut que pour cette course) ;
/// - à l'affichage de Disponible, à la reprise de l'app au premier plan et au retour du
///   réseau, la proposition en attente est lue par `getCurrentDispatchOffer`
///   ([OfferController.enter], [OfferController.catchUp]) ; aucune lecture périodique ;
/// - « Course annulée » par le passager ou l'opérateur (L1-RID-04, proposition 60) : l'écran ne
///   se ferme pas à l'heure ; « Je suis disponible » ramène à Disponible, et une proposition ou une
///   attribution reçue passe devant (direct ou rattrapage), sans course perdue ;
/// - proposition ouverte : l'écran « Course proposée » remplace Disponible ;
/// - acceptation confirmée par le cœur : `RideScreen` sur la course rendue ;
/// - fin de proposition (refusée, délai écoulé, plus disponible) : message seul sur
///   Disponible, sans bouton, puis retour automatique après [offerNoticeDuration]. Après
///   l'annulation de la course par le chauffeur, le message porte la porte d'entrée
///   « Signaler le passager » (L1-SAF-02) : tant que l'écran de signalement est ouvert, le
///   retour automatique attend, et le délai repart à sa fermeture ; un signalement enregistré
///   change le message en « Signalement enregistré. FIDJU l'a reçu. » ;
/// - écran de signalement ouvert (depuis « Disponible » ou « Course payée ») : une proposition
///   ou une course attribuée passe devant ; sans direct, elles sont lues à intervalle régulier
///   tant que l'écran est ouvert ;
///
/// - lecture en échec : sur Disponible, un message court et « Actualiser » (geste du
///   chauffeur, y compris après un 401 ou un 403 ; inactif, raison écrite, tant qu'un
///   `Retry-After` du cœur court) ;
///
/// [available] construit l'écran Disponible ; il reçoit le message de fin à écrire, ou
/// `null`, et le bloc d'échec de lecture à écrire, ou `null`.
class OfferHost extends ConsumerStatefulWidget {
  const OfferHost({super.key, required this.available});

  final Widget Function(BuildContext context, String? notice, Widget? loadFailure) available;

  @override
  ConsumerState<OfferHost> createState() => _OfferHostState();
}

class _OfferHostState extends ConsumerState<OfferHost> with WidgetsBindingObserver {
  /// Relu à chaque rappel : le contrôleur peut être recréé (fin de session) pendant que
  /// l'hôte reste affiché. Ne s'appelle que tant que l'hôte est monté.
  OfferController get _controller => ref.read(offerControllerProvider.notifier);

  /// Contrôleur du montage, gardé pour le démontage (`ref` n'y est plus utilisable).
  OfferController? _mountedController;

  StreamSubscription<bool>? _network;
  Timer? _noticeTimer;

  /// Ouverture et fermeture de l'écran de signalement. Abonnement au conteneur et non
  /// `ref.listen` : sous « Course payée », cet hôte est hors écran et ses écoutes sont
  /// suspendues.
  ProviderSubscription<bool>? _report;
  OfferLive? _live;

  /// Client du direct, `null` sans direct branché.
  StompClient? _client;

  /// Abonnement au statut de la course ouverte ou reprise ; `null` sans course, une fois fermé
  /// ou abandonné après les refus du cœur.
  RideLive? _rideLive;

  /// Course dont le statut est suivi en direct (ou dont l'abonnement a été abandonné) ; `null`
  /// sans abonnement de course. Une seule à la fois.
  String? _rideLiveId;

  /// Suivi REST de la course ouverte quand son abonnement a été abandonné (section 5, étape 8) :
  /// relecture à l'intervalle de [waveRefreshIntervalProvider], valeur technique d'attente
  /// réutilisée, à confirmer comme valeur de configuration des applications.
  Timer? _restFollow;

  /// Le client du direct n'est pas connecté (attente d'une reconnexion ou arrêt) : `/ws` est
  /// inaccessible, la course se suit par REST jusqu'au prochain `CONNECTED`.
  bool _directDown = false;

  /// L'abonnement au statut de la course [_rideLiveId] a été abandonné après les refus du
  /// cœur ; remis à faux quand cet abonnement est fermé, pour la course suivante.
  bool _rideSubscriptionAbandoned = false;

  bool get _rideOpen => ref.read(offerControllerProvider).phase == OfferPhase.accepted;

  /// Signalement ouvert et pas de direct : proposition et course attribuée ne sont connues que
  /// par REST, à intervalle régulier (contrat, `docs/api/websocket.md`, section 5).
  bool get _reportFollow =>
      (_client == null || _directDown) && ref.read(reportControllerProvider).rideId != null;

  /// Relit la course ouverte, par REST, sans dépendre de l'abonnement à son statut. [follow] :
  /// relecture du minuteur de suivi, qui respecte un refus définitif ; sinon retour du réseau, du
  /// direct ou du premier plan. Ces relectures automatiques attendent la fin d'un `Retry-After`
  /// et ne partent pas après un 401 ou un 403 ; « Actualiser » (geste) les relit toujours.
  void _reloadOpenRide({bool follow = false}) {
    if (!mounted || !_rideOpen) return;
    final RideController rides = ref.read(rideControllerProvider.notifier);
    unawaited(follow ? rides.followReload() : rides.autoReload());
  }

  /// Un seul minuteur de suivi REST à la fois : démarré quand une course est ouverte ou en
  /// reprise et que son statut n'arrive pas en direct (direct indisponible ou abonnement de
  /// course abandonné), arrêté sinon (section 5, dernier alinéa).
  void _syncRestFollow() {
    // Course gardée après un échec de lecture (mauvaise réponse ou aucune réponse du cœur) :
    // relue jusqu'à une lecture réussie ou un refus définitif (le suivi périodique s'arrête de
    // lui-même après celui-ci), même si le direct est connecté.
    final bool rereadPending = _rideOpen && ref.read(rideControllerProvider).rereadPending;
    final bool wanted = mounted &&
        (_reportFollow ||
            ((_rideOpen || _controller.resumePending) &&
                (_directDown || _rideSubscriptionAbandoned || rereadPending)));
    if (!wanted) {
      _stopRestFollow();
      return;
    }
    _restFollow ??= Timer.periodic(ref.read(waveRefreshIntervalProvider), (Timer timer) {
      if (!mounted || (!_rideOpen && !_controller.resumePending && !_reportFollow)) {
        _stopRestFollow();
        return;
      }
      // Reprise en attente : relancée à chaque tick ; `catchUp` ne lance pas de lecture
      // concurrente (une lecture en cours en met une seconde en file, derrière elle).
      if (_controller.resumePending) {
        _controller.markResumeReady();
        unawaited(_controller.catchUp());
      } else if (_reportFollow) {
        unawaited(_controller.catchUp());
      }
      // Suivi périodique : s'arrête de lui-même après un refus définitif du cœur.
      _reloadOpenRide(follow: true);
    });
  }

  void _stopRestFollow() {
    _restFollow?.cancel();
    _restFollow = null;
  }

  @override
  void initState() {
    super.initState();
    _mountedController = ref.read(offerControllerProvider.notifier);
    WidgetsBinding.instance.addObserver(this);
    try {
      _network = ref.read(networkStatusProvider).onlineChanges.listen(
        (bool online) {
          if (!online || !mounted) return;
          _live?.client.reconnectNow();
          unawaited(_controller.catchUp());
          _reloadOpenRide();
        },
        // Un état du réseau illisible ne bloque pas le chauffeur.
        onError: (Object _) {},
      );
    } on Object {
      _network = null;
    }
    _report = ProviderScope.containerOf(context, listen: false).listen<bool>(
      reportControllerProvider.select((ReportState s) => s.rideId != null),
      (bool? wasOpen, bool isOpen) => _syncRestFollow(),
    );
    final StompClient? client = ref.read(offerLiveClientProvider);
    final String? resumeRideId = ref.read(offerResumeRideIdProvider);
    _client = client;
    if (client != null) {
      // Enregistré avant `OfferLive.open`, qui démarre la connexion : l'abonnement part au
      // `CONNECTED`, avant le signal qui lance la relecture de la course.
      if (resumeRideId != null) _openRideLive(resumeRideId);
      _live = OfferLive(
        client: client,
        onEvent: _onLiveEvent,
        onConnected: _onLiveConnected,
        onStopped: _onLiveStopped,
        onWaiting: _onLiveWaiting,
      )..open();
    }
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      // Sans direct, la course est relue par REST seule (section 5).
      if (client == null) _controller.markResumeReady();
      // Course déjà ouverte à la construction de l'hôte : abonnée avant que son écran la relise.
      _syncRideLive(ref.read(offerControllerProvider));
      unawaited(_controller.enter());
    });
  }

  void _onLiveEvent(OfferLiveEvent event) {
    if (!mounted) return;
    switch (event) {
      case OfferLiveOffered(:final DispatchOffer offer, :final DateTime? sentAt):
        _controller.onLiveOffer(offer, sentAt: sentAt);
      case OfferLiveClosed(:final String offerId, :final String status):
        _controller.onLiveClosed(offerId, status);
      case OfferLiveAssigned(:final String rideId, :final int revision):
        _controller.onLiveAssigned(rideId, revision);
      case OfferLiveAssignmentUnreadable():
        // Contenu non gardé : la course en cours du service est relue, avec le rattrapage REST
        // (le rattrapage ne rend jamais une course déjà acceptée).
        unawaited(_controller.onLiveAssignmentUnreadable());
    }
  }

  /// Abonné : le rattrapage REST relit ce qui a pu être manqué (section 5, étape 5). La course
  /// à reprendre est relue d'abord ([OfferController.markResumeReady]) ; une course déjà ouverte
  /// par la reprise est relue après une reconnexion.
  void _onLiveConnected() {
    if (!mounted) return;
    _directDown = false;
    _syncRestFollow();
    _controller.markResumeReady();
    unawaited(_controller.catchUp());
    // Course ouverte : relue à chaque `CONNECTED`, que son abonnement soit encore actif ou non.
    _reloadOpenRide();
  }

  /// Une tentative de connexion a échoué : bascule REST (section 5, dernier alinéa). Tant que
  /// le direct ne revient pas, la course à reprendre est relue par REST, à chaque attente du
  /// client (délai croissant) ; un `CONNECTED` ultérieur relit de nouveau, après l'abonnement.
  void _onLiveWaiting() {
    if (!mounted) return;
    _directDown = true;
    _syncRestFollow();
    if (!_controller.resumePending) return;
    _controller.markResumeReady();
    unawaited(_controller.catchUp());
  }

  /// Direct arrêté sans reconnexion (refus, plus de session) : l'app suit par REST, la course à
  /// reprendre est relue sans attendre un abonnement qui ne viendra pas.
  void _onLiveStopped() {
    if (!mounted) return;
    _directDown = true;
    _syncRestFollow();
    if (!_controller.resumePending) return;
    _controller.markResumeReady();
    unawaited(_controller.catchUp());
  }

  /// Le cœur refuse l'abonnement au statut de la course [rideId] (plafond de refus atteint) :
  /// plus d'abonnement pour cette course, qui est suivie par REST ; les propositions restent en
  /// direct. Sans effet pour une course qui n'est plus suivie.
  void _onRideRefused(String rideId) {
    if (_rideLiveId != rideId) return;
    _rideLive = null;
    if (!mounted) return;
    // La course ouverte (ou à ouvrir) se suit par interrogation REST (section 5, étape 8).
    _rideSubscriptionAbandoned = true;
    _syncRestFollow();
    if (!_controller.resumePending) return;
    _controller.markResumeReady();
    unawaited(_controller.catchUp());
  }

  /// S'abonne au statut de la course [rideId] (une seule à la fois : l'appelant a fermé l'autre).
  void _openRideLive(String rideId) {
    final StompClient? client = _client;
    if (client == null) return;
    _rideLiveId = rideId;
    _rideSubscriptionAbandoned = false;
    _rideLive = RideLive(
      client: client,
      rideId: rideId,
      onRide: _onLiveRide,
      onRefused: () => _onRideRefused(rideId),
    )..open();
  }

  /// Ferme l'abonnement au statut de la course et oublie son abandon éventuel.
  void _closeRideLive() {
    _rideLive?.close();
    _rideLive = null;
    _rideLiveId = null;
    _rideSubscriptionAbandoned = false;
  }

  /// Aligne l'abonnement de course sur [state] : la course ouverte à l'écran, sinon la course en
  /// reprise tant qu'elle n'est pas réglée, sinon aucune. Ouvert avant que l'écran de la course
  /// ne la relise (il relit à son ouverture, section 5) ; sans effet si c'est déjà la bonne
  /// course, abonnement abandonné compris (pas de nouvel essai pour la même course).
  void _syncRideLive(OfferState state) {
    if (!mounted || _client == null) return;
    final String? open = state.phase == OfferPhase.accepted ? state.rideId : null;
    final String? current = _rideLiveId;
    if (current != null && current != open && !(open == null && _controller.resumePending)) {
      _closeRideLive();
      _syncRestFollow();
    }
    if (open != null && _rideLiveId == null) _openRideLive(open);
  }

  /// Course reçue sur son statut : fusion par `revision`.
  void _onLiveRide(DriverRide ride) {
    if (mounted) _controller.onLiveRide(ride);
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _noticeTimer?.cancel();
    _report?.close();
    _stopRestFollow();
    unawaited(_network?.cancel());
    // Hôte démonté (course hélée, fermeture, autre écran) : plus de relecture du service ; le
    // retour de l'hôte ([OfferController.enter]) la refait.
    // (`ref` est interdit dans `dispose` : le contrôleur gardé à la construction sert ; si la
    // session l'a remplacé entre-temps, il est démonté et l'appel est sans effet.)
    _mountedController?.suspendRecover();
    _closeRideLive();
    _live?.close();
    _live = null;
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState lifecycle) {
    if (lifecycle == AppLifecycleState.resumed && mounted) {
      unawaited(_controller.catchUp());
      _reloadOpenRide();
    }
  }

  /// Lance le retour automatique quand un message de fin apparaît, l'annule sinon.
  void _syncNotice(OfferState state) {
    if (state.outcome != null && state.outcome != OfferOutcome.none) {
      _noticeTimer ??= Timer(offerNoticeDuration, () {
        _noticeTimer = null;
        if (!mounted) return;
        // Écran de signalement ouvert par-dessus : le message attend, le délai repart à sa
        // fermeture (voir l'écoute de `reportControllerProvider` dans `build`).
        if (ref.read(reportControllerProvider).rideId != null) return;
        // Retour automatique : pas un geste du chauffeur, il ne lève pas l'arrêt sur 401 ou 403.
        unawaited(_controller.acknowledge(gesture: false));
      });
    } else {
      _noticeTimer?.cancel();
      _noticeTimer = null;
    }
  }

  @override
  Widget build(BuildContext context) {
    ref.listen<OfferState>(offerControllerProvider, (OfferState? previous, OfferState next) {
      _syncNotice(next);
      _syncRestFollow();
      // L'abonnement de course suit la course à l'écran : ouvert à l'ouverture, fermé au
      // changement de course, au retour à Disponible et à l'annulation par le chauffeur ; il
      // reste ouvert sur « Course terminée » (cycle du paiement) jusqu'à Disponible.
      _syncRideLive(next);
    });
    // L'écran de signalement se ferme : le message de fin, resté à l'écran, reprend son délai.
    ref.listen<bool>(reportControllerProvider.select((ReportState s) => s.rideId != null), (
      bool? wasOpen,
      bool isOpen,
    ) {
      if (wasOpen != true || isOpen || !mounted) return;
      // Le délai repart en entier, même si le premier n'était pas encore écoulé.
      _noticeTimer?.cancel();
      _noticeTimer = null;
      _syncNotice(ref.read(offerControllerProvider));
    });
    ref.listen<bool>(
      rideControllerProvider.select((RideState ride) => ride.rereadPending),
      (bool? previous, bool next) => _syncRestFollow(),
    );
    // « Course annulée » par le passager ou l'opérateur apparaît (message direct, relecture,
    // retour du réseau) : la proposition en attente est lue tout de suite, pour qu'elle passe
    // devant l'écran au lieu d'attendre le prochain rattrapage (L1-RID-04, proposition 60).
    ref.listen<bool>(
      rideControllerProvider.select(
        (RideState ride) => ride.phase == RidePhase.closed && ride.ride?.status == RideStatus.cancelled,
      ),
      (bool? previous, bool next) {
        // Sous cet écran, le rattrapage relit aussi la course en cours du service : course
        // attribuée avant l'annulation, ou message manqué.
        if (next && previous != true && mounted) unawaited(_controller.catchUp());
      },
    );
    final OfferState state = ref.watch(offerControllerProvider);
    final String? rideId = state.rideId;
    if (state.phase == OfferPhase.accepted && rideId != null) {
      // Course rendue par le cœur : « Vers le passager », puis le parcours habituel.
      return RideScreen(
        rideId: rideId,
        initialRide: _controller.resumedRideFor(rideId),
        onAvailable: () => unawaited(_controller.acknowledge()),
        // Annulation enregistrée par le cœur : Disponible, avec son message.
        onCancelled: () => _controller.rideCancelled(rideId: rideId),
      );
    }
    if (state.isOffering || state.phase == OfferPhase.accepted) return const OfferScreen();
    final OfferOutcome? outcome = state.outcome;
    // Course annulée dont le signalement est enregistré : le message le dit à la place de
    // « Course annulée… », et la porte d'entrée a disparu (L1-SAF-02).
    final bool reported =
        outcome == OfferOutcome.rideCancelled &&
        rideId != null &&
        ref.watch(reportedRidesProvider).contains(rideId);
    final String? notice = outcome == null || outcome == OfferOutcome.none
        ? null
        : reported
        ? AppLocalizations.of(context).reportDone
        : offerOutcomeMessage(AppLocalizations.of(context), outcome);
    Widget? loadFailure;
    if (state.phase == OfferPhase.loadFailed) {
      final AppLocalizations l10n = AppLocalizations.of(context);
      loadFailure = OfferLoadFailureNotice(
        text: offerLoadFailedMessage(l10n, state),
        offline: state.offline,
        refreshLabel: l10n.offerRefresh,
        waitText: state.retryWait ? l10n.offerNoticeRetryWait : null,
        onRefresh: state.retryWait ? null : () => unawaited(_controller.reload()),
      );
    }
    // Lecture des propositions réussie, mais relecture du service en échec et encore due :
    // même bouton « Actualiser », textes propres à cette relecture (L1-DSP-01).
    final OfferRecoverNotice? recover = ref.watch(offerRecoverNoticeProvider);
    if (loadFailure == null && recover != null && state.phase == OfferPhase.none) {
      final AppLocalizations l10n = AppLocalizations.of(context);
      loadFailure = OfferLoadFailureNotice(
        text: offerRecoverMessage(l10n, offline: recover.offline, failure: recover.failure),
        offline: recover.offline,
        refreshLabel: l10n.offerRefresh,
        waitText: recover.waiting ? l10n.offerNoticeRetryWait : null,
        onRefresh: recover.waiting ? null : () => unawaited(_controller.reload()),
      );
    }
    return widget.available(context, notice, loadFailure);
  }
}
