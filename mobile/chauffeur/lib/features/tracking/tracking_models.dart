/// Cadences d'envoi en vigueur (`ReportingIntervals` du contrat). Seules celles du
/// service ouvert servent : la cadence hors service est sans effet pendant le pilote
/// (ADR 0065, décision 1).
class ReportingIntervals {
  const ReportingIntervals({required this.idle, required this.onRide});

  /// Cadence en service, hors course (`idleSeconds`).
  final Duration idle;

  /// Cadence en course, plus fréquente (`onRideSeconds`).
  final Duration onRide;

  /// Lit `reportingIntervals` ; `null` si la valeur est absente, `null` ou illisible :
  /// aucune cadence n'est jamais inventée.
  static ReportingIntervals? tryParse(Object? json) {
    if (json is! Map<String, Object?>) return null;
    final Object? idle = json['idleSeconds'];
    final Object? onRide = json['onRideSeconds'];
    if (idle is! int || onRide is! int || idle < 1 || onRide < 1) return null;
    return ReportingIntervals(idle: Duration(seconds: idle), onRide: Duration(seconds: onRide));
  }

  @override
  bool operator ==(Object other) =>
      other is ReportingIntervals && other.idle == idle && other.onRide == onRide;

  @override
  int get hashCode => Object.hash(idle, onRide);

  @override
  String toString() => 'ReportingIntervals(idle: ${idle.inSeconds}s, onRide: ${onRide.inSeconds}s)';
}

/// Ce que la configuration de la tablette dit de l'envoi des positions
/// (`TabletReportingConfig`). Une clé absente vaut `null` (règle du contrat).
class TrackingConfig {
  const TrackingConfig({this.intervals, this.maxBatchSize});

  /// Cadences ; `null` tant que les paramètres de suivi n'ont jamais été saisis.
  final ReportingIntervals? intervals;

  /// Nombre maximal de points par lot ; `null` tant que les paramètres n'ont jamais été saisis.
  final int? maxBatchSize;

  /// Lit la réponse de `getTabletReportingConfig`. Une taille inférieure à 1 est
  /// ignorée (jamais de taille inventée).
  factory TrackingConfig.fromJson(Object? json) {
    if (json is! Map<String, Object?>) return const TrackingConfig();
    final Object? size = json['maxBatchSize'];
    return TrackingConfig(
      intervals: ReportingIntervals.tryParse(json['reportingIntervals']),
      maxBatchSize: size is int && size >= 1 ? size : null,
    );
  }

  /// Même configuration avec les cadences rendues par `PositionBatchResult`.
  TrackingConfig withIntervals(ReportingIntervals? value) =>
      TrackingConfig(intervals: value, maxBatchSize: maxBatchSize);
}

/// Position mesurée et gardée sur le téléphone en attendant son envoi.
class StoredPosition {
  const StoredPosition({
    this.id,
    required this.userId,
    required this.shiftId,
    required this.recordedAt,
    required this.latitude,
    required this.longitude,
    this.batchKey,
  });

  /// Identifiant local de la ligne ; `null` avant l'enregistrement.
  final int? id;

  /// Chauffeur dont la session a mesuré le point : il n'est renvoyé que sous son jeton.
  final String userId;

  /// Service pendant lequel le point a été mesuré.
  final String shiftId;

  /// Heure de la mesure (UTC), clé de dédoublonnage côté cœur.
  final DateTime recordedAt;
  final double latitude;
  final double longitude;

  /// `Idempotency-Key` du lot auquel le point est rattaché, une fois le lot formé.
  final String? batchKey;

  /// Jamais de coordonnées dans un texte : une trace ne doit pas pouvoir les reprendre.
  @override
  String toString() => 'StoredPosition(…)';

  /// Point du contrat (`PositionPoint`). `source` est facultatif au contrat (toujours `TABLET` sur
  /// `submitPositions`), mais le cœur livré rejette encore un point sans source (`INVALID_POINT`) :
  /// la valeur `TABLET`, admise par le contrat, est donc envoyée. Aucune autre donnée (ni vitesse, ni
  /// cap, ni précision, ni véhicule).
  Map<String, Object> toJson() => <String, Object>{
    'recordedAt': recordedAt.toUtc().toIso8601String(),
    'point': <String, Object>{'lat': latitude, 'lng': longitude},
    'source': 'TABLET',
  };
}

/// Point rejeté individuellement par le cœur.
class RejectedPosition {
  const RejectedPosition({required this.index, required this.reason});

  /// Position du point dans le lot envoyé.
  final int index;
  final String reason;

  /// `OUTSIDE_SHIFT_PERIOD` : le point est hors de la période du service désigné.
  bool get isOutsideShiftPeriod => reason == 'OUTSIDE_SHIFT_PERIOD';
}

/// Résultat de l'envoi d'un lot, rangé pour le suivi.
sealed class PositionBatchOutcome {
  const PositionBatchOutcome();
}

/// `200` : le cœur a traité le lot. Chaque point en sort définitivement (enregistré,
/// doublon ou rejeté) ; les points rejetés sont rendus pour information.
final class BatchAccepted extends PositionBatchOutcome {
  const BatchAccepted({
    this.rejected = const <RejectedPosition>[],
    this.intervals,
    this.carriesIntervals = false,
  });

  final List<RejectedPosition> rejected;

  /// Cadences rappelées par la réponse ; `null` : jamais saisies.
  final ReportingIntervals? intervals;

  /// Vrai si la réponse était lisible : [intervals] remplace alors les cadences connues.
  final bool carriesIntervals;
}

/// `422 POSITION_BATCH_TOO_LARGE` : relire la configuration, redécouper.
final class BatchTooLarge extends PositionBatchOutcome {
  const BatchTooLarge();
}

/// `403 TABLET_REVOKED` ou `TABLET_IDENTITY_REQUIRED` : plus aucun envoi.
final class BatchRevoked extends PositionBatchOutcome {
  const BatchRevoked();
}

/// `404 RESOURCE_NOT_FOUND` : le service n'est pas reconnu pour ce chauffeur et ce
/// véhicule ; un renvoi ne change rien.
final class BatchNotFound extends PositionBatchOutcome {
  const BatchNotFound();
}

/// `401` : session à renouveler ; les points restent.
final class BatchAuthRequired extends PositionBatchOutcome {
  const BatchAuthRequired();
}

/// Refus définitif du lot lui-même (`400`, autre `422`) : un renvoi ne change rien.
final class BatchMalformed extends PositionBatchOutcome {
  const BatchMalformed();
}

/// Aucune réponse utile (coupure, panne du serveur, attente demandée, refus que le
/// cœur a mémorisé avec la clé) : les points restent et le lot est renvoyé plus tard.
final class BatchRetry extends PositionBatchOutcome {
  const BatchRetry({this.retryAfter, this.freshKey = false});

  /// Délai demandé par le cœur (`Retry-After`), s'il y en a un.
  final Duration? retryAfter;

  /// Vrai si le cœur a mémorisé le refus sous la clé : le prochain envoi prend une nouvelle clé.
  final bool freshKey;
}

/// Pourquoi l'app ne mesure ou n'envoie rien, ou ce qu'elle fait. Seuls les trois états
/// de position (`locationDenied`, `locationServiceDisabled`, `locationUnavailable`) sont
/// lus par l'écran « Disponible » ; les autres restent internes, lisibles par les tests
/// (proposition 31 non tranchée).
enum TrackingStatus {
  /// Pas de session de chauffeur.
  noSession,

  /// Aucun service ouvert : aucune mesure (ADR 0065, décision 1).
  noShift,

  /// Service ouvert mais aucune cadence reçue : ni mesure ni envoi.
  noIntervals,

  /// Service ouvert, cadences connues : l'app mesure.
  measuring,

  /// Autorisation de localisation refusée ou retirée : rien n'est mesuré.
  locationDenied,

  /// Localisation du téléphone coupée (`LocationFailure.serviceDisabled`) : rien n'est mesuré.
  locationServiceDisabled,

  /// Position introuvable (délai de lecture dépassé ou lecture impossible) : rien n'est mesuré.
  locationUnavailable,

  /// Tablette révoquée : plus aucun envoi, les points restent sur le téléphone.
  tabletRevoked,
}
