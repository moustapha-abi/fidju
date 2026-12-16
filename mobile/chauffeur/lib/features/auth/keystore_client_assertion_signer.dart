import 'dart:convert';
import 'dart:math';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/services.dart';

import 'driver_auth_config.dart';
import 'pkce.dart' show sha256;
import 'tablet_token_client.dart';

/// Canal de la clé EC P-256 de la tablette (Android Keystore, `TabletKeyChannel.kt`).
/// Méthodes : `sign` (octets à signer, signature DER renvoyée) et `publicKey`
/// (X.509 SubjectPublicKeyInfo, DER).
const MethodChannel tabletKeyChannel = MethodChannel('sn.fidju.chauffeur/tablet_key');

/// Durée de validité de l'assertion, en secondes (usage unique, juste le temps de l'appel).
const int clientAssertionLifetimeSeconds = 60;

/// La clé de la tablette est inutilisable (canal absent, refus du Keystore, clé inattendue).
class TabletKeyException implements Exception {
  const TabletKeyException();

  @override
  String toString() => 'TabletKeyException';
}

/// Clé publique de la tablette, telle que la rend l'Android Keystore (X.509
/// SubjectPublicKeyInfo, DER). Seule donnée de la clé qui sort du téléphone : la
/// clé privée n'en sort jamais (ADR 0040).
class TabletPublicKey {
  /// [der] est contrôlé : EC P-256, `SubjectPublicKeyInfo` de 91 octets.
  TabletPublicKey.fromDer(Uint8List der) : der = Uint8List.fromList(der) {
    if (!_isP256PublicKeyInfo(this.der)) throw const TabletKeyException();
  }

  /// Octets DER de la clé.
  final Uint8List der;

  /// PEM de la clé, à enregistrer dans `cle.pem` pour `enroler-tablette.sh`.
  String get pem => publicKeyInfoToPem(der);

  /// Empreinte : SHA-256 des octets DER, 64 caractères hexadécimaux minuscules
  /// (définition de la proposition 61 du design, validée par `conformite`).
  /// Calculée sur la clé rendue par le Keystore, jamais sur un texte copié.
  String get fingerprint {
    final StringBuffer out = StringBuffer();
    for (final int byte in sha256(der)) {
      out.write(byte.toRadixString(16).padLeft(2, '0'));
    }
    return out.toString();
  }
}

/// Lit la clé publique de la tablette par [channel] ; le Keystore la crée si elle
/// manque. [TabletKeyException] si le canal échoue ou rend autre chose qu'une
/// clé EC P-256.
Future<TabletPublicKey> readTabletPublicKey([MethodChannel channel = tabletKeyChannel]) async {
  final Uint8List? der;
  try {
    der = await channel.invokeMethod<Uint8List>('publicKey');
  } on Object {
    throw const TabletKeyException();
  }
  if (der == null) throw const TabletKeyException();
  return TabletPublicKey.fromDer(der);
}

/// Signataire de l'assertion JWT du client Keycloak de la tablette (RFC 7523,
/// ADR 0040, points 2, 7 et 12) avec la clé EC P-256 de l'Android Keystore.
///
/// Format (celui de `infra/scripts/essayer-connexion-chauffeur.sh`) : en-tête
/// `{"alg":"ES256","typ":"JWT"}` ; corps `iss` = `sub` = `client_id`, `aud` =
/// émetteur du royaume, `jti` aléatoire, `iat`, `exp` = `iat` + 60 s ; signature
/// R‖S sur 64 octets.
class KeystoreClientAssertionSigner implements ClientAssertionSigner {
  KeystoreClientAssertionSigner({
    required this.config,
    this.channel = tabletKeyChannel,
    DateTime Function()? now,
    Random? random,
  }) : _now = now ?? DateTime.now,
       _random = random ?? Random.secure();

  final DriverAuthConfig config;
  /// Canal de la clé (remplacé dans les tests).
  final MethodChannel channel;
  final DateTime Function() _now;
  final Random _random;

  /// Émetteur du royaume (`iss` des jetons de Keycloak), sans barre finale :
  /// c'est l'audience attendue de l'assertion.
  String get issuer => config.keycloakOrigin
      .replace(path: DriverAuthConfig.realmPath.substring(0, DriverAuthConfig.realmPath.length - 1))
      .toString();

  /// [endpoint] n'entre pas dans l'assertion : Keycloak attend l'émetteur du
  /// royaume comme audience, pas l'adresse du point de jeton ou de fin de session.
  @override
  Future<String> sign({required Uri endpoint}) async {
    try {
      final int issuedAt = _now().toUtc().millisecondsSinceEpoch ~/ 1000;
      final String header = _b64(utf8.encode(jsonEncode(<String, Object>{'alg': 'ES256', 'typ': 'JWT'})));
      final String body = _b64(
        utf8.encode(
          jsonEncode(<String, Object>{
            'iss': config.clientId,
            'sub': config.clientId,
            'aud': issuer,
            'jti': _randomId(),
            'iat': issuedAt,
            'exp': issuedAt + clientAssertionLifetimeSeconds,
          }),
        ),
      );
      final Uint8List input = Uint8List.fromList(ascii.encode('$header.$body'));
      final Uint8List? der = await channel.invokeMethod<Uint8List>('sign', input);
      if (der == null) throw const TabletKeyException();
      return '$header.$body.${_b64(derSignatureToRaw(der))}';
    } on Object {
      // Contrat de [ClientAssertionSigner] : toute panne de signature est passagère.
      throw const TokenRefreshUnavailable();
    }
  }

  /// Clé publique de la tablette au format PEM (`-----BEGIN PUBLIC KEY-----`),
  /// à passer à `enroler-tablette.sh --cle-publique`. Génère la clé si besoin.
  Future<String> publicKeyPem() async => (await readTabletPublicKey(channel)).pem;

  String _randomId() {
    final StringBuffer out = StringBuffer();
    for (int i = 0; i < 16; i++) {
      out.write(_random.nextInt(256).toRadixString(16).padLeft(2, '0'));
    }
    return out.toString();
  }
}

String _b64(List<int> bytes) => base64Url.encode(bytes).replaceAll('=', '');

// Préfixe DER d'un SubjectPublicKeyInfo EC P-256 (id-ecPublicKey, prime256v1, point non compressé).
const List<int> _p256SpkiPrefix = <int>[
  0x30, 0x59, 0x30, 0x13, 0x06, 0x07, 0x2a, 0x86, 0x48, 0xce, 0x3d, 0x02, 0x01, //
  0x06, 0x08, 0x2a, 0x86, 0x48, 0xce, 0x3d, 0x03, 0x01, 0x07, 0x03, 0x42, 0x00, 0x04,
];

bool _isP256PublicKeyInfo(Uint8List der) {
  if (der.length != _p256SpkiPrefix.length + 64) return false;
  for (int i = 0; i < _p256SpkiPrefix.length; i++) {
    if (der[i] != _p256SpkiPrefix[i]) return false;
  }
  return true;
}

/// PEM d'une clé publique DER : lignes de 64 caractères.
String publicKeyInfoToPem(Uint8List der) {
  final String encoded = base64.encode(der);
  final StringBuffer out = StringBuffer('-----BEGIN PUBLIC KEY-----\n');
  for (int i = 0; i < encoded.length; i += 64) {
    out.write('${encoded.substring(i, min(i + 64, encoded.length))}\n');
  }
  out.write('-----END PUBLIC KEY-----\n');
  return out.toString();
}

/// Convertit une signature ECDSA DER (`SEQUENCE { INTEGER r, INTEGER s }`) en
/// R‖S de 64 octets (JWS ES256, RFC 7518 §3.4). [FormatException] si le DER est
/// mal formé : tag, longueur, entier vide ou négatif, entier de plus de 32
/// octets significatifs, octets en trop.
Uint8List derSignatureToRaw(Uint8List der) {
  int pos = 0;
  int readByte() {
    if (pos >= der.length) throw const FormatException('DER tronqué');
    return der[pos++];
  }

  int readLength() {
    final int first = readByte();
    if (first < 0x80) return first;
    if (first == 0x81) return readByte();
    throw const FormatException('longueur DER non prise en charge');
  }

  Uint8List readInteger() {
    if (readByte() != 0x02) throw const FormatException('entier DER attendu');
    final int length = readLength();
    if (length == 0 || pos + length > der.length) throw const FormatException('entier DER invalide');
    if (der[pos] & 0x80 != 0) throw const FormatException('entier DER négatif');
    int start = pos;
    final int end = pos + length;
    pos = end;
    while (start < end - 1 && der[start] == 0) {
      start++;
    }
    if (end - start > 32) throw const FormatException('entier DER trop long');
    return Uint8List.sublistView(der, start, end);
  }

  if (readByte() != 0x30) throw const FormatException('séquence DER attendue');
  final int sequenceLength = readLength();
  if (pos + sequenceLength != der.length) throw const FormatException('longueur de séquence DER invalide');
  final Uint8List r = readInteger();
  final Uint8List s = readInteger();
  if (pos != der.length) throw const FormatException('octets DER en trop');
  final Uint8List raw = Uint8List(64);
  raw.setRange(32 - r.length, 32, r);
  raw.setRange(64 - s.length, 64, s);
  return raw;
}
