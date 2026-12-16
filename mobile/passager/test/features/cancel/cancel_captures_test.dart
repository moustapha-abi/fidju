import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/cancel/cancel_gateway.dart';
import 'package:passager/features/cancel/cancel_models.dart';
import 'package:passager/features/ride/tracking/tracked_ride.dart';

import '../../support/capture_fonts.dart';
import '../ride/destination/support.dart' show captureFrameKey;
import '../ride/tracking/support.dart';
import 'cancel_fakes.dart';

/// Captures de l'annulation par le passager (L1-RID-04, partie mobile passager 1), golden
/// tests au format de référence 360 × 800 dp, aux numéros des captures de la maquette
/// (`docs/design/captures/2026-12-15-passager-annulation/`).
///
/// Sans option, chaque test vérifie seulement que l'état s'affiche sans erreur. Pour
/// produire les PNG de `docs/design/captures/` (vraies polices, vraies icônes) :
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/features/cancel/cancel_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String _folder = '../../../../../docs/design/captures/2026-12-16-passager-annulation-app';

Future<void> _shoot(WidgetTester tester, String name) async {
  expect(tester.takeException(), isNull);
  if (!_capture) return;
  await tester.runAsync(() async {
    final BuildContext context = tester.element(find.byType(Navigator).first);
    // Le logo est une image du paquet partagé : décodé avant la capture.
    await precacheImage(
      const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
      context,
    );
  });
  await tester.pump(const Duration(milliseconds: 300));
  await expectLater(find.byKey(captureFrameKey), matchesGoldenFile('$_folder/$name.png'));
}

void main() {
  late FakeCancelGateway gateway;

  setUpAll(loadCaptureFonts);

  setUp(() => gateway = FakeCancelGateway());

  /// Ouvre l'écran d'annulation d'une course au [status] ; [reason] est choisie si donnée.
  Future<void> open(
    WidgetTester tester, {
    String status = 'ACCEPTEE',
    CancelReason? reason,
    FakeNetworkStatus? network,
    double textScale = 1,
  }) async {
    await pumpCancelTracking(
      tester,
      gateway: gateway,
      network: network,
      status: status,
      textScale: textScale,
    );
    await openCancelScreen(
      tester,
      door: status == 'ACCEPTEE' || status == 'SUR_PLACE' ? rideDoorKey : requestDoorKey,
    );
    if (reason != null) await chooseReason(tester, reason);
  }

  CancelResult cancelledAnswer() =>
      CancelDone(TrackedRide.fromJson(trackedRideJson(status: 'ANNULEE', revision: 9)));

  group('portes', () {
    for (final (String status, String file) in <(String, String)>[
      ('RECHERCHE', '01-portes-recherche'),
      ('DISPATCH_OPERATEUR', '02-portes-attente-operateur'),
      ('ACCEPTEE', '03-portes-chauffeur-arrive'),
      ('SUR_PLACE', '04-portes-chauffeur-sur-place'),
      ('EN_COURSE', '05-pas-de-porte-en-course'),
    ]) {
      testWidgets('capture : $status', (WidgetTester tester) async {
        await pumpCancelTracking(tester, gateway: gateway, status: status);
        await _shoot(tester, file);
      });
    }
  });

  group('confirmation', () {
    testWidgets('capture : course, sans raison', (WidgetTester tester) async {
      await open(tester);
      await _shoot(tester, '06-confirmation-course-sans-raison');
    });

    testWidgets('capture : course, raison choisie', (WidgetTester tester) async {
      await open(tester, reason: CancelReason.waitTooLong);
      await _shoot(tester, '07-confirmation-course-raison-choisie');
    });

    testWidgets('capture : demande, raison choisie', (WidgetTester tester) async {
      await open(tester, status: 'RECHERCHE', reason: CancelReason.waitTooLong);
      await _shoot(tester, '08-confirmation-demande-raison-choisie');
    });

    testWidgets('capture : sans réseau', (WidgetTester tester) async {
      await open(tester, network: FakeNetworkStatus()..online = false);
      await _shoot(tester, '09-confirmation-sans-reseau');
    });
  });

  group('envoi et réponses', () {
    testWidgets('capture : annulation en cours', (WidgetTester tester) async {
      gateway.gate = Completer<void>();
      await open(tester, reason: CancelReason.waitTooLong);
      await tapKey(tester, cancelConfirmKey);
      await _shoot(tester, '10-annulation-en-cours');
      gateway.gate!.complete();
      await pumpFrames(tester);
    });

    testWidgets('capture : course annulée par le passager', (WidgetTester tester) async {
      gateway.answer = cancelledAnswer;
      await open(tester, reason: CancelReason.waitTooLong);
      await tapKey(tester, cancelConfirmKey);
      await _shoot(tester, '11-course-annulee-par-le-passager');
    });

    for (final (CancelDoubtCause cause, String file) in <(CancelDoubtCause, String)>[
      (CancelDoubtCause.serverBusy, '12-non-confirmee-serveur-occupe'),
      (CancelDoubtCause.network, '13-non-confirmee-reseau-coupe'),
      (CancelDoubtCause.inProgress, '14-non-confirmee-en-cours-de-traitement'),
    ]) {
      testWidgets('capture : ${cause.name}', (WidgetTester tester) async {
        gateway.answer = () => CancelUnconfirmed(cause);
        final FakeNetworkStatus network = FakeNetworkStatus();
        await open(tester, reason: CancelReason.waitTooLong, network: network);
        await tapKey(tester, cancelConfirmKey);
        if (cause == CancelDoubtCause.network) {
          network
            ..online = false
            ..changes.add(false);
          await pumpFrames(tester);
        }
        await _shoot(tester, file);
      });
    }

    for (final (CancelResult Function() answer, String file) in <(CancelResult Function(), String)>[
      (() => const CancelNotCancellable(), '15-refus-409-deja-prise-en-charge'),
      (() => const CancelRefused(CancelRefusal.notFound), '16-refus-404-course-d-un-autre-compte'),
      (() => const CancelRefused(CancelRefusal.sessionRequired), '17-refus-401-session-terminee'),
    ]) {
      testWidgets('capture : $file', (WidgetTester tester) async {
        gateway.answer = answer;
        await open(tester, reason: CancelReason.waitTooLong);
        await tapKey(tester, cancelConfirmKey);
        await _shoot(tester, file);
      });
    }

    for (final (CancelResult Function() answer, String file) in <(CancelResult Function(), String)>[
      (
        () => const CancelRefused(CancelRefusal.notFound),
        '24-renvoi-refus-404-premier-envoi-peut-etre-enregistre',
      ),
      (
        () => const CancelNotCancellable(),
        '25-renvoi-refus-409-premier-envoi-peut-etre-enregistre',
      ),
    ]) {
      testWidgets('capture : $file', (WidgetTester tester) async {
        gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
        await open(tester, reason: CancelReason.waitTooLong);
        await tapKey(tester, cancelConfirmKey);
        gateway.answer = answer;
        await tapKey(tester, cancelConfirmKey);
        await _shoot(tester, file);
      });
    }
  });

  group('texte à 130 %', () {
    const double scale = 1.3;

    testWidgets('capture : confirmation sans raison', (WidgetTester tester) async {
      await open(tester, textScale: scale);
      await _shoot(tester, '20-confirmation-sans-raison-texte-130');
    });

    testWidgets('capture : raison choisie, bas de la zone', (WidgetTester tester) async {
      await open(tester, reason: CancelReason.other, textScale: scale);
      await tester.ensureVisible(
        find.byKey(ValueKey<String>('cancel-reason-${CancelReason.other.name}')),
      );
      await tester.pump();
      await _shoot(tester, '21-confirmation-raison-choisie-texte-130-bas');
    });

    testWidgets('capture : annulation non confirmée', (WidgetTester tester) async {
      gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
      await open(tester, reason: CancelReason.waitTooLong, textScale: scale);
      await tapKey(tester, cancelConfirmKey);
      await _shoot(tester, '22-non-confirmee-texte-130');
    });

    testWidgets('capture : refus 409', (WidgetTester tester) async {
      gateway.answer = () => const CancelNotCancellable();
      await open(tester, reason: CancelReason.waitTooLong, textScale: scale);
      await tapKey(tester, cancelConfirmKey);
      await _shoot(tester, '23-refus-409-texte-130');
    });

    testWidgets('capture : refus 404 au renvoi', (WidgetTester tester) async {
      gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
      await open(tester, reason: CancelReason.waitTooLong, textScale: scale);
      await tapKey(tester, cancelConfirmKey);
      gateway.answer = () => const CancelRefused(CancelRefusal.notFound);
      await tapKey(tester, cancelConfirmKey);
      await _shoot(tester, '26-renvoi-refus-404-texte-130');
    });
  });

  testWidgets('capture : doute gardé après « Retour au suivi » sans relecture', (
    WidgetTester tester,
  ) async {
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.addAll(<Object>[
        trackedRideJson(driver: driverJson(), vehicle: vehicleJson()),
        const NetworkUnavailable(NetworkFailure.unreachable),
      ]);
    final FakeNetworkStatus network = FakeNetworkStatus();
    gateway.answer = () => const CancelUnconfirmed(CancelDoubtCause.network);
    await pumpCancelTracking(tester, gateway: gateway, network: network, backend: backend);
    await openCancelScreen(tester);
    await chooseReason(tester, CancelReason.waitTooLong);
    await tapKey(tester, cancelConfirmKey);
    network
      ..online = false
      ..changes.add(false);
    await pumpFrames(tester);
    await tapKey(tester, cancelBackKey);
    await openCancelScreen(tester);
    await _shoot(tester, '27-doute-garde-apres-retour-au-suivi-sans-reseau');
  });
}
