import 'close_gateway.dart';
import 'service_state.dart';
import 'shift_models.dart';
import 'shift_summary.dart';

/// Écran affiché par le parcours de fermeture du service.
enum ClosePhase {
  /// Aucune fermeture en cours : l'écran « Disponible » est affiché.
  idle,

  /// Saisie du kilométrage de fin.
  odometer,

  /// Avertissement d'un relevé supérieur de plus de 300 km au dernier (ADR 0060, point 2).
  odometerWarning,

  /// Envoi de la fermeture au cœur.
  sending,

  /// Fermeture enregistrée sur le téléphone, pas encore acceptée par le cœur :
  /// le service reste ouvert.
  queued,

  /// La fermeture enregistrée sur le téléphone a quitté la file sans être envoyée
  /// (gardée trop longtemps hors réseau) et le service est resté ouvert.
  expired,

  /// État inconnu : la réponse est illisible ou une erreur interne est survenue,
  /// la fermeture a pu partir. Seule « Actualiser » (relecture) tranche.
  uncertain,

  /// Le cœur a refusé la fermeture : le service reste ouvert, le chauffeur reste
  /// connecté.
  refused,

  /// Le cœur a fermé le service : le récapitulatif et la fin de session passent
  /// par `ClosedRecapController` (la session se termine sans geste du chauffeur).
  closed,
}

/// État du parcours de fermeture du service.
class CloseState {
  const CloseState({
    this.phase = ClosePhase.idle,
    this.shift,
    this.odometerDigits = '',
    this.failure,
    this.traceId,
    this.refusedOnReplay = false,
    this.summary,
    this.queuedAside = false,
    this.lastReadingKm,
    this.queuedShiftId,
    this.pendingWaveRides = const <PendingWaveRide>[],
  });

  final ClosePhase phase;

  /// Service ouvert que le chauffeur ferme.
  final Shift? shift;

  /// Service dont la fermeture attend dans la file au démarrage, quand le service
  /// n'a pas pu être relu (hors réseau) : seul son identifiant est connu.
  final String? queuedShiftId;

  /// Identifiant du service concerné : le service lu, sinon celui de la file.
  String? get shiftId => shift?.id ?? queuedShiftId;

  /// Chiffres saisis, sans espace.
  final String odometerDigits;

  /// Raison du dernier refus ou échec à afficher.
  final CloseFailure? failure;

  /// Identifiant de trace du dernier refus du cœur.
  final String? traceId;

  /// Courses désignées par le dernier refus `WAVE_PAYMENT_PENDING` ; vide sinon.
  final List<PendingWaveRide> pendingWaveRides;

  /// Course à encaisser en espèces depuis l'écran de refus : seulement quand le refus
  /// `WAVE_PAYMENT_PENDING` en désigne EXACTEMENT UNE. Avec plusieurs courses, ou sans
  /// liste, rien n'est proposé (question ouverte de l'issue #583 : ce qui identifie
  /// chaque course à l'écran).
  PendingWaveRide? get cashableWaveRide =>
      failure == CloseFailure.wavePaymentPending && pendingWaveRides.length == 1
      ? pendingWaveRides.single
      : null;

  /// Vrai quand le refus est arrivé au renvoi d'une fermeture mise en file (et
  /// non à la demande directe) : le texte le dit.
  final bool refusedOnReplay;

  /// Récapitulatif rendu par le cœur à la fermeture.
  final ShiftSummary? summary;

  /// Vrai quand le chauffeur est revenu à l'écran « Disponible » alors que la
  /// fermeture reste en file sur le téléphone : aucune seconde fermeture n'est
  /// proposée, « Fermer mon service » rouvre l'attente.
  final bool queuedAside;

  /// Dernier relevé valide du véhicule, relu au cœur à l'ouverture de la saisie
  /// (`lastOdometerKm`, contrat `getTabletReportingConfig`) ; `null` tant qu'il
  /// n'est pas relu ou si la relecture échoue.
  final int? lastReadingKm;

  /// Kilométrage de début du service, gardé à part pour le récapitulatif et comme
  /// repli quand le dernier relevé n'est pas relu.
  int? get startKm => shift?.startOdometerKm;

  /// Vrai quand la référence vient de la relecture du dernier relevé.
  bool get referenceIsLastReading => lastReadingKm != null;

  /// Relevé de référence de l'avertissement et de la borne du refus
  /// `422 ODOMETER_INVALID` : le dernier relevé relu, sinon le kilométrage de
  /// début du service (repli).
  int? get referenceKm => lastReadingKm ?? startKm;

  /// Borne que le cœur oppose au relevé de fin (`422 ODOMETER_INVALID`) : la plus
  /// grande des bornes connues, kilométrage de début du service et dernier relevé
  /// relu. Un dernier relevé inférieur au début ne l'emporte donc jamais.
  int? get refusalBoundKm {
    final int? last = lastReadingKm;
    final int? start = startKm;
    if (last == null) return start;
    if (start == null) return last;
    return last >= start ? last : start;
  }

  /// Vrai quand la borne du refus est le dernier relevé relu (et non le début).
  bool get refusalBoundIsLastReading {
    final int? last = lastReadingKm;
    final int? start = startKm;
    return last != null && (start == null || last >= start);
  }

  /// Relevé saisi, `null` si rien n'est saisi.
  int? get odometerKm => odometerDigits.isEmpty ? null : int.tryParse(odometerDigits);

  /// Écart avec le relevé de référence, `null` si l'un des deux est inconnu.
  int? get odometerGapKm {
    final int? reference = referenceKm;
    final int? entered = odometerKm;
    return reference == null || entered == null ? null : entered - reference;
  }

  /// Vrai si le relevé saisi dépasse de plus de 300 km le dernier relevé.
  bool get odometerIsHigh => (odometerGapKm ?? 0) > odometerWarningThresholdKm;

  CloseState copyWith({
    ClosePhase? phase,
    Shift? shift,
    String? odometerDigits,
    CloseFailure? failure,
    bool clearFailure = false,
    String? traceId,
    bool? refusedOnReplay,
    ShiftSummary? summary,
    bool? queuedAside,
    int? lastReadingKm,
    String? queuedShiftId,
    List<PendingWaveRide>? pendingWaveRides,
  }) => CloseState(
    phase: phase ?? this.phase,
    shift: shift ?? this.shift,
    odometerDigits: odometerDigits ?? this.odometerDigits,
    failure: clearFailure ? null : failure ?? this.failure,
    traceId: clearFailure ? null : traceId ?? this.traceId,
    refusedOnReplay: clearFailure ? false : refusedOnReplay ?? this.refusedOnReplay,
    summary: summary ?? this.summary,
    // Tout changement d'écran de la fermeture met fin au « retour au service ».
    lastReadingKm: lastReadingKm ?? this.lastReadingKm,
    queuedShiftId: queuedShiftId ?? this.queuedShiftId,
    pendingWaveRides: clearFailure ? const <PendingWaveRide>[] : pendingWaveRides ?? this.pendingWaveRides,
    queuedAside: phase != null && phase != ClosePhase.idle ? false : queuedAside ?? this.queuedAside,
  );
}
