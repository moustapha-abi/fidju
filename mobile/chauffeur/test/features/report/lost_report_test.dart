import 'dart:async';
import 'dart:io';

import 'package:chauffeur/features/hailed/hailed_controller.dart';
import 'package:chauffeur/features/hailed/hailed_gateway.dart';
import 'package:chauffeur/features/report/lost_report.dart';
import 'package:chauffeur/features/report/report_gateway.dart';
import 'package:chauffeur/features/report/report_state.dart';
import 'package:chauffeur/features/service/close_controller.dart';
import 'package:chauffeur/features/service/close_state.dart';
import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_scope_listener.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../hailed/hailed_fakes.dart' show FakeHailedGateway, FakeLocationReader, hailedContainer;
import '../service/service_fakes.dart';
import 'report_fakes.dart' show demoPickup, demoReportText;

/// Avis d'un signalement resté sans suite (L1-SAF-02, proposition 66) : variante, retrait,
/// effacement et confidentialité.
void main() {
  setUpAll(DakarTime.ensureInitialized);

  const String rideId = 'course-signalee';
  const String closing = 'course-qui-ferme';

  ReportState report({
    ReportPhase phase = ReportPhase.editing,
    ReportFailure? failure,
    bool textLocked = false,
    bool declineUnconfirmed = false,
  }) => ReportState(
    rideId: rideId,
    origin: ReportOrigin.cancelled,
    pickupLabel: demoPickup,
    text: demoReportText,
    phase: phase,
    failure: failure,
    textLocked: textLocked,
    declineUnconfirmed: declineUnconfirmed,
  );

  LostReport notSent() => LostReport.of(report(), closingRideId: closing)!;

  group('variante', () {
    for (final (String label, ReportState state, LostReportKind kind, bool retake)
        in <(String, ReportState, LostReportKind, bool)>[
          ('rien n’est parti', report(), LostReportKind.notSent, true),
          ('parti sans réponse', report(textLocked: true), LostReportKind.unconfirmed, true),
          (
            'refus au renvoi d’un envoi non confirmé',
            report(failure: ReportFailure.refusedUnconfirmed, textLocked: true),
            LostReportKind.unconfirmed,
            false,
          ),
          (
            '403 après un envoi non confirmé',
            report(phase: ReportPhase.declined, declineUnconfirmed: true),
            LostReportKind.unconfirmed,
            false,
          ),
          ('refus en formulaire', report(phase: ReportPhase.declined), LostReportKind.refused, false),
          (
            'refus sous le champ',
            report(failure: ReportFailure.refused),
            LostReportKind.refused,
            false,
          ),
          ('enregistré', report(phase: ReportPhase.done), LostReportKind.saved, false),
        ]) {
      test(label, () {
        final LostReport lost = LostReport.of(state, closingRideId: closing)!;

        expect(lost.kind, kind);
        expect(lost.canRetake, retake);
        expect(lost.rideId, rideId);
        expect(lost.pickupLabel, demoPickup);
      });
    }

    test('aucun parcours ouvert (session purgée) : aucun avis', () {
      expect(LostReport.of(const ReportState()), isNull);
    });
  });

  group('retrait', () {
    late ProviderContainer container;
    late LostReportNotifier notifier;

    setUp(() {
      container = ProviderContainer();
      addTearDown(container.dispose);
      notifier = container.read(lostReportProvider.notifier)..record(notSent());
    });

    test('la course qui a fermé l’écran et la course signalée ne retirent rien', () {
      notifier
        ..rideAccepted(closing)
        ..rideAccepted(rideId);
      expect(container.read(lostReportProvider), isNotNull);
    });

    test('une course suivante acceptée retire l’avis', () {
      notifier.rideAccepted('course-suivante');
      expect(container.read(lostReportProvider), isNull);
    });

    test('seul le dernier avis est montré', () {
      notifier.record(LostReport.of(report(textLocked: true), closingRideId: 'autre')!);
      expect(container.read(lostReportProvider)!.kind, LostReportKind.unconfirmed);
      // Une reprise fermée avant tout envoi ne redevient pas « non envoyé ».
      notifier.record(notSent());
      expect(container.read(lostReportProvider)!.kind, LostReportKind.unconfirmed);
    });
  });

  group('reprise refusée', () {
    test('après un envoi non confirmé : « non confirmé », sans reprise', () {
      final ProviderContainer container = ProviderContainer();
      addTearDown(container.dispose);
      container.read(lostReportProvider.notifier)
        ..record(LostReport.of(report(textLocked: true), closingRideId: closing)!)
        ..record(LostReport.of(report(failure: ReportFailure.refused), closingRideId: 'autre')!);

      final LostReport lost = container.read(lostReportProvider)!;
      expect(lost.kind, LostReportKind.unconfirmed);
      expect(lost.canRetake, isFalse);
    });
  });

  group('course hélée', () {
    Future<LostReport?> hail(FakeHailedGateway gateway, FakeLocationReader reader) async {
      final ProviderContainer container = hailedContainer(gateway, reader: reader);
      container.read(lostReportProvider.notifier).record(notSent());
      await container.read(hailedControllerProvider.notifier).start();
      await pumpEventQueue();
      return container.read(lostReportProvider);
    }

    test('commencée : l’avis est retiré', () async {
      expect(await hail(FakeHailedGateway(), FakeLocationReader()), isNull);
    });

    test('gardée pour envoi (hors réseau) : l’avis est retiré', () async {
      final FakeHailedGateway gateway = FakeHailedGateway()
        ..createAnswer = () => const HailedQueued(null);
      expect(await hail(gateway, FakeLocationReader()), isNull);
    });

    test('position refusée, aucune course : l’avis reste', () async {
      final FakeLocationReader reader = FakeLocationReader(
        access: LocationAccess.notGranted,
        afterRequest: LocationAccess.notGranted,
      );
      expect(await hail(FakeHailedGateway(), reader), isNotNull);
    });
  });

  group('effacement', () {
    final Provider<ServiceScopeListener> listenerProvider = Provider<ServiceScopeListener>(
      (Ref ref) => ServiceScopeListener(ref),
    );

    Future<ProviderContainer> openShift() async {
      final ProviderContainer container = serviceContainer(
        FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
      );
      container.read(serviceControllerProvider);
      await pumpEventQueue();
      container.read(lostReportProvider.notifier).record(notSent());
      return container;
    }

    test('changement de chauffeur ou déconnexion', () async {
      final ProviderContainer container = await openShift();

      await container.read(listenerProvider).onUserChanged();

      expect(container.read(lostReportProvider), isNull);
      await pumpEventQueue();
    });

    test('expiration de la session', () async {
      final ProviderContainer container = await openShift();

      await container.read(listenerProvider).onSessionExpired();

      expect(container.read(lostReportProvider), isNull);
      await pumpEventQueue();
    });

    test('service fermé ailleurs', () async {
      final ProviderContainer container = await openShift();

      container
          .read(serviceControllerProvider.notifier)
          .applyShiftRead(const ServiceContext(), shiftIdAtStart: demoShiftId);

      expect(container.read(lostReportProvider), isNull);
      await pumpEventQueue();
    });

    test('fermeture du service par le chauffeur', () async {
      final ProviderContainer container = await openShift();
      final CloseController close = container.read(closeControllerProvider.notifier)
        ..start(demoShift());
      expect(container.read(lostReportProvider), isNotNull, reason: 'saisie du relevé seulement');
      for (final String digit in '12500'.split('')) {
        close.typeDigit(digit);
      }

      await close.validateOdometer();
      await pumpEventQueue();

      expect(container.read(closeControllerProvider).phase, ClosePhase.closed);
      expect(container.read(lostReportProvider), isNull);
    });
  });

  group('confidentialité', () {
    test('ni texte, ni repère dans les journaux ni sur le disque', () async {
      final SettleTrace trace = SettleTrace();
      final List<String> logged = <String>[];
      final DebugPrintCallback previous = debugPrint;
      debugPrint = (String? message, {int? wrapWidth}) => logged.add(message ?? '');
      addTearDown(() => debugPrint = previous);

      await runZoned(
        () async {
          final ProviderContainer container = serviceContainer(
            FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
            trace: trace,
          );
          container.read(serviceControllerProvider);
          await pumpEventQueue();
          container.read(lostReportProvider.notifier).record(notSent());
          logged.add(container.read(lostReportProvider).toString());
          await pumpEventQueue();
        },
        zoneSpecification: ZoneSpecification(
          print: (Zone self, ZoneDelegate parent, Zone zone, String line) => logged.add(line),
        ),
      );

      for (final String written in <String>[...logged, ...trace.secure.values.values]) {
        expect(written, isNot(contains(demoPickup)));
        expect(written, isNot(contains(demoReportText)));
      }
    });

    test('l’avis n’a aucun accès au stockage ni aux journaux', () {
      for (final String path in <String>[
        'lib/features/report/lost_report.dart',
        'lib/features/report/widgets/lost_report_card.dart',
      ]) {
        final String source = File(path).readAsStringSync();
        for (final String forbidden in <String>[
          'SecureStore',
          'secure_storage',
          'shared_preferences',
          'drift',
          'dart:io',
          'dart:developer',
          'print(',
          'log(',
        ]) {
          expect(source, isNot(contains(forbidden)), reason: '$path : $forbidden');
        }
      }
    });
  });
}
