import 'package:fidju_shared/fidju_shared.dart';

import '../queue/queue_models.dart';

/// Nombre maximal de chauffeurs d'un signalement (`HeldDriverActionsReport.drivers`).
const int heldReportMaxDrivers = 10;

/// `HeldDriverActionType` du contrat, dans l'ordre du contrat.
enum HeldActionType {
  shiftOpen('SHIFT_OPEN'),
  shiftClose('SHIFT_CLOSE'),
  rideStatus('RIDE_STATUS'),
  hailedRide('HAILED_RIDE'),
  dispatchResponse('DISPATCH_RESPONSE'),
  cashPayment('CASH_PAYMENT'),
  waveQrDeclaration('WAVE_QR_DECLARATION'),
  safetyAlert('SAFETY_ALERT'),
  other('OTHER');

  const HeldActionType(this.wire);

  /// Valeur envoyée au cœur.
  final String wire;
}

/// Type d'après la méthode et le chemin (ou la route sans identifiant) de l'action.
HeldActionType heldActionTypeOf(String method, String path) => switch (queueActionKindOf(method, path)) {
  QueueActionKind.openShift => HeldActionType.shiftOpen,
  QueueActionKind.closeShift => HeldActionType.shiftClose,
  QueueActionKind.arrived ||
  QueueActionKind.startRide ||
  QueueActionKind.completeRide ||
  QueueActionKind.dropoff => HeldActionType.rideStatus,
  QueueActionKind.hailedRide => HeldActionType.hailedRide,
  QueueActionKind.acceptOffer || QueueActionKind.declineOffer => HeldActionType.dispatchResponse,
  QueueActionKind.cashPayment => HeldActionType.cashPayment,
  QueueActionKind.waveQrPayment => HeldActionType.waveQrDeclaration,
  QueueActionKind.safetyAlert => HeldActionType.safetyAlert,
  QueueActionKind.other => HeldActionType.other,
};

/// Corps de `reportHeldDriverActions` et totaux des suppressions qu'il porte.
///
/// Ne contient ni montant, ni course, ni passager, ni position, ni contenu d'action
/// (ADR 0092, point 2) : seulement le chauffeur, le service, des nombres par type et des
/// heures.
class HeldReport {
  const HeldReport({required this.body, required this.sentExpired});

  /// Corps JSON de la requête.
  final Map<String, Object?> body;

  /// Totaux portés par [body], à retenir comme reçus après un `204`.
  final List<HeldExpiredCount> sentExpired;

  /// Vrai si les deux signalements ne diffèrent que par leur heure.
  bool sameContentAs(HeldReport other) => _content(body) == _content(other.body);

  // Le corps est construit dans un ordre fixe : sa forme texte suffit à comparer.
  static String _content(Map<String, Object?> body) => '${body['countersStartedAt']}|${body['drivers']}';
}

/// Construit le signalement complet d'après [snapshot].
///
/// Un chauffeur est listé tant que le téléphone garde une de ses actions, ou tant qu'un de
/// ses totaux n'a pas été reçu par le cœur (avec `heldActions` vide au besoin). Au-delà de
/// [heldReportMaxDrivers] (limite du contrat), ceux dont une alerte de sécurité est gardée
/// passent d'abord, puis les autres actions gardées (la plus ancienne en tête).
HeldReport buildHeldReport(HeldSnapshot snapshot, {required DateTime reportedAt}) {
  final Map<String, List<HeldAction>> held = <String, List<HeldAction>>{};
  for (final HeldAction action in snapshot.actions) {
    held.putIfAbsent(action.userId, () => <HeldAction>[]).add(action);
  }
  final Map<String, List<HeldExpiredCount>> expired = <String, List<HeldExpiredCount>>{};
  for (final HeldExpiredCount count in snapshot.expired) {
    expired.putIfAbsent(count.userId, () => <HeldExpiredCount>[]).add(count);
  }
  final List<String> drivers = _reportedDrivers(held, expired);

  return HeldReport(
    body: <String, Object?>{
      'reportedAt': _time(reportedAt),
      'countersStartedAt': _time(snapshot.countersStartedAt),
      'drivers': <Map<String, Object?>>[
        for (final String driverId in drivers)
          _driver(driverId, held[driverId] ?? const <HeldAction>[], expired[driverId] ?? const <HeldExpiredCount>[]),
      ],
    },
    sentExpired: <HeldExpiredCount>[for (final String driverId in drivers) ...?expired[driverId]],
  );
}

/// Chauffeurs listés, dans l'ordre du signalement. SEUL ENDROIT de cet ordre : au-delà de
/// [heldReportMaxDrivers], les derniers sont absents du signalement ; les chauffeurs dont une
/// `SAFETY_ALERT` est gardée passent alors en premier (option B retenue par le titulaire le
/// 27 décembre 2026 (PR #795)).
List<String> _reportedDrivers(Map<String, List<HeldAction>> held, Map<String, List<HeldExpiredCount>> expired) {
  // Actions gardées : la plus ancienne en tête ; à égalité, par identifiant, pour que le même
  // contenu donne le même corps (et garde sa clé).
  final List<String> withActions = held.keys.toList()
    ..sort((String a, String b) {
      final int byAge = _oldest(held[a]!)!.compareTo(_oldest(held[b]!)!);
      return byAge != 0 ? byAge : a.compareTo(b);
    });
  // Totaux pas encore reçus, sans action gardée.
  final List<String> countsOnly = <String>[
    for (final MapEntry<String, List<HeldExpiredCount>> entry in expired.entries)
      if (!held.containsKey(entry.key) &&
          entry.value.any((HeldExpiredCount count) => count.total > count.acknowledged))
        entry.key,
  ]..sort();
  final List<String> ordered = <String>[...withActions, ...countsOnly];
  if (ordered.length <= heldReportMaxDrivers) return ordered;
  // Chaque groupe garde l'ordre ci-dessus.
  final Set<String> alerting = <String>{
    for (final String driverId in withActions)
      if (held[driverId]!.any(_isSafetyAlert)) driverId,
  };
  return <String>[
    ...ordered.where(alerting.contains),
    ...ordered.where((String driverId) => !alerting.contains(driverId)),
  ].take(heldReportMaxDrivers).toList();
}

bool _isSafetyAlert(HeldAction action) => heldActionTypeOf(action.method, action.path) == HeldActionType.safetyAlert;

Map<String, Object?> _driver(String driverId, List<HeldAction> actions, List<HeldExpiredCount> expired) {
  final Map<HeldActionType, int> counts = <HeldActionType, int>{};
  for (final HeldAction action in actions) {
    final HeldActionType type = heldActionTypeOf(action.method, action.path);
    counts[type] = (counts[type] ?? 0) + 1;
  }
  final Map<HeldActionType, int> totals = <HeldActionType, int>{};
  for (final HeldExpiredCount count in expired) {
    final HeldActionType type = heldActionTypeOf(count.method, count.route);
    totals[type] = (totals[type] ?? 0) + count.total;
  }
  final DateTime? oldest = _oldest(actions);
  final DateTime? oldestAlert = _oldest(<HeldAction>[
    for (final HeldAction action in actions)
      if (_isSafetyAlert(action)) action,
  ]);
  return <String, Object?>{
    'driverId': driverId,
    'shiftId': _shiftId(actions),
    'heldActions': _countList(counts),
    'oldestHeldAt': oldest == null ? null : _time(oldest),
    if (oldestAlert != null) 'oldestHeldSafetyAlertAt': _time(oldestAlert),
    'expiredActionTotals': _countList(totals),
  };
}

List<Map<String, Object?>> _countList(Map<HeldActionType, int> counts) => <Map<String, Object?>>[
  for (final HeldActionType type in HeldActionType.values)
    if (counts[type] != null) <String, Object?>{'type': type.wire, 'count': counts[type]},
];

DateTime? _oldest(List<HeldAction> actions) {
  DateTime? oldest;
  for (final HeldAction action in actions) {
    if (oldest == null || action.createdAt.isBefore(oldest)) oldest = action.createdAt;
  }
  return oldest;
}

final RegExp _closeShiftId = RegExp(
  r'^/api/v1/driver/shifts/([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})/close$',
);

/// Service connu du téléphone par les seules actions gardées : celui de la plus ancienne
/// fermeture de service ; `null` sinon.
String? _shiftId(List<HeldAction> actions) {
  for (final HeldAction action in actions) {
    final String? id = _closeShiftId.firstMatch(action.path)?.group(1);
    if (id != null) return id;
  }
  return null;
}

String _time(DateTime value) => value.toUtc().toIso8601String();
