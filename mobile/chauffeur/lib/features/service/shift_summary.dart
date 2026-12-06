/// Récapitulatif d'un service (`ShiftSummary` du contrat), rendu à la fermeture
/// (`closeShift`) ou relu (`getShiftSummary`).
class ShiftSummary {
  const ShiftSummary({
    required this.shiftId,
    required this.closed,
    required this.startedAt,
    required this.rideCount,
    required this.heleeRideCount,
    required this.cancelledRideCount,
    required this.cashCollectedXof,
    required this.mobileMoneyCollectedXof,
    required this.unpaidRideCount,
    this.endedAt,
    this.startOdometerKm,
    this.endOdometerKm,
    this.cashHandoverId,
  });

  final String shiftId;

  /// Vrai quand le service est fermé (`status` à `CLOSED`).
  final bool closed;
  final DateTime startedAt;

  /// Heure de fermeture, en UTC ; `null` tant que le service est ouvert.
  final DateTime? endedAt;
  final int? startOdometerKm;
  final int? endOdometerKm;

  /// Courses terminées ou payées du service.
  final int rideCount;

  /// Dont les courses hélées (`ridesByOrigin.HELEE`).
  final int heleeRideCount;
  final int cancelledRideCount;

  /// Espèces à remettre, en francs CFA entiers (ADR 0012).
  final int cashCollectedXof;

  /// Paiements mobiles réussis, en francs CFA (information, rien à remettre).
  final int mobileMoneyCollectedXof;

  /// Courses terminées sans paiement réussi.
  final int unpaidRideCount;

  /// Remise de caisse créée par le cœur à la fermeture ; `null` tant que le
  /// service est ouvert.
  final String? cashHandoverId;

  /// Lit un `ShiftSummary` ; `null` si la valeur n'en est pas un (champ
  /// obligatoire absent ou mal typé).
  static ShiftSummary? tryParse(Object? json) {
    if (json is! Map<String, Object?>) return null;
    final Object? shift = json['shift'];
    if (shift is! Map<String, Object?>) return null;
    final Object? id = shift['id'];
    final Object? status = shift['status'];
    final Object? startedRaw = shift['startedAt'];
    if (id is! String || id.isEmpty || startedRaw is! String) return null;
    if (status != 'OPEN' && status != 'CLOSED') return null;
    final DateTime? started = DateTime.tryParse(startedRaw);
    if (started == null) return null;
    final Object? endedRaw = shift['endedAt'];
    final DateTime? ended = endedRaw is String ? DateTime.tryParse(endedRaw) : null;
    final Object? origins = json['ridesByOrigin'];
    final Object? helee = origins is Map<String, Object?> ? origins['HELEE'] : null;
    final Object? rides = json['rideCount'];
    final Object? cancelled = json['cancelledRideCount'];
    final Object? cash = json['cashCollectedXof'];
    final Object? mobile = json['mobileMoneyCollectedXof'];
    final Object? unpaid = json['unpaidRideCount'];
    final Object? handover = json['cashHandoverId'];
    final Object? startKm = shift['startOdometerKm'];
    final Object? endKm = shift['endOdometerKm'];
    if (rides is! int || helee is! int || cancelled is! int) return null;
    if (cash is! int || mobile is! int || unpaid is! int) return null;
    final List<int> counts = <int>[rides, helee, cancelled, cash, mobile, unpaid];
    if (counts.any((int n) => n < 0)) return null;
    return ShiftSummary(
      shiftId: id,
      closed: status == 'CLOSED',
      startedAt: started.toUtc(),
      endedAt: ended?.toUtc(),
      startOdometerKm: startKm is int ? startKm : null,
      endOdometerKm: endKm is int ? endKm : null,
      rideCount: rides,
      heleeRideCount: helee,
      cancelledRideCount: cancelled,
      cashCollectedXof: cash,
      mobileMoneyCollectedXof: mobile,
      unpaidRideCount: unpaid,
      cashHandoverId: handover is String && handover.isNotEmpty ? handover : null,
    );
  }
}
