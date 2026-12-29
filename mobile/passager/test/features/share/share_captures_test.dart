import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/share/share_gateway.dart';

import '../../support/capture_fonts.dart';
import '../ride/destination/support.dart' show captureFrameKey;
import 'share_fakes.dart';

/// Captures du partage du trajet (L1-RID-04), 360 × 800 dp, aux numéros de
/// la maquette (`docs/design/captures/2026-12-28-partage-trajet/app/`).
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/features/share/share_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String _folder = '../../../../../docs/design/captures/2026-12-29-passager-partage-trajet-app';

Future<void> _shoot(WidgetTester tester, String name) async {
  expect(tester.takeException(), isNull);
  if (!_capture) return;
  await tester.runAsync(() async {
    final BuildContext context = tester.element(find.byType(Navigator).first);
    await precacheImage(
      const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
      context,
    );
  });
  await tester.pump(const Duration(milliseconds: 300));
  await expectLater(find.byKey(captureFrameKey), matchesGoldenFile('$_folder/$name.png'));
}

void main() {
  setUpAll(loadCaptureFonts);

  for (final (double scale, String suffix) in <(double, String)>[(1, '100'), (2, '200')]) {
    group('texte $suffix %', () {
      late FakeShareGateway gateway;
      setUp(() => gateway = FakeShareGateway());

      Future<void> pump(WidgetTester tester, {FakeNetworkStatus? network, String? status}) =>
          pumpShareTracking(
            tester,
            gateway: gateway,
            network: network,
            status: status ?? 'ACCEPTEE',
            textScale: scale,
          );

      testWidgets('suivi', (WidgetTester tester) async {
        await pump(tester);
        await _shoot(tester, '01-suivi-acceptee-$suffix');
      });

      testWidgets('choix', (WidgetTester tester) async {
        await pump(tester);
        await tapKey(tester, shareDoorKey);
        await _shoot(tester, '04-choix-$suffix');
      });

      testWidgets('choix, bas de l\'écran', (WidgetTester tester) async {
        if (scale == 1) return;
        await pump(tester);
        await tapKey(tester, shareDoorKey);
        await tester.ensureVisible(find.byKey(withAppKey));
        await tester.pump();
        await _shoot(tester, '04-choix-$suffix-bas');
      });

      for (final (ShareResult answer, String file) in <(ShareResult, String)>[
        (const ShareServerError(), '06-choix-erreur'),
        (const ShareRateLimited(), '07-choix-trop-de-demandes'),
      ]) {
        testWidgets(file, (WidgetTester tester) async {
          gateway.linkAnswer = () => answer;
          await pump(tester);
          await tapKey(tester, shareDoorKey);
          await tapKey(tester, withAppKey);
          await _shoot(tester, '$file-$suffix');
        });
      }

      testWidgets('préparation du lien', (WidgetTester tester) async {
        gateway.gate = Completer<void>();
        await pump(tester);
        await tapKey(tester, shareDoorKey);
        await tapKey(tester, withAppKey);
        await _shoot(tester, '08-preparation-du-lien-$suffix');
        gateway.gate!.complete();
        await pumpFrames(tester);
      });

      testWidgets('choix sans réseau', (WidgetTester tester) async {
        await pump(tester, network: FakeNetworkStatus()..online = false);
        await tapKey(tester, shareDoorKey);
        await _shoot(tester, '05-choix-sans-reseau-$suffix');
      });

      testWidgets('numéro vide', (WidgetTester tester) async {
        await pump(tester);
        await openNumber(tester, phone: null);
        await _shoot(tester, '10-numero-vide-$suffix');
      });

      testWidgets('numéro saisi', (WidgetTester tester) async {
        await pump(tester);
        await openNumber(tester);
        await _shoot(tester, '11-numero-saisi-$suffix');
      });

      testWidgets('envoi en cours', (WidgetTester tester) async {
        gateway.gate = Completer<void>();
        await pump(tester);
        await openNumber(tester);
        await tapKey(tester, sendKey);
        await _shoot(tester, '13-envoi-en-cours-$suffix');
        gateway.gate!.complete();
        await pumpFrames(tester);
      });

      for (final (ShareResult answer, String file) in <(ShareResult, String)>[
        (const ShareInvalidPhone(), '12-numero-non-valable'),
        (const ShareServerError(), '15-erreur-serveur'),
        (const ShareUnconfirmed(), '16-reponse-non-recue'),
        (const ShareRateLimited(), '17-trop-de-demandes'),
        (const ShareCreated(smsSent: true, url: linkUrl), '18-sms-envoye'),
        (const ShareCreated(smsSent: false, url: linkUrl), '19-sms-non-parti'),
        (const ShareRideNotActive(), '20-course-plus-en-cours'),
      ]) {
        testWidgets(file, (WidgetTester tester) async {
          gateway.answer = () => answer;
          await pump(tester);
          await openNumber(tester);
          await tapKey(tester, sendKey);
          await _shoot(tester, '$file-$suffix');
        });
      }

      testWidgets('réessai en échec', (WidgetTester tester) async {
        gateway.answer = () => const ShareUnconfirmed();
        await pump(tester);
        await openNumber(tester);
        await tapKey(tester, sendKey);
        gateway.answer = () => const ShareServerError();
        await tapKey(tester, sendKey);
        await _shoot(tester, '16b-reessai-en-echec-$suffix');
      });
    });
  }
}
