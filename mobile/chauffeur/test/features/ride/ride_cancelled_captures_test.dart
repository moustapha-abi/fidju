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

/// Captures de « Course annulée » par le passager ou l'opérateur, telle que l'app la dessine
/// (L1-RID-04, issue #654, proposition 60 du design) : passager, opérateur, auteur non précisé,
/// sans réseau (« Hors réseau » seul), puis les quatre à 130 % de texte. Téléphone en portrait,
/// 360 × 800 dp, sans bandeau de débogage, données fictives.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont ignorées. Le
/// dossier est celui de l'action `captures-tests` du workflow `mobile-outillage.yml`. La carte de
/// la maquette n'existe pas encore dans l'app : les captures montrent le panneau noir sans carte,
/// donc sans épingle de prise en charge.
const String folder = '../../../../../docs/design/captures/2026-12-16-chauffeur-course-annulee-app';

void main() {
  setUpAll(() async {
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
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

  /// Écran « Course annulée » ; [offline] : la relecture échoue faute de réseau.
  Future<void> cancelledScreen(
    WidgetTester tester, {
    String? role,
    bool offline = false,
    double textScale = 1.0,
  }) async {
    final FakeRideGateway gateway = FakeRideGateway(ride: cancelledRide(role: role));
    final ProviderContainer container = await pumpRide(
      tester,
      gateway,
      boundaryKey: boundary,
      textScale: textScale,
      onAvailable: () {},
    );
    if (offline) {
      gateway.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await container.read(rideControllerProvider.notifier).reload();
      await tester.pumpAndSettle();
      expect(find.text(fr.rideCancelledOffline), findsOneWidget);
    }
    expect(find.text(fr.rideClosedCancelledTitle), findsOneWidget);
    expect(find.widgetWithText(RideButton, fr.cashAvailable), findsOneWidget);
  }

  testWidgets('capture annulee par le passager', (tester) async {
    await cancelledScreen(tester, role: 'PASSENGER');
    expect(find.text(fr.rideCancelledByPassenger), findsOneWidget);
    await shoot(tester, '01-annulee-par-le-passager');
  }, skip: !capture);

  testWidgets('capture annulee par l operateur', (tester) async {
    await cancelledScreen(tester, role: 'OPERATOR');
    expect(find.text(fr.rideCancelledByOperator), findsOneWidget);
    await shoot(tester, '02-annulee-par-l-operateur');
  }, skip: !capture);

  testWidgets('capture auteur non precise', (tester) async {
    await cancelledScreen(tester, role: 'SUPPORT');
    expect(find.text(fr.rideClosedCancelledText), findsOneWidget);
    await shoot(tester, '03-annulee-auteur-non-precise');
  }, skip: !capture);

  testWidgets('capture annulee sans reseau', (tester) async {
    await cancelledScreen(tester, role: 'PASSENGER', offline: true);
    await shoot(tester, '04-annulee-par-le-passager-sans-reseau');
  }, skip: !capture);

  testWidgets('capture annulee par le passager, texte a 130 %', (tester) async {
    await cancelledScreen(tester, role: 'PASSENGER', textScale: 1.3);
    await shoot(tester, '05-annulee-par-le-passager-texte-130');
  }, skip: !capture);

  testWidgets('capture annulee par l operateur, texte a 130 %', (tester) async {
    await cancelledScreen(tester, role: 'OPERATOR', textScale: 1.3);
    await shoot(tester, '06-annulee-par-l-operateur-texte-130');
  }, skip: !capture);

  testWidgets('capture auteur non precise, texte a 130 %', (tester) async {
    await cancelledScreen(tester, role: 'SUPPORT', textScale: 1.3);
    await shoot(tester, '07-annulee-auteur-non-precise-texte-130');
  }, skip: !capture);

  testWidgets('capture annulee sans reseau, texte a 130 %', (tester) async {
    await cancelledScreen(tester, role: 'PASSENGER', offline: true, textScale: 1.3);
    await shoot(tester, '08-annulee-sans-reseau-texte-130');
  }, skip: !capture);
}
