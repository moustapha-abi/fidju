import 'dart:async';

import 'package:chauffeur/features/hailed/hailed_gateway.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/service/close_controller.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/close_state.dart';
import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_state.dart';
import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/tracking/tracking_providers.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../auth/auth_fakes.dart';
import '../hailed/hailed_fakes.dart' show FakeHailedGateway;
import '../ride/ride_fakes.dart' show FakeRideGateway;
import 'service_fakes.dart';

/// Service clos ailleurs (issue #699) : après une fermeture refusée, puis un service clos par le
/// gestionnaire, l'accueil apprend la clôture. Le suivi des positions lit le service de
/// `ServiceController` : s'il garde le service clos, il continue de mesurer alors que l'accueil
/// dit « Hors service, le téléphone n'envoie pas sa position » (ADR 0065, décision 1).
void main() {
  setUpAll(DakarTime.ensureInitialized);

  const NetworkUnavailable offline = NetworkUnavailable(NetworkFailure.unreachable);
  final AppLocalizations fr = frTexts();

  /// Ce que le suivi lit de l'app : session ouverte, courses fictives.
  List<Override> trackingOverrides() => <Override>[
    sessionControllerProvider.overrideWith(() => FakeSessionController(signedInState())),
    rideGatewayProvider.overrideWithValue(FakeRideGateway()),
    hailedGatewayProvider.overrideWithValue(FakeHailedGateway()),
  ];

  ServiceController controllerOf(ProviderContainer c) => c.read(serviceControllerProvider.notifier);
  ServiceState stateOf(ProviderContainer c) => c.read(serviceControllerProvider);
  String? measuredShift(ProviderContainer c) => c.read(trackingInputsProvider).shiftId;

  const ServiceContext closedContext = ServiceContext(
    tablet: TabletInfo(vehicle: demoVehicle, lastOdometerKm: demoLastKm),
  );

  Future<ProviderContainer> started(FakeShiftGateway gateway, {FakeCloseGateway? close}) async {
    final ProviderContainer c = serviceContainer(gateway, close: close, extra: trackingOverrides());
    await c.read(sessionControllerProvider.future);
    c.read(serviceControllerProvider);
    await pumpEventQueue();
    return c;
  }

  group('relecture qui trouve le service clos', () {
    test('« Actualiser » depuis « Disponible » : accueil « Hors service », plus aucun service mesuré', () async {
      final FakeShiftGateway gateway = FakeShiftGateway(context: ServiceContext(openShift: demoShift()));
      final ProviderContainer c = await started(gateway);
      expect(stateOf(c).phase, ServicePhase.available);
      expect(measuredShift(c), demoShift().id);

      gateway.context = closedContext;
      await controllerOf(c).reload();

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).contextUnavailable, isFalse);
      expect(stateOf(c).shift, isNull);
      expect(measuredShift(c), isNull, reason: 'aucune position hors service (ADR 0065)');
    });

    test('relecture qui échoue faute de réseau : le service lu reste, rien n\'est affirmé', () async {
      final FakeShiftGateway gateway = FakeShiftGateway(context: ServiceContext(openShift: demoShift()));
      final ProviderContainer c = await started(gateway);

      gateway.loadError = offline;
      await controllerOf(c).reload();

      // Sans lecture, le service n'est pas dit clos : l'accueil ne parle pas de position.
      expect(stateOf(c).contextUnavailable, isTrue);
      expect(measuredShift(c), demoShift().id);
    });

    test('service toujours ouvert : relu, mesuré', () async {
      final FakeShiftGateway gateway = FakeShiftGateway(context: ServiceContext(openShift: demoShift()));
      final ProviderContainer c = await started(gateway);

      await controllerOf(c).reload();

      expect(stateOf(c).phase, ServicePhase.available);
      expect(measuredShift(c), demoShift().id);
    });
  });

  group('fermeture refusée au renvoi, puis service clos par le gestionnaire', () {
    test('« Retour » relit le service : l\'accueil dit vrai, le suivi s\'arrête', () async {
      // Redémarrage hors réseau : une fermeture attend dans la file, le service n'est pas lu.
      final FakeCloseGateway close = FakeCloseGateway()
        ..pendingShiftId = demoShift().id
        ..pendingKey = 'k-avant';
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway, close: close);
      expect(c.read(closeControllerProvider).phase, ClosePhase.queued);
      expect(measuredShift(c), isNull);

      // Le réseau revient : le service est relu, il est ouvert.
      gateway
        ..loadError = null
        ..context = ServiceContext(openShift: demoShift());
      await controllerOf(c).reload();
      expect(stateOf(c).phase, ServicePhase.available);
      expect(measuredShift(c), demoShift().id);

      // La fermeture en file est renvoyée et refusée (course Wave en attente).
      close
        ..pendingShiftId = null
        ..emit('k-avant', const CloseRefused(CloseFailure.wavePaymentPending));
      await pumpEventQueue();
      expect(c.read(closeControllerProvider).phase, ClosePhase.refused);
      expect(measuredShift(c), demoShift().id, reason: 'le service est encore ouvert pour le cœur');

      // Le gestionnaire clôt le service ; le chauffeur quitte le refus, l'accueil le relit.
      gateway.context = closedContext;
      c.read(closeControllerProvider.notifier).cancel();
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).contextUnavailable, isFalse);
      expect(stateOf(c).shift, isNull);
      expect(measuredShift(c), isNull, reason: 'le texte « n\'envoie pas sa position » est vrai');
    });
  });

  group('service clos pendant une ouverture en attente', () {
    test('ouverture restée en file puis relue sans service : « non envoyée », plus aucun service mesuré', () async {
      final FakeShiftGateway gateway = FakeShiftGateway(context: ServiceContext(openShift: demoShift()));
      final ProviderContainer c = await started(gateway);
      expect(measuredShift(c), demoShift().id);

      // Le service est clos ; une ouverture est restée en file puis a quitté la file sans résultat.
      gateway
        ..context = closedContext
        ..pendingKey = 'cle-ouverture';
      await controllerOf(c).reload();
      expect(stateOf(c).phase, ServicePhase.queued);
      expect(stateOf(c).shift, isNull);
      expect(measuredShift(c), isNull, reason: 'une ouverture seulement enregistrée n\'est pas un service ouvert');

      gateway.pendingKey = null;
      await controllerOf(c).reload();

      expect(stateOf(c).phase, ServicePhase.expired);
      expect(stateOf(c).shift, isNull);
      expect(measuredShift(c), isNull);
    });
  });

  group('toute lecture réussie sans service ouvert efface le service lu (S1 clos pendant une coupure)', () {
    /// S1 est lu, puis une relecture échoue faute de réseau : S1 reste lu (et mesuré), le téléphone
    /// est sans service lu. Le gestionnaire clôt ensuite S1.
    Future<(ProviderContainer, FakeShiftGateway)> s1ThenCut() async {
      final FakeShiftGateway gateway = FakeShiftGateway(context: ServiceContext(openShift: demoShift()));
      final ProviderContainer c = await started(gateway);
      gateway.loadError = offline;
      await controllerOf(c).reload();
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).contextUnavailable, isTrue);
      expect(measuredShift(c), demoShift().id, reason: 'sans lecture, S1 reste le service connu');
      return (c, gateway);
    }

    void touchAll(ServiceController controller) {
      for (final ChecklistPoint point in ChecklistPoint.values) {
        controller.togglePoint(point);
      }
    }

    test('_reloadQueued : ouverture encore en file, le cœur répond « aucun service »', () async {
      final (ProviderContainer c, FakeShiftGateway gateway) = await s1ThenCut();
      gateway.answer = (int km) => const ShiftQueued('k');
      controllerOf(c).startOpening();
      touchAll(controllerOf(c));
      controllerOf(c).confirmChecklist();
      await pumpEventQueue();
      for (final String d in '12486'.split('')) {
        controllerOf(c).typeDigit(d);
      }
      await controllerOf(c).validateOdometer();
      expect(stateOf(c).phase, ServicePhase.queued);

      gateway
        ..loadError = null
        ..context = closedContext;
      await controllerOf(c).reload();

      expect(stateOf(c).phase, ServicePhase.queued, reason: 'l\'ouverture attend toujours');
      expect(stateOf(c).shift, isNull);
      expect(measuredShift(c), isNull);
    });

    test('_refreshReading : le chauffeur quitte le kilométrage avant la fin de la lecture', () async {
      final (ProviderContainer c, FakeShiftGateway gateway) = await s1ThenCut();
      controllerOf(c).startOpening();
      touchAll(controllerOf(c));
      final Completer<void> release = Completer<void>();
      gateway
        ..loadError = null
        ..context = closedContext
        ..loadGate = release;
      controllerOf(c).confirmChecklist();
      await pumpEventQueue();
      controllerOf(c).cancelOpening();
      expect(stateOf(c).phase, ServicePhase.offDuty);

      release.complete();
      await pumpEventQueue();

      expect(stateOf(c).shift, isNull);
      expect(measuredShift(c), isNull);
      expect(stateOf(c).contextUnavailable, isFalse, reason: 'la lecture a réussi');
    });

    test('_settleLeftQueue : première lecture « aucun service », seconde en échec', () async {
      final FakeShiftGateway gateway = FakeShiftGateway(context: ServiceContext(openShift: demoShift()));
      final ProviderContainer c = await started(gateway);
      expect(measuredShift(c), demoShift().id);

      // Une ouverture attendait en file ; elle en sort pendant la première lecture, sans résultat.
      gateway
        ..context = closedContext
        ..pendingKey = 'k'
        ..onLoad = (int call) async {
          if (call == 2) gateway.pendingKey = null;
          if (call == 3) gateway.loadError = offline;
        };
      await controllerOf(c).reload();

      expect(stateOf(c).phase, ServicePhase.queued, reason: 'rien n\'est tranché sans seconde lecture');
      expect(stateOf(c).shift, isNull);
      expect(measuredShift(c), isNull);
    });

    test('_keepContext : ouverture refusée pendant le chargement, S1 clos', () async {
      final FakeShiftGateway gateway = FakeShiftGateway(context: ServiceContext(openShift: demoShift()));
      final ProviderContainer c = await started(gateway);
      gateway
        ..context = closedContext
        ..pendingKey = 'k'
        ..onLoad = (int call) async {
          if (call != 2) return;
          gateway.emit('k', const ShiftRefused(ServiceFailure.vehicleInShift));
          await Future<void>.delayed(Duration.zero);
        };

      await controllerOf(c).reload();

      expect(stateOf(c).phase, ServicePhase.refused);
      expect(stateOf(c).contextUnavailable, isFalse);
      expect(stateOf(c).shift, isNull);
      expect(measuredShift(c), isNull);
    });

    test('_keepContext : ouverture ACCEPTÉE pendant la lecture, le nouveau service est gardé et mesuré', () async {
      final FakeShiftGateway gateway = FakeShiftGateway(context: closedContext)..pendingKey = 'k';
      gateway.onLoad = (int call) async {
        if (call != 1) return;
        gateway.emit('k', ShiftOpened(demoShift()));
        await Future<void>.delayed(Duration.zero);
      };
      final ProviderContainer c = await started(gateway);

      expect(stateOf(c).phase, ServicePhase.available);
      expect(stateOf(c).shift?.id, demoShift().id);
      expect(measuredShift(c), demoShift().id, reason: 'la lecture, plus ancienne que l\'ouverture, ne l\'efface pas');
    });
  });

  group('accueil', () {
    testWidgets('service clos relu : « Hors service » dit vrai, aucun service n\'est mesuré', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway(context: ServiceContext(openShift: demoShift()));
      final ProviderContainer c = await pumpService(tester, gateway, extra: trackingOverrides());
      c.read(sessionControllerProvider);
      await tester.pump();
      expect(find.text(fr.serviceCloseShift), findsOneWidget);
      expect(find.text(fr.serviceOffDutyPosition), findsNothing);
      expect(measuredShift(c), demoShift().id);

      gateway.context = closedContext;
      unawaited(controllerOf(c).reload());
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceOffDutyTitle), findsOneWidget);
      expect(find.text(fr.serviceOffDutyPosition), findsOneWidget);
      expect(measuredShift(c), isNull);
    });
  });
}
