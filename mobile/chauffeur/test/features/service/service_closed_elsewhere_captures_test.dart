import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../queue/queue_fakes.dart' show FakeQueueGateway, cashAction;
import '../ride/ride_captures_test.dart' show capture, loadFonts;
import 'service_fakes.dart';

/// Captures de « Prendre mon service » quand le service a été fermé ailleurs et reste à solder
/// (issue #699) : l'écran existant « En attente d'envoi » quand une action attend dans la file, et
/// l'état existant « Votre service » (lecture impossible) quand le récapitulatif n'est pas lisible
/// (téléphone en portrait, 360 × 800 dp, données fictives). Aucun texte nouveau.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont ignorées. Le dossier
/// est celui de l'action `captures-tests` du workflow `mobile-outillage.yml`.
const String folder = '../../../../../docs/design/captures/2026-12-18-chauffeur-service-ferme-ailleurs';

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

  /// Service fermé ailleurs appris sur « Disponible », puis accueil « Hors service ».
  Future<ProviderContainer> closedElsewhere(
    WidgetTester tester, {
    required FakeCloseGateway close,
    FakeQueueGateway? queue,
    FakePlanningGateway? planning,
    double textScale = 1.0,
  }) async {
    // Le véhicule est lu dès le démarrage : « Prendre mon service » n'est pas grisé, quel que soit le chemin
    // par lequel le service est appris fermé (relecture, ou récapitulatif lu à l'affichage de « Disponible »).
    final FakeShiftGateway gateway = FakeShiftGateway(
      context: ServiceContext(
        openShift: demoShift(),
        tablet: const TabletInfo(vehicle: demoVehicle, lastOdometerKm: demoLastKm),
      ),
    );
    final ProviderContainer c = await pumpService(
      tester,
      gateway,
      close: close,
      queue: queue,
      planning: planning,
      boundaryKey: boundary,
      textScale: textScale,
    );
    gateway.context = const ServiceContext(tablet: TabletInfo(vehicle: demoVehicle, lastOdometerKm: demoLastKm));
    await c.read(serviceControllerProvider.notifier).recheckOpenShift();
    await tester.pumpAndSettle();
    return c;
  }

  for (final double scale in <double>[1.0, 1.3]) {
    final String suffix = scale == 1.0 ? '' : '-texte-130';

    testWidgets('capture en attente d\'envoi depuis « Prendre mon service » ($scale)', (tester) async {
      final FakeCloseGateway close = FakeCloseGateway()..summary = demoSummary();
      final FakeQueueGateway queue = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
      await closedElsewhere(tester, close: close, queue: queue, textScale: scale);
      await tester.tap(find.widgetWithText(ServiceButton, fr.serviceStart));
      await tester.pumpAndSettle();
      expect(find.text(fr.queueBackToService), findsOneWidget);
      await shoot(tester, '01-en-attente-d-envoi$suffix');
    }, skip: !capture);

    testWidgets('capture votre service, lecture impossible ($scale)', (tester) async {
      final FakeCloseGateway close = FakeCloseGateway()..summaryError = offline;
      // Écran « Hors réseau » : le planning ne se lit pas non plus.
      final FakePlanningGateway planning = FakePlanningGateway()..loadError = offline;
      await closedElsewhere(tester, close: close, planning: planning, textScale: scale);
      expect(find.text(fr.serviceUnreadTitle), findsOneWidget);
      await shoot(tester, '02-votre-service-lecture-impossible$suffix');
    }, skip: !capture);
  }
}
