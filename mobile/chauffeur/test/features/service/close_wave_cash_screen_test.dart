import 'dart:async';

import 'package:chauffeur/features/offer/offer_format.dart';
import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/payment/cash_models.dart';
import 'package:chauffeur/features/payment/wave_qr_gateway.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeCashGateway, IdleWaveQrGateway;
import '../ride/ride_fakes.dart' show FakeRideGateway, demoRideId, waveCompleted, wavePaid;
import 'service_fakes.dart';

/// Refus « paiement Wave en attente » de la fermeture : « Encaisser en espèces »
/// quand le cœur désigne exactement une course (issue #583, partie 3 ; maquette
/// `c_fin_wave`). Avec plusieurs courses, comportement d'avant : aucun encaissement.
void main() {
  setUpAll(DakarTime.ensureInitialized);

  final AppLocalizations fr = frTexts();
  late FakeCloseGateway close;
  late FakeCashGateway cash;
  late FakeRideGateway rides;

  const PendingWaveRide pending = PendingWaveRide(rideId: demoRideId, amountDueXof: 500);
  const PendingWaveRide other = PendingWaveRide(rideId: 'autre-course', amountDueXof: 700);

  setUp(() {
    close = FakeCloseGateway();
    cash = FakeCashGateway();
    rides = FakeRideGateway(ride: waveCompleted());
  });

  Finder button(String label) => find.widgetWithText(ServiceButton, label);

  String xof(int amount) => fr.offerAmountValue(formatXof(amount));

  List<Override> cashOverrides() => <Override>[
    cashGatewayProvider.overrideWithValue(cash),
    waveQrGatewayProvider.overrideWithValue(IdleWaveQrGateway()),
    rideGatewayProvider.overrideWithValue(rides),
  ];

  /// Service ouvert, relevé de fin envoyé : la réponse de la fermeture est celle de `close`.
  Future<ProviderContainer> closeShiftOnce(WidgetTester tester) async {
    final ProviderContainer container = await pumpService(
      tester,
      FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
      close: close,
      extra: cashOverrides(),
    );
    await tester.tap(button(fr.serviceCloseShift));
    await tester.pumpAndSettle();
    await typeKm(tester, '12538');
    await tester.tap(button(fr.serviceOdometerValidate));
    await tester.pumpAndSettle();
    return container;
  }

  /// Fermeture refusée par le cœur avec [pendingRides].
  Future<ProviderContainer> refused(
    WidgetTester tester,
    List<PendingWaveRide> pendingRides, {
    String? traceId,
  }) {
    close.answer = (int km) => CloseRefused(
      CloseFailure.wavePaymentPending,
      traceId: traceId,
      pendingWaveRides: pendingRides,
    );
    return closeShiftOnce(tester);
  }

  group('une seule course en attente', () {
    testWidgets('« Encaisser en espèces » en geste clé de 96 dp, « Revenir au service » en secondaire', (
      tester,
    ) async {
      await refused(tester, <PendingWaveRide>[pending]);

      expect(find.text(fr.closeRefusedTitle), findsOneWidget);
      expect(button(fr.closeRefusedWaveCash), findsOneWidget);
      expect(tester.getSize(button(fr.closeRefusedWaveCash)).height, greaterThanOrEqualTo(96));
      expect(button(fr.serviceCloseBackToService), findsOneWidget);
      expect(tester.getSize(button(fr.serviceCloseBackToService)).height, greaterThanOrEqualTo(48));
      // Le geste clé est au-dessus du secondaire ; tout tient dans l'écran de 360 × 800.
      expect(
        tester.getTopLeft(button(fr.closeRefusedWaveCash)).dy,
        lessThan(tester.getTopLeft(button(fr.serviceCloseBackToService)).dy),
      );
      expect(tester.getRect(button(fr.serviceCloseBackToService)).bottom, lessThanOrEqualTo(800));
      // La ligne verte reste, la consigne est celle d'une course ; ni montant ni
      // identifiant de course dans les textes (questions ouvertes de l'issue #583).
      expect(find.text(fr.closeRefusedStaysOpen), findsOneWidget);
      expect(find.text(fr.closeRefusedWaveHintOne), findsOneWidget);
      expect(find.text(fr.closeRefusedWaveHint), findsNothing);
      expect(find.text(fr.closeFailureWavePaymentPending), findsOneWidget);
      expect(find.textContaining(demoRideId), findsNothing);
      expect(find.textContaining('500'), findsNothing);
    });

    testWidgets('le geste ouvre l’encaissement de CETTE course, au montant dû du refus', (tester) async {
      await refused(tester, <PendingWaveRide>[pending]);

      await tester.tap(button(fr.closeRefusedWaveCash));
      await tester.pumpAndSettle();

      expect(find.text(fr.cashTitle), findsOneWidget);
      expect(find.text(xof(500)), findsWidgets);
      expect(find.text(fr.closeRefusedTitle), findsNothing);
    });

    testWidgets(
      'encaissement réussi puis « Je suis disponible » : retour au service ouvert, fermeture non relancée',
      (tester) async {
        await refused(tester, <PendingWaveRide>[pending]);
        await tester.tap(button(fr.closeRefusedWaveCash));
        await tester.pumpAndSettle();

        await tester.tap(find.text(fr.cashConfirm(xof(500))));
        await tester.pumpAndSettle();
        expect(find.text(fr.cashPaidTitle), findsOneWidget);
        expect(cash.recorded.single.$1, demoRideId);
        expect(cash.recorded.single.$2, 500);

        await tester.tap(find.text(fr.cashAvailable));
        await tester.pumpAndSettle();

        expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
        expect(button(fr.serviceCloseShift), findsOneWidget);
        expect(close.closedWith, <int>[12538], reason: 'la fermeture n’est pas relancée d’elle-même');
      },
    );

    testWidgets('course déjà payée (PAYMENT_ALREADY_COMPLETED) : même retour au service ouvert', (tester) async {
      cash.answer = (String _, int _) => const CashRefused(CashFailure.alreadyCompleted);
      await refused(tester, <PendingWaveRide>[pending]);
      await tester.tap(button(fr.closeRefusedWaveCash));
      await tester.pumpAndSettle();

      await tester.tap(find.text(fr.cashConfirm(xof(500))));
      await tester.pumpAndSettle();
      await tester.tap(find.text(fr.cashAvailable));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(close.closedWith, hasLength(1));
    });

    testWidgets('retour du système après un encaissement enregistré : le refus ne reste pas affiché', (
      tester,
    ) async {
      await refused(tester, <PendingWaveRide>[pending]);
      await tester.tap(button(fr.closeRefusedWaveCash));
      await tester.pumpAndSettle();
      await tester.tap(find.text(fr.cashConfirm(xof(500))));
      await tester.pumpAndSettle();
      expect(find.text(fr.cashPaidTitle), findsOneWidget);

      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(find.text(fr.closeRefusedTitle), findsNothing);
    });

    testWidgets('retour du système sans encaissement : le refus reste affiché, le geste reste offert', (
      tester,
    ) async {
      await refused(tester, <PendingWaveRide>[pending]);
      await tester.tap(button(fr.closeRefusedWaveCash));
      await tester.pumpAndSettle();

      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();

      expect(find.text(fr.closeRefusedTitle), findsOneWidget);
      expect(button(fr.closeRefusedWaveCash), findsOneWidget);
      expect(cash.recorded, isEmpty);
    });

    testWidgets('« Revenir au service » : retour à « Disponible », rien n’est encaissé', (tester) async {
      await refused(tester, <PendingWaveRide>[pending]);

      await tester.tap(button(fr.serviceCloseBackToService));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(cash.recorded, isEmpty);
    });

    testWidgets('fermeture rejouée puis refusée avec une seule course : même geste', (tester) async {
      close.answer = (int km) => const CloseQueued('k1');
      await closeShiftOnce(tester);

      close.emit(
        'k1',
        const CloseRefused(
          CloseFailure.wavePaymentPending,
          pendingWaveRides: <PendingWaveRide>[pending],
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text(fr.closeRefusedReplayTitle), findsOneWidget);
      expect(button(fr.closeRefusedWaveCash), findsOneWidget);
      expect(find.text(fr.closeRefusedStaysOpen), findsOneWidget);

      await tester.tap(button(fr.closeRefusedWaveCash));
      await tester.pumpAndSettle();
      expect(find.text(fr.cashTitle), findsOneWidget);
    });

    group('suivi du paiement pendant l’encaissement ouvert depuis le refus', () {
      Future<void> openCash(WidgetTester tester) async {
        await refused(tester, <PendingWaveRide>[pending]);
        await tester.tap(button(fr.closeRefusedWaveCash));
        await tester.pumpAndSettle();
        expect(find.text(fr.cashConfirm(xof(500))), findsOneWidget);
      }

      testWidgets('Wave paie pendant que l’écran est ouvert : la demande d’espèces se retire', (
        tester,
      ) async {
        await openCash(tester);

        rides.ride = wavePaid();
        await tester.pump(const Duration(seconds: 6));
        await tester.pumpAndSettle();

        expect(find.text(fr.cashConfirm(xof(500))), findsNothing);
        expect(find.text(fr.cashPaidTitle), findsOneWidget);
        expect(find.text(fr.cashPaidAlreadyText), findsOneWidget);
        expect(cash.recorded, isEmpty);
      });

      testWidgets('hors réseau : la lecture échoue sans rien changer, le geste reste offert', (
        tester,
      ) async {
        await openCash(tester);

        rides.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
        await tester.pump(const Duration(seconds: 6));
        await tester.pumpAndSettle();

        expect(find.text(fr.cashConfirm(xof(500))), findsOneWidget);
        expect(tester.takeException(), isNull);
      });

      testWidgets('relecture en vol à la fermeture : le suivi reprend à la réouverture', (tester) async {
        await openCash(tester);
        rides.loadGate = Completer<void>();
        await tester.pump(const Duration(seconds: 6));

        await tester.binding.handlePopRoute();
        await tester.pump();
        await tester.pump(const Duration(seconds: 1));
        expect(find.text(fr.closeRefusedTitle), findsOneWidget);

        await tester.tap(button(fr.closeRefusedWaveCash));
        await tester.pump();
        await tester.pump(const Duration(milliseconds: 500));
        rides.loadGate!.complete();
        rides.loadGate = null;
        await tester.pumpAndSettle();
        expect(find.text(fr.cashConfirm(xof(500))), findsOneWidget);

        rides.ride = wavePaid();
        await tester.pump(const Duration(seconds: 6));
        await tester.pumpAndSettle();

        expect(find.text(fr.cashPaidTitle), findsOneWidget);
        expect(cash.recorded, isEmpty);
      });

      testWidgets('le suivi s’arrête à la fermeture de l’écran', (tester) async {
        await openCash(tester);
        await tester.pump(const Duration(seconds: 6));
        await tester.pumpAndSettle();
        final int whileOpen = rides.loaded.length;
        expect(whileOpen, greaterThan(1), reason: 'une relecture a eu lieu après l’ouverture');

        await tester.binding.handlePopRoute();
        await tester.pumpAndSettle();
        expect(find.text(fr.closeRefusedTitle), findsOneWidget);
        final int atClose = rides.loaded.length;

        await tester.pump(const Duration(seconds: 30));
        expect(rides.loaded.length, atClose);
      });
    });
  });

  group('plusieurs courses, ou aucune course lisible : comportement d’avant', () {
    testWidgets('deux courses : aucun encaissement proposé, consigne d’avant', (tester) async {
      await refused(tester, <PendingWaveRide>[pending, other], traceId: 'DEMO-TRACE-11');

      expect(find.text(fr.closeRefusedTitle), findsOneWidget);
      expect(find.text(fr.closeFailureWavePaymentPending), findsOneWidget);
      expect(find.text(fr.closeRefusedWaveHint), findsOneWidget);
      expect(find.text(fr.closeRefusedWaveHintOne), findsNothing);
      expect(find.text(fr.closeRefusedStaysOpen), findsOneWidget);
      expect(find.text(fr.serviceTrace('DEMO-TRACE-11')), findsOneWidget);
      expect(button(fr.closeRefusedWaveCash), findsNothing);
      expect(find.textContaining('Encaisser'), findsNothing);
      expect(button(fr.serviceCloseBackToService), findsOneWidget);
      // « Revenir au service » est alors le seul geste, en principal.
      expect(tester.getSize(button(fr.serviceCloseBackToService)).height, greaterThanOrEqualTo(72));
    });

    testWidgets('liste absente : aucun encaissement proposé, rien ne plante', (tester) async {
      await refused(tester, const <PendingWaveRide>[]);

      expect(find.text(fr.closeRefusedWaveHint), findsOneWidget);
      expect(button(fr.closeRefusedWaveCash), findsNothing);

      await tester.tap(button(fr.serviceCloseBackToService));
      await tester.pumpAndSettle();
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    });

    testWidgets('autre refus (course en cours) : jamais d’encaissement, même avec une liste', (tester) async {
      close.answer = (int km) => const CloseRefused(
        CloseFailure.rideInProgress,
        pendingWaveRides: <PendingWaveRide>[pending],
      );
      await closeShiftOnce(tester);

      expect(button(fr.closeRefusedWaveCash), findsNothing);
      expect(button(fr.closeRefusedRideBack), findsOneWidget);
    });
  });
}
