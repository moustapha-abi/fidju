import 'dart:async';

import 'package:chauffeur/features/offer/offer_controller.dart';
import 'package:chauffeur/features/offer/offer_gateway.dart';
import 'package:chauffeur/features/offer/offer_models.dart';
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

/// Captures de l'écran Disponible relié à la course proposée (téléphone en portrait,
/// 360 × 800 dp, sans bandeau de débogage, données fictives : Boucotte vers le marché
/// Saint-Maur), à 100 % et à 200 % de texte : Disponible, proposition ouverte depuis
/// Disponible, puis le message de fin de proposition (refusée, délai écoulé, plus
/// disponible), seul, sans bouton « Retour », et la lecture en échec (« Actualiser » actif,
/// puis inactif pendant un `Retry-After`).
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. Le dossier est celui de l'action `captures-tests` du workflow
/// `mobile-outillage.yml`. La barre de temps restant est figée à mi-délai (15 s sur 30 s
/// des données fictives).
const String folder =
    '../../../../../docs/design/captures/2026-12-06-mobile-chauffeur-branchement-offre';

void main() {
  setUpAll(() async {
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');

  late DateTime now;
  late FakeOfferGateway offers;
  late ProviderContainer container;

  setUp(() {
    // Mi-délai : 15 s restantes sur 30.
    now = demoNow.add(const Duration(seconds: 15));
    offers = FakeOfferGateway();
  });

  Finder button(String label) => find.widgetWithText(TextButton, label);

  Future<ProviderContainer> pumpAvailable(WidgetTester tester, {double textScale = 1.0}) async {
    container = await svc.pumpService(
      tester,
      svc.FakeShiftGateway(context: ServiceContext(openShift: svc.demoShift())),
      offers: offers,
      boundaryKey: boundary,
      textScale: textScale,
      extra: <Override>[
        offerClockProvider.overrideWithValue(() => now),
        offerTimerFactoryProvider.overrideWithValue(
          (Duration period, void Function(Timer timer) callback) => FakeTimer(),
        ),
        rideGatewayProvider.overrideWithValue(rd.FakeRideGateway()),
        rideClockProvider.overrideWithValue(() => demoNow),
      ],
    );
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

  /// Un geste sur la proposition, puis l'écran Disponible avec le message de fin.
  Future<void> endOffer(WidgetTester tester, String how) async {
    switch (how) {
      case 'refusee':
        await tester.tap(button(fr.offerDecline));
      case 'delai':
        now = demoNow.add(demoWindow + const Duration(seconds: 1));
        container.read(offerControllerProvider.notifier).tick();
      case 'plus-disponible':
        offers.acceptResults.add(const OfferAnswerRefused(OfferFailure.alreadyAnswered));
        await tester.tap(button(fr.offerAccept));
    }
    await tester.runAsync(() => Future<void>.delayed(Duration.zero));
    await tester.pumpAndSettle();
  }

  for (final (String suffix, double scale) in <(String, double)>[
    ('', 1.0),
    ('-texte-200', 2.0),
  ]) {
    testWidgets('capture disponible$suffix', (tester) async {
      offers.current = null;
      await pumpAvailable(tester, textScale: scale);
      await shoot(tester, '01-disponible$suffix');
    }, skip: !capture);

    testWidgets('capture offre depuis disponible$suffix', (tester) async {
      await pumpAvailable(tester, textScale: scale);
      await shoot(tester, '02-offre-depuis-disponible$suffix');
    }, skip: !capture);

    for (final (String name, Object error) in <(String, Object)>[
      ('06-echec-lecture', const NetworkUnavailable(NetworkFailure.unreachable)),
      (
        '07-echec-lecture-attente',
        const ApiProblem(status: 429, retryAfter: Duration(seconds: 30)),
      ),
    ]) {
      testWidgets('capture $name$suffix', (tester) async {
        offers
          ..current = null
          ..loadError = error;
        await pumpAvailable(tester, textScale: scale);
        expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
        expect(button(fr.offerRefresh), findsOneWidget);
        await shoot(tester, '$name$suffix');
        // Texte agrandi : la zone centrale défile jusqu'à « Actualiser » (numérotée à la suite).
        if (scale > 1.0) {
          await tester.ensureVisible(button(fr.offerRefresh));
          await tester.pumpAndSettle();
          await shoot(tester, '$name$suffix-defile');
        }
      }, skip: !capture);
    }

    for (final (String how, String label) in <(String, String)>[
      ('refusee', '03-fin-course-refusee'),
      ('delai', '04-fin-delai-ecoule'),
      ('plus-disponible', '05-fin-plus-disponible'),
    ]) {
      testWidgets('capture $label$suffix', (tester) async {
        await pumpAvailable(tester, textScale: scale);
        await endOffer(tester, how);
        expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
        await shoot(tester, '$label$suffix');
        // Texte agrandi : l'écran défilé jusqu'au bloc vert, sous le message.
        if (scale > 1.0) {
          await tester.ensureVisible(find.text(fr.serviceAvailableWaiting));
          await tester.pumpAndSettle();
          await shoot(tester, '$label$suffix-defile');
        }
        // Laisse la minuterie du message finir avant la fin du test.
        await tester.pump(const Duration(seconds: 10));
      }, skip: !capture);
    }
  }
}
