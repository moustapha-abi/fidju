import 'dart:typed_data';

import 'package:crypto/crypto.dart';

/// ECDSA P-256 minimal pour les tests : signe et vérifie sans dépendre du code
/// testé. Jamais utilisé hors des tests (nonce fixe).
class P256 {
  P256(this.privateKey) : publicKey = _mul(privateKey, _g)!;

  final BigInt privateKey;
  final P256Point publicKey;

  static final BigInt _p = BigInt.parse('ffffffff00000001000000000000000000000000ffffffffffffffffffffffff', radix: 16);
  static final BigInt _a = _p - BigInt.from(3);
  static final BigInt n = BigInt.parse('ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551', radix: 16);
  static final P256Point _g = P256Point(
    BigInt.parse('6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296', radix: 16),
    BigInt.parse('4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5', radix: 16),
  );

  /// Point public à partir d'un SubjectPublicKeyInfo DER de 91 octets.
  static P256Point publicPointFromSpki(Uint8List spki) =>
      P256Point(_int(spki.sublist(27, 59)), _int(spki.sublist(59, 91)));

  /// Signature DER de [message] (SHA-256), nonce fixe.
  Uint8List signDer(List<int> message) {
    final BigInt z = _hash(message);
    final BigInt k = BigInt.from(0x1234567) * BigInt.from(0x89abcdef) + BigInt.one;
    final P256Point r = _mul(k, _g)!;
    final BigInt rr = r.x % n;
    final BigInt s = (k.modInverse(n) * (z + rr * privateKey)) % n;
    return derFromIntegers(rr, s);
  }

  /// Vérifie une signature R‖S de 64 octets.
  static bool verifyRaw(P256Point publicKey, List<int> message, Uint8List raw) {
    if (raw.length != 64) return false;
    final BigInt r = _int(raw.sublist(0, 32));
    final BigInt s = _int(raw.sublist(32));
    return verify(publicKey, message, r, s);
  }

  static bool verify(P256Point publicKey, List<int> message, BigInt r, BigInt s) {
    if (r <= BigInt.zero || r >= n || s <= BigInt.zero || s >= n) return false;
    final BigInt z = _hash(message);
    final BigInt w = s.modInverse(n);
    final P256Point? sum = _add(_mul(z * w % n, _g), _mul(r * w % n, publicKey));
    return sum != null && sum.x % n == r;
  }

  /// `SEQUENCE { INTEGER r, INTEGER s }` en DER minimal.
  static Uint8List derFromIntegers(BigInt r, BigInt s) {
    final List<int> body = <int>[..._derInteger(r), ..._derInteger(s)];
    return Uint8List.fromList(<int>[0x30, body.length, ...body]);
  }

  static List<int> _derInteger(BigInt value) {
    List<int> bytes = _bytes(value);
    if (bytes.first & 0x80 != 0) bytes = <int>[0, ...bytes];
    return <int>[0x02, bytes.length, ...bytes];
  }

  static List<int> _bytes(BigInt value) {
    final List<int> out = <int>[];
    BigInt v = value;
    while (v > BigInt.zero) {
      out.insert(0, (v & BigInt.from(0xff)).toInt());
      v >>= 8;
    }
    return out.isEmpty ? <int>[0] : out;
  }

  static BigInt _int(List<int> bytes) {
    BigInt v = BigInt.zero;
    for (final int b in bytes) {
      v = (v << 8) | BigInt.from(b);
    }
    return v;
  }

  static BigInt _hash(List<int> message) => _int(sha256.convert(message).bytes);

  static P256Point? _add(P256Point? a, P256Point? b) {
    if (a == null) return b;
    if (b == null) return a;
    final BigInt lambda;
    if (a.x == b.x) {
      if ((a.y + b.y) % _p == BigInt.zero) return null;
      lambda = (BigInt.from(3) * a.x * a.x + _a) * (BigInt.two * a.y).modInverse(_p) % _p;
    } else {
      lambda = (b.y - a.y) * ((b.x - a.x) % _p).modInverse(_p) % _p;
    }
    final BigInt x = (lambda * lambda - a.x - b.x) % _p;
    return P256Point(x, (lambda * (a.x - x) - a.y) % _p);
  }

  static P256Point? _mul(BigInt k, P256Point? point) {
    P256Point? result;
    P256Point? addend = point;
    BigInt rest = k;
    while (rest > BigInt.zero) {
      if (rest.isOdd) result = _add(result, addend);
      addend = _add(addend, addend);
      rest >>= 1;
    }
    return result;
  }
}

class P256Point {
  const P256Point(this.x, this.y);

  final BigInt x;
  final BigInt y;
}
