import 'dart:async';
import 'dart:ui' as ui;

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/account/account_gateway.dart';

import '../../support/capture_fonts.dart';
import 'account_fakes.dart';

/// Captures de la suppression du compte (L1-ACC-03), aux numéros de la maquette
/// (`docs/design/captures/2026-12-28-passager-suppression-compte/`), 360 × 800 dp, densité 2.
///
/// Sans option, chaque test vérifie seulement que l'état s'affiche sans erreur. Pour produire les
/// PNG (vraies polices, vraies icônes) :
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/features/account/account_deletion_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String _folder =
    '../../../../../docs/design/captures/2026-12-29-passager-suppression-compte-app';

Future<void> _png(WidgetTester tester, String name) async {
  expect(tester.takeException(), isNull);
  if (!_capture) return;
  await tester.runAsync(() async {
    final BuildContext context = tester.element(find.byType(Navigator).first);
    await precacheImage(
      const AssetImage('assets/logo/logo-fidju-complet.png', package: 'fidju_shared'),
      context,
    );
    await precacheImage(
      const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
      context,
    );
  });
  await tester.pump(const Duration(milliseconds: 300));
  final RenderRepaintBoundary boundary = tester.renderObject<RenderRepaintBoundary>(
    find.byKey(accountFrameKey),
  );
  final ui.Image image = (await tester.runAsync(() => boundary.toImage(pixelRatio: 2)))!;
  await expectLater(image, matchesGoldenFile('$_folder/$name.png'));
  image.dispose();
}

/// `name.png`, puis `name-bas.png` (défilé jusqu'en bas) quand l'écran défile.
Future<void> _shoot(WidgetTester tester, String name) async {
  await _png(tester, name);
  final Iterable<ScrollableState> scrollables = tester.stateList<ScrollableState>(
    find.byType(Scrollable).hitTestable(),
  );
  bool moved = false;
  for (final ScrollableState scrollable in scrollables) {
    final ScrollPosition position = scrollable.position;
    if (position.maxScrollExtent > position.pixels + 1) {
      position.jumpTo(position.maxScrollExtent);
      moved = true;
    }
  }
  if (!moved) return;
  await frames(tester, 3);
  await _png(tester, '$name-bas');
}

const List<(double, String)> _scales = <(double, String)>[(1, '100'), (1.3, '130'), (2, '200')];

void main() {
  // Aucune bannière de débogage sur les captures.
  setUpAll(() => WidgetsApp.debugAllowBannerOverride = false);
  tearDownAll(() => WidgetsApp.debugAllowBannerOverride = true);
  setUpAll(loadCaptureFonts);

  Future<AccountRig> confirmation(
    WidgetTester tester,
    double scale, {
    List<DeletionResult> answers = const <DeletionResult>[],
    DeletionTerms terms = const DeletionTerms(),
    int sends = 0,
  }) async {
    final AccountRig rig = AccountRig();
    rig.gateway.answers.addAll(answers);
    rig.gateway.termsAnswer = terms;
    await pumpAccountApp(tester, rig, textScale: scale);
    await openConfirmation(tester);
    for (int i = 0; i < sends; i++) {
      await tapName(tester, 'account-deletion-confirm');
    }
    return rig;
  }

  testWidgets('capture : accueil, entrée « Compte »', (WidgetTester tester) async {
    await pumpAccountApp(tester, AccountRig());
    await _shoot(tester, '00-accueil-entree-compte-100');
  });

  for (final (double s, String x) in _scales) {
    testWidgets('capture : compte, $x %', (WidgetTester tester) async {
      await pumpAccountApp(tester, AccountRig(), textScale: s);
      await openAccount(tester);
      await _shoot(tester, '01-compte-$x');
    });

    testWidgets('capture : confirmation, $x %', (WidgetTester tester) async {
      await confirmation(tester, s);
      await _shoot(tester, '02-confirmation-$x');
    });

    testWidgets('capture : sans réseau, $x %', (WidgetTester tester) async {
      final AccountRig rig = await confirmation(tester, s);
      rig.goOffline();
      await frames(tester);
      await _shoot(tester, '04-sans-reseau-$x');
    });

    testWidgets('capture : erreur du serveur, $x %', (WidgetTester tester) async {
      await confirmation(
        tester,
        s,
        answers: <DeletionResult>[const DeletionFailed(keyKept: true)],
        sends: 1,
      );
      await _shoot(tester, '05-erreur-serveur-$x');
    });

    testWidgets('capture : réponse non reçue puis erreur, $x %', (WidgetTester tester) async {
      await confirmation(
        tester,
        s,
        answers: <DeletionResult>[
          const DeletionUnconfirmed(),
          const DeletionFailed(keyKept: true),
        ],
        sends: 2,
      );
      await _shoot(tester, '06-reponse-non-recue-puis-erreur-$x');
    });

    testWidgets('capture : refus course en cours, $x %', (WidgetTester tester) async {
      await confirmation(
        tester,
        s,
        answers: <DeletionResult>[const DeletionRefusedForRide(unpaid: false)],
        sends: 1,
      );
      await _shoot(tester, '07-refus-course-en-cours-$x');
    });

    testWidgets('capture : refus course non payée, $x %', (WidgetTester tester) async {
      await confirmation(
        tester,
        s,
        answers: <DeletionResult>[const DeletionRefusedForRide(unpaid: true)],
        sends: 1,
      );
      await _shoot(tester, '08-refus-course-non-payee-$x');
    });

    testWidgets('capture : compte supprimé, $x %', (WidgetTester tester) async {
      await confirmation(tester, s, sends: 1);
      await _shoot(tester, '09-compte-supprime-$x');
    });
  }

  testWidgets('capture : durées réglées (valeurs fictives)', (WidgetTester tester) async {
    await confirmation(
      tester,
      1,
      terms: const DeletionTerms(processingDelayDays: 30, retentionMonths: 120),
    );
    await _shoot(tester, '02-confirmation-durees-fictives-100');
  });

  testWidgets('capture : envoi en cours', (WidgetTester tester) async {
    final AccountRig rig = await confirmation(tester, 1);
    rig.gateway.gate = Completer<void>();
    await tapName(tester, 'account-deletion-confirm');
    await _shoot(tester, '03-envoi-en-cours-100');
    rig.gateway.gate!.complete();
    await frames(tester);
  });

  testWidgets('capture : réponse non reçue', (WidgetTester tester) async {
    await confirmation(
      tester,
      1,
      answers: <DeletionResult>[const DeletionUnconfirmed()],
      sends: 1,
    );
    await _shoot(tester, '06-reponse-non-recue-100');
  });

  for (final (double s, String x) in <(double, String)>[(1, '100'), (2, '200')]) {
    testWidgets('capture : connexion, compte désactivé, $x %', (WidgetTester tester) async {
      final AccountRig rig = AccountRig();
      await pumpAccountApp(tester, rig, textScale: s);
      await rig.endSession(SessionEndReason.accountDisabled);
      await frames(tester);
      await _shoot(tester, '11-connexion-compte-desactive-$x');
    });
  }

  testWidgets('capture : retour à la connexion', (WidgetTester tester) async {
    await confirmation(tester, 1, sends: 1);
    await tapName(tester, 'account-deletion-login');
    await _shoot(tester, '10-retour-connexion-100');
  });
}
