import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support.dart';

/// Ouvre la saisie du code (si besoin) et écrit [code], sans le vérifier.
Future<void> typeCode(WidgetTester tester, String code) async {
  final Finder add = find.text('Ajouter un code promo');
  if (add.evaluate().isNotEmpty) {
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
