import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../ride/ride_controller.dart';
import '../ride/ride_models.dart';
import 'hailed_gateway.dart';
import 'hailed_models.dart';
import 'hailed_state.dart';

/// État de la saisie de la destination d'une course hélée reprise (L1-RID-03).
class ResumedDropoffState {
  const ResumedDropoffState({
    this.rideId,
    this.step = DropoffStep.none,
    this.landmarks = const <Landmark>[],
    this.chosen,
    this.failure,
    this.traceId,
  });

  /// Course concernée ; `null` tant qu'aucune course n'est suivie.
  final String? rideId;

  final DropoffStep step;

  /// Repères lus (étape `choosing`).
  final List<Landmark> landmarks;

  /// Repère envoyé, ou enregistré sur le téléphone en attente du cœur ; `null` quand la
  /// destination en file a été retrouvée après un redémarrage (son nom n'est pas gardé).
  final Landmark? chosen;

  /// Raison du dernier échec (lecture des repères ou refus de la destination).
  final HailedFailure? failure;

  /// Identifiant de trace du dernier refus du cœur.
  final String? traceId;

  ResumedDropoffState copyWith({
    DropoffStep? step,
    List<Landmark>? landmarks,
    Landmark? chosen,
    bool clearChosen = false,
    HailedFailure? failure,
    String? traceId,
    bool clearFailure = false,
  }) => ResumedDropoffState(
    rideId: rideId,
    step: step ?? this.step,
    landmarks: landmarks ?? this.landmarks,
    chosen: clearChosen ? null : chosen ?? this.chosen,
    failure: clearFailure ? null : failure ?? this.failure,
    // Une référence n'appartient qu'à son échec : un nouvel échec sans référence n'hérite
    // jamais de celle du précédent.
    traceId: clearFailure
        ? null
        : failure != null
        ? traceId
        : this.traceId,
  );
}

/// Destination d'une course hélée reprise dans « En course » (`RideScreen`) après un
/// redémarrage de l'app (L1-RID-03, #661).
///
/// Une course hélée reprise est affichée par le parcours de la course, non par l'écran
/// « Course hélée » : sans destination, « Terminer la course » reçoit `422 DROPOFF_REQUIRED`.
/// Ce contrôleur reprend, pour ce cas, la saisie de l'écran « Course hélée » : mêmes repères
/// (`listLandmarks`), même envoi par la file locale (`setRideDropoff`, `Idempotency-Key`
/// générée une seule fois, donc aucun doublon au renvoi), mêmes textes.
///
/// Règles :
/// - la course affichée est toujours celle que rend le cœur : la course rendue par
///   `setRideDropoff` est fusionnée dans le parcours par `revision` ([RideController.dropoffAdded]) ;
/// - une destination restée dans la file avant le redémarrage est retrouvée ([attach]) et son
///   résultat suivi par sa clé ; « Terminer la course » touché ensuite part derrière elle (la
///   file envoie dans l'ordre de création et retient les actions qui suivent une action en
///   attente) ;
/// - un second toucher pendant la lecture, l'envoi ou l'attente n'envoie rien.
class ResumedDropoffController extends Notifier<ResumedDropoffState> {
  /// Suit le résultat de la destination restée en file, et d'elle seule.
  StreamSubscription<HailedResult>? _watch;

  /// Change à chaque ouverture : une réponse arrivée après un changement de course est
  /// ignorée.
  int _generation = 0;

  @override
  ResumedDropoffState build() {
    ref.onDispose(() => unawaited(_watch?.cancel()));
    // `invalidate` relance `build()` sur la MÊME instance : les champs privés survivent.
    _generation++;
    _watch = null;
    return const ResumedDropoffState();
  }

  // Lu à l'usage, jamais dans `build` : le socle (client d'API, file locale) peut ne pas
  // être fourni au moment où l'écran de la course observe cet état.
  HailedGateway get _gateway => ref.read(hailedGatewayProvider);

  bool _current(int generation) => ref.mounted && generation == _generation;

  /// Suit la course hélée [rideId] ouverte à l'écran : repart de zéro, puis retrouve une
  /// destination restée dans la file du téléphone (application relancée). File illisible :
  /// rien n'est affirmé, le bouton « Ajouter la destination » reste offert.
  Future<void> attach(String rideId) async {
    final int generation = ++_generation;
    _stopWatch();
    state = ResumedDropoffState(rideId: rideId);
    final String? key;
    try {
      key = await _gateway.pendingDropoffKey(rideId);
    } on Object {
      return;
    }
    if (!_current(generation) || key == null || state.step != DropoffStep.none) return;
    state = state.copyWith(step: DropoffStep.queued);
    _watchQueued(key);
  }

  /// Vrai si la liste des repères peut être (re)lue : ni lecture, ni envoi, ni attente en cours.
  bool get _canOpen =>
      state.rideId != null &&
      (state.step == DropoffStep.none ||
          state.step == DropoffStep.refused ||
          state.step == DropoffStep.loadFailed ||
          state.step == DropoffStep.choosing);

  /// « Ajouter la destination » : lit les repères et les propose. La destination est
  /// facultative et sans effet sur le prix.
  Future<void> openPicker() async {
    if (!_canOpen) return;
    final int generation = _generation;
    state = ResumedDropoffState(rideId: state.rideId, step: DropoffStep.loading);
    try {
      final List<Landmark> landmarks = await _gateway.landmarks();
      if (!_current(generation) || state.step != DropoffStep.loading) return;
      state = state.copyWith(step: DropoffStep.choosing, landmarks: landmarks);
    } on NetworkUnavailable {
      if (!_current(generation) || state.step != DropoffStep.loading) return;
      state = state.copyWith(step: DropoffStep.loadFailed, failure: HailedFailure.network);
    } on ApiProblem catch (problem) {
      if (!_current(generation) || state.step != DropoffStep.loading) return;
      state = state.copyWith(
        step: DropoffStep.loadFailed,
        failure: hailedFailureFromProblem(problem),
        traceId: problem.traceId,
      );
    } on Object {
      if (!_current(generation) || state.step != DropoffStep.loading) return;
      state = state.copyWith(step: DropoffStep.loadFailed, failure: HailedFailure.unexpected);
    }
  }

  /// « Plus tard » : referme la liste des repères sans rien envoyer.
  void close() {
    if (state.step != DropoffStep.choosing && state.step != DropoffStep.loadFailed) return;
    state = ResumedDropoffState(rideId: state.rideId);
  }

  /// Le chauffeur touche un repère : la destination part par la file locale
  /// (`setRideDropoff`). Le prix ne change pas.
  Future<void> choose(Landmark landmark) async {
    final String? rideId = state.rideId;
    if (rideId == null || state.step != DropoffStep.choosing) return;
    final int generation = _generation;
    state = state.copyWith(step: DropoffStep.sending, chosen: landmark, clearFailure: true);
    final HailedResult result;
    try {
      result = await _gateway.setDropoff(
        rideId,
        landmark,
        occurredAt: ref.read(hailedClockProvider)(),
      );
    } on Object {
      if (!_current(generation)) return;
      state = state.copyWith(
        step: DropoffStep.refused,
        clearChosen: true,
        failure: HailedFailure.unexpected,
      );
      return;
    }
    if (!_current(generation)) return;
    _apply(result);
  }

  void _apply(HailedResult result) {
    switch (result) {
      case HailedDone(:final DriverRide ride):
        _stopWatch();
        state = ResumedDropoffState(rideId: state.rideId);
        ref.read(rideControllerProvider.notifier).dropoffAdded(ride);
      case HailedQueued(:final String? idempotencyKey):
        state = state.copyWith(
          step: DropoffStep.queued,
          landmarks: const <Landmark>[],
          clearFailure: true,
        );
        _watchQueued(idempotencyKey);
        // Le refus « destination requise » est levé : « Terminer la course » part derrière la
        // destination en file.
        ref.read(rideControllerProvider.notifier).dropoffAdded();
      case HailedUnknown():
        _stopWatch();
        state = state.copyWith(
          step: DropoffStep.refused,
          clearChosen: true,
          failure: HailedFailure.unexpected,
        );
      case HailedRefused(:final HailedFailure failure, :final String? traceId):
        _stopWatch();
        state = state.copyWith(
          step: DropoffStep.refused,
          clearChosen: true,
          failure: failure,
          traceId: traceId,
        );
    }
  }

  void _watchQueued(String? idempotencyKey) {
    _stopWatch();
    if (idempotencyKey == null) return;
    _watch = _gateway.queuedOutcomes(idempotencyKey).listen(_onOutcome);
  }

  void _stopWatch() {
    unawaited(_watch?.cancel());
    _watch = null;
  }

  void _onOutcome(HailedResult result) {
    // Seule une destination restée en file attend un résultat tardif.
    if (state.step != DropoffStep.queued) return;
    _apply(result);
  }
}

/// Destination d'une course hélée reprise dans « En course ».
final NotifierProvider<ResumedDropoffController, ResumedDropoffState>
resumedDropoffControllerProvider =
    NotifierProvider<ResumedDropoffController, ResumedDropoffState>(ResumedDropoffController.new);
