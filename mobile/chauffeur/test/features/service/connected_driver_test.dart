import 'dart:async';
import 'dart:convert';

import 'package:chauffeur/features/service/identity/connected_driver_controller.dart';
import 'package:chauffeur/features/service/identity/connected_driver_gateway.dart';
import 'package:chauffeur/features/service/identity/connected_driver_store.dart';
import 'package:chauffeur/features/service/service_scope_listener.dart';
import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'service_fakes.dart';

/// Chauffeur connecté (issue #837) : texte, lecture du profil, mémoire du téléphone.

class _Network implements NetworkStatus {
  final StreamController<bool> changes = StreamController<bool>.broadcast();

  @override
  Future<bool> get isOnline async => true;

  @override
  Stream<bool> get onlineChanges => changes.stream;
}

class _ProfileTransport implements ShiftTransport {
  _ProfileTransport(this.status, this.body);

  final int status;
  final Object? body;
  final List<ApiOperation> read = <ApiOperation>[];

  @override
  Future<ApiResponse> get(ApiOperation operation, {String? path}) async {
    read.add(operation);
    return ApiResponse(status: status, headers: const <String, String>{}, json: body);
  }

  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}

Future<ProviderContainer> _start(
  FakeConnectedDriverGateway gateway,
  DriverLabelTrace trace, {
  NetworkStatus? network,
}) async {
  final ProviderContainer container = serviceContainer(
    FakeShiftGateway(),
    driver: gateway,
    driverTrace: trace,
    network: network,
  );
  container.listen(connectedDriverProvider, (String? _, String? _) {});
  await pumpEventQueue();
  return container;
}

void main() {
  group('texte affiché', () {
    test('prénom et initiale du nom', () {
      expect(connectedDriverLabel('Modou', 'Diatta'), 'Modou\u00a0D.');
      expect(connectedDriverLabel(' Mamadou Lamine ', ' émile '), 'Mamadou Lamine\u00a0É.');
    });

    test('sans nom de famille : le prénom seul ; sans prénom : rien', () {
      expect(connectedDriverLabel('Modou', null), 'Modou');
      expect(connectedDriverLabel('Modou', '  '), 'Modou');
      expect(connectedDriverLabel(null, 'Diatta'), isNull);
      expect(connectedDriverLabel('  ', 'Diatta'), isNull);
    });
  });

  group('lecture de getMyProfile', () {
    test('ne garde que le compte et le texte : ni numéro, ni nom entier', () async {
      final _ProfileTransport transport = _ProfileTransport(200, <String, Object?>{
        'id': demoDriverId,
        'phoneNumber': '+221770000000',
        'firstName': 'Modou',
        'lastName': 'Diatta',
      });

      final ConnectedDriver driver = await ApiConnectedDriverGateway(transport).load();

      expect(transport.read, <ApiOperation>[ApiOperation.getMyProfile]);
      expect(driver.userId, demoDriverId);
      expect(driver.label, 'Modou\u00a0D.');
      expect('$driver', isNot(contains('Modou')));
    });

    test('réponse hors contrat : rien n\'est déduit', () {
      for (final Object? body in <Object?>[
        null,
        <String, Object?>{'firstName': 'Modou'},
        <String, Object?>{'id': demoDriverId, 'firstName': 4},
      ]) {
        expect(
          ApiConnectedDriverGateway(_ProfileTransport(200, body)).load(),
          throwsA(isA<UnexpectedProfileResponse>()),
        );
      }
    });
  });

  group('mémoire du téléphone', () {
    test('seul le texte affiché est gardé, rattaché au compte', () async {
      final DriverLabelTrace trace = DriverLabelTrace();
      final ProviderContainer container = await _start(FakeConnectedDriverGateway(label: 'Modou D.'), trace);

      expect(container.read(connectedDriverProvider), 'Modou D.');
      expect(jsonDecode(trace.raw!), <String, Object?>{'user': demoDriverId, 'label': 'Modou D.'});
      expect(trace.secure.values.keys, <String>[SecureConnectedDriverStore.key]);
    });

    test('sans réseau : le texte de la même session reste ; jamais lu : rien', () async {
      final DriverLabelTrace trace = DriverLabelTrace();
      await trace.store.write(userId: demoDriverId, label: 'Modou D.');
      final FakeConnectedDriverGateway offline = FakeConnectedDriverGateway()
        ..loadError = const NetworkUnavailable(NetworkFailure.unreachable);

      expect((await _start(offline, trace)).read(connectedDriverProvider), 'Modou D.');
      expect((await _start(offline, DriverLabelTrace())).read(connectedDriverProvider), isNull);
    });

    test('le texte d\'un autre compte n\'est pas affiché et est effacé', () async {
      final DriverLabelTrace trace = DriverLabelTrace();
      await trace.store.write(userId: demoDriverId, label: 'Modou D.');
      trace.userId = 'chauffeur-2';
      final FakeConnectedDriverGateway offline = FakeConnectedDriverGateway()
        ..loadError = const NetworkUnavailable(NetworkFailure.unreachable);

      final ProviderContainer container = await _start(offline, trace);

      expect(container.read(connectedDriverProvider), isNull);
      expect(trace.raw, isNull);
    });

    test('sans session : aucune lecture du profil', () async {
      final FakeConnectedDriverGateway gateway = FakeConnectedDriverGateway(label: 'Modou D.');

      final ProviderContainer container = await _start(gateway, DriverLabelTrace()..userId = null);

      expect(container.read(connectedDriverProvider), isNull);
      expect(gateway.loadCount, 0);
    });

    test('réponse pour un autre compte : écartée', () async {
      final DriverLabelTrace trace = DriverLabelTrace();

      final ProviderContainer container = await _start(
        FakeConnectedDriverGateway(label: 'Awa S.', userId: 'chauffeur-2'),
        trace,
      );

      expect(container.read(connectedDriverProvider), isNull);
      expect(trace.raw, isNull);
    });

    test('profil sans prénom : le texte gardé est effacé', () async {
      final DriverLabelTrace trace = DriverLabelTrace();
      await trace.store.write(userId: demoDriverId, label: 'Modou D.');

      final ProviderContainer container = await _start(FakeConnectedDriverGateway(), trace);

      expect(container.read(connectedDriverProvider), isNull);
      expect(trace.raw, isNull);
    });

    test('au retour du réseau, le profil est relu', () async {
      final _Network network = _Network();
      final FakeConnectedDriverGateway gateway = FakeConnectedDriverGateway(label: 'Modou D.')
        ..loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      final ProviderContainer container = await _start(gateway, DriverLabelTrace(), network: network);
      expect(container.read(connectedDriverProvider), isNull);

      gateway.loadError = null;
      network.changes.add(true);
      await pumpEventQueue();

      expect(container.read(connectedDriverProvider), 'Modou D.');
    });
  });

  group('fin de session', () {
    final Map<String, Future<void> Function(ServiceScopeListener)> ends =
        <String, Future<void> Function(ServiceScopeListener)>{
          'déconnexion ou autre compte': (ServiceScopeListener l) => l.onUserChanged(),
          'expiration, révocation ou jeton refusé': (ServiceScopeListener l) => l.onSessionExpired(),
        };

    for (final MapEntry<String, Future<void> Function(ServiceScopeListener)> end in ends.entries) {
      test('${end.key} : texte effacé du téléphone et de la mémoire', () async {
        final DriverLabelTrace trace = DriverLabelTrace();
        final ProviderContainer container = await _start(FakeConnectedDriverGateway(label: 'Modou D.'), trace);
        expect(trace.raw, isNotNull);

        trace.userId = null;
        final Provider<ServiceScopeListener> listener = Provider<ServiceScopeListener>(ServiceScopeListener.new);
        await end.value(container.read(listener));
        await pumpEventQueue();

        expect(trace.raw, isNull);
        expect(container.read(connectedDriverProvider), isNull);
      });
    }

    test('réponse arrivée après la fin de session : ni affichée ni gardée', () async {
      final DriverLabelTrace trace = DriverLabelTrace();
      final Completer<void> gate = Completer<void>();
      final ProviderContainer container = await _start(
        FakeConnectedDriverGateway(label: 'Modou D.')..gate = gate,
        trace,
      );

      trace.userId = null;
      final Provider<ServiceScopeListener> listener = Provider<ServiceScopeListener>(ServiceScopeListener.new);
      await container.read(listener).onUserChanged();
      gate.complete();
      await pumpEventQueue();

      expect(container.read(connectedDriverProvider), isNull);
      expect(trace.raw, isNull);
    });
  });
}
