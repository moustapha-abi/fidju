import 'dart:async';

import 'package:chauffeur/features/auth/driver_auth_config.dart';
import 'package:chauffeur/features/auth/keystore_client_assertion_signer.dart';
import 'package:chauffeur/features/commissioning/commissioning_widgets.dart';
import 'package:chauffeur/features/commissioning/recette_build.dart';
import 'package:chauffeur/features/commissioning/startup_root.dart';
import 'package:chauffeur/features/service/widgets/service_scaffold.dart' show HintedScroll;
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import 'commissioning_fakes.dart';

void main() {
  final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));
  late MemorySecureStore store;
  late FakeKeySource keys;
  late List<String> platformCalls;
  late String clipboard;
  DriverAuthConfig? received;

  setUp(() {
    store = MemorySecureStore();
    keys = FakeKeySource(fakeKey(1));
    platformCalls = <String>[];
    clipboard = fakeClientId;
    received = null;
  });

  void usePhone(WidgetTester tester, {double scale = 1, Size size = const Size(360, 800)}) {
    tester.view.devicePixelRatio = 1.0;
    tester.view.physicalSize = size;
    tester.platformDispatcher.textScaleFactorTestValue = scale;
    addTearDown(tester.view.reset);
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, (MethodCall call) async {
      platformCalls.add(call.method);
      if (call.method == 'Clipboard.getData') return <String, Object?>{'text': clipboard};
      if (call.method == 'Clipboard.setData') {
        clipboard = (call.arguments as Map<Object?, Object?>)['text']! as String;
      }
      return null;
    });
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, null));
  }

  Future<void> pumpGate(WidgetTester tester) async {
    await tester.pumpWidget(
      chauffeurRoot(
        plan: planStartup(
          recetteEnabled: true,
          origin: 'https://keycloak.exemple.test',
          clientId: '',
          redirectUri: 'sn.fidju.chauffeur:/retour-test',
        ),
        app: (DriverAuthConfig config, List<Override> recetteOverrides) {
          received = config;
          return const SizedBox.shrink();
        },
        secureStore: store,
        keySource: keys,
      ),
    );
    await tester.pumpAndSettle();
  }

  Future<void> enter(WidgetTester tester, String text) async {
    await tester.enterText(find.byType(TextField), text);
    await tester.pump();
  }

  Future<void> tapLabel(WidgetTester tester, String label) async {
    await tester.ensureVisible(find.text(label));
    await tester.tap(find.text(label));
    await tester.pump();
  }

  /// Tous les textes affichés, y compris le texte riche.
  String shown(WidgetTester tester) => <String>[
    for (final Text text in tester.widgetList<Text>(find.byType(Text))) text.data ?? text.textSpan?.toPlainText() ?? '',
  ].join('\n');

  group('saisie de l’identifiant', () {
    testWidgets('champ vide : bouton inactif et raison, aucune adresse affichée ni demandée', (tester) async {
      usePhone(tester);
      await pumpGate(tester);

      expect(find.text(fr.commissioningTitle), findsOneWidget);
      expect(find.text(fr.commissioningEmptyReason), findsOneWidget);
      expect(find.byType(RecetteInactiveButton), findsOneWidget);
      // Un seul champ de saisie : l'identifiant. Aucune adresse n'est saisie ni affichée.
      expect(find.byType(TextField), findsOneWidget);
      final String text = shown(tester).toLowerCase();
      expect(text, isNot(contains('http')));
      expect(text, isNot(contains('keycloak')));
      expect(tester.takeException(), isNull);
    });

    test('textes en français seul : « téléphone », jamais « tablette », hors le préfixe de l’identifiant', () {
      final List<String> texts = <String>[
        fr.commissioningPill, fr.commissioningBand, fr.commissioningTitle, fr.commissioningSubtitle,
        fr.commissioningFieldLabel, fr.commissioningExpectedFormatLabel, fr.commissioningHint,
        fr.commissioningPaste, fr.commissioningEmptyReason, fr.commissioningReadyReason,
        fr.commissioningValidate, fr.commissioningRefusedTitle, fr.commissioningPreparingTitle,
        fr.commissioningPreparingText, fr.commissioningNotLockedYet, fr.commissioningPreparingButton,
        fr.commissioningFailureTitle, fr.commissioningFailureText, fr.commissioningFailureNext,
        fr.commissioningEditId, fr.commissioningKeyTitle, fr.commissioningKeyCreated, fr.commissioningLocked,
        fr.commissioningIdCaption, fr.commissioningFingerprint, fr.commissioningFingerprintCaption,
        fr.commissioningPublicKey, fr.commissioningCopy, fr.commissioningCopied, fr.commissioningEnrolNow,
        fr.commissioningEnrolIf, fr.commissioningReplacedTitle, fr.commissioningReplacedNote,
        fr.commissioningDoor, fr.commissioningGoToLogin, fr.commissioningLoginRefused,
        fr.commissioningKeyUnreadableTitle, fr.commissioningKeyUnreadableText,
      ];
      for (final String text in texts) {
        expect(text.toLowerCase(), isNot(contains('tablette')), reason: text);
      }
      // Seul le texte de la forme attendue et celui du refus citent le préfixe de l'identifiant.
      expect(fr.commissioningRefusedText, contains('fidju-tablette-'));
      expect(fr.commissioningExpectedFormat, startsWith('fidju-tablette-'));
    });

    testWidgets('champ rempli : avertissement sur le verrouillage et bouton actif', (tester) async {
      usePhone(tester);
      await pumpGate(tester);

      await enter(tester, fakeClientId);

      expect(find.text(fr.commissioningReadyReason), findsOneWidget);
      expect(find.byType(RecetteInactiveButton), findsNothing);
      expect(find.widgetWithText(FidjuButton, fr.commissioningValidate), findsOneWidget);
    });

    testWidgets('format refusé : message « Format refusé », rien d’enregistré, Keystore non sollicité', (tester) async {
      usePhone(tester);
      await pumpGate(tester);

      await enter(tester, 'fidju-tablette-test');
      await tapLabel(tester, fr.commissioningValidate);
      await tester.pumpAndSettle();

      expect(find.text(fr.commissioningRefusedTitle), findsOneWidget);
      expect(find.text(fr.commissioningRefusedText), findsOneWidget);
      expect(find.text(fr.commissioningTitle), findsOneWidget);
      expect(store.writes, 0);
      expect(keys.reads, 0);

      // La frappe efface le refus.
      await enter(tester, 'fidju-tablette-tes');
      expect(find.text(fr.commissioningRefusedTitle), findsNothing);
    });

    for (final double scale in <double>[1, 1.3, 2]) {
      testWidgets('format refusé à ${(scale * 100).round()} % : le message est amené dans la zone visible', (tester) async {
        usePhone(tester, scale: scale);
        await pumpGate(tester);

        await enter(tester, '00000000-0000-4000-8000-00000000de01');
        await tapLabel(tester, fr.commissioningValidate);
        await tester.pumpAndSettle();

        final Finder scroll = find.descendant(
          of: find.byType(HintedScroll),
          matching: find.byType(SingleChildScrollView),
        );
        final Rect viewport = tester.getRect(scroll);
        final Rect message = tester.getRect(find.text(fr.commissioningRefusedTitle));
        expect(message.top, greaterThanOrEqualTo(viewport.top));
        expect(message.bottom, lessThanOrEqualTo(viewport.bottom));
        expect(tester.takeException(), isNull);
      });
    }

    // Zone défilante plus courte que le message (texte à 200 % ou téléphone court) : le titre du refus
    // reste visible, le message est aligné sur le haut de la zone (et non centré, ce qui le couperait).
    for (final Size size in <Size>[const Size(360, 360), const Size(360, 480)]) {
      testWidgets('format refusé, message plus haut que la zone (${size.height.round()} dp, 200 %) : le titre reste visible', (tester) async {
        usePhone(tester, scale: 2, size: size);
        await pumpGate(tester);

        await enter(tester, '00000000-0000-4000-8000-00000000de01');
        await tapLabel(tester, fr.commissioningValidate);
        await tester.pumpAndSettle();

        final Finder scroll = find.descendant(
          of: find.byType(HintedScroll),
          matching: find.byType(SingleChildScrollView),
        );
        final Rect viewport = tester.getRect(scroll);
        final Rect warning = tester.getRect(find.byType(RecetteWarning));
        // Condition de la branche testée : le message ne tient pas dans la zone.
        expect(warning.height, greaterThan(viewport.height));
        final Rect title = tester.getRect(find.text(fr.commissioningRefusedTitle));
        expect(title.top, greaterThanOrEqualTo(viewport.top));
        expect(title.bottom, lessThanOrEqualTo(viewport.bottom));
        expect(warning.top, closeTo(viewport.top, 1));
        expect(tester.takeException(), isNull);
      });
    }

    testWidgets('UUID collé seul ou avec majuscules : refusé, jamais converti', (tester) async {
      usePhone(tester);
      await pumpGate(tester);

      for (final String text in <String>[
        '00000000-0000-4000-8000-00000000de01',
        'fidju-tablette-00000000-0000-4000-8000-00000000DE01',
      ]) {
        await enter(tester, text);
        await tapLabel(tester, fr.commissioningValidate);
        await tester.pumpAndSettle();
        expect(find.text(fr.commissioningRefusedTitle), findsOneWidget, reason: text);
      }
      expect(store.writes, 0);
    });

    testWidgets('le presse-papiers n’est lu qu’au toucher de « Coller l’identifiant »', (tester) async {
      usePhone(tester);
      await pumpGate(tester);

      await enter(tester, 'a');
      await enter(tester, '');
      expect(platformCalls.where((String c) => c == 'Clipboard.getData'), isEmpty);

      await tapLabel(tester, fr.commissioningPaste);
      await tester.pump();

      expect(platformCalls.where((String c) => c == 'Clipboard.getData'), hasLength(1));
      expect(tester.widget<TextField>(find.byType(TextField)).controller?.text, fakeClientId);
      expect(find.widgetWithText(FidjuButton, fr.commissioningValidate), findsOneWidget);
    });
  });

  group('mise en service', () {
    testWidgets('préparation de la clé : l’identifiant est rappelé, « pas encore verrouillé », puis clé créée', (tester) async {
      usePhone(tester);
      keys.gate = Completer<void>();
      await pumpGate(tester);

      await enter(tester, fakeClientId);
      await tapLabel(tester, fr.commissioningValidate);
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 100));

      expect(find.text(fr.commissioningPreparingTitle), findsOneWidget);
      expect(find.text(fr.commissioningNotLockedYet), findsOneWidget);
      expect(find.text('${fr.commissioningPreparingButton}…'), findsOneWidget);
      expect(store.writes, 0, reason: 'rien n’est verrouillé tant que la clé n’existe pas');

      keys.gate!.complete();
      await tester.pumpAndSettle();

      expect(find.text(fr.commissioningKeyCreated), findsOneWidget);
      expect(store.writes, 1);
    });

    testWidgets('clé créée : identifiant verrouillé, empreinte en 8 groupes, clé publique, rien d’autre', (tester) async {
      usePhone(tester);
      await pumpGate(tester);
      await enter(tester, '  $fakeClientId  ');
      await tapLabel(tester, fr.commissioningValidate);
      await tester.pumpAndSettle();

      final TabletPublicKey key = keys.current;
      final List<String> groups = FingerprintText.groups(key.fingerprint);
      expect(groups, hasLength(8));
      expect(find.text(fr.commissioningKeyCreated), findsOneWidget);
      expect(find.text(fr.commissioningLocked), findsOneWidget);
      expect(find.textContaining('00000000-0000-4000-8000-00000000de01', findRichText: true), findsOneWidget);
      for (int i = 0; i < 8; i += 2) {
        expect(find.text('${groups[i]} ${groups[i + 1]}'), findsOneWidget);
      }
      expect(find.textContaining('BEGIN PUBLIC KEY'), findsOneWidget);
      expect(find.text(fr.commissioningEnrolNow), findsOneWidget);
      expect(find.text(fr.commissioningFingerprintCaption), findsOneWidget);
      // Aucune saisie ni adresse sur cet écran.
      expect(find.byType(TextField), findsNothing);
      expect(shown(tester).toLowerCase(), isNot(contains('keycloak')));
    });

    testWidgets('« Copier la clé publique » : seul le PEM entre dans le presse-papiers, rien n’est lu', (tester) async {
      usePhone(tester);
      await pumpGate(tester);
      await enter(tester, fakeClientId);
      await tapLabel(tester, fr.commissioningValidate);
      await tester.pumpAndSettle();
      platformCalls.clear();

      await tapLabel(tester, fr.commissioningCopy);
      await tester.pump();

      expect(platformCalls.where((String c) => c == 'Clipboard.setData'), hasLength(1));
      expect(platformCalls.where((String c) => c == 'Clipboard.getData'), isEmpty);
      expect(clipboard, keys.current.pem);
      expect(clipboard, isNot(contains(fakeClientId)));
      expect(find.text(fr.commissioningCopied), findsOneWidget);
    });

    testWidgets('« Clé publique copiée. » se pose au-dessus de « Aller à la connexion », sans le recouvrir', (tester) async {
      usePhone(tester);
      await pumpGate(tester);
      await enter(tester, fakeClientId);
      await tapLabel(tester, fr.commissioningValidate);
      await tester.pumpAndSettle();

      await tapLabel(tester, fr.commissioningCopy);
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 400));

      final Rect message = tester.getRect(find.byType(SnackBar));
      final Rect goToLogin = tester.getRect(find.text(fr.commissioningGoToLogin));
      expect(message.bottom, lessThanOrEqualTo(goToLogin.top));
      expect(find.text(fr.commissioningCopied), findsOneWidget);
      // Laisse le message se retirer avant la fin du test.
      await tester.pump(const Duration(seconds: 6));
      await tester.pumpAndSettle();
    });

    testWidgets('échec de création : rien de verrouillé, réessayer, puis clé créée', (tester) async {
      usePhone(tester);
      keys.failing = true;
      await pumpGate(tester);
      await enter(tester, fakeClientId);
      await tapLabel(tester, fr.commissioningValidate);
      await tester.pumpAndSettle();

      expect(find.text(fr.commissioningFailureTitle), findsOneWidget);
      expect(find.text(fr.commissioningNotLockedYet), findsOneWidget);
      expect(store.writes, 0);

      keys.failing = false;
      await tapLabel(tester, fr.loginRetry);
      await tester.pumpAndSettle();

      expect(find.text(fr.commissioningKeyCreated), findsOneWidget);
      expect(store.writes, 1);
    });

    testWidgets('« Modifier l’identifiant » après un échec : la saisie revient avec le texte', (tester) async {
      usePhone(tester);
      keys.failing = true;
      await pumpGate(tester);
      await enter(tester, fakeClientId);
      await tapLabel(tester, fr.commissioningValidate);
      await tester.pumpAndSettle();

      await tapLabel(tester, fr.commissioningEditId);
      await tester.pumpAndSettle();

      expect(find.byType(TextField), findsOneWidget);
      expect(tester.widget<TextField>(find.byType(TextField)).controller?.text, fakeClientId);
    });

    testWidgets('« Aller à la connexion » ouvre l’app avec l’identifiant verrouillé', (tester) async {
      usePhone(tester);
      await pumpGate(tester);
      await enter(tester, fakeClientId);
      await tapLabel(tester, fr.commissioningValidate);
      await tester.pumpAndSettle();
      expect(received, isNull);

      await tapLabel(tester, fr.commissioningGoToLogin);
      await tester.pumpAndSettle();

      expect(received?.clientId, fakeClientId);
    });
  });

  group('accessibilité', () {
    Future<void> toKeyScreen(WidgetTester tester) async {
      await pumpGate(tester);
      await enter(tester, fakeClientId);
      await tapLabel(tester, fr.commissioningValidate);
      await tester.pumpAndSettle();
    }

    for (final double scale in <double>[1.0, 1.3, 2.0]) {
      testWidgets('écran de la clé à ${(scale * 100).round()} % : aucun débordement, boutons de 64 dp au moins', (tester) async {
        usePhone(tester, scale: scale);
        await toKeyScreen(tester);

        expect(tester.takeException(), isNull);
        for (final String label in <String>[fr.commissioningGoToLogin, fr.commissioningCopy]) {
          await tester.ensureVisible(find.text(label));
          final Size size = tester.getSize(find.ancestor(of: find.text(label), matching: find.byType(TextButton)));
          expect(size.height, greaterThanOrEqualTo(64), reason: label);
        }
      });

      testWidgets('saisie à ${(scale * 100).round()} % : aucun débordement, bouton principal de 72 dp', (tester) async {
        usePhone(tester, scale: scale);
        await pumpGate(tester);
        await enter(tester, fakeClientId);

        expect(tester.takeException(), isNull);
        final Size size = tester.getSize(
          find.ancestor(of: find.text(fr.commissioningValidate), matching: find.byType(TextButton)),
        );
        expect(size.height, greaterThanOrEqualTo(72));
      });
    }

    testWidgets('l’empreinte se lit groupe par groupe au lecteur d’écran, telle qu’affichée', (tester) async {
      usePhone(tester);
      final SemanticsHandle handle = tester.ensureSemantics();
      await toKeyScreen(tester);

      final List<String> groups = FingerprintText.groups(keys.current.fingerprint);
      expect(find.bySemanticsLabel(groups.join(' ')), findsOneWidget);
      handle.dispose();
    });
  });

  group('clé remplacée', () {
    testWidgets('titre « Clé remplacée », empreinte de la nouvelle clé, ligne du pied', (tester) async {
      usePhone(tester);
      await pumpGate(tester);
      await enter(tester, fakeClientId);
      await tapLabel(tester, fr.commissioningValidate);
      await tester.pumpAndSettle();
      final String oldFingerprint = keys.current.fingerprint;
      // Relance de l'app avec une autre clé dans le Keystore.
      keys.current = fakeKey(2);
      await tester.pumpWidget(const SizedBox.shrink());
      await pumpGate(tester);

      expect(find.text(fr.commissioningReplacedTitle), findsOneWidget);
      expect(find.text(fr.commissioningReplacedNote), findsOneWidget);
      final List<String> groups = FingerprintText.groups(keys.current.fingerprint);
      expect(find.text('${groups[0]} ${groups[1]}'), findsOneWidget);
      expect(find.text('${FingerprintText.groups(oldFingerprint)[0]} ${FingerprintText.groups(oldFingerprint)[1]}'), findsNothing);
    });
  });
}
