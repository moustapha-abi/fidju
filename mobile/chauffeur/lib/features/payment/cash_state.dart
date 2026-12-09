import '../ride/ride_models.dart';
import 'cash_models.dart';

/// Écran affiché par l'encaissement en espèces.
enum CashPhase {
  /// Recherche d'un encaissement déjà en file pour cette course.
  loading,

  /// Course `TERMINEE` avec son montant dû : « Encaissement en espèces ».
  ready,

  /// Envoi de l'encaissement au cœur.
  sending,

  /// Encaissement enregistré sur le téléphone, pas encore reçu par le cœur : la
  /// course n'est **pas** payée.
  queued,

  /// État inconnu : la réponse est illisible ou une erreur interne est survenue,
  /// l'encaissement a pu partir. Seule « Actualiser » (relecture de la course) tranche.
  uncertain,

  /// Le cœur a refusé l'encaissement : la course n'est pas payée.
  refused,

  /// L'encaissement enregistré sur le téléphone a quitté la file sans résultat
  /// (refus manqué, purge) : il n'a pas été reçu, le geste peut être refait.
  expired,

  /// Le cœur a enregistré l'encaissement, ou la course était déjà payée : « Course payée ».
  paid,

  /// La course n'est pas encaissable (pas `TERMINEE`, montant dû non servi).
  notCollectable,

  /// Une déclaration Wave de cette course est déjà en file sur le téléphone : aucun geste
  /// de paiement, pour ne pas mettre deux paiements en file.
  waveQueued,
}

/// État de l'encaissement en espèces d'une course.
class CashState {
  const CashState({
    this.ride,
    this.phase = CashPhase.loading,
    this.sentAmountXof,
    this.payment,
    this.failure,
    this.readFailure,
    this.traceId,
    this.offline = false,
  });

  /// Dernière course lue ou rendue par le cœur : son `amountDueXof` est le montant
  /// proposé à l'encaissement.
  final DriverRide? ride;

  final CashPhase phase;

  /// Montant de la demande envoyée, en file, incertaine ou refusée : l'écran ne
  /// montre jamais un autre montant que celui qui est parti.
  final int? sentAmountXof;

  /// Paiement enregistré par le cœur ; `null` pour une course trouvée déjà payée
  /// (mode et montant inconnus de l'app : rien n'est affirmé).
  final CashPayment? payment;

  /// Raison du dernier refus du cœur.
  final CashFailure? failure;

  /// Raison de l'échec de la dernière relecture de la course (« Actualiser »).
  final CashFailure? readFailure;

  /// Identifiant de trace du dernier refus du cœur.
  final String? traceId;

  /// Vrai quand le dernier échange avec le cœur n'a pas eu de réponse : le bandeau
  /// « Hors réseau » est affiché.
  final bool offline;

  /// Montant que l'écran montre : celui de la demande partie, sinon le montant dû.
  int? get shownAmountXof => sentAmountXof ?? ride?.amountDueXof;

  CashState copyWith({
    DriverRide? ride,
    CashPhase? phase,
    int? sentAmountXof,
    bool clearSentAmount = false,
    CashPayment? payment,
    CashFailure? failure,
    bool clearFailure = false,
    CashFailure? readFailure,
    bool clearReadFailure = false,
    String? traceId,
    bool clearTraceId = false,
    bool? offline,
  }) => CashState(
    ride: ride ?? this.ride,
    phase: phase ?? this.phase,
    sentAmountXof: clearSentAmount ? null : sentAmountXof ?? this.sentAmountXof,
    payment: payment ?? this.payment,
    failure: clearFailure ? null : failure ?? this.failure,
    readFailure: clearReadFailure ? null : readFailure ?? this.readFailure,
    // Une référence n'appartient qu'à son échec : un nouvel échec sans référence
    // (`clearTraceId`) n'hérite jamais de celle du précédent.
    traceId: clearFailure || clearTraceId ? null : traceId ?? this.traceId,
    offline: offline ?? this.offline,
  );
}
