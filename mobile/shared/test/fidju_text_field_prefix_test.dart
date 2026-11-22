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
}
