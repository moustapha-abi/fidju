import 'package:chauffeur/features/offer/offer_format.dart';
import 'package:chauffeur/features/payment/cash_payment_screen.dart';
import 'package:chauffeur/features/payment/wave_qr_availability.dart';
import 'package:chauffeur/features/payment/wave_qr_screen.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_screen.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeCashGateway, cashContainer, completedRide;
import 'ride_fakes.dart';

/// Paiement Wave par le QR fixe du marchand masqué quand le réglage du cœur est inactif
/// (ADR 0089, L1-RID-03) : « Course terminée » et « Paiement Wave en attente » ne l'offrent
/// plus, « Encaisser en espèces » reste offert. Réglage actif : parcours des ADR 0081 et 0082.
///
/// L'anneau d'attente tourne sans fin : pas de `pumpAndSettle` pour l'attente.
void main() {
  final AppLocalizations fr = frTexts();
  const Duration interval = Duration(seconds: 5);

  Finder button(String label) => find.widgetWithText(RideButton, label);

  String cashAmountLabel() => fr.waveCollectAmount(fr.offerAmountValue(formatXof(500)));

  Color? fillOf(WidgetTester tester, Finder buttonFinder) {
    final TextButton inner = tester.widget<TextButton>(
      find.descendant(of: buttonFinder, matching: find.byType(TextButton)),
    );
    return inner.style?.backgroundColor?.resolve(<WidgetState>{});
  }

  void expectNoWaveQrEntry() {
    expect(button(fr.waveQrTitle), findsNothing);
    expect(find.text(fr.waveQrTitle), findsNothing);
    expect(find.byIcon(Icons.qr_code_2), findsNothing);
    expect(find.byType(WaveQrScreen), findsNothing);
  }

  group('« Course terminée »', () {
    for (final RideOrigin origin in RideOrigin.values) {
      testWidgets('réglage inactif, course ${origin.name} : aucun bouton Wave, espèces en geste clé jaune', (tester) async {
        await pumpRide(
          tester,
          FakeRideGateway(ride: completedRide(origin: origin)),
          waveQrOffered: false,
        );

        expectNoWaveQrEntry();
        expect(find.byType(RideButton), findsOneWidget);
        expect(button(fr.rideCollectCash), findsOneWidget);
        expect(tester.getSize(button(fr.rideCollectCash)).height, greaterThanOrEqualTo(96));
        expect(fillOf(tester, button(fr.rideCollectCash)), FidjuColors.yellow);
        expect(tester.takeException(), isNull);
      });
    }

    testWidgets('réglage inactif : « Encaisser en espèces » ouvre toujours l’encaissement', (tester) async {
      usePhonePortrait(tester);
      final ProviderContainer container = cashContainer(
        FakeCashGateway(),
        FakeRideGateway(ride: completedRide()),
        extra: <Override>[waveQrOfferedProvider.overrideWithValue(false)],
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
      await tester.pumpAndSettle();
      expectNoWaveQrEntry();

      await tester.tap(button(fr.rideCollectCash));
      await tester.pumpAndSettle();

      expect(find.byType(CashPaymentScreen), findsOneWidget);
      expect(button(fr.cashConfirm(fr.offerAmountValue(formatXof(500)))), findsOneWidget);
      expect(find.byType(WaveQrScreen), findsNothing);
    });

    testWidgets('réglage inactif, texte à 200 % : le geste reste atteignable, sans débordement', (tester) async {
      await pumpRide(tester, FakeRideGateway(ride: completedRide()), waveQrOffered: false, textScale: 2.0);

      await tester.ensureVisible(button(fr.rideCollectCash));
      await tester.pump();
      expect(button(fr.rideCollectCash), findsOneWidget);
      expectNoWaveQrEntry();
      expect(tester.takeException(), isNull);
    });

    testWidgets('réglage actif : « Paiement par Wave » est offert sous « Encaisser en espèces »', (tester) async {
      await pumpRide(tester, FakeRideGateway(ride: completedRide()), waveQrOffered: true);

      expect(find.byType(RideButton), findsNWidgets(2));
      expect(button(fr.rideCollectCash), findsOneWidget);
      expect(button(fr.waveQrTitle), findsOneWidget);
      expect(fillOf(tester, button(fr.rideCollectCash)), FidjuColors.yellow);
      expect(fillOf(tester, button(fr.waveQrTitle)), FidjuColors.white);
    });
  });

  group('attente du paiement Wave en ligne', () {
    final Map<String, DriverRide> stages = <String, DriverRide>{
      'attente': waveCompleted(deadline: demoDeadline),
      'refusé': waveCompleted(paymentStatus: RidePaymentStatus.failed, deadline: demoDeadline),
      'abandonné': waveCompleted(paymentStatus: RidePaymentStatus.cancelled, deadline: demoDeadline),
      'non reçu': waveCompleted(deadline: DateTime.utc(2026, 12, 5, 10, 0)),
    };

    for (final MapEntry<String, DriverRide> stage in stages.entries) {
      testWidgets('réglage inactif, ${stage.key} : aucun bouton Wave par QR, espèces offerts', (tester) async {
        await pumpRide(
          tester,
          FakeRideGateway(ride: stage.value),
          waveQrOffered: false,
          settle: false,
          waveInterval: interval,
        );

        expectNoWaveQrEntry();
        expect(find.byType(RideButton), findsOneWidget);
        final String cash = stage.key == 'attente' ? fr.rideCollectCash : cashAmountLabel();
        expect(button(cash), findsOneWidget);
        expect(tester.getSize(button(cash)).height, greaterThanOrEqualTo(96));
        expect(tester.takeException(), isNull);
      });

      testWidgets('réglage actif, ${stage.key} : la déclaration reste offerte (ADR 0082)', (tester) async {
        await pumpRide(
          tester,
          FakeRideGateway(ride: stage.value),
          waveQrOffered: true,
          settle: false,
          waveInterval: interval,
        );

        expect(find.byType(RideButton), findsNWidgets(2));
        expect(button(fr.waveQrTitle), findsOneWidget);
        expect(tester.getSize(button(fr.waveQrTitle)).height, greaterThanOrEqualTo(64));
      });
    }

    testWidgets('réglage inactif, attente : le titre et la consigne du paiement en ligne ne changent pas', (tester) async {
      await pumpRide(
        tester,
        FakeRideGateway(ride: stages['attente']),
        waveQrOffered: false,
        settle: false,
        waveInterval: interval,
      );

      expect(find.text(fr.waveWaitingTitle), findsOneWidget);
      expect(find.text(fr.waveWaitingText), findsOneWidget);
      expect(find.text(fr.offerAmountValue(formatXof(500))), findsOneWidget);
      // Attente : « Encaisser en espèces » reste blanc (le paiement en ligne est encore attendu).
      expect(fillOf(tester, button(fr.rideCollectCash)), FidjuColors.white);
    });

    testWidgets('réglage inactif, relecture arrêtée : « Actualiser » et espèces, aucun bouton Wave', (tester) async {
      final FakeRideGateway gateway = FakeRideGateway(ride: stages['attente']);
      await pumpRide(tester, gateway, waveQrOffered: false, settle: false, waveInterval: interval);
      gateway.loadError = const ApiProblem(status: 404);
      await tester.pump(interval);
      await tester.pump(const Duration(milliseconds: 100));

      expect(find.text(fr.rideLoadFailedTitle), findsOneWidget);
      expectNoWaveQrEntry();
      expect(find.byType(RideButton), findsNWidgets(2));
      expect(button(fr.rideCollectCash), findsOneWidget);
      expect(button(fr.rideRefresh), findsOneWidget);
    });
  });
}
