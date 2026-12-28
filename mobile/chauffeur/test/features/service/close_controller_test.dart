import 'dart:async';

import 'package:chauffeur/features/service/close_controller.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/close_state.dart';
import 'package:chauffeur/features/service/closed_recap.dart';
import 'package:chauffeur/features/service/service_state.dart';
import 'package:chauffeur/features/service/shift_summary.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'service_fakes.dart';

void main() {
  setUpAll(DakarTime.ensureInitialized);

  late FakeCloseGateway close;
  late FakeSignOut signOut;

  setUp(() {
    close = FakeCloseGateway();
    signOut = FakeSignOut();
  });

  ProviderContainer started() {
    final ProviderContainer container = serviceContainer(FakeShiftGateway(), close: close, signOut: signOut);
    container.read(closeControllerProvider);
    return container;
  }

  CloseController controllerOf(ProviderContainer c) => c.read(closeControllerProvider.notifier);
  CloseState stateOf(ProviderContainer c) => c.read(closeControllerProvider);

  /// Ouvre la saisie du relevé de fin pour le service fictif (début : 12 486 km).
  ProviderContainer atOdometer() {
    final ProviderContainer c = started();
    controllerOf(c).start(demoShift());
    expect(stateOf(c).phase, ClosePhase.odometer);
    return c;
  }

  void enter(ProviderContainer c, String digits) {
    for (final String d in digits.split('')) {
      controllerOf(c).typeDigit(d);
    }
  }

  group('saisie du kilométrage de fin', () {
    test('« Fermer mon service » ouvre la saisie, relevé de référence : le début du service', () {
      final ProviderContainer c = atOdometer();

      expect(stateOf(c).referenceKm, 12486);
      expect(stateOf(c).odometerKm, isNull);
      expect(stateOf(c).shift?.id, demoShift().id);
      expect(close.closedWith, isEmpty);
    });

    test('le dernier relevé relu devient la référence, le début du service est gardé à part', () async {
      close.lastKm = 12500;
      final ProviderContainer c = atOdometer();
      expect(stateOf(c).referenceKm, 12486, reason: 'repli tant que la relecture n’est pas revenue');

      await pumpEventQueue();

      expect(close.lastKmReads, 1);
      expect(stateOf(c).lastReadingKm, 12500);
      expect(stateOf(c).referenceKm, 12500);
      expect(stateOf(c).startKm, 12486);
      expect(stateOf(c).referenceIsLastReading, isTrue);
      enter(c, '12800');
      expect(stateOf(c).odometerGapKm, 300);
      expect(stateOf(c).odometerIsHigh, isFalse);
      controllerOf(c).typeDigit('0');
      controllerOf(c).eraseDigit();
      controllerOf(c).eraseDigit();
      controllerOf(c).typeDigit('1');
      expect(stateOf(c).odometerKm, 12801);
      expect(stateOf(c).odometerIsHigh, isTrue, reason: '301 km au-dessus du dernier relevé relu');
    });

    test('l’avertissement se mesure au dernier relevé relu, pas au début du service', () async {
      close.lastKm = 12100;
      final ProviderContainer c = atOdometer();
      await pumpEventQueue();
      enter(c, '12486');

      await controllerOf(c).validateOdometer();

      expect(stateOf(c).phase, ClosePhase.odometerWarning, reason: '386 km au-dessus de 12 100');
      expect(close.closedWith, isEmpty);
    });

    test('relecture en échec ou sans relevé : le début du service sert de repli, la saisie n’est pas bloquée', () async {
      close.lastKmError = const NetworkUnavailable(NetworkFailure.unreachable);
      final ProviderContainer c = atOdometer();
      await pumpEventQueue();

      expect(stateOf(c).lastReadingKm, isNull);
      expect(stateOf(c).referenceKm, 12486);
      expect(stateOf(c).referenceIsLastReading, isFalse);
      enter(c, '12538');
      await controllerOf(c).validateOdometer();
      expect(close.closedWith, <int>[12538]);

      close.lastKmError = null;
      close.lastKm = null;
      final ProviderContainer d = atOdometer();
      await pumpEventQueue();
      expect(stateOf(d).referenceKm, 12486);
    });

    test('une relecture tardive, après l’abandon de la saisie, n’est pas gardée', () async {
      close.lastKm = 12500;
      close.lastKmGate = Completer<void>();
      final ProviderContainer c = atOdometer();
      controllerOf(c).cancel();

      close.lastKmGate!.complete();
      await pumpEventQueue();

      expect(stateOf(c).phase, ClosePhase.idle);
      expect(stateOf(c).lastReadingKm, isNull);
    });

    test('valider avant la réponse de la relecture : l’avertissement suit le dernier relevé', () async {
      // Début 12 486, dernier relevé corrigé 12 100, saisie 12 486 : 386 km.
      close.lastKm = 12100;
      close.lastKmGate = Completer<void>();
      final ProviderContainer c = atOdometer();
      enter(c, '12486');

      final Future<void> validation = controllerOf(c).validateOdometer();
      await pumpEventQueue();
      // La relecture n'a pas répondu : rien n'est décidé, rien n'est envoyé.
      expect(stateOf(c).phase, ClosePhase.odometer);
      expect(close.closedWith, isEmpty);

      close.lastKmGate!.complete();
      await validation;

      expect(stateOf(c).lastReadingKm, 12100);
      expect(stateOf(c).odometerGapKm, 386);
      expect(stateOf(c).phase, ClosePhase.odometerWarning);
      expect(close.closedWith, isEmpty);
    });

    test('valider avant une relecture en échec : repli sur le début, sans blocage', () async {
      close.lastKmError = Exception('coupure');
      close.lastKmGate = Completer<void>();
      final ProviderContainer c = atOdometer();
      enter(c, '12500');

      final Future<void> validation = controllerOf(c).validateOdometer();
      await pumpEventQueue();
      close.lastKmGate!.complete();
      await validation;

      expect(stateOf(c).referenceKm, 12486);
      expect(close.closedWith, hasLength(1));
    });

    test('pas de zéro de tête, sept chiffres au plus, effacement du dernier', () {
      final ProviderContainer c = atOdometer();

      enter(c, '0');
      enter(c, '7');
      expect(stateOf(c).odometerDigits, '7');
      enter(c, '1234567');
      expect(stateOf(c).odometerDigits, hasLength(odometerMaxDigits));
      controllerOf(c).eraseDigit();
      expect(stateOf(c).odometerDigits, hasLength(odometerMaxDigits - 1));
      controllerOf(c).typeDigit('a');
      controllerOf(c).typeDigit('12');
      expect(stateOf(c).odometerDigits, hasLength(odometerMaxDigits - 1));
    });

    test('valider sans chiffre : rien n’est envoyé', () async {
      final ProviderContainer c = atOdometer();

      await controllerOf(c).validateOdometer();

      expect(stateOf(c).phase, ClosePhase.odometer);
      expect(stateOf(c).failure, CloseFailure.odometerMissing);
      expect(close.closedWith, isEmpty);
    });

    test('« Revenir au service » quitte la saisie sans rien envoyer', () {
      final ProviderContainer c = atOdometer();
      enter(c, '12500');

      controllerOf(c).cancel();

      expect(stateOf(c).phase, ClosePhase.idle);
      expect(stateOf(c).odometerDigits, isEmpty);
      expect(close.closedWith, isEmpty);
    });
  });

  group('relevé élevé (ADR 0060, point 2)', () {
    test('plus de 300 km au-dessus du début : avertissement, rien n’est envoyé', () async {
      final ProviderContainer c = atOdometer();
      enter(c, '12787');

      await controllerOf(c).validateOdometer();

      expect(stateOf(c).phase, ClosePhase.odometerWarning);
      expect(stateOf(c).odometerGapKm, 301);
      expect(close.closedWith, isEmpty);
    });

    test('exactement 300 km : pas d’avertissement, la fermeture est envoyée', () async {
      final ProviderContainer c = atOdometer();
      enter(c, '12786');

      await controllerOf(c).validateOdometer();

      expect(close.closedWith, <int>[12786]);
      expect(stateOf(c).phase, ClosePhase.closed);
    });

    test('« Corriger » revient à la saisie, relevé conservé', () async {
      final ProviderContainer c = atOdometer();
      enter(c, '92486');
      await controllerOf(c).validateOdometer();

      controllerOf(c).correctOdometer();

      expect(stateOf(c).phase, ClosePhase.odometer);
      expect(stateOf(c).odometerKm, 92486);
      expect(close.closedWith, isEmpty);
    });

    test('« C’est bien ça » envoie le relevé, jamais refusé localement', () async {
      final ProviderContainer c = atOdometer();
      enter(c, '92486');
      await controllerOf(c).validateOdometer();

      await controllerOf(c).confirmHighOdometer();

      expect(close.closedWith, <int>[92486]);
      expect(stateOf(c).phase, ClosePhase.closed);
    });

    test('un relevé inférieur au début n’est pas refusé localement : c’est le cœur qui juge', () async {
      close.answer = (int km) => const CloseRefused(CloseFailure.odometerInvalid, traceId: 'T-1');
      final ProviderContainer c = atOdometer();
      enter(c, '12400');

      await controllerOf(c).validateOdometer();

      expect(close.closedWith, <int>[12400]);
      // Le chauffeur corrige sur la saisie, relevé conservé.
      expect(stateOf(c).phase, ClosePhase.odometer);
      expect(stateOf(c).failure, CloseFailure.odometerInvalid);
      expect(stateOf(c).odometerKm, 12400);
      expect(signOut.calls, 0);
    });
  });

  group('fermeture acceptée', () {
    test('envoie le service, le relevé et l’heure de l’action ; rend le récapitulatif du cœur', () async {
      final ProviderContainer c = atOdometer();
      enter(c, '12538');

      await controllerOf(c).validateOdometer();

      expect(close.closedShiftIds, <String>[demoShift().id]);
      expect(close.closedWith, <int>[12538]);
      expect(close.closedAt, <DateTime>[demoNow]);
      expect(stateOf(c).phase, ClosePhase.closed);
      final ShiftSummary summary = stateOf(c).summary!;
      expect(summary.cashCollectedXof, 4500);
      expect(summary.cashHandoverId, isNotNull);
      // La session prend fin dès l'acceptation du cœur, sans geste du chauffeur.
      await pumpEventQueue();
      expect(signOut.calls, 1);
    });

    test('envoi en cours : un second appui n’envoie pas une seconde fermeture', () async {
      close.gate = Completer<void>();
      final ProviderContainer c = atOdometer();
      enter(c, '12538');

      final Future<void> first = controllerOf(c).validateOdometer();
      await pumpEventQueue();
      expect(stateOf(c).phase, ClosePhase.sending);
      await controllerOf(c).validateOdometer();
      close.gate!.complete();
      await first;

      expect(close.closedWith, hasLength(1));
      expect(stateOf(c).phase, ClosePhase.closed);
    });

    test('200 lisible : récapitulatif gardé hors du contrôleur et déconnexion sans geste (ADR 0010)', () async {
      final ProviderContainer c = atOdometer();
      enter(c, '12538');

      await controllerOf(c).validateOdometer();
      await pumpEventQueue();

      expect(signOut.calls, 1);
      final ClosedRecap recap = c.read(closedRecapProvider)!;
      expect(recap.summary.cashCollectedXof, 4500);
      expect(recap.vehicle?.plateNumber, 'DEMO-ZG-02');
      expect(recap.startOdometerKm, 12486);
      expect(recap.endOdometerKm, 12538);
      expect(recap.signedOut, isTrue);
      expect(recap.signOutFailed, isFalse);
    });

    test('fin de session en échec : le récapitulatif reste, le message d’échec est visible, nouvel essai possible', () async {
      signOut.fail = true;
      final ProviderContainer c = atOdometer();
      enter(c, '12538');

      await controllerOf(c).validateOdometer();
      await pumpEventQueue();

      expect(c.read(closedRecapProvider)?.signOutFailed, isTrue);
      expect(c.read(closedRecapProvider)?.signedOut, isFalse);
      signOut.fail = false;
      await c.read(closedRecapProvider.notifier).retrySignOut();
      expect(signOut.calls, 2);
      expect(c.read(closedRecapProvider)?.signedOut, isTrue);
      expect(c.read(closedRecapProvider)?.signOutFailed, isFalse);
    });

    test('un récapitulatif d’un autre service n’est jamais pris pour la fermeture de celui-ci', () async {
      // La passerelle réelle filtre ; ici, le contrôleur ne fait rien d'un résultat inconnu.
      close.answer = (int km) => const CloseUnknown();
      final ProviderContainer c = atOdometer();
      enter(c, '12538');

      await controllerOf(c).validateOdometer();
      await pumpEventQueue();

      expect(stateOf(c).phase, ClosePhase.uncertain);
      expect(signOut.calls, 0);
      expect(c.read(closedRecapProvider), isNull);
    });
  });

  group('fermeture refusée : service ouvert, chauffeur connecté', () {
    for (final (CloseFailure failure, String label) in <(CloseFailure, String)>[
      (CloseFailure.rideInProgress, 'RIDE_IN_PROGRESS'),
      (CloseFailure.wavePaymentPending, 'WAVE_PAYMENT_PENDING'),
      (CloseFailure.shiftNotFound, 'RESOURCE_NOT_FOUND'),
      (CloseFailure.refused, 'refus inconnu'),
    ]) {
      test('$label : refus affiché, ni fermeture simulée ni déconnexion', () async {
        close.answer = (int km) => CloseRefused(failure, traceId: 'T-7');
        final ProviderContainer c = atOdometer();
        enter(c, '12538');

        await controllerOf(c).validateOdometer();

        expect(stateOf(c).phase, ClosePhase.refused);
        expect(stateOf(c).failure, failure);
        expect(stateOf(c).traceId, 'T-7');
        expect(stateOf(c).refusedOnReplay, isFalse);
        expect(stateOf(c).summary, isNull);
        expect(signOut.calls, 0);
      });
    }

    test('« Revenir au service » après un refus : retour à l’écran « Disponible »', () async {
      close.answer = (int km) => const CloseRefused(CloseFailure.rideInProgress);
      final ProviderContainer c = atOdometer();
      enter(c, '12538');
      await controllerOf(c).validateOdometer();

      controllerOf(c).cancel();

      expect(stateOf(c).phase, ClosePhase.idle);
    });

    test('une nouvelle fermeture après un refus est une nouvelle demande', () async {
      close.answer = (int km) => const CloseRefused(CloseFailure.wavePaymentPending);
      final ProviderContainer c = atOdometer();
      enter(c, '12538');
      await controllerOf(c).validateOdometer();
      controllerOf(c).cancel();

      close.answer = null;
      controllerOf(c).start(demoShift());
      enter(c, '12538');
      await controllerOf(c).validateOdometer();

      expect(close.closedWith, <int>[12538, 12538]);
      expect(stateOf(c).phase, ClosePhase.closed);
    });
  });

  group('refus « paiement Wave en attente » : courses désignées (contrat 3.22.0)', () {
    const PendingWaveRide one = PendingWaveRide(rideId: 'r-1', amountDueXof: 500);
    const PendingWaveRide two = PendingWaveRide(rideId: 'r-2', amountDueXof: 700);

    Future<ProviderContainer> refusedWith(List<PendingWaveRide> rides) async {
      close.answer = (int km) => CloseRefused(CloseFailure.wavePaymentPending, pendingWaveRides: rides);
      final ProviderContainer c = atOdometer();
      enter(c, '12538');
      await controllerOf(c).validateOdometer();
      return c;
    }

    test('une seule course : elle est à encaisser depuis le refus', () async {
      final ProviderContainer c = await refusedWith(const <PendingWaveRide>[one]);

      expect(stateOf(c).phase, ClosePhase.refused);
      expect(stateOf(c).cashableWaveRide?.rideId, 'r-1');
      expect(stateOf(c).cashableWaveRide?.amountDueXof, 500);
    });

    test('plusieurs courses : aucune course à encaisser (question ouverte de l’issue #583)', () async {
      final ProviderContainer c = await refusedWith(const <PendingWaveRide>[one, two]);

      expect(stateOf(c).pendingWaveRides, hasLength(2));
      expect(stateOf(c).cashableWaveRide, isNull);
    });

    test('liste absente ou vide : comportement d’avant, aucune course à encaisser', () async {
      final ProviderContainer c = await refusedWith(const <PendingWaveRide>[]);

      expect(stateOf(c).phase, ClosePhase.refused);
      expect(stateOf(c).cashableWaveRide, isNull);
    });

    test('un autre refus ne propose jamais d’encaissement', () async {
      close.answer = (int km) => const CloseRefused(
        CloseFailure.rideInProgress,
        pendingWaveRides: <PendingWaveRide>[one],
      );
      final ProviderContainer c = atOdometer();
      enter(c, '12538');
      await controllerOf(c).validateOdometer();

      expect(stateOf(c).cashableWaveRide, isNull);
    });

    test('refus au renvoi : même règle, une seule course', () async {
      close.answer = (int km) => const CloseQueued('k1');
      final ProviderContainer c = atOdometer();
      enter(c, '12538');
      await controllerOf(c).validateOdometer();

      close.emit(
        'k1',
        const CloseRefused(CloseFailure.wavePaymentPending, pendingWaveRides: <PendingWaveRide>[one]),
      );
      await pumpEventQueue();

      expect(stateOf(c).refusedOnReplay, isTrue);
      expect(stateOf(c).cashableWaveRide?.rideId, 'r-1');
    });

    test('« Revenir au service » efface les courses désignées ; une nouvelle fermeture repart de zéro', () async {
      final ProviderContainer c = await refusedWith(const <PendingWaveRide>[one]);

      controllerOf(c).cancel();
      expect(stateOf(c).pendingWaveRides, isEmpty);
      expect(close.closedWith, <int>[12538], reason: 'aucune fermeture relancée d’elle-même');

      close.answer = null;
      controllerOf(c).start(demoShift());
      enter(c, '12538');
      await controllerOf(c).validateOdometer();
      expect(stateOf(c).phase, ClosePhase.closed);
      expect(close.closedWith, <int>[12538, 12538]);
    });
  });

  group('sans réseau : seulement « enregistrée sur le téléphone »', () {
    Future<ProviderContainer> queuedClose() async {
      close.answer = (int km) => const CloseQueued('k1');
      final ProviderContainer c = atOdometer();
      enter(c, '12538');
      await controllerOf(c).validateOdometer();
      return c;
    }

    test('fermeture mise en file : ni récapitulatif, ni fermé, ni déconnexion', () async {
      final ProviderContainer c = await queuedClose();

      expect(stateOf(c).phase, ClosePhase.queued);
      expect(stateOf(c).summary, isNull);
      expect(stateOf(c).shift, isNotNull, reason: 'le service reste ouvert');
      expect(signOut.calls, 0);
    });

    test('résultat tardif : le cœur accepte, le récapitulatif s’affiche', () async {
      final ProviderContainer c = await queuedClose();

      close.emit('k1', ShiftClosed(demoSummary()));
      await pumpEventQueue();

      expect(stateOf(c).phase, ClosePhase.closed);
      expect(stateOf(c).summary?.cashHandoverId, isNotNull);
      expect(signOut.calls, 1, reason: 'déconnexion dès l’acceptation du cœur, sans geste');
      expect(c.read(closedRecapProvider)?.summary.cashHandoverId, isNotNull);
    });

    test('rejouée puis refusée (paiement Wave en attente) : service gardé ouvert, refus affiché', () async {
      final ProviderContainer c = await queuedClose();

      close.emit('k1', const CloseRefused(CloseFailure.wavePaymentPending, traceId: 'T-9'));
      await pumpEventQueue();

      expect(stateOf(c).phase, ClosePhase.refused);
      expect(stateOf(c).failure, CloseFailure.wavePaymentPending);
      expect(stateOf(c).refusedOnReplay, isTrue);
      expect(stateOf(c).traceId, 'T-9');
      expect(stateOf(c).summary, isNull, reason: 'aucune fermeture simulée');
      expect(signOut.calls, 0);
    });

    test('rejouée puis refusée pour un relevé trop bas : refus au renvoi, pas la saisie', () async {
      final ProviderContainer c = await queuedClose();

      close.emit('k1', const CloseRefused(CloseFailure.odometerInvalid));
      await pumpEventQueue();

      expect(stateOf(c).phase, ClosePhase.refused);
      expect(stateOf(c).refusedOnReplay, isTrue);
    });

    test('le résultat d’une autre action (autre clé) est ignoré', () async {
      final ProviderContainer c = await queuedClose();

      close.emit('k-encaissement', ShiftClosed(demoSummary()));
      close.emit('k-autre', const CloseRefused(CloseFailure.rideInProgress));
      await pumpEventQueue();

      expect(stateOf(c).phase, ClosePhase.queued);
      expect(stateOf(c).summary, isNull);
    });

    test('un résultat tardif après un refus déjà affiché ne rouvre rien', () async {
      final ProviderContainer c = await queuedClose();
      close.emit('k1', const CloseRefused(CloseFailure.wavePaymentPending));
      await pumpEventQueue();

      close.emit('k1', ShiftClosed(demoSummary()));
      await pumpEventQueue();

      expect(stateOf(c).phase, ClosePhase.refused);
    });

    test('« Actualiser » : la fermeture a été acceptée entre-temps, récapitulatif retrouvé', () async {
      final ProviderContainer c = await queuedClose();
      close.pendingKey = null;
      close.summary = demoSummary();

      await controllerOf(c).reload();

      expect(stateOf(c).phase, ClosePhase.closed);
      expect(stateOf(c).summary?.cashCollectedXof, 4500);
      await pumpEventQueue();
      expect(signOut.calls, 1, reason: 'relecture « fermé » : déconnexion sans geste');
      expect(c.read(closedRecapProvider)?.summary.cashCollectedXof, 4500);
    });

    test('« Actualiser » : service encore ouvert et fermeture encore en file, l’attente reste', () async {
      final ProviderContainer c = await queuedClose();
      close.summary = demoOpenSummary();

      await controllerOf(c).reload();

      expect(stateOf(c).phase, ClosePhase.queued);
      expect(close.summaryReads, 1);
    });

    test('« Actualiser » : service ouvert et plus rien en file, la fermeture n’a pas été envoyée', () async {
      final ProviderContainer c = await queuedClose();
      close.pendingKey = null;
      close.summary = demoOpenSummary();

      await controllerOf(c).reload();

      expect(stateOf(c).phase, ClosePhase.expired);
      controllerOf(c).start(demoShift());
      expect(stateOf(c).phase, ClosePhase.odometer);
    });

    test('« Actualiser » sans réseau : l’attente reste affichée', () async {
      final ProviderContainer c = await queuedClose();
      close.summaryError = const NetworkUnavailable(NetworkFailure.unreachable);

      await controllerOf(c).reload();

      expect(stateOf(c).phase, ClosePhase.queued);
    });

    test('après un redémarrage, une fermeture restée en file est retrouvée', () async {
      close.pendingKey = 'k-avant-redemarrage';
      final ProviderContainer c = started();

      await controllerOf(c).attach(demoShift());

      expect(stateOf(c).phase, ClosePhase.queued);
      expect(stateOf(c).shift?.id, demoShift().id);
      close.emit('k-avant-redemarrage', const CloseRefused(CloseFailure.wavePaymentPending));
      await pumpEventQueue();
      expect(stateOf(c).phase, ClosePhase.refused);
      expect(stateOf(c).refusedOnReplay, isTrue);
    });

    test('« Revenir au service » : la fermeture reste en file, aucune seconde n’est envoyée', () async {
      final ProviderContainer c = await queuedClose();

      controllerOf(c).backToService();

      expect(stateOf(c).phase, ClosePhase.idle);
      expect(stateOf(c).queuedAside, isTrue);
      expect(close.closedWith, <int>[12538], reason: 'rien de plus n’est envoyé');

      // L'écran « Disponible » qui se réaffiche ne relit pas la file.
      await controllerOf(c).attach(demoShift());
      expect(stateOf(c).phase, ClosePhase.idle);

      // « Fermer mon service » rouvre l'attente, jamais une seconde saisie.
      controllerOf(c).start(demoShift());
      expect(stateOf(c).phase, ClosePhase.queued);
      expect(stateOf(c).queuedAside, isFalse);
      expect(close.closedWith, <int>[12538]);
    });

    test('« Revenir au service » : le résultat tardif du cœur est toujours suivi', () async {
      final ProviderContainer c = await queuedClose();
      controllerOf(c).backToService();

      close.emit('k1', ShiftClosed(demoSummary()));
      await pumpEventQueue();

      expect(stateOf(c).phase, ClosePhase.closed);
      expect(stateOf(c).queuedAside, isFalse);
      expect(signOut.calls, 1);
    });

    test('« Revenir au service » : un refus au renvoi s’affiche', () async {
      final ProviderContainer c = await queuedClose();
      controllerOf(c).backToService();

      close.emit('k1', const CloseRefused(CloseFailure.wavePaymentPending));
      await pumpEventQueue();

      expect(stateOf(c).phase, ClosePhase.refused);
      expect(stateOf(c).refusedOnReplay, isTrue);
      expect(signOut.calls, 0);
    });

    test('« Revenir au service » n’agit que depuis l’attente', () {
      final ProviderContainer c = atOdometer();

      controllerOf(c).backToService();

      expect(stateOf(c).phase, ClosePhase.odometer);
      expect(stateOf(c).queuedAside, isFalse);
    });

    test('aucune clé en file mais service fermé par le cœur : récapitulatif et fin de session', () async {
      // La file a rejoué la fermeture et publié son résultat avant tout abonnement :
      // la clé est déjà partie, seul le cœur sait que le service est fermé.
      close.pendingKey = null;
      close.summary = demoSummary();
      final ProviderContainer c = started();

      await controllerOf(c).attach(demoShift());

      expect(close.summaryReads, 1);
      expect(stateOf(c).phase, ClosePhase.closed);
      expect(stateOf(c).summary?.cashCollectedXof, 4500);
      expect(signOut.calls, 1);
      expect(c.read(closedRecapProvider)?.summary.shiftId, demoShift().id);
      expect(c.read(closedRecapProvider)?.endOdometerKm, 12538);
    });

    test('aucune clé en file et service resté ouvert : l’écran « Disponible » reste', () async {
      close.summary = demoOpenSummary();
      final ProviderContainer c = started();

      await controllerOf(c).attach(demoShift());

      expect(close.summaryReads, 1);
      expect(stateOf(c).phase, ClosePhase.idle);
      expect(signOut.calls, 0);
    });

    test('aucune clé en file, relecture impossible ou récapitulatif d’un autre service : rien ne change', () async {
      final ProviderContainer c = started();
      close.summaryError = const NetworkUnavailable(NetworkFailure.unreachable);
      await controllerOf(c).attach(demoShift());
      expect(stateOf(c).phase, ClosePhase.idle);

      close.summaryError = null;
      close.summary = null;
      await controllerOf(c).attach(demoShift());
      expect(stateOf(c).phase, ClosePhase.idle);
      expect(signOut.calls, 0);
    });

    test('la relecture ne ferme rien si le chauffeur a commencé la saisie entre-temps', () async {
      close.summary = demoSummary();
      final ProviderContainer c = started();
      final Future<void> pending = controllerOf(c).attach(demoShift());
      controllerOf(c).start(demoShift());

      await pending;

      expect(stateOf(c).phase, ClosePhase.odometer);
      expect(signOut.calls, 0);
    });

    test('sans fermeture en file ou file illisible : l’écran « Disponible » reste', () async {
      final ProviderContainer c = started();
      await controllerOf(c).attach(demoShift());
      expect(stateOf(c).phase, ClosePhase.idle);

      close.pendingError = StateError('illisible');
      await controllerOf(c).attach(demoShift());
      expect(stateOf(c).phase, ClosePhase.idle);
    });
  });

  group('état incertain', () {
    test('erreur interne à l’envoi : ni fermé ni refusé', () async {
      close.closeError = StateError('panne');
      final ProviderContainer c = atOdometer();
      enter(c, '12538');

      await controllerOf(c).validateOdometer();

      expect(stateOf(c).phase, ClosePhase.uncertain);
      expect(stateOf(c).summary, isNull);
      expect(signOut.calls, 0);
    });

    test('réponse illisible : incertain, seule « Actualiser » tranche', () async {
      close.answer = (int km) => const CloseUnknown();
      final ProviderContainer c = atOdometer();
      enter(c, '12538');
      await controllerOf(c).validateOdometer();
      expect(stateOf(c).phase, ClosePhase.uncertain);

      close.summary = demoSummary();
      await controllerOf(c).reload();

      expect(stateOf(c).phase, ClosePhase.closed);
      await pumpEventQueue();
      expect(signOut.calls, 1);
    });

    test('« Actualiser » montre un service resté ouvert et rien en file : fermeture non envoyée', () async {
      close.closeError = StateError('panne');
      final ProviderContainer c = atOdometer();
      enter(c, '12538');
      await controllerOf(c).validateOdometer();
      close.summary = demoOpenSummary();

      await controllerOf(c).reload();

      expect(stateOf(c).phase, ClosePhase.expired);
    });
  });
}
