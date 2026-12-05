import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

/// Typographie française (charte, section 9 ; ADR 0051) : espace insécable
/// U+00A0 devant « : ; ! ? » et à l'intérieur des guillemets « ».
void main() {
  test('app_fr.arb : espace insécable devant la ponctuation double et dans les guillemets', () {
    final Map<String, Object?> arb =
        jsonDecode(File('lib/l10n/app_fr.arb').readAsStringSync()) as Map<String, Object?>;
    final RegExp plainBeforeMark = RegExp(r'\S [:;!?»]');
    final RegExp plainAfterOpening = RegExp(r'« ');
    for (final MapEntry<String, Object?> entry in arb.entries) {
      final Object? value = entry.value;
      if (entry.key.startsWith('@') || value is! String) continue;
      expect(plainBeforeMark.hasMatch(value), isFalse, reason: '${entry.key} : espace ordinaire avant la ponctuation');
      expect(plainAfterOpening.hasMatch(value), isFalse, reason: '${entry.key} : espace ordinaire après «');
    }
  });
}
