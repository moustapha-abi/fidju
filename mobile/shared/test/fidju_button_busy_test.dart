import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/charter_test_app.dart';

void main() {
  testWidgets('action en cours : bouton désactivé, anneau jaune et raison', (WidgetTester tester) async {
    await tester.pumpWidget(charterTestApp(
      const FidjuButton(
        label: 'Recevoir le code',
        onPressed: null,
        busy: true,
        disabledReason: 'Envoi en cours…',
      ),
    ));

    expect(find.text('Envoi en cours…'), findsOneWidget);
    final CircularProgressIndicator ring =
        tester.widget<CircularProgressIndicator>(find.byType(CircularProgressIndicator));
    expect(ring.color, FidjuColors.yellow);
    expect(tester.widget<TextButton>(find.byType(TextButton)).onPressed, isNull);
  });

  testWidgets('sans action en cours : pas d’anneau', (WidgetTester tester) async {
    await tester.pumpWidget(charterTestApp(
      const FidjuButton(label: 'Recevoir le code', onPressed: null, disabledReason: 'Saisie bloquée'),
    ));
    expect(find.byType(CircularProgressIndicator), findsNothing);
  });
}
