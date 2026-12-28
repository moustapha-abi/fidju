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
import 'package:chauffeur/features/service/closed_recap.dart';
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
import '../queue/queue_fakes.dart' show FakeQueueGateway, cashAction;
import '../hailed/hailed_fakes.dart' as hf show FakeHailedGateway, FakeLocationReader;
import '../offer/offer_fakes.dart' show FakeOfferGateway, FakeTimer;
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
    FakeSignOut? signOut,
    FakeQueueGateway? queue,
    FakeOfferGateway? offers,
  }) async {
    final ProviderContainer c = serviceContainer(
      gateway,
      close: close,
      signOut: signOut,
      queue: queue,
      offers: offers,
      extra: <Override>[
        ...trackingOverrides(hailed: hailed),
        offerClockProvider.overrideWithValue(() => demoNow),
        offerTimerFactoryProvider.overrideWithValue((Duration period, void Function(Timer) cb) => FakeTimer()),
      ],
    );
    await c.read(sessionControllerProvider.future);
    c.read(serviceControllerProvider);
    await pumpEventQueue();
    return c;
  }

  /// Autre service ouvert du même chauffeur (autre identifiant).
  Shift otherShift() => Shift(
    id: '99999999-2222-4333-8444-555555555555',
    startedAt: demoNow,
    vehicle: demoVehicle,
    startOdometerKm: 12486,
  );

  FakeShiftGateway openGateway() => FakeShiftGateway(context: ServiceContext(openShift: demoShift()));

  group('relecture après un refus : ServiceController.recheckOpenShift', () {
    test('service clos ailleurs : accueil « Hors service », plus aucun service mesuré, une seule lecture', () async {
      final FakeShiftGateway gateway = openGateway();
      // Le cœur rend aussi le récapitulatif du service fermé (absent, il serait illisible).
      final FakeCloseGateway close = FakeCloseGateway()..summary = demoSummary();
      final ProviderContainer c = await started(gateway, close: close);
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

    test('lecture lente qui arrive quand un autre service est affiché : jamais appliquée', () async {
      final _ScriptedShiftGateway gateway = _ScriptedShiftGateway(context: ServiceContext(openShift: demoShift()));
      final ProviderContainer c = await started(gateway);
      final Completer<ServiceContext> slow = Completer<ServiceContext>();
      gateway.scripted.add(slow);

      final Future<void> rechecking = controllerOf(c).recheckOpenShift();
      await pumpEventQueue();
      gateway.context = ServiceContext(openShift: otherShift());
      await controllerOf(c).reload();
      await pumpEventQueue();
      expect(stateOf(c).shift?.id, otherShift().id);

      slow.complete(closedContext);
      await rechecking;
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.available);
      expect(stateOf(c).shift?.id, otherShift().id);
      expect(measuredShift(c), otherShift().id);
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

    FakeCloseGateway refusing() => FakeCloseGateway()
      ..answer = ((int km) => const CloseRefused(CloseFailure.shiftAlreadyClosed))
      ..summary = demoSummary();

    test('récapitulatif fermé : chemin d\'un succès (récapitulatif, fin de session), jamais un refus', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeCloseGateway close = refusing();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(gateway, close: close, signOut: signOut);
      final List<ClosePhase> phases = <ClosePhase>[];
      c.listen<CloseState>(closeControllerProvider, (CloseState? _, CloseState next) => phases.add(next.phase));

      await closeWith(c, '12538');

      expect(close.closedShiftIds, hasLength(1));
      expect(close.summaryReads, 1);
      expect(phases, isNot(contains(ClosePhase.refused)));
      expect(closeOf(c).phase, ClosePhase.closed);
      expect(closeOf(c).failure, isNull);
      expect(c.read(closedRecapProvider)?.summary.shiftId, demoShift().id);
      expect(signOut.calls, 1);
      expect(measuredShift(c), isNull, reason: 'plus aucune position après la fermeture');
    });

    test('lecture du récapitulatif impossible : incertain, rien n\'est affirmé, pas de fin de session', () async {
      final FakeCloseGateway close = refusing()..summaryError = offline;
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(openGateway(), close: close, signOut: signOut);

      await closeWith(c, '12538');

      expect(closeOf(c).phase, ClosePhase.uncertain);
      expect(closeOf(c).failure, isNull);
      expect(closeFailureText(fr, closeOf(c)), fr.closeUncertainText);
      expect(stateOf(c).phase, ServicePhase.available, reason: 'rien n\'est dit sur le service');
      expect(measuredShift(c), demoShift().id);
      expect(close.summaryReads, 1, reason: 'une seule lecture');
      expect(signOut.calls, 0);
    });

    test('récapitulatif qui dit le service encore ouvert : incertain, pas de fin de session', () async {
      final FakeCloseGateway close = refusing()..summary = demoOpenSummary();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(openGateway(), close: close, signOut: signOut);

      await closeWith(c, '12538');

      expect(closeOf(c).phase, ClosePhase.uncertain);
      expect(signOut.calls, 0);
    });

    test('fermeture mise en file, refusée au renvoi : même résultat', () async {
      final FakeCloseGateway close = refusing()..answer = ((int km) => const CloseQueued('k-ferm'));
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(openGateway(), close: close, signOut: signOut);
      await closeWith(c, '12538');
      expect(closeOf(c).phase, ClosePhase.queued);

      close.emit('k-ferm', const CloseRefused(CloseFailure.shiftAlreadyClosed));
      await pumpEventQueue();

      expect(closeOf(c).phase, ClosePhase.closed);
      expect(signOut.calls, 1);
      expect(close.closedShiftIds, hasLength(1), reason: 'aucun renvoi, aucune autre fermeture');
    });

    test('un encaissement en espèces attend dans la file : session non terminée, rien de perdu', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeQueueGateway queue = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(gateway, close: refusing(), signOut: signOut, queue: queue);
      gateway.context = closedContext;

      await closeWith(c, '12538');

      expect(signOut.calls, 0, reason: 'la fin de session supprimerait l\'encaissement en file');
      expect(c.read(closedRecapProvider), isNull);
      expect(closeOf(c).phase, ClosePhase.idle);
      expect(stateOf(c).phase, ServicePhase.offDuty, reason: 'l\'accueil dit « Hors service »');
      expect(queue.items, hasLength(1));
      expect(queue.retries, 0);
    });

    test('fermeture reprise hors réseau (service non lu) : même chemin', () async {
      final FakeCloseGateway close = FakeCloseGateway()
        ..pendingShiftId = demoShift().id
        ..pendingKey = 'k-avant'
        ..summary = demoSummary();
      final FakeSignOut signOut = FakeSignOut();
      final FakeShiftGateway gateway = FakeShiftGateway()..loadError = offline;
      final ProviderContainer c = await started(gateway, close: close, signOut: signOut);
      expect(closeOf(c).phase, ClosePhase.queued);

      close.pendingShiftId = null;
      close.emit('k-avant', const CloseRefused(CloseFailure.shiftAlreadyClosed));
      await pumpEventQueue();

      expect(closeOf(c).phase, ClosePhase.closed);
      expect(signOut.calls, 1);
    });

    test('le texte du refus n\'est jamais celui d\'un échec de fermeture', () {
      final CloseState state = CloseState(shift: demoShift()).copyWith(failure: CloseFailure.shiftAlreadyClosed);
      expect(closeFailureText(fr, state), fr.closeUncertainText);
      expect(closeFailureText(fr, state), isNot(fr.closeFailureRefused));
    });
  });

  group('« Disponible » apprend que le service est fermé : récapitulatif et fin de session', () {
    test('récapitulatif fermé, rien ne gêne : mesure arrêtée tout de suite, puis fin de session', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeCloseGateway close = FakeCloseGateway()..summary = demoSummary();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(gateway, close: close, signOut: signOut);
      gateway.context = closedContext;

      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(measuredShift(c), isNull);
      expect(closeOf(c).phase, ClosePhase.closed);
      expect(c.read(closedRecapProvider)?.summary.shiftId, demoShift().id);
      expect(signOut.calls, 1);
      expect(close.summaryReads, 1);
    });

    test('récapitulatif illisible : l\'accueil « Hors service » reste, rien d\'autre n\'est affirmé', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeCloseGateway close = FakeCloseGateway()..summaryError = offline;
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(gateway, close: close, signOut: signOut);
      gateway.context = closedContext;

      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(measuredShift(c), isNull);
      expect(closeOf(c).phase, ClosePhase.idle);
      expect(signOut.calls, 0);
    });

    test('un encaissement en espèces attend dans la file : pas de fin de session', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeQueueGateway queue = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
      final FakeCloseGateway close = FakeCloseGateway()..summary = demoSummary();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(gateway, close: close, signOut: signOut, queue: queue);
      gateway.context = closedContext;

      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(signOut.calls, 0);
      expect(c.read(closedRecapProvider), isNull);
      expect(queue.items, hasLength(1));
    });

    test('une fermeture en cours n\'est pas doublée', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeCloseGateway close = FakeCloseGateway()..summary = demoSummary();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(gateway, close: close, signOut: signOut);
      c.read(closeControllerProvider.notifier).start(demoShift());
      gateway.context = closedContext;

      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();

      expect(close.summaryReads, 0);
      expect(signOut.calls, 0);
      expect(closeOf(c).phase, ClosePhase.odometer);
    });
  });

  group('course hélée refusée par 409 NO_OPEN_SHIFT', () {
    test('refus à l\'écran : mesure arrêtée, session gardée ; « Retour » solde le service (ADR 0010)', () async {
      final FakeShiftGateway gateway = openGateway();
      final hf.FakeHailedGateway hailed = hf.FakeHailedGateway()
        ..createAnswer = (() => const HailedRefused(HailedFailure.noOpenShift, traceId: 'T-409'));
      final FakeCloseGateway close = FakeCloseGateway()..summary = demoSummary();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(gateway, hailed: hailed, close: close, signOut: signOut);
      gateway.context = closedContext;

      await c.read(hailedControllerProvider.notifier).start();
      await pumpEventQueue();

      // L'écran du refus est à l'écran : le chauffeur n'est pas coupé, la mesure est arrêtée.
      final HailedState hailedState = c.read(hailedControllerProvider);
      expect(hailedState.phase, HailedPhase.refused);
      expect(hailedState.failure, HailedFailure.noOpenShift);
      expect(stateOf(c).shiftClosed, isTrue);
      expect(measuredShift(c), isNull);
      expect(gateway.loadCount, 2);
      expect(signOut.calls, 0);

      // « Retour » : la session se termine, même sans autre événement, jamais pour le chauffeur suivant.
      c.read(hailedControllerProvider.notifier).leave();
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).shift, isNull);
      expect(closeOf(c).phase, ClosePhase.closed);
      expect(c.read(closedRecapProvider)?.summary.shiftId, demoShift().id);
      expect(signOut.calls, 1);
      expect(gateway.loadCount, 2, reason: 'aucune relecture de plus');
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
      final FakeCloseGateway close = FakeCloseGateway()..summary = demoSummary();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(gateway, close: close, signOut: signOut);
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
      expect(closeOf(c).phase, ClosePhase.closed);
      expect(signOut.calls, 1);
    });

    test('lecture lente qui arrive quand un autre service est affiché : jamais appliquée', () async {
      final _ScriptedShiftGateway gateway = _ScriptedShiftGateway(context: ServiceContext(openShift: demoShift()));
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(gateway, signOut: signOut);
      c.read(offerControllerProvider);
      await pumpEventQueue();
      final Completer<ServiceContext> slow = Completer<ServiceContext>();
      gateway.scripted.add(slow);

      final Future<void> catching = c.read(offerControllerProvider.notifier).catchUp();
      await pumpEventQueue();
      final int readsBefore = gateway.loadCount;

      // Entre-temps l'écran montre un autre service (même chauffeur, nouvelle lecture).
      gateway.context = ServiceContext(openShift: otherShift());
      await controllerOf(c).reload();
      await pumpEventQueue();
      expect(stateOf(c).shift?.id, otherShift().id);

      slow.complete(closedContext);
      await catching;
      await pumpEventQueue();

      expect(readsBefore, greaterThanOrEqualTo(2));
      expect(stateOf(c).phase, ServicePhase.available);
      expect(stateOf(c).shift?.id, otherShift().id, reason: 'une lecture lente n\'efface pas un service ouvert');
      expect(measuredShift(c), otherShift().id);
      expect(signOut.calls, 0);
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

  group('fin de session rattrapée quand l\'obstacle disparaît (file, course, récapitulatif lent)', () {
    test('une action attend dans la file : elle part d\'abord, la session se termine ensuite', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeQueueGateway queue = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
      final FakeCloseGateway close = FakeCloseGateway()..summary = demoSummary();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(gateway, close: close, signOut: signOut, queue: queue);
      gateway.context = closedContext;

      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(measuredShift(c), isNull);
      expect(signOut.calls, 0);
      expect(controllerOf(c).shiftToSettleId, demoShift().id, reason: 'service à solder gardé en mémoire');

      // L'encaissement part : la file se vide, la fin de session est rattrapée sans autre geste.
      queue.items.clear();
      queue.publish();
      await pumpEventQueue();

      expect(closeOf(c).phase, ClosePhase.closed);
      expect(c.read(closedRecapProvider)?.summary.shiftId, demoShift().id);
      expect(signOut.calls, 1);
      expect(controllerOf(c).shiftToSettleId, isNull, reason: 'mémoire effacée une fois le service soldé');
    });

    test('course acceptée à l\'écran : elle reste, mesure arrêtée, session terminée à la sortie', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeOfferGateway offers = FakeOfferGateway();
      final FakeCloseGateway close = FakeCloseGateway()..summary = demoSummary();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(gateway, close: close, signOut: signOut, offers: offers);
      c.read(offerControllerProvider);
      await pumpEventQueue();
      await c.read(offerControllerProvider.notifier).accept();
      await pumpEventQueue();
      expect(c.read(offerControllerProvider).phase, OfferPhase.accepted);
      offers.current = null;
      gateway.context = closedContext;

      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();

      // La course (et « Encaisser en espèces ») reste atteignable : « Disponible » n'est pas démonté.
      expect(stateOf(c).phase, ServicePhase.available);
      expect(stateOf(c).shift?.id, demoShift().id);
      expect(stateOf(c).shiftClosed, isTrue);
      expect(measuredShift(c), isNull, reason: 'la mesure s\'arrête tout de suite (ADR 0065)');
      expect(signOut.calls, 0);

      await c.read(offerControllerProvider.notifier).acknowledge();
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).shift, isNull);
      expect(closeOf(c).phase, ClosePhase.closed);
      expect(signOut.calls, 1);
    });

    test('récapitulatif lent arrivé après l\'ouverture d\'un autre service : session non terminée', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeCloseGateway close = FakeCloseGateway()
        ..summary = demoSummary()
        ..summaryGate = Completer<void>();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(gateway, close: close, signOut: signOut);
      gateway.context = closedContext;

      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(close.summaryReads, 1);

      // Entre-temps le chauffeur a ouvert un autre service sous ce compte.
      gateway.context = ServiceContext(openShift: otherShift());
      await controllerOf(c).reload();
      await pumpEventQueue();
      expect(stateOf(c).shift?.id, otherShift().id);

      close.summaryGate!.complete();
      await pumpEventQueue();

      expect(closeOf(c).phase, ClosePhase.idle);
      expect(c.read(closedRecapProvider), isNull);
      expect(signOut.calls, 0);
      expect(stateOf(c).phase, ServicePhase.available);
      expect(measuredShift(c), otherShift().id);
    });
  });

  group('service à solder : l\'ouverture est bloquée, le rattrapage survit aux cas d\'attente', () {
    test('« Prendre mon service » avec une action en file : pas d\'ouverture, file affichée, puis fin', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeQueueGateway queue = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
      final FakeCloseGateway close = FakeCloseGateway()..summary = demoSummary();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(gateway, close: close, signOut: signOut, queue: queue);
      gateway.context = closedContext;
      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.offDuty);

      controllerOf(c).startOpening();
      expect(stateOf(c).phase, ServicePhase.offDuty, reason: 'aucune ouverture sous le compte du chauffeur parti');
      final StartOutcome outcome = await controllerOf(c).requestStart();

      expect(outcome, StartOutcome.showQueue);
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(controllerOf(c).shiftToSettleId, demoShift().id);
      expect(signOut.calls, 0);

      queue.items.clear();
      queue.publish();
      await pumpEventQueue();

      expect(closeOf(c).phase, ClosePhase.closed);
      expect(signOut.calls, 1);
    });

    testWidgets('service déjà fermé quand « Disponible » s\'affiche : « Prendre mon service » reste actif', (
      tester,
    ) async {
      // Comme le cœur : un service lu ouvert est rendu sans la configuration du téléphone, et le
      // récapitulatif dit déjà le service fermé.
      final FakeShiftGateway gateway = openGateway();
      final FakeQueueGateway queue = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
      final FakeCloseGateway close = FakeCloseGateway()..summary = demoSummary();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await pumpService(tester, gateway, close: close, signOut: signOut, queue: queue);
      expect(stateOf(c).phase, ServicePhase.offDuty);
      // Deux lectures : celle du démarrage, puis celle de la course en cours à l'affichage de
      // « Disponible ». La seconde rend le même service ouvert : elle n'apporte pas le véhicule.
      expect(gateway.loadCount, 2);
      expect(stateOf(c).context.tablet.vehicle, demoVehicle, reason: 'véhicule repris du service');
      expect(stateOf(c).context.tablet.lastOdometerKm, isNull, reason: 'configuration du téléphone jamais lue');
      expect(find.text(fr.serviceStartDisabledNoVehicle), findsNothing);

      await tester.tap(find.widgetWithText(ServiceButton, fr.serviceStart));
      await tester.pumpAndSettle();

      expect(find.text(fr.queueBackToService), findsOneWidget, reason: 'écran « En attente d\'envoi »');
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(signOut.calls, 0);
    });

    testWidgets('service déjà fermé, véhicule du téléphone déjà connu : il n\'est pas remplacé', (tester) async {
      const VehicleInfo phoneVehicle = VehicleInfo(plateNumber: 'DEMO-ZG-03', fleetNumber: '03');
      final FakeShiftGateway gateway = FakeShiftGateway(
        context: ServiceContext(
          openShift: demoShift(),
          tablet: const TabletInfo(vehicle: phoneVehicle, lastOdometerKm: demoLastKm),
        ),
      );
      final FakeQueueGateway queue = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
      final FakeCloseGateway close = FakeCloseGateway()..summary = demoSummary();
      final ProviderContainer c = await pumpService(tester, gateway, close: close, queue: queue);

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).context.tablet.vehicle, phoneVehicle);
      expect(stateOf(c).context.tablet.lastOdometerKm, demoLastKm);
    });

    testWidgets('« Prendre mon service » puis « Revenir au service » avec un encaissement en file', (tester) async {
      final FakeShiftGateway gateway = openGateway();
      final FakeQueueGateway queue = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
      final FakeCloseGateway close = FakeCloseGateway();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await pumpService(tester, gateway, close: close, signOut: signOut, queue: queue);
      gateway.context = closedContext;
      close.summary = demoSummary();
      await controllerOf(c).recheckOpenShift();
      await tester.pumpAndSettle();
      expect(find.text(fr.serviceStart), findsOneWidget);

      await tester.tap(find.widgetWithText(ServiceButton, fr.serviceStart));
      await tester.pumpAndSettle();
      expect(find.text(fr.queueBackToService), findsOneWidget, reason: 'écran « En attente d\'envoi »');
      expect(stateOf(c).phase, ServicePhase.offDuty);

      await tester.tap(find.widgetWithText(ServiceButton, fr.queueBackToService));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceStart), findsOneWidget);
      expect(stateOf(c).phase, ServicePhase.offDuty, reason: 'jamais le contrôle avant service');
      expect(signOut.calls, 0);

      queue.items.clear();
      queue.publish();
      await tester.pumpAndSettle();

      expect(signOut.calls, 1);
    });

    test('récapitulatif illisible : le service reste à solder, « Actualiser » relance l\'essai', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeCloseGateway close = FakeCloseGateway()..summaryError = offline;
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(gateway, close: close, signOut: signOut);
      gateway.context = closedContext;
      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();

      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(stateOf(c).contextUnavailable, isTrue, reason: 'état existant « Votre service », lecture impossible');
      expect(controllerOf(c).shiftToSettleId, demoShift().id);
      controllerOf(c).startOpening();
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(signOut.calls, 0);

      close.summaryError = null;
      close.summary = demoSummary();
      await controllerOf(c).reload();
      await pumpEventQueue();

      expect(closeOf(c).phase, ClosePhase.closed);
      expect(signOut.calls, 1);
      expect(controllerOf(c).shiftToSettleId, isNull);
    });

    test('récapitulatif mal formé ou d\'un autre service : service gardé à solder, aucune ouverture', () async {
      final FakeShiftGateway gateway = openGateway();
      // `readSummary` rend `null` pour une réponse mal formée ou d'un autre service.
      final FakeCloseGateway close = FakeCloseGateway()..summary = null;
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(gateway, close: close, signOut: signOut);
      gateway.context = closedContext;
      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();

      expect(controllerOf(c).shiftToSettleId, demoShift().id);
      controllerOf(c).startOpening();
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(signOut.calls, 0);

      close.summary = demoSummary();
      await controllerOf(c).reload();
      await pumpEventQueue();

      expect(signOut.calls, 1);
      expect(controllerOf(c).shiftToSettleId, isNull);
    });

    test('récapitulatif lu « pas fermé » : essai abandonné, l\'ouverture reste possible', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeCloseGateway close = FakeCloseGateway()..summary = demoOpenSummary();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(gateway, close: close, signOut: signOut);
      gateway.context = closedContext;
      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();

      expect(controllerOf(c).shiftToSettleId, isNull);
      controllerOf(c).startOpening();
      expect(stateOf(c).phase, ServicePhase.checklist);
      expect(signOut.calls, 0);
    });

    test('récapitulatif en erreur puis « Actualiser » en 503 : service gardé à solder', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeCloseGateway close = FakeCloseGateway()..summaryError = offline;
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(gateway, close: close, signOut: signOut);
      gateway.context = closedContext;
      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();
      expect(controllerOf(c).shiftToSettleId, demoShift().id);

      gateway.loadError = const ApiProblem(status: 503);
      await controllerOf(c).reload();
      await pumpEventQueue();
      expect(stateOf(c).phase, ServicePhase.loadFailed);
      expect(controllerOf(c).shiftToSettleId, demoShift().id, reason: 'la lecture échouée n\'abandonne pas');

      // Le serveur revient : le service est lu sans service ouvert, le récapitulatif aussi.
      gateway.loadError = null;
      close.summaryError = null;
      close.summary = demoSummary();
      await controllerOf(c).reload();
      await pumpEventQueue();

      expect(closeOf(c).phase, ClosePhase.closed);
      expect(signOut.calls, 1);
      expect(controllerOf(c).shiftToSettleId, isNull);
    });

    test('événement pendant un essai qui attend la file : relancé, file suivie, fin à la file vide', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeQueueGateway queue = FakeQueueGateway(<OutboxPendingAction>[cashAction()])
        ..firstListGate = Completer<void>();
      final FakeCloseGateway close = FakeCloseGateway()..summary = demoSummary();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(gateway, close: close, signOut: signOut, queue: queue);
      gateway.context = closedContext;
      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();

      // L'essai attend la lecture de la file ; un événement arrive pendant lui.
      controllerOf(c).retrySettle();
      await pumpEventQueue();
      queue.firstListGate!.complete();
      await pumpEventQueue();
      expect(signOut.calls, 0, reason: 'l\'action attend toujours');

      queue.items.clear();
      queue.publish();
      await pumpEventQueue();

      expect(closeOf(c).phase, ClosePhase.closed);
      expect(signOut.calls, 1);
    });

    test('appris fermé pendant la saisie du kilométrage de fin : « Retour » termine la session', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeCloseGateway close = FakeCloseGateway()..summary = demoSummary();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(gateway, close: close, signOut: signOut);
      final CloseController closing = c.read(closeControllerProvider.notifier)..start(demoShift());
      closing.typeDigit('1');
      gateway.context = closedContext;

      await controllerOf(c).recheckOpenShift();
      await pumpEventQueue();

      expect(closeOf(c).phase, ClosePhase.odometer);
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(measuredShift(c), isNull);
      expect(signOut.calls, 0);
      expect(controllerOf(c).shiftToSettleId, demoShift().id, reason: 'l\'essai n\'est pas oublié');

      closing.cancel();
      await pumpEventQueue();

      expect(closeOf(c).phase, ClosePhase.closed);
      expect(signOut.calls, 1);
    });

    test('NO_OPEN_SHIFT à la fermeture avec une action en file : service à solder, fin à la file vide', () async {
      final FakeShiftGateway gateway = openGateway();
      final FakeQueueGateway queue = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
      final FakeCloseGateway close = FakeCloseGateway()
        ..answer = ((int km) => const CloseRefused(CloseFailure.shiftAlreadyClosed))
        ..summary = demoSummary();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(gateway, close: close, signOut: signOut, queue: queue);
      final CloseController closing = c.read(closeControllerProvider.notifier)..start(demoShift());
      for (final String digit in '12538'.split('')) {
        closing.typeDigit(digit);
      }
      await pumpEventQueue();
      await closing.validateOdometer();
      await pumpEventQueue();

      expect(signOut.calls, 0);
      expect(controllerOf(c).shiftToSettleId, demoShift().id);
      expect(stateOf(c).phase, ServicePhase.offDuty);
      expect(measuredShift(c), isNull);

      queue.items.clear();
      queue.publish();
      await pumpEventQueue();

      expect(closeOf(c).phase, ClosePhase.closed);
      expect(signOut.calls, 1);
    });
  });

  group('récapitulatif fermé, une action attend : mesure arrêtée, fin de session à la file vide', () {
    Future<void> expectSettledWhenQueueEmpties(ProviderContainer c, FakeQueueGateway queue, FakeSignOut signOut) async {
      expect(signOut.calls, 0);
      expect(queue.items, hasLength(1), reason: 'l\'encaissement est gardé');
      expect(controllerOf(c).shiftToSettleId, demoShift().id);
      expect(measuredShift(c), isNull);
      controllerOf(c).startOpening();
      expect(stateOf(c).phase, ServicePhase.offDuty);

      queue.items.clear();
      queue.publish();
      await pumpEventQueue();

      expect(closeOf(c).phase, ClosePhase.closed);
      expect(signOut.calls, 1);
    }

    test('« Disponible » s\'affiche, service fermé entre-temps (attach)', () async {
      final FakeQueueGateway queue = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
      final FakeCloseGateway close = FakeCloseGateway()..summary = demoSummary();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(openGateway(), close: close, signOut: signOut, queue: queue);
      expect(measuredShift(c), demoShift().id);

      await c.read(closeControllerProvider.notifier).attach(demoShift());
      await pumpEventQueue();

      await expectSettledWhenQueueEmpties(c, queue, signOut);
    });

    test('« Actualiser » d\'une fermeture incertaine (reload)', () async {
      final FakeQueueGateway queue = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
      final FakeCloseGateway close = FakeCloseGateway()
        ..answer = ((int km) => const CloseRefused(CloseFailure.shiftAlreadyClosed))
        ..summaryError = offline;
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(openGateway(), close: close, signOut: signOut, queue: queue);
      final CloseController closing = c.read(closeControllerProvider.notifier)..start(demoShift());
      for (final String digit in '12538'.split('')) {
        closing.typeDigit(digit);
      }
      await pumpEventQueue();
      await closing.validateOdometer();
      await pumpEventQueue();
      expect(closeOf(c).phase, ClosePhase.uncertain);

      close.summaryError = null;
      close.summary = demoSummary();
      await closing.reload();
      await pumpEventQueue();

      await expectSettledWhenQueueEmpties(c, queue, signOut);
    });

    test('fermeture retrouvée au démarrage, sans service lu (settleQueuedAtStart)', () async {
      final FakeQueueGateway queue = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
      final FakeCloseGateway close = FakeCloseGateway()..summary = demoSummary();
      final FakeSignOut signOut = FakeSignOut();
      final ProviderContainer c = await started(
        FakeShiftGateway(context: closedContext),
        close: close,
        signOut: signOut,
        queue: queue,
      );
      expect(stateOf(c).phase, ServicePhase.offDuty);

      await c.read(closeControllerProvider.notifier).settleQueuedAtStart(demoShift().id);
      await pumpEventQueue();

      await expectSettledWhenQueueEmpties(c, queue, signOut);
    });
  });

  group('écran', () {
    testWidgets('fermeture refusée par NO_OPEN_SHIFT : récapitulatif du service, aucun texte d\'échec', (
      tester,
    ) async {
      final FakeShiftGateway gateway = openGateway();
      final FakeCloseGateway close = FakeCloseGateway()
        ..answer = ((int km) => const CloseRefused(CloseFailure.shiftAlreadyClosed));
      await pumpService(tester, gateway, close: close);
      // Le service est fermé ailleurs : le cœur le dit à partir de maintenant.
      gateway.context = closedContext;
      close.summary = demoSummary();

      await tester.tap(find.widgetWithText(ServiceButton, fr.serviceCloseShift));
      await tester.pumpAndSettle();
      await typeKm(tester, '12538');
      await tester.tap(find.widgetWithText(ServiceButton, fr.serviceOdometerValidate));
      await tester.pumpAndSettle();

      expect(find.text(fr.closeRecapTitle), findsWidgets);
      expect(find.text(fr.closeRefusedTitle), findsNothing);
      expect(find.text(fr.closeRefusedStaysOpen), findsNothing);
      expect(find.text(fr.closeUncertainText), findsNothing);
    });
  });
}
