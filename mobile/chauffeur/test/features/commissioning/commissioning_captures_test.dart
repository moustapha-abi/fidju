import 'dart:async';
import 'dart:io';

import 'package:chauffeur/app.dart';
import 'package:chauffeur/features/auth/driver_auth_config.dart';
import 'package:chauffeur/features/auth/driver_login_controller.dart';
import 'package:chauffeur/features/auth/driver_login_failure.dart';
import 'package:chauffeur/features/commissioning/commissioning_store.dart';
import 'package:chauffeur/features/commissioning/recette_build.dart';
import 'package:chauffeur/features/commissioning/startup_root.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../auth/auth_fakes.dart';
import '../auth/login_captures_test.dart' show loadFonts;
import 'commissioning_fakes.dart';

/// Captures de l'écran de mise en service du téléphone de test et de la porte « Identifiant et
/// clé » (compilation de recette, ADR 0087), à 360 × 800 dp, 100 % et 130 % de texte.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont ignorées. Toutes
/// les valeurs sont fictives (identifiant `…de01`, clé de remplissage). La page de Keycloak
/// n'existe pas dans un test : la zone blanche de la connexion reste vide à la place de la vue web.
const bool capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String folder = '../../../../../docs/design/captures/2026-12-16-chauffeur-mise-en-service-app';

/// Police à chasse fixe du système, quand elle existe sur la machine de capture : sans elle, la
/// police de test dessine des carrés. Aucune n'est embarquée dans l'app.
Future<void> loadMono() async {
  const List<String> regular = <String>[
    '/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf',
    '/usr/share/fonts/truetype/liberation/LiberationMono-Regular.ttf',
  ];
  const List<String> bold = <String>[
    '/usr/share/fonts/truetype/dejavu/DejaVuSansMono-Bold.ttf',
    '/usr/share/fonts/truetype/liberation/LiberationMono-Bold.ttf',
  ];
  final FontLoader loader = FontLoader('monospace');
  bool any = false;
  for (final String path in <String>[...regular, ...bold]) {
    final File file = File(path);
    if (!file.existsSync()) continue;
    loader.addFont(Future<ByteData>.value(ByteData.sublistView(file.readAsBytesSync())));
    any = true;
  }
  if (any) await loader.load();
}

void main() {
  final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));
  late MemorySecureStore store;
  late FakeKeySource keys;

  setUpAll(() async {
    DakarTime.ensureInitialized();
    if (capture) {
      await loadFonts();
      await loadMono();
    }
  });

  setUp(() {
    store = MemorySecureStore();
    keys = FakeKeySource(fakeKey(1));
  });

  void usePhone(WidgetTester tester, double scale) {
    tester.view.devicePixelRatio = 1.0;
    tester.view.physicalSize = const Size(360, 800);
    tester.platformDispatcher.textScaleFactorTestValue = scale;
    addTearDown(tester.view.reset);
    addTearDown(tester.platformDispatcher.clearAllTestValues);
  }

  Future<void> shoot(WidgetTester tester, String name) async {
    await tester.runAsync(() async {
      final BuildContext context = tester.element(find.byKey(const ValueKey('capture')));
      await precacheImage(
        const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
        context,
      );
    });
    await tester.pump();
    expect(tester.takeException(), isNull);
    await expectLater(find.byKey(const ValueKey('capture')), matchesGoldenFile('$folder/$name.png'));
  }

  Future<void> pumpGate(WidgetTester tester, {double scale = 1}) async {
    usePhone(tester, scale);
    await tester.pumpWidget(
      RepaintBoundary(
        key: const ValueKey('capture'),
        child: chauffeurRoot(
          plan: planStartup(
            recetteEnabled: true,
            origin: 'https://keycloak.exemple.test',
            clientId: '',
            redirectUri: 'sn.fidju.chauffeur:/retour-test',
          ),
          app: (DriverAuthConfig config, List<Override> recetteOverrides) => const SizedBox.shrink(),
          secureStore: store,
          keySource: keys,
        ),
      ),
    );
    await tester.pumpAndSettle();
  }

  Future<void> enter(WidgetTester tester, String text) async {
    await tester.enterText(find.byType(TextField), text);
    await tester.pump();
    // Le curseur clignotant n'est pas capturé.
    FocusManager.instance.primaryFocus?.unfocus();
    await tester.pump();
  }

  Future<void> validate(WidgetTester tester) async {
    await tester.tap(find.text(fr.commissioningValidate));
    await tester.pumpAndSettle();
  }

  Future<void> pumpLogin(WidgetTester tester, {bool online = true, double scale = 1}) async {
    usePhone(tester, scale);
    await CommissioningStore(store).lock(clientId: fakeClientId, fingerprint: keys.current.fingerprint);
    final AuthHarness harness = AuthHarness(online: online);
    final ProviderContainer container = ProviderContainer(
      overrides: <Override>[
        ...harness.overrides,
        ...commissioningOverrides(store, keys),
        sessionClockProvider.overrideWithValue(() => DateTime.utc(2026, 11, 22, 10, 42)),
      ],
    );
    addTearDown(container.dispose);
    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: const RepaintBoundary(key: ValueKey('capture'), child: ChauffeurApp()),
      ),
    );
    await tester.pumpAndSettle();
  }

  group('saisie', () {
    testWidgets('01 champ vide', (tester) async {
      await pumpGate(tester);
      await shoot(tester, '01-saisie-champ-vide');
    }, skip: !capture);

    testWidgets('02 identifiant collé', (tester) async {
      await pumpGate(tester);
      await enter(tester, fakeClientId);
      await shoot(tester, '02-saisie-identifiant-colle');
    }, skip: !capture);

    testWidgets('03 format refusé', (tester) async {
      await pumpGate(tester);
      await enter(tester, '00000000-0000-4000-8000-00000000de01');
      await validate(tester);
      await shoot(tester, '03-format-refuse');
    }, skip: !capture);

    testWidgets('11 champ vide à 130 %', (tester) async {
      await pumpGate(tester, scale: 1.3);
      await shoot(tester, '11-saisie-champ-vide-texte-130');
    }, skip: !capture);

    testWidgets('12 format refusé à 130 %', (tester) async {
      await pumpGate(tester, scale: 1.3);
      await enter(tester, '00000000-0000-4000-8000-00000000de01');
      await validate(tester);
      await shoot(tester, '12-format-refuse-texte-130');
    }, skip: !capture);
  });

  group('clé', () {
    testWidgets('04 préparation de la clé', (tester) async {
      await pumpGate(tester);
      keys.gate = Completer<void>();
      await enter(tester, fakeClientId);
      await tester.tap(find.text(fr.commissioningValidate));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 400));
      await shoot(tester, '04-preparation-de-la-cle');
      keys.gate!.complete();
      await tester.pumpAndSettle();
    }, skip: !capture);

    testWidgets('05 échec de création de la clé', (tester) async {
      await pumpGate(tester);
      keys.failing = true;
      await enter(tester, fakeClientId);
      await validate(tester);
      await shoot(tester, '05-echec-de-creation-de-la-cle');
    }, skip: !capture);

    testWidgets('06 clé créée', (tester) async {
      await pumpGate(tester);
      await enter(tester, fakeClientId);
      await validate(tester);
      await shoot(tester, '06-cle-creee');
    }, skip: !capture);

    testWidgets('13 clé créée à 130 %', (tester) async {
      await pumpGate(tester, scale: 1.3);
      await enter(tester, fakeClientId);
      await validate(tester);
      await shoot(tester, '13-cle-creee-texte-130');
    }, skip: !capture);

    testWidgets('10 clé remplacée', (tester) async {
      await pumpGate(tester);
      await enter(tester, fakeClientId);
      await validate(tester);
      keys.current = fakeKey(2);
      await tester.pumpWidget(const SizedBox.shrink());
      await pumpGate(tester);
      await shoot(tester, '10-cle-remplacee');
    }, skip: !capture);

    testWidgets('14 clé remplacée à 130 %', (tester) async {
      await pumpGate(tester, scale: 1.3);
      await enter(tester, fakeClientId);
      await validate(tester);
      keys.current = fakeKey(2);
      await tester.pumpWidget(const SizedBox.shrink());
      await pumpGate(tester, scale: 1.3);
      await shoot(tester, '14-cle-remplacee-texte-130');
    }, skip: !capture);
  });

  group('connexion de recette', () {
    testWidgets('07 connexion avec la porte', (tester) async {
      await pumpLogin(tester);
      await shoot(tester, '07-connexion-de-recette');
    }, skip: !capture);

    testWidgets('08 clé rouverte par la porte', (tester) async {
      await pumpLogin(tester);
      await tester.tap(find.text(fr.commissioningDoor));
      await tester.pumpAndSettle();
      await shoot(tester, '08-cle-rouverte-par-la-porte');
    }, skip: !capture);

    testWidgets('09 connexion refusée', (tester) async {
      usePhone(tester, 1);
      await CommissioningStore(store).lock(clientId: fakeClientId, fingerprint: keys.current.fingerprint);
      final AuthHarness harness = AuthHarness();
      final ProviderContainer container = ProviderContainer(
        overrides: <Override>[
          ...harness.overrides,
          ...commissioningOverrides(store, keys),
          sessionClockProvider.overrideWithValue(() => DateTime.utc(2026, 11, 22, 10, 42)),
        ],
      );
      addTearDown(container.dispose);
      await tester.pumpWidget(
        UncontrolledProviderScope(
          container: container,
          child: const RepaintBoundary(key: ValueKey('capture'), child: ChauffeurApp()),
        ),
      );
      await tester.pumpAndSettle();
      final Uri url = container.read(driverLoginControllerProvider).requireValue.authorizationUrl!;
      harness.exchanger.failWith = const DriverLoginException(DriverLoginFailure.serverError);
      harness.webView.params!.onReturn(
        Uri.parse('sn.fidju.chauffeur:/retour-test?code=c&state=${url.queryParameters['state']}'),
      );
      await tester.pumpAndSettle();
      await shoot(tester, '09-connexion-refusee');
    }, skip: !capture);

    testWidgets('15 connexion à 130 %', (tester) async {
      await pumpLogin(tester, scale: 1.3);
      await shoot(tester, '15-connexion-de-recette-texte-130');
    }, skip: !capture);

    testWidgets('16 connexion sans réseau', (tester) async {
      await pumpLogin(tester, online: false);
      await shoot(tester, '16-connexion-de-recette-sans-reseau');
    }, skip: !capture);
  });
}
