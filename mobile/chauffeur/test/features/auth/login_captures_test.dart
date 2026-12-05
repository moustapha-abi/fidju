import 'dart:async';
import 'dart:io';

import 'package:chauffeur/app.dart';
import 'package:chauffeur/features/auth/driver_login_controller.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import 'auth_fakes.dart';

/// Captures de l'écran « Connexion chauffeur » (téléphone en portrait, 360 × 800 dp).
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. La page de Keycloak n'existe pas dans un test : la zone blanche
/// reste vide à la place de la vue web, ce qui est annoncé dans la pull request.
const bool capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String folder = '../../../../../docs/design/captures/2026-11-22-mobile-connexion-chauffeur';

/// Racine du SDK Flutter : variable `FLUTTER_ROOT` (posée par `flutter test`, donc
/// aussi en CI), sinon dossier du `flutter` trouvé dans le PATH.
String flutterRoot() {
  final String? env = Platform.environment['FLUTTER_ROOT'];
  if (env != null && env.isNotEmpty) return env;
  for (final String dir in (Platform.environment['PATH'] ?? '').split(':')) {
    final File exe = File('$dir/flutter');
    if (dir.isNotEmpty && exe.existsSync()) return File(exe.resolveSymbolicLinksSync()).parent.parent.path;
  }
  throw StateError('SDK Flutter introuvable : définir FLUTTER_ROOT.');
}

Future<void> loadFonts() async {
  final FontLoader loader = FontLoader(FidjuTheme.fontFamily);
  for (final int weight in <int>[400, 500, 600, 700, 800]) {
    loader.addFont(Future<ByteData>.value(ByteData.sublistView(
      File('../shared/fonts/Outfit-$weight.ttf').readAsBytesSync(),
    )));
  }
  await loader.load();
  // Pictogrammes Material (rappels) : sinon des carrés vides dans les captures.
  final FontLoader icons = FontLoader('MaterialIcons')
    ..addFont(Future<ByteData>.value(ByteData.sublistView(
      File('${flutterRoot()}/bin/cache/artifacts/material_fonts/MaterialIcons-Regular.otf').readAsBytesSync(),
    )));
  await icons.load();
}

void main() {
  setUpAll(() async {
    DakarTime.ensureInitialized();
    if (capture) await loadFonts();
  });

  Future<ProviderContainer> pump(WidgetTester tester, AuthHarness harness, {double textScale = 1.0}) async {
    if (textScale != 1.0) {
      tester.platformDispatcher.textScaleFactorTestValue = textScale;
      addTearDown(tester.platformDispatcher.clearAllTestValues);
    }
    tester.view.devicePixelRatio = 1.0;
    tester.view.physicalSize = const Size(360, 800);
    addTearDown(tester.view.reset);
    final ProviderContainer container = ProviderContainer(overrides: <Override>[
      ...harness.overrides,
      sessionClockProvider.overrideWithValue(() => DateTime.utc(2026, 11, 22, 10, 42)),
    ]);
    addTearDown(container.dispose);
    await tester.pumpWidget(UncontrolledProviderScope(
      container: container,
      child: const RepaintBoundary(key: ValueKey('capture'), child: ChauffeurApp()),
    ));
    await tester.pumpAndSettle();
    return container;
  }

  Future<void> shoot(WidgetTester tester, String name) async {
    await tester.runAsync(() async {
      final BuildContext context = tester.element(find.byKey(const ValueKey('capture')));
      await precacheImage(
        const AssetImage('assets/logo/logo-fidju-complet.png', package: 'fidju_shared'),
        context,
      );
    });
    await tester.pump();
    expect(tester.takeException(), isNull);
    await expectLater(find.byKey(const ValueKey('capture')), matchesGoldenFile('$folder/$name.png'));
  }

  Uri returnWith(ProviderContainer c, {String? state}) {
    final Uri url = c.read(driverLoginControllerProvider).requireValue.authorizationUrl!;
    return Uri.parse('sn.fidju.chauffeur:/retour-test?code=c&state=${state ?? url.queryParameters['state']}');
  }

  testWidgets('capture connexion repos', (tester) async {
    await pump(tester, AuthHarness());
    await shoot(tester, 'connexion-repos');
  }, skip: !capture);

  testWidgets('capture connexion en cours', (tester) async {
    final AuthHarness h = AuthHarness();
    h.exchanger.gate = Completer<void>();
    final ProviderContainer c = await pump(tester, h);
    h.webView.params!.onReturn(returnWith(c));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    await shoot(tester, 'connexion-en-cours');
    h.exchanger.gate!.complete();
    await tester.pumpAndSettle();
  }, skip: !capture);

  testWidgets('capture connexion echec', (tester) async {
    final AuthHarness h = AuthHarness();
    final ProviderContainer c = await pump(tester, h);
    h.webView.params!.onReturn(returnWith(c, state: 'autre'));
    await tester.pumpAndSettle();
    await shoot(tester, 'connexion-echec');
  }, skip: !capture);

  testWidgets('capture connexion sans reseau', (tester) async {
    await pump(tester, AuthHarness(online: false));
    await shoot(tester, 'connexion-sans-reseau');
  }, skip: !capture);

  testWidgets('capture connexion texte a 130 %', (tester) async {
    await pump(tester, AuthHarness(), textScale: 1.3);
    expect(MediaQuery.textScalerOf(tester.element(find.byKey(const ValueKey('capture')))).scale(10), closeTo(13, 0.001));
    // La zone de la page de Keycloak garde au moins 300 dp de haut.
    expect(tester.getSize(find.byKey(const ValueKey('vue-web-remplacee'))).height, greaterThanOrEqualTo(300));
    await shoot(tester, 'connexion-texte-130');
  }, skip: !capture);

  testWidgets('capture connexion sans reseau texte a 130 %', (tester) async {
    await pump(tester, AuthHarness(online: false), textScale: 1.3);
    expect(MediaQuery.textScalerOf(tester.element(find.byKey(const ValueKey('capture')))).scale(10), closeTo(13, 0.001));
    await shoot(tester, 'connexion-sans-reseau-texte-130');
  }, skip: !capture);
}
