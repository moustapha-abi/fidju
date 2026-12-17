import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/rating/rate_gateway.dart';
import 'package:passager/features/ride/tracking/ride_tracking.dart';

import '../cancel/cancel_fakes.dart';
import '../ride/tracking/support.dart';

export '../cancel/cancel_fakes.dart'
    show
        FakeNetworkStatus,
        FakeSession,
        FakeTracking,
        fitsInFrame,
        frTexts,
        pumpFrames,
        rideId,
        signedInSession,
        tapKey,
        trackedRide;

/// Un envoi parti : course, note, commentaire (`null` : omis) et clé d'idempotence.
typedef SentRating = ({String rideId, int score, String? comment, String key});

/// Faux accès au cœur : le test décide de chaque réponse et on retient ce qui est parti.
class FakeRateGateway implements RateGateway {
  /// Réponse de [rate] ; par défaut, le cœur répond `201`.
  RateResult Function()? answer;

  /// Exception levée par [rate] (erreur interne).
  Object? error;

  /// Si posé, [rate] attend ce signal : l'état « envoi en cours » est visible.
  Completer<void>? gate;

  /// Envois partis.
  final List<SentRating> sent = <SentRating>[];

  @override
  Future<RateResult> rate(
    String rideId, {
    required int score,
    String? comment,
    required String idempotencyKey,
  }) async {
    sent.add((rideId: rideId, score: score, comment: comment, key: idempotencyKey));
    final Completer<void>? held = gate;
    if (held != null) await held.future;
    if (error != null) throw error!;
    return answer?.call() ?? const RateDone();
  }
}

/// Conteneur de test du contrôleur : faux accès au cœur, faux réseau, faux suivi d'une course
/// payée.
ProviderContainer rateContainer(
  FakeRateGateway gateway, {
  FakeNetworkStatus? network,
  FakeSession? session,
  FakeTracking? tracking,
}) {
  final ProviderContainer container = ProviderContainer(
    overrides: <Override>[
      sessionControllerProvider.overrideWith(() => session ?? FakeSession(signedInSession())),
      rateGatewayProvider.overrideWithValue(gateway),
      networkStatusProvider.overrideWithValue(network ?? FakeNetworkStatus()),
      rideTrackingProvider.overrideWith(() => tracking ?? FakeTracking(trackedRide(status: 'PAYEE'))),
    ],
  );
  addTearDown(container.dispose);
  return container;
}

/// Suivi d'une course au [status] donné (« Course payée » par défaut), avec ses faux accès au
/// cœur de la note et au réseau. Cadre de 360 × 800 dp.
Future<ProviderContainer> pumpRate(
  WidgetTester tester, {
  required FakeRateGateway gateway,
  FakeNetworkStatus? network,
  String status = 'PAYEE',
  double textScale = 1,
  List<Override> overrides = const <Override>[],
}) {
  final TrackingBackend backend = TrackingBackend()
    ..rideScript.add(trackedRideJson(status: status));
  return pumpTracking(
    tester,
    backend: backend,
    textScale: textScale,
    overrides: <Override>[
      rateGatewayProvider.overrideWithValue(gateway),
      networkStatusProvider.overrideWithValue(network ?? FakeNetworkStatus()),
      ...overrides,
    ],
  );
}

const ValueKey<String> sendKey = ValueKey<String>('rate-send');
const ValueKey<String> backKey = ValueKey<String>('rate-back');
const ValueKey<String> statusKey = ValueKey<String>('rate-status');
const ValueKey<String> commentKey = ValueKey<String>('rate-comment');
const ValueKey<String> starsKey = ValueKey<String>('rate-stars');
const ValueKey<String> valueKey = ValueKey<String>('rate-value');
const ValueKey<String> titleKey = ValueKey<String>('rate-title');
const ValueKey<String> resultTitleKey = ValueKey<String>('rate-result-title');
const ValueKey<String> resultTextKey = ValueKey<String>('rate-result-text');

/// L'étoile [n] (1 à 5).
Finder starFinder(int n) => find.byKey(ValueKey<String>('rate-star-$n'));

/// Touche l'étoile [n].
Future<void> pickStars(WidgetTester tester, int n) =>
    tapKey(tester, ValueKey<String>('rate-star-$n'));

/// Touche le champ du commentaire puis ouvre le clavier ([height] dp), dans l'ordre d'un vrai
/// téléphone : le clavier ne s'ouvre qu'une fois le champ touché.
Future<void> openKeyboard(WidgetTester tester, {double height = 300}) async {
  await tapKey(tester, commentKey);
  tester.view.viewInsets = FakeViewPadding(bottom: height);
  addTearDown(tester.view.resetViewInsets);
  await pumpFrames(tester);
}

/// Écrit [text] dans le champ du commentaire.
Future<void> typeComment(WidgetTester tester, String text) async {
  await tester.enterText(find.byKey(commentKey), text);
  await pumpFrames(tester);
}

/// Vrai quand le bouton de clé [key] répond au toucher.
bool isActive(WidgetTester tester, Key key) => tester
    .widget<TextButton>(find.descendant(of: find.byKey(key), matching: find.byType(TextButton)))
    .onPressed !=
    null;

/// Texte de la ligne d'état.
String statusText(WidgetTester tester) => tester
    .widget<Text>(find.descendant(of: find.byKey(statusKey), matching: find.byType(Text)))
    .data!;

/// Texte affiché par le widget de clé [key].
String textOf(WidgetTester tester, Key key) => tester.widget<Text>(find.byKey(key)).data!;

/// Le champ du commentaire est-il en lecture seule ?
bool isFieldLocked(WidgetTester tester) => tester.widget<TextField>(find.byKey(commentKey)).readOnly;
