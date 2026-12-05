import 'package:chauffeur/features/service/service_format.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('milliers séparés par une espace insécable', () {
    expect(formatKm(0), '0');
    expect(formatKm(999), '999');
    expect(formatKm(12480), '12\u00a0480');
    expect(formatKm(1234567), '1\u00a0234\u00a0567');
  });

  test('l\'unité est collée au nombre par une espace insécable : « 12 480 km » ne se coupe pas', () {
    expect(formatKmWithUnit(12480), '12\u00a0480\u00a0km');
    expect(formatKmWithUnit(12480), isNot(contains(' ')));
  });
}
