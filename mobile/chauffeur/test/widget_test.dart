import 'package:chauffeur/app.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

/// Tablette en paysage, aux dimensions de la maquette (1180 × 820).
void useLandscapeTablet(WidgetTester tester) {
  tester.view.devicePixelRatio = 1.0;
  tester.view.physicalSize = const Size(1180, 820);
  addTearDown(tester.view.reset);
}

void main() {
  final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));
  final AppLocalizations wo = lookupAppLocalizations(const Locale('wo'));

  testWidgets("sur une tablette en paysage, l'accueil s'affiche en français", (
    WidgetTester tester,
  ) async {
    useLandscapeTablet(tester);
    tester.platformDispatcher.localesTestValue = const <Locale>[Locale('en', 'US')];
    addTearDown(tester.platformDispatcher.clearLocalesTestValue);

    await tester.pumpWidget(const ChauffeurApp());
    await tester.pumpAndSettle();

    expect(find.text(fr.appTitle), findsOneWidget);
    expect(find.text(fr.homeTagline), findsOneWidget);
    expect(find.text(fr.homeStatus), findsOneWidget);
    expect(fr.currentLanguage, 'Langue\u00a0: français');
    expect(find.text('Langue\u00a0: français'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets("en wolof, l'accueil affiche les textes wolof", (WidgetTester tester) async {
    useLandscapeTablet(tester);

    await tester.pumpWidget(const ChauffeurApp(locale: Locale('wo')));
    await tester.pumpAndSettle();

    expect(find.text(wo.appTitle), findsOneWidget);
    expect(find.text(wo.homeTagline), findsOneWidget);
    expect(find.text(fr.homeTagline), findsNothing);
    expect(tester.takeException(), isNull);
  });

  test('les textes wolof sont tous renseignés', () {
    expect(wo.appTitle, isNot(fr.appTitle));
    expect(wo.homeTagline, isNot(fr.homeTagline));
    expect(wo.homeStatus, isNot(fr.homeStatus));
    expect(wo.currentLanguage, isNot(fr.currentLanguage));
  });
}
