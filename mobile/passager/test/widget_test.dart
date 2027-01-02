import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';
import 'package:passager/app.dart';
import 'package:passager/app_router.dart';
import 'package:passager/features/auth/return_location.dart';
import 'package:passager/features/receipt/receipt_controller.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import 'support/auth_fakes.dart';

void main() {
  final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

  ProviderContainer newContainer(MemoryTokenStore store) {
    final ProviderContainer container = ProviderContainer(
      overrides: [tokenStoreProvider.overrideWithValue(store)],
    );
    addTearDown(container.dispose);
    return container;
  }

  Future<ProviderContainer> pumpApp(WidgetTester tester) async {
    final ProviderContainer container = newContainer(MemoryTokenStore());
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

    expect(find.bySemanticsLabel(fr.homeLogoLabel), findsOneWidget);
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
    expect(tester.takeException(), isNull);
  });

  testWidgets("une adresse non déclarée ramène à l'accueil", (WidgetTester tester) async {
    final ProviderContainer container = await pumpApp(tester);

    container.read(appRouterProvider).go('/adresse-inconnue');
    await tester.pumpAndSettle();

    expect(find.text(fr.homeTagline), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  test("le routeur déclare « / », « /destination », « /prix », « /suivi », « /suivi/annulation », « /suivi/partage », « /mes-courses », le compte, sa suppression et la connexion, et ignore les liens du système", () {
    final ProviderContainer container = ProviderContainer();
    addTearDown(container.dispose);
    final GoRouter router = container.read(appRouterProvider);

    expect(router.routeInformationProvider.value.uri.toString(), '/');
    expect(router.configuration.routes, hasLength(10));
  });

  testWidgets("la route de connexion s'ouvre sans session, l'accueil reste accessible", (
    WidgetTester tester,
  ) async {
    final ProviderContainer container = await pumpApp(tester);

    container.read(appRouterProvider).go('$loginLocation?$loginReturnParameter=%2F');
    await tester.pumpAndSettle();
    expect(find.text(fr.loginPhoneTitle), findsOneWidget);

    container.read(appRouterProvider).go('/');
    await tester.pumpAndSettle();
    expect(find.text(fr.homeTagline), findsOneWidget);
  });

  testWidgets(
    "pendant la lecture de la session au démarrage : écran d'attente neutre, aucun contenu local",
    (WidgetTester tester) async {
      final MemoryTokenStore store = MemoryTokenStore()..readGate = Completer<void>();
      final ProviderContainer container = newContainer(store);
      await tester.pumpWidget(UncontrolledProviderScope(
        container: container,
        child: const PassagerApp(),
      ));
      await tester.pump(const Duration(milliseconds: 100));

      expect(find.text(fr.startupLoading), findsOneWidget);
      expect(find.text(fr.homeTagline), findsNothing);
      expect(find.text(fr.homeStatus), findsNothing);

      store.readGate!.complete();
      await tester.pumpAndSettle();

      expect(find.text(fr.startupLoading), findsNothing);
      expect(find.text(fr.homeTagline), findsOneWidget);
    },
  );

  testWidgets('la racine de l\'app garde l\'effacement du reçu (L1-PAY-04)', (
    WidgetTester tester,
  ) async {
    final ProviderContainer container = await pumpApp(tester);

    expect(container.exists(receiptSessionGuardProvider), isTrue);
  });

  test('français seul : aucune autre langue déclarée (ADR 0057)', () {
    expect(AppLocalizations.supportedLocales, const <Locale>[Locale('fr')]);
  });
}
