import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/app.dart';
import 'package:passager/features/payment/unpaid_ride_controller.dart';
import 'package:passager/features/payment/wave_payment_controller.dart';
import 'package:passager/features/payment/wave_payment_gateway.dart';
import 'package:passager/features/ride/order/order_controller.dart';
import 'package:passager/features/ride/order/order_models.dart';
import 'package:passager/features/ride/order/ride_api.dart';
import 'package:passager/features/ride/price/xof_format.dart';
import 'package:passager/features/ride/tracking/tracked_ride.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../../support/auth_fakes.dart' show MemoryTokenStore;
import '../alert/alert_fakes.dart' show FakeNetworkStatus;
import '../ride/destination/support.dart' show usePhoneSurface;
import '../ride/order/support.dart';
import '../ride/tracking/support.dart';
import 'wave_payment_fakes.dart';

final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

const NetworkUnavailable offline = NetworkUnavailable(NetworkFailure.unreachable);
const Duration safetyInterval = Duration(seconds: 60);

ApiResponse unpaidPage() =>
    ridePage(<Map<String, Object?>>[listedRide(status: 'TERMINEE')]);
ApiResponse emptyPage() => ridePage(<Map<String, Object?>>[]);

/// L'app entière (vrai routeur, vrais accueil et suivi) sur un faux cœur.
Future<ProviderContainer> launch(
  WidgetTester tester, {
  required TrackingBackend backend,
  required FakeNetworkStatus network,
}) async {
  usePhoneSurface(tester);
  final FakeSession session = FakeSession(signedInSession())..endsSession = true;
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      rideApiProvider.overrideWithValue(
        RideApi(backend.client, runner: SessionRequestRunner(session)),
      ),
      sessionControllerProvider.overrideWith(() => session),
      tokenStoreProvider.overrideWithValue(MemoryTokenStore()),
      networkStatusProvider.overrideWithValue(network),
      wavePaymentGatewayProvider.overrideWithValue(FakeWavePaymentGateway()),
      checkoutOpenerProvider.overrideWithValue((Uri uri) async => true),
    ],
  );
  addTearDown(container.dispose);
  await tester.pumpWidget(
    UncontrolledProviderScope(container: container, child: const PassagerApp()),
  );
  await pumpFrames(tester);
  return container;
}

Future<void> tapButton(WidgetTester tester, String key) async {
  final Finder finder = find.byKey(ValueKey<String>(key));
  await tester.ensureVisible(finder);
  await tester.tap(find.descendant(of: finder, matching: find.byType(TextButton)));
  await pumpFrames(tester);
}

void expectCard() {
  expect(find.text(fr.unpaidRideTitle), findsOneWidget);
  expect(find.text(fr.unpaidRideText), findsOneWidget);
  expect(find.text(fr.priceAmount(formatXofNumber(500))), findsOneWidget);
  expect(find.text(fr.homeStatus), findsNothing);
}

void expectNormalHome() {
  expect(find.text(fr.homeStatus), findsOneWidget);
  expect(find.text(fr.unpaidRideTitle), findsNothing);
}

void main() {
  late FakeNetworkStatus network;
  late TrackingBackend backend;

  setUp(() {
    network = FakeNetworkStatus();
    backend = TrackingBackend()..listScript.add(emptyPage());
  });

  testWidgets('course terminée non payée : la carte remplace le contenu de l\'accueil', (
    WidgetTester tester,
  ) async {
    backend.unpaidScript.add(unpaidPage());

    await launch(tester, backend: backend, network: network);

    expectCard();
    expect(find.text('Gare routière'), findsOneWidget);
    expect(find.text(fr.unpaidRidePay), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('account-open')), findsOneWidget);
    expect(
      backend.unpaidCalls.last.query,
      <String, String>{'status': 'TERMINEE', 'limit': '1'},
    );
    expect(tester.takeException(), isNull);
  });

  testWidgets('aucune course à payer : accueil normal', (WidgetTester tester) async {
    await launch(tester, backend: backend, network: network);

    expectNormalHome();
    expect(tester.takeException(), isNull);
  });

  testWidgets('la course passe à PAYEE : la carte disparaît à la relecture', (
    WidgetTester tester,
  ) async {
    backend.unpaidScript.add(unpaidPage());
    await launch(tester, backend: backend, network: network);
    expectCard();

    backend.unpaidScript
      ..clear()
      ..add(emptyPage());
    await elapse(tester, safetyInterval);

    expectNormalHome();
    expect(tester.takeException(), isNull);
  });

  testWidgets('sans réseau : la carte reste, puis la relecture part au retour du réseau', (
    WidgetTester tester,
  ) async {
    backend.unpaidScript.add(unpaidPage());
    await launch(tester, backend: backend, network: network);

    backend.unpaidScript
      ..clear()
      ..add(offline);
    await elapse(tester, safetyInterval);

    expectCard();
    expect(find.text(fr.waveOfflineBanner), findsOneWidget);

    backend.unpaidScript
      ..clear()
      ..add(emptyPage());
    network.changes.add(true);
    await pumpFrames(tester);

    expectNormalHome();
    expect(tester.takeException(), isNull);
  });

  testWidgets('ouverture sans réseau : la carte apparaît au retour du réseau', (
    WidgetTester tester,
  ) async {
    backend.unpaidScript.add(offline);
    await launch(tester, backend: backend, network: network);
    expectNormalHome();

    backend.unpaidScript
      ..clear()
      ..add(unpaidPage());
    network.changes.add(true);
    await pumpFrames(tester);

    expectCard();
    expect(tester.takeException(), isNull);
  });

  testWidgets('première lecture en erreur serveur : la carte apparaît au tour suivant', (
    WidgetTester tester,
  ) async {
    backend.unpaidScript.addAll(<Object>[const ApiProblem(status: 503), unpaidPage()]);
    final ProviderContainer container = await launch(
      tester,
      backend: backend,
      network: network,
    );
    expectNormalHome();
    expect(container.read(unpaidRideProvider).offline, isFalse);

    await elapse(tester, safetyInterval);

    expect(backend.unpaidCalls, hasLength(2));
    expectCard();
    expect(tester.takeException(), isNull);
  });

  testWidgets('ouverture sans réseau puis délai dépassé : la carte apparaît au retour du réseau', (
    WidgetTester tester,
  ) async {
    backend.unpaidScript.addAll(<Object>[
      offline,
      const NetworkUnavailable(NetworkFailure.timeout),
      unpaidPage(),
    ]);
    await launch(tester, backend: backend, network: network);
    expectNormalHome();

    await elapse(tester, safetyInterval);
    expect(backend.unpaidCalls, hasLength(2));
    expectNormalHome();

    network.changes.add(true);
    await pumpFrames(tester);

    expect(backend.unpaidCalls, hasLength(3));
    expectCard();
    expect(tester.takeException(), isNull);
  });

  testWidgets('« Payer cette course » ouvre l\'écran de paiement', (WidgetTester tester) async {
    backend.unpaidScript.add(unpaidPage());
    backend.rideScript.add(trackedRideJson(status: 'TERMINEE'));
    await launch(tester, backend: backend, network: network);

    await tapButton(tester, 'unpaid-ride-pay');

    expect(find.byKey(const ValueKey<String>('wave-pay')), findsOneWidget);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('retour depuis l\'écran de paiement, sans réseau : la carte est affichée', (
    WidgetTester tester,
  ) async {
    backend = TrackingBackend()
      ..listScript.add(unpaidPage())
      ..rideScript.add(trackedRideJson(status: 'TERMINEE'))
      ..unpaidScript.add(offline);
    await launch(tester, backend: backend, network: network);
    expect(find.byKey(const ValueKey<String>('wave-back-home')), findsOneWidget);

    await tapButton(tester, 'wave-back-home');

    expectCard();
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('changement de compte : la réponse tardive du premier compte est ignorée', (
    WidgetTester tester,
  ) async {
    final Completer<ApiResponse> lateForA = Completer<ApiResponse>();
    final Completer<ApiResponse> pendingForB = Completer<ApiResponse>();
    backend.unpaidScript.addAll(<Object>[unpaidPage(), lateForA, pendingForB]);
    final ProviderContainer container = await launch(
      tester,
      backend: backend,
      network: network,
    );
    final FakeSession session =
        container.read(sessionControllerProvider.notifier) as FakeSession;
    expectCard();

    // Relecture du compte A, retenue.
    await elapse(tester, safetyInterval);
    expect(backend.unpaidCalls, hasLength(2));

    session.epoch++;
    session.openSession(userId: 'u-2');
    await pumpFrames(tester);

    // Vidé par le changement lui-même : la lecture de B n'a pas encore répondu.
    expect(backend.unpaidCalls, hasLength(3));
    expect(container.read(unpaidRideProvider).ride, isNull);
    expect(container.read(unpaidRideProvider).offline, isFalse);
    expectNormalHome();

    lateForA.complete(unpaidPage());
    await pumpFrames(tester);

    expect(container.read(unpaidRideProvider).ride, isNull);
    expectNormalHome();

    pendingForB.complete(emptyPage());
    await pumpFrames(tester);

    expect(container.read(unpaidRideProvider).ride, isNull);
    expectNormalHome();
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('déconnexion volontaire : état vidé, réponse tardive ignorée', (
    WidgetTester tester,
  ) async {
    final Completer<ApiResponse> lateReply = Completer<ApiResponse>();
    backend.unpaidScript.addAll(<Object>[unpaidPage(), lateReply]);
    final ProviderContainer container = await launch(
      tester,
      backend: backend,
      network: network,
    );
    final FakeSession session =
        container.read(sessionControllerProvider.notifier) as FakeSession;
    expectCard();

    await elapse(tester, safetyInterval);
    expect(backend.unpaidCalls, hasLength(2));

    session.epoch++;
    session.closeSession();
    await pumpFrames(tester);

    expect(container.read(unpaidRideProvider).ride, isNull);
    expect(container.read(unpaidRideProvider).offline, isFalse);
    expectNormalHome();

    lateReply.complete(unpaidPage());
    await pumpFrames(tester);

    expect(container.read(unpaidRideProvider).ride, isNull);
    expectNormalHome();

    // Sans session, plus aucune lecture : ni au rythme de sécurité, ni au retour
    // du réseau.
    await elapse(tester, safetyInterval);
    network.changes.add(true);
    await pumpFrames(tester);

    expect(backend.unpaidCalls, hasLength(2));
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('course terminée en Orange Money : aucune carte, pas de plantage', (
    WidgetTester tester,
  ) async {
    final Map<String, Object?> ride = listedRide(status: 'TERMINEE', method: 'ORANGE_MONEY');
    expect(() => PlacedRide.fromJson(ride), throwsFormatException);
    backend.unpaidScript.add(ridePage(<Map<String, Object?>>[ride]));

    final ProviderContainer container = await launch(
      tester,
      backend: backend,
      network: network,
    );

    expect(backend.unpaidCalls, hasLength(1));
    expect(container.read(unpaidRideProvider).ride, isNull);
    expectNormalHome();

    // Course illisible : la relire ne changerait rien, aucune boucle.
    await elapse(tester, safetyInterval);
    network.changes.add(true);
    await pumpFrames(tester);

    expect(backend.unpaidCalls, hasLength(1));
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox());
  });

  group('course quittée', () {
    TrackedRide ride(String status) =>
        TrackedRide.fromJson(trackedRideJson(status: status));

    Future<ProviderContainer> signedIn(FakeSession session) async {
      final ProviderContainer container = ProviderContainer(
        overrides: <Override>[sessionControllerProvider.overrideWith(() => session)],
      );
      addTearDown(container.dispose);
      await container.read(sessionControllerProvider.future);
      return container;
    }

    test('terminée : gardée ; payée : oubliée', () async {
      final ProviderContainer container = await signedIn(FakeSession(signedInSession()));
      final UnpaidRideController controller = container.read(unpaidRideProvider.notifier);

      controller.leftTracking(ride('TERMINEE'));
      expect(container.read(unpaidRideProvider).ride?.amountDueXof, 500);

      controller.leftTracking(ride('PAYEE'));
      expect(container.read(unpaidRideProvider).ride, isNull);
    });

    test('en cours : rien n\'est gardé', () async {
      final ProviderContainer container = await signedIn(FakeSession(signedInSession()));

      container.read(unpaidRideProvider.notifier).leftTracking(ride('EN_COURSE'));

      expect(container.read(unpaidRideProvider).ride, isNull);
    });

    test('fin de session : la course est oubliée', () async {
      final ProviderContainer container = await signedIn(
        FakeSession(signedInSession())..endsSession = true,
      );
      container.listen(unpaidRideProvider, (_, _) {});
      container.read(unpaidRideProvider.notifier).leftTracking(ride('TERMINEE'));

      await container
          .read(sessionControllerProvider.notifier)
          .endBecause(SessionEndReason.refreshExpired);

      expect(container.read(unpaidRideProvider).ride, isNull);
    });
  });
}
