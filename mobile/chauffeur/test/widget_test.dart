import 'package:chauffeur/app.dart';
import 'package:chauffeur/app_router.dart';
import 'package:chauffeur/home/home_screen.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';

import 'features/auth/auth_fakes.dart';

/// Téléphone en portrait, au gabarit de référence de la charte (360 × 800 dp).
void usePhonePortrait(WidgetTester tester) {
  tester.view.devicePixelRatio = 1.0;
  tester.view.physicalSize = const Size(360, 800);
  addTearDown(tester.view.reset);
}

void main() {
  final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

  /// Application complète avec une session ouverte, sans stockage ni réseau réels.
  Future<ProviderContainer> pumpApp(WidgetTester tester) async {
    final AuthHarness harness = AuthHarness(session: signedInState());
    final ProviderContainer container = ProviderContainer(overrides: harness.overrides);
    addTearDown(container.dispose);
    await tester.pumpWidget(UncontrolledProviderScope(
      container: container,
      child: const ChauffeurApp(),
    ));
    await tester.pumpAndSettle();
    return container;
  }

  testWidgets("sur un téléphone en portrait, l'accueil s'affiche en français", (
    WidgetTester tester,
  ) async {
    usePhonePortrait(tester);
    tester.platformDispatcher.localesTestValue = const <Locale>[Locale('en', 'US')];
    addTearDown(tester.platformDispatcher.clearLocalesTestValue);

    await pumpApp(tester);

    expect(find.text(fr.appTitle), findsOneWidget);
    expect(find.text(fr.homeTagline), findsOneWidget);
    expect(find.text(fr.homeStatus), findsOneWidget);
    expect(find.textContaining('Langue'), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets("l'accueil s'affiche sans débordement à 130 % de taille de texte", (
    WidgetTester tester,
  ) async {
    usePhonePortrait(tester);
    await tester.pumpWidget(MaterialApp(
      theme: FidjuTheme.light(tablet: true),
      locale: const Locale('fr'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      builder: (BuildContext context, Widget? child) => MediaQuery(
        data: MediaQuery.of(context).copyWith(textScaler: const TextScaler.linear(1.3)),
        child: child!,
      ),
      home: const HomeScreen(),
    ));
    await tester.pumpAndSettle();

    expect(find.text(fr.homeStatus), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets("l'app impose le profil « grandes tailles » de la charte (ADR 0058)", (
    WidgetTester tester,
  ) async {
    usePhonePortrait(tester);
    await pumpApp(tester);

    final BuildContext context = tester.element(find.text(fr.homeStatus));
    expect(Theme.of(context).extension<FidjuLayoutProfile>()?.large, isTrue);
    expect(FidjuMetrics.touchTarget(context), 64);
    expect(FidjuMetrics.buttonHeight(context), 72);
  });

  testWidgets('les coins arrondis du panneau noir se détachent sur le jaune', (
    WidgetTester tester,
  ) async {
    usePhonePortrait(tester);
    await pumpApp(tester);

    expect(tester.widget<Scaffold>(find.byType(Scaffold)).backgroundColor, FidjuColors.yellow);
    final Rect panel = tester.getRect(find.byKey(blackPanelKey));
    expect(panel.bottom, 800, reason: "le panneau noir va jusqu'en bas de l'écran");
  });

  test('les textes affichés disent « téléphone », jamais « tablette » (ADR 0058)', () {
    expect(fr.homeTagline.toLowerCase(), contains('téléphone'));
    expect(fr.homeTagline.toLowerCase(), isNot(contains('tablette')));
  });

  testWidgets("sur un appareil en wolof, l'accueil reste en français (ADR 0057)", (
    WidgetTester tester,
  ) async {
    usePhonePortrait(tester);
    tester.platformDispatcher.localesTestValue = const <Locale>[Locale('wo')];
    addTearDown(tester.platformDispatcher.clearLocalesTestValue);

    await pumpApp(tester);

    expect(find.text(fr.homeTagline), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets("une adresse non déclarée ramène à l'accueil", (WidgetTester tester) async {
    usePhonePortrait(tester);
    final ProviderContainer container = await pumpApp(tester);

    container.read(appRouterProvider).go('/adresse-inconnue');
    await tester.pumpAndSettle();

    expect(find.text(fr.homeTagline), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  test("le routeur déclare « / » et « /connexion » et ignore les liens du système", () {
    final ProviderContainer container = ProviderContainer(
      overrides: AuthHarness(session: signedInState()).overrides,
    );
    addTearDown(container.dispose);
    final GoRouter router = container.read(appRouterProvider);

    expect(router.routeInformationProvider.value.uri.toString(), '/');
    expect(router.configuration.routes, hasLength(2));
  });

  test('français seul : aucune autre langue déclarée (ADR 0057)', () {
    expect(AppLocalizations.supportedLocales, const <Locale>[Locale('fr')]);
  });
}
