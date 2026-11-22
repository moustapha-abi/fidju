import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';
import 'package:passager/app.dart';
import 'package:passager/app_router.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

void main() {
  final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));
  final AppLocalizations wo = lookupAppLocalizations(const Locale('wo'));

  Future<ProviderContainer> pumpApp(WidgetTester tester) async {
    final ProviderContainer container = ProviderContainer();
    addTearDown(container.dispose);
    await tester.pumpWidget(UncontrolledProviderScope(
      container: container,
      child: const PassagerApp(),
    ));
    await tester.pumpAndSettle();
    return container;
  }

  testWidgets("sur un appareil dans une autre langue, l'accueil s'affiche en français", (
    WidgetTester tester,
  ) async {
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
    tester.platformDispatcher.localesTestValue = const <Locale>[Locale('wo')];
    addTearDown(tester.platformDispatcher.clearLocalesTestValue);

    await pumpApp(tester);

    expect(find.text(fr.homeTagline), findsOneWidget);
    expect(find.text(wo.homeTagline), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets("une adresse non déclarée ramène à l'accueil", (WidgetTester tester) async {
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
    expect(wo.appTitle, isNotEmpty);
    expect(wo.homeTagline, isNot(fr.homeTagline));
    expect(wo.homeStatus, isNot(fr.homeStatus));
    expect(wo.currentLanguage, isNot(fr.currentLanguage));
  });
}
