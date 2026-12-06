import 'dart:async';
import 'dart:io';

import 'package:chauffeur/features/offer/offer_gateway.dart';
import 'package:chauffeur/features/offer/offer_models.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'offer_fakes.dart';

/// Captures de l'écran « Course proposée » (téléphone en portrait, 360 × 800 dp,
/// sans bandeau de débogage, données fictives), dont le texte à 130 %.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. Le dossier est celui de l'action `captures-tests` du workflow
/// `mobile-outillage.yml`. Il n'y a pas de carte : l'écran n'en dessine aucune. La
/// barre de temps restant est figée à mi-délai (15 s sur 30 s des données fictives).
const bool capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String folder = '../../../../../docs/design/captures/2026-12-06-chauffeur-course-proposee';

/// Racine du SDK Flutter : variable `FLUTTER_ROOT` (posée par `flutter test`, donc
/// aussi en CI), sinon dossier du `flutter` trouvé dans le PATH.
String flutterRoot() {
  final String? env = Platform.environment['FLUTTER_ROOT'];
  if (env != null && env.isNotEmpty) return env;
  for (final String dir in (Platform.environment['PATH'] ?? '').split(':')) {
    final File exe = File('$dir/flutter');
    if (dir.isNotEmpty && exe.existsSync()) return File(exe.resolveSymbolicLinksSync()).parent.parent.path;
  }
  throw StateError('SDK Flutter introuvable : définir FLUTTER_ROOT.');
}

Future<void> loadFonts() async {
  final FontLoader loader = FontLoader(FidjuTheme.fontFamily);
  for (final int weight in <int>[400, 500, 600, 700, 800]) {
    loader.addFont(
      Future<ByteData>.value(
        ByteData.sublistView(File('../shared/fonts/Outfit-$weight.ttf').readAsBytesSync()),
      ),
    );
  }
  await loader.load();
  // Pictogrammes Material : sinon des carrés vides dans les captures.
  final FontLoader icons = FontLoader('MaterialIcons')
    ..addFont(
      Future<ByteData>.value(
        ByteData.sublistView(
          File('${flutterRoot()}/bin/cache/artifacts/material_fonts/MaterialIcons-Regular.otf')
              .readAsBytesSync(),
        ),
      ),
    );
  await icons.load();
}

void main() {
  setUpAll(() async {
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');

  Finder button(String label) => find.widgetWithText(TextButton, label);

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

  /// Proposition à mi-délai : 15 s restantes sur 30.
  OfferEnv midWindow({FakeOfferGateway? gateway}) {
    final OfferEnv env = OfferEnv(gateway: gateway);
    env.now = demoNow.add(const Duration(seconds: 15));
    return env;
  }

  testWidgets('capture course proposee', (tester) async {
    await pumpOffer(tester, midWindow(), boundaryKey: boundary);
    await shoot(tester, '01-course-proposee');
  }, skip: !capture);

  testWidgets('capture course proposee paiement especes', (tester) async {
    final OfferEnv env = midWindow(
      gateway: FakeOfferGateway(
        current: CurrentOffer(
          offer: DispatchOffer.tryParse(
            offerJson(paymentMethod: 'CASH', amountDueXof: 1400, pickupDistanceMeters: 850),
          )!,
        ),
      ),
    );
    await pumpOffer(tester, env, boundaryKey: boundary);
    await shoot(tester, '02-course-proposee-especes');
  }, skip: !capture);

  testWidgets('capture course proposee sans reseau', (tester) async {
    final OfferEnv env = midWindow();
    await pumpOffer(tester, env, boundaryKey: boundary);
    env.network.online = false;
    env.controller.tick();
    await tester.pump();
    await tester.pump();
    await shoot(tester, '03-course-proposee-sans-reseau');
  }, skip: !capture);

  testWidgets('capture course proposee chauffeur indisponible', (tester) async {
    final OfferEnv env = midWindow();
    env.gateway.acceptResults.add(const OfferAnswerRefused(OfferFailure.driverNotAvailable));
    await pumpOffer(tester, env, boundaryKey: boundary);
    await tester.tap(button(fr.offerAccept));
    await tester.pumpAndSettle();
    await shoot(tester, '04-course-proposee-chauffeur-indisponible');
  }, skip: !capture);

  testWidgets('capture course refusee', (tester) async {
    final OfferEnv env = midWindow();
    await pumpOffer(tester, env, boundaryKey: boundary);
    await tester.tap(button(fr.offerDecline));
    await tester.pumpAndSettle();
    await shoot(tester, '05-course-refusee');
  }, skip: !capture);

  testWidgets('capture delai ecoule', (tester) async {
    final OfferEnv env = midWindow();
    await pumpOffer(tester, env, boundaryKey: boundary);
    env.now = demoNow.add(demoWindow);
    env.controller.tick();
    await tester.pumpAndSettle();
    await shoot(tester, '06-delai-ecoule');
  }, skip: !capture);

  testWidgets('capture course deja traitee', (tester) async {
    final OfferEnv env = midWindow();
    env.gateway.acceptResults.add(const OfferAnswerRefused(OfferFailure.alreadyAnswered));
    await pumpOffer(tester, env, boundaryKey: boundary);
    await tester.tap(button(fr.offerAccept));
    await tester.pumpAndSettle();
    await shoot(tester, '07-course-deja-traitee');
  }, skip: !capture);

  testWidgets('capture lecture impossible sans reseau', (tester) async {
    final OfferEnv env = midWindow(
      gateway: FakeOfferGateway()..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
    );
    await pumpOffer(tester, env, boundaryKey: boundary);
    await shoot(tester, '08-lecture-impossible-sans-reseau');
  }, skip: !capture);

  testWidgets('capture course proposee texte 130 pour cent', (tester) async {
    await pumpOffer(tester, midWindow(), textScale: 1.3, boundaryKey: boundary);
    await shoot(tester, '09-course-proposee-texte-130');
  }, skip: !capture);

  testWidgets('capture sans reseau texte 130 pour cent', (tester) async {
    final OfferEnv env = midWindow();
    await pumpOffer(tester, env, textScale: 1.3, boundaryKey: boundary);
    env.network.online = false;
    env.controller.tick();
    await tester.pump();
    await tester.pump();
    await shoot(tester, '10-course-proposee-sans-reseau-texte-130');
  }, skip: !capture);

  testWidgets('capture acceptation en attente de confirmation', (tester) async {
    final OfferEnv env = midWindow();
    env.gateway.acceptResults.add(const OfferAnswerRetry(offline: true));
    await pumpOffer(tester, env, boundaryKey: boundary);
    await tester.tap(button(fr.offerAccept));
    await tester.pumpAndSettle();
    await shoot(tester, '11-acceptation-en-attente-de-confirmation');
  }, skip: !capture);

  testWidgets('capture acceptation en attente texte 130 pour cent', (tester) async {
    final OfferEnv env = midWindow();
    env.gateway.acceptResults.add(const OfferAnswerRetry(offline: true));
    await pumpOffer(tester, env, textScale: 1.3, boundaryKey: boundary);
    await tester.tap(button(fr.offerAccept));
    await tester.pumpAndSettle();
    await shoot(tester, '12-acceptation-en-attente-texte-130');
  }, skip: !capture);

  testWidgets('capture acceptation en attente avec reseau', (tester) async {
    final OfferEnv env = midWindow();
    env.gateway.acceptResults.add(const OfferAnswerRetry(offline: false));
    await pumpOffer(tester, env, boundaryKey: boundary);
    await tester.tap(button(fr.offerAccept));
    await tester.pumpAndSettle();
    await shoot(tester, '13-acceptation-en-attente-avec-reseau');
  }, skip: !capture);

  testWidgets('capture verification en cours', (tester) async {
    final OfferEnv env = midWindow();
    env.gateway.acceptResults.add(const OfferAnswerRetry(offline: false));
    await pumpOffer(tester, env, boundaryKey: boundary);
    await tester.tap(button(fr.offerAccept));
    await tester.pumpAndSettle();
    env.gateway.gate = Completer<void>();
    await tester.tap(button(fr.offerVerify));
    await tester.pump();
    await shoot(tester, '14-verification-en-cours');
    env.gateway.gate!.complete();
    await tester.pumpAndSettle();
  }, skip: !capture);
}
