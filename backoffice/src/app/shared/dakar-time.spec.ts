import {
  dakarDateTimeLocal,
  dakarDateTimeUtc,
  dakarDay,
  dakarDayStartUtc,
  durationParts,
} from './dakar-time';

describe('Jours et durées à l’heure de Dakar', () => {
  it('donne le jour civil de Dakar d’un instant, au format d’un champ date', () => {
    expect(dakarDay(Date.parse('2026-11-02T10:00:00Z'))).toBe('2026-11-02');
    expect(dakarDay(Date.parse('2026-11-02T23:59:59Z'))).toBe('2026-11-02');
    expect(dakarDay(Date.parse('2026-12-31T23:59:59Z'))).toBe('2026-12-31');
    expect(dakarDay(Date.parse('2027-01-01T00:00:00Z'))).toBe('2027-01-01');
  });

  it('donne l’instant UTC du début d’un jour de Dakar (UTC+0 toute l’année)', () => {
    expect(dakarDayStartUtc('2026-10-30')).toBe('2026-10-30T00:00:00.000Z');
    expect(dakarDayStartUtc('2026-03-29')).toBe('2026-03-29T00:00:00.000Z');
  });

  it('décale au lendemain, mois et année compris', () => {
    expect(dakarDayStartUtc('2026-10-30', 1)).toBe('2026-10-31T00:00:00.000Z');
    expect(dakarDayStartUtc('2026-10-31', 1)).toBe('2026-11-01T00:00:00.000Z');
    expect(dakarDayStartUtc('2026-12-31', 1)).toBe('2027-01-01T00:00:00.000Z');
  });

  it('refuse un jour illisible ou inexistant', () => {
    expect(dakarDayStartUtc('')).toBeNull();
    expect(dakarDayStartUtc('30/10/2026')).toBeNull();
    expect(dakarDayStartUtc('2026-02-30')).toBeNull();
    expect(dakarDayStartUtc('2026-13-01')).toBeNull();
  });

  it('donne l’instant UTC d’une date et d’une heure saisies à l’heure de Dakar', () => {
    expect(dakarDateTimeUtc('2026-10-30T09:45')).toBe('2026-10-30T09:45:00.000Z');
    expect(dakarDateTimeUtc('2026-12-31T23:59')).toBe('2026-12-31T23:59:00.000Z');
  });

  it('refuse une date et une heure illisibles ou inexistantes', () => {
    expect(dakarDateTimeUtc('')).toBeNull();
    expect(dakarDateTimeUtc('2026-10-30')).toBeNull();
    expect(dakarDateTimeUtc('2026-02-30T10:00')).toBeNull();
    expect(dakarDateTimeUtc('2026-10-30T24:00')).toBeNull();
    expect(dakarDateTimeUtc('2026-10-30T10:60')).toBeNull();
  });

  it('donne la valeur d’un champ date et heure de Dakar pour un instant du serveur', () => {
    expect(dakarDateTimeLocal('2026-11-03T07:30:00Z')).toBe('2026-11-03T07:30');
    expect(dakarDateTimeLocal('2026-11-03T08:30:00+01:00')).toBe('2026-11-03T07:30');
    expect(dakarDateTimeLocal('2026-12-31T23:59:59.999Z')).toBe('2026-12-31T23:59');
    expect(dakarDateTimeUtc(dakarDateTimeLocal('2026-11-03T07:30:00Z'))).toBe(
      '2026-11-03T07:30:00.000Z',
    );
    expect(dakarDateTimeLocal('illisible')).toBe('');
  });

  it('calcule une durée en heures et minutes entières', () => {
    expect(durationParts('2026-10-29T07:00:00Z', '2026-10-29T15:05:59Z')).toEqual({
      hours: 8,
      minutes: 5,
    });
    expect(durationParts('2026-10-29T23:30:00Z', '2026-10-30T00:10:00Z')).toEqual({
      hours: 0,
      minutes: 40,
    });
  });

  it('ne donne aucune durée sans fin, illisible ou négative', () => {
    expect(durationParts('2026-10-29T07:00:00Z', null)).toBeNull();
    expect(durationParts('2026-10-29T07:00:00Z', 'pas une date')).toBeNull();
    expect(durationParts('2026-10-29T07:00:00Z', '2026-10-29T06:00:00Z')).toBeNull();
  });
});
