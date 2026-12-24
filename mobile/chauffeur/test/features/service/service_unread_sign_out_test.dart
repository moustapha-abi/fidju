import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_screen.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import 'service_fakes.dart';

// « Me déconnecter » sur « Votre service » (issue #699) : un service fermé ailleurs reste à solder et son
// récapitulatif est illisible (par exemple le téléphone est passé sur un autre tricycle). Le chauffeur n'est
// jamais bloqué : même bouton, même confirmation et même logique que sur « Lecture impossible ».
void main() {
  setUpAll(DakarTime.ensureInitialized);

  const NetworkUnavailable offline = NetworkUnavailable(NetworkFailure.unreachable);
  final AppLocalizations fr = frTexts();
  Finder button(String label) => find.widgetWithText(ServiceButton, label);
  Finder inDialog(String label) => find.descendant(of: find.byType(Dialog), matching: button(label));

  late FakeSignOut signOut;
  setUp(() => signOut = FakeSignOut());

  /// Service appris fermé ailleurs, récapitulatif illisible : « Votre service » avec un service à solder.
  Future<ProviderContainer> pumpUnreadToSettle(
    WidgetTester tester, {
    Future<int> Function()? pending,
  }) async {
    final FakeShiftGateway gateway = FakeShiftGateway(context: ServiceContext(openShift: demoShift()));
    final ProviderContainer c = await pumpService(
      tester,
      gateway,
      close: FakeCloseGateway()..summaryError = offline,
      signOut: signOut,
      extra: <Override>[pendingActionCountProvider.overrideWithValue(pending ?? () async => 0)],
    );
    gateway.context = const ServiceContext(tablet: TabletInfo(vehicle: demoVehicle, lastOdometerKm: demoLastKm));
    await c.read(serviceControllerProvider.notifier).recheckOpenShift();
    await tester.pumpAndSettle();
    expect(find.text(fr.serviceUnreadTitle), findsOneWidget);
    return c;
  }

  testWidgets('« Me déconnecter » est offert (64 dp), demande confirmation, puis met fin à la session', (tester) async {
    await pumpUnreadToSettle(tester);

    expect(button(fr.serviceSignOut), findsOneWidget);
    expect(tester.getSize(button(fr.serviceSignOut)).height, greaterThanOrEqualTo(64));
    expect(button(fr.serviceStart), findsOneWidget);
    expect(button(fr.serviceRefresh), findsOneWidget);

    await tester.tap(button(fr.serviceSignOut));
    await tester.pumpAndSettle();
    expect(find.text(fr.serviceSignOutConfirmText), findsOneWidget);
    expect(signOut.calls, 0);

    await tester.tap(inDialog(fr.serviceSignOutCancel));
    await tester.pumpAndSettle();
    expect(find.text(fr.serviceSignOutConfirmText), findsNothing);
    expect(signOut.calls, 0);

    await tester.tap(button(fr.serviceSignOut));
    await tester.pumpAndSettle();
    await tester.tap(inDialog(fr.serviceSignOut));
    await tester.pumpAndSettle();

    expect(signOut.calls, 1);
    expect(tester.takeException(), isNull);
  });

  testWidgets('une action pas encore envoyée est annoncée avant de confirmer : elle serait perdue', (tester) async {
    await pumpUnreadToSettle(tester, pending: () async => 2);

    await tester.tap(button(fr.serviceSignOut));
    await tester.pumpAndSettle();

    expect(find.text(fr.serviceSignOutPending(2)), findsOneWidget);
    expect(signOut.calls, 0);
  });

  testWidgets('nombre d\'actions en attente illisible : dit, sans rien affirmer', (tester) async {
    await pumpUnreadToSettle(tester, pending: () async => throw StateError('file illisible'));

    await tester.tap(button(fr.serviceSignOut));
    await tester.pumpAndSettle();

    expect(find.text(fr.serviceSignOutPendingUnknown), findsOneWidget);
    expect(signOut.calls, 0);
  });

  testWidgets('la fin de session qui échoue est dite, jamais avalée', (tester) async {
    signOut.fail = true;
    await pumpUnreadToSettle(tester);

    await tester.tap(button(fr.serviceSignOut));
    await tester.pumpAndSettle();
    await tester.tap(inDialog(fr.serviceSignOut));
    await tester.pumpAndSettle();

    expect(signOut.calls, 1);
    expect(find.text(fr.serviceSignOutFailedTitle), findsOneWidget);
  });

  testWidgets('« Votre service » sans service à solder (coupure au démarrage) : écran inchangé', (tester) async {
    await pumpService(tester, FakeShiftGateway()..loadError = offline, signOut: signOut);

    expect(find.text(fr.serviceUnreadTitle), findsOneWidget);
    expect(button(fr.serviceSignOut), findsNothing);
  });
}
