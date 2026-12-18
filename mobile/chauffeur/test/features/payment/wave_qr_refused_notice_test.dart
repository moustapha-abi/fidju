import 'package:chauffeur/features/payment/cash_controller.dart';
import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/payment/wave_qr_availability.dart';
import 'package:chauffeur/features/payment/wave_qr_controller.dart';
import 'package:chauffeur/features/payment/wave_qr_gateway.dart';
import 'package:chauffeur/features/payment/widgets/wave_qr_refused_notice_card.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/service/service_scope_listener.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_fakes.dart' as ride show FakeRideGateway, demoNow, demoRideId;
import '../service/service_fakes.dart' show FakeShiftGateway, demoShift, serviceContainer;
import 'cash_fakes.dart' show FakeCashGateway, completedRide;
import 'wave_qr_fakes.dart' show FakeWaveQrGateway;

/// Déclaration « payé par Wave » gardée puis refusée (`422 PAYMENT_PROVIDER_NOT_AVAILABLE`)
/// après la sortie de l'écran : avis sur l'accueil (ADR 0089, L1-RID-03).
void main() {
  setUpAll(DakarTime.ensureInitialized);

  final Provider<ServiceScopeListener> listenerProvider = Provider<ServiceScopeListener>(
    (Ref ref) => ServiceScopeListener(ref),
  );

  Future<(ProviderContainer, FakeWaveQrGateway, FakeCashGateway)> queued() async {
    final FakeWaveQrGateway waveQr = FakeWaveQrGateway()
      ..answer = (String _, int _) => const WaveQrQueued('k1');
    final FakeCashGateway cash = FakeCashGateway();
    final ProviderContainer c = serviceContainer(
      FakeShiftGateway(context: ServiceContext(openShift: demoShift(waveQrPaymentEnabled: true))),
      extra: <Override>[
        waveQrGatewayProvider.overrideWithValue(waveQr),
        cashGatewayProvider.overrideWithValue(cash),
        rideGatewayProvider.overrideWithValue(ride.FakeRideGateway(ride: completedRide())),
        rideClockProvider.overrideWithValue(() => ride.demoNow),
      ],
    );
    await c.read(waveQrControllerProvider.notifier).open(completedRide());
    await pumpEventQueue();
    await c.read(waveQrControllerProvider.notifier).declare();
    await pumpEventQueue();
    return (c, waveQr, cash);
  }

  const WaveQrRefused refusal = WaveQrRefused(WaveQrFailure.providerNotAvailable);

  test('refus reçu écran quitté : l’avis désigne la course', () async {
    final (ProviderContainer c, FakeWaveQrGateway waveQr, _) = await queued();
    expect(c.read(waveQrRefusedNoticeProvider), isNull);

    waveQr.emit('k1', refusal);
    await pumpEventQueue();

    expect(c.read(waveQrRefusedNoticeProvider), ride.demoRideId);
  });

  test('refus reçu écran ouvert : le message est à l’écran, pas d’avis', () async {
    final (ProviderContainer c, FakeWaveQrGateway waveQr, _) = await queued();
    c.read(waveQrControllerProvider.notifier).screenOpen = true;

    waveQr.emit('k1', refusal);
    await pumpEventQueue();

    expect(c.read(waveQrRefusedNoticeProvider), isNull);
  });

  test('un autre refus ne crée pas d’avis', () async {
    final (ProviderContainer c, FakeWaveQrGateway waveQr, _) = await queued();

    waveQr.emit('k1', const WaveQrRefused(WaveQrFailure.refused));
    await pumpEventQueue();

    expect(c.read(waveQrRefusedNoticeProvider), isNull);
  });

  test('l’avis est remis à zéro au changement de chauffeur et à la fin de session', () async {
    for (final bool expired in <bool>[false, true]) {
      final (ProviderContainer c, FakeWaveQrGateway waveQr, _) = await queued();
      waveQr.emit('k1', refusal);
      await pumpEventQueue();
      expect(c.read(waveQrRefusedNoticeProvider), ride.demoRideId);

      final ServiceScopeListener l = c.read(listenerProvider);
      await (expired ? l.onSessionExpired() : l.onUserChanged());

      expect(c.read(waveQrRefusedNoticeProvider), isNull);
    }
  });

  test('l’encaissement de la course ferme l’avis, celui d’une autre course non', () async {
    final (ProviderContainer c, FakeWaveQrGateway waveQr, _) = await queued();
    waveQr.emit('k1', refusal);
    await pumpEventQueue();

    c.read(waveQrRefusedNoticeProvider.notifier).clear(rideId: 'autre-course');
    expect(c.read(waveQrRefusedNoticeProvider), ride.demoRideId);

    await c.read(cashControllerProvider.notifier).open(completedRide());
    await pumpEventQueue();
    await c.read(cashControllerProvider.notifier).confirm();
    await pumpEventQueue();

    expect(c.read(waveQrRefusedNoticeProvider), isNull);
  });

  testWidgets('la carte dit le même titre et le même texte, et « Fermer » la retire', (tester) async {
    final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));
    final ProviderContainer c = ProviderContainer();
    addTearDown(c.dispose);
    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: c,
        child: MaterialApp(
          theme: FidjuTheme.light(tablet: true),
          locale: const Locale('fr'),
          supportedLocales: AppLocalizations.supportedLocales,
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          home: const Scaffold(body: WaveQrRefusedNoticeCard()),
        ),
      ),
    );
    expect(find.text(fr.waveQrUnavailableTitle), findsNothing);

    c.read(waveQrRefusedNoticeProvider.notifier).show(ride.demoRideId);
    await tester.pump();

    expect(find.text(fr.waveQrUnavailableTitle), findsOneWidget);
    expect(find.text(fr.waveQrFailureUnavailable), findsOneWidget);
    expect(tester.getSize(find.widgetWithText(TextButton, fr.serviceClose)).height, greaterThanOrEqualTo(48));

    await tester.tap(find.widgetWithText(TextButton, fr.serviceClose));
    await tester.pump();

    expect(find.text(fr.waveQrUnavailableTitle), findsNothing);
    expect(c.read(waveQrRefusedNoticeProvider), isNull);
  });
}
