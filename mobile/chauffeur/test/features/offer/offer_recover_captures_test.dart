import 'dart:async';

import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/ride/ride_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_captures_test.dart' show capture, loadFonts;
import '../ride/ride_fakes.dart' as rd show FakeRideGateway;
import '../service/service_fakes.dart' as svc show FakeShiftGateway, demoShift, pumpService;
import 'offer_fakes.dart';

/// Captures de l'écran Disponible quand la relecture du service (course attribuée manquée,
/// L1-DSP-01, #681) échoue : échec du cœur, hors réseau, délai demandé par le cœur
/// (`Retry-After`, « Actualiser » inactif) et refus d'accès (403). Téléphone en portrait,
/// 360 × 800 dp, sans bandeau de débogage, vraies polices, données fictives, à 100 % et à 130 %
/// de texte (à 130 %, l'écran défilé jusqu'à « Actualiser » est numéroté à la suite).
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont ignorées. Le
/// dossier est celui de l'action `captures-tests` du workflow `mobile-outillage.yml`.
const String folder =
    '../../../../../docs/design/captures/2026-12-17-chauffeur-relecture-course-attribuee';

void main() {
  setUpAll(() async {
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');

  Finder button(String label) => find.widgetWithText(TextButton, label);

  Future<ProviderContainer> pumpAvailable(WidgetTester tester, Object error, double scale) async {
    final svc.FakeShiftGateway shifts = svc.FakeShiftGateway(
      context: ServiceContext(openShift: svc.demoShift()),
    );
    final ProviderContainer container = await svc.pumpService(
      tester,
      shifts,
      offers: FakeOfferGateway()..current = null,
      boundaryKey: boundary,
      textScale: scale,
      extra: <Override>[
        offerClockProvider.overrideWithValue(() => demoNow),
        offerTimerFactoryProvider.overrideWithValue(
          (Duration period, void Function(Timer timer) callback) => FakeTimer(),
        ),
        rideGatewayProvider.overrideWithValue(rd.FakeRideGateway()),
        rideClockProvider.overrideWithValue(() => demoNow),
      ],
    );
    await tester.runAsync(() => Future<void>.delayed(Duration.zero));
    await tester.pumpAndSettle();
    // Le rattrapage de la course en cours échoue : « Actualiser » apparaît sur Disponible.
    shifts.loadError = error;
    await container.read(offerControllerProvider.notifier).catchUp();
    await tester.runAsync(() => Future<void>.delayed(Duration.zero));
    await tester.pumpAndSettle();
    return container;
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

  for (final (String suffix, double scale) in <(String, double)>[
    ('', 1.0),
    ('-texte-130', 1.3),
  ]) {
    for (final (String name, Object error, String text, bool waiting) in <(String, Object, String, bool)>[
      ('01-echec-coeur', const ApiProblem(status: 503), fr.offerRecoverFailed, false),
      (
        '02-hors-reseau',
        const NetworkUnavailable(NetworkFailure.unreachable),
        fr.offerRecoverFailedOffline,
        false,
      ),
      (
        '03-delai-demande',
        const ApiProblem(status: 429, retryAfter: Duration(seconds: 30)),
        fr.offerRecoverFailed,
        true,
      ),
      ('04-refus-403', const ApiProblem(status: 403), fr.offerRecoverForbidden, false),
    ]) {
      testWidgets('capture $name$suffix', (tester) async {
        final ProviderContainer container = await pumpAvailable(tester, error, scale);
        expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
        expect(find.text(text), findsOneWidget);
        expect(button(fr.offerRefresh), findsOneWidget);
        expect(find.text(fr.offerNoticeRetryWait), waiting ? findsOneWidget : findsNothing);
        await shoot(tester, '$name$suffix');
        // Texte agrandi : la zone centrale défile jusqu'à « Actualiser ».
        if (scale > 1.0) {
          await tester.ensureVisible(button(fr.offerRefresh));
          await tester.pumpAndSettle();
          await shoot(tester, '$name$suffix-defile');
        }
        // Libère la minuterie du délai demandé avant la fin du test.
        await tester.pumpWidget(const SizedBox());
        container.invalidate(offerControllerProvider);
        await tester.pump(const Duration(seconds: 31));
      }, skip: !capture);
    }
  }
}
