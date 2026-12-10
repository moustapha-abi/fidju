import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/payment/wave_qr_gateway.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/service/close_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeCashGateway, IdleWaveQrGateway;
import '../ride/ride_fakes.dart' show FakeRideGateway, demoRideId, waveCompleted;
import 'service_captures_test.dart' show capture, loadFonts;
import 'service_fakes.dart';

/// Captures de l'écran « Fermeture refusée » pour un paiement Wave en attente (issue
/// #583, partie 3) : une course désignée (« Encaisser en espèces » en geste clé), puis
/// plusieurs courses (comportement d'avant, aucun encaissement). Téléphone en portrait,
/// 360 × 800 dp, données fictives.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. Le dossier est celui de l'action `captures-tests` du workflow
/// `mobile-outillage.yml`.
const String folder = '../../../../../docs/design/captures/2026-12-10-chauffeur-refus-wave-encaisser';

void main() {
  setUpAll(() async {
    await DakarTime.ensureInitialized();
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');

  Finder button(String label) => find.widgetWithText(ServiceButton, label);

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

  Future<void> refusedWith(WidgetTester tester, List<PendingWaveRide> rides) async {
    final FakeCloseGateway close = FakeCloseGateway()
      ..answer = ((int km) => CloseRefused(
        CloseFailure.wavePaymentPending,
        pendingWaveRides: rides,
        traceId: 'DEMO-TRACE-11',
      ));
    await pumpService(
      tester,
      FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
      boundaryKey: boundary,
      close: close,
      extra: <Override>[
        cashGatewayProvider.overrideWithValue(FakeCashGateway()),
        waveQrGatewayProvider.overrideWithValue(IdleWaveQrGateway()),
        rideGatewayProvider.overrideWithValue(FakeRideGateway(ride: waveCompleted())),
      ],
    );
    await tester.tap(button(fr.serviceCloseShift));
    await tester.pumpAndSettle();
    await typeKm(tester, '12538');
    await tester.tap(button(fr.serviceOdometerValidate));
    await tester.pumpAndSettle();
  }

  testWidgets('capture refus Wave, une course : encaisser en especes', (tester) async {
    await refusedWith(tester, const <PendingWaveRide>[
      PendingWaveRide(rideId: demoRideId, amountDueXof: 500),
    ]);
    await shoot(tester, '01-refus-wave-une-course');
  }, skip: !capture);

  testWidgets('capture refus Wave, plusieurs courses : aucun encaissement', (tester) async {
    await refusedWith(tester, const <PendingWaveRide>[
      PendingWaveRide(rideId: demoRideId, amountDueXof: 500),
      PendingWaveRide(rideId: 'autre-course', amountDueXof: 700),
    ]);
    await shoot(tester, '02-refus-wave-plusieurs-courses');
  }, skip: !capture);

  testWidgets('capture encaissement ouvert depuis le refus', (tester) async {
    await refusedWith(tester, const <PendingWaveRide>[
      PendingWaveRide(rideId: demoRideId, amountDueXof: 500),
    ]);
    await tester.tap(button(fr.closeRefusedWaveCash));
    await tester.pumpAndSettle();
    await shoot(tester, '03-encaissement-depuis-le-refus');
  }, skip: !capture);
}
