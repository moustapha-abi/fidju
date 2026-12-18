import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/alert/alert_gateway.dart';
import 'package:passager/features/alert/alert_models.dart';
import 'package:passager/features/alert/alert_queue.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../../support/capture_fonts.dart';
import '../ride/destination/support.dart' show captureFrameKey;
import '../ride/order/support.dart' show pumpFrames;
import 'alert_fakes.dart';

/// Captures de l'alerte gardée sans réseau (L1-SAF-01, partie passager 2), golden tests au
/// format de référence 360 × 800 dp, à 100 % et à 200 % de texte. Données fictives.
///
/// Sans option, chaque test vérifie seulement que l'état s'affiche sans erreur. Pour produire
/// les PNG de `docs/design/captures/` (vraies polices, vrai logo) :
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/features/alert/alert_queue_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String _folder = '../../../../../docs/design/captures/2026-12-18-passager-alerte-hors-reseau';

/// Tailles de texte captées : 100 % et 200 %.
const List<(String, double)> _scales = <(String, double)>[('100', 1), ('200', 2)];

final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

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
  late FakeAlertQueue queue;

  setUpAll(loadCaptureFonts);
  setUp(() => queue = FakeAlertQueue());

  /// Suivi sans réseau, confirmation ouverte.
  Future<ProviderContainer> pumpOffline(WidgetTester tester, double scale) async {
    final ProviderContainer container = await pumpAlertTracking(
      tester,
      gateway: FakeAlertGateway(),
      queue: queue,
      network: FakeNetworkStatus()..online = false,
      textScale: scale,
    );
    await openAlert(tester);
    return container;
  }

  /// Alerte gardée sans réseau, fenêtre fermée : le suivi porte le bandeau.
  Future<void> pumpKept(WidgetTester tester, double scale) async {
    await pumpOffline(tester, scale);
    await tapInDialog(tester, 'alert-send');
    await tapInDialog(tester, 'alert-cancel');
  }

  Future<void> leavesQueue(WidgetTester tester, AlertResult? result) async {
    queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
    if (result != null) queue.emit(FakeAlertQueue.keyOf(rideId), result);
    queue.setPending(<PendingAlert>[]);
    await pumpFrames(tester);
  }

  for (final (String percent, double scale) in _scales) {
    testWidgets('capture : confirmation sans réseau, bouton actif, texte à $percent %', (
      WidgetTester tester,
    ) async {
      await pumpOffline(tester, scale);
      expect(find.text(fr.alertOfflineQueuedReason), findsOneWidget);
      await _shoot(tester, '01-confirmation-sans-reseau-$percent');
    });

    testWidgets('capture : alerte en attente d\'envoi, texte à $percent %', (
      WidgetTester tester,
    ) async {
      await pumpOffline(tester, scale);
      await tapInDialog(tester, 'alert-send');
      expect(find.text(fr.alertQueuedTitle), findsOneWidget);
      expect(find.text(fr.alertSentTitle), findsNothing);
      await _shoot(tester, '02-alerte-en-attente-d-envoi-$percent');
    });

    testWidgets('capture : suivi, alerte en attente d\'envoi, texte à $percent %', (
      WidgetTester tester,
    ) async {
      await pumpKept(tester, scale);
      expect(find.byKey(const ValueKey<String>('alert-notice')), findsOneWidget);
      await _shoot(tester, '03-suivi-alerte-en-attente-$percent');
    });

    testWidgets('capture : suivi, alerte envoyée plus tard, texte à $percent %', (
      WidgetTester tester,
    ) async {
      await pumpKept(tester, scale);
      await leavesQueue(tester, const AlertSent());
      expect(find.text(fr.alertSentTitle), findsOneWidget);
      await _shoot(tester, '04-suivi-alerte-envoyee-plus-tard-$percent');
    });

    testWidgets('capture : suivi, alerte refusée (course terminée), texte à $percent %', (
      WidgetTester tester,
    ) async {
      await pumpKept(tester, scale);
      await leavesQueue(tester, const AlertRefused(AlertFailure.notActive));
      expect(find.text(fr.alertFailureNotActive), findsOneWidget);
      await _shoot(tester, '05-suivi-alerte-refusee-$percent');
    });

    testWidgets('capture : suivi, envoi non confirmé, texte à $percent %', (
      WidgetTester tester,
    ) async {
      await pumpKept(tester, scale);
      await leavesQueue(tester, null);
      expect(find.text(fr.alertStripUnconfirmed), findsOneWidget);
      await _shoot(tester, '06-suivi-envoi-non-confirme-$percent');
    });

    testWidgets('capture : suivi, alerte trop ancienne non envoyée, texte à $percent %', (
      WidgetTester tester,
    ) async {
      queue.expiredBefore = DateTime.utc(2026, 12, 19);
      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
      await pumpAlertTracking(
        tester,
        gateway: FakeAlertGateway(),
        queue: queue,
        textScale: scale,
      );
      expect(find.text(fr.alertFailureExpired), findsOneWidget);
      await _shoot(tester, '07-suivi-alerte-trop-ancienne-$percent');
    });
  }

  // Fin des fenêtres défilées au bas à 200 % : bouton, raison et « Retour au suivi » entiers.
  testWidgets('capture : confirmation sans réseau, texte à 200 %, défilée au bas', (
    WidgetTester tester,
  ) async {
    await pumpOffline(tester, 2);
    await scrollAlertDialogToBottom(tester);
    expect(fitsInFrame(tester, find.byKey(const ValueKey<String>('alert-send'))), isTrue);
    expect(fitsInFrame(tester, find.byKey(const ValueKey<String>('alert-cancel'))), isTrue);
    await _shoot(tester, '01-confirmation-sans-reseau-200-bas');
  });

  testWidgets('capture : alerte en attente d\'envoi, texte à 200 %, défilée au bas', (
    WidgetTester tester,
  ) async {
    await pumpOffline(tester, 2);
    await tapInDialog(tester, 'alert-send');
    await scrollAlertDialogToBottom(tester);
    expect(fitsInFrame(tester, find.byKey(const ValueKey<String>('alert-cancel'))), isTrue);
    await _shoot(tester, '02-alerte-en-attente-d-envoi-200-bas');
  });
}
