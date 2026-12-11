import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../queue/queue_gateway.dart';
import '../queue/queue_models.dart';

/// Encaissement en espèces encore gardé sur le téléphone, pas reçu par FIDJU
/// (L1-PAY-01, rappel sur « Disponible », proposition 52 du design).
///
/// Ne porte que l'identifiant de la course, le montant parti et la clé d'idempotence :
/// aucune donnée du passager.
class QueuedCashReminder {
  const QueuedCashReminder({required this.rideId, required this.amountXof, required this.idempotencyKey});

  final String rideId;

  /// Montant de l'encaissement tel qu'il est parti, en francs CFA entiers.
  final int amountXof;

  final String idempotencyKey;

  @override
  bool operator ==(Object other) =>
      other is QueuedCashReminder &&
      other.rideId == rideId &&
      other.amountXof == amountXof &&
      other.idempotencyKey == idempotencyKey;

  @override
  int get hashCode => Object.hash(rideId, amountXof, idempotencyKey);
}

/// Le plus ancien encaissement en espèces de [pending] (ordre de mise en file), `null`
/// s'il n'y en a pas. Une action dont le corps est illisible ou sans course ne compte pas
/// : rien n'est deviné.
///
/// Une seule carte à la fois : la gestion de plusieurs encaissements en file est une
/// question ouverte du design (question 54).
QueuedCashReminder? queuedCashReminderOf(List<OutboxPendingAction> pending) {
  for (final OutboxPendingAction action in pending) {
    if (queueActionKindOf(action.method, action.path) != QueueActionKind.cashPayment) continue;
    final Object? body = action.body;
    if (body is! Map<String, Object?>) continue;
    final Object? rideId = body['rideId'];
    final Object? amount = body['amountXof'];
    if (rideId is! String || rideId.isEmpty || amount is! int) continue;
    return QueuedCashReminder(rideId: rideId, amountXof: amount, idempotencyKey: action.idempotencyKey);
  }
  return null;
}

/// Rappel à afficher sur « Disponible » : suit la file locale, et passe à `null` dès que
/// l'action a quitté la file (reçue par FIDJU). En erreur, le fournisseur garde sa dernière
/// valeur : c'est la carte qui l'ignore (`hasError`) et n'affiche rien, le rappel étant
/// une aide, jamais un blocage.
final StreamProvider<QueuedCashReminder?> queuedCashReminderProvider =
    StreamProvider.autoDispose<QueuedCashReminder?>(
      (Ref ref) => ref.watch(queueGatewayProvider).watchPending().map(queuedCashReminderOf).distinct(),
    );
