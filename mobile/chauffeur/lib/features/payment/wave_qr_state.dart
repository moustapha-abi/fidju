import '../ride/ride_models.dart';
import 'cash_models.dart' show CashPayment;
import 'wave_qr_gateway.dart' show WaveQrFailure;

/// Écran affiché par la déclaration « payé par Wave ».
enum WaveQrPhase {
  /// Recherche d'une déclaration déjà en file pour cette course.
  loading,

  /// Course `TERMINEE` avec son montant dû : « Paiement par Wave ».
  ready,

  /// Envoi de la déclaration.
  sending,

  /// Déclaration enregistrée sur le téléphone, pas encore reçue par le cœur : « Payée ·
  /// en file » (maquette 06).
  queued,

  /// État inconnu : la déclaration a pu partir. Seule « Actualiser » tranche.
  uncertain,

  /// Le cœur a refusé la déclaration : la course n'est pas payée.
  refused,

  /// La déclaration gardée sur le téléphone a quitté la file sans résultat : elle n'a
  /// pas été reçue, le geste peut être refait (nouvelle clé).
  expired,

  /// Le cœur a enregistré la déclaration, ou la course était déjà payée.
  paid,

  /// La course n'est pas déclarable (pas `TERMINEE`, montant dû non servi).
  notDeclarable,

  /// Un encaissement en espèces de cette course est déjà en file sur le téléphone : aucun
  /// geste de paiement, pour ne pas mettre deux paiements en file.
  cashQueued,
}

/// État de la déclaration « payé par Wave » d'une course.
class WaveQrState {
  const WaveQrState({
    this.ride,
    this.phase = WaveQrPhase.loading,
    this.sentAmountXof,
    this.payment,
    this.failure,
    this.readFailure,
    this.traceId,
    this.offline = false,
    this.amountChanged = false,
  });

  /// Dernière course lue : son `amountDueXof` est le montant déclaré.
  final DriverRide? ride;

  final WaveQrPhase phase;

  /// Montant de la demande partie : l'écran ne montre jamais un autre montant.
  final int? sentAmountXof;

  /// Paiement enregistré par le cœur ; `null` pour une course trouvée déjà payée.
  final CashPayment? payment;

  final WaveQrFailure? failure;

  /// Raison de l'échec de la dernière relecture de la course.
  final WaveQrFailure? readFailure;

  final String? traceId;

  /// Vrai quand le dernier échange avec le cœur n'a pas eu de réponse.
  final bool offline;

  /// Vrai quand l'écran prêt revient après un refus 422 (montant dû modifié) : la ligne
  /// de vérification est gardée.
  final bool amountChanged;

  int? get shownAmountXof => sentAmountXof ?? ride?.amountDueXof;

  WaveQrState copyWith({
    DriverRide? ride,
    WaveQrPhase? phase,
    int? sentAmountXof,
    bool clearSentAmount = false,
    CashPayment? payment,
    WaveQrFailure? failure,
    bool clearFailure = false,
    WaveQrFailure? readFailure,
    bool clearReadFailure = false,
    String? traceId,
    bool clearTraceId = false,
    bool? offline,
    bool? amountChanged,
  }) => WaveQrState(
    ride: ride ?? this.ride,
    phase: phase ?? this.phase,
    sentAmountXof: clearSentAmount ? null : sentAmountXof ?? this.sentAmountXof,
    payment: payment ?? this.payment,
    failure: clearFailure ? null : failure ?? this.failure,
    readFailure: clearReadFailure ? null : readFailure ?? this.readFailure,
    traceId: clearFailure || clearTraceId ? null : traceId ?? this.traceId,
    offline: offline ?? this.offline,
    amountChanged: amountChanged ?? this.amountChanged,
  );
}
