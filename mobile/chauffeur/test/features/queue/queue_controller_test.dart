import 'dart:async';

import 'package:chauffeur/features/queue/queue_controller.dart';
import 'package:chauffeur/features/queue/queue_models.dart';
import 'package:chauffeur/features/queue/queue_state.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'queue_fakes.dart';

/// Contrôleur de l'écran « En attente d'envoi » : lecture de la file, états des lignes,
/// renvoi, sans réseau. Aucune action ne se supprime.
void main() {
  late FakeQueueGateway gateway;
  late FakeNetworkStatus network;
  late ProviderContainer container;
  late QueueController controller;

  QueueState read() => container.read(queueControllerProvider);

  Future<void> opened([List<OutboxPendingAction>? actions]) async {
    gateway = FakeQueueGateway(actions ?? <OutboxPendingAction>[completeAction(), cashAction()]);
    network = FakeNetworkStatus();
    container = queueContainer(gateway, network: network);
    controller = container.read(queueControllerProvider.notifier)..open();
    await pumpEventQueue();
  }

  List<QueueLineStatus> statuses() => read().lines.map((QueueLine l) => l.status).toList();

  group('ouverture', () {
    test('une ligne par action, dans l’ordre, avec type, montant et heure de mise en file', () async {
      await opened();

      expect(read().loaded, isTrue);
      expect(read().lines, hasLength(2));
      expect(read().lines[0].kind, QueueActionKind.completeRide);
      expect(read().lines[0].amountXof, isNull);
      expect(read().lines[0].queuedAt, queuedAt1);
      expect(read().lines[1].kind, QueueActionKind.cashPayment);
      expect(read().lines[1].amountXof, 500);
      expect(read().lines[1].queuedAt, queuedAt2);
      expect(statuses(), everyElement(QueueLineStatus.waiting));
      expect(read().waitingCount, 2);
      expect(read().allSent, isFalse);
      expect(read().notice, QueueNotice.none);
      expect(read().retrying, isFalse);
    });

    test('file vide : chargée, sans ligne, jamais « tout envoyé »', () async {
      await opened(<OutboxPendingAction>[]);
      expect(read().loaded, isTrue);
      expect(read().lines, isEmpty);
      expect(read().allSent, isFalse);
    });

    test('le montant n’est lu que pour un encaissement bien formé', () async {
      await opened(<OutboxPendingAction>[
        OutboxPendingAction(
          idempotencyKey: 'k1',
          method: 'POST',
          path: '/api/v1/payments/cash',
          createdAt: queuedAt1,
          body: <String, Object?>{'amountXof': '500'},
        ),
        OutboxPendingAction(
          idempotencyKey: 'k2',
          method: 'POST',
          path: '/api/v1/rides/ride-1/start',
          createdAt: queuedAt1,
          body: <String, Object?>{'amountXof': 900},
        ),
      ]);
      expect(read().lines[0].amountXof, isNull);
      expect(read().lines[1].amountXof, isNull);
    });

    test('une action qui arrive pendant que l’écran est ouvert s’ajoute en bas', () async {
      await opened(<OutboxPendingAction>[completeAction()]);
      gateway.items.add(cashAction());
      gateway.publish();
      await pumpEventQueue();
      expect(read().lines.map((QueueLine l) => l.kind), <QueueActionKind>[
        QueueActionKind.completeRide,
        QueueActionKind.cashPayment,
      ]);
    });

    test('rouvrir l’écran repart d’une liste neuve', () async {
      await opened();
      gateway.deliver('k-complete');
      await pumpEventQueue();
      expect(read().sentCount, 1);

      controller.open();
      await pumpEventQueue();
      expect(read().lines, hasLength(1));
      expect(read().lines.single.status, QueueLineStatus.waiting);
    });
  });

  group('types d’action reconnus', () {
    const List<(String, String, QueueActionKind)> table = <(String, String, QueueActionKind)>[
      ('POST', '/api/v1/driver/shifts', QueueActionKind.openShift),
      ('POST', '/api/v1/driver/shifts/s-1/close', QueueActionKind.closeShift),
      ('POST', '/api/v1/rides/r-1/arrive', QueueActionKind.arrived),
      ('POST', '/api/v1/rides/r-1/start', QueueActionKind.startRide),
      ('POST', '/api/v1/rides/r-1/complete', QueueActionKind.completeRide),
      ('POST', '/api/v1/driver/hailed-rides', QueueActionKind.hailedRide),
      ('PUT', '/api/v1/rides/r-1/dropoff', QueueActionKind.dropoff),
      ('POST', '/api/v1/dispatch/offers/o-1/accept', QueueActionKind.acceptOffer),
      ('POST', '/api/v1/dispatch/offers/o-1/decline', QueueActionKind.declineOffer),
      ('POST', '/api/v1/payments/cash', QueueActionKind.cashPayment),
      ('POST', '/api/v1/rides/r-1/payments/wave-qr', QueueActionKind.waveQrPayment),
      ('POST', '/api/v1/inconnu', QueueActionKind.other),
      ('GET', '/api/v1/payments/cash', QueueActionKind.other),
    ];
    for (final (String method, String path, QueueActionKind kind) in table) {
      test('$method $path', () => expect(queueActionKindOf(method, path), kind));
    }
  });

  group('résultats de la file', () {
    test('une action acceptée passe à « envoyée » seulement sur son résultat', () async {
      await opened();
      // Sortie de la file sans résultat encore : la ligne n'est pas « envoyée ».
      gateway.items.removeAt(0);
      gateway.publish();
      await pumpEventQueue();
      expect(statuses(), everyElement(QueueLineStatus.waiting));

      gateway.emit(sentOutcome('k-complete'));
      await pumpEventQueue();
      expect(statuses(), <QueueLineStatus>[QueueLineStatus.sent, QueueLineStatus.waiting]);
      expect(read().allSent, isFalse);

      gateway.deliver('k-cash');
      await pumpEventQueue();
      expect(read().allSent, isTrue);
      expect(read().waitingCount, 0);
      expect(read().sentCount, 2);
    });

    test('le résultat peut arriver avant la mise à jour de la liste', () async {
      await opened(<OutboxPendingAction>[completeAction()]);
      gateway.emit(sentOutcome('k-complete'));
      await pumpEventQueue();
      expect(read().allSent, isTrue);
      gateway.items.clear();
      gateway.publish();
      await pumpEventQueue();
      expect(read().allSent, isTrue);
    });

    test('une action refusée au renvoi n’est jamais présentée comme envoyée', () async {
      await opened();
      gateway.deliver('k-cash', refused: true);
      await pumpEventQueue();

      expect(statuses(), <QueueLineStatus>[QueueLineStatus.waiting, QueueLineStatus.refused]);
      expect(read().refusedCount, 1);
      expect(read().sentCount, 0);

      gateway.deliver('k-complete');
      await pumpEventQueue();
      expect(statuses(), <QueueLineStatus>[QueueLineStatus.sent, QueueLineStatus.refused]);
      expect(read().allSent, isFalse);
      expect(read().waitingCount, 0);
    });

    test('le résultat d’une action que l’écran ne connaît pas est ignoré', () async {
      await opened();
      gateway.emit(sentOutcome('autre'));
      await pumpEventQueue();
      expect(read().lines, hasLength(2));
      expect(statuses(), everyElement(QueueLineStatus.waiting));
    });
  });

  group('résultats reçus avant la première liste', () {
    Future<void> openedWithSlowList() async {
      gateway = FakeQueueGateway(<OutboxPendingAction>[completeAction(), cashAction()])
        ..firstListGate = Completer<void>();
      network = FakeNetworkStatus();
      container = queueContainer(gateway, network: network);
      controller = container.read(queueControllerProvider.notifier)..open();
      await pumpEventQueue();
    }

    test('un résultat « envoyée » reçu avant la liste est rapproché de sa ligne', () async {
      await openedWithSlowList();
      gateway.emit(sentOutcome('k-complete'));
      await pumpEventQueue();
      expect(read().loaded, isFalse);

      // La liste, prise avant la suppression, contient encore l'action.
      gateway.firstListGate!.complete();
      await pumpEventQueue();

      expect(read().loaded, isTrue);
      expect(statuses(), <QueueLineStatus>[QueueLineStatus.sent, QueueLineStatus.waiting]);
      expect(read().sentCount, 1);
    });

    test('un résultat « refusée » reçu avant la liste n’est pas perdu', () async {
      await openedWithSlowList();
      gateway.emit(refusedOutcome('k-cash'));
      await pumpEventQueue();
      gateway.firstListGate!.complete();
      await pumpEventQueue();

      expect(statuses(), <QueueLineStatus>[QueueLineStatus.waiting, QueueLineStatus.refused]);
      expect(read().refusedCount, 1);
      expect(read().sentCount, 0);
    });

    test('le résultat d’une action absente de la liste reste ignoré', () async {
      await openedWithSlowList();
      gateway.emit(sentOutcome('autre'));
      await pumpEventQueue();
      gateway.firstListGate!.complete();
      await pumpEventQueue();
      expect(read().lines, hasLength(2));
      expect(statuses(), everyElement(QueueLineStatus.waiting));
    });
  });

  group('purge automatique', () {
    test('une action purgée pendant que l’écran est ouvert disparaît sans être « envoyée »', () async {
      await opened();
      // Purgée par la file à l'âge maximal, sans résultat, hors de tout « Réessayer ».
      gateway.items.removeWhere((OutboxPendingAction a) => a.idempotencyKey == 'k-complete');
      gateway.publish();
      await pumpEventQueue();

      expect(read().lines.map((QueueLine l) => l.key), <String>['k-cash']);
      expect(read().sentCount, 0);
      expect(read().refusedCount, 0);
      expect(read().allSent, isFalse);
    });

    test('une ligne qui a déjà un résultat reste affichée quand elle quitte la file', () async {
      await opened();
      gateway.deliver('k-complete');
      gateway.deliver('k-cash', refused: true);
      await pumpEventQueue();
      expect(statuses(), <QueueLineStatus>[QueueLineStatus.sent, QueueLineStatus.refused]);
    });
  });

  group('« Réessayer l’envoi »', () {
    test('sans réseau : relance le renvoi, le dit, ne perd aucune action', () async {
      await opened();
      network.online = false;

      await controller.retry();

      expect(gateway.retries, 1);
      expect(read().notice, QueueNotice.stillOffline);
      expect(read().retrying, isFalse);
      expect(read().lines, hasLength(2));
      expect(statuses(), everyElement(QueueLineStatus.waiting));
      expect(gateway.items, hasLength(2), reason: 'rien n’est supprimé de la file');
    });

    test('réseau présent mais actions non parties : le dit sans parler de réseau coupé', () async {
      await opened();
      await controller.retry();
      expect(read().notice, QueueNotice.stillWaiting);
      expect(read().waitingCount, 2);
    });

    test('un renvoi qui échoue garde toutes les actions', () async {
      await opened();
      gateway.retryError = StateError('panne');
      await controller.retry();
      expect(read().notice, QueueNotice.stillWaiting);
      expect(read().retrying, isFalse);
      expect(read().lines, hasLength(2));
      expect(gateway.items, hasLength(2));
    });

    test('au retour du réseau, la file se vide : tout est envoyé, sans message', () async {
      await opened();
      network.online = false;
      await controller.retry();
      expect(read().notice, QueueNotice.stillOffline);

      network.online = true;
      gateway.onRetry = () async => gateway.deliverAll();
      await controller.retry();

      expect(gateway.retries, 2);
      expect(read().allSent, isTrue);
      expect(read().notice, QueueNotice.none);
      expect(statuses(), everyElement(QueueLineStatus.sent));
    });

    test('un renvoi en cours n’est pas relancé par un second toucher', () async {
      await opened();
      final Completer<void> gate = Completer<void>();
      gateway.onRetry = () async {
        await gate.future;
        return <OutboxOutcome>[];
      };
      final Future<void> first = controller.retry();
      expect(read().retrying, isTrue);
      await controller.retry();
      expect(gateway.retries, 1);
      gate.complete();
      await first;
      expect(read().retrying, isFalse);
    });

    test('les résultats rendus par le renvoi comptent même si le flux est en retard', () async {
      await opened(<OutboxPendingAction>[completeAction()]);
      gateway.onRetry = () async {
        gateway.items.clear();
        return <OutboxOutcome>[sentOutcome('k-complete')];
      };
      await controller.retry();
      expect(read().allSent, isTrue);
    });

    test('une action sortie de la file sans résultat n’est pas dite envoyée', () async {
      await opened();
      gateway.onRetry = () async {
        // Purgée par la file sans résultat (âge maximal) : elle n'a pas été envoyée.
        gateway.items.removeWhere((OutboxPendingAction a) => a.idempotencyKey == 'k-complete');
        gateway.publish();
        await pumpEventQueue();
        return <OutboxOutcome>[];
      };
      await controller.retry();
      expect(read().lines.map((QueueLine l) => l.key), <String>['k-cash']);
      expect(statuses(), <QueueLineStatus>[QueueLineStatus.waiting]);
    });

    test('une action purgée sans résultat interdit « tout est envoyé », même après le renvoi', () async {
      await opened();
      gateway.onRetry = () async {
        gateway.items.removeWhere((OutboxPendingAction a) => a.idempotencyKey == 'k-complete');
        gateway.publish();
        await pumpEventQueue();
        return <OutboxOutcome>[sentOutcome('k-cash')];
      };
      gateway.items.removeWhere((OutboxPendingAction a) => a.idempotencyKey == 'k-cash');
      await controller.retry();
      // Une seule ligne reste, « envoyée » : l'autre a quitté la liste sans résultat.
      expect(statuses(), <QueueLineStatus>[QueueLineStatus.sent]);
      expect(read().leftUnsent, isTrue);
      expect(read().allSent, isFalse);

      // La trace survit aux publications suivantes de la liste.
      gateway.publish();
      await pumpEventQueue();
      expect(read().allSent, isFalse);
    });

    test('une action cachée en attente de son résultat interdit « tout est envoyé » jusqu’à ce qu’il arrive', () async {
      await opened();
      gateway.deliver('k-cash');
      gateway.items.removeWhere((OutboxPendingAction a) => a.idempotencyKey == 'k-complete');
      gateway.publish();
      await pumpEventQueue();
      expect(statuses(), <QueueLineStatus>[QueueLineStatus.sent]);
      expect(read().allSent, isFalse);

      gateway.emit(sentOutcome('k-complete'));
      await pumpEventQueue();
      expect(read().allSent, isTrue);
    });

    test('la trace d’une action sortie sans résultat est remise à zéro à la réouverture', () async {
      await opened();
      gateway.onRetry = () async {
        gateway.items.removeWhere((OutboxPendingAction a) => a.idempotencyKey == 'k-complete');
        gateway.publish();
        await pumpEventQueue();
        return <OutboxOutcome>[];
      };
      await controller.retry();
      expect(read().leftUnsent, isTrue);

      gateway.onRetry = null;
      controller.open();
      await pumpEventQueue();
      expect(read().leftUnsent, isFalse);
      gateway.deliver('k-cash');
      await pumpEventQueue();
      expect(read().allSent, isTrue);
    });

    test('sans lecture de la file, « Réessayer » ne fait rien', () async {
      gateway = FakeQueueGateway();
      container = queueContainer(gateway);
      await container.read(queueControllerProvider.notifier).retry();
      expect(gateway.retries, 0);
    });
  });

  test('fermer l’écran arrête le suivi de la file', () async {
    await opened(<OutboxPendingAction>[completeAction()]);
    controller.close();
    gateway.deliver('k-complete');
    await pumpEventQueue();
    expect(read().sentCount, 0);
  });
}
