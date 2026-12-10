import 'package:chauffeur/app.dart';
import 'package:chauffeur/app_router.dart';
import 'package:chauffeur/features/auth/auth_providers.dart';
import 'package:chauffeur/features/auth/driver_login_screen.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/planning/planning_gateway.dart';
import 'package:chauffeur/features/service/service_scope_listener.dart';
import 'package:chauffeur/features/service/service_screen.dart';
import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:chauffeur/features/session/session_end_guard.dart';
import 'package:chauffeur/features/session/session_end_screens.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../auth/auth_fakes.dart';
import '../payment/cash_fakes.dart' show FakeNetworkStatus;
import '../service/service_fakes.dart';

void main() {
  setUpAll(DakarTime.ensureInitialized);

  final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

  void usePhone(WidgetTester tester) {
    tester.view.devicePixelRatio = 1.0;
    tester.view.physicalSize = const Size(360, 800);
    addTearDown(tester.view.reset);
  }

  Finder reconnectButton() => find.widgetWithText(TextButton, fr.sessionExpiredReconnect);

  group('motif de fin de session et écran', () {
    test('trois motifs mènent à « Session expirée », la révocation à « Téléphone désactivé »', () {
      SessionState ended(SessionEndReason r) => SessionExpired(r);
      expect(sessionEndLocation(ended(SessionEndReason.refreshRejected)), sessionExpiredLocation);
      expect(sessionEndLocation(ended(SessionEndReason.refreshExpired)), sessionExpiredLocation);
      expect(sessionEndLocation(ended(SessionEndReason.unauthorized)), sessionExpiredLocation);
      expect(sessionEndLocation(ended(SessionEndReason.tabletRevoked)), deviceDisabledLocation);
    });

    test('compte désactivé, identité du téléphone requise, déconnexion volontaire, session ouverte : aucun écran', () {
      expect(sessionEndLocation(const SessionExpired(SessionEndReason.accountDisabled)), isNull);
      expect(sessionEndLocation(const SessionExpired(SessionEndReason.tabletIdentityRequired)), isNull);
      expect(sessionEndLocation(const SessionSignedOut()), isNull);
      expect(sessionEndLocation(signedInState()), isNull);
      expect(sessionEndLocation(null), isNull);
    });
  });

  group('écran « Votre session a expiré »', () {
    Future<FakeNetworkStatus> pumpScreen(
      WidgetTester tester, {
      bool online = true,
      double textScale = 1.0,
      Object? networkError,
    }) async {
      usePhone(tester);
      final FakeNetworkStatus network = FakeNetworkStatus()
        ..online = online
        ..error = networkError;
      await tester.pumpWidget(
        ProviderScope(
          overrides: <Override>[networkStatusProvider.overrideWithValue(network)],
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
            home: SessionExpiredScreen(signInLocation: signInLocation),
          ),
        ),
      );
      await tester.pumpAndSettle();
      return network;
    }

    testWidgets('titre, texte et bouton principal de 72 dp, sans raison quand le réseau est là', (tester) async {
      await pumpScreen(tester);

      expect(find.text(fr.sessionExpiredTitle), findsOneWidget);
      expect(find.text(fr.sessionExpiredText), findsOneWidget);
      expect(find.text(fr.sessionExpiredOffline), findsNothing);
      expect(reconnectButton(), findsOneWidget);
      expect(tester.getSize(reconnectButton()).height, greaterThanOrEqualTo(72));
      expect(find.bySemanticsLabel(fr.logoLabel), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    testWidgets('sans réseau : la raison est écrite, le bouton reste actif', (tester) async {
      await pumpScreen(tester, online: false);

      expect(find.text('Pas de réseau : la connexion demande le réseau.'), findsOneWidget);
      expect(tester.widget<TextButton>(reconnectButton()).onPressed, isNotNull);
    });

    testWidgets('la raison suit le réseau : elle apparaît à la coupure et disparaît au retour', (tester) async {
      final FakeNetworkStatus network = await pumpScreen(tester);
      expect(find.text(fr.sessionExpiredOffline), findsNothing);

      network.changes.add(false);
      await tester.pumpAndSettle();
      expect(find.text(fr.sessionExpiredOffline), findsOneWidget);

      network.changes.add(true);
      await tester.pumpAndSettle();
      expect(find.text(fr.sessionExpiredOffline), findsNothing);
    });

    testWidgets("état du réseau illisible : aucune raison inventée", (tester) async {
      await pumpScreen(tester, networkError: StateError('illisible'));

      expect(find.text(fr.sessionExpiredOffline), findsNothing);
      expect(reconnectButton(), findsOneWidget);
    });

    testWidgets("n'affirme rien sur le service ni sur les actions en attente (proposition 32)", (tester) async {
      await pumpScreen(tester, online: false);

      final String shown = tester.widgetList<Text>(find.byType(Text)).map((Text t) => t.data ?? '').join(' ').toLowerCase();
      for (final String word in <String>['service', 'course', 'file', 'attente', 'perdu', 'envoy', 'gardé']) {
        expect(shown, isNot(contains(word)), reason: word);
      }
    });

    testWidgets('texte agrandi à 200 % : aucun débordement, le bouton reste atteignable', (tester) async {
      await pumpScreen(tester, online: false, textScale: 2.0);

      expect(reconnectButton(), findsOneWidget);
      expect(tester.takeException(), isNull);
    });
  });

  group('écran « Ce téléphone est désactivé »', () {
    Future<void> pumpScreen(WidgetTester tester, {double textScale = 1.0}) async {
      usePhone(tester);
      await tester.pumpWidget(
        MaterialApp(
          debugShowCheckedModeBanner: false,
          theme: FidjuTheme.light(tablet: true),
          locale: const Locale('fr'),
          supportedLocales: AppLocalizations.supportedLocales,
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          builder: (BuildContext context, Widget? child) => MediaQuery(
            data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(textScale)),
            child: child!,
          ),
          home: const DeviceDisabledScreen(),
        ),
      );
      await tester.pumpAndSettle();
    }

    testWidgets('titre, texte et consigne, sans aucun bouton', (tester) async {
      await pumpScreen(tester);

      expect(find.text(fr.deviceDisabledTitle), findsOneWidget);
      expect(find.text(fr.deviceDisabledText), findsOneWidget);
      expect(find.text(fr.deviceDisabledNote), findsOneWidget);
      expect(find.byType(TextButton), findsNothing);
      expect(find.byType(ElevatedButton), findsNothing);
      expect(find.byType(InkWell), findsNothing);
      expect(find.bySemanticsLabel(fr.logoLabel), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    testWidgets("n'invente ni tricycle ni numéro de téléphone", (tester) async {
      await pumpScreen(tester);

      expect(find.textContaining('Tricycle'), findsNothing);
      expect(find.textContaining('DEMO-TAB'), findsNothing);
      expect(fr.deviceDisabledText.toLowerCase(), isNot(contains('tablette')));
    });

    testWidgets('texte agrandi à 200 % : aucun débordement', (tester) async {
      await pumpScreen(tester, textScale: 2.0);

      expect(find.text(fr.deviceDisabledTitle), findsOneWidget);
      expect(tester.takeException(), isNull);
    });
  });

  group('routage selon la raison de fin de session', () {
    late AuthHarness harness;

    Future<ProviderContainer> pumpApp(WidgetTester tester, SessionState session, {bool online = true}) async {
      usePhone(tester);
      harness = AuthHarness(session: session);
      final ProviderContainer container = ProviderContainer(
        overrides: <Override>[
          ...harness.overrides,
          networkStatusProvider.overrideWithValue(FakeNetworkStatus()..online = online),
        ],
      );
      addTearDown(container.dispose);
      await tester.pumpWidget(UncontrolledProviderScope(container: container, child: const ChauffeurApp()));
      await tester.pumpAndSettle();
      return container;
    }

    for (final SessionEndReason reason in <SessionEndReason>[
      SessionEndReason.refreshRejected,
      SessionEndReason.refreshExpired,
      SessionEndReason.unauthorized,
    ]) {
      testWidgets('au démarrage, ${reason.name} : « Votre session a expiré »', (tester) async {
        await pumpApp(tester, SessionExpired(reason));

        expect(find.byType(SessionExpiredScreen), findsOneWidget);
        expect(find.text(fr.sessionExpiredTitle), findsOneWidget);
        expect(find.byType(ServiceScreen), findsNothing);
        expect(find.byType(DriverLoginScreen), findsNothing);
      });

      testWidgets('en service, ${reason.name} : « Votre session a expiré »', (tester) async {
        await pumpApp(tester, signedInState());
        expect(find.byType(ServiceScreen), findsOneWidget);

        harness.session.endWith(reason);
        await tester.pumpAndSettle();

        expect(find.byType(SessionExpiredScreen), findsOneWidget);
        expect(find.byType(ServiceScreen), findsNothing);
      });
    }

    testWidgets('« Me reconnecter » ouvre la connexion, qui reste ouverte', (tester) async {
      final ProviderContainer container = await pumpApp(
        tester,
        const SessionExpired(SessionEndReason.unauthorized),
      );

      await tester.tap(reconnectButton());
      await tester.pumpAndSettle();

      expect(find.byType(DriverLoginScreen), findsOneWidget);
      expect(find.byType(SessionExpiredScreen), findsNothing);
      expect(container.read(appRouterProvider).routerDelegate.currentConfiguration.uri.path, signInLocation);
    });

    testWidgets('après « Me reconnecter », la connexion réussie ouvre le service', (tester) async {
      await pumpApp(tester, const SessionExpired(SessionEndReason.refreshExpired));
      await tester.tap(reconnectButton());
      await tester.pumpAndSettle();

      await harness.session.signIn(grantFor(driverJwt()));
      await tester.pumpAndSettle();

      expect(find.byType(ServiceScreen), findsOneWidget);
      expect(find.byType(SessionExpiredScreen), findsNothing);
    });

    testWidgets('sans réseau, l’écran le dit et le bouton mène quand même à la connexion', (tester) async {
      await pumpApp(tester, const SessionExpired(SessionEndReason.refreshRejected), online: false);

      expect(find.text(fr.sessionExpiredOffline), findsOneWidget);
      await tester.tap(reconnectButton());
      await tester.pumpAndSettle();
      expect(find.byType(DriverLoginScreen), findsOneWidget);
    });

    testWidgets('état révoqué déjà connu : « Ce téléphone est désactivé », sans action', (tester) async {
      await pumpApp(tester, const SessionExpired(SessionEndReason.tabletRevoked));

      expect(find.byType(DeviceDisabledScreen), findsOneWidget);
      expect(find.text(fr.deviceDisabledTitle), findsOneWidget);
      expect(find.byType(TextButton), findsNothing);
      expect(find.byType(DriverLoginScreen), findsNothing);
    });

    testWidgets('téléphone révoqué en service : l’écran s’affiche, sans réessai', (tester) async {
      await pumpApp(tester, signedInState());

      harness.session.endWith(SessionEndReason.tabletRevoked);
      await tester.pumpAndSettle();

      expect(find.byType(DeviceDisabledScreen), findsOneWidget);
      expect(find.byType(ServiceScreen), findsNothing);
      expect(harness.probe.calls, 0, reason: 'aucune demande de connexion : rien ne réessaie');
    });

    testWidgets('téléphone révoqué pendant que la connexion est ouverte : l’écran s’affiche', (tester) async {
      await pumpApp(tester, const SessionSignedOut());
      expect(find.byType(DriverLoginScreen), findsOneWidget);

      harness.session.endWith(SessionEndReason.tabletRevoked);
      await tester.pumpAndSettle();

      expect(find.byType(DeviceDisabledScreen), findsOneWidget);
    });

    testWidgets('téléphone désactivé : ni « / » ni « /connexion » ne le quittent', (tester) async {
      final ProviderContainer container = await pumpApp(
        tester,
        const SessionExpired(SessionEndReason.tabletRevoked),
      );

      container.read(appRouterProvider).go('/');
      await tester.pumpAndSettle();
      expect(find.byType(DeviceDisabledScreen), findsOneWidget);

      container.read(appRouterProvider).go(signInLocation);
      await tester.pumpAndSettle();
      expect(find.byType(DeviceDisabledScreen), findsOneWidget);
      expect(find.byType(DriverLoginScreen), findsNothing);
    });

    for (final SessionEndReason reason in <SessionEndReason>[
      SessionEndReason.accountDisabled,
      SessionEndReason.tabletIdentityRequired,
    ]) {
      testWidgets('${reason.name} : comportement inchangé, retour à la connexion sans nouvel écran', (tester) async {
        await pumpApp(tester, signedInState());

        harness.session.endWith(reason);
        await tester.pumpAndSettle();

        expect(find.byType(DriverLoginScreen), findsOneWidget);
        expect(find.byType(SessionExpiredScreen), findsNothing);
        expect(find.byType(DeviceDisabledScreen), findsNothing);
      });
    }

    testWidgets('déconnexion volontaire : la connexion, aucun écran de fin de session', (tester) async {
      await pumpApp(tester, signedInState());

      harness.session.leave();
      await tester.pumpAndSettle();

      expect(find.byType(DriverLoginScreen), findsOneWidget);
      expect(find.byType(SessionExpiredScreen), findsNothing);
      expect(find.byType(DeviceDisabledScreen), findsNothing);
    });

    testWidgets('session ouverte : les adresses des écrans de fin de session mènent au service', (tester) async {
      final ProviderContainer container = await pumpApp(tester, signedInState());

      container.read(appRouterProvider).go(sessionExpiredLocation);
      await tester.pumpAndSettle();
      expect(find.byType(ServiceScreen), findsOneWidget);

      container.read(appRouterProvider).go(deviceDisabledLocation);
      await tester.pumpAndSettle();
      expect(find.byType(ServiceScreen), findsOneWidget);
    });

    testWidgets('sans session : les adresses des écrans de fin de session mènent à la connexion', (tester) async {
      final ProviderContainer container = await pumpApp(tester, const SessionSignedOut());

      container.read(appRouterProvider).go(sessionExpiredLocation);
      await tester.pumpAndSettle();
      expect(find.byType(DriverLoginScreen), findsOneWidget);
      expect(find.byType(SessionExpiredScreen), findsNothing);
    });
  });

  group('de bout en bout, depuis un vrai 403 TABLET_REVOKED', () {
    testWidgets(
      'le refus du cœur passe par le runner et le vrai contrôleur : écran « désactivé », plus aucune requête',
      (tester) async {
        usePhone(tester);
        final _RevokedTransport transport = _RevokedTransport();
        final AuthHarness harness = AuthHarness();
        final ProviderContainer container = ProviderContainer(
          overrides: <Override>[
            driverAuthConfigProvider.overrideWithValue(testConfig),
            networkProbeProvider.overrideWithValue(harness.probe),
            webSessionCleanerProvider.overrideWithValue(harness.cleaner),
            secureScreenProvider.overrideWithValue(harness.secure),
            loginWebViewBuilderProvider.overrideWithValue(harness.webView.build),
            networkStatusProvider.overrideWithValue(FakeNetworkStatus()),
            // Vrai SessionController : stockage en mémoire, aucun renouvellement attendu.
            tokenStoreProvider.overrideWithValue(_MemoryTokenStore()),
            tokenRefresherProvider.overrideWithValue(_NoRefresh()),
            sessionClockProvider.overrideWithValue(() => DateTime.utc(2026, 12, 6, 10)),
            userScopeListenersProvider.overrideWith(
              (Ref ref) => <UserScopeListener>[ServiceScopeListener(ref)],
            ),
            // Vrai ApiShiftGateway, dont le transport passe par le vrai runner.
            shiftGatewayProvider.overrideWith((Ref ref) {
              transport.runner = ref.read(sessionRequestRunnerProvider);
              return ApiShiftGateway(transport);
            }),
            closeGatewayProvider.overrideWithValue(FakeCloseGateway()),
            planningGatewayProvider.overrideWithValue(FakePlanningGateway()),
          ],
        );
        addTearDown(container.dispose);
        transport.signedIn = () => container.read(sessionControllerProvider).value is SessionSignedIn;
        await container.read(sessionControllerProvider.future);
        await container.read(sessionControllerProvider.notifier).signIn(grantFor(driverJwt()));

        await tester.pumpWidget(UncontrolledProviderScope(container: container, child: const ChauffeurApp()));
        await tester.pumpAndSettle();

        expect(transport.calls, 1, reason: 'le service lit son contexte une fois, le cœur répond 403');
        expect(transport.unauthenticated, lessThanOrEqualTo(1), reason: 'au plus une relecture sans jeton');
        expect(
          container.read(sessionControllerProvider).value,
          const SessionExpired(SessionEndReason.tabletRevoked),
        );
        expect(find.byType(DeviceDisabledScreen), findsOneWidget);
        expect(find.text(fr.deviceDisabledTitle), findsOneWidget);
        expect(find.byType(TextButton), findsNothing);

        // Dix minutes simulées : ni minuterie de relecture ni file ne renvoie quoi que ce soit.
        for (int i = 0; i < 10; i++) {
          await tester.pump(const Duration(minutes: 1));
        }
        expect(transport.calls, 1);
        expect(find.byType(DeviceDisabledScreen), findsOneWidget);
        expect(harness.probe.calls, 0, reason: "la connexion n'est jamais ouverte");
      },
      // Un blocage doit échouer vite, pas attendre le délai du job.
      timeout: const Timeout(Duration(minutes: 2)),
    );
  });
}

/// Transport de l'écran de service : chaque lecture passe par le vrai
/// [SessionRequestRunner] et reçoit `403 TABLET_REVOKED` ; les appels sont comptés.
class _RevokedTransport implements ShiftTransport {
  late SessionRequestRunner runner;

  /// Vrai tant qu'une session est ouverte : le cœur ne refuse (403) que les
  /// requêtes portant un jeton ; sans jeton il répond 401, comme en production.
  late bool Function() signedIn;

  /// Refus 403 rendus.
  int calls = 0;

  /// Requêtes reçues sans session (relecture après la fin de session) : 401.
  int unauthenticated = 0;

  @override
  Future<ApiResponse> get(ApiOperation operation, {String? path}) => runner.run<ApiResponse>(() async {
    if (!signedIn()) {
      unauthenticated++;
      throw const ApiProblem(status: 401, code: 'UNAUTHENTICATED');
    }
    calls++;
    throw const ApiProblem(status: 403, code: 'TABLET_REVOKED');
  });

  @override
  Future<EnqueueResult> enqueue({
    required ApiOperation operation,
    String? path,
    Object? body,
    DateTime? occurredAt,
  }) => throw StateError('aucune action ne doit partir');

  @override
  Stream<OutboxOutcome> get outcomes => const Stream<OutboxOutcome>.empty();

  @override
  Future<String?> pendingKey(ApiOperation operation, {String? path}) async => null;

  @override
  Future<String?> pendingPath(ApiOperation operation, {required bool Function(String path) matches}) async =>
      null;
}

/// Stockage des jetons en mémoire.
class _MemoryTokenStore implements TokenStore {
  SessionTokens? _tokens;
  String? _last;

  @override
  Future<SessionTokens?> read() async => _tokens;

  @override
  Future<void> write(SessionTokens tokens) async {
    _tokens = tokens;
    _last = tokens.userId;
  }

  @override
  Future<void> clear() async => _tokens = null;

  @override
  Future<String?> readLastUserId() async => _last;

  @override
  Future<void> clearLastUserId() async => _last = null;
}

/// Aucun renouvellement n'est attendu dans ce test.
class _NoRefresh implements TokenRefresher {
  @override
  Future<SessionGrant> refresh(String refreshToken) => throw StateError('renouvellement inattendu');
}
