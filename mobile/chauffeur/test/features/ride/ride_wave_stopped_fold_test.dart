import 'package:chauffeur/features/offer/offer_format.dart';
import 'package:chauffeur/features/payment/widgets/wave_parts.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'ride_captures_test.dart' show loadFonts;
import 'ride_fakes.dart';

/// Relecture Wave arrêtée, texte à 130 % sur 360 × 800 dp (issue #755) : le message d'arrêt
/// se lit sans défiler. Les polices réelles sont chargées : la mise en page mesurée est celle
/// de l'app.
void main() {
  setUpAll(loadFonts);

  final AppLocalizations fr = frTexts();
  const Duration interval = Duration(seconds: 5);
  // Hauteur de l'indice « il y a la suite », posé au pied du corps défilant.
  const double scrollHintHeight = 24;

  Finder button(String label) => find.widgetWithText(RideButton, label);
  Finder amount() => find.text(fr.offerAmountValue(formatXof(500)));
  double? amountSize(WidgetTester tester) => tester.widget<Text>(amount()).style!.fontSize;
  final TextTheme theme = FidjuTypography.theme(tablet: true);

  Future<FakeRideGateway> pumpWaiting(WidgetTester tester) async {
    final FakeRideGateway gateway = FakeRideGateway(ride: waveCompleted(deadline: demoDeadline));
    await pumpRide(tester, gateway, settle: false, waveInterval: interval, textScale: 1.3);
    return gateway;
  }

  Future<void> stopReading(WidgetTester tester, FakeRideGateway gateway, int status) async {
    gateway.loadError = ApiProblem(status: status);
    await tester.pump(interval);
    await tester.pump(const Duration(milliseconds: 100));
    // L'indice de défilement s'affiche après la mise en page.
    await tester.pump();
  }

  /// Étiquette « Montant dû » au-dessus du montant, les deux alignés au début.
  void expectLabelAboveAmount(WidgetTester tester) {
    final Rect label = tester.getRect(find.text(fr.offerAmountLabel));
    final Rect value = tester.getRect(amount());
    expect(label.bottom, lessThanOrEqualTo(value.top + 0.5));
    expect(label.left, closeTo(value.left, 0.5));
  }

  final Map<int, String> causes = <int, String>{
    401: fr.rideFailureSessionRequired,
    403: fr.rideFailureForbidden,
    404: fr.rideFailureNotFound,
  };
  for (final MapEntry<int, String> cause in causes.entries) {
    testWidgets('refus ${cause.key} à 130 % : message entier au-dessus des boutons, sans défiler', (tester) async {
      final FakeRideGateway gateway = await pumpWaiting(tester);
      await stopReading(tester, gateway, cause.key);

      final Rect body = tester.getRect(
        find.ancestor(of: find.byType(WavePaymentCard), matching: find.byType(SingleChildScrollView)),
      );
      final Rect cash = tester.getRect(button(fr.rideCollectCash));
      for (final String text in <String>[fr.rideLoadFailedTitle, cause.value]) {
        final Rect rect = tester.getRect(find.text(text));
        expect(rect.top, greaterThanOrEqualTo(body.top), reason: text);
        expect(rect.bottom, lessThanOrEqualTo(body.bottom - scrollHintHeight), reason: text);
        expect(rect.bottom, lessThanOrEqualTo(cash.top), reason: text);
      }
      expectLabelAboveAmount(tester);
      // Le montant reste lui aussi visible, au-dessus du message.
      expect(tester.getRect(amount()).bottom, lessThan(tester.getRect(find.text(cause.value)).top));
      expect(amountSize(tester), theme.headlineLarge!.fontSize);

      // « Encaisser en espèces » : premier bouton, entier à l'écran, 72 dp au moins.
      expect(cash.height, greaterThanOrEqualTo(72));
      expect(cash.bottom, lessThanOrEqualTo(800));
      expect(cash.top, lessThan(tester.getRect(button(fr.waveQrTitle)).top));
      expect(cash.top, lessThan(tester.getRect(button(fr.rideRefresh)).top));
      expect(tester.takeException(), isNull);
    });
  }

  // « Non reçu » atteint à l'échéance, relecture arrêtée (issue #765) : le bouton
  // d'encaissement porte le montant sur plusieurs lignes et laisse moins de place au corps.
  for (final double textScale in <double>[1.0, 1.3]) {
    for (final MapEntry<int, String> cause in causes.entries) {
      testWidgets('non reçu, refus ${cause.key} à ${(textScale * 100).round()} % : message entier sans défiler', (tester) async {
        DateTime now = demoNow;
        final FakeRideGateway gateway = FakeRideGateway(ride: waveCompleted(deadline: demoDeadline));
        await pumpRide(
          tester,
          gateway,
          settle: false,
          waveInterval: interval,
          textScale: textScale,
          clock: () => now,
        );
        await stopReading(tester, gateway, cause.key);
        now = demoDeadline;
        await tester.pump(demoDeadline.difference(demoNow));
        await tester.pump(const Duration(milliseconds: 100));
        await tester.pump();
        expect(find.text(fr.waveNotReceivedTitle), findsOneWidget);

        final Rect body = tester.getRect(
          find.ancestor(of: find.byType(WavePaymentCard), matching: find.byType(SingleChildScrollView)),
        );
        final Finder cashButton = button(fr.waveCollectAmount(fr.offerAmountValue(formatXof(500))));
        final Rect cash = tester.getRect(cashButton);
        for (final String text in <String>[fr.rideLoadFailedTitle, cause.value]) {
          final Rect rect = tester.getRect(find.text(text));
          expect(rect.top, greaterThanOrEqualTo(body.top), reason: text);
          expect(rect.bottom, lessThanOrEqualTo(body.bottom - scrollHintHeight), reason: text);
          expect(rect.bottom, lessThanOrEqualTo(cash.top), reason: text);
        }
        // « Montant dû » et le montant sur la même ligne : côte à côte, l'étiquette comprise
        // dans la hauteur du montant (les deux sont alignés sur la ligne de base).
        final Rect label = tester.getRect(find.text(fr.offerAmountLabel));
        final Rect value = tester.getRect(amount());
        expect(label.right, lessThanOrEqualTo(value.left));
        expect(label.top, greaterThanOrEqualTo(value.top - 0.5));
        expect(label.bottom, lessThanOrEqualTo(value.bottom + 0.5));
        // Ils restent au-dessus du message.
        expect(tester.getRect(amount()).bottom, lessThan(tester.getRect(find.text(cause.value)).top));
        expect(amountSize(tester), theme.headlineLarge!.fontSize);
        expect(cash.height, greaterThanOrEqualTo(72));
        expect(cash.bottom, lessThanOrEqualTo(800));
        expect(tester.takeException(), isNull);
      });
    }
  }

  // Refusé et abandonné, relecture arrêtée : la disposition en une ligne est réservée à « non reçu ».
  for (final (String name, RidePaymentStatus status, String title) in <(String, RidePaymentStatus, String)>[
    ('refusé', RidePaymentStatus.failed, fr.waveRefusedTitle),
    ('abandonné', RidePaymentStatus.cancelled, fr.waveAbandonedTitle),
  ]) {
    for (final double textScale in <double>[1.0, 1.3]) {
      testWidgets('$name, relecture arrêtée à ${(textScale * 100).round()} % : étiquette au-dessus du montant', (tester) async {
        final FakeRideGateway gateway = FakeRideGateway(
          ride: waveCompleted(paymentStatus: status, deadline: demoDeadline),
        );
        await pumpRide(tester, gateway, settle: false, waveInterval: interval, textScale: textScale);
        await stopReading(tester, gateway, 403);

        expect(find.text(title), findsOneWidget);
        expect(find.text(fr.rideLoadFailedTitle), findsOneWidget);
        expectLabelAboveAmount(tester);
        expect(tester.takeException(), isNull);
      });
    }
  }

  // Au-delà de 150 %, plus de ligne unique : le montant rétrécirait sous son étiquette.
  testWidgets('non reçu, relecture arrêtée à 200 % : étiquette au-dessus du montant', (tester) async {
    final FakeRideGateway gateway = FakeRideGateway(
      ride: waveCompleted(deadline: DateTime.utc(2026, 12, 5, 10, 0)),
    );
    await pumpRide(tester, gateway, settle: false, waveInterval: interval, textScale: 2.0);
    await stopReading(tester, gateway, 403);

    expect(find.text(fr.waveNotReceivedTitle), findsOneWidget);
    expect(find.text(fr.rideLoadFailedTitle), findsOneWidget);
    expectLabelAboveAmount(tester);
    expect(tester.takeException(), isNull);
  });

  testWidgets('attente normale à 130 % : montant en grand, consigne sous le montant, aucun message', (tester) async {
    await pumpWaiting(tester);

    expect(amountSize(tester), theme.displayLarge!.fontSize);
    expect(
      tester.getRect(find.text(fr.waveWaitingText)).top - tester.getRect(amount()).bottom,
      closeTo(FidjuSpacing.md, 0.5),
    );
    expect(find.text(fr.rideLoadFailedTitle), findsNothing);
    expect(button(fr.rideRefresh), findsNothing);
  });
}
