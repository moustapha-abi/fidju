import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/auth/phone_number.dart';

void main() {
  test('la saisie tolérante est normalisée en +221 suivi de 9 chiffres', () {
    for (final String raw in <String>[
      '77 123 45 67',
      '771234567',
      '77.123.45.67',
      '77-123-45-67',
      '+221 77 123 45 67',
      '+221771234567',
      '221771234567',
      '00221771234567',
      '(77) 123 45 67',
      ' 77 123 45 67 ',
    ]) {
      expect(PhoneNumber.normalize(raw), '+221771234567', reason: raw);
    }
  });

  test('un numéro qui n’a pas 9 chiffres ou contient autre chose est refusé', () {
    for (final String raw in <String>[
      '',
      '77 123 45',
      '77 123 45 678',
      '+33 6 12 34 56 78',
      '77 123 45 6a',
      '+221 7712345678',
      '++221771234567',
      'abc',
    ]) {
      expect(PhoneNumber.normalize(raw), isNull, reason: raw);
    }
  });

  test('le numéro masqué ne montre que les deux derniers chiffres', () {
    expect(PhoneNumber.masked('+221771234567'), '+221 •• ••• •• 67');
    expect(PhoneNumber.lastTwoDigits('+221771234567'), '67');
    expect(PhoneNumber.masked('+221771234567'), isNot(contains('1234')));
  });
}
