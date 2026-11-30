import 'package:chauffeur/features/auth/configuration_error_app.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  testWidgets('configuration absente : message clair, sans valeur de configuration', (tester) async {
    tester.view.devicePixelRatio = 1.0;
    tester.view.physicalSize = const Size(360, 800);
    addTearDown(tester.view.reset);
    await tester.pumpWidget(const ConfigurationErrorApp());
    await tester.pumpAndSettle();

    final AppLocalizations fr = lookupAppLocalizations(const Locale('fr'));
    expect(find.text(fr.configurationMissing), findsOneWidget);
    expect(fr.configurationMissing, contains('téléphone'));
    expect(tester.takeException(), isNull);
  });
}
