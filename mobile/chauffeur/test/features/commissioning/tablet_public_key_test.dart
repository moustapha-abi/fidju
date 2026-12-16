import 'dart:convert';
import 'dart:typed_data';

import 'package:chauffeur/features/auth/keystore_client_assertion_signer.dart';
import 'package:chauffeur/features/commissioning/tablet_key_source.dart';
import 'package:crypto/crypto.dart' as crypto;
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'commissioning_fakes.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const MethodChannel channel = MethodChannel('sn.fidju.chauffeur/tablet_key');

  void mock(Future<Object?> Function(MethodCall call) handler) {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, handler);
    addTearDown(
      () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null),
    );
  }

  group('empreinte', () {
    test('SHA-256 des octets DER, 64 caractères hexadécimaux minuscules', () {
      final Uint8List der = fakeKeyDer(7);
      final TabletPublicKey key = TabletPublicKey.fromDer(der);

      expect(key.fingerprint, crypto.sha256.convert(der).toString());
      expect(key.fingerprint, matches(RegExp(r'^[0-9a-f]{64}$')));
    });

    test('deux clés différentes, deux empreintes différentes', () {
      expect(fakeKey(1).fingerprint, isNot(fakeKey(2).fingerprint));
    });

    test('groupes de huit caractères, huit groupes', () {
      // Reconstitue l'empreinte : les groupes mis bout à bout redonnent les 64 caractères.
      final String fingerprint = fakeKey(1).fingerprint;
      final List<String> groups = <String>[for (int i = 0; i < 64; i += 8) fingerprint.substring(i, i + 8)];

      expect(groups, hasLength(8));
      expect(groups.join(), fingerprint);
    });

    test('calculée sur la clé rendue, pas sur le PEM copié : elle ne change pas si le texte change', () {
      final TabletPublicKey key = fakeKey(3);
      final String fingerprint = key.fingerprint;
      // Le PEM en est dérivé, jamais l'inverse : même clé, même empreinte, quel que soit le texte copié.
      final Uint8List decoded = base64.decode(key.pem.split('\n').where((String l) => !l.startsWith('-----')).join());

      expect(crypto.sha256.convert(decoded).toString(), fingerprint);
    });
  });

  group('PEM', () {
    test('lignes de 64 caractères, balises standard, 91 octets décodés', () {
      final TabletPublicKey key = fakeKey(5);
      final List<String> lines = key.pem.trimRight().split('\n');

      expect(lines.first, '-----BEGIN PUBLIC KEY-----');
      expect(lines.last, '-----END PUBLIC KEY-----');
      expect(lines[1], hasLength(64));
      expect(lines[2], hasLength(60));
      expect(key.der, hasLength(91));
    });
  });

  group('contrôle de la clé rendue', () {
    test('un DER qui n’est pas une clé EC P-256 est refusé', () {
      expect(() => TabletPublicKey.fromDer(Uint8List(91)), throwsA(isA<TabletKeyException>()));
      expect(() => TabletPublicKey.fromDer(Uint8List(10)), throwsA(isA<TabletKeyException>()));
      final Uint8List wrongPrefix = fakeKeyDer(1)..[5] = 0x00;
      expect(() => TabletPublicKey.fromDer(wrongPrefix), throwsA(isA<TabletKeyException>()));
    });
  });

  group('lecture par le canal du Keystore', () {
    test('la source lit la méthode publicKey du même canal que le signataire', () async {
      final List<String> methods = <String>[];
      mock((MethodCall call) async {
        methods.add(call.method);
        return fakeKeyDer(9);
      });

      final TabletPublicKey key = await const KeystoreTabletKeySource().read();

      expect(methods, <String>['publicKey']);
      expect(key.fingerprint, fakeKey(9).fingerprint);
    });

    test('canal en erreur ou réponse vide : TabletKeyException, sans reprendre le message', () async {
      mock((MethodCall call) async => throw PlatformException(code: 'key_error', message: 'détail du Keystore'));
      try {
        await const KeystoreTabletKeySource().read();
        fail('doit échouer');
      } on TabletKeyException catch (error) {
        expect(error.toString(), isNot(contains('Keystore')));
      }
      mock((MethodCall call) async => null);
      await expectLater(const KeystoreTabletKeySource().read(), throwsA(isA<TabletKeyException>()));
    });
  });
}
