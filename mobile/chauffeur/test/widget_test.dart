import 'package:chauffeur/app.dart';
import 'package:chauffeur/app_router.dart';
import 'package:chauffeur/features/auth/session_gate.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/closed_recap.dart';
import 'package:chauffeur/features/service/service_screen.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';

import 'features/auth/auth_fakes.dart';
import 'features/service/service_fakes.dart';

void main() {
  setUpAll(DakarTime.ensureInitialized);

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

  testWidgets("sur un téléphone en portrait, la route « / » montre l'écran de service en français", (
    WidgetTester tester,
  ) async {
    usePhonePortrait(tester);
    tester.platformDispatcher.localesTestValue = const <Locale>[Locale('en', 'US')];
    addTearDown(tester.platformDispatcher.clearLocalesTestValue);

    await pumpApp(tester);

    expect(find.byType(SessionGate), findsOneWidget);
    expect(find.byType(ServiceScreen), findsOneWidget);
    expect(find.text(fr.serviceOffDutyTitle), findsOneWidget);
    expect(find.text(fr.serviceStart), findsOneWidget);
    expect(find.textContaining('Langue'), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets("l'écran de service s'affiche sans débordement à 130 % de taille de texte", (
    WidgetTester tester,
  ) async {
    await pumpService(tester, FakeShiftGateway(), textScale: 1.3);

    expect(find.text(fr.serviceOffDutyTitle), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets("l'app impose le profil « grandes tailles » de la charte (ADR 0058)", (
    WidgetTester tester,
  ) async {
    usePhonePortrait(tester);
    await pumpApp(tester);

    final BuildContext context = tester.element(find.text(fr.serviceOffDutyTitle));
    expect(Theme.of(context).extension<FidjuLayoutProfile>()?.large, isTrue);
    expect(FidjuMetrics.touchTarget(context), 64);
    expect(FidjuMetrics.buttonHeight(context), 72);
  });

  test('les textes affichés disent « téléphone », jamais « tablette » (ADR 0058)', () {
    expect(fr.serviceOffDutyHint.toLowerCase(), isNot(contains('tablette')));
    expect(fr.closeQueuedText.toLowerCase(), isNot(contains('tablette')));
    expect(fr.closeSignedOutHint.toLowerCase(), contains('téléphone'));
    expect(fr.closeSigningOut.toLowerCase(), contains('téléphone'));
  });

  testWidgets("sur un appareil en wolof, l'écran de service reste en français (ADR 0057)", (
    WidgetTester tester,
  ) async {
    usePhonePortrait(tester);
    tester.platformDispatcher.localesTestValue = const <Locale>[Locale('wo')];
    addTearDown(tester.platformDispatcher.clearLocalesTestValue);

    await pumpApp(tester);

    expect(find.text(fr.serviceOffDutyTitle), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets("une adresse non déclarée ramène à l'écran de service", (WidgetTester tester) async {
    usePhonePortrait(tester);
    final ProviderContainer container = await pumpApp(tester);

    container.read(appRouterProvider).go('/adresse-inconnue');
    await tester.pumpAndSettle();

    expect(find.byType(ServiceScreen), findsOneWidget);
    expect(find.text(fr.serviceOffDutyTitle), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  test("le routeur déclare « / », « /connexion » et les deux écrans de fin de session, et ignore les liens du système", () {
    final ProviderContainer container = ProviderContainer(
      overrides: AuthHarness(session: signedInState()).overrides,
    );
    addTearDown(container.dispose);
    final GoRouter router = container.read(appRouterProvider);

    expect(router.routeInformationProvider.value.uri.toString(), '/');
    expect(router.configuration.routes, hasLength(4));
  });

  testWidgets('le récapitulatif d’un service fermé passe avant la connexion et disparaît à la connexion suivante', (
    WidgetTester tester,
  ) async {
    usePhonePortrait(tester);
    final AuthHarness harness = AuthHarness();
    final ProviderContainer container = ProviderContainer(
      overrides: <Override>[
        ...harness.overrides,
        driverSignOutProvider.overrideWithValue(() async {}),
      ],
    );
    addTearDown(container.dispose);
    await tester.pumpWidget(UncontrolledProviderScope(container: container, child: const ChauffeurApp()));
    await tester.pumpAndSettle();

    await container.read(closedRecapProvider.notifier).begin(ClosedRecap(summary: demoSummary()));
    await tester.pumpAndSettle();
    expect(find.text(fr.closeRecapTitle), findsOneWidget);
    expect(find.text(fr.closeSignedOutHint), findsOneWidget);

    await container.read(sessionControllerProvider.notifier).signIn(grantFor(driverJwt()));
    await tester.pumpAndSettle();

    expect(container.read(closedRecapProvider), isNull);
    expect(find.text(fr.closeRecapTitle), findsNothing);
  });

  test('français seul : aucune autre langue déclarée (ADR 0057)', () {
    expect(AppLocalizations.supportedLocales, const <Locale>[Locale('fr')]);
  });
}
