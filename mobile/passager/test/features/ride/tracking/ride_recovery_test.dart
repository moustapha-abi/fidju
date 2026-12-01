import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/app.dart';
import 'package:passager/features/ride/order/order_controller.dart';
import 'package:passager/features/ride/order/ride_api.dart';
import 'package:passager/features/ride/price/xof_format.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../../../support/auth_fakes.dart' show MemoryTokenStore;
import '../destination/support.dart' show usePhoneSurface;
import '../order/support.dart';
import '../price/support.dart' show problem;

final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

/// Lance l'app complète (vrai routeur, vrais accueil et suivi) sur un faux cœur
/// et une session simulée, puis laisse passer la lecture de la session et celle
/// de `listRides`.
Future<ProviderContainer> launch(
  WidgetTester tester, {
  required OrderBackend backend,
  SessionState? session,
}) async {
  usePhoneSurface(tester);
  final FakeSession fakeSession = FakeSession(session ?? signedInSession());
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      rideApiProvider.overrideWithValue(
        RideApi(backend.client, runner: SessionRequestRunner(fakeSession)),
      ),
      sessionControllerProvider.overrideWith(() => fakeSession),
      tokenStoreProvider.overrideWithValue(MemoryTokenStore()),
    ],
  );
  addTearDown(container.dispose);
  await tester.pumpWidget(
    UncontrolledProviderScope(container: container, child: const PassagerApp()),
  );
  // Le suivi tourne sans fin (cercle de chargement) : pas de `pumpAndSettle`.
  await pumpFrames(tester);
  return container;
}

void expectHome(WidgetTester tester) {
  expect(find.text(fr.homeStatus), findsOneWidget);
  expect(find.byKey(const ValueKey<String>('tracking-content')), findsNothing);
  expect(tester.takeException(), isNull);
}

void main() {
  group('course en cours retrouvée au lancement', () {
    testWidgets("une course ouverte : l'app s'ouvre sur le suivi", (WidgetTester tester) async {
      final OrderBackend backend = OrderBackend()
        ..listScript.add(ridePage(<Map<String, Object?>>[listedRide(status: 'RECHERCHE')]));

      final ProviderContainer container = await launch(tester, backend: backend);

      expect(find.byKey(const ValueKey<String>('tracking-content')), findsOneWidget);
      expect(find.text(fr.trackingSearchingTitle), findsOneWidget);
      expect(find.text('Gare routière'), findsOneWidget);
      expect(find.byIcon(Icons.flag_outlined), findsOneWidget);
      expect(
        find.text(fr.trackingSummary(formatXofNumber(500), fr.pricePaymentWave)),
        findsOneWidget,
      );
      expect(find.text(fr.homeStatus), findsNothing);
      expect(backend.listCalls, hasLength(1));
      expect(backend.listCalls.single.path, ApiOperation.listRides.path);
      expect(container.read(orderProvider).phase, OrderPhase.placed);
      expect(tester.takeException(), isNull);
    });

    testWidgets("DISPATCH_OPERATEUR, ACCEPTEE, SUR_PLACE, EN_COURSE : l'accueil, rien n'est repris", (
      WidgetTester tester,
    ) async {
      for (final String status in <String>['DISPATCH_OPERATEUR', 'ACCEPTEE', 'SUR_PLACE', 'EN_COURSE']) {
        final OrderBackend backend = OrderBackend()
          ..listScript.add(ridePage(<Map<String, Object?>>[listedRide(status: status)]));

        await launch(tester, backend: backend);

        expectHome(tester);
        await tester.pumpWidget(const SizedBox());
      }
    });

    testWidgets('DEMANDEE et RECHERCHE ouvrent le suivi', (WidgetTester tester) async {
      for (final String status in RideApi.resumableStatuses) {
        final OrderBackend backend = OrderBackend()
          ..listScript.add(ridePage(<Map<String, Object?>>[listedRide(status: status)]));

        await launch(tester, backend: backend);

        expect(
          find.byKey(const ValueKey<String>('tracking-content')),
          findsOneWidget,
          reason: status,
        );
        await tester.pumpWidget(const SizedBox());
      }
    });

    testWidgets("sans libellé d'arrivée : le suivi montre le montant et le mode seulement", (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend()
        ..listScript.add(ridePage(<Map<String, Object?>>[listedRide(method: 'CASH', label: null)]));

      await launch(tester, backend: backend);

      expect(
        find.text(fr.trackingSummary(formatXofNumber(500), fr.pricePaymentCash)),
        findsOneWidget,
      );
      expect(find.text(fr.trackingNoRide), findsNothing);
      expect(find.byIcon(Icons.flag_outlined), findsNothing);
      expect(find.byIcon(Icons.payments_outlined), findsOneWidget);
    });

    testWidgets("aucune course : l'accueil", (WidgetTester tester) async {
      final OrderBackend backend = OrderBackend()
        ..listScript.add(ridePage(<Map<String, Object?>>[]));

      await launch(tester, backend: backend);

      expect(backend.listCalls, hasLength(1));
      expectHome(tester);
    });

    testWidgets("courses TERMINEE, PAYEE et ANNULEE seulement : l'accueil, rien n'est repris", (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend()
        ..listScript.add(
          ridePage(<Map<String, Object?>>[
            listedRide(status: 'TERMINEE'),
            listedRide(status: 'PAYEE'),
            listedRide(status: 'ANNULEE'),
          ]),
        );

      await launch(tester, backend: backend);

      expectHome(tester);
    });

    testWidgets("sans réseau : l'accueil reste utilisable, sans plantage", (
      WidgetTester tester,
    ) async {
      final OrderBackend backend = OrderBackend()
        ..listScript.add(const NetworkUnavailable(NetworkFailure.unreachable));

      await launch(tester, backend: backend);

      expect(backend.listCalls, hasLength(1));
      expectHome(tester);
    });

    testWidgets("erreur du cœur ou page illisible : l'accueil", (WidgetTester tester) async {
      for (final Object error in <Object>[
        problem(500),
        const NetworkUnavailable(NetworkFailure.timeout),
        ApiResponse(
          status: 200,
          headers: const <String, String>{},
          json: const <String, Object?>{'inattendu': true},
        ),
      ]) {
        final OrderBackend backend = OrderBackend()..listScript.add(error);

        await launch(tester, backend: backend);

        expectHome(tester);
        await tester.pumpWidget(const SizedBox());
      }
    });

    testWidgets("sans session : aucune lecture, l'accueil", (WidgetTester tester) async {
      final OrderBackend backend = OrderBackend()
        ..listScript.add(ridePage(<Map<String, Object?>>[listedRide()]));

      await launch(tester, backend: backend, session: signedOutSession());

      expect(backend.listCalls, isEmpty);
      expectHome(tester);
    });
  });
}
