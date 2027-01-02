import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/rides/my_rides_controller.dart';
import 'package:passager/features/rides/my_rides_gateway.dart';
import 'package:passager/features/rides/my_rides_models.dart';

import '../alert/alert_fakes.dart' show FakeNetworkStatus;
import '../ride/order/support.dart' show FakeSession, signedInSession;
import 'my_rides_fakes.dart';

void main() {
  late FakeMyRidesGateway gateway;
  late FakeNetworkStatus network;
  late FakeSession session;

  setUp(() {
    gateway = FakeMyRidesGateway();
    network = FakeNetworkStatus();
    session = FakeSession(signedInSession());
  });

  Future<ProviderContainer> container() async {
    final ProviderContainer container = ProviderContainer(
      overrides: <Override>[
        sessionControllerProvider.overrideWith(() => session),
        myRidesGatewayProvider.overrideWithValue(gateway),
        networkStatusProvider.overrideWithValue(network),
      ],
    );
    addTearDown(container.dispose);
    container.listen(sessionControllerProvider, (_, _) {});
    container.listen(myRidesSessionGuardProvider, (_, _) {});
    await container.read(sessionControllerProvider.future);
    return container;
  }

  MyRidesResult pages(String? cursor) => cursor == null
      ? MyRidesPage(<MyRide>[myRide(id: 'a')], nextCursor: 'c1')
      : MyRidesPage(<MyRide>[myRide(id: 'a'), myRide(id: 'b')]);

  List<String> ids(MyRidesState state) =>
      <String>[for (final MyRide ride in state.rides ?? <MyRide>[]) ride.id];

  test('première page, puis les courses plus anciennes sans doublon', () async {
    gateway.answer = pages;
    final ProviderContainer c = await container();
    final MyRidesController controller = c.read(myRidesProvider.notifier);

    await controller.load();
    expect(ids(c.read(myRidesProvider)), <String>['a']);
    expect(c.read(myRidesProvider).nextCursor, 'c1');

    await controller.loadMore();
    expect(ids(c.read(myRidesProvider)), <String>['a', 'b']);
    expect(c.read(myRidesProvider).nextCursor, isNull);
    expect(gateway.asked, <String?>[null, 'c1']);

    await controller.loadMore();
    expect(gateway.asked, hasLength(2));
  });

  test('la relecture remplace la liste : une course disparue n\'est pas gardée', () async {
    gateway.answer = pages;
    final ProviderContainer c = await container();
    final MyRidesController controller = c.read(myRidesProvider.notifier);
    await controller.load();
    await controller.loadMore();

    gateway.answer = (_) => MyRidesPage(<MyRide>[myRide(id: 'z')]);
    await controller.load();

    expect(ids(c.read(myRidesProvider)), <String>['z']);
  });

  test('sans réseau ou panne : la liste chargée reste', () async {
    gateway.answer = pages;
    final ProviderContainer c = await container();
    final MyRidesController controller = c.read(myRidesProvider.notifier);
    await controller.load();

    gateway.answer = (_) => const MyRidesFailed(MyRidesFailure.offline);
    await controller.load();
    expect(ids(c.read(myRidesProvider)), <String>['a']);
    expect(c.read(myRidesProvider).offline, isTrue);

    gateway.answer = (_) => const MyRidesFailed(MyRidesFailure.unavailable);
    await controller.load();
    expect(ids(c.read(myRidesProvider)), <String>['a']);
    expect(c.read(myRidesProvider).offline, isFalse);
    expect(c.read(myRidesProvider).failure, MyRidesFailure.unavailable);
  });

  test('échec des courses plus anciennes : les courses affichées restent', () async {
    gateway.answer = pages;
    final ProviderContainer c = await container();
    final MyRidesController controller = c.read(myRidesProvider.notifier);
    await controller.load();

    gateway.answer = (_) => const MyRidesFailed(MyRidesFailure.unavailable);
    await controller.loadMore();

    expect(ids(c.read(myRidesProvider)), <String>['a']);
    expect(c.read(myRidesProvider).moreFailed, isTrue);
    expect(c.read(myRidesProvider).nextCursor, 'c1');
  });

  test('403 : la liste gardée est retirée', () async {
    gateway.answer = pages;
    final ProviderContainer c = await container();
    final MyRidesController controller = c.read(myRidesProvider.notifier);
    await controller.load();

    gateway.answer = (_) => const MyRidesFailed(MyRidesFailure.forbidden);
    await controller.load();

    expect(c.read(myRidesProvider).rides, isNull);
    expect(c.read(myRidesProvider).failure, MyRidesFailure.forbidden);
  });

  test('retour du réseau : la liste est relue', () async {
    gateway.answer = pages;
    final ProviderContainer c = await container();
    final MyRidesController controller = c.read(myRidesProvider.notifier);
    controller.show();
    await Future<void>.delayed(Duration.zero);

    network.changes.add(false);
    await Future<void>.delayed(Duration.zero);
    expect(c.read(myRidesProvider).offline, isTrue);

    network.changes.add(true);
    await Future<void>.delayed(Duration.zero);
    expect(gateway.asked, <String?>[null, null]);
    expect(c.read(myRidesProvider).offline, isFalse);
    controller.hide();
  });

  test('déconnexion : la liste est effacée et la réponse en vol ignorée', () async {
    gateway.answer = pages;
    final ProviderContainer c = await container();
    final MyRidesController controller = c.read(myRidesProvider.notifier);
    await controller.load();

    gateway.gate = Completer<void>();
    final Future<void> reading = controller.load();
    session.closeSession();
    await Future<void>.delayed(Duration.zero);
    gateway.gate!.complete();
    await reading;

    expect(c.read(myRidesProvider).rides, isNull);
    expect(c.read(myRidesProvider).ownerId, isNull);
  });

  test('changement de compte sans déconnexion : la liste de A n\'est jamais montrée à B', () async {
    gateway.answer = pages;
    final ProviderContainer c = await container();
    final MyRidesController controller = c.read(myRidesProvider.notifier);
    await controller.load();

    // Une lecture de A est encore en vol au moment du changement.
    gateway.gate = Completer<void>();
    final Future<void> reading = controller.load();
    final List<MyRidesState> seen = <MyRidesState>[];
    c.listen<MyRidesState>(myRidesProvider, (_, MyRidesState next) => seen.add(next));

    session.openSession(userId: 'u-2');
    await Future<void>.delayed(Duration.zero);
    expect(c.read(myRidesProvider).rides, isNull);
    expect(c.read(myRidesProvider).ownerId, isNull);

    gateway.gate!.complete();
    await reading;
    gateway.gate = null;
    // La lecture de B échoue : rien de A ne reste à montrer.
    gateway.answer = (_) => const MyRidesFailed(MyRidesFailure.offline);
    await controller.load();

    expect(c.read(myRidesProvider).ownerId, 'u-2');
    expect(c.read(myRidesProvider).rides, isNull);
    expect(seen.where((MyRidesState state) => state.rides != null), isEmpty);
  });

  test('session expirée : la liste est effacée', () async {
    gateway.answer = pages;
    final ProviderContainer c = await container();
    await c.read(myRidesProvider.notifier).load();
    expect(ids(c.read(myRidesProvider)), <String>['a']);

    session.endsSession = true;
    await session.endBecause(SessionEndReason.refreshExpired);
    await Future<void>.delayed(Duration.zero);

    expect(c.read(sessionControllerProvider).value, isA<SessionExpired>());
    expect(c.read(myRidesProvider).rides, isNull);
    expect(c.read(myRidesProvider).ownerId, isNull);
  });

  test('sans session : aucun appel', () async {
    session = FakeSession(const SessionSignedOut());
    final ProviderContainer c = await container();

    await c.read(myRidesProvider.notifier).load();

    expect(gateway.asked, isEmpty);
  });
}
