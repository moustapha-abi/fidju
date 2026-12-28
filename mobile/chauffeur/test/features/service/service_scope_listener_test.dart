import 'dart:async';

import 'package:chauffeur/core/outbox_wiring.dart';
import 'package:chauffeur/features/alert/alert_controller.dart';
import 'package:chauffeur/features/alert/alert_gateway.dart';
import 'package:chauffeur/features/alert/alert_state.dart';
import 'package:chauffeur/features/auth/auth_providers.dart';
import 'package:chauffeur/features/hailed/hailed_controller.dart';
import 'package:chauffeur/features/hailed/hailed_gateway.dart';
import 'package:chauffeur/features/hailed/hailed_state.dart';
import 'package:chauffeur/features/hailed/resumed_dropoff_controller.dart';
import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_state.dart';
import 'package:chauffeur/features/payment/cash_controller.dart';
import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/payment/cash_reminder.dart';
import 'package:chauffeur/features/payment/cash_state.dart';
import 'package:chauffeur/features/payment/wave_qr_controller.dart';
import 'package:chauffeur/features/payment/wave_qr_gateway.dart';
import 'package:chauffeur/features/payment/wave_qr_state.dart';
import 'package:chauffeur/features/queue/queue_controller.dart';
import 'package:chauffeur/features/report/report_controller.dart';
import 'package:chauffeur/features/report/report_gateway.dart';
import 'package:chauffeur/features/report/report_state.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_state.dart';
import 'package:chauffeur/features/service/close_controller.dart';
import 'package:chauffeur/features/service/close_state.dart';
import 'package:chauffeur/features/service/closed_recap.dart';
import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_scope_listener.dart';
import 'package:chauffeur/features/service/service_state.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../hailed/hailed_fakes.dart'
    show FakeHailedGateway, FakeLocationReader, demoRideId, hailedContainer, hailedRide;
import '../alert/alert_fakes.dart' show FakeAlertGateway;
import '../offer/offer_fakes.dart' as offer show FakeOfferGateway, FakeTimer, demoNow;
import '../payment/cash_fakes.dart' show FakeCashGateway, completedRide;
import '../payment/wave_qr_fakes.dart' show FakeWaveQrGateway;
import '../queue/queue_fakes.dart' show FakeQueueGateway, cashAction, completeAction;
import '../report/report_fakes.dart' show FakeReportGateway, demoReportText;
import '../ride/ride_fakes.dart' as ride show FakeRideGateway, demoNow, demoRideId;
import 'service_fakes.dart';

void main() {
  setUpAll(DakarTime.ensureInitialized);

  final Provider<ServiceScopeListener> listenerProvider = Provider<ServiceScopeListener>(
    (Ref ref) => ServiceScopeListener(ref),
  );

  /// Service ouvert et fermeture commencée : l'état à vider à la déconnexion.
  Future<ProviderContainer> withOpenShiftAndClosing() async {
    final ProviderContainer c = serviceContainer(
      FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
    );
    c.read(serviceControllerProvider);
    await pumpEventQueue();
    expect(c.read(serviceControllerProvider).phase, ServicePhase.available);
    c.read(closeControllerProvider.notifier).start(demoShift());
    expect(c.read(closeControllerProvider).phase, ClosePhase.odometer);
    return c;
  }

  test('un changement de compte vide le service ouvert et la fermeture en cours', () async {
    final ProviderContainer c = await withOpenShiftAndClosing();

    await c.read(listenerProvider).onUserChanged();

    expect(c.read(closeControllerProvider).phase, ClosePhase.idle);
    expect(c.read(closeControllerProvider).shift, isNull);
    expect(c.read(serviceControllerProvider).shift, isNull);
    expect(c.read(serviceControllerProvider).phase, ServicePhase.loading);
    await pumpEventQueue();
  });

  test('une session expirée vide aussi l’écran : le suivant ne retrouve rien', () async {
    final ProviderContainer c = await withOpenShiftAndClosing();

    await c.read(listenerProvider).onSessionExpired();

    expect(c.read(closeControllerProvider).phase, ClosePhase.idle);
    expect(c.read(serviceControllerProvider).shift, isNull);
    await pumpEventQueue();
  });

  test('une session expirée vide la proposition de course, clés d’idempotence comprises', () async {
    final ProviderContainer c = serviceContainer(
      FakeShiftGateway(),
      offers: offer.FakeOfferGateway(),
      extra: <Override>[
        offerClockProvider.overrideWithValue(() => offer.demoNow),
        offerTimerFactoryProvider.overrideWithValue(
          (Duration period, void Function(Timer timer) callback) => offer.FakeTimer(),
        ),
      ],
    );
    c.read(offerControllerProvider);
    await pumpEventQueue();
    expect(c.read(offerControllerProvider).phase, OfferPhase.offered);

    await c.read(listenerProvider).onSessionExpired();

    expect(c.read(offerControllerProvider).offer, isNull);
    expect(c.read(offerControllerProvider).phase, OfferPhase.loading);
    await pumpEventQueue();
  });

  group('course à reprendre du chauffeur précédent (L1-RID-04)', () {
    for (final (String label, Future<void> Function(ServiceScopeListener) end) in
        <(String, Future<void> Function(ServiceScopeListener))>[
          ('changement de compte', (ServiceScopeListener l) => l.onUserChanged()),
          ('session expirée', (ServiceScopeListener l) => l.onSessionExpired()),
        ]) {
      test('$label : l’identifiant est vidé, le contrôleur reconstruit ne relit pas sa course', () async {
        final ride.FakeRideGateway rides = ride.FakeRideGateway();
        final ProviderContainer c = serviceContainer(
          FakeShiftGateway(),
          offers: offer.FakeOfferGateway()..current = null,
          extra: <Override>[
            rideGatewayProvider.overrideWithValue(rides),
            offerClockProvider.overrideWithValue(() => offer.demoNow),
            offerTimerFactoryProvider.overrideWithValue(
              (Duration period, void Function(Timer timer) callback) => offer.FakeTimer(),
            ),
          ],
        );
        c.read(offerResumeRideIdProvider.notifier).set(ride.demoRideId);
        c.read(offerControllerProvider);
        await pumpEventQueue();
        expect(c.read(offerControllerProvider.notifier).resumePending, isTrue);

        await end(c.read(listenerProvider));

        expect(c.read(offerResumeRideIdProvider), isNull);
        final OfferController rebuilt = c.read(offerControllerProvider.notifier);
        expect(rebuilt.resumePending, isFalse);
        rebuilt.markResumeReady();
        await rebuilt.catchUp();
        await pumpEventQueue();
        expect(rides.loaded, isEmpty);
      });
    }
  });

  test('la fin de session ne vide pas le récapitulatif du service fermé', () async {
    final ProviderContainer c = await withOpenShiftAndClosing();
    await c.read(closedRecapProvider.notifier).begin(ClosedRecap(summary: demoSummary()));

    await c.read(listenerProvider).onUserChanged();
    await c.read(listenerProvider).onSessionExpired();

    expect(c.read(closedRecapProvider)?.summary.cashCollectedXof, 4500);
    expect(c.read(closedRecapProvider)?.signedOut, isTrue);
    await pumpEventQueue();
  });

  test('« Terminer » efface le récapitulatif déconnecté ; jamais avant la déconnexion', () async {
    final ProviderContainer c = serviceContainer(FakeShiftGateway());
    final FakeSignOut gateSignOut = FakeSignOut()..gate = Completer<void>();
    final ProviderContainer d = serviceContainer(FakeShiftGateway(), signOut: gateSignOut);

    d.read(closedRecapProvider.notifier).begin(ClosedRecap(summary: demoSummary()));
    d.read(closedRecapProvider.notifier).dismiss();
    expect(d.read(closedRecapProvider), isNotNull, reason: 'pas avant la fin de session');
    d.read(closedRecapProvider.notifier).clearAfterSignOut();
    expect(d.read(closedRecapProvider), isNotNull);

    gateSignOut.gate!.complete();
    await pumpEventQueue();
    d.read(closedRecapProvider.notifier).dismiss();
    expect(d.read(closedRecapProvider), isNull);

    await c.read(closedRecapProvider.notifier).begin(ClosedRecap(summary: demoSummary()));
    c.read(closedRecapProvider.notifier).clearAfterSignOut();
    expect(c.read(closedRecapProvider), isNull, reason: 'nouvelle connexion');
  });

  group('encaissement, paiement Wave QR, alerte et file en attente', () {
    late FakeCashGateway cash;
    late FakeWaveQrGateway waveQr;
    late FakeAlertGateway alert;
    late FakeQueueGateway queue;
    late ProviderContainer c;

    setUp(() {
      cash = FakeCashGateway();
      waveQr = FakeWaveQrGateway();
      alert = FakeAlertGateway();
      queue = FakeQueueGateway(<OutboxPendingAction>[completeAction(), cashAction()]);
      c = serviceContainer(
        FakeShiftGateway(),
        queue: queue,
        extra: <Override>[
          cashGatewayProvider.overrideWithValue(cash),
          waveQrGatewayProvider.overrideWithValue(waveQr),
          alertGatewayProvider.overrideWithValue(alert),
          rideGatewayProvider.overrideWithValue(ride.FakeRideGateway(ride: completedRide())),
          rideClockProvider.overrideWithValue(() => ride.demoNow),
        ],
      );
    });

    Future<void> endSession(bool expired) =>
        expired ? c.read(listenerProvider).onSessionExpired() : c.read(listenerProvider).onUserChanged();

    for (final bool expired in <bool>[false, true]) {
      final String event = expired ? 'une session expirée' : 'un changement de compte';

      test('$event vide l\'encaissement en espèces : ni course ni montant', () async {
        await c.read(cashControllerProvider.notifier).open(completedRide());
        await pumpEventQueue();
        expect(c.read(cashControllerProvider).ride, isNotNull);

        await endSession(expired);

        expect(c.read(cashControllerProvider).ride, isNull);
        expect(c.read(cashControllerProvider).phase, CashPhase.loading);
        expect(c.read(cashControllerProvider).sentAmountXof, isNull);
        expect(cash.recorded, isEmpty, reason: 'aucun envoi relancé');
        await pumpEventQueue();
      });

      test('$event vide le paiement Wave QR : ni course ni montant', () async {
        await c.read(waveQrControllerProvider.notifier).open(completedRide());
        await pumpEventQueue();
        expect(c.read(waveQrControllerProvider).ride, isNotNull);

        await endSession(expired);

        expect(c.read(waveQrControllerProvider).ride, isNull);
        expect(c.read(waveQrControllerProvider).phase, WaveQrPhase.loading);
        expect(c.read(waveQrControllerProvider).sentAmountXof, isNull);
        await pumpEventQueue();
      });

      test('$event vide l\'alerte : ni course, ni alerte gardée suivie, ni clé d\'idempotence', () async {
        alert.answer = () => const AlertQueued('cle-1');
        final AlertController controller = c.read(alertControllerProvider.notifier)..open(ride.demoRideId);
        await pumpEventQueue();
        await controller.send();
        expect(c.read(alertControllerProvider).phase, AlertPhase.queued);
        expect(alert.created, hasLength(1));

        // La file du compte n'est plus lue : purgée ou mise à l'écart par l'écouteur de la file.
        alert.clearForSessionEnd();
        await endSession(expired);

        expect(c.read(alertControllerProvider).rideId, isNull);
        expect(c.read(alertControllerProvider).phase, AlertPhase.confirm);
        expect(c.read(alertControllerProvider).showsNotice, isFalse);
        // Le résultat de l'alerte du chauffeur précédent n'écrit rien chez le suivant.
        alert.publish(const AlertOutcome('cle-1', AlertSent()));
        await pumpEventQueue();
        expect(c.read(alertControllerProvider).rideId, isNull);
        // Un chauffeur suivant sur la même course n'hérite pas de la clé du précédent.
        alert.answer = null;
        c.read(alertControllerProvider.notifier).open(ride.demoRideId);
        await pumpEventQueue();
        await c.read(alertControllerProvider.notifier).send();
        expect(alert.created, hasLength(2));
        expect(alert.created[1].$2, isNot('cle-1'));
      });

      test('$event vide la vue de la file, sans toucher la file locale ni relancer un envoi', () async {
        c.read(queueControllerProvider.notifier).open();
        await pumpEventQueue();
        expect(c.read(queueControllerProvider).lines, hasLength(2));

        await endSession(expired);

        expect(c.read(queueControllerProvider).lines, isEmpty);
        expect(c.read(queueControllerProvider).loaded, isFalse);
        expect(queue.items, hasLength(2), reason: 'la file persistée reste intacte (ADR 0014)');
        expect(queue.retries, 0, reason: 'aucun renvoi relancé');
        await pumpEventQueue();
      });

      test('$event vide le rappel d\'encaissement en file : rien du compte d\'avant, file intacte', () async {
        final _SwitchingQueueGateway gateway = _SwitchingQueueGateway(<OutboxPendingAction>[cashAction()]);
        final ProviderContainer r = serviceContainer(
          FakeShiftGateway(),
          queue: gateway,
        );
        r.listen<AsyncValue<QueuedCashReminder?>>(
          queuedCashReminderProvider,
          (AsyncValue<QueuedCashReminder?>? _, AsyncValue<QueuedCashReminder?> _) {},
        );
        await pumpEventQueue();
        expect(r.read(queuedCashReminderProvider).value?.rideId, 'ride-1');

        // Le compte suivant (ou sans session) n'a aucun encaissement en file.
        gateway.otherAccount = true;
        await (expired ? r.read(listenerProvider).onSessionExpired() : r.read(listenerProvider).onUserChanged());
        await pumpEventQueue();

        expect(r.read(queuedCashReminderProvider).value, isNull);
        expect(gateway.items, hasLength(1), reason: 'la file persistée reste intacte (ADR 0014)');
        expect(gateway.retries, 0, reason: 'aucun renvoi relancé');
      });
    }

    test('encaissement : envoi en vol puis purge, ni renvoi ni réécriture tardive', () async {
      cash.gate = Completer<void>();
      await c.read(cashControllerProvider.notifier).open(completedRide());
      await pumpEventQueue();
      expect(c.read(cashControllerProvider).phase, CashPhase.ready);
      final Future<void> sending = c.read(cashControllerProvider.notifier).confirm();
      await pumpEventQueue();
      expect(c.read(cashControllerProvider).phase, CashPhase.sending);
      expect(cash.recorded, hasLength(1));

      await c.read(listenerProvider).onSessionExpired();
      cash.gate!.complete();
      await sending;
      await pumpEventQueue();

      expect(cash.recorded, hasLength(1), reason: 'l\'envoi parti n\'est pas relancé');
      expect(c.read(cashControllerProvider).ride, isNull);
      expect(c.read(cashControllerProvider).phase, CashPhase.loading);
      expect(c.read(cashControllerProvider).payment, isNull);
    });

    test('paiement Wave QR : envoi en vol puis purge, ni renvoi ni réécriture tardive', () async {
      waveQr.gate = Completer<void>();
      await c.read(waveQrControllerProvider.notifier).open(completedRide());
      await pumpEventQueue();
      expect(c.read(waveQrControllerProvider).phase, WaveQrPhase.ready);
      final Future<void> sending = c.read(waveQrControllerProvider.notifier).declare();
      await pumpEventQueue();
      expect(c.read(waveQrControllerProvider).phase, WaveQrPhase.sending);
      expect(waveQr.declared, hasLength(1));

      await c.read(listenerProvider).onSessionExpired();
      waveQr.gate!.complete();
      await sending;
      await pumpEventQueue();

      expect(waveQr.declared, hasLength(1), reason: 'l\'envoi parti n\'est pas relancé');
      expect(c.read(waveQrControllerProvider).ride, isNull);
      expect(c.read(waveQrControllerProvider).phase, WaveQrPhase.loading);
      expect(c.read(waveQrControllerProvider).payment, isNull);
    });

    test('course : réponse en vol puis purge, ni renvoi ni réécriture tardive', () async {
      final ride.FakeRideGateway rideGateway = ride.FakeRideGateway()..gate = Completer<void>();
      final ProviderContainer r = serviceContainer(
        FakeShiftGateway(),
        extra: <Override>[
          rideGatewayProvider.overrideWithValue(rideGateway),
          rideClockProvider.overrideWithValue(() => ride.demoNow),
        ],
      );
      await r.read(rideControllerProvider.notifier).open(ride.demoRideId);
      await pumpEventQueue();
      expect(r.read(rideControllerProvider).phase, RidePhase.ready);
      final Future<void> sending = r.read(rideControllerProvider.notifier).arrive();
      await pumpEventQueue();
      expect(r.read(rideControllerProvider).phase, RidePhase.sending);
      expect(rideGateway.performed, hasLength(1));

      await r.read(listenerProvider).onSessionExpired();
      rideGateway.gate!.complete();
      await sending;
      await pumpEventQueue();

      expect(rideGateway.performed, hasLength(1), reason: 'l\'envoi parti n\'est pas relancé');
      final RideState after = r.read(rideControllerProvider);
      expect(after.phase, RidePhase.loading);
      expect(after.rideId, isNull);
      expect(after.ride, isNull);
      expect(after.action, isNull);
    });

    test('la fin de session ne vide pas le récapitulatif, même avec ces contrôleurs remplis', () async {
      await c.read(cashControllerProvider.notifier).open(completedRide());
      await pumpEventQueue();
      await c.read(closedRecapProvider.notifier).begin(ClosedRecap(summary: demoSummary()));

      await endSession(true);

      expect(c.read(cashControllerProvider).ride, isNull);
      expect(c.read(closedRecapProvider)?.summary.cashCollectedXof, 4500);
      await pumpEventQueue();
    });
  });

  test('l’app chauffeur branche cet écouteur à côté du nettoyage de la session web', () {
    final ProviderContainer c = serviceContainer(FakeShiftGateway());

    final List<UserScopeListener> listeners = c.read(chauffeurUserScopeListeners);

    expect(listeners.whereType<ServiceScopeListener>(), hasLength(1));
    expect(listeners.whereType<OutboxUserScopeListener>(), hasLength(1));
    expect(listeners, hasLength(3));
    // La file d'abord : isolée ou purgée avant l'effacement de la vue web et des écrans.
    expect(listeners.first, isA<OutboxUserScopeListener>());
  });

  group('course hélée', () {
    Future<void> reset(ProviderContainer c, bool expired) => expired
        ? c.read(listenerProvider).onSessionExpired()
        : c.read(listenerProvider).onUserChanged();

    for (final bool expired in <bool>[false, true]) {
      final String event = expired ? 'une session expirée' : 'un changement de compte';

      test('$event vide la course hélée en course : repos, aucune course gardée', () async {
        final ProviderContainer c = hailedContainer(FakeHailedGateway(), reader: FakeLocationReader());
        await c.read(hailedControllerProvider.notifier).start();
        expect(c.read(hailedControllerProvider).phase, HailedPhase.active);

        await reset(c, expired);

        expect(c.read(hailedControllerProvider).phase, HailedPhase.idle);
        expect(c.read(hailedControllerProvider).ride, isNull);
        expect(c.read(rideControllerProvider).phase, RidePhase.loading);
        await pumpEventQueue();
      });

      test('$event vide la course hélée en attente : un résultat tardif n\'est pas appliqué', () async {
        final FakeHailedGateway gateway = FakeHailedGateway()
          ..createAnswer = (() => const HailedQueued('k1'));
        final ProviderContainer c = hailedContainer(gateway, reader: FakeLocationReader());
        await c.read(hailedControllerProvider.notifier).start();
        expect(c.read(hailedControllerProvider).phase, HailedPhase.queued);

        await reset(c, expired);
        gateway.emit('k1', HailedDone(hailedRide()));
        await pumpEventQueue();

        expect(c.read(hailedControllerProvider).phase, HailedPhase.idle);
        expect(c.read(hailedControllerProvider).ride, isNull);
      });

      test('$event vide la destination en file d\'une course hélée reprise : un résultat tardif n\'est pas appliqué', () async {
        final FakeHailedGateway gateway = FakeHailedGateway()..pendingDropoff = 'k-avant';
        final ProviderContainer c = hailedContainer(gateway, reader: FakeLocationReader());
        await c.read(rideControllerProvider.notifier).open(demoRideId);
        await c.read(resumedDropoffControllerProvider.notifier).attach(demoRideId);
        expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.queued);

        await reset(c, expired);
        gateway.emit('k-avant', HailedDone(hailedRide(revision: 2, dropoffLabel: 'Gare routière')));
        await pumpEventQueue();

        expect(c.read(resumedDropoffControllerProvider).rideId, isNull);
        expect(c.read(resumedDropoffControllerProvider).step, DropoffStep.none);
        expect(c.read(rideControllerProvider).ride, isNull);
      });
    }
  });

  group('signalement d\'un passager', () {
    for (final bool expired in <bool>[false, true]) {
      final String event = expired ? 'une session expirée' : 'un changement de compte';

      test('$event vide le texte, la clé d\'idempotence et les courses déjà signalées', () async {
        final FakeReportGateway reports = FakeReportGateway()
          ..results.add(const ReportRetry(offline: false, failure: ReportFailure.serverBusy));
        final ProviderContainer c = serviceContainer(
          FakeShiftGateway(),
          extra: <Override>[
            reportGatewayProvider.overrideWithValue(reports),
            reportNetworkPollProvider.overrideWithValue(const Duration(hours: 1)),
          ],
        );
        c.read(reportedRidesProvider.notifier).add('autre-course');
        c.read(reportControllerProvider.notifier)
          ..open(rideId: ride.demoRideId, origin: ReportOrigin.paid, pickupLabel: 'Boucotte')
          ..setText(demoReportText);
        await pumpEventQueue();
        await c.read(reportControllerProvider.notifier).send();
        expect(c.read(reportControllerProvider).textLocked, isTrue);
        final String firstKey = reports.calls.single.key;

        await (expired ? c.read(listenerProvider).onSessionExpired() : c.read(listenerProvider).onUserChanged());

        expect(c.read(reportControllerProvider).rideId, isNull);
        expect(c.read(reportControllerProvider).text, '');
        expect(c.read(reportControllerProvider).textLocked, isFalse);
        expect(c.read(reportedRidesProvider), isEmpty);
        // Le chauffeur suivant, même course et même texte : jamais la clé du précédent.
        c.read(reportControllerProvider.notifier)
          ..open(rideId: ride.demoRideId, origin: ReportOrigin.paid)
          ..setText(demoReportText);
        await pumpEventQueue();
        await c.read(reportControllerProvider.notifier).send();
        expect(reports.calls, hasLength(2));
        expect(reports.calls[1].key, isNot(firstKey));
        await pumpEventQueue();
      });

      test('$event : la réponse du signalement partie avant la fin de session est ignorée', () async {
        final FakeReportGateway reports = FakeReportGateway()..gate = Completer<void>();
        final ProviderContainer c = serviceContainer(
          FakeShiftGateway(),
          extra: <Override>[
            reportGatewayProvider.overrideWithValue(reports),
            reportNetworkPollProvider.overrideWithValue(const Duration(hours: 1)),
          ],
        );
        c.read(reportControllerProvider.notifier)
          ..open(rideId: ride.demoRideId, origin: ReportOrigin.cancelled)
          ..setText(demoReportText);
        await pumpEventQueue();
        final Future<void> sending = c.read(reportControllerProvider.notifier).send();

        await (expired ? c.read(listenerProvider).onSessionExpired() : c.read(listenerProvider).onUserChanged());
        reports.gate!.complete();
        await sending;

        expect(c.read(reportControllerProvider).rideId, isNull);
        expect(c.read(reportControllerProvider).phase, ReportPhase.editing);
        expect(c.read(reportedRidesProvider), isEmpty, reason: 'rien n\'est noté pour le chauffeur suivant');
        await pumpEventQueue();
      });
    }
  });
}

/// File dont la lecture rend, une fois [otherAccount] posé, une liste vide : le compte
/// suivant (ou l'absence de session) ne voit pas les actions du précédent. Les actions
/// gardées dans [items] ne sont pas touchées.
class _SwitchingQueueGateway extends FakeQueueGateway {
  _SwitchingQueueGateway(super.initial);

  bool otherAccount = false;

  @override
  Stream<List<OutboxPendingAction>> watchPending() =>
      otherAccount ? Stream<List<OutboxPendingAction>>.value(<OutboxPendingAction>[]) : super.watchPending();
}
