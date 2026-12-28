import 'dart:async';

import 'package:chauffeur/features/offer/offer_format.dart';
import 'package:chauffeur/features/payment/cash_payment_screen.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_screen.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart';
import 'ride_fakes.dart';

/// Paiement Wave dont la relecture est arrêtée par un refus du cœur (L1-PAY-02, issue #694) :
/// le message, « Actualiser » et l'encaissement, aux quatre étapes.
void main() {
  final AppLocalizations fr = frTexts();
  const Duration interval = Duration(seconds: 5);

  Finder button(String label) => find.widgetWithText(RideButton, label);

  final Map<String, DriverRide> stages = <String, DriverRide>{
    'attente': waveCompleted(deadline: demoDeadline),
    'refusé': waveCompleted(paymentStatus: RidePaymentStatus.failed, deadline: demoDeadline),
    'abandonné': waveCompleted(paymentStatus: RidePaymentStatus.cancelled, deadline: demoDeadline),
    'non reçu': waveCompleted(deadline: DateTime.utc(2026, 12, 5, 10, 0)),
  };

  /// Écran ouvert, puis relecture automatique refusée par [status].
  Future<FakeRideGateway> pumpStopped(
    WidgetTester tester,
    DriverRide ride, {
    int status = 404,
    double textScale = 1.0,
    VoidCallback? onAvailable,
  }) async {
    final FakeRideGateway gateway = FakeRideGateway(ride: ride);
    await pumpRide(
      tester,
      gateway,
      settle: false,
      waveInterval: interval,
      textScale: textScale,
      onAvailable: onAvailable,
    );
    gateway.loadError = ApiProblem(status: status);
    await tester.pump(interval);
    await tester.pump(const Duration(milliseconds: 100));
    return gateway;
  }

  Future<void> tapRefresh(WidgetTester tester) async {
    await tester.ensureVisible(button(fr.rideRefresh));
    await tester.tap(button(fr.rideRefresh));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
  }

  group('échéance pendant la relecture arrêtée (issue #760)', () {
    testWidgets('attente puis échéance : « Paiement Wave non reçu », message gardé, aucune lecture', (tester) async {
      DateTime now = demoNow;
      final FakeRideGateway gateway = FakeRideGateway(ride: waveCompleted(deadline: demoDeadline));
      await pumpRide(tester, gateway, settle: false, waveInterval: interval, clock: () => now);
      gateway.loadError = const ApiProblem(status: 403);
      await tester.pump(interval);
      await tester.pump(const Duration(milliseconds: 100));
      expect(find.text(fr.waveWaitingTitle), findsOneWidget);
      final int loads = gateway.loaded.length;

      now = demoDeadline;
      await tester.pump(demoDeadline.difference(demoNow));
      await tester.pump(const Duration(milliseconds: 100));

      expect(find.text(fr.waveNotReceivedTitle), findsOneWidget);
      expect(find.text(fr.waveWaitingTitle), findsNothing);
      expect(find.text(fr.rideLoadFailedTitle), findsOneWidget);
      expect(find.text(fr.rideFailureForbidden), findsOneWidget);
      expect(button(fr.waveCollectAmount(fr.offerAmountValue(formatXof(500)))), findsOneWidget);
      expect(button(fr.rideRefresh), findsOneWidget);
      expect(gateway.loaded, hasLength(loads));
    });
  });

  group('relecture arrêtée', () {
    for (final MapEntry<String, DriverRide> stage in stages.entries) {
      for (final int status in <int>[401, 403, 404]) {
        testWidgets('${stage.key}, refus $status : message, « Actualiser » sous les gestes, encaissement offert', (tester) async {
          await pumpStopped(tester, stage.value, status: status);

          expect(find.text(fr.rideLoadFailedTitle), findsOneWidget);
          expect(
            find.text(switch (status) {
              401 => fr.rideFailureSessionRequired,
              403 => fr.rideFailureForbidden,
              _ => fr.rideFailureNotFound,
            }),
            findsOneWidget,
          );
          expect(button(fr.rideRefresh), findsOneWidget);
          expect(button(fr.waveQrTitle), findsOneWidget);
          expect(find.byType(CircularProgressIndicator), findsNothing, reason: 'l’anneau ne tourne plus');
          expect(find.text(fr.rideOfflineBanner), findsNothing);
          expect(find.text(fr.waveWaitingOffline), findsNothing);
          expect(find.text(fr.waveFallbackOffline), findsNothing);
          expect(find.text(fr.offerAmountValue(formatXof(500))), findsOneWidget);
          // « Actualiser » est le dernier bouton, sous « Paiement par Wave ».
          final String cash = stage.key == 'attente'
              ? fr.rideCollectCash
              : fr.waveCollectAmount(fr.offerAmountValue(formatXof(500)));
          expect(button(cash), findsOneWidget);
          expect(
            tester.getTopLeft(button(fr.waveQrTitle)).dy,
            greaterThan(tester.getTopLeft(button(cash)).dy),
          );
          expect(
            tester.getTopLeft(button(fr.rideRefresh)).dy,
            greaterThan(tester.getTopLeft(button(fr.waveQrTitle)).dy),
          );
          expect(tester.widget<RideButton>(button(cash)).onPressed, isNotNull);
          expect(tester.widget<RideButton>(button(fr.waveQrTitle)).onPressed, isNotNull);
          expect(tester.takeException(), isNull);
        });
      }
    }

    testWidgets('attente : un sablier immobile remplace l’anneau', (tester) async {
      await pumpStopped(tester, stages['attente']!);

      expect(find.byIcon(Icons.hourglass_top), findsOneWidget);
    });

    testWidgets('avant l’arrêt : l’anneau tourne et aucun message', (tester) async {
      await pumpRide(tester, FakeRideGateway(ride: stages['attente']), settle: false);

      expect(find.byType(CircularProgressIndicator), findsOneWidget);
      expect(find.text(fr.rideLoadFailedTitle), findsNothing);
      expect(button(fr.rideRefresh), findsNothing);
    });

    testWidgets('pas de double message : la coupure qui suit n’ajoute pas « Pas de réseau »', (tester) async {
      final FakeRideGateway gateway = await pumpStopped(tester, stages['attente']!);

      gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await tapRefresh(tester);

      expect(find.text(fr.rideLoadFailedTitle), findsOneWidget);
      expect(find.text(fr.waveWaitingOffline), findsNothing);
      expect(find.text(fr.rideOfflineBanner), findsNothing);
    });

    testWidgets('sans arrêt, la coupure garde l’indication « Pas de réseau » habituelle', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway(ride: stages['attente']);
      await pumpRide(tester, gateway, settle: false, waveInterval: interval);
      gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await tester.pump(interval);
      await tester.pump(const Duration(milliseconds: 100));

      expect(find.text(fr.waveWaitingOffline), findsOneWidget);
      expect(find.text(fr.rideLoadFailedTitle), findsNothing);
    });
  });

  group('« Actualiser »', () {
    testWidgets('réussi : message retiré, anneau, relecture reprise', (tester) async {
      final FakeRideGateway gateway = await pumpStopped(tester, stages['attente']!);

      gateway.loadError = null;
      await tapRefresh(tester);

      expect(find.text(fr.rideLoadFailedTitle), findsNothing);
      expect(button(fr.rideRefresh), findsNothing);
      expect(find.byType(CircularProgressIndicator), findsOneWidget);
      final int loads = gateway.loaded.length;
      await tester.pump(interval);
      expect(gateway.loaded, hasLength(loads + 1));
    });

    testWidgets('paiement arrivé : « Course payée »', (tester) async {
      final FakeRideGateway gateway = await pumpStopped(tester, stages['attente']!, onAvailable: () {});

      gateway.loadError = null;
      gateway.ride = wavePaid();
      await tapRefresh(tester);

      expect(find.text(fr.cashPaidTitle), findsOneWidget);
      expect(find.text(fr.rideLoadFailedTitle), findsNothing);
      expect(button(fr.rideRefresh), findsNothing);
    });

    final Map<String, Object> failures = <String, Object>{
      'réseau': const NetworkUnavailable(NetworkFailure.unreachable),
      '401': const ApiProblem(status: 401),
      '403': const ApiProblem(status: 403),
      '404': const ApiProblem(status: 404),
      '5xx': const ApiProblem(status: 503),
      'réponse illisible': const FormatException('illisible'),
    };
    for (final MapEntry<String, Object> failure in failures.entries) {
      testWidgets('échec (${failure.key}) : course, montant et gestes restent, jamais « Lecture impossible » plein écran', (tester) async {
        final FakeRideGateway gateway = await pumpStopped(tester, stages['attente']!);

        gateway.loadError = failure.value;
        await tapRefresh(tester);

        expect(find.text(fr.waveWaitingTitle), findsOneWidget);
        expect(find.text(fr.offerAmountValue(formatXof(500))), findsOneWidget);
        expect(button(fr.rideCollectCash), findsOneWidget);
        expect(button(fr.waveQrTitle), findsOneWidget);
        expect(button(fr.rideRefresh), findsOneWidget);
        // Le message de l'arrêt reste, une seule fois.
        expect(find.text(fr.rideLoadFailedTitle), findsOneWidget);
        expect(find.byType(CircularProgressIndicator), findsNothing);
        expect(tester.takeException(), isNull);
      });
    }

    testWidgets('échec réseau puis 5xx : un seul message, exact', (tester) async {
      final FakeRideGateway gateway = await pumpStopped(tester, stages['attente']!, status: 403);
      expect(find.text(fr.rideFailureForbidden), findsOneWidget);

      gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await tapRefresh(tester);
      expect(find.text(fr.rideFailureNetwork), findsOneWidget);
      expect(find.text(fr.rideFailureForbidden), findsNothing);
      expect(find.text(fr.rideLoadFailedTitle), findsOneWidget);

      gateway.loadError = const ApiProblem(status: 503);
      await tapRefresh(tester);
      expect(find.text(fr.rideFailureUnexpected), findsOneWidget);
      expect(find.text(fr.rideFailureNetwork), findsNothing);
      expect(find.text(fr.rideLoadFailedTitle), findsOneWidget);
    });

    testWidgets('double toucher : une seule lecture', (tester) async {
      final FakeRideGateway gateway = await pumpStopped(tester, stages['attente']!);
      final int loads = gateway.loaded.length;
      final Completer<void> gate = Completer<void>();
      gateway.loadGate = gate;
      gateway.loadError = null;

      await tester.ensureVisible(button(fr.rideRefresh));
      await tester.tap(button(fr.rideRefresh));
      await tester.tap(button(fr.rideRefresh));
      await tester.pump();
      expect(gateway.loaded, hasLength(loads + 1));

      gate.complete();
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 100));
      expect(gateway.loaded, hasLength(loads + 1));
    });
  });

  group('encaissement encore possible', () {
    testWidgets('« Encaisser en espèces » ouvre l’encaissement du montant dû', (tester) async {
      usePhonePortrait(tester);
      final FakeRideGateway rides = FakeRideGateway(ride: stages['attente']);
      final ProviderContainer container = cashContainer(
        FakeCashGateway(),
        rides,
        extra: <Override>[waveRefreshIntervalProvider.overrideWithValue(interval)],
      );
      await tester.pumpWidget(
        UncontrolledProviderScope(
          container: container,
          child: MaterialApp(
            debugShowCheckedModeBanner: false,
            theme: FidjuTheme.light(tablet: true),
            locale: const Locale('fr'),
            supportedLocales: AppLocalizations.supportedLocales,
            localizationsDelegates: AppLocalizations.localizationsDelegates,
            home: const RideScreen(rideId: demoRideId),
          ),
        ),
      );
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 100));
      rides.loadError = const ApiProblem(status: 404);
      await tester.pump(interval);
      await tester.pump(const Duration(milliseconds: 100));
      expect(find.text(fr.rideLoadFailedTitle), findsOneWidget);
      await tester.ensureVisible(button(fr.rideCollectCash));
      // L'écran d'encaissement relit lui-même la course avant d'offrir le geste (garde contre un
      // double paiement) : le cœur répond de nouveau.
      rides.loadError = null;

      await tester.tap(button(fr.rideCollectCash));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 500));
      await tester.pump(const Duration(milliseconds: 100));

      expect(find.byType(CashPaymentScreen), findsOneWidget);
      expect(find.text(fr.cashTitle), findsOneWidget);
    });
  });

  group('texte agrandi', () {
    for (final double scale in <double>[1.3, 2.0]) {
      for (final MapEntry<String, DriverRide> stage in stages.entries) {
        testWidgets('${stage.key} à ${(scale * 100).round()} % : aucune erreur de mise en page, gestes atteignables', (tester) async {
          await pumpStopped(tester, stage.value, textScale: scale);

          expect(tester.takeException(), isNull);
          // L'écran défile : chaque bouton peut être amené à l'écran.
          for (final String label in <String>[fr.waveQrTitle, fr.rideRefresh]) {
            await tester.ensureVisible(button(label));
            final Rect rect = tester.getRect(button(label));
            expect(rect.bottom, lessThanOrEqualTo(800), reason: label);
            expect(rect.top, greaterThanOrEqualTo(0), reason: label);
            expect(rect.height, greaterThanOrEqualTo(64), reason: label);
          }
          expect(tester.takeException(), isNull);
        });
      }
    }
  });
}
