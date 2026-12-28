import 'dart:convert';

import 'package:chauffeur/core/api_providers.dart';
import 'package:chauffeur/features/auth/auth_providers.dart';
import 'package:chauffeur/features/auth/driver_auth_config.dart';
import 'package:chauffeur/features/auth/keystore_client_assertion_signer.dart';
import 'package:chauffeur/features/auth/tablet_token_client.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'p256_test_support.dart';

Uint8List hex(String value) => Uint8List.fromList(<int>[
  for (int i = 0; i < value.length; i += 2) int.parse(value.substring(i, i + 2), radix: 16),
]);

// Clé et signature produites par OpenSSL (`openssl dgst -sha256 -sign`) sur le message ci-dessous :
// r et s commencent tous deux par un octet de poids fort à 1, donc le DER porte un 0x00 de tête.
final Uint8List opensslSpki = hex(
  '3059301306072a8648ce3d020106082a8648ce3d0301070342000443407d04dc19d88933270435b91dea8b7541f77c40098578cf3c0443c8294247'
  '521a4698f11bda48260f704819073db3137ac8238e6b487064c34c721dc40bfc',
);
final Uint8List opensslDer = hex(
  '3046022100881ea23cfe00d07b97c1af7c6557a6ceecff733d69fe07ac8edd92055aefe09f022100895a5cb6f18fac9cc732c27235bbeeebc387a4faa69ab57aad362c5dfacbcd59',
);
const String opensslMessage = 'fidju-vecteur-de-test';
const String opensslPem =
    '-----BEGIN PUBLIC KEY-----\n'
    'MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEQ0B9BNwZ2IkzJwQ1uR3qi3VB93xA\n'
    'CYV4zzwEQ8gpQkdSGkaY8RvaSCYPcEgZBz2zE3rII45rSHBkw0xyHcQL/A==\n'
    '-----END PUBLIC KEY-----\n';

Uint8List der(List<int> r, List<int> s) {
  final List<int> body = <int>[0x02, r.length, ...r, 0x02, s.length, ...s];
  return Uint8List.fromList(<int>[0x30, body.length, ...body]);
}

Map<String, Object?> decodePart(String part) =>
    jsonDecode(utf8.decode(base64Url.decode(base64Url.normalize(part)))) as Map<String, Object?>;

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const MethodChannel channel = MethodChannel('sn.fidju.chauffeur/tablet_key');
  final DriverAuthConfig config = DriverAuthConfig.parse(
    origin: 'https://id.exemple.test',
    clientId: 'fidju-tablette-00000000-0000-4000-8000-000000000002',
    redirectUri: 'sn.fidju.chauffeur:/retour',
  );
  final DateTime fixedNow = DateTime.utc(2026, 12, 10, 8, 30, 15);
  final int fixedSeconds = fixedNow.millisecondsSinceEpoch ~/ 1000;
  final Uri tokenEndpoint = config.tokenEndpoint;

  late P256 key;
  late List<MethodCall> calls;

  void mock(Future<Object?> Function(MethodCall call) handler) {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (
      MethodCall call,
    ) {
      calls.add(call);
      return handler(call);
    });
  }

  KeystoreClientAssertionSigner signer() => KeystoreClientAssertionSigner(config: config, now: () => fixedNow);

  setUp(() {
    calls = <MethodCall>[];
    key = P256(BigInt.parse('c9afa9d845ba75166b5c215767b1d6934e50c3db36e89b127b8a622b120f6721', radix: 16));
    // Le « Keystore » du test signe avec une vraie clé EC P-256.
    mock((MethodCall call) async {
      if (call.method == 'sign') return key.signDer(call.arguments as Uint8List);
      if (call.method == 'publicKey') return opensslSpki;
      throw MissingPluginException();
    });
  });
  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null);
  });

  group('derSignatureToRaw', () {
    test('signature OpenSSL : 0x00 de tête retiré, R puis S sur 32 octets', () {
      final Uint8List raw = derSignatureToRaw(opensslDer);
      expect(raw, hasLength(64));
      expect(raw.sublist(0, 32), opensslDer.sublist(5, 37));
      expect(raw.sublist(32), opensslDer.sublist(40, 72));
      final P256Point publicKey = P256.publicPointFromSpki(opensslSpki);
      expect(P256.verifyRaw(publicKey, utf8.encode(opensslMessage), raw), isTrue);
      expect(P256.verifyRaw(publicKey, utf8.encode('autre message'), raw), isFalse);
    });

    test('r et s plus courts que 32 octets : remplis de zéros à gauche', () {
      final Uint8List raw = derSignatureToRaw(der(<int>[0x01, 0x02], <int>[0x7f]));
      expect(raw.sublist(0, 30), everyElement(0));
      expect(raw.sublist(30, 32), <int>[1, 2]);
      expect(raw.sublist(32, 63), everyElement(0));
      expect(raw[63], 0x7f);
    });

    test('r de 32 octets sans 0x00 de tête (bit de poids fort à 0)', () {
      final List<int> r = List<int>.generate(32, (int i) => i == 0 ? 0x11 : i);
      final List<int> s = List<int>.generate(32, (int i) => i == 0 ? 0x22 : 0xff);
      final Uint8List raw = derSignatureToRaw(der(r, s));
      expect(raw.sublist(0, 32), r);
      expect(raw.sublist(32), s);
    });

    test('0x00 de tête superflu sur un entier court : toléré', () {
      final Uint8List raw = derSignatureToRaw(der(<int>[0x00, 0x05], <int>[0x06]));
      expect(raw[31], 5);
      expect(raw[63], 6);
    });

    test('DER mal formé : rejeté', () {
      final List<int> r32 = List<int>.filled(32, 0x11);
      final List<int> r33 = <int>[0x01, ...List<int>.filled(32, 0x11)];
      final Map<String, Uint8List> bad = <String, Uint8List>{
        'vide': Uint8List(0),
        'mauvais tag de séquence': Uint8List.fromList(<int>[0x31, ...opensslDer.sublist(1)]),
        'tronqué': Uint8List.sublistView(opensslDer, 0, opensslDer.length - 1),
        'octet en trop': Uint8List.fromList(<int>[...opensslDer, 0x00]),
        'longueur de séquence fausse': Uint8List.fromList(<int>[0x30, 0x45, ...opensslDer.sublist(2)]),
        'longueur longue non prise en charge': Uint8List.fromList(<int>[0x30, 0x82, 0x00, 0x46, ...opensslDer.sublist(2)]),
        'tag d\'entier faux': Uint8List.fromList(<int>[0x30, 0x06, 0x04, 0x01, 0x01, 0x02, 0x01, 0x01]),
        'entier vide': Uint8List.fromList(<int>[0x30, 0x05, 0x02, 0x00, 0x02, 0x01, 0x01]),
        'r négatif': der(<int>[0x81], <int>[0x01]),
        's négatif': der(<int>[0x01], <int>[0xff]),
        'r de 33 octets significatifs': der(r33, r32),
        's de 33 octets significatifs': der(r32, r33),
        'second entier absent': Uint8List.fromList(<int>[0x30, 0x03, 0x02, 0x01, 0x01]),
      };
      for (final MapEntry<String, Uint8List> entry in bad.entries) {
        expect(() => derSignatureToRaw(entry.value), throwsFormatException, reason: entry.key);
      }
    });
  });

  group('assertion', () {
    test('en-tête, champs et durée, aud = émetteur du royaume', () async {
      final String jws = await signer().sign(endpoint: tokenEndpoint);
      final List<String> parts = jws.split('.');
      expect(parts, hasLength(3));
      expect(jws, isNot(contains('=')));
      expect(decodePart(parts[0]), <String, Object?>{'alg': 'ES256', 'typ': 'JWT'});
      final Map<String, Object?> claims = decodePart(parts[1]);
      expect(claims['iss'], 'fidju-tablette-00000000-0000-4000-8000-000000000002');
      expect(claims['sub'], 'fidju-tablette-00000000-0000-4000-8000-000000000002');
      expect(claims['aud'], 'https://id.exemple.test/auth/realms/fidju');
      expect(claims['iat'], fixedSeconds);
      expect(claims['exp'], fixedSeconds + 60);
      expect(claims['jti'], matches(RegExp(r'^[0-9a-f]{32}$')));
      expect(claims.keys.toSet(), <String>{'iss', 'sub', 'aud', 'jti', 'iat', 'exp'});
    });

    test('l\'audience ne dépend pas du point d\'appel (jeton ou fin de session)', () async {
      final KeystoreClientAssertionSigner s = signer();
      final String forToken = await s.sign(endpoint: config.tokenEndpoint);
      final String forLogout = await s.sign(endpoint: config.logoutEndpoint);
      for (final String jws in <String>[forToken, forLogout]) {
        expect(decodePart(jws.split('.')[1])['aud'], s.issuer);
      }
      expect(s.issuer, isNot(endsWith('/')));
    });

    test('un identifiant (jti) différent à chaque assertion', () async {
      final KeystoreClientAssertionSigner s = signer();
      final Set<Object?> ids = <Object?>{
        for (int i = 0; i < 5; i++) decodePart((await s.sign(endpoint: tokenEndpoint)).split('.')[1])['jti'],
      };
      expect(ids, hasLength(5));
    });

    test('la signature R‖S se vérifie avec la clé publique, sur « en-tête.corps »', () async {
      final String jws = await signer().sign(endpoint: tokenEndpoint);
      final List<String> parts = jws.split('.');
      final Uint8List raw = base64Url.decode(base64Url.normalize(parts[2]));
      expect(raw, hasLength(64));
      expect(P256.verifyRaw(key.publicKey, ascii.encode('${parts[0]}.${parts[1]}'), raw), isTrue);
      // Une assertion modifiée ne se vérifie plus.
      expect(P256.verifyRaw(key.publicKey, ascii.encode('${parts[0]}.${parts[1]}x'), raw), isFalse);
    });

    test('le canal reçoit les octets de « en-tête.corps » et rien d\'autre', () async {
      final String jws = await signer().sign(endpoint: tokenEndpoint);
      final List<String> parts = jws.split('.');
      expect(calls, hasLength(1));
      expect(calls.single.method, 'sign');
      expect(utf8.decode(calls.single.arguments as Uint8List), '${parts[0]}.${parts[1]}');
    });

    test('panne du canal : panne passagère', () async {
      final List<Future<Object?> Function(MethodCall)> failures = <Future<Object?> Function(MethodCall)>[
        (MethodCall call) async => throw PlatformException(code: 'key_error', message: 'KeyStoreException'),
        (MethodCall call) async => throw MissingPluginException(),
        (MethodCall call) async => null,
        (MethodCall call) async => Uint8List.fromList(<int>[1, 2, 3]),
      ];
      for (final Future<Object?> Function(MethodCall) failure in failures) {
        mock(failure);
        await expectLater(signer().sign(endpoint: tokenEndpoint), throwsA(isA<TokenRefreshUnavailable>()));
      }
    });
  });

  group('clé publique', () {
    test('PEM SubjectPublicKeyInfo, lignes de 64 caractères', () async {
      final String pem = await signer().publicKeyPem();
      expect(pem, opensslPem);
      expect(calls.single.method, 'publicKey');
      for (final String line in pem.trim().split('\n').sublist(1, 3)) {
        expect(line.length, lessThanOrEqualTo(64));
      }
    });

    test('clé inattendue ou panne du canal : TabletKeyException', () async {
      mock((MethodCall call) async => Uint8List.fromList(<int>[1, 2, 3]));
      await expectLater(signer().publicKeyPem(), throwsA(isA<TabletKeyException>()));
      mock((MethodCall call) async => throw PlatformException(code: 'key_error'));
      await expectLater(signer().publicKeyPem(), throwsA(isA<TabletKeyException>()));
      mock((MethodCall call) async => null);
      await expectLater(signer().publicKeyPem(), throwsA(isA<TabletKeyException>()));
    });
  });

  test('clientAssertionSignerProvider résout le signataire du Keystore', () {
    final ProviderContainer container = ProviderContainer(
      overrides: [driverAuthConfigProvider.overrideWithValue(config)],
    );
    addTearDown(container.dispose);
    expect(container.read(clientAssertionSignerProvider), isA<KeystoreClientAssertionSigner>());
  });
}
