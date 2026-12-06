import 'dart:async';

import 'package:chauffeur/features/alert/alert_controller.dart';
import 'package:chauffeur/features/alert/alert_gateway.dart';
import 'package:chauffeur/features/alert/alert_models.dart';
import 'package:chauffeur/features/alert/alert_state.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'alert_fakes.dart';

void main() {
  late FakeAlertGateway gateway;
  late FakeNetworkStatus network;
  late ProviderContainer container;

  AlertController controller() => container.read(alertControllerProvider.notifier);
  AlertState state() => container.read(alertControllerProvider);

  /// Laisse les lectures asynchrones (état du réseau) se terminer.
  Future<void> settle() => Future<void>.delayed(Duration.zero);

  setUp(() {
    gateway = FakeAlertGateway();
    network = FakeNetworkStatus();
    container = alertContainer(gateway, network: network);
    // Le provider est gardé en vie pendant le test.
    container.listen(alertControllerProvider, (AlertState? _, AlertState _) {});
  });

  test('à l\'ouverture : confirmation, rien n\'est envoyé', () async {
    controller().open(demoRideId);
    await settle();

    expect(state().phase, AlertPhase.confirm);
    expect(state().rideId, demoRideId);
    expect(state().offline, isFalse);
    expect(gateway.sent, isEmpty);
  });

  test('« Envoyer l\'alerte » : le cœur répond 201, l\'alerte est envoyée', () async {
    controller().open(demoRideId);
    await settle();

    await controller().send();

    expect(state().phase, AlertPhase.sent);
    expect(gateway.sent, hasLength(1));
    expect(gateway.sent.single.$1, demoRideId);
    expect(IdempotencyKey.isValid(gateway.sent.single.$2), isTrue);
  });

  test('un double toucher n\'envoie qu\'une alerte (même clé, un seul appel)', () async {
    gateway.gate = Completer<void>();
    controller().open(demoRideId);
    await settle();

    final Future<void> first = controller().send();
    expect(state().phase, AlertPhase.sending);
    final Future<void> second = controller().send();
    await second;
    gateway.gate!.complete();
    await first;

    expect(gateway.sent, hasLength(1));
    expect(state().phase, AlertPhase.sent);
  });

  test('un changement du fournisseur pendant l\'envoi ne remet pas l\'état à zéro', () async {
    gateway.gate = Completer<void>();
    controller().open(demoRideId);
    await settle();

    final Future<void> sending = controller().send();
    container.invalidate(alertGatewayProvider);
    await settle();

    expect(state().rideId, demoRideId);
    expect(state().phase, AlertPhase.sending);

    gateway.gate!.complete();
    await sending;

    expect(state().rideId, demoRideId);
    expect(state().phase, AlertPhase.sent);
    expect(gateway.sent, hasLength(1));
  });

  test('après « envoyée », un nouveau toucher n\'envoie rien', () async {
    controller().open(demoRideId);
    await settle();
    await controller().send();

    await controller().send();

    expect(gateway.sent, hasLength(1));
  });

  test('aucune réponse du cœur : jamais « envoyée », la clé est gardée au renvoi', () async {
    gateway.answer = () => const AlertRetry(AlertFailure.network);
    controller().open(demoRideId);
    await settle();

    await controller().send();

    expect(state().phase, AlertPhase.failed);
    expect(state().failure, AlertFailure.network);
    expect(state().canSend, isTrue);

    gateway.answer = null;
    await controller().send();

    expect(gateway.sent, hasLength(2));
    expect(gateway.sent[1].$2, gateway.sent[0].$2, reason: 'même clé : une seule alerte côté cœur');
    expect(state().phase, AlertPhase.sent);
  });

  test('aucun renvoi automatique après un échec', () async {
    gateway.answer = () => const AlertRetry(AlertFailure.serverBusy);
    controller().open(demoRideId);
    await settle();
    await controller().send();

    await Future<void>.delayed(const Duration(milliseconds: 50));

    expect(gateway.sent, hasLength(1));
    expect(state().phase, AlertPhase.failed);
  });

  test('409 RIDE_NOT_ACTIVE : refusée, jamais « envoyée », pas de renvoi', () async {
    gateway.answer = () => const AlertRefused(AlertFailure.notActive, traceId: 'tr-9');
    controller().open(demoRideId);
    await settle();

    await controller().send();

    expect(state().phase, AlertPhase.failed);
    expect(state().failure, AlertFailure.notActive);
    expect(state().traceId, 'tr-9');
    expect(state().canSend, isFalse);

    await controller().send();
    expect(gateway.sent, hasLength(1));
  });

  test('un refus définitif épuise la clé : un nouvel essai en génère une autre', () async {
    gateway.answer = () => const AlertRefused(AlertFailure.forbidden);
    controller().open(demoRideId);
    await settle();
    await controller().send();

    gateway.answer = null;
    controller().open(demoRideId);
    await settle();
    await controller().send();

    expect(gateway.sent, hasLength(2));
    expect(gateway.sent[1].$2, isNot(gateway.sent[0].$2));
  });

  test('une seconde alerte après « envoyée » part avec une nouvelle clé', () async {
    controller().open(demoRideId);
    await settle();
    await controller().send();

    controller().open(demoRideId);
    await settle();
    await controller().send();

    expect(gateway.sent, hasLength(2));
    expect(gateway.sent[1].$2, isNot(gateway.sent[0].$2));
  });

  test('annuler après un échec sans réponse puis rouvrir : la même clé est rejouée', () async {
    gateway.answer = () => const AlertRetry(AlertFailure.network);
    controller().open(demoRideId);
    await settle();
    await controller().send();

    gateway.answer = null;
    controller().open(demoRideId);
    await settle();
    expect(state().phase, AlertPhase.confirm);
    await controller().send();

    expect(gateway.sent[1].$2, gateway.sent[0].$2);
  });

  test('une autre course n\'hérite jamais de la clé de la précédente', () async {
    gateway.answer = () => const AlertRetry(AlertFailure.network);
    controller().open(demoRideId);
    await settle();
    await controller().send();

    gateway.answer = null;
    controller().open('11111111-2222-4333-8444-555555555555');
    await settle();
    await controller().send();

    expect(gateway.sent[1].$2, isNot(gateway.sent[0].$2));
    expect(gateway.sent[1].$1, '11111111-2222-4333-8444-555555555555');
  });

  test('erreur interne : rien n\'est affirmé, la clé est gardée', () async {
    gateway.error = StateError('boum');
    controller().open(demoRideId);
    await settle();

    await controller().send();

    expect(state().phase, AlertPhase.failed);
    expect(state().failure, AlertFailure.unexpected);
    expect(state().canSend, isTrue);

    gateway.error = null;
    await controller().send();
    expect(gateway.sent[1].$2, gateway.sent[0].$2);
    expect(state().phase, AlertPhase.sent);
  });

  test('un succès autre que 201 n\'est pas « envoyée »', () async {
    gateway.answer = () => const AlertUnconfirmed();
    controller().open(demoRideId);
    await settle();

    await controller().send();

    expect(state().phase, AlertPhase.failed);
    expect(state().failure, AlertFailure.unexpected);
  });

  test('sans réseau : l\'envoi est inactif et rien ne part', () async {
    network.online = false;
    controller().open(demoRideId);
    await settle();

    expect(state().offline, isTrue);
    expect(state().canSend, isFalse);
    await controller().send();

    expect(gateway.sent, isEmpty);
    expect(state().phase, AlertPhase.confirm);
  });

  test('le retour du réseau réactive l\'envoi, sa perte le désactive', () async {
    network.online = false;
    controller().open(demoRideId);
    await settle();

    network.changes.add(true);
    await settle();
    expect(state().offline, isFalse);
    expect(state().canSend, isTrue);

    network.changes.add(false);
    await settle();
    expect(state().offline, isTrue);
  });

  test('état du réseau illisible : le chauffeur n\'est pas bloqué', () async {
    network.error = StateError('illisible');
    controller().open(demoRideId);
    await settle();

    expect(state().offline, isFalse);
    await controller().send();
    expect(state().phase, AlertPhase.sent);
  });

  test('sans course ouverte, rien ne part', () async {
    await controller().send();

    expect(gateway.sent, isEmpty);
  });
}
