import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/receipt/receipt_controller.dart';
import 'package:passager/features/receipt/receipt_gateway.dart';
import 'package:passager/features/receipt/receipt_models.dart';

import 'receipt_fakes.dart';

void main() {
  late FakeReceiptGateway gateway;
  late FakeSession session;
  late ProviderContainer container;

  setUp(() async {
    gateway = FakeReceiptGateway();
    session = FakeSession(signedInSession());
    container = ProviderContainer(
      overrides: <Override>[
        sessionControllerProvider.overrideWith(() => session),
        receiptGatewayProvider.overrideWithValue(gateway),
      ],
    );
    addTearDown(container.dispose);
    // Comme la racine de l'app : seul le gardien est écouté, jamais le reçu (écran fermé).
    container.listen(receiptSessionGuardProvider, (_, _) {});
    await container.read(sessionControllerProvider.future);
  });

  ReceiptState state() => container.read(receiptProvider);
  Future<void> load() => container.read(receiptProvider.notifier).load(rideId);

  test('reçu lu', () async {
    await load();
    expect(state().receipt, isNotNull);
    expect(state().failure, isNull);
    expect(state().loading, isFalse);
  });

  test('coupure ou panne après une lecture : le reçu reste', () async {
    await load();
    for (final ReceiptFailure failure in <ReceiptFailure>[
      ReceiptFailure.offline,
      ReceiptFailure.unavailable,
    ]) {
      gateway.answer = () => ReceiptFailed(failure);
      await load();
      expect(state().receipt, isNotNull);
      expect(state().failure, failure);
    }
  });

  test('refus après une lecture : le reçu est retiré', () async {
    await load();
    gateway.answer = () => const ReceiptFailed(ReceiptFailure.notFound);
    await load();
    expect(state().receipt, isNull);
  });

  test('un seul appel à la fois pour la même course', () async {
    gateway.gate = Completer<void>();
    final Future<void> first = load();
    await load();
    expect(gateway.asked, hasLength(1));
    gateway.gate!.complete();
    await first;
  });

  test('déconnexion sans écouteur du reçu : le reçu est effacé', () async {
    await load();
    expect(state().receipt, isNotNull);
    session.closeSession();
    await Future<void>.delayed(Duration.zero);
    expect(state().receipt, isNull);
    expect(state().rideId, isNull);
    expect(state().ownerId, isNull);
  });

  test('fin de session : le reçu est effacé', () async {
    await load();
    session.endsSession = true;
    await session.endBecause(SessionEndReason.refreshRejected);
    await Future<void>.delayed(Duration.zero);
    expect(state().receipt, isNull);
  });

  test('autre compte : le reçu du précédent est effacé', () async {
    await load();
    session.openSession(userId: 'u-autre');
    await Future<void>.delayed(Duration.zero);
    expect(state().receipt, isNull);
  });

  test('réponse arrivée après un changement de compte : ignorée', () async {
    gateway.gate = Completer<void>();
    final Future<void> pending = load();
    session.openSession(userId: 'u-autre');
    await Future<void>.delayed(Duration.zero);
    gateway.gate!.complete();
    await pending;
    expect(state().receipt, isNull);
  });

  test('sans session : aucun appel', () async {
    session.closeSession();
    await Future<void>.delayed(Duration.zero);
    await load();
    expect(gateway.asked, isEmpty);
    expect(state().failure, ReceiptFailure.session);
  });
}
