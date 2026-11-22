import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/charter_test_app.dart';

void main() {
  testWidgets('le préfixe fixe s’affiche devant la saisie sans entrer dans sa valeur', (
    WidgetTester tester,
  ) async {
    final TextEditingController controller = TextEditingController();
    addTearDown(controller.dispose);
    await tester.pumpWidget(charterTestApp(
      FidjuTextField(
        label: 'Numéro de téléphone',
        icon: Icons.phone_outlined,
        prefixText: '+221 ',
        controller: controller,
      ),
    ));

    expect(find.text('+221 '), findsOneWidget);
    await tester.enterText(find.byType(TextField), '771234567');
    expect(controller.text, '771234567');
  });

  testWidgets('saisie privée : ni correction ni suggestions, saisie visible, indications de saisie automatique', (
    WidgetTester tester,
  ) async {
    await tester.pumpWidget(charterTestApp(
      const FidjuTextField(
        label: 'Code',
        icon: Icons.password_outlined,
        privateInput: true,
        autofillHints: <String>[AutofillHints.oneTimeCode],
        semanticsLabel: 'Code reçu par SMS',
      ),
    ));

    final TextField field = tester.widget<TextField>(find.byType(TextField));
    expect(field.autocorrect, isFalse);
    expect(field.enableSuggestions, isFalse);
    expect(field.obscureText, isFalse);
    expect(field.autofillHints, contains(AutofillHints.oneTimeCode));
    expect(find.bySemanticsLabel('Code reçu par SMS'), findsWidgets);
    expect(tester.getSize(find.byType(TextField)).height, greaterThanOrEqualTo(56));
  });

  testWidgets('sans saisie privée : correction et suggestions actives', (WidgetTester tester) async {
    await tester.pumpWidget(charterTestApp(
      const FidjuTextField(label: 'Nom', icon: Icons.person_outline),
    ));
    final TextField field = tester.widget<TextField>(find.byType(TextField));
    expect(field.autocorrect, isTrue);
    expect(field.enableSuggestions, isTrue);
  });
}
