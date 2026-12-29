import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/payment/wave_payment_controller.dart';
import 'package:passager/features/payment/wave_payment_gateway.dart';
import 'package:passager/features/payment/wave_payment_models.dart';
import 'package:passager/features/ride/price/xof_format.dart';
import 'package:passager/features/ride/tracking/tracked_ride.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../alert/alert_fakes.dart' show FakeNetworkStatus;
import '../ride/order/support.dart' show pumpFrames;
import '../ride/tracking/support.dart';
import 'wave_payment_fakes.dart';

final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));
final String amount = fr.priceAmount(formatXofNumber(500));

/// Appuie sur le bouton de clé [key].
Future<void> tapKey(WidgetTester tester, String key) async {
  final Finder finder = find.byKey(ValueKey<String>(key));
  await tester.ensureVisible(finder);
  await tester.tap(find.descendant(of: finder, matching: find.byType(TextButton)));
  await pumpFrames(tester);
}

void main() {
  late FakeWavePaymentGateway payments;
  late List<Uri> opened;
  late bool canOpen;

  setUp(() {
    payments = FakeWavePaymentGateway();
    opened = <Uri>[];
    canOpen = true;
  });

  Future<ProviderContainer> pump(
    WidgetTester tester, {
    List<Object>? script,
    List<Override> overrides = const <Override>[],
  }) {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.addAll(script ?? <Object>[trackedRideJson(status: 'TERMINEE')]);
    return pumpTracking(
      tester,
      backend: backend,
      payments: payments,
      openCheckout: (Uri uri) async {
        opened.add(uri);
        return canOpen;
      },
      overrides: <Override>[
        networkStatusProvider.overrideWithValue(FakeNetworkStatus()),
        ...overrides,
      ],
    );
  }

  /// Ferme l'écran : ses minuteurs s'arrêtent.
  Future<void> close(WidgetTester tester) => tester.pumpWidget(const SizedBox());

  testWidgets('payer : une demande, l\'adresse ouverte hors de l\'app, puis l\'attente', (
    WidgetTester tester,
  ) async {
    await pump(tester);
    expect(find.text(fr.wavePay(amount)), findsOneWidget);
    expect(payments.checkoutKeys, isEmpty, reason: 'rien ne part avant le geste');

    await tapKey(tester, 'wave-pay');

    expect(payments.checkoutKeys, hasLength(1));
    expect(IdempotencyKey.isValid(payments.checkoutKeys.single), isTrue);
    expect(opened, <Uri>[Uri.parse(fakeCheckoutUrl)]);
    expect(find.text(fr.wavePendingTitle), findsOneWidget);
    expect(find.textContaining('pay.test'), findsNothing);
    await close(tester);
  });

  testWidgets('ouverture : un second appui ne fait rien', (WidgetTester tester) async {
    payments.checkoutGate = Completer<void>();
    await pump(tester);

    await tapKey(tester, 'wave-pay');

    expect(find.text(fr.waveOpeningTitle), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('wave-back-home')), findsNothing);
    expect(payments.checkoutKeys, hasLength(1));
    payments.checkoutGate!.complete();
    await pumpFrames(tester);
    await close(tester);
  });

  testWidgets('réponse non reçue puis 502 : « Réessayer » renvoie la même clé', (
    WidgetTester tester,
  ) async {
    payments.checkoutAnswers.addAll(<CheckoutResult>[
      const CheckoutUnconfirmed(),
      const CheckoutProviderError(),
      CheckoutCreated(payment()),
    ]);
    await pump(tester);

    await tapKey(tester, 'wave-pay');
    expect(find.text(fr.waveUncertainTitle), findsOneWidget);
    await tapKey(tester, 'wave-resend');
    expect(find.text(fr.waveProviderErrorTitle), findsOneWidget);
    await tapKey(tester, 'wave-resend');

    expect(find.text(fr.wavePendingTitle), findsOneWidget);
    expect(payments.checkoutKeys, hasLength(3));
    expect(payments.checkoutKeys.toSet(), hasLength(1));
    await close(tester);
  });

  testWidgets('refus : retour aux espèces ou nouvel essai avec une nouvelle clé', (
    WidgetTester tester,
  ) async {
    await pump(tester);
    await tapKey(tester, 'wave-pay');

    payments.listAnswer = PaymentsLoaded(<RidePayment>[payment(status: 'FAILED')]);
    await elapse(tester, pollInterval);

    expect(find.text(fr.waveRefusedTitle), findsOneWidget);
    expect(find.text(fr.wavePayCash), findsOneWidget);
    await tapKey(tester, 'wave-retry');
    expect(payments.checkoutKeys, hasLength(2));
    expect(payments.checkoutKeys.toSet(), hasLength(2));
    await close(tester);
  });

  for (final String status in <String>['CANCELLED', 'EXPIRED']) {
    testWidgets('paiement $status : abandonné', (WidgetTester tester) async {
      payments.listAnswer = PaymentsLoaded(<RidePayment>[payment(status: status)]);
      await pump(tester);

      expect(find.text(fr.waveAbandonedTitle), findsOneWidget);
      expect(payments.checkoutKeys, isEmpty);
      await close(tester);
    });
  }

  testWidgets('réouverture avec une demande en attente : relue, même adresse rouverte', (
    WidgetTester tester,
  ) async {
    payments.listAnswer = PaymentsLoaded(<RidePayment>[payment()]);
    await pump(tester);
    expect(find.text(fr.wavePendingTitle), findsOneWidget);

    await tapKey(tester, 'wave-reopen');

    expect(opened, <Uri>[Uri.parse(fakeCheckoutUrl)]);
    expect(payments.checkoutKeys, isEmpty, reason: 'aucune nouvelle demande');
    await close(tester);
  });

  testWidgets('retour dans l\'app : les paiements sont relus, sans rien déduire du retour', (
    WidgetTester tester,
  ) async {
    await pump(tester);
    await tapKey(tester, 'wave-pay');
    final int reads = payments.listed.length;
    payments.listAnswer = PaymentsLoaded(<RidePayment>[payment()]);

    for (final AppLifecycleState state in <AppLifecycleState>[
      AppLifecycleState.inactive,
      AppLifecycleState.hidden,
      AppLifecycleState.paused,
      AppLifecycleState.hidden,
      AppLifecycleState.inactive,
      AppLifecycleState.resumed,
    ]) {
      tester.binding.handleAppLifecycleStateChanged(state);
    }
    await pumpFrames(tester);

    expect(payments.listed.length, greaterThan(reads));
    expect(find.text(fr.wavePendingTitle), findsOneWidget);
    expect(find.text(fr.trackingPaidTitle), findsNothing);
    await close(tester);
  });

  /// Départ vers une autre app puis retour.
  Future<void> leaveAndResume(WidgetTester tester) async {
    for (final AppLifecycleState state in <AppLifecycleState>[
      AppLifecycleState.inactive,
      AppLifecycleState.hidden,
      AppLifecycleState.paused,
      AppLifecycleState.hidden,
      AppLifecycleState.inactive,
      AppLifecycleState.resumed,
    ]) {
      tester.binding.handleAppLifecycleStateChanged(state);
    }
    await pumpFrames(tester);
  }

  for (final bool offline in <bool>[true, false]) {
    for (final bool refused in <bool>[false, true]) {
      final String wait = refused ? 'déjà en cours' : 'en attente';
      final String failure = offline ? 'sans réseau' : 'en échec';
      testWidgets('retour, lecture $failure : paiement $wait gardé, espèces confirmées', (
        WidgetTester tester,
      ) async {
        if (refused) {
          payments.checkoutAnswers.add(const CheckoutRefused(CheckoutRefusal.inProgress));
        }
        await pump(tester);
        await tapKey(tester, 'wave-pay');
        payments.listAnswer = PaymentsUnavailable(offline: offline);

        await leaveAndResume(tester);

        expect(
          find.text(refused ? fr.waveInProgressText : fr.wavePendingText),
          findsOneWidget,
        );
        expect(find.text(fr.wavePay(amount)), findsNothing);
        await tapKey(tester, 'wave-cash');
        expect(find.text(fr.waveConfirmCashText), findsOneWidget);
        expect(payments.cashKeys, isEmpty);
        await close(tester);
      });
    }
  }

  testWidgets('course payée pendant la demande : la réponse tardive n\'ouvre pas Wave', (
    WidgetTester tester,
  ) async {
    payments.checkoutGate = Completer<void>();
    await pump(
      tester,
      script: <Object>[
        trackedRideJson(status: 'TERMINEE', revision: 5),
        trackedRideJson(status: 'PAYEE', revision: 6),
      ],
    );
    await tapKey(tester, 'wave-pay');
    await elapse(tester, pollInterval);
    expect(find.text(fr.trackingPaidTitle), findsOneWidget);

    payments.checkoutGate!.complete();
    await pumpFrames(tester);

    expect(opened, isEmpty);
    await close(tester);
  });

  testWidgets('réponse après la fermeture : rien ne s\'ouvre, puis la même clé est renvoyée', (
    WidgetTester tester,
  ) async {
    payments.checkoutGate = Completer<void>();
    final ProviderContainer container = await pump(tester);
    final WavePaymentController controller = container.read(wavePaymentProvider.notifier);
    await tapKey(tester, 'wave-pay');

    controller.detach();
    payments.checkoutGate!.complete();
    await pumpFrames(tester);
    expect(opened, isEmpty);

    // Retour sur l'écran : pas de chargement sans fin.
    payments.checkoutGate = null;
    controller.attach(TrackedRide.fromJson(trackedRideJson(status: 'TERMINEE')));
    await pumpFrames(tester);
    expect(find.text(fr.waveUncertainTitle), findsOneWidget);
    expect(opened, isEmpty);
    await tapKey(tester, 'wave-resend');
    expect(payments.checkoutKeys, hasLength(2));
    expect(payments.checkoutKeys.toSet(), hasLength(1));
    await close(tester);
  });

  testWidgets('payé : seulement quand le cœur passe la course à PAYEE', (
    WidgetTester tester,
  ) async {
    payments.listAnswer = PaymentsLoaded(<RidePayment>[payment()]);
    await pump(
      tester,
      script: <Object>[
        trackedRideJson(status: 'TERMINEE', revision: 5),
        trackedRideJson(status: 'PAYEE', revision: 6),
      ],
    );
    payments.listAnswer = PaymentsLoaded(<RidePayment>[payment(status: 'SUCCEEDED')]);

    await elapse(tester, pollInterval);

    expect(find.text(fr.trackingPaidTitle), findsOneWidget);
    expect(find.text(fr.paidByWave(amount)), findsOneWidget);
    await close(tester);
  });

  testWidgets('déclaré par le chauffeur : jamais dit « reçus »', (WidgetTester tester) async {
    payments.listAnswer = PaymentsLoaded(<RidePayment>[
      payment(status: 'SUCCEEDED', channel: 'MERCHANT_QR_DECLARATION'),
    ]);
    await pump(tester, script: <Object>[trackedRideJson(status: 'PAYEE')]);

    expect(find.text(fr.paidDeclared), findsOneWidget);
    expect(find.text(fr.paidByWave(amount)), findsNothing);
    await close(tester);
  });

  testWidgets('espèces pendant l\'attente : confirmation, seul le mode change', (
    WidgetTester tester,
  ) async {
    payments.listAnswer = PaymentsLoaded(<RidePayment>[payment()]);
    await pump(tester);

    await tapKey(tester, 'wave-cash');
    expect(find.text(fr.waveConfirmCashTitle), findsOneWidget);
    await tapKey(tester, 'wave-confirm-wait');
    expect(find.text(fr.waveConfirmCashTitle), findsNothing);
    expect(payments.cashKeys, isEmpty);

    await tapKey(tester, 'wave-cash');
    await tapKey(tester, 'wave-confirm-yes');

    expect(payments.cashKeys, hasLength(1));
    expect(find.text(fr.waveCashTitle(amount)), findsOneWidget);
    expect(find.text(fr.trackingPaidTitle), findsNothing);
    await close(tester);
  });

  testWidgets('espèces sans demande : pas de confirmation', (WidgetTester tester) async {
    await pump(tester);

    await tapKey(tester, 'wave-cash');

    expect(find.text(fr.waveCashTitle(amount)), findsOneWidget);
    expect(payments.cashKeys, hasLength(1));
    await close(tester);
  });

  testWidgets('sans réseau à l\'arrivée : aucune session créée, rien de gardé', (
    WidgetTester tester,
  ) async {
    await pump(
      tester,
      script: <Object>[
        trackedRideJson(status: 'TERMINEE'),
        const NetworkUnavailable(NetworkFailure.unreachable),
      ],
    );
    await elapse(tester, pollInterval);

    expect(find.text(fr.waveOfflineBanner), findsOneWidget);
    expect(find.text(fr.waveArrivalOffline), findsOneWidget);
    await tapKey(tester, 'wave-pay');
    expect(payments.checkoutKeys, isEmpty);
    await tapKey(tester, 'wave-cash');
    expect(find.text(fr.waveCashTitle(amount)), findsOneWidget);
    expect(payments.cashKeys, isEmpty, reason: 'rien en file');
    await close(tester);
  });

  testWidgets('sans réseau pendant l\'attente, puis retour : relu', (WidgetTester tester) async {
    payments.listAnswer = PaymentsLoaded(<RidePayment>[payment()]);
    await pump(
      tester,
      script: <Object>[
        trackedRideJson(status: 'TERMINEE'),
        const NetworkUnavailable(NetworkFailure.unreachable),
        trackedRideJson(status: 'TERMINEE'),
      ],
    );
    payments.listAnswer = const PaymentsUnavailable(offline: true);
    await elapse(tester, pollInterval);

    expect(find.text(fr.waveUnverifiedOfflineText), findsOneWidget);
    expect(find.text(fr.waveUnverifiedOfflineReason), findsOneWidget);

    payments.listAnswer = PaymentsLoaded(<RidePayment>[payment(status: 'FAILED')]);
    await elapse(tester, pollInterval);

    expect(find.text(fr.waveRefusedTitle), findsOneWidget);
    await close(tester);
  });

  testWidgets('délai écoulé : espèces en premier, Wave encore possible, aucune durée', (
    WidgetTester tester,
  ) async {
    payments.listAnswer = PaymentsLoaded(<RidePayment>[payment()]);
    await pump(
      tester,
      script: <Object>[
        <String, Object?>{
          ...trackedRideJson(status: 'TERMINEE'),
          'mobilePaymentDeadlineAt': '2026-12-28T10:45:00Z',
        },
      ],
      overrides: <Override>[
        paymentClockProvider.overrideWithValue(() => DateTime.utc(2026, 12, 28, 11)),
      ],
    );

    expect(find.text(fr.waveNotReceivedTitle), findsOneWidget);
    expect(find.text(fr.waveDeadlinePendingText), findsOneWidget);
    expect(find.text(fr.waveReopen), findsOneWidget);
    await close(tester);
  });

  testWidgets('lecture en échec : aucun état deviné', (WidgetTester tester) async {
    payments.listAnswer = const PaymentsUnavailable();
    await pump(tester);

    expect(find.text(fr.waveReadFailedText), findsOneWidget);
    payments.listAnswer = const PaymentsLoaded(<RidePayment>[]);
    await tapKey(tester, 'wave-reload');
    expect(find.text(fr.wavePay(amount)), findsOneWidget);
    await close(tester);
  });

  testWidgets('Wave ne s\'ouvre pas : la même adresse se rouvre', (WidgetTester tester) async {
    canOpen = false;
    await pump(tester);

    await tapKey(tester, 'wave-pay');
    expect(find.text(fr.waveNotOpenedTitle), findsOneWidget);
    canOpen = true;
    await tapKey(tester, 'wave-reopen');

    expect(find.text(fr.wavePendingTitle), findsOneWidget);
    expect(payments.checkoutKeys, hasLength(1));
    await close(tester);
  });

  testWidgets('Wave ne s\'ouvre pas, puis espèces : confirmation demandée', (
    WidgetTester tester,
  ) async {
    canOpen = false;
    await pump(tester);
    await tapKey(tester, 'wave-pay');
    expect(find.text(fr.waveNotOpenedTitle), findsOneWidget);

    await tapKey(tester, 'wave-cash');

    expect(find.text(fr.waveConfirmCashTitle), findsOneWidget);
    expect(find.text(fr.waveConfirmCashText), findsOneWidget);
    expect(payments.cashKeys, isEmpty, reason: 'rien ne part avant la confirmation');
    await tapKey(tester, 'wave-confirm-yes');
    expect(payments.cashKeys, hasLength(1));
    expect(find.text(fr.waveCashTitle(amount)), findsOneWidget);
    await close(tester);
  });

  testWidgets('une adresse qui n\'est pas https n\'est pas ouverte', (WidgetTester tester) async {
    payments.checkoutAnswers.add(CheckoutCreated(payment(url: 'http://pay.test/c/demo')));
    await pump(tester);

    await tapKey(tester, 'wave-pay');

    expect(opened, isEmpty);
    expect(find.text(fr.waveNotOpenedTitle), findsOneWidget);
    await close(tester);
  });

  for (final (CheckoutRefusal refusal, String title) in <(CheckoutRefusal, String)>[
    (CheckoutRefusal.providerClosed, fr.waveClosedTitle),
    (CheckoutRefusal.notPayable, fr.waveNotPayableTitle),
    (CheckoutRefusal.inProgress, fr.wavePendingTitle),
  ]) {
    testWidgets('refus ${refusal.name}', (WidgetTester tester) async {
      payments.checkoutAnswers.add(CheckoutRefused(refusal));
      await pump(tester);

      await tapKey(tester, 'wave-pay');

      expect(find.text(title), findsOneWidget);
      await close(tester);
    });
  }

  testWidgets('409 déjà payée : « Ne payez plus rien »', (WidgetTester tester) async {
    payments.checkoutAnswers.add(const CheckoutRefused(CheckoutRefusal.alreadyCompleted));
    await pump(
      tester,
      script: <Object>[
        trackedRideJson(status: 'TERMINEE', revision: 5),
        trackedRideJson(status: 'PAYEE', revision: 6),
      ],
    );

    await tapKey(tester, 'wave-pay');

    expect(find.text(fr.paidAlready), findsOneWidget);
    await close(tester);
  });

  group('session Wave échue', () {
    const String expiry = '2026-12-28T11:12:00Z';
    const String newUrl = 'https://pay.test/c/nouvelle';
    late DateTime now;
    late List<Override> clock;

    setUp(() {
      now = DateTime.utc(2026, 12, 28, 10, 42);
      clock = <Override>[paymentClockProvider.overrideWithValue(() => now)];
    });

    /// L'heure du téléphone passe l'échéance, puis une relecture périodique a lieu.
    Future<void> expire(WidgetTester tester) async {
      now = DateTime.utc(2026, 12, 28, 11, 13);
      await elapse(tester, pollInterval);
    }

    testWidgets('relancée avec une nouvelle clé, l\'ancienne adresse jamais rouverte', (
      WidgetTester tester,
    ) async {
      payments.checkoutAnswers.addAll(<CheckoutResult>[
        CheckoutCreated(payment(expiresAt: expiry)),
        CheckoutCreated(
          payment(id: 'payment-demo-2', url: newUrl, expiresAt: '2026-12-28T11:43:00Z'),
        ),
      ]);
      await pump(tester, overrides: clock);
      await tapKey(tester, 'wave-pay');
      payments.listAnswer = PaymentsLoaded(<RidePayment>[payment(expiresAt: expiry)]);
      await elapse(tester, pollInterval);
      expect(find.text(fr.wavePendingTitle), findsOneWidget);

      await expire(tester);

      expect(find.byKey(const ValueKey<String>('wave-reopen')), findsNothing);
      expect(find.text(fr.wavePay(amount)), findsOneWidget);
      expect(find.text(fr.wavePayCash), findsOneWidget);
      expect(find.text(fr.trackingPaidTitle), findsNothing);

      await tapKey(tester, 'wave-pay');

      expect(payments.checkoutKeys, hasLength(2));
      expect(payments.checkoutKeys.toSet(), hasLength(2));
      expect(opened, <Uri>[Uri.parse(fakeCheckoutUrl), Uri.parse(newUrl)]);
      expect(find.text(fr.wavePendingTitle), findsOneWidget);
      expect(find.text(fr.trackingPaidTitle), findsNothing);
      await close(tester);
    });

    testWidgets('déjà échue à la réouverture de l\'écran : écran de départ', (
      WidgetTester tester,
    ) async {
      now = DateTime.utc(2026, 12, 28, 11, 13);
      payments.listAnswer = PaymentsLoaded(<RidePayment>[payment(expiresAt: expiry)]);
      await pump(tester, overrides: clock);

      expect(find.text(fr.wavePay(amount)), findsOneWidget);
      expect(find.byKey(const ValueKey<String>('wave-reopen')), findsNothing);
      expect(find.text(fr.trackingPaidTitle), findsNothing);
      expect(opened, isEmpty);
      expect(payments.checkoutKeys, isEmpty, reason: 'rien ne part sans geste');
      await close(tester);
    });

    testWidgets('espèces : confirmation demandée avant tout envoi', (WidgetTester tester) async {
      now = DateTime.utc(2026, 12, 28, 11, 13);
      payments.listAnswer = PaymentsLoaded(<RidePayment>[payment(expiresAt: expiry)]);
      await pump(tester, overrides: clock);

      await tapKey(tester, 'wave-cash');
      expect(find.text(fr.waveConfirmCashText), findsOneWidget);
      expect(payments.cashKeys, isEmpty);
      await tapKey(tester, 'wave-confirm-yes');

      expect(payments.cashKeys, hasLength(1));
      expect(find.text(fr.waveCashTitle(amount)), findsOneWidget);
      expect(find.text(fr.trackingPaidTitle), findsNothing);
      await close(tester);
    });

    testWidgets('échéance pendant une coupure : rien n\'est gardé ni renvoyé', (
      WidgetTester tester,
    ) async {
      const NetworkUnavailable cut = NetworkUnavailable(NetworkFailure.unreachable);
      final RidePayment short = payment(expiresAt: '2026-12-28T10:42:20Z');
      payments.listAnswer = PaymentsLoaded(<RidePayment>[short]);
      await pump(
        tester,
        script: <Object>[
          trackedRideJson(status: 'TERMINEE'),
          for (int i = 0; i < 8; i++) cut,
          trackedRideJson(status: 'TERMINEE'),
        ],
        overrides: clock,
      );
      payments.listAnswer = const PaymentsUnavailable(offline: true);
      await elapse(tester, pollInterval);
      expect(find.text(fr.waveUnverifiedOfflineText), findsOneWidget);

      // Le minuteur de la session applique l'échéance sans lecture.
      now = DateTime.utc(2026, 12, 28, 10, 43);
      await elapse(tester, const Duration(seconds: 20));
      expect(find.byKey(const ValueKey<String>('wave-reopen')), findsNothing);
      expect(find.text(fr.wavePay(amount)), findsOneWidget);
      await tapKey(tester, 'wave-pay');

      // Retour du réseau : rien ne part de lui-même.
      payments.listAnswer = PaymentsLoaded(<RidePayment>[short]);
      for (int i = 0; i < 10; i++) {
        await elapse(tester, pollInterval);
      }

      expect(find.text(fr.waveOfflineBanner), findsNothing);
      expect(find.text(fr.wavePay(amount)), findsOneWidget);
      expect(payments.checkoutKeys, isEmpty, reason: 'rien en file');
      expect(payments.cashKeys, isEmpty, reason: 'rien en file');
      expect(find.text(fr.trackingPaidTitle), findsNothing);
      await close(tester);
    });

    testWidgets('le cœur la dit encore en cours : réouverture et nouvelle demande offertes', (
      WidgetTester tester,
    ) async {
      now = DateTime.utc(2026, 12, 28, 11, 13);
      payments.listAnswer = PaymentsLoaded(<RidePayment>[payment(expiresAt: expiry)]);
      payments.checkoutAnswers.add(const CheckoutRefused(CheckoutRefusal.inProgress));
      await pump(tester, overrides: clock);

      await tapKey(tester, 'wave-pay');

      expect(find.text(fr.waveInProgressText), findsOneWidget);
      expect(find.text(fr.wavePay(amount)), findsOneWidget);
      await tapKey(tester, 'wave-reopen');
      expect(opened, <Uri>[Uri.parse(fakeCheckoutUrl)]);
      expect(find.text(fr.trackingPaidTitle), findsNothing);
      await close(tester);
    });

    testWidgets('session créée à l\'instant, téléphone en avance : elle s\'ouvre', (
      WidgetTester tester,
    ) async {
      now = DateTime.utc(2026, 12, 28, 12);
      payments.checkoutAnswers.add(CheckoutCreated(payment(expiresAt: expiry)));
      await pump(tester, overrides: clock);

      await tapKey(tester, 'wave-pay');

      expect(opened, <Uri>[Uri.parse(fakeCheckoutUrl)]);
      expect(find.text(fr.wavePendingTitle), findsOneWidget);
      expect(find.text(fr.wavePay(amount)), findsOneWidget);
      await close(tester);
    });
  });
}
