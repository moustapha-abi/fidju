import 'dart:async';

import 'package:chauffeur/features/auth/auth_providers.dart';
import 'package:chauffeur/features/hailed/hailed_controller.dart';
import 'package:chauffeur/features/hailed/hailed_gateway.dart';
import 'package:chauffeur/features/hailed/hailed_state.dart';
import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_state.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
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
    show FakeHailedGateway, FakeLocationReader, hailedContainer, hailedRide;
import '../offer/offer_fakes.dart' as offer show FakeOfferGateway, FakeTimer, demoNow;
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

  test('l’app chauffeur branche cet écouteur à côté du nettoyage de la session web', () {
    final ProviderContainer c = serviceContainer(FakeShiftGateway());

    final List<UserScopeListener> listeners = c.read(chauffeurUserScopeListeners);

    expect(listeners.whereType<ServiceScopeListener>(), hasLength(1));
    expect(listeners, hasLength(2));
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
    }
  });
}
