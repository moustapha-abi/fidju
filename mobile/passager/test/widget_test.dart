import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/app.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

void main() {
  final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));
  final AppLocalizations wo = lookupAppLocalizations(const Locale('wo'));

  testWidgets("sur un appareil dans une autre langue, l'accueil s'affiche en français", (
    WidgetTester tester,
  ) async {
    tester.platformDispatcher.localesTestValue = const <Locale>[Locale('en', 'US')];
    addTearDown(tester.platformDispatcher.clearLocalesTestValue);

    await tester.pumpWidget(const PassagerApp());
    await tester.pumpAndSettle();

    expect(find.text(fr.appTitle), findsOneWidget);
    expect(find.text(fr.homeTagline), findsOneWidget);
    expect(find.text(fr.homeStatus), findsOneWidget);
    expect(fr.currentLanguage, 'Langue\u00a0: français');
    expect(find.text('Langue\u00a0: français'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets("en wolof, l'accueil affiche les textes wolof", (WidgetTester tester) async {
    await tester.pumpWidget(const PassagerApp(locale: Locale('wo')));
    await tester.pumpAndSettle();

    expect(find.text(wo.homeTagline), findsOneWidget);
    expect(find.text(wo.currentLanguage), findsOneWidget);
    expect(find.text(fr.homeTagline), findsNothing);
    expect(tester.takeException(), isNull);
  });

  test('les textes wolof sont tous renseignés', () {
    expect(wo.appTitle, isNotEmpty);
    expect(wo.homeTagline, isNot(fr.homeTagline));
    expect(wo.homeStatus, isNot(fr.homeStatus));
    expect(wo.currentLanguage, isNot(fr.currentLanguage));
  });
}
