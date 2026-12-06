import 'package:chauffeur/app_router.dart';
import 'package:chauffeur/features/session/session_end_screens.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeNetworkStatus;
import '../ride/ride_captures_test.dart' show capture, loadFonts;

/// Captures des écrans « Votre session a expiré » et « Ce téléphone est désactivé »
/// (téléphone en portrait, 360 × 800 dp, sans bandeau de débogage, données fictives).
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. « Téléphone désactivé » ne montre ni tricycle ni numéro de téléphone :
/// l'app ne les connaît pas à ce stade.
const String folder = '../../../../../docs/design/captures/2026-12-06-chauffeur-session-expiree';

void main() {
  setUpAll(() async {
    if (capture) await loadFonts();
  });

  const Key boundary = ValueKey<String>('capture');

  Future<void> pump(
    WidgetTester tester,
    Widget screen, {
    bool online = true,
    double textScale = 1.0,
  }) async {
    tester.view.devicePixelRatio = 1.0;
    tester.view.physicalSize = const Size(360, 800);
    addTearDown(tester.view.reset);
    await tester.pumpWidget(
      ProviderScope(
        overrides: <Override>[networkStatusProvider.overrideWithValue(FakeNetworkStatus()..online = online)],
        child: RepaintBoundary(
          key: boundary,
          child: MaterialApp(
            debugShowCheckedModeBanner: false,
            theme: FidjuTheme.light(tablet: true),
            locale: const Locale('fr'),
            supportedLocales: AppLocalizations.supportedLocales,
            localizationsDelegates: AppLocalizations.localizationsDelegates,
            builder: (BuildContext context, Widget? child) => MediaQuery(
              data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(textScale)),
              child: child!,
            ),
            home: screen,
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
  }

  Future<void> shoot(WidgetTester tester, String name) async {
    await tester.runAsync(() async {
      final BuildContext context = tester.element(find.byKey(boundary));
      await precacheImage(
        const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
        context,
      );
    });
    await tester.pump();
    expect(tester.takeException(), isNull);
    await expectLater(find.byKey(boundary), matchesGoldenFile('$folder/$name.png'));
  }

  const Widget expired = SessionExpiredScreen(signInLocation: signInLocation);

  testWidgets('capture session expiree', (tester) async {
    await pump(tester, expired);
    await shoot(tester, '01-session-expiree');
  }, skip: !capture);

  testWidgets('capture session expiree sans reseau', (tester) async {
    await pump(tester, expired, online: false);
    await shoot(tester, '02-session-expiree-sans-reseau');
  }, skip: !capture);

  testWidgets('capture session expiree texte 130', (tester) async {
    await pump(tester, expired, online: false, textScale: 1.3);
    await shoot(tester, '03-session-expiree-sans-reseau-texte-130');
  }, skip: !capture);

  testWidgets('capture telephone desactive', (tester) async {
    await pump(tester, const DeviceDisabledScreen());
    await shoot(tester, '04-telephone-desactive');
  }, skip: !capture);

  testWidgets('capture telephone desactive texte 130', (tester) async {
    await pump(tester, const DeviceDisabledScreen(), textScale: 1.3);
    await shoot(tester, '05-telephone-desactive-texte-130');
  }, skip: !capture);
}
