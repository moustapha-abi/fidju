import 'dart:async';

import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/features/service/widgets/service_scaffold.dart';
import 'package:chauffeur/features/tracking/tracking_providers.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_captures_test.dart' show capture, loadFonts;
import '../service/service_fakes.dart';

/// Captures des états d'exception de l'écran « Disponible » : « Position introuvable »,
/// « Localisation coupée », autorisation refusée (choix ouvert, aussi à texte agrandi), « Réessayer » en cours et « Disponible » revenu
/// (téléphone en portrait, 360 × 800 dp, sans bandeau de débogage, données fictives).
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées.
const String folder = '../../../../../docs/design/captures/2026-12-07-mobile-chauffeur-position';

void main() {
  setUpAll(() async {
    await DakarTime.ensureInitialized();
    if (capture) await loadFonts();
  });

  const Key boundary = ValueKey<String>('capture');

  Future<StreamController<PositionProblem?>> pumpAvailable(
    WidgetTester tester, {
    double textScale = 1.0,
    Future<void> Function()? retry,
  }) async {
    final StreamController<PositionProblem?> problems = StreamController<PositionProblem?>.broadcast();
    addTearDown(problems.close);
    await pumpService(
      tester,
      FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
      positionProblems: problems.stream,
      positionRetry: retry,
      textScale: textScale,
      boundaryKey: boundary,
    );
    return problems;
  }

  Future<void> shoot(WidgetTester tester, String name) async {
    await tester.runAsync(() async {
      final BuildContext context = tester.element(find.byKey(boundary));
      await precacheImage(
        const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
        context,
      );
    });
    await tester.pump();
    expect(tester.takeException(), isNull);
    await expectLater(find.byKey(boundary), matchesGoldenFile('$folder/$name.png'));
  }

  Future<void> announce(
    WidgetTester tester,
    StreamController<PositionProblem?> problems,
    PositionProblem? problem,
  ) async {
    problems.add(problem);
    await tester.pumpAndSettle();
  }

  testWidgets('capture position introuvable', (tester) async {
    final StreamController<PositionProblem?> problems = await pumpAvailable(tester);
    await announce(tester, problems, PositionProblem.notFound);
    await shoot(tester, '01-position-introuvable');
  }, skip: !capture);

  testWidgets('capture localisation coupee', (tester) async {
    final StreamController<PositionProblem?> problems = await pumpAvailable(tester);
    await announce(tester, problems, PositionProblem.serviceDisabled);
    await shoot(tester, '02-localisation-coupee');
  }, skip: !capture);

  testWidgets('capture autorisation refusee', (tester) async {
    final StreamController<PositionProblem?> problems = await pumpAvailable(tester);
    await announce(tester, problems, PositionProblem.denied);
    await shoot(tester, '03-autorisation-refusee');
  }, skip: !capture);

  testWidgets('capture disponible revenu', (tester) async {
    final StreamController<PositionProblem?> problems = await pumpAvailable(tester);
    await announce(tester, problems, PositionProblem.notFound);
    await announce(tester, problems, null);
    await shoot(tester, '04-disponible-revenu');
  }, skip: !capture);

  testWidgets('capture reessayer en cours', (tester) async {
    final Completer<void> reading = Completer<void>();
    final StreamController<PositionProblem?> problems = await pumpAvailable(tester, retry: () => reading.future);
    await announce(tester, problems, PositionProblem.notFound);
    await tester.tap(find.byType(ServiceButton));
    // Pas de pumpAndSettle : l'anneau de progression s'anime tant que la lecture dure.
    await tester.pump();
    await shoot(tester, '05-reessayer-en-cours');
    reading.complete();
    await tester.pumpAndSettle();
  }, skip: !capture);

  testWidgets('capture autorisation refusee texte agrandi', (tester) async {
    final StreamController<PositionProblem?> problems = await pumpAvailable(tester, textScale: 2.0);
    await announce(tester, problems, PositionProblem.denied);
    await shoot(tester, '06-autorisation-refusee-texte-agrandi');
  }, skip: !capture);

  testWidgets('capture position introuvable texte agrandi', (tester) async {
    final StreamController<PositionProblem?> problems = await pumpAvailable(tester, textScale: 2.0);
    await announce(tester, problems, PositionProblem.notFound);
    await shoot(tester, '07-position-introuvable-texte-agrandi');
  }, skip: !capture);

  testWidgets('capture localisation coupee texte agrandi', (tester) async {
    final StreamController<PositionProblem?> problems = await pumpAvailable(tester, textScale: 2.0);
    await announce(tester, problems, PositionProblem.serviceDisabled);
    await shoot(tester, '08-localisation-coupee-texte-agrandi');
  }, skip: !capture);

  testWidgets('capture autorisation refusee texte agrandi apres defilement', (tester) async {
    final StreamController<PositionProblem?> problems = await pumpAvailable(tester, textScale: 2.0);
    await announce(tester, problems, PositionProblem.denied);
    final ScrollableState body = tester.state<ScrollableState>(
      find.descendant(of: find.byType(ServiceScaffold), matching: find.byType(Scrollable)).first,
    );
    body.position.jumpTo(body.position.maxScrollExtent);
    await tester.pump();
    await tester.pump();
    await shoot(tester, '09-autorisation-refusee-texte-agrandi-defile');
  }, skip: !capture);
}
