import 'dart:async';

import 'package:chauffeur/features/payment/cash_reminder.dart';
import 'package:chauffeur/features/queue/queue_gateway.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../queue/queue_fakes.dart';

/// Logique du rappel d'un encaissement en espèces en file (L1-PAY-01, rappel sur
/// « Disponible »).
void main() {
  group('queuedCashReminderOf', () {
    test('rend null sans encaissement en file', () {
      expect(queuedCashReminderOf(<OutboxPendingAction>[]), isNull);
      expect(queuedCashReminderOf(<OutboxPendingAction>[completeAction()]), isNull);
    });

    test('rend la course, le montant parti et la clé de l\'encaissement', () {
      final QueuedCashReminder? reminder = queuedCashReminderOf(<OutboxPendingAction>[
        completeAction(),
        cashAction(amountXof: 1400),
      ]);
      expect(reminder, isNotNull);
      expect(reminder!.rideId, 'ride-1');
      expect(reminder.amountXof, 1400);
      expect(reminder.idempotencyKey, 'k-cash');
    });

    test('prend le plus ancien de plusieurs encaissements (une seule carte)', () {
      final QueuedCashReminder? reminder = queuedCashReminderOf(<OutboxPendingAction>[
        cashAction(key: 'k-1', amountXof: 500),
        cashAction(key: 'k-2', amountXof: 900),
      ]);
      expect(reminder!.idempotencyKey, 'k-1');
    });

    test('ignore une action dont le corps est absent, illisible ou sans course', () {
      OutboxPendingAction withBody(Object? body) => OutboxPendingAction(
        idempotencyKey: 'k-x',
        method: 'POST',
        path: '/api/v1/payments/cash',
        createdAt: queuedAt2,
        body: body,
      );
      expect(queuedCashReminderOf(<OutboxPendingAction>[withBody(null)]), isNull);
      expect(queuedCashReminderOf(<OutboxPendingAction>[withBody('texte')]), isNull);
      expect(queuedCashReminderOf(<OutboxPendingAction>[withBody(<String, Object?>{'amountXof': 500})]), isNull);
      expect(
        queuedCashReminderOf(<OutboxPendingAction>[
          withBody(<String, Object?>{'rideId': 'ride-1', 'amountXof': '500'}),
        ]),
        isNull,
      );
    });

    test('ne compte pas une déclaration Wave en file', () {
      final OutboxPendingAction wave = OutboxPendingAction(
        idempotencyKey: 'k-wave',
        method: 'POST',
        path: '/api/v1/rides/ride-1/payments/wave-qr',
        createdAt: queuedAt2,
        body: <String, Object?>{'rideId': 'ride-1', 'amountXof': 500},
      );
      expect(queuedCashReminderOf(<OutboxPendingAction>[wave]), isNull);
    });
  });

  group('queuedCashReminderProvider', () {
    Future<List<QueuedCashReminder?>> listen(ProviderContainer container) async {
      final List<QueuedCashReminder?> seen = <QueuedCashReminder?>[];
      container.listen<AsyncValue<QueuedCashReminder?>>(
        queuedCashReminderProvider,
        (AsyncValue<QueuedCashReminder?>? _, AsyncValue<QueuedCashReminder?> next) {
          if (next.hasValue) seen.add(next.value);
        },
        fireImmediately: true,
      );
      await Future<void>.delayed(Duration.zero);
      return seen;
    }

    test('suit la file : présent tant que l\'encaissement est gardé, absent une fois reçu', () async {
      final FakeQueueGateway gateway = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
      final ProviderContainer container = queueContainer(gateway);
      final List<QueuedCashReminder?> seen = await listen(container);
      expect(seen.last?.rideId, 'ride-1');

      gateway.deliver('k-cash');
      await Future<void>.delayed(Duration.zero);
      expect(seen.last, isNull);
    });

    test('apparaît quand un encaissement est mis en file après l\'ouverture', () async {
      final FakeQueueGateway gateway = FakeQueueGateway();
      final ProviderContainer container = queueContainer(gateway);
      final List<QueuedCashReminder?> seen = await listen(container);
      expect(seen.last, isNull);

      gateway.items.add(cashAction(amountXof: 700));
      gateway.publish();
      await Future<void>.delayed(Duration.zero);
      expect(seen.last?.amountXof, 700);
    });

    test('un refus du cœur sort aussi l\'encaissement de la file : le rappel s\'efface', () async {
      // L'état « refusé » du rappel n'est pas porté ici (question ouverte 53).
      final FakeQueueGateway gateway = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
      final ProviderContainer container = queueContainer(gateway);
      final List<QueuedCashReminder?> seen = await listen(container);
      expect(seen.last, isNotNull);

      gateway.deliver('k-cash', refused: true);
      await Future<void>.delayed(Duration.zero);
      expect(seen.last, isNull);
    });

    test('ne répète pas une valeur identique quand la file change pour autre chose', () async {
      final FakeQueueGateway gateway = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
      final ProviderContainer container = queueContainer(gateway);
      final List<QueuedCashReminder?> seen = await listen(container);
      final int before = seen.length;

      gateway.items.add(completeAction());
      gateway.publish();
      await Future<void>.delayed(Duration.zero);
      expect(seen.length, before);
    });

    test('valeur, erreur, même valeur : le fournisseur redevient une valeur', () async {
      final _ScriptedQueueGateway gateway = _ScriptedQueueGateway();
      final ProviderContainer container = ProviderContainer(
        overrides: <Override>[queueGatewayProvider.overrideWithValue(gateway)],
      );
      addTearDown(container.dispose);
      container.listen<AsyncValue<QueuedCashReminder?>>(
        queuedCashReminderProvider,
        (AsyncValue<QueuedCashReminder?>? _, AsyncValue<QueuedCashReminder?> _) {},
      );

      gateway.controller.add(<OutboxPendingAction>[cashAction()]);
      await Future<void>.delayed(Duration.zero);
      expect(container.read(queuedCashReminderProvider).value?.rideId, 'ride-1');

      gateway.controller.addError(StateError('file illisible'));
      await Future<void>.delayed(Duration.zero);
      expect(container.read(queuedCashReminderProvider).hasError, isTrue);

      gateway.controller.add(<OutboxPendingAction>[cashAction()]);
      await Future<void>.delayed(Duration.zero);
      final AsyncValue<QueuedCashReminder?> state = container.read(queuedCashReminderProvider);
      expect(state.hasError, isFalse);
      expect(state.value?.rideId, 'ride-1');
    });

    test('une file illisible n\'affiche rien et ne lève pas', () async {
      final ProviderContainer container = ProviderContainer(
        overrides: <Override>[queueGatewayProvider.overrideWithValue(_BrokenQueueGateway())],
      );
      addTearDown(container.dispose);
      container.listen<AsyncValue<QueuedCashReminder?>>(
        queuedCashReminderProvider,
        (AsyncValue<QueuedCashReminder?>? _, AsyncValue<QueuedCashReminder?> _) {},
      );
      await Future<void>.delayed(Duration.zero);
      final AsyncValue<QueuedCashReminder?> state = container.read(queuedCashReminderProvider);
      expect(state.hasError, isTrue);
      expect(state.value, isNull);
    });
  });
}

class _BrokenQueueGateway implements QueueGateway {
  @override
  Stream<List<OutboxPendingAction>> watchPending() => Stream<List<OutboxPendingAction>>.error(StateError('file illisible'));

  @override
  Stream<OutboxOutcome> get outcomes => const Stream<OutboxOutcome>.empty();

  @override
  Future<List<OutboxOutcome>> retry() async => <OutboxOutcome>[];
}

/// File dont le test pousse les listes et les erreurs une à une.
class _ScriptedQueueGateway implements QueueGateway {
  final StreamController<List<OutboxPendingAction>> controller = StreamController<List<OutboxPendingAction>>();

  @override
  Stream<List<OutboxPendingAction>> watchPending() => controller.stream;

  @override
  Stream<OutboxOutcome> get outcomes => const Stream<OutboxOutcome>.empty();

  @override
  Future<List<OutboxOutcome>> retry() async => <OutboxOutcome>[];
}
