import 'package:chauffeur/features/service/widgets/connected_driver_line.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'service_fakes.dart';

/// « Connecté : Prénom N. » sur l'accueil et dans « Ce n'est pas moi » (issue #837).
void main() {
  setUpAll(DakarTime.ensureInitialized);

  final AppLocalizations fr = frTexts();
  Finder button(String label) => find.widgetWithText(ServiceButton, label);
  Finder inDialog(Finder finder) => find.descendant(of: find.byType(Dialog), matching: finder);

  testWidgets('accueil : la ligne est au-dessus de « Prendre mon service »', (tester) async {
    await pumpService(tester, FakeShiftGateway(), driver: FakeConnectedDriverGateway(label: 'Modou D.'));

    final Finder line = find.text(fr.serviceConnectedDriver('Modou D.'));
    expect(line, findsOneWidget);
    expect(fr.serviceConnectedDriver('Modou D.'), 'Connecté\u00a0: Modou D.');
    expect(tester.getBottomLeft(line).dy, lessThan(tester.getTopLeft(button(fr.serviceStart)).dy));
  });

  testWidgets('nom inconnu : aucune ligne, ni sur l\'accueil ni dans la confirmation', (tester) async {
    await pumpService(
      tester,
      FakeShiftGateway(),
      driver: FakeConnectedDriverGateway()..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
    );
    expect(find.byType(ConnectedDriverLine), findsNothing);
    expect(find.textContaining('Connecté'), findsNothing);

    await tester.tap(button(fr.servicePlanningNotMe));
    await tester.pumpAndSettle();
    expect(inDialog(find.text(fr.servicePlanningNotMeTitle)), findsOneWidget);
    expect(find.byType(ConnectedDriverLine), findsNothing);
  });

  testWidgets('confirmation « Ce n\'est pas moi » : le nom est rappelé', (tester) async {
    await pumpService(tester, FakeShiftGateway(), driver: FakeConnectedDriverGateway(label: 'Modou D.'));

    await tester.tap(button(fr.servicePlanningNotMe));
    await tester.pumpAndSettle();

    expect(inDialog(find.text(fr.serviceConnectedDriver('Modou D.'))), findsOneWidget);
  });

  testWidgets('accueil « Votre service » sans réseau : le texte gardé est affiché', (tester) async {
    final DriverLabelTrace trace = DriverLabelTrace();
    await trace.store.write(userId: demoDriverId, label: 'Modou D.');

    await pumpService(
      tester,
      FakeShiftGateway()..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
      driver: FakeConnectedDriverGateway()..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
      driverTrace: trace,
    );

    expect(find.text(fr.serviceUnreadTitle), findsOneWidget);
    expect(find.text(fr.serviceConnectedDriver('Modou D.')), findsOneWidget);
  });

  testWidgets('360 × 800 à 130 %, prénom composé long : rien ne déborde, texte entier', (tester) async {
    const String name = 'Mamadou Lamine D.';
    await pumpService(
      tester,
      FakeShiftGateway(),
      planning: FakePlanningGateway(shifts: demoPlanning()),
      driver: FakeConnectedDriverGateway(label: name),
      textScale: 1.3,
    );
    expect(tester.takeException(), isNull);

    final Finder line = find.text(fr.serviceConnectedDriver(name));
    expect(line, findsOneWidget);
    final Rect box = tester.getRect(line);
    expect(box.left, greaterThanOrEqualTo(0));
    expect(box.right, lessThanOrEqualTo(360));
    expect(box.bottom, lessThan(tester.getTopLeft(button(fr.serviceStart)).dy));
    for (final String label in <String>[fr.serviceStart, fr.servicePlanningNotMe]) {
      expect(tester.getSize(button(label)).height, greaterThanOrEqualTo(48));
      expect(tester.getRect(button(label)).bottom, lessThanOrEqualTo(800));
    }

    await tester.tap(button(fr.servicePlanningNotMe));
    await tester.pumpAndSettle();
    expect(tester.takeException(), isNull);
    expect(inDialog(find.text(fr.serviceConnectedDriver(name))), findsOneWidget);
  });
}
