import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../report/lost_report.dart';
import '../report/report_controller.dart';
import '../report/report_state.dart' show ReportOrigin, ReportState;
import '../ride/ride_controller.dart';
import '../ride/ride_gateway.dart';
import '../ride/ride_models.dart';
import '../ride/ride_state.dart' show RidePhase, RideState;
import '../service/service_controller.dart' show serviceControllerProvider;
import '../service/shift_gateway.dart' show shiftGatewayProvider;
import '../service/shift_models.dart' show ServiceContext;
import 'offer_gateway.dart';
import 'offer_models.dart';
import 'offer_state.dart';

/// Minuterie du temps restant : une seconde entre deux appels. Remplaçable en test.
typedef OfferTimerFactory = Timer Function(Duration period, void Function(Timer timer) callback);

/// Nombre de secondes pendant lesquelles un échec d'appel garde l'écran « sans
/// réseau », avant que l'état du réseau du téléphone ne le lève : évite un
/// clignotement quand le téléphone se croit connecté mais que le cœur est injoignable.
const int _unreachableHoldTicks = 3;

/// Secondes entre deux rejeux automatiques d'une acceptation sans réponse.
const int _replayEveryTicks = 3;

/// Course proposée au chauffeur : lecture de la proposition en attente, temps
/// restant, puis « Accepter » ou « Refuser » (L1-DSP-01, partie chauffeur).
///
/// Règles :
/// - le temps restant se calcule d'après `expiresAt` et l'heure du serveur lue à la
///   réponse, jamais d'après l'horloge du téléphone seule ;
/// - la réponse part en appel direct, jamais en file locale (ADR 0076, point 5,
///   réserve R1) : sans réseau, « Accepter » et « Refuser » sont inactifs ;
/// - la clé d'idempotence est générée une fois par geste et gardée tant que le geste
///   n'a pas de réponse définitive : un renvoi du même geste la réutilise ;
/// - « acceptée » n'est affiché que sur la réponse du cœur, qui rend l'identifiant
///   de la course à l'appelant ([OfferState.rideId]).
class OfferController extends Notifier<OfferState> {
  Timer? _timer;

  /// Écart entre l'heure du serveur et celle du téléphone au moment de la lecture.
  Duration _clockOffset = Duration.zero;

  String? _acceptKey;
  String? _declineKey;

  /// Une acceptation est partie et n'a pas encore de réponse (phase `sending`).
  bool _acceptSending = false;

  /// L'acceptation est à trancher : en vol, ou sans réponse (`acceptPending`), le cœur a pu
  /// l'enregistrer. Une clé gardée seule n'en est pas une : après `neverRecorded` (Keycloak en
  /// panne), la clé est gardée pour le renvoi mais rien n'a pu être enregistré, la proposition
  /// se comporte alors comme avant le geste.
  bool get _acceptUnsettled => _acceptSending || (_acceptKey != null && state.acceptPending);

  /// Proposition à laquelle appartiennent les clés gardées.
  String? _keyedOfferId;

  int _unreachableTicks = 0;
  int _replayTicks = _replayEveryTicks;
  bool _syncing = false;

  /// Une lecture de la proposition est en cours : un rattrapage ne s'y ajoute pas.
  bool _reading = false;

  /// Un rattrapage a été demandé pendant une lecture : il repart à sa fin.
  bool _rereadPending = false;

  /// Le cœur a répondu 401 ou 403 à une lecture : les rattrapages automatiques
  /// s'arrêtent jusqu'à un nouvel affichage de Disponible ([enter]) ou « Actualiser ».
  bool _loadHalted = false;

  /// Pas de rattrapage automatique avant cet instant (`Retry-After` d'une lecture).
  DateTime? _loadNotBefore;

  /// Dernier refus d'une lecture de la proposition, gardé pour l'écrire sur Disponible si
  /// son `Retry-After` court encore quand le message de fin s'efface ([acknowledge]).
  OfferFailure? _loadRefusal;
  String? _loadRefusalTraceId;

  /// Le cœur a répondu 401 ou 403 à une réponse : le rejeu automatique d'une acceptation
  /// en suspens s'arrête ; « Vérifier » reste un geste du chauffeur.
  bool _replayHalted = false;

  /// Pas de renvoi avant cet instant (`Retry-After` d'une réponse).
  DateTime? _retryUntil;

  /// Dernière proposition finie dont le chauffeur a vu le message : une relecture qui la
  /// rendrait encore est ignorée (pas de message qui revient en boucle).
  String? _dismissedOfferId;

  /// Propositions dont le direct a annoncé la fin : un `DISPATCH_OFFER` qui arriverait
  /// après leur fermeture (ordre non garanti) ne la rouvre pas. Borné, en mémoire seulement.
  final Set<String> _liveClosedIds = <String>{};

  /// Dernière révision vue par course attribuée en direct (`RIDE_ASSIGNED`) : un doublon ou
  /// un message plus ancien n'ouvre rien. Borné, en mémoire seulement (vidé avec le
  /// contrôleur à la fin de session).
  final Map<String, int> _assignedRevisions = <String, int>{};

  /// Course à reprendre après un redémarrage (`Shift.currentRideId`, contrat 3.23.0), tant que
  /// la reprise n'est pas réglée : `null` sans reprise. Lue à la construction depuis
  /// [offerResumeRideIdProvider] ; tant qu'elle est posée, aucune proposition n'est lue : la
  /// course passe d'abord.
  String? _resumeRideId;

  /// Le direct de la course est abonné (ou l'app se passe du direct) : la course peut être relue.
  /// Sans cela la relecture attend : elle ne part jamais avant l'abonnement (contrat, section 5).
  bool _resumeReady = false;

  /// Course la plus récente reçue en direct pendant la reprise, fusionnée par `revision` avec
  /// la course relue.
  DriverRide? _resumeLive;

  /// Une attribution illisible est arrivée pendant la reprise : si la reprise n'ouvre aucune
  /// course, le service est relu à sa fin pour retrouver la nouvelle course.
  bool _resumeUnreadable = false;

  /// Course relue et fusionnée par la reprise, ou reçue en direct entre l'acceptation (ou
  /// l'attribution) et l'ouverture de l'écran, transmise à l'écran de la course comme état
  /// initial (avec sa `revision`) : un échec de sa propre lecture n'efface pas ce qui est connu.
  DriverRide? _resumedRide;

  /// Courses vues annulées par le passager ou l'opérateur sous « Course annulée » : la lecture
  /// du service ne les rouvre jamais, même si sa réponse est périmée. Borné, en mémoire seulement.
  final Set<String> _cancelledRideIds = <String>{};

  /// La course en cours du service n'a pas encore été relue depuis l'annulation (ou la lecture
  /// a échoué) : elle est relue au retour du réseau ([catchUp]).
  bool _recoverPending = false;
  bool _recovering = false;
  bool _recoverAgain = false;

  /// Le cœur a répondu 401 ou 403 à la relecture du service : plus de relecture automatique
  /// jusqu'à un geste du chauffeur (« Actualiser », « Je suis disponible ») ou un nouvel
  /// affichage de Disponible ([enter]).
  bool _recoverHalted = false;

  /// Pas de relecture du service avant cet instant (`Retry-After`, même d'un geste).
  DateTime? _recoverNotBefore;

  /// La dernière relecture du service a échoué (réseau, erreur du cœur, 401, 403, `Retry-After`) :
  /// « Actualiser » est montré sur Disponible tant que la relecture est due ([_publishRecover]).
  bool _recoverFailed = false;
  OfferFailure? _recoverFailure;
  bool _recoverOffline = false;
  String? _recoverTraceId;

  /// Relance unique au terme d'un `Retry-After` de la relecture du service. Annulée à la fin de
  /// session, au démontage et après un succès ; un nouveau `Retry-After` la repousse.
  Timer? _recoverTimer;

  /// Avance à chaque attribution reçue pendant une proposition : une réponse de relecture partie
  /// avant elle, rendue sans course, n'efface pas l'attente qu'elle a posée.
  int _pendingEpoch = 0;

  /// L'hôte de l'écran Disponible est démonté (course hélée, fermeture du service, autre écran) :
  /// aucune relecture du service ne part, aucune réponse en vol n'est appliquée. [enter] lève
  /// l'état au retour de l'hôte ([suspendRecover]).
  bool _recoverSuspended = false;

  /// Avance à chaque démontage de l'hôte : une relecture partie avant lui est écartée.
  int _suspendEpoch = 0;

  /// Nombre de propositions reçues en direct : une lecture partie avant elle et rendue `204`
  /// après ne la retire pas.
  int _liveOffers = 0;

  /// Change à chaque construction : une réponse arrivée après une fin de session ou un
  /// changement de compte est écartée. `ref.mounted` ne suffit pas : après `invalidate`,
  /// le `ref` de cette même instance pointe vers la nouvelle construction.
  int _generation = 0;

  bool _current(int generation) => ref.mounted && generation == _generation;

  /// Époque de la session au moment de l'appel ([offerSessionEpochProvider]).
  int get _sessionEpoch => ref.read(offerSessionEpochProvider)();

  /// Une réponse partie sous [generation] et [session] est-elle tardive ? Oui si le contrôleur a
  /// été invalidé ou reconstruit depuis, ou si la session a changé depuis (fin de session ou autre
  /// compte), même avant que l'invalidation n'ait eu lieu : la fin de session avance l'époque
  /// avant de prévenir `ServiceScopeListener`. Un simple renouvellement de jeton ne change ni
  /// l'une ni l'autre.
  bool _stale(int generation, int session) => !_current(generation) || session != _sessionEpoch;

  @override
  OfferState build() {
    ref.watch(offerGatewayProvider);
    // Une proposition ou une course qui apparaît ou quitte l'écran relance le solde d'un service
    // fermé ailleurs (`ServiceController.retrySettle`).
    listenSelf((OfferState? previous, OfferState next) {
      if (previous != null && previous.phase != next.phase && ref.exists(serviceControllerProvider)) {
        ref.read(serviceControllerProvider.notifier).retrySettle();
      }
      // Course suivante acceptée ou attribuée : l'avis d'un signalement resté sans suite est
      // retiré (L1-SAF-02, proposition 66). L'état initial n'est jamais « acceptée ».
      final String? rideId = next.rideId;
      if (next.phase == OfferPhase.accepted &&
          rideId != null &&
          (previous?.phase != OfferPhase.accepted || previous?.rideId != rideId)) {
        ref.read(lostReportProvider.notifier).rideAccepted(rideId);
      }
    });
    ref.onDispose(_stopTimer);
    ref.onDispose(_stopRecoverTimer);
    ref.onDispose(() {
      // `invalidate` (fin de session) exécute ce rappel tout de suite mais ne passe `ref.mounted`
      // à faux qu'à la destruction réelle, et `build` ne tourne qu'à la lecture suivante : la
      // génération avance donc ici, pour qu'une réponse, une erreur ou une minuterie arrivée entre
      // l'invalidation et la reconstruction soit déjà tenue pour tardive (même règle que
      // `ServiceController` et `CloseController`).
      _generation++;
    });
    // `invalidate` relance `build()` sur la MÊME instance : les champs privés survivent.
    // Tout l'état propre à la session précédente est remis à zéro, la génération avance.
    _generation++;
    _clockOffset = Duration.zero;
    _acceptKey = null;
    _acceptSending = false;
    _declineKey = null;
    _keyedOfferId = null;
    _unreachableTicks = 0;
    _replayTicks = _replayEveryTicks;
    _syncing = false;
    _reading = false;
    _rereadPending = false;
    _loadHalted = false;
    _loadNotBefore = null;
    _loadRefusal = null;
    _loadRefusalTraceId = null;
    _replayHalted = false;
    _retryUntil = null;
    _dismissedOfferId = null;
    _cancelledRideIds.clear();
    _recoverPending = false;
    _recovering = false;
    _recoverAgain = false;
    _recoverHalted = false;
    _recoverNotBefore = null;
    _recoverFailed = false;
    _recoverFailure = null;
    _recoverOffline = false;
    _recoverTraceId = null;
    _recoverSuspended = false;
    _stopRecoverTimer();
    _pendingEpoch++;
    final int built = _generation;
    // Le message « Actualiser » d'une session passée ne survit pas à la nouvelle construction
    // (un autre fournisseur ne s'écrit pas pendant `build`).
    Future<void>.microtask(() {
      if (_current(built)) _publishRecover();
    });
    _liveClosedIds.clear();
    _assignedRevisions.clear();
    _liveOffers = 0;
    _resumeRideId = ref.read(offerResumeRideIdProvider);
    _resumeReady = false;
    _resumeLive = null;
    _resumeUnreadable = false;
    _resumedRide = null;
    unawaited(_load());
    return const OfferState();
  }

  OfferGateway get _gateway => ref.read(offerGatewayProvider);

  DateTime _now() => ref.read(offerClockProvider)();

  /// Relit la proposition en attente (« Actualiser »). Sans effet tant qu'une acceptation
  /// est en suspens : seul son rejeu avec la même clé la tranche.
  ///
  /// Geste du chauffeur : il relève l'arrêt sur 401 ou 403, mais pas un `Retry-After` du
  /// cœur encore en cours (le bouton est alors inactif, la raison écrite).
  Future<void> reload() async {
    // La relecture du service en échec est refaite par ce geste (sauf `Retry-After` en cours).
    if (_recoverPending || _restsOnAvailable) unawaited(_recoverNow(gesture: true));
    if (_acceptUnsettled || _loadWaiting) return;
    _loadHalted = false;
    _loadNotBefore = null;
    _stopTimer();
    state = const OfferState();
    await _load();
  }

  /// L'écran Disponible s'affiche : un nouveau départ pour le rattrapage (un arrêt sur 401
  /// ou 403 est levé), puis une lecture si aucune n'est en cours. Un `Retry-After` du cœur
  /// encore en cours est gardé : la lecture attend son terme. Un message de fin resté
  /// d'un affichage précédent est périmé : il est oublié avant la lecture.
  Future<void> enter() async {
    _loadHalted = false;
    _recoverHalted = false;
    // Retour de l'hôte : les relectures reprennent. L'échéance d'un `Retry-After` gardée au
    // démontage est respectée : si elle court encore, le minuteur est réarmé pour son terme.
    _recoverSuspended = false;
    final DateTime? notBefore = _recoverNotBefore;
    if (_recoverPending && _recoverTimer == null && notBefore != null && _recoverWaiting) {
      _scheduleRecoverRelaunch(notBefore.difference(_now()));
    }
    switch (state.phase) {
      case OfferPhase.declined ||
          OfferPhase.expired ||
          OfferPhase.unavailable ||
          OfferPhase.rideCancelled:
        await acknowledge();
      default:
        await catchUp();
    }
  }

  /// L'hôte de l'écran Disponible est démonté : le minuteur de relance est annulé et la relecture
  /// du service en vol est écartée (sa réponse n'ouvrirait une course que sur un écran qui ne la
  /// montre pas). L'échéance de `Retry-After` et l'attente sont gardées ; [enter] relit au retour.
  void suspendRecover() {
    if (!ref.mounted) return;
    _recoverSuspended = true;
    _suspendEpoch++;
    _stopRecoverTimer();
    if (_recovering) _recoverPending = true;
  }

  /// Rattrapage par `getCurrentDispatchOffer` : à l'affichage de Disponible, à la reprise
  /// de l'app au premier plan et au retour du réseau. Jamais pendant un envoi, ni sur un
  /// message de fin ou une course déjà acceptée ; arrêté par un 401 ou un 403 et par un
  /// `Retry-After`. Sans effet sur une acceptation en suspens : un `204` ou une panne de
  /// lecture ne la concluent pas.
  Future<void> catchUp() async {
    // Sous « Course annulée », la course en cours du service est relue à chaque rattrapage, même
    // si une lecture précédente avait abouti : une attribution a pu être manquée pendant une
    // nouvelle coupure (contrat, `docs/api/websocket.md`, section 5). Sur Disponible au repos, de
    // même ; ailleurs, seule une lecture restée sans réponse est refaite.
    // Signalement ouvert sur « Course payée » : la course attribuée est relue de même.
    if (_cancelledOnScreen) {
      unawaited(recoverCurrentRide());
    } else if (_recoverPending || _restsOnAvailable || _recoverBusy || _reportingPaidRide) {
      // Sur Disponible aussi : une attribution manquée pendant une coupure est retrouvée au
      // retour du réseau ou du direct, sans attendre un redémarrage (L1-DSP-01). Pendant une
      // proposition, un message de fin ou un chargement, le message perdu est marqué à relire :
      // la relecture part dès que l'écran le permet ([_offerEnded], [acknowledge]).
      _recoverPending = true;
      // Une réponse partie avant ce rattrapage ne l'efface pas ([_pendingEpoch]).
      _pendingEpoch++;
      unawaited(_recoverNow());
    }
    if (_loadHalted) return;
    if (_reading) {
      // Une lecture est en cours (par exemple partie avant l'abonnement) : une seconde part
      // après elle (contrat, section 5 : resynchroniser APRÈS les abonnements).
      _rereadPending = true;
      return;
    }
    final DateTime? notBefore = _loadNotBefore;
    if (notBefore != null && _now().isBefore(notBefore)) return;
    if (!_readApplies) return;
    await _load();
  }

  /// `DISPATCH_OFFER` reçu en direct (`/user/queue/dispatch/offers`, contrat section 3.6) :
  /// même chemin que le rattrapage ([_present]), sans effet sur une proposition déjà affichée
  /// ou terminée (doublon avec le rattrapage REST), sur une proposition déjà annoncée comme
  /// close, ni pendant un envoi, une acceptation ou un message de fin. [sentAt] (heure
  /// d'émission du serveur) recale le temps restant, à défaut de l'en-tête `Date` d'une lecture.
  void onLiveOffer(DispatchOffer offer, {DateTime? sentAt}) {
    if (!ref.mounted) return;
    if (_liveClosedIds.contains(offer.id)) return;
    if (offer.id == state.offer?.id) return;
    // Sous le message « Course annulée… » ou sous le signalement ouvert sur « Course payée »,
    // la proposition passe devant ([_yieldsToRide]).
    if (!_readApplies) return;
    // Un message en double ou tardif de la proposition de la course annulée ne la ressuscite
    // pas (`_closeOffer` garde `_keyedOfferId`). Même règle sous « Course annulée » par le
    // passager ou l'opérateur ([_cancelledOnScreen]), où la proposition de la course annulée est
    // celle qui l'a ouverte ; [_present] écarte aussi les propositions déjà vues.
    if (_yieldsToRide && offer.id == _keyedOfferId) return;
    _liveOffers++;
    _present(CurrentOffer(offer: offer, serverTime: sentAt?.toUtc()));
  }

  /// `RIDE_ASSIGNED` reçu en direct (contrat, section 3.6) : l'opérateur a attribué la course,
  /// déjà `ACCEPTEE`. Sur Disponible (ou sous un message de fin), la course s'ouvre à « Vers
  /// le passager » comme après une acceptation ([OfferState.rideId]). Une proposition
  /// affichée, un envoi ou une course déjà ouverte ne sont pas écrasés : seul un rattrapage
  /// REST relit l'état. Un message de révision déjà vue pour cette course est ignoré.
  void onLiveAssigned(String rideId, int revision) {
    if (!ref.mounted) return;
    final int? seen = _assignedRevisions[rideId];
    if (seen != null && revision <= seen) return;
    if (_assignedRevisions.length >= 16) _assignedRevisions.remove(_assignedRevisions.keys.first);
    _assignedRevisions[rideId] = revision;
    final bool open = switch (state.phase) {
      OfferPhase.offered || OfferPhase.sending => false,
      // Sous « Course annulée » par le passager ou l'opérateur, une autre course attribuée passe
      // devant (L1-RID-04, proposition 60, choix 1 A) : aucune course perdue. La course déjà
      // ouverte (même identifiant) n'est jamais rouverte. Même règle sous l'écran de
      // signalement ouvert sur « Course payée » (L1-SAF-02).
      OfferPhase.accepted => (_cancelledOnScreen || _reportingPaidRide) && state.rideId != rideId,
      _ => true,
    };
    if (!open) {
      // Proposition affichée ou envoi en cours : l'attribution n'est pas perdue, la course du
      // service est relue dès que la proposition se termine ([_offerEnded]).
      if (state.phase == OfferPhase.offered || state.phase == OfferPhase.sending) {
        _recoverPending = true;
        _pendingEpoch++;
      }
      if (state.rideId != rideId) unawaited(catchUp());
      return;
    }
    // Une lecture partie avant ce message ne le défait pas.
    _liveOffers++;
    _closeOffer();
    _resumedRide = null;
    state = OfferState(phase: OfferPhase.accepted, rideId: rideId);
  }

  /// `RIDE_ASSIGNED` illisible (contenu non gardé) : la course attribuée est la course en cours
  /// du service, relue par le même chemin que toute attribution manquée ([_recoverNow]) : une
  /// seule lecture (par [catchUp]), `Retry-After` et arrêt sur 401 ou 403 respectés, « Actualiser »
  /// montré si elle échoue, relance au retour du réseau. Une course déjà ouverte (hors « Course
  /// annulée ») ne marque rien : la sortie de la course ([acknowledge]) relit le service. Pendant
  /// une reprise en attente, l'attente n'est pas marquée tout de suite (le rattrapage pourrait
  /// ouvrir l'ancienne course avant que la reprise soit réglée) : elle est notée ([_resumeUnreadable])
  /// et la relecture part à la fin d'une reprise qui n'ouvre rien ([_resume]).
  Future<void> onLiveAssignmentUnreadable() async {
    if (!ref.mounted) return;
    if (_resumeRideId != null) {
      _resumeUnreadable = true;
    } else if (state.phase != OfferPhase.accepted || _cancelledOnScreen) {
      _recoverPending = true;
      // Une réponse partie avant ce message ne l'efface pas ([_pendingEpoch]).
      _pendingEpoch++;
    }
    await catchUp();
  }

  /// Course gardée pour l'écran de la course ouverte sur [rideId] ; `null` sinon.
  DriverRide? resumedRideFor(String rideId) => _resumedRide?.id == rideId ? _resumedRide : null;

  /// Course à reprendre non encore réglée (`Shift.currentRideId` renseigné).
  bool get resumePending => _resumeRideId != null;

  /// Le direct de la course est abonné (première connexion, reconnexion), ou l'app s'en passe
  /// (aucun direct branché, direct arrêté : le rattrapage REST suit alors seul, section 5) :
  /// la relecture de la course peut partir. Sans effet sans reprise. L'appelant lance ensuite
  /// [catchUp].
  void markResumeReady() {
    if (_resumeRideId != null) _resumeReady = true;
  }

  /// Course reçue en direct sur `/topic/rides/{rideId}/status`. Pendant la reprise de cette
  /// course, la plus récente (`revision`) est gardée pour être fusionnée avec la course relue ;
  /// sinon elle va à l'écran de la course ouvert, qui la fusionne de même.
  void onLiveRide(DriverRide ride) {
    if (!ref.mounted) return;
    if (_resumeRideId == ride.id) {
      final int? known = _resumeLive?.revision;
      final int? incoming = ride.revision;
      if (_resumeLive == null || (incoming != null && (known == null || incoming > known))) {
        _resumeLive = ride.keepingOriginOf(_resumeLive);
      }
      return;
    }
    final DriverRide? held = _resumedRide?.id == ride.id ? _resumedRide : null;
    // Course acceptée ou attribuée, écran pas encore ouvert : même fenêtre qu'après une reprise.
    final bool openingHere = state.phase == OfferPhase.accepted && state.rideId == ride.id;
    if ((held != null || openingHere) && ref.read(rideControllerProvider).rideId != ride.id) {
      // Reprise réglée, course acceptée ou attribuée, écran de la course pas encore pris en
      // charge : le contrôleur de la course ignorerait ce message (course non posée). Il est
      // fusionné par `revision` dans l'état initial, qui est transmis à l'écran à son
      // ouverture ; même sans rien d'autre (relecture REST en échec), une annulation ou un
      // statut final reçu ici n'est pas perdu. Un message plus ancien que lui est ignoré.
      final int? known = held?.revision;
      final int? incoming = ride.revision;
      if (held == null || incoming == null || known == null || incoming > known) {
        _resumedRide = ride.keepingOriginOf(held);
        // Un écran déjà construit sur l'ancien état initial est reconstruit avec le nouveau.
        state = state.copyWith();
      }
      return;
    }
    ref.read(rideControllerProvider.notifier).onLiveRide(ride);
  }

  /// Statuts qui rouvrent la course après un redémarrage (`Shift.currentRideId`).
  static bool _resumable(RideStatus status) =>
      status == RideStatus.accepted ||
      status == RideStatus.onSite ||
      status == RideStatus.inProgress;

  /// Reprise de la course en cours (L1-RID-04) : la course est relue par `getRide` (vue du
  /// chauffeur), APRÈS l'abonnement à son statut ([markResumeReady]). `ACCEPTEE`, `SUR_PLACE` et
  /// `EN_COURSE` ouvrent l'écran de la course comme une acceptation ; un autre statut (course
  /// finie ou annulée entre-temps) ou un `404` laissent la main au chemin des propositions.
  /// Un échec de lecture garde la reprise : « Actualiser », le retour du réseau, la reprise de
  /// l'app et la reconnexion la relancent ; aucun écran n'est inventé.
  Future<void> _resume() async {
    final String? rideId = _resumeRideId;
    if (rideId == null || !_resumeReady || _reading || !_readApplies) return;
    final int generation = _generation;
    final int session = _sessionEpoch;
    final RideGateway gateway;
    try {
      gateway = ref.read(rideGatewayProvider);
    } on Object {
      return;
    }
    _reading = true;
    _resumeLive = null;
    bool fallBack = false;
    bool reread = false;
    try {
      final DriverRide read = await gateway.loadRide(rideId);
      if (_stale(generation, session) || _resumeRideId != rideId) return;
      // Fusion par `revision` : un message reçu pendant la lecture, plus récent, l'emporte.
      final DriverRide? live = _resumeLive;
      final int? liveRevision = live?.revision;
      final int? readRevision = read.revision;
      final DriverRide ride =
          live != null && liveRevision != null && readRevision != null && liveRevision > readRevision
          ? live.keepingOriginOf(read)
          : read;
      _settleResume();
      if (ride.id == rideId && _resumable(ride.status)) {
        // Même état qu'une course acceptée : l'écran de la course la relit à son ouverture.
        _liveOffers++;
        _closeOffer();
        _resumedRide = ride;
        _resumeUnreadable = false;
        state = OfferState(phase: OfferPhase.accepted, rideId: rideId);
        return;
      }
      fallBack = true;
    } on NetworkUnavailable {
      if (_stale(generation, session) || _resumeRideId != rideId) return;
      if (_failureApplies) {
        _stopTimer();
        state = const OfferState(phase: OfferPhase.loadFailed, offline: true);
      }
    } on ApiProblem catch (problem) {
      if (_stale(generation, session) || _resumeRideId != rideId) return;
      if (problem.status == 404) {
        // Course inconnue de ce chauffeur : rien à reprendre, chemin des propositions.
        _settleResume();
        fallBack = true;
      } else {
        if (problem.status == 401 || problem.status == 403) _loadHalted = true;
        final Duration? wait = problem.retryAfter;
        if (wait != null) _loadNotBefore = _now().add(wait);
        if (_failureApplies) {
          final bool waiting = _loadWaiting;
          state = OfferState(
            phase: OfferPhase.loadFailed,
            failure: offerFailureFromProblem(problem),
            traceId: problem.traceId,
            retryWait: waiting,
          );
          if (waiting) {
            _startTimer();
          } else {
            _stopTimer();
          }
        }
      }
    } on Object {
      if (_stale(generation, session) || _resumeRideId != rideId) return;
      if (_failureApplies) {
        _stopTimer();
        state = const OfferState(phase: OfferPhase.loadFailed, failure: OfferFailure.unexpected);
      }
    } finally {
      if (_current(generation)) {
        _reading = false;
        reread = _rereadPending;
        _rereadPending = false;
      }
    }
    if (fallBack && _current(generation) && _readApplies) {
      await _load();
    } else if (reread &&
        _current(generation) &&
        _readApplies &&
        !_loadHalted &&
        !_loadWaiting) {
      // Un rattrapage demandé pendant cette lecture (retour de CONNECTED) ne se perd pas :
      // même consommation et mêmes gardes que `_load()`.
      unawaited(_load());
    }
    // Reprise réglée sans course à ouvrir, alors qu'une attribution illisible est arrivée : la
    // nouvelle course est la course en cours du service, relue maintenant.
    if (fallBack && _current(generation) && _resumeUnreadable) {
      _resumeUnreadable = false;
      _recoverPending = true;
      _pendingEpoch++;
      unawaited(_recoverNow());
    }
  }

  /// La reprise est réglée (course ouverte ou rien à reprendre) : elle ne se rejoue pas.
  void _settleResume() {
    _resumeRideId = null;
    _resumeLive = null;
    _resumeReady = false;
    ref.read(offerResumeRideIdProvider.notifier).set(null);
  }

  /// `DISPATCH_OFFER_CLOSED` reçu en direct : la proposition affichée n'attend plus de réponse
  /// (`EXPIRED` : délai écoulé ; `WITHDRAWN`, `ACCEPTED`, `DECLINED` ou statut inconnu : plus
  /// disponible). Sans effet pendant un envoi (la réponse du cœur tranche) ni sur une
  /// acceptation en suspens (seul son rejeu tranche, réserve R4).
  void onLiveClosed(String offerId, String status) {
    if (!ref.mounted) return;
    if (_liveClosedIds.length >= 16) _liveClosedIds.remove(_liveClosedIds.first);
    _liveClosedIds.add(offerId);
    final OfferState current = state;
    if (current.phase != OfferPhase.offered || current.offer?.id != offerId) return;
    if (_acceptUnsettled) return;
    _closeOffer();
    state = current.copyWith(
      phase: status == 'EXPIRED' ? OfferPhase.expired : OfferPhase.unavailable,
      remaining: Duration.zero,
      acceptPending: false,
      clearGesture: true,
      clearFailure: true,
    );
    _offerEnded();
  }

  /// Le message de fin de proposition a été vu (ou la course acceptée est finie) : la
  /// proposition est oubliée et le cœur est relu.
  ///
  /// [gesture] : vrai pour un vrai geste du chauffeur (« Je suis disponible »), qui lève l'arrêt
  /// sur 401 ou 403 de la relecture du service ; faux pour le retour automatique après le délai
  /// du message, qui ne le lève pas.
  Future<void> acknowledge({bool gesture = true}) async {
    // « Je suis disponible » sous « Course annulée » : la course annulée n'est plus jamais
    // rouverte, et la course en cours du service est relue juste après le retour à Disponible.
    final bool fromCancelled = _cancelledOnScreen;
    // Sortie d'une course (annulée, terminée, encaissée) : une autre course a pu être attribuée
    // pendant qu'elle était ouverte, sans que rien ne l'ait marquée ; le service est relu.
    final bool fromRide = state.phase == OfferPhase.accepted;
    if (fromCancelled) _rememberCancelled(state.rideId!);
    _dismissedOfferId = _keyedOfferId;
    _closeOffer();
    _resumedRide = null;
    state = const OfferState();
    if (fromRide) {
      _recoverPending = true;
      _pendingEpoch++;
    }
    if (_recoverPending) unawaited(_recoverNow(gesture: gesture));
    // Un `Retry-After` de lecture encore en cours : pas de lecture avant son terme. Le refus
    // reçu sous le message de fin est alors écrit, « Actualiser » inactif jusqu'au terme.
    if (_loadWaiting) {
      final OfferFailure? refusal = _loadRefusal;
      if (refusal != null) {
        state = OfferState(
          phase: OfferPhase.loadFailed,
          failure: refusal,
          traceId: _loadRefusalTraceId,
          retryWait: true,
        );
        _startTimer();
      }
      return;
    }
    await _load();
  }

  /// Le cœur a enregistré l'annulation de la course par le chauffeur (L1-RID-04) : retour à
  /// Disponible avec son message, qui s'efface comme les autres messages de fin
  /// ([acknowledge]). Les clés et la proposition sont libérées. [rideId], la course annulée,
  /// est gardée pour la porte d'entrée « Signaler le passager » de Disponible (L1-SAF-02) ;
  /// sans elle, la porte n'est pas offerte.
  void rideCancelled({String? rideId}) {
    if (!ref.mounted) return;
    _closeOffer();
    _resumedRide = null;
    // Annulée par le chauffeur : la relecture du service ne la rouvre jamais, même périmée.
    if (rideId != null) _rememberCancelled(rideId);
    state = OfferState(phase: OfferPhase.rideCancelled, rideId: rideId);
  }

  void _rememberCancelled(String rideId) {
    if (_cancelledRideIds.length >= 16) _cancelledRideIds.remove(_cancelledRideIds.first);
    _cancelledRideIds.add(rideId);
  }

  /// « Course annulée » apparaît : la course en cours du service est relue (`shifts/current`,
  /// `Shift.currentRideId`). Le cœur n'assure pas l'ordre des messages et le rattrapage des
  /// propositions ne rend jamais une course déjà `ACCEPTEE` : une course attribuée avant cette
  /// annulation, ou dont le message a été manqué pendant une coupure, n'est retrouvée que par
  /// cette lecture (contrat, `docs/api/websocket.md`, sections 2 et 5). Sans effet hors de cet
  /// écran.
  Future<void> recoverCurrentRide() async {
    if (!ref.mounted || !_cancelledOnScreen) return;
    _rememberCancelled(state.rideId!);
    _recoverPending = true;
    await _recoverNow();
  }

  /// Une seule relecture à la fois ; une demande arrivée pendant l'une d'elles la fait repartir.
  Future<void> _recoverNow({bool gesture = false}) async {
    if (!ref.mounted) return;
    // Un geste du chauffeur relève l'arrêt sur 401 ou 403, jamais un `Retry-After` en cours.
    if (_recoverSuspended) return;
    if (gesture) _recoverHalted = false;
    if (_recoverHalted || _recoverWaiting) return;
    // Proposition affichée : la relecture attend sa fin ([_offerEnded]).
    if (_holdsOffer) return;
    if (_recovering) {
      _recoverAgain = true;
      return;
    }
    final int generation = _generation;
    _recovering = true;
    try {
      do {
        _recoverAgain = false;
        await _recoverOnce(generation);
      } while (_recoverAgain &&
          _current(generation) &&
          !_recoverSuspended &&
          !_recoverHalted &&
          !_recoverWaiting);
    } finally {
      if (_current(generation)) {
        _recovering = false;
        _publishRecover();
      }
    }
  }

  /// Proposition, envoi, chargement ou message de fin à l'écran, sans reprise en attente : un
  /// message perdu pendant une coupure y est marqué à relire au retour du réseau.
  bool get _recoverBusy =>
      _resumeRideId == null &&
      switch (state.phase) {
        OfferPhase.offered ||
        OfferPhase.sending ||
        OfferPhase.loading ||
        OfferPhase.declined ||
        OfferPhase.expired ||
        OfferPhase.unavailable ||
        OfferPhase.rideCancelled => true,
        _ => false,
      };

  /// Publie ce que l'écran Disponible montre de la relecture du service : « Actualiser » tant
  /// qu'elle est due et en échec, inactif pendant un `Retry-After`.
  void _publishRecover() {
    if (!ref.mounted) return;
    final OfferRecoverNotice? notice = _recoverPending && _recoverFailed
        ? OfferRecoverNotice(
            failure: _recoverFailure,
            offline: _recoverOffline,
            traceId: _recoverTraceId,
            waiting: _recoverWaiting,
          )
        : null;
    ref.read(offerRecoverNoticeProvider.notifier).set(notice);
  }

  void _stopRecoverTimer() {
    _recoverTimer?.cancel();
    _recoverTimer = null;
  }

  /// Relance unique au terme d'un `Retry-After` : pas de boucle, un nouveau délai du cœur la
  /// repousse, une autre erreur attend un geste ou le réseau.
  void _scheduleRecoverRelaunch(Duration wait) {
    _stopRecoverTimer();
    final int generation = _generation;
    _recoverTimer = Timer(wait + const Duration(milliseconds: 250), () {
      _recoverTimer = null;
      // Minuterie d'une session passée : jamais suivie d'une relecture sous la suivante.
      if (!_current(generation)) return;
      // Le terme est atteint, même si l'horloge a reculé entre-temps.
      _recoverNotBefore = null;
      if (!ref.mounted || !_recoverPending) return;
      _publishRecover();
      unawaited(_recoverNow());
    });
  }

  /// La course peut-elle s'ouvrir maintenant ? Sous « Course annulée » ou sous le signalement
  /// ouvert sur « Course payée » (une autre course), ou sur Disponible sans proposition affichée. Jamais une course annulée vue, ni la course déjà ouverte.
  bool _canOpenRecovered(String rideId) {
    if (_cancelledRideIds.contains(rideId) || state.rideId == rideId) return false;
    return switch (state.phase) {
      OfferPhase.accepted => _cancelledOnScreen || _reportingPaidRide,
      // Comme une attribution reçue en direct (ADR 0085, décision 1) : elle passe devant un message
      // de fin, « Course annulée » compris. La course annulée n'est jamais rouverte (exclue plus haut).
      OfferPhase.none ||
      OfferPhase.rideCancelled ||
      OfferPhase.loadFailed ||
      OfferPhase.loading ||
      OfferPhase.declined ||
      OfferPhase.expired ||
      OfferPhase.unavailable => true,
      _ => false,
    };
  }

  /// Une proposition est affichée ou en cours d'envoi : la course attribuée n'y est pas ouverte.
  bool get _holdsOffer => state.phase == OfferPhase.offered || state.phase == OfferPhase.sending;

  /// Disponible au repos (aucune proposition, lecture en échec), sans reprise en attente : la
  /// course en cours du service y est relue à chaque rattrapage.
  bool get _restsOnAvailable =>
      _resumeRideId == null &&
      (state.phase == OfferPhase.none || state.phase == OfferPhase.loadFailed);

  /// Le cœur a demandé d'attendre (`Retry-After`) avant une nouvelle relecture du service.
  bool get _recoverWaiting {
    final DateTime? notBefore = _recoverNotBefore;
    return notBefore != null && _now().isBefore(notBefore);
  }

  /// La proposition affichée vient de se terminer (refusée, expirée, retirée) : une attribution
  /// reçue pendant son affichage est retrouvée maintenant.
  void _offerEnded() {
    if (_recoverPending) unawaited(_recoverNow());
  }

  Future<void> _recoverOnce(int generation) async {
    // Une attribution reçue pendant cette lecture rend sa réponse périmée : elle n'efface pas
    // l'attente ([_pendingEpoch]).
    final int epoch = _pendingEpoch;
    final int suspended = _suspendEpoch;
    final int session = _sessionEpoch;
    // Session, génération du contrôleur et montage de l'hôte : une réponse d'avant l'un ou l'autre
    // est écartée.
    bool stale() => _stale(generation, session) || _suspendEpoch != suspended;
    void settle() {
      if (_pendingEpoch == epoch) _recoverPending = false;
    }

    // Service affiché au départ de la lecture : une lecture lente n'efface jamais un autre service.
    final String? shownShiftId = ref.exists(serviceControllerProvider)
        ? ref.read(serviceControllerProvider).shift?.id
        : null;

    try {
      final ServiceContext context = await ref.read(shiftGatewayProvider).loadContext();
      if (stale()) return;
      _recoverHalted = false;
      _recoverNotBefore = null;
      _recoverFailed = false;
      _stopRecoverTimer();
      // Cette lecture du service (retour de l'app au premier plan, retour du réseau) sert aussi
      // à « Disponible » : sans service ouvert, le service a été fermé ailleurs.
      if (context.openShift == null && shownShiftId != null && ref.exists(serviceControllerProvider)) {
        ref.read(serviceControllerProvider.notifier).applyShiftRead(context, shiftIdAtStart: shownShiftId);
      }
      final String? rideId = context.openShift?.currentRideId;
      // Proposition affichée entre-temps : la course est gardée à relire à sa fin.
      if (rideId != null && _holdsOffer && !_cancelledRideIds.contains(rideId)) {
        _recoverPending = true;
        return;
      }
      if (rideId == null || !_canOpenRecovered(rideId)) {
        settle();
        return;
      }
      final DriverRide ride;
      try {
        ride = await ref.read(rideGatewayProvider).loadRide(rideId);
      } on ApiProblem catch (problem) {
        // Course inconnue de ce chauffeur : rien à reprendre, comme [_resume].
        if (problem.status != 404) rethrow;
        if (stale()) return;
        settle();
        return;
      }
      if (stale()) return;
      if (_holdsOffer && ride.id == rideId && _resumable(ride.status)) {
        _recoverPending = true;
        return;
      }
      // Réponse périmée ou autre course : rien n'est rouvert.
      if (ride.id != rideId || !_resumable(ride.status) || !_canOpenRecovered(rideId)) {
        settle();
        return;
      }
      _recoverPending = false;
      final int? revision = ride.revision;
      if (revision != null) _assignedRevisions[rideId] = revision;
      _liveOffers++;
      _closeOffer();
      _resumedRide = ride;
      state = OfferState(phase: OfferPhase.accepted, rideId: rideId);
    } on ApiProblem catch (problem) {
      // Refus ou erreur du cœur : rien n'est affirmé, la lecture reste due. 401 ou 403 : plus de
      // relecture automatique ; `Retry-After` : pas avant son terme.
      if (stale()) return;
      _recoverPending = true;
      _recoverFailed = true;
      _recoverFailure = offerFailureFromProblem(problem);
      _recoverOffline = false;
      _recoverTraceId = problem.traceId;
      if (problem.status == 401 || problem.status == 403) _recoverHalted = true;
      final Duration? wait = problem.retryAfter;
      if (wait != null && wait > Duration.zero) {
        _recoverNotBefore = _now().add(wait);
        _scheduleRecoverRelaunch(wait);
      } else {
        // Pas de délai, ou un délai nul ou déjà passé : aucune relance automatique (pas de
        // boucle), « Actualiser » reste actif.
        _recoverNotBefore = null;
        _stopRecoverTimer();
      }
    } on Object catch (error) {
      // Sans réseau : rien n'est affirmé, la lecture est refaite au retour du réseau.
      if (stale()) return;
      _recoverPending = true;
      _recoverFailed = true;
      _recoverFailure = null;
      _recoverOffline = error is NetworkUnavailable;
      _recoverTraceId = null;
    }
  }

  /// La lecture ne remplace l'état que s'il n'y a ni envoi, ni course acceptée, ni message de
  /// fin à l'écran (une lecture tardive ne défait pas une réponse), hors des écrans qui
  /// laissent passer la proposition ([_yieldsToRide]).
  bool get _readApplies => switch (state.phase) {
    OfferPhase.loading || OfferPhase.loadFailed || OfferPhase.none || OfferPhase.offered => true,
    _ => _yieldsToRide,
  };

  /// Écrans que seule une proposition en attente et nouvelle remplace ([_present]), tout le
  /// reste les laissant en place : « Course annulée », par le chauffeur ([rideCancelled]) ou
  /// par le passager ou l'opérateur, et le signalement ouvert sur « Course payée ».
  bool get _yieldsToRide =>
      state.phase == OfferPhase.rideCancelled || _cancelledOnScreen || _reportingPaidRide;

  /// L'écran de signalement est ouvert sur « Course payée » de la course à l'écran : une autre
  /// course, proposée ou attribuée, passe devant (L1-SAF-02, issue #757). Lu dans le parcours
  /// du signalement, sans rien en copier.
  bool get _reportingPaidRide {
    final String? rideId = state.rideId;
    if (state.phase != OfferPhase.accepted || rideId == null) return false;
    if (!ref.exists(reportControllerProvider)) return false;
    final ReportState report = ref.read(reportControllerProvider);
    return report.rideId == rideId && report.origin == ReportOrigin.paid;
  }

  /// Vrai quand l'écran de la course ouverte ([OfferPhase.accepted]) montre « Course annulée »
  /// parce que le cœur a rendu cette course `ANNULEE` (par le passager ou l'opérateur ; par le
  /// chauffeur, l'écran n'est pas affiché : [rideCancelled] ramène à Disponible). L'état du
  /// parcours de la course est la seule source : rien n'est copié ici.
  bool get _cancelledOnScreen {
    final String? rideId = state.rideId;
    if (state.phase != OfferPhase.accepted || rideId == null) return false;
    // Parcours jamais ouvert : aucun écran de course, donc rien d'annulé à l'écran.
    if (!ref.exists(rideControllerProvider)) return false;
    final RideState ride = ref.read(rideControllerProvider);
    return ride.rideId == rideId &&
        ride.phase == RidePhase.closed &&
        ride.ride?.status == RideStatus.cancelled;
  }

  /// Le cœur a demandé d'attendre (`Retry-After`) avant une nouvelle lecture.
  bool get _loadWaiting {
    final DateTime? notBefore = _loadNotBefore;
    return notBefore != null && _now().isBefore(notBefore);
  }

  /// Un échec de lecture ne retire jamais une proposition affichée ni une acceptation en
  /// suspens : il n'est écrit que sur un état de repos.
  bool get _failureApplies => switch (state.phase) {
    OfferPhase.loading || OfferPhase.loadFailed || OfferPhase.none => true,
    _ => false,
  };

  Future<void> _load() async {
    // Course en cours à reprendre : elle passe avant toute proposition.
    if (_resumeRideId != null) {
      await _resume();
      return;
    }
    final int generation = _generation;
    final int session = _sessionEpoch;
    _reading = true;
    final int liveSeen = _liveOffers;
    try {
      final CurrentOffer? current = await _gateway.loadCurrent();
      if (_stale(generation, session) || !_readApplies) return;
      // Une proposition est arrivée en direct pendant la lecture : cette lecture, plus
      // ancienne qu'elle, ne la remplace ni ne la retire (le rattrapage suivant tranchera).
      if (_liveOffers != liveSeen) return;
      _loadHalted = false;
      _loadNotBefore = null;
      // Proposition déjà annoncée close en direct : une réponse plus ancienne qui la rend
      // encore en attente ne la rouvre pas.
      if (current == null) {
        // « Aucune proposition » ne retire ni « Course annulée » ni « Course payée ».
        if (!_yieldsToRide) _noOffer();
        return;
      }
      if (_yieldsToRide && _liveClosedIds.contains(current.offer.id)) return;
      if (_liveClosedIds.contains(current.offer.id)) {
        // Close déjà annoncée : ne touche qu'à l'état de repos ou à cette même proposition.
        final String? shown = state.offer?.id;
        if (shown == null || shown == current.offer.id) _noOffer();
        return;
      }
      _present(current);
    } on NetworkUnavailable {
      if (_stale(generation, session) || !_failureApplies) return;
      _stopTimer();
      state = const OfferState(phase: OfferPhase.loadFailed, offline: true);
    } on ApiProblem catch (problem) {
      if (_stale(generation, session)) return;
      // 401 ou 403 : plus de rattrapage automatique ; `Retry-After` : pas avant son terme.
      if (problem.status == 401 || problem.status == 403) _loadHalted = true;
      final Duration? wait = problem.retryAfter;
      if (wait != null) _loadNotBefore = _now().add(wait);
      _loadRefusal = offerFailureFromProblem(problem);
      _loadRefusalTraceId = problem.traceId;
      if (!_failureApplies) return;
      final bool waiting = _loadWaiting;
      state = OfferState(
        phase: OfferPhase.loadFailed,
        failure: offerFailureFromProblem(problem),
        traceId: problem.traceId,
        retryWait: waiting,
      );
      // La minuterie suit seulement la fin du délai demandé, pour réactiver « Actualiser ».
      if (waiting) {
        _startTimer();
      } else {
        _stopTimer();
      }
    } on Object {
      if (_stale(generation, session) || !_failureApplies) return;
      _stopTimer();
      state = const OfferState(phase: OfferPhase.loadFailed, failure: OfferFailure.unexpected);
    } finally {
      // Une lecture d'une session passée ne touche pas aux drapeaux de la lecture en cours.
      if (_current(generation)) _reading = false;
      if (_current(generation) && _rereadPending) {
        _rereadPending = false;
        if (_readApplies && !_loadHalted && !_loadWaiting) unawaited(_load());
      }
    }
  }

  /// `204` : aucune proposition en attente.
  void _noOffer() {
    // Acceptation en suspens : le cœur a pu l'enregistrer, un `204` ne dit rien (réserve R4).
    if (_acceptUnsettled) return;
    if (state.phase == OfferPhase.offered) {
      // La proposition affichée n'est plus en attente côté cœur.
      _closeOffer();
      state = state.copyWith(phase: OfferPhase.unavailable, clearFailure: true);
      _offerEnded();
      return;
    }
    _stopTimer();
    state = const OfferState(phase: OfferPhase.none);
  }

  void _present(CurrentOffer current) {
    final DispatchOffer offer = current.offer;
    // Sous « Course annulée » ou le signalement de « Course payée » : seule une proposition en
    // attente, nouvelle et encore ouverte passe devant ; une proposition déjà vue, finie ou
    // expirée laisse l'écran tel quel.
    final bool overScreen = _yieldsToRide;
    if (overScreen &&
        (offer.id == _keyedOfferId ||
            offer.id == _dismissedOfferId ||
            offer.status != OfferStatus.pending)) {
      return;
    }
    // Acceptation en suspens : seule la même proposition, encore en attente, est relue ; le
    // reste attend le rejeu (réserve R4).
    if (_acceptUnsettled && (offer.id != _keyedOfferId || offer.status != OfferStatus.pending)) {
      return;
    }
    if (offer.id == _dismissedOfferId) {
      _stopTimer();
      state = const OfferState(phase: OfferPhase.none);
      return;
    }
    _dismissedOfferId = null;
    if (offer.id != _keyedOfferId) {
      // Autre proposition : les clés de la précédente ne servent plus.
      _acceptKey = null;
      _declineKey = null;
      _keyedOfferId = offer.id;
    }
    if (offer.status != OfferStatus.pending) {
      _stopTimer();
      state = OfferState(
        phase: offer.status == OfferStatus.expired ? OfferPhase.expired : OfferPhase.unavailable,
      );
      _offerEnded();
      return;
    }
    final DateTime? serverTime = current.serverTime;
    _clockOffset = serverTime == null ? Duration.zero : serverTime.difference(_now());
    final Duration remaining = _remaining(offer);
    if (overScreen) {
      if (remaining == Duration.zero) return;
      // La proposition passe devant : la course précédente n'a plus d'écran.
      _resumedRide = null;
    }
    // Une acceptation en suspens n'expire pas en local : seul son rejeu tranche.
    if (remaining == Duration.zero && !_acceptUnsettled) {
      _stopTimer();
      state = OfferState(phase: OfferPhase.expired, offer: offer);
      _offerEnded();
      return;
    }
    _unreachableTicks = 0;
    final DateTime? retryUntil = _retryUntil;
    state = OfferState(
      phase: OfferPhase.offered,
      offer: offer,
      remaining: remaining,
      // Une acceptation partie sans réponse reste à trancher, clé gardée.
      acceptPending: _acceptUnsettled,
      retryWait: retryUntil != null && _now().isBefore(retryUntil),
    );
    _startTimer();
  }

  /// Temps restant d'après `expiresAt`, recalé sur l'heure du serveur.
  Duration _remaining(DispatchOffer offer) {
    final Duration left = offer.expiresAt.difference(_now().add(_clockOffset));
    return left.isNegative ? Duration.zero : left;
  }

  void _startTimer() {
    _timer?.cancel();
    _timer = ref.read(offerTimerFactoryProvider)(const Duration(seconds: 1), (Timer _) => tick());
  }

  void _stopTimer() {
    _timer?.cancel();
    _timer = null;
  }

  /// Une seconde de plus : met à jour le temps restant, passe la proposition en
  /// « délai écoulé » à l'échéance et suit l'état du réseau. Appelée par la
  /// minuterie ; les tests l'appellent directement.
  void tick() {
    if (!ref.mounted) return;
    final OfferState current = state;
    if (current.phase == OfferPhase.loadFailed) {
      // Seul le délai demandé par le cœur pour une lecture est suivi : à son terme,
      // « Actualiser » repart.
      if (!_loadWaiting) {
        _stopTimer();
        state = current.copyWith(retryWait: false);
      }
      return;
    }
    final DispatchOffer? offer = current.offer;
    if (offer == null || (current.phase != OfferPhase.offered && current.phase != OfferPhase.sending)) {
      _stopTimer();
      return;
    }
    final Duration remaining = _remaining(offer);
    // Pendant l'envoi, c'est le cœur qui tranche (`OFFER_EXPIRED` ou acceptation).
    // Sauf acceptation sans réponse : le cœur a pu l'enregistrer, seul son rejeu tranche.
    if (current.phase == OfferPhase.offered && remaining == Duration.zero && !current.acceptPending) {
      _stopTimer();
      state = current.copyWith(phase: OfferPhase.expired, remaining: Duration.zero);
      _offerEnded();
      return;
    }
    // Fin du délai demandé par `Retry-After` : les boutons repartent.
    final DateTime? retryUntil = _retryUntil;
    final bool waiting = retryUntil != null && _now().isBefore(retryUntil);
    if (!waiting) _retryUntil = null;
    state = current.copyWith(remaining: remaining, retryWait: waiting);
    if (_unreachableTicks > 0) {
      _unreachableTicks--;
    } else {
      unawaited(_syncNetwork());
    }
    // Rejeu automatique : arrêté par un 401 ou un 403, suspendu pendant un `Retry-After`.
    if (current.acceptPending &&
        !current.offline &&
        current.phase == OfferPhase.offered &&
        !waiting &&
        !_replayHalted) {
      if (_replayTicks > 0) {
        _replayTicks--;
      } else {
        _replayTicks = _replayEveryTicks;
        // Même clé : le cœur rend la course si l'acceptation avait réussi.
        unawaited(_acceptNow());
      }
    }
  }

  /// Aligne l'indicateur « sans réseau » sur l'état du réseau du téléphone.
  Future<void> _syncNetwork() async {
    if (_syncing) return;
    _syncing = true;
    final int generation = _generation;
    try {
      bool online;
      try {
        online = await ref.read(networkStatusProvider).isOnline;
      } on Object {
        // État du réseau illisible : on ne bloque pas le chauffeur.
        online = true;
      }
      if (!_current(generation)) return;
      final OfferState current = state;
      if (current.phase != OfferPhase.offered) return;
      if (current.offline == !online) return;
      state = current.copyWith(offline: !online);
    } finally {
      _syncing = false;
    }
  }

  /// « Accepter ». Sans effet si la proposition n'est pas ouverte, sans réseau, si le
  /// cœur a dit que le chauffeur n'est plus disponible, ou si un envoi est en cours.
  Future<void> accept() async {
    if (!state.canAccept) return;
    // Geste du chauffeur (« Accepter » ou « Vérifier ») : il relance un rejeu arrêté.
    _replayHalted = false;
    await _answer(OfferGesture.accept);
  }

  /// Rejeu automatique de l'acceptation en suspens, avec la même clé.
  Future<void> _acceptNow() async {
    if (!state.canAccept) return;
    await _answer(OfferGesture.accept);
  }

  /// « Refuser ». Sans effet si la proposition n'est pas ouverte, sans réseau ou si
  /// un envoi est en cours.
  Future<void> decline() async {
    if (!state.canDecline) return;
    await _answer(OfferGesture.decline);
  }

  String _keyFor(OfferGesture gesture) {
    if (gesture == OfferGesture.accept) return _acceptKey ??= IdempotencyKey.generate();
    return _declineKey ??= IdempotencyKey.generate();
  }

  void _forgetKey(OfferGesture gesture) {
    if (gesture == OfferGesture.accept) {
      _acceptKey = null;
    } else {
      _declineKey = null;
    }
  }

  Future<void> _answer(OfferGesture gesture) async {
    final OfferState before = state;
    final DispatchOffer offer = before.offer!;
    final int generation = _generation;
    // Session de l'envoi : une réponse arrivée après une fin de session ou un changement de
    // compte est écartée, même si l'invalidation du contrôleur n'a pas encore eu lieu.
    final int epoch = ref.read(offerSessionEpochProvider)();
    final String key = _keyFor(gesture);
    if (gesture == OfferGesture.accept) _acceptSending = true;
    // Posé avant tout `await` : un second appui pendant l'envoi est ignoré.
    state = before.copyWith(
      phase: OfferPhase.sending,
      gesture: gesture,
      clearFailure: before.failure != OfferFailure.driverNotAvailable,
    );
    final OfferAnswerResult result;
    try {
      result = gesture == OfferGesture.accept
          ? await _gateway.accept(offer.id, idempotencyKey: key)
          : await _gateway.decline(offer.id, idempotencyKey: key);
    } on Object {
      if (!_current(generation) || epoch != ref.read(offerSessionEpochProvider)()) return;
      _acceptSending = false;
      // Exception imprévue sur « Accepter » : le cœur a pu enregistrer l'acceptation, elle reste
      // en suspens comme après une coupure (clé gardée, pas de « délai écoulé » local).
      state = state.copyWith(
        phase: OfferPhase.offered,
        clearGesture: true,
        failure: OfferFailure.unexpected,
        acceptPending: gesture == OfferGesture.accept ? true : null,
      );
      if (gesture == OfferGesture.accept) _replayTicks = _replayEveryTicks;
      return;
    }
    // Réponse d'une session passée (fin de session, changement de compte) : écartée.
    if (!_current(generation) || epoch != ref.read(offerSessionEpochProvider)()) return;
    _acceptSending = false;
    _apply(result, gesture, offer);
  }

  void _apply(OfferAnswerResult result, OfferGesture gesture, DispatchOffer offer) {
    _applyAnswer(result, gesture, offer);
    // Proposition refusée, expirée ou retirée : une attribution reçue pendant son affichage est
    // retrouvée.
    if (state.phase == OfferPhase.declined ||
        state.phase == OfferPhase.expired ||
        state.phase == OfferPhase.unavailable) {
      _offerEnded();
    }
  }

  void _applyAnswer(OfferAnswerResult result, OfferGesture gesture, DispatchOffer offer) {
    final bool accepting = gesture == OfferGesture.accept;
    if (result is! OfferAnswerRetry) _retryUntil = null;
    if (result is OfferAnswerRefused &&
        (result.failure == OfferFailure.sessionRequired ||
            result.failure == OfferFailure.forbidden)) {
      // 401 ou 403 : pas de rejeu automatique ; seul un geste du chauffeur repart.
      _replayHalted = true;
    }
    switch (result) {
      case OfferAccepted(:final String? rideId):
        _closeOffer();
        state = state.copyWith(
          phase: OfferPhase.accepted,
          rideId: rideId ?? offer.rideId,
          acceptPending: false,
          clearGesture: true,
          clearFailure: true,
        );
      case OfferDeclined():
        _closeOffer();
        state = state.copyWith(phase: OfferPhase.declined, clearGesture: true, clearFailure: true);
      case OfferAnswerRetry(
        :final bool offline,
        :final bool inProgress,
        :final bool neverRecorded,
        :final String? traceId,
        :final Duration? retryAfter,
      ):
        // La clé est gardée : un nouvel appui sur le même geste, ou le rejeu automatique,
        // la réutilise. Une acceptation sans réponse reste « en suspens » : le cœur a pu
        // l'enregistrer. Sauf si le cœur n'a certainement rien reçu (`neverRecorded`) : pas de
        // suspens ni de rejeu automatique, un suspens déjà posé par un envoi précédent reste.
        final bool pending = accepting && !neverRecorded;
        if (pending) _replayTicks = _replayEveryTicks;
        // `Retry-After` : ni renvoi automatique ni bouton avant son terme.
        _retryUntil = retryAfter != null && retryAfter > Duration.zero
            ? _now().add(retryAfter)
            : null;
        if (offline) {
          _unreachableTicks = _unreachableHoldTicks;
          state = state.copyWith(
            phase: OfferPhase.offered,
            offline: true,
            // Rien n'est parti (`neverRecorded`) : « sans réseau », jamais « envoyée ».
            acceptPending: pending ? true : null,
            clearGesture: true,
            clearFailure: true,
          );
        } else {
          state = state.copyWith(
            phase: OfferPhase.offered,
            acceptPending: pending ? true : null,
            clearGesture: true,
            failure: inProgress ? OfferFailure.inProgress : OfferFailure.serverBusy,
            traceId: traceId,
            retryWait: _retryUntil != null,
          );
        }
      case OfferAnswerRefused(:final OfferFailure failure, :final String? traceId):
        // Rejeu d'une acceptation en suspens : seuls « chauffeur non disponible » et les cas
        // déjà traités (course rendue, délai écoulé, déjà traitée, inconnue) tranchent. Un
        // 401, un 403, un code inconnu ou une erreur interne gardent la clé ET le suspens :
        // le cœur a pu enregistrer l'acceptation, seul un rejeu réussi le dira.
        final bool keepPending =
            accepting && state.acceptPending && failure != OfferFailure.driverNotAvailable;
        // Refus définitif hors suspens : la clé de ce geste est épuisée.
        if (!keepPending) _forgetKey(gesture);
        final bool settled = accepting ? false : state.acceptPending;
        switch (failure) {
          case OfferFailure.expired:
            _closeOffer();
            state = state.copyWith(
              phase: OfferPhase.expired,
              acceptPending: false,
              clearGesture: true,
              clearFailure: true,
            );
          case OfferFailure.alreadyAnswered || OfferFailure.notFound:
            _closeOffer();
            state = state.copyWith(
              phase: OfferPhase.unavailable,
              acceptPending: false,
              clearGesture: true,
              clearFailure: true,
            );
          default:
            state = state.copyWith(
              phase: OfferPhase.offered,
              acceptPending: keepPending ? true : settled,
              clearGesture: true,
              failure: failure,
              traceId: traceId,
              retryWait: false,
            );
        }
    }
  }

  /// La proposition n'attend plus de réponse : minuterie et clés sont libérées.
  void _closeOffer() {
    _stopTimer();
    _acceptKey = null;
    _acceptSending = false;
    _declineKey = null;
    _retryUntil = null;
    _replayHalted = false;
  }
}

/// Ce que l'écran Disponible dit d'une relecture du service en échec : [failure] et [offline]
/// donnent le texte (comme un échec de lecture de la proposition), [waiting] rend « Actualiser »
/// inactif pendant un `Retry-After` du cœur.
class OfferRecoverNotice {
  const OfferRecoverNotice({
    this.failure,
    this.offline = false,
    this.traceId,
    this.waiting = false,
  });

  final OfferFailure? failure;
  final bool offline;
  final String? traceId;
  final bool waiting;

  @override
  bool operator ==(Object other) =>
      other is OfferRecoverNotice &&
      other.failure == failure &&
      other.offline == offline &&
      other.traceId == traceId &&
      other.waiting == waiting;

  @override
  int get hashCode => Object.hash(failure, offline, traceId, waiting);
}

/// Relecture du service en échec et encore due, `null` sinon. Écrite par [OfferController].
class OfferRecoverNoticeController extends Notifier<OfferRecoverNotice?> {
  @override
  OfferRecoverNotice? build() => null;

  void set(OfferRecoverNotice? notice) => state = notice;
}

final NotifierProvider<OfferRecoverNoticeController, OfferRecoverNotice?>
offerRecoverNoticeProvider =
    NotifierProvider<OfferRecoverNoticeController, OfferRecoverNotice?>(
      OfferRecoverNoticeController.new,
    );

/// Course en cours à reprendre, publiée par le service ouvert (`Shift.currentRideId`,
/// L1-RID-04) avant l'affichage de Disponible ; `null` sans reprise. Lue une fois, à la
/// construction du contrôleur, puis vidée quand la reprise est réglée. Vidée aussi à la fin de
/// session (`ServiceScopeListener`).
class OfferResumeRideId extends Notifier<String?> {
  @override
  String? build() => null;

  /// Publie [rideId] ; `null` pour vider.
  void set(String? rideId) => state = rideId;
}

final NotifierProvider<OfferResumeRideId, String?> offerResumeRideIdProvider =
    NotifierProvider<OfferResumeRideId, String?>(OfferResumeRideId.new);

/// Époque de la session (change à chaque connexion, déconnexion ou fin de session), branchée
/// par l'app sur `SessionController.sessionEpoch`. Sans session (tests de contrôleur), elle ne
/// change jamais.
final Provider<int Function()> offerSessionEpochProvider = Provider<int Function()>(
  (Ref ref) => () => 0,
);

/// Horloge du téléphone, remplaçable en test.
final Provider<DateTime Function()> offerClockProvider = Provider<DateTime Function()>(
  (Ref ref) => DateTime.now,
);

/// Fabrique de la minuterie du temps restant, remplaçable en test.
final Provider<OfferTimerFactory> offerTimerFactoryProvider = Provider<OfferTimerFactory>(
  (Ref ref) =>
      (Duration period, void Function(Timer timer) callback) => Timer.periodic(period, callback),
);

/// État de la course proposée.
final NotifierProvider<OfferController, OfferState> offerControllerProvider =
    NotifierProvider<OfferController, OfferState>(OfferController.new);
