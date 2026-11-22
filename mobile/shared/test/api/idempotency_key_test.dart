import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('la clé générée est un UUID v4, différent à chaque appel', () {
    final Set<String> keys = <String>{for (int i = 0; i < 50; i++) IdempotencyKey.generate()};
    expect(keys, hasLength(50));
    for (final String key in keys) {
      expect(IdempotencyKey.isValid(key), isTrue, reason: key);
      expect(key.length, 36);
      expect(key[14], '4');
    }
  });

  test('isValid refuse ce qui n’est pas un UUID v4', () {
    expect(IdempotencyKey.isValid(''), isFalse);
    expect(IdempotencyKey.isValid('123'), isFalse);
    expect(IdempotencyKey.isValid('123e4567-e89b-12d3-a456-426614174000'), isFalse); // version 1
    expect(IdempotencyKey.isValid('123E4567-E89B-42D3-A456-426614174000'), isFalse); // majuscules
  });
}
