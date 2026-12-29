import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/order/order_controller.dart' show rideApiProvider;
import 'package:passager/features/ride/order/ride_api.dart';
import 'package:passager/home/home_screen.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../../support/capture_fonts.dart';
import '../alert/alert_fakes.dart' show FakeNetworkStatus;
import '../ride/destination/support.dart' show captureFrameKey;
import '../ride/order/support.dart';

/// Captures de l'accueil « Une course reste à payer » (L1-PAY-02), golden tests à
/// 360 × 800 dp. Données fictives.
///
/// Sans option, chaque test vérifie seulement que l'écran s'affiche sans erreur.
/// Pour produire les PNG (vraies polices, vraies icônes) :
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/features/payment/unpaid_ride_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String _folder =
    '../../../../../docs/design/captures/2026-12-29-passager-paiement-wave-accueil';

Future<void> _shoot(WidgetTester tester, String name) async {
  expect(find.byKey(const ValueKey<String>('unpaid-ride')), findsOneWidget);
  expect(tester.takeException(), isNull);
  if (_capture) {
    await tester.runAsync(() async {
      await precacheImage(
        const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
        tester.element(find.byType(HomeScreen)),
      );
    });
    await tester.pump(const Duration(milliseconds: 300));
    await expectLater(find.byKey(captureFrameKey), matchesGoldenFile('$_folder/$name.png'));
  }
  // Ferme l'écran : ses minuteurs s'arrêtent.
  await tester.pumpWidget(const SizedBox());
}

Future<OrderBackend> _open(WidgetTester tester, {double textScale = 1}) async {
  tester.view.devicePixelRatio = 1;
  tester.view.physicalSize = const Size(360, 800);
  addTearDown(tester.view.reset);
  final OrderBackend backend = OrderBackend()
    ..unpaidScript.add(ridePage(<Map<String, Object?>>[listedRide(status: 'TERMINEE')]));
  await tester.pumpWidget(
    ProviderScope(
      overrides: <Override>[
        sessionControllerProvider.overrideWith(() => FakeSession(signedInSession())),
        rideApiProvider.overrideWithValue(RideApi(backend.client)),
        networkStatusProvider.overrideWithValue(FakeNetworkStatus()),
      ],
      child: MaterialApp(
        theme: FidjuTheme.light(),
        locale: const Locale('fr'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        builder: (BuildContext context, Widget? child) => MediaQuery(
          data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(textScale)),
          child: RepaintBoundary(key: captureFrameKey, child: child!),
        ),
        home: const HomeScreen(),
      ),
    ),
  );
  await pumpFrames(tester);
  return backend;
}

void main() {
  setUpAll(() async {
    if (_capture) await loadCaptureFonts();
  });

  testWidgets('capture : course à payer', (WidgetTester tester) async {
    await _open(tester);
    await _shoot(tester, '01-accueil-course-a-payer');
  });

  testWidgets('capture : course à payer sans réseau', (WidgetTester tester) async {
    final OrderBackend backend = await _open(tester);
    backend.unpaidScript
      ..clear()
      ..add(const NetworkUnavailable(NetworkFailure.unreachable));
    await tester.pump(const Duration(seconds: 60));
    await pumpFrames(tester);
    expect(find.byType(OfflineBanner), findsOneWidget);
    await _shoot(tester, '02-accueil-course-a-payer-sans-reseau');
  });

  testWidgets('capture : course à payer, texte à 130 %', (WidgetTester tester) async {
    await _open(tester, textScale: 1.3);
    await _shoot(tester, '30-texte-130-accueil-course-a-payer');
  });
}
