import 'package:chauffeur/features/auth/configuration_error_app.dart';
import 'package:chauffeur/features/auth/driver_auth_config.dart';
import 'package:chauffeur/features/commissioning/commissioning_screens.dart';
import 'package:chauffeur/features/commissioning/recette_build.dart';
import 'package:chauffeur/features/commissioning/startup_root.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import 'commissioning_fakes.dart';

const String _origin = 'https://keycloak.exemple.test';
const String _redirect = 'sn.fidju.chauffeur:/retour-test';

void main() {
  final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));

  group('interrupteur de compilation', () {
    test('désactivé par défaut : aucune compilation ordinaire ne contient l’écran', () {
      expect(RecetteBuild.enabled, isFalse);
    });

    test('les valeurs de compilation de Keycloak et de l’identifiant sont absentes des tests', () {
      expect(DriverAuthConfig.buildClientId, isEmpty);
      expect(DriverAuthConfig.buildOrigin, isEmpty);
    });
  });

  group('plan de démarrage', () {
    test('hors recette, sans identifiant de client : configuration invalide', () {
      final StartupPlan plan = planStartup(recetteEnabled: false, origin: _origin, clientId: '', redirectUri: _redirect);

      expect(plan, isA<InvalidStartup>());
    });

    test('hors recette, tout reste exigé : un identifiant mal formé est refusé', () {
      expect(
        planStartup(recetteEnabled: false, origin: _origin, clientId: 'fidju-tablette-test', redirectUri: _redirect),
        isA<InvalidStartup>(),
      );
      expect(
        planStartup(recetteEnabled: false, origin: '', clientId: fakeClientId, redirectUri: _redirect),
        isA<InvalidStartup>(),
      );
    });

    test('hors recette, les trois valeurs valides : démarrage habituel', () {
      final StartupPlan plan = planStartup(
        recetteEnabled: false,
        origin: _origin,
        clientId: fakeClientId,
        redirectUri: _redirect,
      );

      expect(plan, isA<StandardStartup>());
      expect((plan as StandardStartup).config.clientId, fakeClientId);
    });

    test('en recette, sans identifiant : mise en service', () {
      final StartupPlan plan = planStartup(recetteEnabled: true, origin: _origin, clientId: '', redirectUri: _redirect);

      expect(plan, isA<RecetteStartup>());
    });

    test('en recette, un identifiant fixé à la compilation est refusé : aucune valeur d’appareil dans l’APK', () {
      expect(
        planStartup(recetteEnabled: true, origin: _origin, clientId: fakeClientId, redirectUri: _redirect),
        isA<InvalidStartup>(),
      );
    });

    test('en recette, l’origine et l’adresse de retour restent contrôlées', () {
      for (final String origin in <String>['', 'http://keycloak.exemple.test', 'https://keycloak.exemple.test/auth']) {
        expect(
          planStartup(recetteEnabled: true, origin: origin, clientId: '', redirectUri: _redirect),
          isA<InvalidStartup>(),
          reason: origin,
        );
      }
      for (final String redirect in <String>['', 'https://exemple.test/retour', 'sn.fidju.chauffeur:/retour?x=1']) {
        expect(
          planStartup(recetteEnabled: true, origin: _origin, clientId: '', redirectUri: redirect),
          isA<InvalidStartup>(),
          reason: redirect,
        );
      }
    });
  });

  group('configuration de compilation de recette', () {
    test('l’identifiant mis en service complète les valeurs figées', () {
      final DriverAuthConfig config = fakeBuildConfig.withClientId(fakeClientId);

      expect(config.clientId, fakeClientId);
      expect(config.keycloakOrigin.toString(), _origin);
      expect(config.redirectUri.toString(), _redirect);
    });

    test('un identifiant mal formé est refusé, sans être repris dans le message', () {
      try {
        fakeBuildConfig.withClientId('fidju-tablette-secret');
        fail('doit échouer');
      } on DriverAuthConfigException catch (error) {
        expect(error.toString(), isNot(contains('secret')));
      }
    });
  });

  group('racine de l’app', () {
    void usePhone(WidgetTester tester) {
      tester.view.devicePixelRatio = 1.0;
      tester.view.physicalSize = const Size(360, 800);
      addTearDown(tester.view.reset);
    }

    Widget placeholderApp(DriverAuthConfig config, List<Override> recetteOverrides) => const SizedBox.shrink();

    testWidgets('hors recette, sans identifiant : ConfigurationErrorApp, pas d’écran de mise en service', (tester) async {
      usePhone(tester);
      final StartupPlan plan = planStartup(recetteEnabled: false, origin: _origin, clientId: '', redirectUri: _redirect);

      await tester.pumpWidget(chauffeurRoot(plan: plan, app: placeholderApp));
      await tester.pumpAndSettle();

      expect(find.byType(ConfigurationErrorApp), findsOneWidget);
      expect(find.text(fr.configurationMissing), findsOneWidget);
      expect(find.byType(CommissioningEntryScreen), findsNothing);
      expect(find.text(fr.commissioningTitle), findsNothing);
    });

    testWidgets('hors recette, avec un identifiant : l’app, sans surcharge de recette', (tester) async {
      usePhone(tester);
      DriverAuthConfig? received;
      List<Override>? extras;

      await tester.pumpWidget(
        chauffeurRoot(
          plan: planStartup(recetteEnabled: false, origin: _origin, clientId: fakeClientId, redirectUri: _redirect),
          app: (DriverAuthConfig config, List<Override> recetteOverrides) {
            received = config;
            extras = recetteOverrides;
            return const SizedBox.shrink();
          },
        ),
      );

      expect(received?.clientId, fakeClientId);
      expect(extras, isEmpty);
      expect(find.byType(CommissioningEntryScreen), findsNothing);
    });

    testWidgets('en recette, sans identifiant verrouillé : l’écran de mise en service s’ouvre', (tester) async {
      usePhone(tester);
      final StartupPlan plan = planStartup(recetteEnabled: true, origin: _origin, clientId: '', redirectUri: _redirect);

      await tester.pumpWidget(
        chauffeurRoot(
          plan: plan,
          app: placeholderApp,
          secureStore: MemorySecureStore(),
          keySource: FakeKeySource(fakeKey(1)),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.byType(CommissioningEntryScreen), findsOneWidget);
      expect(find.byType(ConfigurationErrorApp), findsNothing);
    });

    testWidgets('en recette, une fois mis en service : l’app reçoit l’identifiant et les surcharges de recette', (tester) async {
      usePhone(tester);
      final MemorySecureStore store = MemorySecureStore();
      final FakeKeySource keys = FakeKeySource(fakeKey(1));
      // Mise en service déjà faite, clé inchangée.
      await (await startedController(store, keys)).submit(fakeClientId);
      DriverAuthConfig? received;
      List<Override>? extras;

      await tester.pumpWidget(
        chauffeurRoot(
          plan: planStartup(recetteEnabled: true, origin: _origin, clientId: '', redirectUri: _redirect),
          app: (DriverAuthConfig config, List<Override> recetteOverrides) {
            received = config;
            extras = recetteOverrides;
            return const SizedBox.shrink();
          },
          secureStore: store,
          keySource: keys,
        ),
      );
      await tester.pumpAndSettle();

      expect(received?.clientId, fakeClientId);
      expect(extras, isNotEmpty);
      expect(find.byType(CommissioningEntryScreen), findsNothing);
    });

    testWidgets('en recette, clé remplacée : l’alerte s’affiche avant la connexion, puis « Aller à la connexion »', (tester) async {
      usePhone(tester);
      final MemorySecureStore store = MemorySecureStore();
      final FakeKeySource keys = FakeKeySource(fakeKey(1));
      await (await startedController(store, keys)).submit(fakeClientId);
      keys.current = fakeKey(2);
      DriverAuthConfig? received;

      await tester.pumpWidget(
        chauffeurRoot(
          plan: planStartup(recetteEnabled: true, origin: _origin, clientId: '', redirectUri: _redirect),
          app: (DriverAuthConfig config, List<Override> recetteOverrides) {
            received = config;
            return const SizedBox.shrink();
          },
          secureStore: store,
          keySource: keys,
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text(fr.commissioningReplacedTitle), findsOneWidget);
      expect(received, isNull, reason: 'l’app n’est pas construite tant que l’alerte n’est pas passée');
      await tester.tap(find.text(fr.commissioningGoToLogin));
      await tester.pumpAndSettle();
      expect(received?.clientId, fakeClientId);
    });
  });
}
