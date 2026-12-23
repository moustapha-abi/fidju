import 'package:chauffeur/features/payment/wave_qr_availability.dart';
import 'package:chauffeur/features/payment/wave_qr_controller.dart';
import 'package:chauffeur/features/payment/wave_qr_gateway.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart' show rideGatewayProvider;
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_captures_test.dart' show capture, loadFonts;
import '../ride/ride_fakes.dart';
import '../service/service_fakes.dart' show FakeCloseGateway, FakeShiftGateway, demoShift, pumpService;
import 'cash_fakes.dart';
import 'wave_qr_fakes.dart';

/// Captures du paiement Wave par le QR fixe masqué quand le réglage du cœur est inactif
/// (ADR 0089, L1-RID-03 ; téléphone en portrait, 360 × 800 dp, texte à 100 % et à 200 %,
/// données fictives) : « Course terminée » sans bouton Wave, attente du paiement Wave en
/// ligne sans bouton QR, message du refus `422 PAYMENT_PROVIDER_NOT_AVAILABLE`, et
/// « Déclaration non prise en compte » sans « Déclarez-la de nouveau ».
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont ignorées.
/// Le dossier est celui de l'action `captures-tests` du workflow `mobile-outillage.yml`.
const String folder = '../../../../../docs/design/captures/2026-12-18-chauffeur-wave-qr-masque';

void main() {
  setUpAll(() async {
    await DakarTime.ensureInitialized();
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');

  Finder button(String label) => find.widgetWithText(RideButton, label);

  Future<void> shoot(WidgetTester tester, String name) async {
    await tester.runAsync(() async {
      final BuildContext context = tester.element(find.byKey(boundary));
      await precacheImage(
        const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
        context,
      );
    });
    await tester.pump();
    expect(tester.takeException(), isNull);
    await expectLater(find.byKey(boundary), matchesGoldenFile('$folder/$name.png'));
  }

  Future<void> declare(WidgetTester tester) async {
    await tester.ensureVisible(button(fr.waveQrDeclare));
    await tester.pump();
    await tester.tap(button(fr.waveQrDeclare));
    await tester.pumpAndSettle();
  }

  for (final (String suffix, double scale) in <(String, double)>[('100', 1.0), ('200', 2.0)]) {
    testWidgets('capture course terminee sans bouton Wave, texte $suffix', (tester) async {
      await pumpRide(
        tester,
        FakeRideGateway(ride: completedRide()),
        boundaryKey: boundary,
        textScale: scale,
        waveQrOffered: false,
      );
      expect(button(fr.waveQrTitle), findsNothing);
      await shoot(tester, '01-course-terminee-sans-wave-$suffix');
    }, skip: !capture);

    testWidgets('capture attente du paiement en ligne sans bouton QR, texte $suffix', (tester) async {
      await pumpRide(
        tester,
        FakeRideGateway(ride: waveCompleted(deadline: demoDeadline)),
        boundaryKey: boundary,
        textScale: scale,
        settle: false,
        waveQrOffered: false,
      );
      expect(button(fr.waveQrTitle), findsNothing);
      await shoot(tester, '02-attente-paiement-en-ligne-sans-qr-$suffix');
    }, skip: !capture);

    testWidgets('capture refus declaration indisponible, texte $suffix', (tester) async {
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway()
        ..answer = (String _, int _) =>
            const WaveQrRefused(WaveQrFailure.providerNotAvailable, traceId: 'T-DEMO-1');
      await pumpWaveQr(tester, waveQr, boundaryKey: boundary, textScale: scale);
      await declare(tester);
      expect(find.text(fr.waveQrUnavailableTitle), findsOneWidget);
      await shoot(tester, '03-refus-declaration-indisponible-$suffix');
    }, skip: !capture);

    testWidgets('capture declaration non prise en compte, reglage inactif, texte $suffix', (tester) async {
      final NotifierProvider<_Flag, bool> flag = NotifierProvider<_Flag, bool>(_Flag.new);
      final FakeWaveQrGateway waveQr = FakeWaveQrGateway()
        ..answer = (String _, int _) => const WaveQrQueued('k1');
      final ProviderContainer container = await pumpWaveQr(
        tester,
        waveQr,
        boundaryKey: boundary,
        textScale: scale,
        waveQrOffered: null,
        extra: <Override>[
          waveQrOfferedProvider.overrideWith((Ref ref) => ref.watch(flag)),
          shiftGatewayProvider.overrideWithValue(FakeShiftGateway()),
          closeGatewayProvider.overrideWithValue(FakeCloseGateway()),
        ],
      );
      await declare(tester);
      // Le réglage est devenu inactif ; la déclaration gardée quitte la file sans résultat.
      container.read(flag.notifier).set(false);
      waveQr.pending = null;
      await container.read(waveQrControllerProvider.notifier).refresh();
      await tester.pumpAndSettle();
      expect(find.text(fr.waveQrExpiredTitle), findsOneWidget);
      expect(button(fr.waveQrDeclare), findsNothing);
      await shoot(tester, '04-declaration-non-prise-en-compte-$suffix');
    }, skip: !capture);

    testWidgets('capture avis declaration refusee sur disponible, texte $suffix', (tester) async {
      final ProviderContainer container = await pumpService(
        tester,
        FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
        boundaryKey: boundary,
        textScale: scale,
        extra: <Override>[rideGatewayProvider.overrideWithValue(FakeRideGateway())],
      );
      container
          .read(waveQrRefusedNoticeProvider.notifier)
          .show(WaveQrRefusedRide(rideId: 'course-demo', amountXof: 500, completedAt: DateTime.utc(2026, 12, 18, 14, 32)));
      await tester.pumpAndSettle();
      expect(find.text(fr.waveQrUnavailableTitle), findsOneWidget);
      await shoot(tester, '05-avis-declaration-refusee-disponible-$suffix');
    }, skip: !capture);
  }
}

class _Flag extends Notifier<bool> {
  @override
  bool build() => true;

  void set(bool value) => state = value;
}
