import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/payment/wave_payment_controller.dart';
import 'package:passager/features/payment/wave_payment_gateway.dart';
import 'package:passager/features/payment/wave_payment_models.dart';

import '../../support/capture_fonts.dart';
import '../alert/alert_fakes.dart' show FakeNetworkStatus;
import '../ride/destination/support.dart' show captureFrameKey;
import '../ride/order/support.dart' show pumpFrames;
import '../ride/tracking/support.dart';
import 'wave_payment_fakes.dart';

/// Captures du paiement Wave en ligne (L1-PAY-02), golden tests à 360 × 800 dp. Les numéros
/// suivent ceux des maquettes (`2026-12-28-passager-paiement-wave-en-ligne`). Données fictives.
///
/// Sans option, chaque test vérifie seulement que l'état s'affiche sans erreur. Pour produire
/// les PNG (vraies polices, vraies icônes) :
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/features/payment/wave_payment_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String _folder =
    '../../../../../docs/design/captures/2026-12-28-mobile-passager-paiement-wave';

Future<void> _shoot(WidgetTester tester, String name) async {
  expect(tester.takeException(), isNull);
  if (_capture) {
    await tester.runAsync(() async {
      final BuildContext context = tester.element(find.byType(Navigator).first);
      await precacheImage(
        const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
        context,
      );
    });
    await tester.pump(const Duration(milliseconds: 300));
    await expectLater(find.byKey(captureFrameKey), matchesGoldenFile('$_folder/$name.png'));
  }
  // Ferme l'écran : ses minuteurs s'arrêtent.
  await tester.pumpWidget(const SizedBox());
}

Future<void> _tap(WidgetTester tester, String key) async {
  final Finder finder = find.byKey(ValueKey<String>(key));
  await tester.ensureVisible(finder);
  await tester.tap(find.descendant(of: finder, matching: find.byType(TextButton)));
  await pumpFrames(tester);
}

PaymentsResult _one(String status, {String? channel = 'ONLINE_CHECKOUT', String method = 'WAVE'}) =>
    PaymentsLoaded(<RidePayment>[payment(status: status, channel: channel, method: method)]);

void main() {
  late FakeWavePaymentGateway payments;

  setUpAll(() async {
    if (_capture) await loadCaptureFonts();
  });
  setUp(() => payments = FakeWavePaymentGateway());

  Future<void> open(
    WidgetTester tester, {
    List<Object>? script,
    bool canOpen = true,
    double textScale = 1,
    List<Override> overrides = const <Override>[],
  }) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.addAll(script ?? <Object>[trackedRideJson(status: 'TERMINEE')]);
    await pumpTracking(
      tester,
      backend: backend,
      payments: payments,
      openCheckout: (Uri uri) async => canOpen,
      textScale: textScale,
      overrides: <Override>[
        networkStatusProvider.overrideWithValue(FakeNetworkStatus()),
        ...overrides,
      ],
    );
  }

  final List<Object> offlineScript = <Object>[
    trackedRideJson(status: 'TERMINEE'),
    const NetworkUnavailable(NetworkFailure.unreachable),
  ];
  Map<String, Object?> deadlineRide() => <String, Object?>{
    ...trackedRideJson(status: 'TERMINEE'),
    'mobilePaymentDeadlineAt': '2026-12-28T10:45:00Z',
  };
  final List<Override> afterDeadline = <Override>[
    paymentClockProvider.overrideWithValue(() => DateTime.utc(2026, 12, 28, 11)),
  ];

  testWidgets('capture : arrivée', (WidgetTester tester) async {
    await open(tester);
    await _shoot(tester, '01-arrivee-montant-du');
  });

  testWidgets('capture : arrivée sans réseau', (WidgetTester tester) async {
    await open(tester, script: List<Object>.of(offlineScript));
    await elapse(tester, pollInterval);
    await _shoot(tester, '02-arrivee-sans-reseau');
  });

  testWidgets('capture : ouverture de Wave', (WidgetTester tester) async {
    payments.checkoutGate = Completer<void>();
    await open(tester);
    await _tap(tester, 'wave-pay');
    await _shoot(tester, '03-ouverture-de-wave');
    payments.checkoutGate!.complete();
  });

  testWidgets('capture : vérification', (WidgetTester tester) async {
    payments.listGate = Completer<void>();
    await open(tester);
    await _shoot(tester, '05-verification-au-retour');
    payments.listGate!.complete();
  });

  testWidgets('capture : attente sans réseau', (WidgetTester tester) async {
    payments.listAnswer = _one('PENDING');
    await open(tester, script: List<Object>.of(offlineScript));
    await elapse(tester, pollInterval);
    await _shoot(tester, '07-attente-sans-reseau');
  });

  testWidgets('capture : confirmation des espèces', (WidgetTester tester) async {
    payments.listAnswer = _one('PENDING');
    await open(tester);
    await _tap(tester, 'wave-cash');
    await _shoot(tester, '08-confirmer-especes');
  });

  testWidgets('capture : espèces en attente du chauffeur', (WidgetTester tester) async {
    await open(tester);
    await _tap(tester, 'wave-cash');
    await _shoot(tester, '09-especes-en-attente-du-chauffeur');
  });

  for (final (String name, String channel, String method) in <(String, String, String)>[
    ('10-paiement-recu-par-wave', 'ONLINE_CHECKOUT', 'WAVE'),
    ('11-encaisse-en-especes-par-le-chauffeur', 'CASH_COLLECTION', 'CASH'),
    ('27-paiement-wave-declare-par-le-chauffeur', 'MERCHANT_QR_DECLARATION', 'WAVE'),
  ]) {
    testWidgets('capture : $name', (WidgetTester tester) async {
      payments.listAnswer = _one('SUCCEEDED', channel: channel, method: method);
      await open(tester, script: <Object>[trackedRideJson(status: 'PAYEE')]);
      await _shoot(tester, name);
    });
  }

  for (final (String name, String status) in <(String, String)>[
    ('06-paiement-en-attente', 'PENDING'),
    ('12-paiement-refuse', 'FAILED'),
    ('13-paiement-abandonne', 'CANCELLED'),
  ]) {
    testWidgets('capture : $name', (WidgetTester tester) async {
      payments.listAnswer = _one(status);
      await open(tester);
      await _shoot(tester, name);
    });
  }

  testWidgets('capture : délai écoulé, demande en attente', (WidgetTester tester) async {
    payments.listAnswer = _one('PENDING');
    await open(tester, script: <Object>[deadlineRide()], overrides: afterDeadline);
    await _shoot(tester, '14-delai-ecoule-demande-en-attente');
  });

  testWidgets('capture : délai écoulé sans demande', (WidgetTester tester) async {
    await open(tester, script: <Object>[deadlineRide()], overrides: afterDeadline);
    await _shoot(tester, '15-delai-ecoule-sans-demande');
  });

  testWidgets('capture : session Wave échue', (WidgetTester tester) async {
    payments.listAnswer = PaymentsLoaded(<RidePayment>[
      payment(expiresAt: '2026-12-28T10:45:00Z'),
    ]);
    await open(tester, overrides: afterDeadline);
    await _shoot(tester, '34-session-expiree');
  });

  testWidgets('capture : lecture en échec', (WidgetTester tester) async {
    payments.listAnswer = const PaymentsUnavailable();
    await open(tester);
    await _shoot(tester, '16-lecture-en-echec');
  });

  testWidgets('capture : Wave ne s\'ouvre pas', (WidgetTester tester) async {
    await open(tester, canOpen: false);
    await _tap(tester, 'wave-pay');
    await _shoot(tester, '17-wave-ne-s-ouvre-pas');
  });

  for (final (String name, CheckoutResult result) in <(String, CheckoutResult)>[
    ('18-demande-non-confirmee', const CheckoutUnconfirmed()),
    ('19-wave-ne-repond-pas-502', const CheckoutProviderError()),
    ('20-paiement-wave-indisponible-422', const CheckoutRefused(CheckoutRefusal.providerClosed)),
    ('21-409-paiement-deja-en-cours', const CheckoutRefused(CheckoutRefusal.inProgress)),
    ('23-409-course-non-payable', const CheckoutRefused(CheckoutRefusal.notPayable)),
  ]) {
    testWidgets('capture : $name', (WidgetTester tester) async {
      payments.checkoutAnswers.add(result);
      await open(tester);
      await _tap(tester, 'wave-pay');
      await _shoot(tester, name);
    });
  }

  testWidgets('capture : course déjà payée', (WidgetTester tester) async {
    payments.checkoutAnswers.add(const CheckoutRefused(CheckoutRefusal.alreadyCompleted));
    await open(
      tester,
      script: <Object>[
        trackedRideJson(status: 'TERMINEE', revision: 5),
        trackedRideJson(status: 'PAYEE', revision: 6),
      ],
    );
    await _tap(tester, 'wave-pay');
    await _shoot(tester, '22-409-course-deja-payee');
  });

  testWidgets('capture : refus sans réseau', (WidgetTester tester) async {
    payments.listAnswer = _one('FAILED');
    await open(tester, script: List<Object>.of(offlineScript));
    await elapse(tester, pollInterval);
    await _shoot(tester, '24-refus-sans-reseau');
  });

  testWidgets('capture : espèces sans réseau', (WidgetTester tester) async {
    await open(tester, script: List<Object>.of(offlineScript));
    await elapse(tester, pollInterval);
    await _tap(tester, 'wave-cash');
    await _shoot(tester, '26-especes-sans-reseau');
  });

  testWidgets('capture : arrivée, texte à 130 %', (WidgetTester tester) async {
    await open(tester, textScale: 1.3);
    await _shoot(tester, '30-texte-130-arrivee');
  });

  testWidgets('capture : attente, texte à 130 %', (WidgetTester tester) async {
    payments.listAnswer = _one('PENDING');
    await open(tester, textScale: 1.3);
    await _shoot(tester, '31-texte-130-attente');
  });

  testWidgets('capture : délai écoulé, texte à 130 %', (WidgetTester tester) async {
    payments.listAnswer = _one('PENDING');
    await open(
      tester,
      script: <Object>[deadlineRide()],
      overrides: afterDeadline,
      textScale: 1.3,
    );
    await _shoot(tester, '32-texte-130-delai-ecoule');
  });

  testWidgets('capture : confirmation, texte à 130 %', (WidgetTester tester) async {
    payments.listAnswer = _one('PENDING');
    await open(tester, textScale: 1.3);
    await _tap(tester, 'wave-cash');
    await _shoot(tester, '33-texte-130-confirmer-especes');
  });
}
