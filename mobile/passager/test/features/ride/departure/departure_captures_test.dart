import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../destination/support.dart';
import 'support.dart';

/// Captures de l'écran « Où allez-vous ? » avec le départ (golden tests, PNG).
///
/// Sans option, le test vérifie seulement que chaque état s'affiche sans
/// erreur. Pour produire les PNG de `docs/design/captures/` (vraies polices,
/// vraies icônes) :
///
///     flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
///       test/features/ride/departure/departure_captures_test.dart
///
/// La carte native n'est pas rendue par `flutter test` : une capture montre le
/// fond de carte uni à la place de la carte (viseur, bouton « Ma position » et
/// attribution sont ceux de l'app). Les captures de la carte réelle se font sur
/// émulateur ou simulateur, avec `--dart-define=FIDJU_MAP_BASE_URL=https://recette.fidju.sn/carte`.
const bool _capture = bool.fromEnvironment('FIDJU_CAPTURE');
const String _folder = '../../../../../../docs/design/captures/2026-11-29-mobile-carte-depart';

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
  required FakeLocationReader reader,
  Future<void> Function(WidgetTester tester, MapDouble map)? act,
  bool settle = true,
}) async {
  final MapDouble map = MapDouble();
  await pumpDestination(
    tester,
    overrides: overridesFor(clientReturning(sampleLandmarks), reader: reader, map: map),
    settle: settle,
  );
  if (!settle) {
    await tester.pump();
    await tester.pump();
  }
  if (act != null) await act(tester, map);
  expect(tester.takeException(), isNull);
  if (_capture) {
    await expectLater(find.byKey(captureFrameKey), matchesGoldenFile('$_folder/$name.png'));
  }
}

void main() {
  setUpAll(() async {
    if (_capture) await _loadFonts();
  });

  testWidgets('capture : départ à la position du téléphone', (WidgetTester tester) async {
    await _shoot(tester, '01-position-du-telephone', reader: FakeLocationReader());
  });

  testWidgets('capture : explication avant la demande d\'autorisation', (WidgetTester tester) async {
    await _shoot(
      tester,
      '02-explication-avant-autorisation',
      reader: FakeLocationReader(access: LocationAccess.notGranted),
    );
  });

  testWidgets('capture : position non utilisée, le passager place le départ', (
    WidgetTester tester,
  ) async {
    await _shoot(
      tester,
      '03-position-non-utilisee',
      reader: FakeLocationReader(access: LocationAccess.notGranted),
      act: (WidgetTester t, MapDouble map) async {
        await t.tap(find.byKey(const ValueKey<String>('departure-consent-decline')));
        await t.pumpAndSettle();
      },
    );
  });

  testWidgets('capture : autorisation bloquée dans les réglages', (WidgetTester tester) async {
    await _shoot(
      tester,
      '04-autorisation-bloquee',
      reader: FakeLocationReader(access: LocationAccess.deniedForever),
    );
  });

  testWidgets('capture : localisation du téléphone coupée', (WidgetTester tester) async {
    await _shoot(
      tester,
      '05-localisation-coupee',
      reader: FakeLocationReader(failure: LocationFailure.serviceDisabled),
    );
  });

  testWidgets('capture : lecture de la position en cours', (WidgetTester tester) async {
    final FakeLocationReader reader = FakeLocationReader()..pendingRead = Completer<LocationFix>();
    await _shoot(tester, '06-lecture-en-cours', reader: reader, settle: false);
    expect(find.text(lookupAppLocalizations(const Locale('fr')).departureReading), findsWidgets);
  });

  testWidgets('capture : départ placé en déplaçant la carte', (WidgetTester tester) async {
    await _shoot(
      tester,
      '07-depart-place-sur-la-carte',
      reader: FakeLocationReader(),
      act: (WidgetTester t, MapDouble map) async {
        map.settle(12.56, -16.28, byUser: true);
        await t.pump();
      },
    );
  });

  testWidgets('capture : position approximative', (WidgetTester tester) async {
    await _shoot(
      tester,
      '08-position-approximative',
      reader: FakeLocationReader(
        fix: const LocationFix(latitude: 12.58, longitude: -16.27, approximate: true),
      ),
    );
  });
}
