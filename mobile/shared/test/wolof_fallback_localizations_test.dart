import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/cupertino.dart' show CupertinoLocalizations;
import 'package:flutter/material.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('les délégués de repli ne prennent en charge que le wolof', () {
    for (final LocalizationsDelegate<dynamic> delegate in WolofFallbackLocalizations.delegates) {
      expect(delegate.isSupported(const Locale('wo')), isTrue);
      expect(delegate.isSupported(const Locale('fr')), isFalse);
    }
  });

  testWidgets('en wolof, les textes du framework sont repris en français', (
    WidgetTester tester,
  ) async {
    MaterialLocalizations? material;
    CupertinoLocalizations? cupertino;
    TextDirection? direction;

    await tester.pumpWidget(
      Localizations(
        locale: const Locale('wo'),
        delegates: const <LocalizationsDelegate<dynamic>>[
          ...WolofFallbackLocalizations.delegates,
          GlobalMaterialLocalizations.delegate,
          GlobalCupertinoLocalizations.delegate,
          GlobalWidgetsLocalizations.delegate,
        ],
        child: Builder(
          builder: (BuildContext context) {
            material = MaterialLocalizations.of(context);
            cupertino = CupertinoLocalizations.of(context);
            direction = Directionality.of(context);
            return const SizedBox.shrink();
          },
        ),
      ),
    );
    await tester.pump();

    expect(material?.cancelButtonLabel, 'Annuler');
    expect(cupertino?.cutButtonLabel, 'Couper');
    expect(direction, TextDirection.ltr);
  });
}
