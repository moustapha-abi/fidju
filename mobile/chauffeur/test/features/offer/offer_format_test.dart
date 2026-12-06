import 'package:chauffeur/features/offer/offer_format.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  group('formatXof', () {
    test('espace insécable entre les milliers', () {
      expect(formatXof(0), '0');
      expect(formatXof(500), '500');
      expect(formatXof(1400), '1 400');
      expect(formatXof(1234567), '1 234 567');
    });
  });

  group('formatDistance', () {
    test('sous le kilomètre, en mètres', () {
      expect(formatDistance(0), '0 m');
      expect(formatDistance(850), '850 m');
      expect(formatDistance(999), '999 m');
    });

    test('au-delà, en kilomètres avec une décimale et la virgule', () {
      expect(formatDistance(1000), '1 km');
      expect(formatDistance(1200), '1,2 km');
      expect(formatDistance(1240), '1,2 km');
      expect(formatDistance(1250), '1,3 km');
      expect(formatDistance(2000), '2 km');
      expect(formatDistance(12340), '12,3 km');
    });
  });

  group('formatMinutes', () {
    test('arrondi à la minute supérieure, une minute au moins', () {
      expect(formatMinutes(0), '1 min');
      expect(formatMinutes(30), '1 min');
      expect(formatMinutes(60), '1 min');
      expect(formatMinutes(61), '2 min');
      expect(formatMinutes(240), '4 min');
    });
  });

  group('remainingSeconds', () {
    test('un reste de quelques millisecondes compte pour une seconde', () {
      expect(remainingSeconds(const Duration(seconds: 30)), 30);
      expect(remainingSeconds(const Duration(milliseconds: 400)), 1);
      expect(remainingSeconds(Duration.zero), 0);
    });
  });
}
