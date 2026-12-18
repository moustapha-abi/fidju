import 'dart:async';

import 'package:chauffeur/features/hailed/hailed_controller.dart';
import 'package:chauffeur/features/hailed/hailed_gateway.dart';
import 'package:chauffeur/features/hailed/hailed_models.dart';
import 'package:chauffeur/features/hailed/hailed_state.dart';
import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_state.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/service/close_controller.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/close_screen.dart';
import 'package:chauffeur/features/service/close_state.dart';
import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_state.dart';
import 'package:chauffeur/features/service/shift_gateway.dart' show UnexpectedShiftResponse;
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/features/tracking/tracking_providers.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../auth/auth_fakes.dart';
import '../hailed/hailed_fakes.dart' as hf show FakeHailedGateway, FakeLocationReader;
import '../ride/ride_fakes.dart' show FakeRideGateway;
import 'service_fakes.dart';

// Service dont le cœur dit qu'il est déjà fermé (issue #699, suites de #728) : l'app relit le
// service UNE fois et, sans service ouvert, s'arrête de mesurer et affiche l'accueil « Hors
// service ». Une lecture qui échoue n'affirme rien.
//
// Premier lecteur de la réponse : `ServiceController.recheckOpenShift`, appelé par le refus
// `NO_OPEN_SHIFT` de la course hélée, par le suivi (points rejetés hors de la période du service) ;
// la fermeture refusée (`409 NO_OPEN_SHIFT`) et la relecture de la course en cours au retour au
// premier plan ou du réseau mènent au même résultat.

/// Faux accès au cœur qui rend, à partir de l'appel suivant, les réponses données dans l'ordre.
class _ScriptedShiftGateway extends FakeShiftGateway {
  _ScriptedShiftGateway({super.context});

  /// Réponses de [loadContext] à partir de l'appel suivant, dans l'ordre ; vide : réponse ordinaire.
  final List<Completer<ServiceContext>> scripted = <Completer<ServiceContext>>[];

  @override
  Future<ServiceContext> loadContext() {
    if (scripted.isEmpty) return super.loadContext();
    loadCount++;
    return scripted.removeAt(0).future;
  }
}

void main() {
  setUpAll(DakarTime.ensureInitialized);

  const NetworkUnavailable offline = NetworkUnavailable(NetworkFailure.unreachable);
  final AppLocalizations fr = frTexts();

  const ServiceContext closedContext = ServiceContext(
    tablet: TabletInfo(vehicle: demoVehicle, lastOdometerKm: demoLastKm),
  );

  /// Ce que le suivi lit de l'app : session ouverte, courses fictives.
  List<Override> trackingOverrides({hf.FakeHailedGateway? hailed}) => <Override>[
    sessionControllerProvider.overrideWith(() => FakeSessionController(signedInState())),
    rideGatewayProvider.overrideWithValue(FakeRideGateway()),
    hailedGatewayProvider.overrideWithValue(hailed ?? hf.FakeHailedGateway()),
    hailedLocationReaderProvider.overrideWithValue(hf.FakeLocationReader()),
    hailedClockProvider.overrideWithValue(() => demoNow),
  ];

  ServiceController controllerOf(ProviderContainer c) => c.read(serviceControllerProvider.notifier);
  ServiceState stateOf(ProviderContainer c) => c.read(serviceControllerProvider);
  CloseState closeOf(ProviderContainer c) => c.read(closeControllerProvider);
  String? measuredShift(ProviderContainer c) => c.read(trackingInputsProvider).shiftId;

  Future<ProviderContainer> started(
    FakeShiftGateway gateway, {
    FakeCloseGateway? close,
    hf.FakeHailedGateway? hailed,
  }) async {
    final ProviderContainer c = serviceContainer(
      gateway,
      close: close,
      extra: trackingOverrides(hailed: hailed),
    );
    await c.read(sessionControllerProvider.future);
    c.read(serviceControllerProvider);
    await pumpEventQueue();
    return c;
  }

  FakeShiftGateway openGateway() => FakeShiftGateway(context: ServiceContext(openShift: demoShift()));

  group('relecture après un refus : ServiceController.recheckOpenShift', () {
    test('service clos ailleurs : accueil « Hors service », plus aucun service mesuré, une seule lecture', () async {
      final FakeShiftGateway gateway = openGateway();
      final ProviderContainer c = await started(gateway);
      expect(stateOf(c).phase, ServicePhase.available);
      expect(measuredShift(c), demoShift().id);
      expect(gateway.loadCount, 1);

      gateway.context = closedContext;
      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).contextUnavailable, isFalse);
      expect(stateOf(c).shift, isNull);
      expect(stateOf(c).context.tablet.vehicle, demoVehicle, reason: 'véhicule et relevé relus avec le service');
      expect(measuredShift(c), isNull, reason: 'aucune position hors service (ADR 0065)');
      expect(gateway.loadCount, 2, reason: 'une relecture, pas de boucle');
    });

    test('service toujours ouvert : rien ne change', () async {
      final FakeShiftGateway gateway = openGateway();
      final ProviderContainer c = await started(gateway);

      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.available);
      expect(stateOf(c).shift?.id, demoShift().id);
      expect(measuredShift(c), demoShift().id);
      expect(gateway.loadCount, 2);
    });

    for (final (String label, Object error) in <(String, Object)>[
      ('réseau coupé', offline),
      ('panne du cœur (503)', const ApiProblem(status: 503)),
      ('réponse illisible', const UnexpectedShiftResponse()),
    ]) {
      test('lecture qui échoue ($label) : rien n\'est affirmé, une seule tentative', () async {
        final FakeShiftGateway gateway = openGateway();
        final ProviderContainer c = await started(gateway);

        gateway.loadError = error;
        await controllerOf(c).recheckOpenShift();
        await pumpEventQueue();

        expect(stateOf(c).phase, ServicePhase.available);
        expect(stateOf(c).shift?.id, demoShift().id);
        expect(stateOf(c).contextUnavailable, isFalse);
        expect(measuredShift(c), demoShift().id);
        expect(gateway.loadCount, 2, reason: 'ni nouvelle tentative ni boucle');
      });
    }

    test('deux refus pendant la même relecture : une seule lecture', () async {
      final FakeShiftGateway gateway = openGateway();
      final ProviderContainer c = await started(gateway);
      gateway.context = closedContext;
      gateway.loadGate = Completer<void>();

      final Future<void> first = controllerOf(c).recheckOpenShift();
      await pumpEventQueue();
      final Future<void> second = controllerOf(c).recheckOpenShift();
      await pumpEventQueue();
      expect(gateway.loadCount, 2);

      gateway.loadGate!.complete();
      await first;
      await second;
      await pumpEventQueue();

      expect(gateway.loadCount, 2);
      expect(stateOf(c).phase, ServicePhase.offDuty);
    });

    test('un autre service que celui de l\'écran, ou un autre écran que « Disponible » : aucune lecture', () async {
      final FakeShiftGateway gateway = openGateway();
      final ProviderContainer c = await started(gateway);

      await controllerOf(c).recheckOpenShift(shiftId: 'autre-service');
      expect(gateway.loadCount, 1);

      gateway.context = closedContext;
      await controllerOf(c).reload();
      expect(stateOf(c).phase, ServicePhase.offDuty);
      final int reads = gateway.loadCount;
      await controllerOf(c).recheckOpenShift();
      expect(gateway.loadCount, reads, reason: 'hors service, rien à relire');
    });

    test('réponse tardive après une fin de session : jamais appliquée au chauffeur suivant', () async {
      final _ScriptedShiftGateway gateway = _ScriptedShiftGateway(context: ServiceContext(openShift: demoShift()));
      final ProviderContainer c = await started(gateway);
      final Completer<ServiceContext> late = Completer<ServiceContext>();
      gateway.scripted.add(late);

      final Future<void> rechecking = controllerOf(c).recheckOpenShift();
      await pumpEventQueue();
      expect(gateway.loadCount, 2);

      // Fin de session, autre chauffeur : le service est relu pour lui, il est ouvert.
      c.invalidate(serviceControllerProvider);
      c.read(serviceControllerProvider);
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.available);

      late.complete(closedContext);
      await rechecking;
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.available, reason: 'la réponse du chauffeur précédent est écartée');
      expect(stateOf(c).shift?.id, demoShift().id);
      expect(measuredShift(c), demoShift().id);
    });

    test('la file des actions n\'est ni lue ni modifiée', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeCloseGateway close = FakeCloseGateway();
      final ProviderContainer c = await started(gateway, close: close);
      final int keyReads = close.lastKmReads;

      gateway.context = closedContext;
      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();

      expect(close.closedShiftIds, isEmpty);
      expect(close.lastKmReads, keyReads);
      expect(close.pendingKey, isNull);
    });
  });

  group('« Fermer mon service » refusé par 409 NO_OPEN_SHIFT', () {
    Future<void> closeWith(ProviderContainer c, String digits) async {
      final CloseController close = c.read(closeControllerProvider.notifier);
      close.start(demoShift());
      for (final String digit in digits.split('')) {
        close.typeDigit(digit);
      }
      await pumpEventQueue();
      await close.validateOdometer();
      await pumpEventQueue();
    }

    test('le service est relu : l\'accueil « Hors service » s\'affiche, jamais un refus de fermeture', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeCloseGateway close = FakeCloseGateway()
        ..answer = ((int km) => const CloseRefused(CloseFailure.shiftAlreadyClosed));
      final ProviderContainer c = await started(gateway, close: close);
      final List<ClosePhase> phases = <ClosePhase>[];
      c.listen<CloseState>(closeControllerProvider, (CloseState? _, CloseState next) => phases.add(next.phase));
      gateway.context = closedContext;

      await closeWith(c, '12538');

      expect(close.closedShiftIds, hasLength(1), reason: 'la demande est partie une fois');
      expect(phases, isNot(contains(ClosePhase.refused)));
      expect(closeOf(c).phase, ClosePhase.idle);
      expect(closeOf(c).failure, isNull);
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).contextUnavailable, isFalse);
      expect(stateOf(c).shift, isNull);
      expect(measuredShift(c), isNull);
      expect(gateway.loadCount, 2, reason: 'une seule relecture');
    });

    test('lecture impossible : l\'état reste incertain, rien n\'est affirmé, une seule tentative', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeCloseGateway close = FakeCloseGateway()
        ..answer = ((int km) => const CloseRefused(CloseFailure.shiftAlreadyClosed));
      final ProviderContainer c = await started(gateway, close: close);
      gateway.loadError = offline;

      await closeWith(c, '12538');

      expect(closeOf(c).phase, ClosePhase.uncertain);
      expect(closeOf(c).failure, isNull);
      expect(closeFailureText(fr, closeOf(c)), fr.closeUncertainText);
      expect(stateOf(c).phase, ServicePhase.available, reason: 'rien n\'est dit sur le service');
      expect(measuredShift(c), demoShift().id);
      expect(gateway.loadCount, 2);
    });

    test('lecture qui rend encore un service ouvert : incertain, rien n\'est affirmé', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeCloseGateway close = FakeCloseGateway()
        ..answer = ((int km) => const CloseRefused(CloseFailure.shiftAlreadyClosed));
      final ProviderContainer c = await started(gateway, close: close);

      await closeWith(c, '12538');

      expect(closeOf(c).phase, ClosePhase.uncertain);
      expect(stateOf(c).phase, ServicePhase.available);
      expect(gateway.loadCount, 2);
    });

    test('fermeture mise en file, refusée au renvoi : même résultat, la file n\'est pas touchée', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeCloseGateway close = FakeCloseGateway()..answer = ((int km) => const CloseQueued('k-ferm'));
      final ProviderContainer c = await started(gateway, close: close);
      await closeWith(c, '12538');
      expect(closeOf(c).phase, ClosePhase.queued);

      gateway.context = closedContext;
      close.emit('k-ferm', const CloseRefused(CloseFailure.shiftAlreadyClosed));
      await pumpEventQueue();

      expect(closeOf(c).phase, ClosePhase.idle);
      expect(closeOf(c).queuedAside, isFalse);
      expect(closeOf(c).failure, isNull);
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(measuredShift(c), isNull);
      expect(close.closedShiftIds, hasLength(1), reason: 'aucun renvoi, aucune autre fermeture');
    });

    test('fermeture reprise hors réseau (service non lu) : l\'accueil relit le service lui-même', () async {
      final FakeCloseGateway close = FakeCloseGateway()
        ..pendingShiftId = demoShift().id
        ..pendingKey = 'k-avant';
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway, close: close);
      expect(closeOf(c).phase, ClosePhase.queued);
      expect(stateOf(c).contextUnavailable, isTrue);

      gateway
        ..loadError = null
        ..context = closedContext;
      close.pendingShiftId = null;
      close.emit('k-avant', const CloseRefused(CloseFailure.shiftAlreadyClosed));
      await pumpEventQueue();

      expect(closeOf(c).phase, ClosePhase.idle);
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).contextUnavailable, isFalse);
      expect(stateOf(c).shift, isNull);
    });

    test('le texte du refus n\'est jamais celui d\'un échec de fermeture', () {
      final CloseState state = CloseState(shift: demoShift()).copyWith(failure: CloseFailure.shiftAlreadyClosed);
      expect(closeFailureText(fr, state), fr.closeUncertainText);
      expect(closeFailureText(fr, state), isNot(fr.closeFailureRefused));
    });
  });

  group('course hélée refusée par 409 NO_OPEN_SHIFT', () {
    test('le service est relu ; sans service ouvert, l\'accueil attend derrière le refus', () async {
      final FakeShiftGateway gateway = openGateway();
      final hf.FakeHailedGateway hailed = hf.FakeHailedGateway()
        ..createAnswer = (() => const HailedRefused(HailedFailure.noOpenShift, traceId: 'T-409'));
      final ProviderContainer c = await started(gateway, hailed: hailed);
      gateway.context = closedContext;

      await c.read(hailedControllerProvider.notifier).start();
      await pumpEventQueue();

      final HailedState hailedState = c.read(hailedControllerProvider);
      expect(hailedState.phase, HailedPhase.refused);
      expect(hailedState.failure, HailedFailure.noOpenShift);
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).shift, isNull);
      expect(measuredShift(c), isNull);
      expect(gateway.loadCount, 2);
    });

    test('service encore ouvert à la relecture : rien ne change sur l\'accueil', () async {
      final FakeShiftGateway gateway = openGateway();
      final hf.FakeHailedGateway hailed = hf.FakeHailedGateway()
        ..createAnswer = (() => const HailedRefused(HailedFailure.noOpenShift));
      final ProviderContainer c = await started(gateway, hailed: hailed);

      await c.read(hailedControllerProvider.notifier).start();
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.available);
      expect(gateway.loadCount, 2);
    });

    test('un autre refus (course déjà en cours) ne relit rien', () async {
      final FakeShiftGateway gateway = openGateway();
      final hf.FakeHailedGateway hailed = hf.FakeHailedGateway()
        ..createAnswer = (() => const HailedRefused(HailedFailure.rideInProgress));
      final ProviderContainer c = await started(gateway, hailed: hailed);

      await c.read(hailedControllerProvider.notifier).start();
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.available);
      expect(gateway.loadCount, 1);
    });
  });

  group('relecture déjà faite au retour au premier plan ou du réseau (OfferController.catchUp)', () {
    test('sans service ouvert : même résultat, accueil « Hors service », plus aucun service mesuré', () async {
      final FakeShiftGateway gateway = openGateway();
      final ProviderContainer c = await started(gateway);
      c.read(offerControllerProvider);
      await pumpEventQueue();
      expect(c.read(offerControllerProvider).phase, OfferPhase.none);
      expect(stateOf(c).phase, ServicePhase.available);

      gateway.context = closedContext;
      await c.read(offerControllerProvider.notifier).catchUp();
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).shift, isNull);
      expect(measuredShift(c), isNull);
    });

    test('service ouvert, ou lecture qui échoue : rien ne change', () async {
      final FakeShiftGateway gateway = openGateway();
      final ProviderContainer c = await started(gateway);
      c.read(offerControllerProvider);
      await pumpEventQueue();

      await c.read(offerControllerProvider.notifier).catchUp();
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.available);

      gateway.loadError = offline;
      await c.read(offerControllerProvider.notifier).catchUp();
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.available);
      expect(stateOf(c).shift?.id, demoShift().id);
      expect(measuredShift(c), demoShift().id);
    });
  });

  group('écran', () {
    testWidgets('fermeture refusée par NO_OPEN_SHIFT : accueil « Hors service », aucun texte d\'échec', (
      tester,
    ) async {
      final FakeShiftGateway gateway = openGateway();
      final FakeCloseGateway close = FakeCloseGateway()
        ..answer = ((int km) => const CloseRefused(CloseFailure.shiftAlreadyClosed));
      await pumpService(tester, gateway, close: close);
      gateway.context = closedContext;

      await tester.tap(find.widgetWithText(ServiceButton, fr.serviceCloseShift));
      await tester.pumpAndSettle();
      await typeKm(tester, '12538');
      await tester.tap(find.widgetWithText(ServiceButton, fr.serviceOdometerValidate));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceOffDutyTitle), findsWidgets);
      expect(find.text(fr.serviceOffDutyPosition), findsWidgets);
      expect(find.text(fr.closeRefusedTitle), findsNothing);
      expect(find.text(fr.closeRefusedStaysOpen), findsNothing);
      expect(find.text(fr.closeUncertainText), findsNothing);
    });
  });
}
