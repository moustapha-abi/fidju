import 'package:chauffeur/features/ride/ride_controller.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'ride_captures_test.dart' show capture, loadFonts;
import 'ride_fakes.dart';

/// Captures de la course gardée à l'écran après un échec de lecture du cœur (L1-RID-04, #642) :
/// « Vers le passager » et « Sur place » avec le message et « Actualiser » (aussi à 130 % de
/// texte), puis « Course annulée » reçue en direct suivie d'une lecture en 503 (rien de plus à
/// l'écran). Téléphone en portrait, 360 × 800 dp, sans bandeau de débogage, données fictives.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. Le dossier est celui de l'action `captures-tests` du workflow
/// `mobile-outillage.yml`. La carte de la maquette n'existe pas encore : les captures
/// montrent le panneau noir sans carte.
const String folder = '../../../../../docs/design/captures/2026-12-15-chauffeur-course-gardee';

void main() {
  setUpAll(() async {
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');
  const ApiProblem unavailable = ApiProblem(status: 503, code: 'SERVICE_UNAVAILABLE');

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

  /// Ouvre la course, puis fait échouer sa relecture en 503.
  Future<void> keptAfterFailure(
    WidgetTester tester, {
    RideStatus status = RideStatus.accepted,
    double textScale = 1.0,
  }) async {
    final FakeRideGateway gateway = FakeRideGateway(ride: demoRide(status: status));
    final ProviderContainer container = await pumpRide(
      tester,
      gateway,
      boundaryKey: boundary,
      textScale: textScale,
    );
    gateway.loadError = unavailable;
    await container.read(rideControllerProvider.notifier).reload();
    await tester.pumpAndSettle();
    expect(find.text(fr.rideFailureUnexpected), findsOneWidget);
    expect(find.widgetWithText(RideButton, fr.rideRefresh), findsOneWidget);
    expect(find.text(fr.rideOfflineBanner), findsNothing);
  }

  testWidgets('capture vers le passager, lecture en echec', (tester) async {
    await keptAfterFailure(tester);
    await shoot(tester, '01-vers-le-passager-lecture-en-echec');
  }, skip: !capture);

  testWidgets('capture vers le passager, lecture en echec, texte a 130 %', (tester) async {
    await keptAfterFailure(tester, textScale: 1.3);
    await shoot(tester, '02-vers-le-passager-lecture-en-echec-texte-130');
  }, skip: !capture);

  testWidgets('capture sur place, lecture en echec', (tester) async {
    await keptAfterFailure(tester, status: RideStatus.onSite);
    await shoot(tester, '03-sur-place-lecture-en-echec');
  }, skip: !capture);

  testWidgets('capture sur place, lecture en echec, texte a 130 %', (tester) async {
    await keptAfterFailure(tester, status: RideStatus.onSite, textScale: 1.3);
    await shoot(tester, '04-sur-place-lecture-en-echec-texte-130');
  }, skip: !capture);

  testWidgets('capture course annulee recue puis lecture en 503', (tester) async {
    final FakeRideGateway gateway = FakeRideGateway();
    final ProviderContainer container = await pumpRide(tester, gateway, boundaryKey: boundary);
    final RideController controller = container.read(rideControllerProvider.notifier);
    controller.onLiveRide(demoRide(status: RideStatus.cancelled, revision: 5));
    gateway.loadError = unavailable;
    await controller.reload();
    await tester.pumpAndSettle();
    expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);
    expect(find.text(fr.rideOfflineBanner), findsNothing);
    await shoot(tester, '05-course-annulee-recue-lecture-en-503');
  }, skip: !capture);
}
