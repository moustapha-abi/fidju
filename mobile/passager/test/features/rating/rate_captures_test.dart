import 'dart:async';

import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/rating/rate_gateway.dart';
import 'package:passager/features/rating/rate_models.dart';

import '../../support/capture_fonts.dart';
import '../ride/destination/support.dart' show captureFrameKey;
import 'rate_fakes.dart';

/// Captures de la note de la course (L1-SAF-02, partie mobile), golden tests au format de
/// référence 360 × 800 dp, aux numéros des captures de la maquette
/// (`docs/design/captures/2026-12-17-passager-noter-course/`). Commentaire d'exemple fictif.
///
/// Sans option, chaque test vérifie seulement que l'état s'affiche sans erreur. Pour produire
/// les PNG de `docs/design/captures/` (vraies polices, vraies icônes) :
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/features/rating/rate_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String _folder = '../../../../../docs/design/captures/2026-12-17-passager-noter-course-app';

/// Commentaire d'exemple de la maquette (38 caractères).
const String _comment = 'Course rapide et sans histoire, merci.';

Future<void> _shoot(WidgetTester tester, String name) async {
  expect(tester.takeException(), isNull);
  if (!_capture) return;
  await tester.pump(const Duration(milliseconds: 300));
  await expectLater(find.byKey(captureFrameKey), matchesGoldenFile('$_folder/$name.png'));
}

void main() {
  late FakeRateGateway gateway;

  setUpAll(loadCaptureFonts);

  setUp(() => gateway = FakeRateGateway());

  /// Ouvre la note ; [stars] étoiles choisies et [comment] saisi si donnés.
  Future<void> open(
    WidgetTester tester, {
    int? stars,
    String? comment,
    FakeNetworkStatus? network,
    double textScale = 1,
    double keyboard = 0,
  }) async {
    await pumpRate(
      tester,
      gateway: gateway,
      network: network,
      textScale: textScale,
      keyboard: keyboard,
    );
    if (stars != null) await pickStars(tester, stars);
    if (comment != null) await typeComment(tester, comment);
  }

  group('saisie', () {
    testWidgets('capture : aucune étoile', (WidgetTester tester) async {
      await open(tester);
      await _shoot(tester, '01-course-payee-aucune-etoile');
    });

    testWidgets('capture : étoiles choisies, sans commentaire', (WidgetTester tester) async {
      await open(tester, stars: 4);
      await _shoot(tester, '02-etoiles-choisies-sans-commentaire');
    });

    testWidgets('capture : étoiles choisies, avec commentaire', (WidgetTester tester) async {
      await open(tester, stars: 4, comment: _comment);
      await _shoot(tester, '03-etoiles-choisies-avec-commentaire');
    });

    testWidgets('capture : clavier ouvert', (WidgetTester tester) async {
      await open(tester, stars: 4, comment: _comment, keyboard: 300);
      await tester.tap(find.byKey(commentKey));
      await pumpFrames(tester);
      await _shoot(tester, '04-clavier-ouvert-commentaire');
    });

    testWidgets('capture : sans réseau', (WidgetTester tester) async {
      await open(tester, stars: 4, network: FakeNetworkStatus()..online = false);
      await _shoot(tester, '07-sans-reseau');
    });
  });

  group('envoi et réponses', () {
    testWidgets('capture : envoi en cours', (WidgetTester tester) async {
      gateway.gate = Completer<void>();
      await open(tester, stars: 4, comment: _comment);
      await tapKey(tester, sendKey);
      await _shoot(tester, '05-envoi-en-cours');
      gateway.gate!.complete();
      await pumpFrames(tester);
    });

    testWidgets('capture : note enregistrée', (WidgetTester tester) async {
      await open(tester, stars: 4, comment: _comment);
      await tapKey(tester, sendKey);
      await _shoot(tester, '06-note-enregistree');
    });

    for (final (RateDoubtCause cause, String file) in <(RateDoubtCause, String)>[
      (RateDoubtCause.serverBusy, '08-non-confirmee-serveur-occupe'),
      (RateDoubtCause.network, '09-non-confirmee-reseau-coupe'),
      (RateDoubtCause.inProgress, '10-non-confirmee-en-cours-de-traitement'),
    ]) {
      testWidgets('capture : ${cause.name}', (WidgetTester tester) async {
        gateway.answer = () => RateUnconfirmed(cause);
        final FakeNetworkStatus network = FakeNetworkStatus();
        await open(tester, stars: 4, comment: _comment, network: network);
        await tapKey(tester, sendKey);
        if (cause == RateDoubtCause.network) {
          network
            ..online = false
            ..changes.add(false);
          await pumpFrames(tester);
        }
        await _shoot(tester, file);
      });
    }

    for (final (RateRefusal refusal, String file) in <(RateRefusal, String)>[
      (RateRefusal.alreadyRated, '11-refus-409-deja-notee'),
      (RateRefusal.notFinished, '12-refus-409-course-non-terminee'),
      (RateRefusal.notFound, '13-refus-404-course-introuvable'),
      (RateRefusal.sessionRequired, '14-refus-401-session-terminee'),
      (RateRefusal.forbidden, '15-refus-403-compte-sans-droit'),
      (RateRefusal.refused, '16-refus-400-note-refusee'),
    ]) {
      testWidgets('capture : $file', (WidgetTester tester) async {
        gateway.answer = () => RateRefused(refusal);
        await open(tester, stars: 4, comment: _comment);
        await tapKey(tester, sendKey);
        await _shoot(tester, file);
      });
    }

    testWidgets('capture : refus au renvoi', (WidgetTester tester) async {
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.network);
      await open(tester, stars: 4, comment: _comment);
      await tapKey(tester, sendKey);
      gateway.answer = () => const RateRefused(RateRefusal.notFound);
      await tapKey(tester, sendKey);
      await _shoot(tester, '17-renvoi-refus-404-premier-envoi-peut-etre-enregistre');
    });

    testWidgets('capture : renvoi réussi', (WidgetTester tester) async {
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.network);
      await open(tester, stars: 4, comment: _comment);
      await tapKey(tester, sendKey);
      gateway.answer = null;
      await tapKey(tester, sendKey);
      expect(gateway.sent, hasLength(2));
      await _shoot(tester, '18-renvoi-note-enregistree');
    });
  });

  group('texte à 130 %', () {
    const double scale = 1.3;

    testWidgets('capture : aucune étoile', (WidgetTester tester) async {
      await open(tester, textScale: scale);
      await _shoot(tester, '20-texte-130-aucune-etoile');
    });

    testWidgets('capture : étoiles choisies, bas de la zone', (WidgetTester tester) async {
      await open(tester, stars: 4, comment: _comment, textScale: scale);
      await tester.ensureVisible(find.byKey(commentKey));
      await pumpFrames(tester);
      await _shoot(tester, '21-texte-130-etoiles-choisies-bas');
    });

    testWidgets('capture : clavier ouvert', (WidgetTester tester) async {
      await open(tester, stars: 4, comment: _comment, textScale: scale, keyboard: 300);
      await tester.tap(find.byKey(commentKey));
      await pumpFrames(tester);
      await _shoot(tester, '22-texte-130-clavier-ouvert');
    });

    testWidgets('capture : sans réseau', (WidgetTester tester) async {
      await open(tester, stars: 4, network: FakeNetworkStatus()..online = false, textScale: scale);
      await _shoot(tester, '23-texte-130-sans-reseau');
    });

    testWidgets('capture : note non confirmée', (WidgetTester tester) async {
      gateway.answer = () => const RateUnconfirmed(RateDoubtCause.network);
      await open(tester, stars: 4, comment: _comment, textScale: scale);
      await tapKey(tester, sendKey);
      await _shoot(tester, '24-texte-130-non-confirmee');
    });

    testWidgets('capture : note enregistrée', (WidgetTester tester) async {
      await open(tester, stars: 4, comment: _comment, textScale: scale);
      await tapKey(tester, sendKey);
      await _shoot(tester, '25-texte-130-note-enregistree');
    });

    testWidgets('capture : déjà notée', (WidgetTester tester) async {
      gateway.answer = () => const RateRefused(RateRefusal.alreadyRated);
      await open(tester, stars: 4, comment: _comment, textScale: scale);
      await tapKey(tester, sendKey);
      await _shoot(tester, '26-texte-130-refus-deja-notee');
    });
  });
}
