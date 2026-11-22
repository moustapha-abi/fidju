import 'package:chauffeur/app.dart';
import 'package:chauffeur/app_router.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';

/// Tablette en paysage, aux dimensions de la maquette (1180 × 820).
void useLandscapeTablet(WidgetTester tester) {
  tester.view.devicePixelRatio = 1.0;
  tester.view.physicalSize = const Size(1180, 820);
  addTearDown(tester.view.reset);
}

void main() {
  final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));
  final AppLocalizations wo = lookupAppLocalizations(const Locale('wo'));

  Future<ProviderContainer> pumpApp(WidgetTester tester) async {
    final ProviderContainer container = ProviderContainer();
    addTearDown(container.dispose);
    await tester.pumpWidget(UncontrolledProviderScope(
      container: container,
      child: const ChauffeurApp(),
    ));
    await tester.pumpAndSettle();
    return container;
  }

  testWidgets("sur une tablette en paysage, l'accueil s'affiche en français", (
    WidgetTester tester,
  ) async {
    useLandscapeTablet(tester);
    tester.platformDispatcher.localesTestValue = const <Locale>[Locale('en', 'US')];
    addTearDown(tester.platformDispatcher.clearLocalesTestValue);

    await pumpApp(tester);

    expect(find.text(fr.appTitle), findsOneWidget);
    expect(find.text(fr.homeTagline), findsOneWidget);
    expect(find.text(fr.homeStatus), findsOneWidget);
    expect(fr.currentLanguage, 'Langue\u00a0: français');
    expect(find.text('Langue\u00a0: français'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets("sur un appareil en wolof, l'accueil reste en français (ADR 0057)", (
    WidgetTester tester,
  ) async {
    useLandscapeTablet(tester);
    tester.platformDispatcher.localesTestValue = const <Locale>[Locale('wo')];
    addTearDown(tester.platformDispatcher.clearLocalesTestValue);

    await pumpApp(tester);

    expect(find.text(fr.homeTagline), findsOneWidget);
    expect(find.text(wo.homeTagline), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets("une adresse non déclarée ramène à l'accueil", (WidgetTester tester) async {
    useLandscapeTablet(tester);
    final ProviderContainer container = await pumpApp(tester);

    container.read(appRouterProvider).go('/adresse-inconnue');
    await tester.pumpAndSettle();

    expect(find.text(fr.homeTagline), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  test("le routeur déclare la seule route « / » et ignore les liens du système", () {
    final ProviderContainer container = ProviderContainer();
    addTearDown(container.dispose);
    final GoRouter router = container.read(appRouterProvider);

    expect(router.routeInformationProvider.value.uri.toString(), '/');
    expect(router.configuration.routes, hasLength(1));
  });

  test('les textes wolof sont tous renseignés', () {
    expect(wo.appTitle, isNot(fr.appTitle));
    expect(wo.homeTagline, isNot(fr.homeTagline));
    expect(wo.homeStatus, isNot(fr.homeStatus));
    expect(wo.currentLanguage, isNot(fr.currentLanguage));
  });
}
