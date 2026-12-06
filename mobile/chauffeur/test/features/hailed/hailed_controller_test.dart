import 'dart:async';

import 'package:chauffeur/features/hailed/hailed_controller.dart';
import 'package:chauffeur/features/hailed/hailed_gateway.dart';
import 'package:chauffeur/features/hailed/hailed_models.dart';
import 'package:chauffeur/features/hailed/hailed_screen.dart';
import 'package:chauffeur/features/hailed/hailed_state.dart';
import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/ride_state.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeNetworkStatus;
import '../ride/ride_fakes.dart' show FakeRideGateway;
import 'hailed_fakes.dart';

/// Course hélée (L1-RID-03, partie mobile 1) : démarrage, file locale, refus,
/// idempotence, destination, fin de course.
void main() {
  HailedController notifier(ProviderContainer c) => c.read(hailedControllerProvider.notifier);
  HailedState read(ProviderContainer c) => c.read(hailedControllerProvider);

  group('démarrage', () {
    test('lit la position, crée la course et la rend « en course » telle que le cœur l\'a rendue', () async {
      final FakeHailedGateway gateway = FakeHailedGateway();
      final FakeLocationReader reader = FakeLocationReader();
      final ProviderContainer c = hailedContainer(gateway, reader: reader);

      await notifier(c).start();

      expect(read(c).phase, HailedPhase.active);
      expect(read(c).ride?.status, RideStatus.inProgress);
      // Montant dû et mode de paiement : ceux du cœur, jamais calculés par l'app.
      expect(read(c).ride?.amountDueXof, 500);
      expect(gateway.created, hasLength(1));
      expect(gateway.created.single.latitude, demoFix.latitude);
      expect(gateway.created.single.longitude, demoFix.longitude);
      // Heure du geste sur le téléphone, envoyée au cœur.
      expect(gateway.created.single.occurredAt, demoNow);
      expect(read(c).startedAt, demoNow);
      expect(read(c).offline, isFalse);
      expect(reader.lastTimeLimit, hailedPositionTimeLimit);
    });

    test('un second toucher pendant la lecture ou l\'envoi n\'envoie rien de plus', () async {
      final FakeHailedGateway gateway = FakeHailedGateway()..createGate = Completer<void>();
      final ProviderContainer c = hailedContainer(gateway, reader: FakeLocationReader());

      final Future<void> first = notifier(c).start();
      await pumpEventQueue();
      expect(read(c).phase, HailedPhase.creating);
      await notifier(c).start();
      await notifier(c).start();
      gateway.createGate!.complete();
      await first;

      expect(gateway.created, hasLength(1));
      expect(read(c).phase, HailedPhase.active);
      // Une course déjà en cours n'est pas recréée non plus.
      await notifier(c).start();
      expect(gateway.created, hasLength(1));
    });

    test('pendant la lecture de la position : phase « locating », rien n\'est envoyé', () async {
      final FakeHailedGateway gateway = FakeHailedGateway();
      final FakeLocationReader reader = FakeLocationReader()..readGate = Completer<void>();
      final ProviderContainer c = hailedContainer(gateway, reader: reader);

      final Future<void> started = notifier(c).start();
      await pumpEventQueue();

      expect(read(c).phase, HailedPhase.locating);
      expect(gateway.created, isEmpty);
      reader.readGate!.complete();
      await started;
      expect(read(c).phase, HailedPhase.active);
    });

    test('autorisation non encore accordée : le dialogue système est ouvert une fois', () async {
      final FakeLocationReader reader = FakeLocationReader(access: LocationAccess.notGranted);
      final ProviderContainer c = hailedContainer(FakeHailedGateway(), reader: reader);

      await notifier(c).start();

      expect(reader.requests, 1);
      expect(read(c).phase, HailedPhase.active);
    });
  });

  group('position introuvable : aucune course n\'est créée', () {
    Future<(ProviderContainer, FakeHailedGateway)> failed(FakeLocationReader reader) async {
      final FakeHailedGateway gateway = FakeHailedGateway();
      final ProviderContainer c = hailedContainer(gateway, reader: reader);
      await notifier(c).start();
      expect(read(c).phase, HailedPhase.positionFailed);
      expect(gateway.created, isEmpty);
      return (c, gateway);
    }

    test('autorisation refusée', () async {
      final (ProviderContainer c, _) = await failed(
        FakeLocationReader(access: LocationAccess.notGranted, afterRequest: LocationAccess.notGranted),
      );
      expect(read(c).positionFailure, HailedPositionFailure.denied);
    });

    test('autorisation refusée pour de bon : pas de dialogue', () async {
      final FakeLocationReader reader = FakeLocationReader(access: LocationAccess.deniedForever);
      final (ProviderContainer c, _) = await failed(reader);
      expect(read(c).positionFailure, HailedPositionFailure.denied);
      expect(reader.requests, 0);
    });

    test('localisation coupée, délai dépassé, échec inconnu', () async {
      for (final (LocationFailure cause, HailedPositionFailure expected) in <(LocationFailure, HailedPositionFailure)>[
        (LocationFailure.serviceDisabled, HailedPositionFailure.serviceDisabled),
        (LocationFailure.timeout, HailedPositionFailure.timeout),
        (LocationFailure.denied, HailedPositionFailure.denied),
        (LocationFailure.unknown, HailedPositionFailure.unavailable),
      ]) {
        final (ProviderContainer c, _) = await failed(
          FakeLocationReader()..readError = LocationReadException(cause),
        );
        expect(read(c).positionFailure, expected, reason: cause.name);
      }
    });

    test('erreur interne de lecture : position indisponible', () async {
      final (ProviderContainer c, _) = await failed(FakeLocationReader()..readError = StateError('x'));
      expect(read(c).positionFailure, HailedPositionFailure.unavailable);
    });

    test('aucun lecteur fourni par l\'app : jamais de position inventée', () async {
      final FakeHailedGateway gateway = FakeHailedGateway();
      final ProviderContainer c = hailedContainer(gateway);

      await notifier(c).start();

      expect(read(c).phase, HailedPhase.positionFailed);
      expect(read(c).positionFailure, HailedPositionFailure.unavailable);
      expect(gateway.created, isEmpty);
    });

    test('« Réessayer » relit la position et crée la course', () async {
      final FakeHailedGateway gateway = FakeHailedGateway();
      final FakeLocationReader reader = FakeLocationReader()
        ..readError = const LocationReadException(LocationFailure.timeout);
      final ProviderContainer c = hailedContainer(gateway, reader: reader);
      await notifier(c).start();
      expect(read(c).phase, HailedPhase.positionFailed);

      reader.readError = null;
      await notifier(c).retry();

      expect(read(c).phase, HailedPhase.active);
      expect(gateway.created, hasLength(1));
    });

    test('« Revenir au service » ramène au repos', () async {
      final (ProviderContainer c, _) = await failed(
        FakeLocationReader()..readError = const LocationReadException(LocationFailure.timeout),
      );
      notifier(c).leave();
      expect(read(c).phase, HailedPhase.idle);
    });
  });

  group('sans réseau : enregistrée sur le téléphone', () {
    test('création en file : la course n\'est pas « en course » tant que le cœur n\'a pas répondu', () async {
      final FakeHailedGateway gateway = FakeHailedGateway()
        ..createAnswer = (() => const HailedQueued('k1'));
      final ProviderContainer c = hailedContainer(gateway, reader: FakeLocationReader());

      await notifier(c).start();

      expect(read(c).phase, HailedPhase.queued);
      expect(read(c).ride, isNull);
      expect(read(c).offline, isTrue);
      expect(gateway.created, hasLength(1));
    });

    test('un nouveau toucher pendant l\'attente ne crée pas de doublon', () async {
      final FakeHailedGateway gateway = FakeHailedGateway()
        ..createAnswer = (() => const HailedQueued('k1'));
      final ProviderContainer c = hailedContainer(gateway, reader: FakeLocationReader());
      await notifier(c).start();

      await notifier(c).start();
      await notifier(c).start();

      expect(gateway.created, hasLength(1));
      expect(read(c).phase, HailedPhase.queued);
    });

    test('retour du réseau : le cœur répond, la course devient « en course »', () async {
      final FakeHailedGateway gateway = FakeHailedGateway()
        ..createAnswer = (() => const HailedQueued('k1'));
      final ProviderContainer c = hailedContainer(gateway, reader: FakeLocationReader());
      await notifier(c).start();

      gateway.emit('k1', HailedDone(hailedRide()));
      await pumpEventQueue();

      expect(read(c).phase, HailedPhase.active);
      expect(read(c).ride?.id, demoRideId);
      expect(read(c).offline, isFalse);
    });

    test('le résultat d\'une autre action est ignoré', () async {
      final FakeHailedGateway gateway = FakeHailedGateway()
        ..createAnswer = (() => const HailedQueued('k1'));
      final ProviderContainer c = hailedContainer(gateway, reader: FakeLocationReader());
      await notifier(c).start();

      gateway.emit('autre', HailedDone(hailedRide()));
      await pumpEventQueue();

      expect(read(c).phase, HailedPhase.queued);
    });

    test('refus tardif du cœur : la course n\'a pas été créée', () async {
      final FakeHailedGateway gateway = FakeHailedGateway()
        ..createAnswer = (() => const HailedQueued('k1'));
      final ProviderContainer c = hailedContainer(gateway, reader: FakeLocationReader());
      await notifier(c).start();

      gateway.emit(
        'k1',
        const HailedRefused(HailedFailure.rideInProgress, traceId: 'T-409'),
      );
      await pumpEventQueue();

      expect(read(c).phase, HailedPhase.refused);
      expect(read(c).failure, HailedFailure.rideInProgress);
      expect(read(c).traceId, 'T-409');
    });

    test('création restée en file avant un redémarrage : retrouvée à l\'affichage de « Disponible »', () async {
      final FakeHailedGateway gateway = FakeHailedGateway()..pendingKey = 'k9';
      final ProviderContainer c = hailedContainer(gateway);

      await notifier(c).attach();

      expect(read(c).phase, HailedPhase.queued);
      gateway.emit('k9', HailedDone(hailedRide()));
      await pumpEventQueue();
      expect(read(c).phase, HailedPhase.active);
    });

    test('rien en file, ou file illisible : « Disponible » reste proposé', () async {
      final FakeHailedGateway gateway = FakeHailedGateway();
      final ProviderContainer c = hailedContainer(gateway);
      await notifier(c).attach();
      expect(read(c).phase, HailedPhase.idle);

      gateway.pendingError = StateError('file');
      await notifier(c).attach();
      expect(read(c).phase, HailedPhase.idle);
    });

    test('socle non fourni : « attach » n\'échoue pas', () async {
      final ProviderContainer c = ProviderContainer();
      addTearDown(c.dispose);
      await notifier(c).attach();
      expect(read(c).phase, HailedPhase.idle);
    });
  });

  group('file purgée par âge (plus de 72 heures) : sortie explicite', () {
    late FakeNetworkStatus network;

    ProviderContainer containerWith(FakeHailedGateway gateway) {
      network = FakeNetworkStatus();
      return hailedContainer(gateway, reader: FakeLocationReader(), network: network);
    }

    Future<(ProviderContainer, FakeHailedGateway)> queuedCreation() async {
      final FakeHailedGateway gateway = FakeHailedGateway()
        ..createAnswer = (() => const HailedQueued('k1'));
      final ProviderContainer c = containerWith(gateway);
      await notifier(c).start();
      expect(read(c).phase, HailedPhase.queued);
      return (c, gateway);
    }

    Future<(ProviderContainer, FakeHailedGateway)> queuedDropoff() async {
      final FakeHailedGateway gateway = FakeHailedGateway()
        ..dropoffAnswer = ((Landmark _) => const HailedQueued('d1'));
      final ProviderContainer c = containerWith(gateway);
      await notifier(c).start();
      await notifier(c).openDropoff();
      await notifier(c).chooseDropoff(demoLandmarks.first);
      expect(read(c).dropoffStep, DropoffStep.queued);
      return (c, gateway);
    }

    Future<void> networkBack() async {
      network.changes.add(true);
      await pumpEventQueue();
    }

    test('création disparue de la file sans résultat : état « non confirmée », sans course ni prix', () async {
      final (ProviderContainer c, FakeHailedGateway gateway) = await queuedCreation();

      gateway.pendingKey = null; // purgée par âge : aucun résultat publié
      await networkBack();

      expect(read(c).phase, HailedPhase.notSent);
      expect(read(c).ride, isNull);
      expect(read(c).offline, isFalse);
      expect(read(c).startedAt, demoNow);
    });

    test('l\'abonnement au réseau est relâché après la purge puis après leave()', () async {
      final (ProviderContainer c, FakeHailedGateway gateway) = await queuedCreation();
      expect(network.changes.hasListener, isTrue);

      gateway.pendingKey = null;
      await networkBack();
      expect(read(c).phase, HailedPhase.notSent);
      expect(network.changes.hasListener, isFalse);

      notifier(c).leave();
      expect(network.changes.hasListener, isFalse);
    });

    test('sans retour du réseau, rien n\'est conclu', () async {
      final (ProviderContainer c, FakeHailedGateway gateway) = await queuedCreation();

      gateway.pendingKey = null;
      network.changes.add(false); // le réseau part, il ne revient pas
      await pumpEventQueue();

      expect(read(c).phase, HailedPhase.queued);
    });

    test('création toujours en file : l\'attente est gardée', () async {
      final (ProviderContainer c, FakeHailedGateway gateway) = await queuedCreation();

      await networkBack();

      expect(gateway.pendingKey, 'k1');
      expect(read(c).phase, HailedPhase.queued);
    });

    test('file illisible : l\'attente est gardée', () async {
      final (ProviderContainer c, FakeHailedGateway gateway) = await queuedCreation();

      gateway.pendingError = StateError('file');
      await networkBack();

      expect(read(c).phase, HailedPhase.queued);
    });

    test('résultat publié au moment de la relecture : la course est « en course », pas « non confirmée »', () async {
      final (ProviderContainer c, FakeHailedGateway gateway) = await queuedCreation();

      gateway.pendingKey = null;
      network.changes.add(true);
      gateway.emit('k1', HailedDone(hailedRide()));
      await pumpEventQueue();

      expect(read(c).phase, HailedPhase.active);
      expect(read(c).ride?.id, demoRideId);
    });

    test('aucun résultat tardif n\'est appliqué après la détection', () async {
      final (ProviderContainer c, FakeHailedGateway gateway) = await queuedCreation();
      gateway.pendingKey = null;
      await networkBack();
      expect(read(c).phase, HailedPhase.notSent);

      gateway.emit('k1', HailedDone(hailedRide()));
      gateway.emit('k1', const HailedRefused(HailedFailure.rideInProgress));
      await pumpEventQueue();
      await networkBack();

      expect(read(c).phase, HailedPhase.notSent);
      expect(read(c).ride, isNull);
    });

    test('« Revenir au service » : retour à « Disponible », une nouvelle course peut être démarrée', () async {
      final (ProviderContainer c, FakeHailedGateway gateway) = await queuedCreation();
      gateway.pendingKey = null;
      await networkBack();

      notifier(c).leave();

      expect(read(c).phase, HailedPhase.idle);
      gateway.createAnswer = null;
      await notifier(c).start();
      expect(read(c).phase, HailedPhase.active);
      expect(gateway.created, hasLength(2));
    });

    test('création retrouvée au démarrage puis disparue de la file : même sortie', () async {
      final FakeHailedGateway gateway = FakeHailedGateway()..pendingKey = 'k9';
      final ProviderContainer c = containerWith(gateway);
      await notifier(c).attach();
      expect(read(c).phase, HailedPhase.queued);

      gateway.pendingKey = null;
      await networkBack();

      expect(read(c).phase, HailedPhase.notSent);
    });

    test('destination disparue de la file : la course continue, la destination peut être refaite', () async {
      final (ProviderContainer c, FakeHailedGateway gateway) = await queuedDropoff();

      gateway.pendingDropoff = null;
      await networkBack();

      expect(read(c).phase, HailedPhase.active);
      expect(read(c).ride?.dropoffLabel, isNull);
      expect(read(c).dropoffStep, DropoffStep.refused);
      expect(read(c).dropoffFailure, HailedFailure.dropoffNotSent);
      expect(read(c).chosen, isNull);
      expect(read(c).offline, isFalse);

      // Un résultat tardif de l'ancienne destination n'est pas appliqué.
      gateway.emit('d1', HailedDone(hailedRide(revision: 2, dropoffLabel: 'Marché Saint-Maur')));
      await pumpEventQueue();
      expect(read(c).ride?.dropoffLabel, isNull);
      expect(read(c).dropoffStep, DropoffStep.refused);

      // La destination est refaite sous une nouvelle action.
      gateway.dropoffAnswer = null;
      await notifier(c).openDropoff();
      await notifier(c).chooseDropoff(demoLandmarks.last);
      expect(gateway.dropoffs, hasLength(2));
      expect(read(c).ride?.dropoffLabel, 'Hôpital régional');
      expect(read(c).dropoffStep, DropoffStep.none);
    });

    test('destination toujours en file : l\'attente est gardée', () async {
      final (ProviderContainer c, FakeHailedGateway gateway) = await queuedDropoff();

      await networkBack();

      expect(gateway.pendingDropoff, 'd1');
      expect(read(c).dropoffStep, DropoffStep.queued);
    });

    test('file des destinations illisible : l\'attente est gardée', () async {
      final (ProviderContainer c, FakeHailedGateway gateway) = await queuedDropoff();

      gateway.pendingDropoffError = StateError('file');
      await networkBack();

      expect(read(c).dropoffStep, DropoffStep.queued);
    });
  });

  group('refus du cœur', () {
    Future<HailedState> refusedWith(HailedResult result) async {
      final FakeHailedGateway gateway = FakeHailedGateway()..createAnswer = (() => result);
      final ProviderContainer c = hailedContainer(gateway, reader: FakeLocationReader());
      await notifier(c).start();
      return read(c);
    }

    test('409 service non ouvert, 409 course déjà en cours, 403, 401, 422', () async {
      for (final (HailedFailure failure, String? trace) in <(HailedFailure, String?)>[
        (HailedFailure.noOpenShift, 'T1'),
        (HailedFailure.rideInProgress, null),
        (HailedFailure.forbidden, null),
        (HailedFailure.sessionRequired, null),
        (HailedFailure.refused, 'T5'),
        (HailedFailure.outsideServiceArea, null),
      ]) {
        final HailedState state = await refusedWith(HailedRefused(failure, traceId: trace));
        expect(state.phase, HailedPhase.refused, reason: failure.name);
        expect(state.failure, failure);
        expect(state.traceId, trace);
        expect(state.ride, isNull, reason: 'aucune course n\'est affirmée');
      }
    });

    test('réponse illisible : état incertain, rien n\'est affirmé', () async {
      final HailedState state = await refusedWith(const HailedUnknown());
      expect(state.phase, HailedPhase.uncertain);
      expect(state.ride, isNull);
    });

    test('course rendue à un autre statut : état incertain', () async {
      final HailedState state = await refusedWith(HailedDone(hailedRide(status: RideStatus.completed)));
      expect(state.phase, HailedPhase.uncertain);
    });

    test('erreur interne de l\'envoi : état incertain', () async {
      final FakeHailedGateway gateway = FakeHailedGateway()..createError = StateError('x');
      final ProviderContainer c = hailedContainer(gateway, reader: FakeLocationReader());
      await notifier(c).start();
      expect(read(c).phase, HailedPhase.uncertain);
    });

    test('les codes du contrat sont rangés pour l\'interface', () {
      HailedFailure of(int status, String? code) =>
          hailedFailureFromProblem(ApiProblem(status: status, code: code));
      expect(of(409, 'NO_OPEN_SHIFT'), HailedFailure.noOpenShift);
      expect(of(409, 'RIDE_IN_PROGRESS'), HailedFailure.rideInProgress);
      expect(of(422, 'OUTSIDE_SERVICE_AREA'), HailedFailure.outsideServiceArea);
      expect(of(409, 'DROPOFF_NOT_EDITABLE'), HailedFailure.dropoffNotEditable);
      expect(of(404, 'RESOURCE_NOT_FOUND'), HailedFailure.notFound);
      expect(of(403, 'ACCOUNT_DISABLED'), HailedFailure.forbidden);
      expect(of(403, null), HailedFailure.forbidden);
      expect(of(401, 'UNAUTHENTICATED'), HailedFailure.sessionRequired);
      expect(of(401, null), HailedFailure.sessionRequired);
      expect(of(422, 'VALIDATION_FAILED'), HailedFailure.refused);
      expect(of(409, 'CODE_DE_DEMAIN'), HailedFailure.refused);
    });
  });

  group('destination facultative', () {
    Future<(ProviderContainer, FakeHailedGateway)> active({FakeRideGateway? rides}) async {
      final FakeHailedGateway gateway = FakeHailedGateway();
      final ProviderContainer c = hailedContainer(gateway, reader: FakeLocationReader(), rides: rides);
      await notifier(c).start();
      expect(read(c).phase, HailedPhase.active);
      return (c, gateway);
    }

    test('« Ajouter la destination » lit les repères et les propose', () async {
      final (ProviderContainer c, FakeHailedGateway gateway) = await active();

      await notifier(c).openDropoff();

      expect(read(c).dropoffStep, DropoffStep.choosing);
      expect(read(c).landmarks, demoLandmarks);
      expect(gateway.landmarkReads, 1);
    });

    test('un repère choisi part par la file ; le prix ne change pas', () async {
      final (ProviderContainer c, FakeHailedGateway gateway) = await active();
      await notifier(c).openDropoff();

      await notifier(c).chooseDropoff(demoLandmarks.first);

      expect(gateway.dropoffs, hasLength(1));
      expect(gateway.dropoffs.single.$1, demoRideId);
      expect(gateway.dropoffs.single.$2, demoLandmarks.first);
      expect(gateway.dropoffs.single.$3, demoNow);
      expect(read(c).dropoffStep, DropoffStep.none);
      expect(read(c).ride?.dropoffLabel, 'Marché Saint-Maur');
      expect(read(c).ride?.amountDueXof, 500);
      expect(read(c).phase, HailedPhase.active);
    });

    test('un second toucher pendant l\'envoi de la destination n\'envoie rien de plus', () async {
      final (ProviderContainer c, FakeHailedGateway gateway) = await active();
      await notifier(c).openDropoff();
      gateway.dropoffGate = Completer<void>();

      final Future<void> first = notifier(c).chooseDropoff(demoLandmarks[0]);
      await pumpEventQueue();
      expect(read(c).dropoffStep, DropoffStep.sending);
      await notifier(c).chooseDropoff(demoLandmarks[1]);
      gateway.dropoffGate!.complete();
      await first;

      expect(gateway.dropoffs, hasLength(1));
    });

    test('« Plus tard » referme la liste sans rien envoyer', () async {
      final (ProviderContainer c, FakeHailedGateway gateway) = await active();
      await notifier(c).openDropoff();

      notifier(c).closeDropoff();

      expect(read(c).dropoffStep, DropoffStep.none);
      expect(gateway.dropoffs, isEmpty);
    });

    test('lecture des repères sans réseau, refusée ou illisible : messages, la course continue', () async {
      final fr = frTexts();
      for (final (Object error, HailedFailure expected, String text) in <(Object, HailedFailure, String)>[
        (const NetworkUnavailable(NetworkFailure.unreachable), HailedFailure.network, fr.hailedFailureNetwork),
        (
          const ApiProblem(status: 403, code: 'FORBIDDEN', traceId: 'T3'),
          HailedFailure.forbidden,
          fr.hailedFailureDropoffForbidden,
        ),
        (const UnexpectedHailedResponse(), HailedFailure.unexpected, fr.hailedFailureLandmarksUnexpected),
      ]) {
        final (ProviderContainer c, FakeHailedGateway gateway) = await active();
        gateway.landmarksError = error;

        await notifier(c).openDropoff();

        expect(read(c).dropoffStep, DropoffStep.loadFailed);
        expect(read(c).dropoffFailure, expected);
        // Rien n'a été envoyé : le texte ne parle ni de course à démarrer ni de destination enregistrée.
        final String shown = dropoffFailureText(fr, read(c).dropoffFailure, reading: true);
        expect(shown, text);
        expect(shown, isNot(contains('démarrer')));
        expect(shown, isNot(contains('peut-être enregistrée')));
        expect(read(c).phase, HailedPhase.active);
        // Le chauffeur peut réessayer.
        gateway.landmarksError = null;
        await notifier(c).openDropoff();
        expect(read(c).dropoffStep, DropoffStep.choosing);
      }
    });

    test('destination refusée par le cœur : message, la destination peut être refaite', () async {
      final (ProviderContainer c, FakeHailedGateway gateway) = await active();
      gateway.dropoffAnswer = (_) =>
          const HailedRefused(HailedFailure.outsideServiceArea, traceId: 'T-422');
      await notifier(c).openDropoff();

      await notifier(c).chooseDropoff(demoLandmarks.first);

      expect(read(c).dropoffStep, DropoffStep.refused);
      expect(read(c).dropoffFailure, HailedFailure.outsideServiceArea);
      expect(read(c).dropoffTraceId, 'T-422');
      expect(read(c).ride?.dropoffLabel, isNull);
      gateway.dropoffAnswer = null;
      await notifier(c).openDropoff();
      await notifier(c).chooseDropoff(demoLandmarks.first);
      expect(read(c).dropoffStep, DropoffStep.none);
      expect(read(c).dropoffFailure, isNull);
      expect(read(c).dropoffTraceId, isNull);
    });

    test('réponse illisible : rien n\'est affirmé, la destination peut être refaite', () async {
      final (ProviderContainer c, FakeHailedGateway gateway) = await active();
      gateway.dropoffAnswer = (_) => const HailedUnknown();
      await notifier(c).openDropoff();

      await notifier(c).chooseDropoff(demoLandmarks.first);

      expect(read(c).dropoffStep, DropoffStep.refused);
      expect(read(c).dropoffFailure, HailedFailure.unexpected);
    });

    test('sans réseau : destination enregistrée sur le téléphone, puis acceptée au retour du réseau', () async {
      final (ProviderContainer c, FakeHailedGateway gateway) = await active();
      gateway.dropoffAnswer = (_) => const HailedQueued('d1');
      await notifier(c).openDropoff();

      await notifier(c).chooseDropoff(demoLandmarks.first);

      expect(read(c).dropoffStep, DropoffStep.queued);
      expect(read(c).chosen, demoLandmarks.first);
      // Le cœur n'a rien confirmé : sa course n'a toujours pas de destination.
      expect(read(c).ride?.dropoffLabel, isNull);
      expect(read(c).offline, isTrue);

      gateway.emit('d1', HailedDone(hailedRide(revision: 2, dropoffLabel: 'Marché Saint-Maur')));
      await pumpEventQueue();

      expect(read(c).dropoffStep, DropoffStep.none);
      expect(read(c).ride?.dropoffLabel, 'Marché Saint-Maur');
      expect(read(c).offline, isFalse);
    });

    test('refus tardif de la destination restée en file', () async {
      final (ProviderContainer c, FakeHailedGateway gateway) = await active();
      gateway.dropoffAnswer = (_) => const HailedQueued('d1');
      await notifier(c).openDropoff();
      await notifier(c).chooseDropoff(demoLandmarks.first);

      gateway.emit('d1', const HailedRefused(HailedFailure.dropoffNotEditable));
      await pumpEventQueue();

      expect(read(c).dropoffStep, DropoffStep.refused);
      expect(read(c).dropoffFailure, HailedFailure.dropoffNotEditable);
      expect(read(c).chosen, isNull);
    });

    test('une course rendue plus ancienne ne remplace pas la course connue', () async {
      final (ProviderContainer c, FakeHailedGateway gateway) = await active();
      gateway.dropoffAnswer = (_) => HailedDone(hailedRide(revision: 0, dropoffLabel: 'Ancienne'));
      await notifier(c).openDropoff();

      await notifier(c).chooseDropoff(demoLandmarks.first);

      expect(read(c).ride?.dropoffLabel, isNull);
      expect(read(c).ride?.revision, 1);
    });

    test('pas de destination avant la confirmation du cœur', () async {
      final FakeHailedGateway gateway = FakeHailedGateway()
        ..createAnswer = (() => const HailedQueued('k1'));
      final ProviderContainer c = hailedContainer(gateway, reader: FakeLocationReader());
      await notifier(c).start();

      await notifier(c).openDropoff();

      expect(read(c).dropoffStep, DropoffStep.none);
      expect(gateway.landmarkReads, 0);
    });
  });

  group('fin de course', () {
    test('« Terminer la course » suit le parcours de la course : fin de course par la file, « Course terminée »', () async {
      final FakeRideGateway rides = FakeRideGateway(ride: hailedRide());
      final FakeHailedGateway gateway = FakeHailedGateway();
      final ProviderContainer c = hailedContainer(gateway, reader: FakeLocationReader(), rides: rides);
      await notifier(c).start();

      await notifier(c).finish();

      expect(read(c).finishing, isTrue);
      expect(rides.performed, hasLength(1));
      expect(rides.performed.single.$1, demoRideId);
      expect(rides.performed.single.$2, RideAction.complete);
      // La course n'est pas relue : elle vient d'être rendue par le cœur.
      expect(rides.loaded, isEmpty);
      expect(c.read(rideControllerProvider).phase, RidePhase.completed);
    });

    test('un second toucher ne renvoie pas la fin de course', () async {
      final FakeRideGateway rides = FakeRideGateway(ride: hailedRide())..gate = Completer<void>();
      final ProviderContainer c = hailedContainer(
        FakeHailedGateway(),
        reader: FakeLocationReader(),
        rides: rides,
      );
      await notifier(c).start();

      final Future<void> first = notifier(c).finish();
      await pumpEventQueue();
      await notifier(c).finish();
      rides.gate!.complete();
      await first;

      expect(rides.performed, hasLength(1));
    });

    test('sans réseau : fin de course enregistrée sur le téléphone, sans doublon', () async {
      final FakeRideGateway rides = FakeRideGateway(ride: hailedRide())
        ..answer = ((RideAction _) => const RideActionQueued('c1'));
      final ProviderContainer c = hailedContainer(
        FakeHailedGateway(),
        reader: FakeLocationReader(),
        rides: rides,
      );
      await notifier(c).start();

      await notifier(c).finish();
      await notifier(c).finish();

      expect(c.read(rideControllerProvider).phase, RidePhase.queued);
      expect(rides.performed, hasLength(1));
    });

    test('refus « destination requise » du cœur : rendu tel quel, puis fin de course refaite après la destination', () async {
      final FakeRideGateway rides = FakeRideGateway(ride: hailedRide())
        ..answer = ((RideAction _) => const RideActionRefused(RideFailure.dropoffRequired, traceId: 'T-422'));
      final FakeHailedGateway gateway = FakeHailedGateway();
      final ProviderContainer c = hailedContainer(gateway, reader: FakeLocationReader(), rides: rides);
      await notifier(c).start();

      await notifier(c).finish();

      expect(c.read(rideControllerProvider).phase, RidePhase.refused);
      expect(c.read(rideControllerProvider).failure, RideFailure.dropoffRequired);
      expect(read(c).phase, HailedPhase.active);

      // Le chauffeur ajoute la destination, puis recommence : une nouvelle action.
      rides.answer = null;
      await notifier(c).openDropoff();
      await notifier(c).chooseDropoff(demoLandmarks.first);
      expect(read(c).ride?.dropoffLabel, 'Marché Saint-Maur');
      await notifier(c).finish();

      expect(rides.performed, hasLength(2));
      expect(c.read(rideControllerProvider).phase, RidePhase.completed);
    });

    test('pas de fin de course avant la confirmation du cœur', () async {
      final FakeRideGateway rides = FakeRideGateway(ride: hailedRide());
      final FakeHailedGateway gateway = FakeHailedGateway()
        ..createAnswer = (() => const HailedQueued('k1'));
      final ProviderContainer c = hailedContainer(gateway, reader: FakeLocationReader(), rides: rides);
      await notifier(c).start();

      await notifier(c).finish();

      expect(rides.performed, isEmpty);
      expect(read(c).finishing, isFalse);
    });

    test('« leave » ramène au repos et ignore une réponse tardive', () async {
      final FakeHailedGateway gateway = FakeHailedGateway()..createGate = Completer<void>();
      final ProviderContainer c = hailedContainer(gateway, reader: FakeLocationReader());
      final Future<void> started = notifier(c).start();
      await pumpEventQueue();

      notifier(c).leave();
      gateway.createGate!.complete();
      await started;

      expect(read(c).phase, HailedPhase.idle);
    });
  });
}
