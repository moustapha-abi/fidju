import 'dart:io';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

/// Charge les vraies fontes dans les captures (les tests utilisent sinon Ahem).
Future<void> loadCharterFonts() async {
  final FontLoader loader = FontLoader(FidjuTheme.fontFamily);
  for (final int weight in [400, 500, 600, 700, 800]) {
    loader.addFont(Future.value(ByteData.sublistView(
      File('fonts/Outfit-$weight.ttf').readAsBytesSync(),
    )));
  }
  await loader.load();
  final FontLoader icons = FontLoader('MaterialIcons');
  icons.addFont(rootBundle.load('fonts/MaterialIcons-Regular.otf'));
  await icons.load();
}

/// Le paquet courant est l'app racine du test : les PNG y sont sans préfixe.
/// Cette redirection reproduit leur clé publique dans les apps consommatrices.
class _PackageAssets extends CachingAssetBundle {
  @override
  Future<ByteData> load(String key) => rootBundle.load(
    key.replaceFirst('packages/fidju_shared/', ''),
  );
}

Widget charterTestApp(Widget child, {bool tablet = false, double scale = 1}) =>
    DefaultAssetBundle(
      bundle: _PackageAssets(),
      child: MaterialApp(
        theme: FidjuTheme.light(tablet: tablet),
        home: Builder(builder: (BuildContext context) => MediaQuery(
          data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(scale)),
          child: Scaffold(body: child),
        )),
      ),
    );

void useCharterSurface(WidgetTester tester, {bool tablet = false}) {
  tester.view.devicePixelRatio = 1;
  // Téléphone passager (390 × 844) ou téléphone chauffeur en portrait (360 × 800,
  // tailles « tablette » imposées par le thème, ADR 0056 et 0058).
  tester.view.physicalSize = tablet ? const Size(360, 800) : const Size(390, 844);
  addTearDown(tester.view.reset);
}
