import 'dart:convert';
import 'dart:math';

import 'package:chauffeur/features/auth/pkce.dart';
import 'package:flutter_test/flutter_test.dart';

String hex(List<int> bytes) => bytes.map((int b) => b.toRadixString(16).padLeft(2, '0')).join();

void main() {
  group('SHA-256', () {
    test('vecteurs de référence', () {
      expect(hex(sha256(<int>[])), 'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855');
      expect(hex(sha256(ascii.encode('abc'))), 'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad');
      expect(
        hex(sha256(ascii.encode('abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq'))),
        '248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1',
      );
    });

    test('message de plusieurs blocs', () {
      expect(
        hex(sha256(ascii.encode('a' * 1000))),
        '41edece42d63e8d9bf515a9ba6932e1c20cbc9f5a5d134645adb5db1b9737ea3',
      );
    });
  });

  group('PKCE', () {
    test('défi S256 de l’exemple de la RFC 7636', () {
      expect(
        PkcePair.challengeFor('dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk'),
        'E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM',
      );
    });

    test('vérificateur de 43 caractères sans remplissage, défi cohérent, jamais deux fois le même', () {
      final PkcePair a = PkcePair.generate();
      final PkcePair b = PkcePair.generate();
      expect(a.verifier, matches(RegExp(r'^[A-Za-z0-9_-]{43}$')));
      expect(a.challenge, PkcePair.challengeFor(a.verifier));
      expect(a.verifier, isNot(b.verifier));
    });

    test('générateur injectable, valeur de state aléatoire', () {
      expect(PkcePair.generate(Random(1)).verifier, PkcePair.generate(Random(1)).verifier);
      expect(generateState(), isNot(generateState()));
      expect(generateState(), matches(RegExp(r'^[A-Za-z0-9_-]{32}$')));
    });

    test('toString ne montre pas le vérificateur', () {
      expect(PkcePair.generate().toString(), 'PkcePair()');
    });
  });
}
