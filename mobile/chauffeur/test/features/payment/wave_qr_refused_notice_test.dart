import 'package:chauffeur/features/payment/cash_controller.dart';
import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/payment/wave_qr_availability.dart';
import 'package:chauffeur/features/payment/wave_qr_controller.dart';
import 'package:chauffeur/features/payment/wave_qr_gateway.dart';
import 'package:chauffeur/features/payment/wave_qr_state.dart' show WaveQrPhase;
import 'package:chauffeur/features/payment/widgets/wave_qr_refused_notice_card.dart';
import 'package:chauffeur/features/ride/ride_controller.dart' show rideControllerProvider;
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/service/service_controller.dart' show serviceControllerProvider;
import 'package:chauffeur/features/service/service_scope_listener.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_fakes.dart' as ride show FakeRideGateway, demoNow, demoRide, demoRideId;
import '../service/service_fakes.dart' show FakeShiftGateway, demoShift, demoShiftId, serviceContainer;
import 'cash_fakes.dart' show FakeCashGateway, completedRide;
import 'wave_qr_fakes.dart' show FakeWaveQrGateway;

/// Déclaration « payé par Wave » gardée puis refusée (`422 PAYMENT_PROVIDER_NOT_AVAILABLE`)
/// après la sortie de l'écran : avis sur l'accueil (ADR 0089, L1-RID-03).
void main() {
  setUpAll(DakarTime.ensureInitialized);

  final Provider<ServiceScopeListener> listenerProvider = Provider<ServiceScopeListener>(
    (Ref ref) => ServiceScopeListener(ref),
  );

  Future<(ProviderContainer, FakeWaveQrGateway, FakeCashGateway)> queued({DateTime? completedAt}) async {
    final DriverRide shown = completedRide(completedAt: completedAt);
    final FakeWaveQrGateway waveQr = FakeWaveQrGateway()
      ..answer = (String _, int _) => const WaveQrQueued('k1');
    final FakeCashGateway cash = FakeCashGateway();
    final ProviderContainer c = serviceContainer(
      FakeShiftGateway(context: ServiceContext(openShift: demoShift(waveQrPaymentEnabled: true))),
      extra: <Override>[
        waveQrGatewayProvider.overrideWithValue(waveQr),
        cashGatewayProvider.overrideWithValue(cash),
        rideGatewayProvider.overrideWithValue(ride.FakeRideGateway(ride: shown)),
        rideClockProvider.overrideWithValue(() => ride.demoNow),
      ],
    );
    // Service lu d'abord : le refus est retenu pour ce service.
    c.read(serviceControllerProvider);
    await pumpEventQueue();
    await c.read(waveQrControllerProvider.notifier).open(shown);
    await pumpEventQueue();
    await c.read(waveQrControllerProvider.notifier).declare();
    await pumpEventQueue();
    return (c, waveQr, cash);
  }

  const WaveQrRefused refusal = WaveQrRefused(WaveQrFailure.providerNotAvailable);

  test('refus reçu écran quitté : l’avis désigne la course, son montant dû et son heure de fin', () async {
    final DateTime completedAt = DateTime.utc(2026, 12, 18, 14, 32);
    final (ProviderContainer c, FakeWaveQrGateway waveQr, _) = await queued(completedAt: completedAt);
    expect(c.read(waveQrRefusedNoticeProvider), isNull);

    waveQr.emit('k1', refusal);
    await pumpEventQueue();

    final WaveQrRefusedRide? notice = c.read(waveQrRefusedNoticeProvider);
    expect(notice?.rideId, ride.demoRideId);
    expect(notice?.amountXof, 500);
    expect(notice?.completedAt, completedAt);
  });

  test('course vue payée en ligne avant le refus : aucun avis, le refus reste retenu pour le service', () async {
    final (ProviderContainer c, FakeWaveQrGateway waveQr, _) = await queued();
    c.read(waveQrControllerProvider.notifier).ridePaidElsewhere(completedRide(status: RideStatus.paid));

    waveQr.emit('k1', refusal);
    await pumpEventQueue();

    expect(c.read(waveQrRefusedNoticeProvider), isNull);
    expect(c.read(waveQrControllerProvider).phase, WaveQrPhase.paid);
    expect(c.read(waveQrRefusedShiftProvider), demoShiftId);
  });

  test('avis affiché puis course vue payée en ligne : l’avis de cette course disparaît', () async {
    final (ProviderContainer c, FakeWaveQrGateway waveQr, _) = await queued();
    waveQr.emit('k1', refusal);
    await pumpEventQueue();
    expect(c.read(waveQrRefusedNoticeProvider)?.rideId, ride.demoRideId);

    c.read(waveQrControllerProvider.notifier).ridePaidElsewhere(completedRide(status: RideStatus.paid));

    expect(c.read(waveQrRefusedNoticeProvider), isNull);
  });

  test('l’avis d’une autre course n’est pas retiré par une course payée', () async {
    final (ProviderContainer c, FakeWaveQrGateway waveQr, _) = await queued();
    waveQr.emit('k1', refusal);
    await pumpEventQueue();

    c.read(waveQrControllerProvider.notifier).ridePaidElsewhere(
      ride.demoRide(id: 'autre-course', status: RideStatus.paid),
    );

    expect(c.read(waveQrRefusedNoticeProvider)?.rideId, ride.demoRideId);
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
      expect(c.read(waveQrRefusedNoticeProvider)?.rideId, ride.demoRideId);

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
    expect(c.read(waveQrRefusedNoticeProvider)?.rideId, ride.demoRideId);

    await c.read(cashControllerProvider.notifier).open(completedRide());
    await pumpEventQueue();
    await c.read(cashControllerProvider.notifier).confirm();
    await pumpEventQueue();

    expect(c.read(waveQrRefusedNoticeProvider), isNull);
  });

  Future<ProviderContainer> pumpCard(WidgetTester tester) async {
    final ProviderContainer c = ProviderContainer(
      overrides: <Override>[rideGatewayProvider.overrideWithValue(ride.FakeRideGateway())],
    );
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
    return c;
  }

  testWidgets('la carte dit le titre, la course et le texte, et « J’ai lu » la retire', (tester) async {
    final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));
    final ProviderContainer c = await pumpCard(tester);
    expect(find.text(fr.waveQrUnavailableTitle), findsNothing);

    c
        .read(waveQrRefusedNoticeProvider.notifier)
        .show(WaveQrRefusedRide(rideId: ride.demoRideId, amountXof: 500, completedAt: DateTime.utc(2026, 12, 18, 14, 32)));
    await tester.pump();

    expect(find.text(fr.waveQrUnavailableTitle), findsOneWidget);
    expect(find.text('Course de 500\u00a0FCFA terminée à 14:32'), findsOneWidget);
    expect(find.text(fr.waveQrFailureUnavailable), findsOneWidget);
    // Le titre, puis la course, puis le texte.
    expect(
      tester.getTopLeft(find.text(fr.waveQrUnavailableTitle)).dy,
      lessThan(tester.getTopLeft(find.text('Course de 500\u00a0FCFA terminée à 14:32')).dy),
    );
    expect(
      tester.getTopLeft(find.text('Course de 500\u00a0FCFA terminée à 14:32')).dy,
      lessThan(tester.getTopLeft(find.text(fr.waveQrFailureUnavailable)).dy),
    );
    expect(fr.waveQrNoticeRead, 'J’ai lu');
    expect(find.text(fr.serviceClose), findsNothing);
    expect(tester.getSize(find.widgetWithText(TextButton, fr.waveQrNoticeRead)).height, greaterThanOrEqualTo(48));

    await tester.tap(find.widgetWithText(TextButton, fr.waveQrNoticeRead));
    await tester.pump();

    expect(find.text(fr.waveQrUnavailableTitle), findsNothing);
    expect(c.read(waveQrRefusedNoticeProvider), isNull);
  });

  testWidgets('heure de fin absente : « Course de 500 FCFA » seulement', (tester) async {
    final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));
    final ProviderContainer c = await pumpCard(tester);

    c.read(waveQrRefusedNoticeProvider.notifier).show(WaveQrRefusedRide(rideId: ride.demoRideId, amountXof: 1400));
    await tester.pump();

    expect(find.text('Course de 1\u00a0400\u00a0FCFA'), findsOneWidget);
    expect(find.textContaining('terminée'), findsNothing);
    expect(find.text(fr.waveQrFailureUnavailable), findsOneWidget);
  });

  testWidgets('montant absent : pas de ligne de course, le reste de l’avis est là', (tester) async {
    final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));
    final ProviderContainer c = await pumpCard(tester);

    c
        .read(waveQrRefusedNoticeProvider.notifier)
        .show(WaveQrRefusedRide(rideId: ride.demoRideId, completedAt: DateTime.utc(2026, 12, 18, 14, 32)));
    await tester.pump();

    expect(find.byKey(const ValueKey<String>('avis-declaration-wave-course')), findsNothing);
    expect(find.textContaining('Course de'), findsNothing);
    expect(find.text(fr.waveQrUnavailableTitle), findsOneWidget);
    expect(find.text(fr.waveQrFailureUnavailable), findsOneWidget);
  });

  // Lecture de la course hors du temps simulé de `testWidgets` : `pumpEventQueue` n'y finirait jamais.
  Future<ProviderContainer> rideSeenContainer(WidgetTester tester) async {
    final ProviderContainer c = serviceContainer(
      FakeShiftGateway(context: ServiceContext(openShift: demoShift(waveQrPaymentEnabled: true))),
      extra: <Override>[
        rideGatewayProvider.overrideWithValue(ride.FakeRideGateway(ride: completedRide())),
        rideClockProvider.overrideWithValue(() => ride.demoNow),
      ],
    );
    await tester.runAsync(() async {
      await c.read(rideControllerProvider.notifier).open(ride.demoRideId);
      await pumpEventQueue();
    });
    return c;
  }

  Future<void> pumpCardIn(WidgetTester tester, ProviderContainer c) => tester.pumpWidget(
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

  testWidgets('avis publié carte absente, course vue payée, puis carte affichée : pas d’avis, pas d’exception', (tester) async {
    final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));
    final ProviderContainer c = await rideSeenContainer(tester);
    c.read(waveQrRefusedNoticeProvider.notifier).show(WaveQrRefusedRide(rideId: ride.demoRideId, amountXof: 500));
    expect(c.read(waveQrRefusedNoticeProvider), isNotNull);

    await tester.runAsync(() async => c.read(rideControllerProvider.notifier).paymentRecorded(ride.demoRideId));
    expect(c.read(rideControllerProvider).ride?.status, RideStatus.paid);

    await pumpCardIn(tester, c);
    await tester.pump();

    expect(tester.takeException(), isNull);
    expect(find.text(fr.waveQrUnavailableTitle), findsNothing);
    expect(c.read(waveQrRefusedNoticeProvider), isNull);
  });

  testWidgets('carte affichée, puis course vue payée : l’avis disparaît sans exception', (tester) async {
    final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));
    final ProviderContainer c = await rideSeenContainer(tester);
    await pumpCardIn(tester, c);
    c.read(waveQrRefusedNoticeProvider.notifier).show(WaveQrRefusedRide(rideId: ride.demoRideId, amountXof: 500));
    await tester.pump();
    expect(find.text(fr.waveQrUnavailableTitle), findsOneWidget);

    await tester.runAsync(() async => c.read(rideControllerProvider.notifier).paymentRecorded(ride.demoRideId));
    await tester.pump();
    await tester.pump();

    expect(tester.takeException(), isNull);
    expect(find.text(fr.waveQrUnavailableTitle), findsNothing);
    expect(c.read(waveQrRefusedNoticeProvider), isNull);
  });
}
