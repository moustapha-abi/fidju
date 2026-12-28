import 'package:chauffeur/features/offer/offer_gateway.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'offer_captures_test.dart' show loadFonts;
import 'offer_fakes.dart';

/// Captures de la réponse à une proposition quand le réseau est coupé pendant le renouvellement
/// du jeton, avant tout envoi (issue #699) : l'état validé « sans réseau », sans suspens ni
/// « Réponse envoyée ». Téléphone en portrait, 360 × 800 dp, données fictives, 100 % et 200 %.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` (action `captures-tests`) ; sans elle,
/// le test vérifie seulement le rendu et le texte.
const bool capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String folder = '../../../../../docs/design/captures/2026-12-18-chauffeur-accueil-service-vrai';

void main() {
  setUpAll(() async {
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');

  for (final (String name, double scale) in <(String, double)>[
    ('01-reponse-non-partie-sans-reseau-100', 1.0),
    ('02-reponse-non-partie-sans-reseau-200', 2.0),
  ]) {
    testWidgets('réponse non partie, sans réseau, texte à ${(scale * 100).round()} %', (tester) async {
      final OfferEnv env = OfferEnv();
      env.now = demoNow.add(const Duration(seconds: 15));
      env.gateway.acceptResults.add(const OfferAnswerRetry(offline: true, neverRecorded: true));
      await pumpOffer(tester, env, textScale: scale, boundaryKey: boundary);

      await tester.tap(find.widgetWithText(TextButton, fr.offerAccept));
      await tester.pumpAndSettle();

      expect(find.text(fr.offerOfflineReason), findsOneWidget);
      expect(find.text(fr.offerAcceptPending), findsNothing);
      expect(find.text(fr.offerAcceptPendingOffline), findsNothing);
      expect(tester.takeException(), isNull);
      if (capture) {
        await tester.runAsync(() async {
          final BuildContext context = tester.element(find.byKey(boundary));
          await precacheImage(
            const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
            context,
          );
        });
        await tester.pump();
        await expectLater(find.byKey(boundary), matchesGoldenFile('$folder/$name.png'));
      }
    }, skip: scale > 1.0 && !capture);
  }
}
