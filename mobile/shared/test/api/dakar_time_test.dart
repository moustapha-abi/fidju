import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('sans initialisation, l’usage est refusé clairement', () {
    // Ce test passe en premier : le groupe suivant initialise la base.
    expect(() => DakarTime.toDakar(DateTime.utc(2026)), throwsStateError);
  });

  group('heure de Dakar', () {
    setUpAll(DakarTime.ensureInitialized);

    final DateTime instant = DateTime.utc(2026, 11, 22, 23, 30);

    test('formats HH:mm, JJ/MM/AAAA et date et heure', () {
      expect(DakarTime.formatTime(instant), '23:30');
      expect(DakarTime.formatDate(instant), '22/11/2026');
      expect(DakarTime.formatDateTime(instant), '22/11/2026 · 23:30');
    });

    test('zéros de tête : 1er janvier, 00:05', () {
      final DateTime start = DateTime.utc(2027, 1, 1, 0, 5);
      expect(DakarTime.formatTime(start), '00:05');
      expect(DakarTime.formatDate(start), '01/01/2027');
    });

    test('le résultat ne dépend pas du fuseau de l’appareil', () {
      // Même instant exprimé en UTC, avec un décalage de +02:00 (autre fuseau)
      // et en heure locale de l’appareil : une seule heure de Dakar.
      final DateTime autreFuseau = DateTime.parse('2026-11-23T01:30:00+02:00');
      for (final DateTime same in <DateTime>[instant, autreFuseau, instant.toLocal()]) {
        expect(same.toUtc(), instant);
        expect(DakarTime.formatTime(same), '23:30');
        expect(DakarTime.formatDate(same), '22/11/2026');
      }
    });

    test('passage à minuit : la date suit l’heure de Dakar, pas celle de l’appareil', () {
      final DateTime avantMinuit = DateTime.parse('2026-11-22T23:59:00+00:00');
      final DateTime apresMinuit = DateTime.parse('2026-11-23T00:00:00+00:00');
      expect(DakarTime.formatDate(avantMinuit), '22/11/2026');
      expect(DakarTime.formatDate(apresMinuit), '23/11/2026');
    });

    test('la conversion passe par la base IANA (nom du fuseau)', () {
      expect(DakarTime.toDakar(instant).location.name, 'Africa/Dakar');
    });
  });
}
