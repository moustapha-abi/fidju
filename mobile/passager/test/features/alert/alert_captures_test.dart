import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/alert/alert_gateway.dart';
import 'package:passager/features/alert/alert_models.dart';
import 'package:passager/features/alert/alert_sent_screen.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../../support/capture_fonts.dart';
import '../ride/destination/support.dart' show captureFrameKey;
import 'alert_fakes.dart';

/// Captures de l'alerte de sécurité du passager (L1-SAF-01, partie mobile passager 1),
/// golden tests au format de référence 360 × 800 dp, à 100 % et à 200 % de texte.
///
/// Sans option, chaque test vérifie seulement que l'état s'affiche sans erreur. Pour
/// produire les PNG de `docs/design/captures/` (vraies polices, vraies icônes) :
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/features/alert/alert_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String _folder = '../../../../../docs/design/captures/2026-12-15-passager-alerte-securite';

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
  setUpAll(() async {
    // Vraie police même sans capture : les mesures « atteignable au bas » portent sur la
    // vraie mise en page (Ahem, la police des tests, est bien plus large qu'Outfit).
    await loadCaptureFonts();
  });

  for (final (String percent, double scale) in _scales) {
    testWidgets('capture : suivi avec le bouton Alerte, texte à $percent %', (
      WidgetTester tester,
    ) async {
      await pumpAlertTracking(tester, gateway: FakeAlertGateway(), textScale: scale);
      // Défilé jusqu'en bas : le bouton se montre entier, jamais coupé par le cadre.
      await scrollTrackingToBottom(tester);
      expect(find.text(fr.alertButton), findsOneWidget);
      expect(fitsInFrame(tester, find.byKey(alertButtonKey)), isTrue);
      await _shoot(tester, '01-suivi-bouton-alerte-$percent');
    });

    testWidgets('capture : confirmation, texte à $percent %', (WidgetTester tester) async {
      await pumpAlertTracking(tester, gateway: FakeAlertGateway(), textScale: scale);
      await openAlert(tester);
      expect(find.text(fr.alertConfirmTitle), findsOneWidget);
      await _shoot(tester, '02-confirmation-$percent');
    });

    testWidgets('capture : confirmation sans réseau, texte à $percent %', (
      WidgetTester tester,
    ) async {
      await pumpAlertTracking(
        tester,
        gateway: FakeAlertGateway(),
        network: FakeNetworkStatus()..online = false,
        textScale: scale,
      );
      await openAlert(tester);
      expect(find.text(fr.alertOfflineReason), findsOneWidget);
      await _shoot(tester, '03-confirmation-sans-reseau-$percent');
    });

    testWidgets('capture : alerte envoyée, texte à $percent %', (WidgetTester tester) async {
      await pumpAlertTracking(tester, gateway: FakeAlertGateway(), textScale: scale);
      await openAlert(tester);
      await tapInDialog(tester, 'alert-send');
      expect(find.byType(AlertSentScreen), findsOneWidget);
      await _shoot(tester, '04-alerte-envoyee-$percent');
    });

    testWidgets('capture : refus 409, course plus en cours, texte à $percent %', (
      WidgetTester tester,
    ) async {
      final FakeAlertGateway gateway = FakeAlertGateway()
        ..answer = () => const AlertRefused(AlertFailure.notActive);
      await pumpAlertTracking(tester, gateway: gateway, textScale: scale);
      await openAlert(tester);
      await tapInDialog(tester, 'alert-send');
      expect(find.text(fr.alertFailureNotActive), findsOneWidget);
      await _shoot(tester, '05-refus-409-$percent');
    });
  }

  // Fin de la fenêtre défilée au bas à 200 % : bouton d'envoi, raison et « Annuler »
  // entiers (les captures 02 et 03 montrent le haut de la fenêtre).
  testWidgets('capture : confirmation, texte à 200 %, défilée au bas', (WidgetTester tester) async {
    await pumpAlertTracking(tester, gateway: FakeAlertGateway(), textScale: 2);
    await openAlert(tester);
    await scrollAlertDialogToBottom(tester);
    expect(fitsInFrame(tester, find.byKey(const ValueKey<String>('alert-send'))), isTrue);
    expect(fitsInFrame(tester, find.byKey(const ValueKey<String>('alert-cancel'))), isTrue);
    await _shoot(tester, '02-confirmation-200-bas');
  });

  testWidgets('capture : confirmation sans réseau, texte à 200 %, défilée au bas', (
    WidgetTester tester,
  ) async {
    await pumpAlertTracking(
      tester,
      gateway: FakeAlertGateway(),
      network: FakeNetworkStatus()..online = false,
      textScale: 2,
    );
    await openAlert(tester);
    await scrollAlertDialogToBottom(tester);
    expect(fitsInFrame(tester, find.byKey(const ValueKey<String>('alert-send'))), isTrue);
    expect(fitsInFrame(tester, find.text(fr.alertOfflineReason)), isTrue);
    expect(fitsInFrame(tester, find.byKey(const ValueKey<String>('alert-cancel'))), isTrue);
    await _shoot(tester, '03-confirmation-sans-reseau-200-bas');
  });
}
