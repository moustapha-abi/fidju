import {
  DakarDateTimePipe,
  DISPLAY_TIME_ZONE,
  formatDakarDateTime,
  IntegerPipe,
} from './format.pipes';

describe('Affichage des dates et des nombres', () => {
  it('affiche un instant UTC dans le fuseau Africa/Dakar, au format de la charte', () => {
    expect(DISPLAY_TIME_ZONE).toBe('Africa/Dakar');
    expect(formatDakarDateTime('2026-10-23T10:42:03.120Z')).toBe('23/10/2026 · 10:42');
    expect(formatDakarDateTime('2026-12-31T23:59:59Z')).toBe('31/12/2026 · 23:59');
    expect(new DakarDateTimePipe().transform(new Date('2026-01-05T00:05:00Z'))).toBe(
      '05/01/2026 · 00:05',
    );
  });

  it('ne dépend pas du fuseau du poste', () => {
    // Même instant écrit avec un décalage : le résultat reste l'heure de Dakar.
    expect(formatDakarDateTime('2026-10-23T06:42:00-04:00')).toBe('23/10/2026 · 10:42');
  });

  it('renvoie une chaîne vide pour une date absente ou illisible', () => {
    expect(formatDakarDateTime(null)).toBe('');
    expect(formatDakarDateTime(undefined)).toBe('');
    expect(formatDakarDateTime('')).toBe('');
    expect(formatDakarDateTime('pas une date')).toBe('');
  });

  it('sépare les milliers à la française', () => {
    const pipe = new IntegerPipe();
    expect(pipe.transform(12450).replace(/\s/g, ' ')).toBe('12 450');
    expect(pipe.transform(0)).toBe('0');
    expect(pipe.transform(null)).toBe('');
  });
});
