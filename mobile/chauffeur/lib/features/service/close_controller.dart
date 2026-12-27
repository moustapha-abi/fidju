import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart' show ApiProblem, OutboxPendingAction;
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../hailed/hailed_controller.dart' show hailedControllerProvider;
import '../hailed/hailed_state.dart' show HailedPhase;
import '../offer/offer_controller.dart' show offerControllerProvider;
import '../offer/offer_state.dart' show OfferPhase;
import '../queue/queue_gateway.dart' show queueGatewayProvider;
import '../report/lost_report.dart';

import 'close_gateway.dart';
import 'close_state.dart';
import 'closed_recap.dart';
import 'service_controller.dart';
import 'service_state.dart';
import 'shift_gateway.dart';
import 'shift_models.dart';
import 'shift_summary.dart';

/// Parcours de fermeture du service : kilométrage de fin, envoi au cœur, puis
/// récapitulatif et fin de session sans geste du chauffeur (L1-DRV-01, ADR 0010
/// et 0012).
///
/// Règles :
/// - un relevé supérieur de plus de 300 km au dernier relevé déclenche un
///   avertissement, jamais un refus local (ADR 0060, point 2) ;
/// - « Service fermé », la remise de caisse et la déconnexion n'ont lieu que sur
///   la réponse du cœur (200 lisible, ou relecture « fermé ») : sans réponse, la
///   fermeture est seulement enregistrée sur le téléphone, derrière les actions
///   déjà en file ;
/// - un refus du cœur (course en cours, paiement Wave en attente), y compris au
///   renvoi d'une fermeture mise en file, laisse le service ouvert et le
///   chauffeur connecté : aucune fermeture n'est simulée ;
/// - le chauffeur ne saisit aucun montant de remise.
class CloseController extends Notifier<CloseState> {
  /// Relevé confirmé par « C'est bien ça » : l'avertissement n'est pas reposé.
  bool _highReadingConfirmed = false;

  /// Suit le résultat de la fermeture restée en file, et d'elle seule.
  StreamSubscription<CloseShiftResult>? _queuedWatch;

  /// Clé de la fermeture suivie.
  String? _queuedKey;

  /// Relecture du dernier relevé lancée à l'ouverture de la saisie : la validation
  /// l'attend avant de décider de l'avertissement.
  Future<void>? _readingRefresh;

  /// Avancé à chaque (re)construction : une lecture lancée sous une session précédente
  /// n'applique jamais sa réponse à la suivante, même quand `ref.mounted` est redevenu vrai.
  int _generation = 0;

  bool _current(int generation) => ref.mounted && generation == _generation;

  /// Terme du dernier `Retry-After` reçu à une lecture du récapitulatif, et délai alors demandé.
  /// Jusqu'à ce terme, aucune lecture du récapitulatif ne part ([_readBlocked]). Remis à zéro à
  /// chaque reconstruction (fin de session).
  DateTime? _readNotBefore;
  Duration _readWait = Duration.zero;

  /// Même règle que [_readNotBefore], pour la lecture du dernier relevé (autre point d'accès,
  /// terme distinct).
  DateTime? _lastReadingNotBefore;
  Duration _lastReadingWait = Duration.zero;

  @override
  CloseState build() {
    _generation++;
    _readNotBefore = null;
    _lastReadingNotBefore = null;
    // Rien du chauffeur d'avant ne survit à la reconstruction : ni son relevé confirmé,
    // ni la relecture du relevé qu'il avait lancée, ni le suivi de sa fermeture en file.
    _highReadingConfirmed = false;
    _readingRefresh = null;
    ref.watch(closeGatewayProvider);
    ref.onDispose(() {
      // `invalidate` (fin de session) exécute ce rappel tout de suite mais ne passe
      // `ref.mounted` à faux qu'à la destruction réelle, et `build` ne tourne qu'à la
      // relecture suivante : la génération avance donc ici, pour qu'une réponse arrivée
      // entre l'invalidation et la reconstruction soit déjà tenue pour tardive.
      _generation++;
      unawaited(_queuedWatch?.cancel());
      _queuedWatch = null;
      _queuedKey = null;
    });
    // La fermeture qui s'achève, s'annule ou se met de côté relance le solde d'un service fermé
    // ailleurs qui l'attendait (`ServiceController.retrySettle`).
    listenSelf((CloseState? previous, CloseState next) {
      if (previous != null &&
          (previous.phase != next.phase || previous.queuedAside != next.queuedAside) &&
          ref.exists(serviceControllerProvider)) {
        ref.read(serviceControllerProvider.notifier).retrySettle();
      }
      // Fermeture du service enregistrée ou acceptée : l'avis d'un signalement resté sans
      // suite est effacé (L1-SAF-02, proposition 66).
      if (next.phase == ClosePhase.closed || next.phase == ClosePhase.queued) {
        ref.read(lostReportProvider.notifier).clear();
      }
    });
    return const CloseState();
  }

  CloseGateway get _gateway => ref.read(closeGatewayProvider);

  /// Le cœur a-t-il demandé d'attendre avant de relire un récapitulatif ? Le délai restant ne
  /// dépasse jamais le délai demandé (horloge reculée).
  bool get _readBlocked {
    final DateTime? until = _readNotBefore;
    if (until == null) return false;
    final Duration left = until.difference(ref.read(serviceClockProvider)());
    if (left > Duration.zero && left <= _readWait) return true;
    _readNotBefore = null;
    return false;
  }

  /// Note le `Retry-After` d'une lecture du récapitulatif refusée (positif seulement : nul,
  /// négatif ou absent, il ne change rien).
  void _noteReadProblem(ApiProblem problem) {
    final Duration? wait = problem.retryAfter;
    if (wait == null || wait <= Duration.zero) return;
    _readWait = wait;
    _readNotBefore = ref.read(serviceClockProvider)().add(wait);
  }

  /// Le cœur a-t-il demandé d'attendre avant de relire le dernier relevé ? Le délai restant ne
  /// dépasse jamais le délai demandé (horloge reculée).
  bool get _lastReadingBlocked {
    final DateTime? until = _lastReadingNotBefore;
    if (until == null) return false;
    final Duration left = until.difference(ref.read(serviceClockProvider)());
    if (left > Duration.zero && left <= _lastReadingWait) return true;
    _lastReadingNotBefore = null;
    return false;
  }

  /// Note le `Retry-After` d'une lecture du dernier relevé refusée (positif seulement).
  void _noteLastReadingProblem(ApiProblem problem) {
    final Duration? wait = problem.retryAfter;
    if (wait == null || wait <= Duration.zero) return;
    _lastReadingWait = wait;
    _lastReadingNotBefore = ref.read(serviceClockProvider)().add(wait);
  }

  /// Reprend une fermeture restée en file avant un redémarrage : appelée quand
  /// l'écran « Disponible » s'affiche. Sans effet si une fermeture est en cours.
  Future<void> attach(Shift shift) async {
    // Fermeture en file déjà connue : le chauffeur est revenu au service exprès.
    if (state.phase != ClosePhase.idle || state.queuedAside) return;
    final int generation = _generation;
    String? key;
    try {
      key = await _gateway.pendingCloseKey(shift.id);
    } on Object {
      // File illisible : l'écran « Disponible » reste proposé.
      return;
    }
    if (!_current(generation) || state.phase != ClosePhase.idle || state.queuedAside) return;
    if (key == null) {
      // Aucune clé en file ne prouve pas qu'aucune fermeture n'a eu lieu : la file a
      // pu rejouer la fermeture (et publier son résultat) avant tout abonnement.
      await _reconcileClosed(shift);
      return;
    }
    state = state.copyWith(phase: ClosePhase.queued, shift: shift, clearFailure: true);
    _watchQueued(key);
  }

  /// Fermeture du service [shiftId] qui était en file au démarrage alors que le
  /// cœur ne rend plus aucun service ouvert (`getCurrentShift` : 204) : le renvoi a
  /// pu aboutir avant la lecture du service. Le récapitulatif du service est relu ;
  /// s'il est fermé (et c'est bien ce service), même chemin que le succès :
  /// récapitulatif et fin de session. Sinon, ou sans lecture possible, rien ne change.
  Future<void> settleQueuedAtStart(String shiftId) async {
    final int generation = _generation;
    if (state.phase != ClosePhase.idle || state.queuedAside || _readBlocked) return;
    final ShiftSummary? summary;
    try {
      summary = await _gateway.readSummary(shiftId);
    } on ApiProblem catch (problem) {
      if (_current(generation)) _noteReadProblem(problem);
      return;
    } on Object {
      // Coupure ou refus : rien de nouveau, rien n'est affirmé.
      return;
    }
    if (!_current(generation) || state.phase != ClosePhase.idle || state.queuedAside) return;
    if (summary == null || !summary.closed || summary.shiftId != shiftId) return;
    // Fermé par le cœur (peut-être par le gestionnaire) : la file peut garder des encaissements.
    final bool nothingWaiting = await _noActionWaiting(shiftId);
    if (!_current(generation) || state.phase != ClosePhase.idle || state.queuedAside) return;
    if (!nothingWaiting) {
      final Shift? closedShift = _closedShiftOf(summary);
      if (closedShift != null) {
        _settleLater(closedShift);
      } else {
        _keepToSettle(shiftId);
      }
      return;
    }
    _showClosed(summary);
  }

  /// Démarrage hors réseau : le service n'a pas pu être relu, mais une fermeture du
  /// compte courant attend dans la file pour [shiftId]. Affiche l'attente « Fermeture
  /// enregistrée sur le téléphone » et suit le résultat de cette clé, comme pour une
  /// fermeture mise en file normalement. Rend vrai si cette attente est affichée ;
  /// faux si plus rien n'attend (le chauffeur retrouve alors l'accueil).
  Future<bool> resumeQueuedAtStart(String shiftId) async {
    if (state.phase == ClosePhase.queued) return true;
    if (state.phase != ClosePhase.idle || state.queuedAside) return false;
    final int generation = _generation;
    String? key;
    try {
      key = await _gateway.pendingCloseKey(shiftId);
    } on Object {
      // File illisible : rien n'est affirmé.
      return false;
    }
    if (!_current(generation) || state.phase != ClosePhase.idle || state.queuedAside) return false;
    if (key == null) return false;
    state = state.copyWith(phase: ClosePhase.queued, queuedShiftId: shiftId, clearFailure: true);
    _watchQueued(key);
    return true;
  }

  /// Relit le service quand aucune fermeture n'est en file : si le cœur l'a fermé
  /// (fermeture rejouée pendant le chargement), même chemin que le succès.
  Future<void> _reconcileClosed(Shift shift) async {
    final int generation = _generation;
    if (_readBlocked) return;
    final ShiftSummary? summary;
    try {
      summary = await _gateway.readSummary(shift.id);
    } on ApiProblem catch (problem) {
      if (_current(generation)) _noteReadProblem(problem);
      return;
    } on Object {
      // Coupure ou refus : rien de nouveau, l'écran « Disponible » reste proposé.
      return;
    }
    if (!_current(generation) || state.phase != ClosePhase.idle || state.queuedAside) return;
    if (summary == null || !summary.closed || summary.shiftId != shift.id) return;
    final bool nothingWaiting = await _noActionWaiting(shift.id);
    if (!_current(generation) || state.phase != ClosePhase.idle || state.queuedAside) return;
    if (!nothingWaiting) {
      _settleLater(shift);
      return;
    }
    state = state.copyWith(shift: shift, clearFailure: true);
    _showClosed(summary);
  }

  /// Relit le dernier relevé du véhicule pour la saisie de fin. En cas d'échec, le
  /// kilométrage de début reste la référence et la saisie n'est jamais bloquée.
  /// Pendant un `Retry-After`, rien n'est lu.
  Future<void> _loadLastReading(Shift shift) async {
    final int generation = _generation;
    if (_lastReadingBlocked) return;
    final int? last;
    try {
      last = await _gateway.readLastOdometerKm();
    } on ApiProblem catch (problem) {
      if (_current(generation)) _noteLastReadingProblem(problem);
      return;
    } on Object {
      return;
    }
    if (!_current(generation) || last == null || state.shift?.id != shift.id) return;
    if (state.phase != ClosePhase.odometer && state.phase != ClosePhase.odometerWarning) return;
    state = state.copyWith(lastReadingKm: last);
  }

  /// « Fermer mon service » : ouvre la saisie du kilométrage de fin.
  void start(Shift shift) {
    if (state.phase != ClosePhase.idle && state.phase != ClosePhase.expired) return;
    if (state.queuedAside) {
      // Une fermeture attend déjà dans la file : jamais une seconde, on rouvre l'attente.
      state = state.copyWith(phase: ClosePhase.queued, clearFailure: true);
      return;
    }
    _highReadingConfirmed = false;
    state = CloseState(phase: ClosePhase.odometer, shift: shift);
    _readingRefresh = _loadLastReading(shift);
  }

  /// Retour au service (rien n'est envoyé).
  void cancel() {
    const Set<ClosePhase> cancellable = <ClosePhase>{
      ClosePhase.odometer,
      ClosePhase.odometerWarning,
      ClosePhase.refused,
      ClosePhase.expired,
    };
    if (!cancellable.contains(state.phase)) return;
    // Sans service lu (fermeture reprise hors réseau), l'accueil ne sait pas si le
    // service est ouvert : il est relu avant toute proposition d'ouverture.
    final bool serviceUnknown = state.shift == null;
    state = const CloseState();
    if (serviceUnknown) unawaited(ref.read(serviceControllerProvider.notifier).reload());
  }

  /// « Revenir au service » depuis l'attente : la fermeture reste dans la file du
  /// téléphone et son résultat est toujours suivi ; rien n'est annulé ni envoyé.
  void backToService() {
    if (state.phase != ClosePhase.queued) return;
    // Sans service lu, l'accueil proposerait une ouverture : le retour est refusé.
    if (state.shift == null) return;
    state = state.copyWith(phase: ClosePhase.idle, queuedAside: true);
  }

  /// Ajoute un chiffre au relevé saisi.
  void typeDigit(String digit) {
    if (state.phase != ClosePhase.odometer) return;
    if (digit.length != 1 || !'0123456789'.contains(digit)) return;
    if (state.odometerDigits.length >= odometerMaxDigits) return;
    // Pas de zéros de tête : « 0 » seul reste « 0 », « 07 » devient « 7 ».
    final String next = state.odometerDigits == '0' ? digit : '${state.odometerDigits}$digit';
    state = state.copyWith(odometerDigits: next, clearFailure: true);
    _highReadingConfirmed = false;
  }

  /// Efface le dernier chiffre.
  void eraseDigit() {
    if (state.phase != ClosePhase.odometer || state.odometerDigits.isEmpty) return;
    state = state.copyWith(
      odometerDigits: state.odometerDigits.substring(0, state.odometerDigits.length - 1),
      clearFailure: true,
    );
    _highReadingConfirmed = false;
  }

  /// « Valider le kilométrage » : avertit si l'écart est élevé, sinon envoie.
  Future<void> validateOdometer() async {
    if (state.phase != ClosePhase.odometer) return;
    if (state.odometerKm == null) {
      state = state.copyWith(failure: CloseFailure.odometerMissing);
      return;
    }
    // La relecture du dernier relevé finit avant toute décision d'avertir ; elle
    // ne lève jamais (repli sur le kilométrage de début en cas d'échec). Le
    // chauffeur peut avoir quitté la saisie ou effacé le relevé pendant l'attente.
    final int generation = _generation;
    final Future<void>? reading = _readingRefresh;
    if (reading != null) {
      await reading;
      if (!_current(generation) || state.phase != ClosePhase.odometer) return;
      if (state.odometerKm == null) {
        state = state.copyWith(failure: CloseFailure.odometerMissing);
        return;
      }
    }
    if (state.odometerIsHigh && !_highReadingConfirmed) {
      state = state.copyWith(phase: ClosePhase.odometerWarning, clearFailure: true);
      return;
    }
    await _submit();
  }

  /// « Corriger » : retour à la saisie, relevé conservé.
  void correctOdometer() {
    if (state.phase != ClosePhase.odometerWarning) return;
    state = state.copyWith(phase: ClosePhase.odometer, clearFailure: true);
  }

  /// « C'est bien ça » : le chauffeur confirme le relevé élevé, il est envoyé.
  Future<void> confirmHighOdometer() async {
    if (state.phase != ClosePhase.odometerWarning) return;
    _highReadingConfirmed = true;
    state = state.copyWith(phase: ClosePhase.odometer);
    await _submit();
  }

  Future<void> _submit() async {
    final Shift? shift = state.shift;
    final int? km = state.odometerKm;
    if (shift == null || km == null || state.phase == ClosePhase.sending) return;
    state = state.copyWith(phase: ClosePhase.sending, clearFailure: true);
    // Réponse tardive : si la session a fini, ou si un autre chauffeur s'est connecté
    // avant elle, elle n'est appliquée ni à son écran ni à son état, et surtout ne
    // lance ni récapitulatif ni fin de session pour le chauffeur suivant. L'action n'est
    // pas touchée ici : gardée sous le compte qui l'a envoyée si la session expire ;
    // supprimée à la déconnexion volontaire et après 72 heures (ADR 0014, point 7).
    final int generation = _generation;
    final CloseShiftResult result;
    try {
      result = await _gateway.closeShift(
        shiftId: shift.id,
        endOdometerKm: km,
        occurredAt: ref.read(serviceClockProvider)(),
      );
    } on Object {
      if (!_current(generation)) return;
      // Erreur interne : la fermeture a pu être mise en file, on n'affirme rien.
      state = state.copyWith(phase: ClosePhase.uncertain, clearFailure: true);
      return;
    }
    if (!_current(generation)) return;
    _apply(result, replayed: false);
  }

  /// Suit le résultat de la fermeture restée en file sous [idempotencyKey].
  void _watchQueued(String? idempotencyKey) {
    unawaited(_queuedWatch?.cancel());
    _queuedKey = idempotencyKey;
    _queuedWatch = idempotencyKey == null
        ? null
        : _gateway.queuedOutcomes(idempotencyKey, state.shiftId ?? '').listen(_onQueuedOutcome);
  }

  void _stopWatch() {
    unawaited(_queuedWatch?.cancel());
    _queuedWatch = null;
    _queuedKey = null;
  }

  void _onQueuedOutcome(CloseShiftResult result) {
    // Seule une fermeture restée en file attend un résultat tardif.
    if (!_waiting && !state.queuedAside) return;
    _stopWatch();
    _apply(result, replayed: true);
  }

  void _apply(CloseShiftResult result, {required bool replayed}) {
    switch (result) {
      case ShiftClosed(:final ShiftSummary summary):
        _showClosed(summary);
      case CloseQueued(:final String? idempotencyKey):
        state = state.copyWith(phase: ClosePhase.queued, clearFailure: true);
        _watchQueued(idempotencyKey);
      case CloseUnknown():
        state = state.copyWith(phase: ClosePhase.uncertain, clearFailure: true);
      case CloseRefused(failure: CloseFailure.shiftAlreadyClosed):
        // Le service est déjà fermé (par le gestionnaire, par exemple) : ce n'est pas un échec de la
        // fermeture. Le service est relu, une fois ; l'écran ne dit rien d'ici là.
        unawaited(_settleAlreadyClosed());
      case CloseRefused(
        :final CloseFailure failure,
        :final String? traceId,
        :final List<PendingWaveRide> pendingWaveRides,
      ):
        // Un relevé trop bas se corrige sur la saisie ; les autres refus ont leur écran.
        // Au renvoi, le chauffeur n'est plus sur la saisie : le refus a son écran.
        final bool backToOdometer = failure == CloseFailure.odometerInvalid && !replayed;
        state = state.copyWith(
          phase: backToOdometer ? ClosePhase.odometer : ClosePhase.refused,
          failure: failure,
          traceId: traceId,
          refusedOnReplay: replayed,
          pendingWaveRides: pendingWaveRides,
        );
    }
  }

  /// `409 NO_OPEN_SHIFT` : le service est déjà fermé (par le gestionnaire, par exemple). Ce n'est pas
  /// un échec de la fermeture : le récapitulatif du service est relu, et s'il est fermé le chemin est
  /// celui d'un succès (récapitulatif puis fin de session, ADR 0010), sous réserve de [_noActionWaiting].
  /// - lecture impossible, ou service pas fermé selon le récapitulatif : état « incertain », rien n'est
  ///   affirmé, « Actualiser » tranche ;
  /// - service fermé mais une action attend dans la file : la session n'est PAS terminée (la fin de
  ///   session supprimerait cette action), l'accueil relit le service et dit « Hors service ».
  Future<void> _settleAlreadyClosed() async {
    final int generation = _generation;
    final String? shiftId = state.shiftId;
    final ShiftSummary? summary = shiftId == null ? null : await _readClosedSummary(shiftId);
    if (!_current(generation)) return;
    if (summary == null) {
      state = state.copyWith(phase: ClosePhase.uncertain, clearFailure: true);
      // Le cœur a dit « aucun service ouvert » : si l'app redémarre avant la lecture, la session ne reste pas ouverte.
      if (shiftId != null) _keepToSettle(shiftId);
      return;
    }
    final bool nothingWaiting = await _noActionWaiting(summary.shiftId);
    if (!_current(generation)) return;
    if (nothingWaiting) {
      _showClosed(summary);
      return;
    }
    // Une action attend : le service est à solder, la session se terminera quand la file sera vide.
    final Shift? closedShift = state.shift;
    if (closedShift != null && ref.exists(serviceControllerProvider)) {
      _settleLater(closedShift);
      return;
    }
    // Sans service lu (fermeture reprise hors réseau) : l'accueil le solde, la session reste le temps de l'envoi.
    _stopWatch();
    state = const CloseState();
    _keepToSettle(summary.shiftId);
  }

  void _keepToSettle(String shiftId) {
    if (ref.exists(serviceControllerProvider)) {
      ref.read(serviceControllerProvider.notifier).markShiftToSettle(shiftId);
    }
  }

  /// Service fermé décrit par son récapitulatif, sans service lu (démarrage) : le véhicule est celui du
  /// téléphone, le cœur ne rendant au chauffeur que les services de ce véhicule. `null` s'il manque.
  Shift? _closedShiftOf(ShiftSummary summary) {
    if (!ref.exists(serviceControllerProvider)) return null;
    final VehicleInfo? vehicle = ref.read(serviceControllerProvider).context.tablet.vehicle;
    final int? startKm = summary.startOdometerKm;
    if (vehicle == null || startKm == null) return null;
    return Shift(id: summary.shiftId, startedAt: summary.startedAt, vehicle: vehicle, startOdometerKm: startKm);
  }

  /// [shift] est fermé selon son récapitulatif, mais une action attend dans la file : la mesure des
  /// positions s'arrête tout de suite (ADR 0065) et le service est mis « à solder » ; la session se
  /// terminera quand la file sera vide (`ServiceController.markClosedElsewhere`).
  void _settleLater(Shift shift) {
    if (!ref.exists(serviceControllerProvider)) return;
    _stopWatch();
    state = const CloseState();
    ref.read(serviceControllerProvider.notifier).markClosedElsewhere(shift);
  }

  /// Le cœur a dit, par une lecture réussie, qu'aucun service n'est ouvert pour [shiftId] (fermé ailleurs,
  /// par le gestionnaire par exemple) : relit le récapitulatif et, s'il est fermé, suit le chemin d'un
  /// succès (récapitulatif puis fin de session, ADR 0010). Appelée par [ServiceController] à chaque
  /// événement utile (voir `shiftToSettleId`). Le résultat dit s'il reste quelque chose à faire
  /// ([SettleOutcome]) : attendre une course ou un paiement à l'écran (le chauffeur n'est pas coupé), une
  /// fermeture en cours (saisie du kilométrage de fin comprise), une action dans la file (la fin de session
  /// la supprimerait, ADR 0014 point 4 : d'abord l'envoi, puis la fin), ou réessayer un récapitulatif
  /// illisible. Seule une lecture qui dit le service pas fermé met fin à l'essai. Juste avant d'afficher
  /// le récapitulatif, le service est revérifié : « Hors service » et le même service, sinon une
  /// réponse lente d'un service désormais ancien mettrait fin à la session d'un service neuf. [shift] est le
  /// service lu, s'il l'a été (absent après un redémarrage : le récapitulatif suffit).
  Future<SettleOutcome> settleClosedElsewhere(String shiftId, {Shift? shift}) async {
    final int generation = _generation;
    SettleOutcome? blocked() {
      if (!_current(generation) || state.phase == ClosePhase.closed) return SettleOutcome.done;
      if (state.phase != ClosePhase.idle || state.queuedAside) return SettleOutcome.waitingClose;
      if (driverRideOnScreen(ref)) return SettleOutcome.waitingRide;
      return null;
    }

    SettleOutcome? stop = blocked();
    if (stop != null) return stop;
    if (!await _noActionWaiting(shiftId)) return blocked() ?? SettleOutcome.waitingQueue;
    stop = blocked();
    if (stop != null) return stop;
    final ({ShiftSummary? summary, bool unreadable}) read = await _readSummary(shiftId);
    stop = blocked();
    if (stop != null) return stop;
    if (read.unreadable) return SettleOutcome.unreadable;
    final ShiftSummary? summary = read.summary;
    if (summary == null) return SettleOutcome.done;
    if (!await _noActionWaiting(shiftId)) return blocked() ?? SettleOutcome.waitingQueue;
    stop = blocked();
    if (stop != null) return stop;
    if (!_serviceStillToSettle(shiftId)) {
      // Le service est en cours de relecture (« Actualiser », retour du réseau) ou sa lecture a échoué : il
      // reste à solder, et la fin de la lecture relance l'essai. Jamais « soldé » (la trace serait effacée).
      return _serviceBeingRead() ? SettleOutcome.waitingClose : SettleOutcome.done;
    }
    state = state.copyWith(shift: shift, clearFailure: true);
    _showClosed(summary);
    return SettleOutcome.done;
  }

  /// Le service est en cours de lecture ou sa lecture a échoué : l'accueil n'est pas dans un état qui dise
  /// que ce service n'est plus à solder.
  bool _serviceBeingRead() {
    if (!ref.exists(serviceControllerProvider)) return false;
    final ServicePhase phase = ref.read(serviceControllerProvider).phase;
    return phase == ServicePhase.loading || phase == ServicePhase.loadFailed;
  }

  /// L'accueil est « Hors service » sans service, et c'est bien [shiftId] qui reste à solder.
  bool _serviceStillToSettle(String shiftId) {
    if (!ref.exists(serviceControllerProvider)) return false;
    final ServiceState service = ref.read(serviceControllerProvider);
    return service.phase == ServicePhase.offDuty &&
        service.shift == null &&
        ref.read(serviceControllerProvider.notifier).shiftToSettleId == shiftId;
  }

  /// Récapitulatif de [shiftId] s'il est lisible, concerne ce service et le dit fermé ; `null` sinon
  /// (coupure, refus du cœur, service pas fermé).
  Future<ShiftSummary?> _readClosedSummary(String shiftId) async => (await _readSummary(shiftId)).summary;

  /// Lit le récapitulatif de [shiftId] : [summary] s'il est lu, concerne ce service et le dit fermé ;
  /// sinon `null`, avec [unreadable] faux seulement si un récapitulatif lisible de ce service le dit pas
  /// fermé. Une coupure, un refus du cœur, une réponse mal formée ou d'un autre service (`null` de
  /// [CloseGateway.readSummary]) ne disent rien du service : [unreadable] est vrai. Pendant un
  /// `Retry-After`, rien n'est lu : [unreadable] est vrai.
  Future<({ShiftSummary? summary, bool unreadable})> _readSummary(String shiftId) async {
    if (_readBlocked) return (summary: null, unreadable: true);
    final int generation = _generation;
    try {
      final ShiftSummary? summary = await _gateway.readSummary(shiftId);
      if (summary == null || summary.shiftId != shiftId) return (summary: null, unreadable: true);
      return (summary: summary.closed ? summary : null, unreadable: false);
    } on ApiProblem catch (problem) {
      if (_current(generation)) _noteReadProblem(problem);
      return (summary: null, unreadable: true);
    } on Object {
      return (summary: null, unreadable: true);
    }
  }

  /// Vrai si la file locale du compte courant ne garde aucune action (encaissement, fin de course,
  /// alerte…) autre que la fermeture de [shiftId] elle-même, qui n'empêche pas la fin. La fin de
  /// session supprime la file (`OutboxRepository.onUserChanged`) : elle n'a pas lieu tant qu'une action
  /// attend, et une file illisible ne prouve rien. Garde commune à tout chemin qui lit un récapitulatif
  /// fermé que ce téléphone n'a pas fermé lui-même en direct.
  Future<bool> _noActionWaiting(String shiftId) async {
    try {
      final List<OutboxPendingAction> pending = await ref.read(queueGatewayProvider).watchPending().first;
      final String ownClose = closeShiftPath(shiftId);
      return pending.every((OutboxPendingAction action) => action.path == ownClose);
    } on Object {
      return false;
    }
  }

  /// « Actualiser » : relit le service. Une fermeture déjà acceptée est retrouvée
  /// par son récapitulatif ; sinon l'attente reste affichée. La file est lue avant
  /// le cœur : une action déjà partie (donc acceptée) est alors retrouvée par la
  /// lecture du service, et une action disparue sans résultat n'est jamais
  /// confondue avec elle. Sans effet pendant un `Retry-After` du récapitulatif :
  /// l'attente reste affichée.
  Future<void> reload() async {
    final int generation = _generation;
    if (state.phase != ClosePhase.queued && state.phase != ClosePhase.uncertain) return;
    final String? shiftId = state.shiftId;
    if (shiftId == null) return;
    try {
      String? pending;
      try {
        pending = await _gateway.pendingCloseKey(shiftId);
      } on Object {
        // File illisible : sans cette lecture, rien n'est tranché.
        return;
      }
      if (!_current(generation) || !_waiting || _readBlocked) return;
      final ShiftSummary? summary = await _gateway.readSummary(shiftId);
      if (!_current(generation) || !_waiting || summary == null) return;
      if (summary.closed) {
        final bool nothingWaiting = await _noActionWaiting(shiftId);
        if (!_current(generation) || !_waiting) return;
        if (nothingWaiting) {
          _showClosed(summary);
          return;
        }
        // Une action en file (encaissement…) serait supprimée par la fin de session : le service est
        // à solder. Sans service lu (reprise hors réseau), l'attente reste affichée.
        final Shift? closedShift = state.shift;
        if (closedShift != null) _settleLater(closedShift);
      } else if (pending != null) {
        // Toujours ouvert et toujours en file : la fermeture attend son tour.
        state = state.copyWith(phase: ClosePhase.queued, clearFailure: true);
        if (pending != _queuedKey) _watchQueued(pending);
      } else {
        // Ouvert, et plus rien en file (purgée après 72 h hors réseau) : aucun
        // résultat ne viendra. On n'affirme pas qu'elle sera renvoyée.
        _stopWatch();
        if (state.shift == null) {
          // Fermeture reprise hors réseau, sans service lu : pas d'écran de reprise
          // possible, l'accueil relit le service.
          state = const CloseState();
          unawaited(ref.read(serviceControllerProvider.notifier).reload());
        } else {
          state = state.copyWith(phase: ClosePhase.expired, clearFailure: true);
        }
      }
    } on ApiProblem catch (problem) {
      // L'attente reste affichée.
      if (_current(generation)) _noteReadProblem(problem);
    } on Object {
      // Coupure ou refus de la lecture : rien de nouveau, l'attente reste affichée.
    }
  }

  /// Le cœur a accepté la fermeture : le récapitulatif est montré et la session du
  /// chauffeur prend fin tout de suite (contrat `closeShift`, ADR 0010), sans
  /// attendre un geste. Le récapitulatif vit dans `closedRecapProvider`, que la fin
  /// de session ne vide pas.
  void _showClosed(ShiftSummary summary) {
    _stopWatch();
    final Shift? shift = state.shift;
    final int? enteredKm = state.odometerKm;
    state = state.copyWith(phase: ClosePhase.closed, summary: summary, clearFailure: true);
    // Le notifier est lu avant la fin de session, qui invalide ce contrôleur.
    final ClosedRecapController recap = ref.read(closedRecapProvider.notifier);
    unawaited(
      recap.begin(
        ClosedRecap(
          summary: summary,
          vehicle: shift?.vehicle,
          startOdometerKm: summary.startOdometerKm ?? shift?.startOdometerKm,
          endOdometerKm: summary.endOdometerKm ?? enteredKm,
        ),
      ),
    );
  }

  bool get _waiting => state.phase == ClosePhase.queued || state.phase == ClosePhase.uncertain;
}

/// État du parcours de fermeture du service.
final NotifierProvider<CloseController, CloseState> closeControllerProvider =
    NotifierProvider<CloseController, CloseState>(CloseController.new);

/// Une course (hélée, proposée ou ouverte, y compris le refus qui la remplace à l'écran) ou son paiement
/// est à l'écran : le chauffeur n'est pas coupé tant qu'elle y est.
bool driverRideOnScreen(Ref ref) {
  if (ref.exists(hailedControllerProvider) && ref.read(hailedControllerProvider).phase != HailedPhase.idle) {
    return true;
  }
  if (!ref.exists(offerControllerProvider)) return false;
  return switch (ref.read(offerControllerProvider).phase) {
    OfferPhase.offered || OfferPhase.sending || OfferPhase.accepted => true,
    _ => false,
  };
}
