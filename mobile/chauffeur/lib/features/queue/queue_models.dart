import 'package:fidju_shared/fidju_shared.dart';

/// Type d'une action gardée dans la file locale, reconnu d'après la méthode et le
/// chemin de la requête (`docs/api/openapi.yaml`). Un chemin inconnu de cette
/// version donne [other] : l'action est listée sans être devinée.
enum QueueActionKind {
  openShift,
  closeShift,
  arrived,
  startRide,
  completeRide,
  hailedRide,
  dropoff,
  acceptOffer,
  declineOffer,
  cashPayment,
  waveQrPayment,
  safetyAlert,
  other,
}

final RegExp _closeShiftPath = RegExp(r'^/api/v1/driver/shifts/[^/]+/close$');
final RegExp _arrivedPath = RegExp(r'^/api/v1/rides/[^/]+/arrive$');
final RegExp _startPath = RegExp(r'^/api/v1/rides/[^/]+/start$');
final RegExp _completePath = RegExp(r'^/api/v1/rides/[^/]+/complete$');
final RegExp _waveQrPath = RegExp(r'^/api/v1/rides/[^/]+/payments/wave-qr$');
final RegExp _dropoffPath = RegExp(r'^/api/v1/rides/[^/]+/dropoff$');
final RegExp _acceptPath = RegExp(r'^/api/v1/dispatch/offers/[^/]+/accept$');
final RegExp _declinePath = RegExp(r'^/api/v1/dispatch/offers/[^/]+/decline$');

/// Type de l'action [method] [path].
QueueActionKind queueActionKindOf(String method, String path) {
  if (method == 'POST' && path == '/api/v1/driver/shifts') return QueueActionKind.openShift;
  if (method == 'POST' && path == '/api/v1/driver/hailed-rides') return QueueActionKind.hailedRide;
  if (method == 'POST' && path == '/api/v1/payments/cash') return QueueActionKind.cashPayment;
  if (method == 'POST' && path == '/api/v1/safety/alerts') return QueueActionKind.safetyAlert;
  if (method == 'POST' && _waveQrPath.hasMatch(path)) return QueueActionKind.waveQrPayment;
  if (method == 'POST' && _closeShiftPath.hasMatch(path)) return QueueActionKind.closeShift;
  if (method == 'POST' && _arrivedPath.hasMatch(path)) return QueueActionKind.arrived;
  if (method == 'POST' && _startPath.hasMatch(path)) return QueueActionKind.startRide;
  if (method == 'POST' && _completePath.hasMatch(path)) return QueueActionKind.completeRide;
  if (method == 'PUT' && _dropoffPath.hasMatch(path)) return QueueActionKind.dropoff;
  if (method == 'POST' && _acceptPath.hasMatch(path)) return QueueActionKind.acceptOffer;
  if (method == 'POST' && _declinePath.hasMatch(path)) return QueueActionKind.declineOffer;
  return QueueActionKind.other;
}

/// État d'une ligne de l'écran. « Refusée » est l'état que la file connaît quand le
/// serveur a répondu par un refus définitif : il n'est jamais présenté comme « envoyée ».
enum QueueLineStatus { waiting, sent, refused }

/// Une ligne de l'écran « En attente d'envoi ».
class QueueLine {
  const QueueLine({
    required this.key,
    required this.kind,
    required this.queuedAt,
    required this.status,
    this.amountXof,
  });

  /// Clé d'idempotence de l'action : identifie la ligne.
  final String key;
  final QueueActionKind kind;

  /// Heure de mise en file (UTC) ; affichée en heure de Dakar.
  final DateTime queuedAt;
  final QueueLineStatus status;

  /// Montant en francs CFA d'un encaissement, lu dans le corps de l'action ; `null`
  /// pour les autres actions. Le contrat ne donne pas de code de course lisible : seul
  /// un montant sert de repère.
  final int? amountXof;

  QueueLine withStatus(QueueLineStatus next) =>
      QueueLine(key: key, kind: kind, queuedAt: queuedAt, status: next, amountXof: amountXof);

  /// Ligne d'après une action de la file, à l'état [status].
  factory QueueLine.fromAction(
    OutboxPendingAction action, {
    QueueLineStatus status = QueueLineStatus.waiting,
  }) {
    final QueueActionKind kind = queueActionKindOf(action.method, action.path);
    int? amount;
    final Object? body = action.body;
    if ((kind == QueueActionKind.cashPayment || kind == QueueActionKind.waveQrPayment) &&
        body is Map<String, Object?>) {
      final Object? value = body['amountXof'];
      if (value is int) amount = value;
    }
    return QueueLine(
      key: action.idempotencyKey,
      kind: kind,
      queuedAt: action.createdAt,
      status: status,
      amountXof: amount,
    );
  }
}
