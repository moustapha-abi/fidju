import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_screen.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_captures_test.dart' show capture, loadFonts;
import 'service_fakes.dart';

/// Captures de « Votre service » avec « Me déconnecter » quand un service fermé ailleurs reste à solder et
/// que son récapitulatif est illisible (issue #699), puis de la confirmation existante (téléphone en
/// portrait, 360 × 800 dp, données fictives, texte à 100 % et 130 %). Aucun texte nouveau.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont ignorées. Le dossier
/// est celui de l'action `captures-tests` du workflow `mobile-outillage.yml`.
const String folder = '../../../../../docs/design/captures/2026-12-18-chauffeur-votre-service-deconnexion';

void main() {
  setUpAll(() async {
    await DakarTime.ensureInitialized();
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');
  const NetworkUnavailable offline = NetworkUnavailable(NetworkFailure.unreachable);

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

  Future<void> pumpUnread(WidgetTester tester, double textScale, {int pending = 0}) async {
    final FakeShiftGateway gateway = FakeShiftGateway(context: ServiceContext(openShift: demoShift()));
    final c = await pumpService(
      tester,
      gateway,
      close: FakeCloseGateway()..summaryError = offline,
      // Écran « Hors réseau » : le planning ne se lit pas non plus.
      planning: FakePlanningGateway()..loadError = offline,
      boundaryKey: boundary,
      textScale: textScale,
      extra: <Override>[pendingActionCountProvider.overrideWithValue(() async => pending)],
    );
    gateway.context = const ServiceContext(tablet: TabletInfo(vehicle: demoVehicle, lastOdometerKm: demoLastKm));
    await c.read(serviceControllerProvider.notifier).recheckOpenShift();
    await tester.pumpAndSettle();
    expect(find.text(fr.serviceUnreadTitle), findsOneWidget);
  }

  for (final double scale in <double>[1.0, 1.3]) {
    final String suffix = scale == 1.0 ? '' : '-texte-130';

    testWidgets('capture votre service avec me déconnecter ($scale)', (tester) async {
      await pumpUnread(tester, scale);
      expect(find.widgetWithText(ServiceButton, fr.serviceSignOut), findsOneWidget);
      await shoot(tester, '01-votre-service-me-deconnecter$suffix');
    }, skip: !capture);

    testWidgets('capture la confirmation avec une action en attente ($scale)', (tester) async {
      await pumpUnread(tester, scale, pending: 1);
      await tester.tap(find.widgetWithText(ServiceButton, fr.serviceSignOut));
      await tester.pumpAndSettle();
      expect(find.text(fr.serviceSignOutPending(1)), findsOneWidget);
      await shoot(tester, '02-confirmation-une-action$suffix');
    }, skip: !capture);
  }
}
