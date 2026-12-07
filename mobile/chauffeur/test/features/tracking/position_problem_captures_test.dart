import 'dart:async';

import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/tracking/tracking_providers.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_captures_test.dart' show capture, loadFonts;
import '../service/service_fakes.dart';

/// Captures des états d'exception de l'écran « Disponible » : « Position introuvable »,
/// « Localisation coupée », autorisation refusée (choix ouvert) et « Disponible » revenu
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

  Future<StreamController<PositionProblem?>> pumpAvailable(WidgetTester tester) async {
    final StreamController<PositionProblem?> problems = StreamController<PositionProblem?>.broadcast();
    addTearDown(problems.close);
    await pumpService(
      tester,
      FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
      positionProblems: problems.stream,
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
}
