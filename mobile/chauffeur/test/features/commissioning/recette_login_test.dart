import 'package:chauffeur/app.dart';
import 'package:chauffeur/app_router.dart';
import 'package:chauffeur/features/auth/auth_providers.dart';
import 'package:chauffeur/features/auth/driver_login_controller.dart';
import 'package:chauffeur/features/auth/driver_login_failure.dart';
import 'package:chauffeur/features/auth/driver_login_screen.dart';
import 'package:chauffeur/features/commissioning/commissioning_screens.dart';
import 'package:chauffeur/features/commissioning/commissioning_store.dart';
import 'package:chauffeur/features/commissioning/commissioning_widgets.dart';
import 'package:chauffeur/features/commissioning/recette_door.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../auth/auth_fakes.dart';
import 'commissioning_fakes.dart';

void main() {
  final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));
  late MemorySecureStore store;
  late FakeKeySource keys;

  setUpAll(DakarTime.ensureInitialized);

  setUp(() async {
    store = MemorySecureStore();
    keys = FakeKeySource(fakeKey(1));
    // Téléphone déjà mis en service.
    await CommissioningStore(store).lock(clientId: fakeClientId, fingerprint: keys.current.fingerprint);
  });

  void usePhone(WidgetTester tester, {double scale = 1}) {
    tester.view.devicePixelRatio = 1.0;
    tester.view.physicalSize = const Size(360, 800);
    tester.platformDispatcher.textScaleFactorTestValue = scale;
    addTearDown(tester.view.reset);
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  }

  Future<ProviderContainer> pumpApp(
    WidgetTester tester,
    AuthHarness harness, {
    bool recette = true,
    List<Override> extra = const <Override>[],
  }) async {
    final ProviderContainer container = ProviderContainer(
      overrides: <Override>[
        ...harness.overrides,
        ...commissioningOverrides(store, keys, recette: recette),
        sessionClockProvider.overrideWithValue(() => DateTime.utc(2026, 11, 22, 10, 42)),
        ...extra,
      ],
    );
    addTearDown(container.dispose);
    await tester.pumpWidget(UncontrolledProviderScope(container: container, child: const ChauffeurApp()));
    await tester.pumpAndSettle();
    return container;
  }

  group('compilation de recette', () {
    testWidgets('bande « Recette · téléphone de test » et porte « Identifiant et clé » sur la connexion', (tester) async {
      usePhone(tester);
      await pumpApp(tester, AuthHarness());

      expect(find.byType(DriverLoginScreen), findsOneWidget);
      expect(find.byType(RecetteBand), findsOneWidget);
      expect(find.text(fr.commissioningBand.toUpperCase()), findsOneWidget);
      expect(find.byType(RecetteDoor), findsOneWidget);
      expect(find.text(fr.commissioningDoor), findsOneWidget);
      // La porte est native : hors de la zone de la page de Keycloak (la vue web est remplacée dans les tests).
      expect(
        find.descendant(of: find.byKey(const ValueKey('vue-web-remplacee')), matching: find.byType(RecetteDoor)),
        findsNothing,
      );
      expect(tester.takeException(), isNull);
    });

    testWidgets('la porte reste visible sans réseau', (tester) async {
      usePhone(tester);
      await pumpApp(tester, AuthHarness(online: false));

      expect(find.text(fr.loginNoNetworkTitle), findsOneWidget);
      expect(find.text(fr.commissioningDoor), findsOneWidget);
    });

    testWidgets('la porte reste visible quand la connexion est refusée, avec la ligne « Recette »', (tester) async {
      usePhone(tester);
      final AuthHarness h = AuthHarness();
      final ProviderContainer c = await pumpApp(tester, h);
      final Uri url = c.read(driverLoginControllerProvider).requireValue.authorizationUrl!;
      h.exchanger.failWith = const DriverLoginException(DriverLoginFailure.serverError);
      h.webView.params!.onReturn(Uri.parse('sn.fidju.chauffeur:/retour-test?code=c&state=${url.queryParameters['state']}'));
      await tester.pumpAndSettle();

      expect(find.text(fr.loginServerError), findsOneWidget);
      expect(find.text(fr.commissioningLoginRefused), findsOneWidget);
      expect(find.text(fr.commissioningDoor), findsOneWidget);
    });

    testWidgets('la porte ouvre « Clé du téléphone » : identifiant verrouillé, aucune saisie ; « Aller à la connexion » ramène', (tester) async {
      usePhone(tester);
      await pumpApp(tester, AuthHarness());

      await tester.tap(find.text(fr.commissioningDoor));
      await tester.pumpAndSettle();

      expect(find.byType(CommissioningKeyScreen), findsOneWidget);
      expect(find.text(fr.commissioningKeyTitle), findsOneWidget);
      expect(find.text(fr.commissioningEnrolIf), findsOneWidget);
      expect(find.textContaining('00000000-0000-4000-8000-00000000de01', findRichText: true), findsOneWidget);
      final List<String> groups = FingerprintText.groups(keys.current.fingerprint);
      expect(find.text('${groups[0]} ${groups[1]}'), findsOneWidget);
      expect(find.byType(TextField), findsNothing);
      expect(find.text(fr.commissioningReplacedTitle), findsNothing);

      await tester.tap(find.text(fr.commissioningGoToLogin));
      await tester.pumpAndSettle();
      expect(find.byType(DriverLoginScreen), findsOneWidget);
      expect(find.byType(CommissioningKeyScreen), findsNothing);
    });

    testWidgets('clé remplacée : l’alerte persiste par la porte', (tester) async {
      usePhone(tester);
      keys.current = fakeKey(2);
      await pumpApp(tester, AuthHarness());

      await tester.tap(find.text(fr.commissioningDoor));
      await tester.pumpAndSettle();

      expect(find.text(fr.commissioningReplacedTitle), findsOneWidget);
      expect(find.text(fr.commissioningReplacedNote), findsOneWidget);
      final List<String> groups = FingerprintText.groups(fakeKey(2).fingerprint);
      expect(find.text('${groups[0]} ${groups[1]}'), findsOneWidget);
    });

    testWidgets('clé illisible par la porte : message et « Réessayer », sans valeur', (tester) async {
      usePhone(tester);
      await pumpApp(tester, AuthHarness());
      keys.failing = true;

      await tester.tap(find.text(fr.commissioningDoor));
      await tester.pumpAndSettle();

      expect(find.text(fr.commissioningKeyUnreadableTitle), findsOneWidget);
      keys.failing = false;
      await tester.tap(find.text(fr.loginRetry));
      await tester.pumpAndSettle();
      expect(find.text(fr.commissioningKeyTitle), findsOneWidget);
    });

    testWidgets('la connexion tient à 360 × 800 dp avec 130 % de texte, porte comprise', (tester) async {
      usePhone(tester, scale: 1.3);
      await pumpApp(tester, AuthHarness());

      expect(tester.takeException(), isNull);
      expect(find.text(fr.commissioningDoor), findsOneWidget);
      final Size size = tester.getSize(find.ancestor(of: find.text(fr.commissioningDoor), matching: find.byType(TextButton)));
      expect(size.height, greaterThanOrEqualTo(48));
    });
  });

  group('hors recette', () {
    testWidgets('ni bande, ni porte, ni route de l’écran de la clé', (tester) async {
      usePhone(tester);
      final ProviderContainer c = await pumpApp(tester, AuthHarness(), recette: false);

      expect(find.byType(DriverLoginScreen), findsOneWidget);
      expect(find.byType(RecetteBand), findsNothing);
      expect(find.byType(RecetteDoor), findsNothing);
      expect(find.text(fr.commissioningDoor), findsNothing);

      // Même en connaissant l'adresse : la route n'existe pas.
      c.read(appRouterProvider).go(commissioningKeyLocation);
      await tester.pumpAndSettle();
      expect(find.byType(CommissioningKeyScreen), findsNothing);
      expect(find.text(fr.commissioningKeyTitle), findsNothing);
    });

    testWidgets('l’échec de connexion n’ajoute pas la ligne « Recette »', (tester) async {
      usePhone(tester);
      final AuthHarness h = AuthHarness();
      final ProviderContainer c = await pumpApp(tester, h, recette: false);
      final Uri url = c.read(driverLoginControllerProvider).requireValue.authorizationUrl!;
      h.exchanger.failWith = const DriverLoginException(DriverLoginFailure.serverError);
      h.webView.params!.onReturn(Uri.parse('sn.fidju.chauffeur:/retour-test?code=c&state=${url.queryParameters['state']}'));
      await tester.pumpAndSettle();

      expect(find.text(fr.loginServerError), findsOneWidget);
      expect(find.text(fr.commissioningLoginRefused), findsNothing);
    });
  });

  group('après la connexion', () {
    Uri returnFor(ProviderContainer c) {
      final Uri url = c.read(driverLoginControllerProvider).requireValue.authorizationUrl!;
      return Uri.parse('sn.fidju.chauffeur:/retour-test?code=c&state=${url.queryParameters['state']}');
    }

    test('le contrôle de la clé est appelé une fois par connexion réussie, jamais après un échec', () async {
      int calls = 0;
      final AuthHarness h = AuthHarness();
      final ProviderContainer c = ProviderContainer(
        overrides: <Override>[
          ...h.overrides,
          signedInHookProvider.overrideWithValue(() async => calls++),
        ],
      );
      addTearDown(c.dispose);
      final DriverLoginController controller = c.read(driverLoginControllerProvider.notifier);

      await controller.begin();
      h.exchanger.failWith = const DriverLoginException(DriverLoginFailure.serverError);
      await controller.handleReturn(returnFor(c));
      expect(calls, 0);

      h.exchanger.failWith = null;
      await controller.begin();
      await controller.handleReturn(returnFor(c));
      expect(calls, 1);
      expect(c.read(driverLoginControllerProvider).requireValue.phase, DriverLoginPhase.idle);
    });

    test('un contrôle qui échoue ne gêne pas la connexion', () async {
      final AuthHarness h = AuthHarness();
      final ProviderContainer c = ProviderContainer(
        overrides: <Override>[
          ...h.overrides,
          signedInHookProvider.overrideWithValue(() async => throw StateError('panne')),
        ],
      );
      addTearDown(c.dispose);
      final DriverLoginController controller = c.read(driverLoginControllerProvider.notifier);

      await controller.begin();
      await controller.handleReturn(returnFor(c));

      expect(h.session.signedIn, hasLength(1));
      expect(c.read(driverLoginControllerProvider).requireValue.phase, DriverLoginPhase.idle);
    });
  });
}
