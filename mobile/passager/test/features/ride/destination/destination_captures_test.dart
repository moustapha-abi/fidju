import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/destination/landmark_store.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import 'support.dart';

/// Captures de l'écran « Où allez-vous ? » (golden tests, PNG).
///
/// Sans option, le test vérifie seulement que chaque état s'affiche sans
/// erreur. Pour produire les PNG de `docs/design/captures/` (vraies polices,
/// vraies icônes) :
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/features/ride/destination/destination_captures_test.dart
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String _folder = '../../../../../../docs/design/captures/2026-11-22-mobile-destination-reperes';

Future<void> _loadFonts() async {
  final FontLoader outfit = FontLoader(FidjuTypography.fontFamily);
  for (final int weight in <int>[400, 500, 600, 700, 800]) {
    outfit.addFont(rootBundle.load('packages/fidju_shared/fonts/Outfit-$weight.ttf'));
  }
  await outfit.load();
  final FontLoader icons = FontLoader('MaterialIcons');
  icons.addFont(rootBundle.load('fonts/MaterialIcons-Regular.otf'));
  await icons.load();
}

Future<void> _shoot(
  WidgetTester tester,
  String name, {
  required List<Override> overrides,
  String? query,
  bool settle = true,
}) async {
  await pumpDestination(tester, overrides: overrides, settle: settle);
  if (query != null) {
    await tester.enterText(find.byType(TextField), query);
    await tester.pumpAndSettle();
  }
  expect(tester.takeException(), isNull);
  if (_capture) {
    await expectLater(
      find.byKey(captureFrameKey),
      matchesGoldenFile('$_folder/$name.png'),
    );
  }
}

void main() {
  setUpAll(() async {
    if (_capture) await _loadFonts();
  });

  testWidgets('capture : liste complète', (WidgetTester tester) async {
    await _shoot(
      tester,
      '01-liste',
      overrides: overridesFor(clientReturning(sampleLandmarks)),
    );
  });

  testWidgets('capture : résultats de recherche', (WidgetTester tester) async {
    await _shoot(
      tester,
      '02-resultats',
      overrides: overridesFor(clientReturning(sampleLandmarks)),
      query: 'Mar',
    );
  });

  testWidgets('capture : aucune correspondance', (WidgetTester tester) async {
    await _shoot(
      tester,
      '03-sans-correspondance',
      overrides: overridesFor(clientReturning(sampleLandmarks)),
      query: 'Xyz',
    );
  });

  testWidgets('capture : hors connexion avec copie locale', (WidgetTester tester) async {
    await _shoot(
      tester,
      '04-hors-connexion-avec-copie',
      overrides: overridesFor(
        offlineClient(),
        store: MemoryStore(
          StoredLandmarks(
            fetchedAt: fixedNow.subtract(const Duration(days: 2)),
            items: sampleLandmarks,
          ),
        ),
      ),
    );
  });

  testWidgets('capture : première récupération impossible', (WidgetTester tester) async {
    await _shoot(tester, '05-premiere-recuperation-impossible', overrides: overridesFor(offlineClient()));
  });

  testWidgets('capture : chargement des repères', (WidgetTester tester) async {
    final Completer<ApiResponse> pending = Completer<ApiResponse>();
    await _shoot(
      tester,
      '06-chargement',
      overrides: overridesFor(FakeApiClient((RecordedCall call) => pending.future)),
      settle: false,
    );
    expect(find.text(lookupAppLocalizations(const Locale('fr')).destinationLoading), findsOneWidget);
  });
}
