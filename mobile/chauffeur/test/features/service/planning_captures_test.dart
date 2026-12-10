
import 'package:chauffeur/features/service/planning/planning_controller.dart';
import 'package:chauffeur/features/service/planning/planning_models.dart';
import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import 'service_captures_test.dart' show capture, loadFonts;
import 'service_fakes.dart';

/// Captures du planning du chauffeur sur l'accueil hors service (L1-DRV-04, partie 4),
/// téléphone en portrait, 360 × 800 dp, sans bandeau de débogage, données fictives.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. Le dossier est celui de l'action `captures-tests` du workflow
/// `mobile-outillage.yml`. Référence : `docs/design/captures/2026-11-12-chauffeur-service-portrait/`
/// (`01-planning-nominal-fr.png`, `02-planning-sans-reseau-fr.png`).
const String folder = '../../../../../docs/design/captures/2026-12-10-lot1-chauffeur-planning';

void main() {
  setUpAll(() async {
    await DakarTime.ensureInitialized();
    if (capture) await loadFonts();
  });

  const Key boundary = ValueKey<String>('capture');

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

  /// Samedi 5 décembre 2026 (aujourd'hui), dimanche (demain) et mardi, tricycle 02.
  List<PlannedShift> planning() => <PlannedShift>[
    demoPlannedShift(startsAt: DateTime.utc(2026, 12, 5, 7), endsAt: DateTime.utc(2026, 12, 5, 15)),
    demoPlannedShift(
      id: 'cccccccc-2222-4333-8444-000000000002',
      startsAt: DateTime.utc(2026, 12, 6, 7),
      endsAt: DateTime.utc(2026, 12, 6, 15),
    ),
    demoPlannedShift(
      id: 'cccccccc-2222-4333-8444-000000000003',
      startsAt: DateTime.utc(2026, 12, 8, 7),
      endsAt: DateTime.utc(2026, 12, 8, 15),
    ),
  ];

  testWidgets('capture planning nominal', (tester) async {
    await pumpService(
      tester,
      FakeShiftGateway(),
      planning: FakePlanningGateway(shifts: planning()),
      boundaryKey: boundary,
    );
    await shoot(tester, '01-planning-nominal');
  }, skip: !capture);

  testWidgets('capture planning sans reseau avec derniere version', (tester) async {
    DateTime now = DateTime.utc(2026, 12, 5, 6, 12);
    final FakePlanningGateway gateway = FakePlanningGateway(shifts: planning());
    final ProviderContainer container = await pumpService(
      tester,
      FakeShiftGateway()..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
      planning: gateway,
      boundaryKey: boundary,
      extra: <Override>[serviceClockProvider.overrideWithValue(() => now)],
    );
    // Version reçue à 06:12, puis le réseau tombe : la lecture de 07:04 échoue.
    now = DateTime.utc(2026, 12, 5, 7, 4);
    gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
    await container.read(planningControllerProvider.notifier).refresh();
    await tester.pumpAndSettle();
    await shoot(tester, '02-planning-sans-reseau');
  }, skip: !capture);

  testWidgets('capture planning sans reseau et sans version', (tester) async {
    await pumpService(
      tester,
      FakeShiftGateway()..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
      planning: FakePlanningGateway()..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
      boundaryKey: boundary,
    );
    await shoot(tester, '03-planning-sans-reseau-sans-version');
  }, skip: !capture);

  testWidgets('capture aucun creneau', (tester) async {
    await pumpService(tester, FakeShiftGateway(), planning: FakePlanningGateway(), boundaryKey: boundary);
    await shoot(tester, '04-planning-aucun-creneau');
  }, skip: !capture);

  // Garde le fichier compilé et exécuté sans les captures : les états se montent sans erreur.
  testWidgets('les états de capture se montent sans erreur', (tester) async {
    final AppLocalizations fr = frTexts();
    await pumpService(tester, FakeShiftGateway(), planning: FakePlanningGateway(shifts: planning()), boundaryKey: boundary);
    expect(find.text(fr.planningTitle), findsOneWidget);
    expect(find.text('Mardi 8 décembre'), findsOneWidget);
  });
}
