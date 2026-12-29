import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support.dart';

/// Ouvre la saisie du code (si besoin) et écrit [code], sans le vérifier.
Future<void> typeCode(WidgetTester tester, String code) async {
  final Finder add = find.text('Ajouter un code promo');
  if (find.byType(TextField).evaluate().isEmpty) {
    // Avec un grand texte, la ligne est sous la partie construite de la liste.
    await tester.scrollUntilVisible(
      add,
      100,
      scrollable: find
          .descendant(
            of: find.byKey(const ValueKey<String>('price-list')),
            matching: find.byType(Scrollable),
          )
          .first,
    );
    await tapVisible(tester, add);
    await tester.pumpAndSettle();
  }
  await tester.ensureVisible(find.byType(TextField));
  await tester.enterText(find.byType(TextField), code);
  await tester.pumpAndSettle();
}

/// Saisit [code] puis touche « Appliquer ».
Future<void> applyCode(WidgetTester tester, String code) async {
  await typeCode(tester, code);
  await tapVisible(tester, find.text('Appliquer'));
  await tester.pumpAndSettle();
}
