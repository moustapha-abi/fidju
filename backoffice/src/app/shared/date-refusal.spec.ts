import { dateBeforeCreationRefusal } from './date-refusal';

describe('dateBeforeCreationRefusal', () => {
  it('propose la date de création, en heure de Dakar', () => {
    expect(dateBeforeCreationRefusal('2026-10-20T08:00:00Z')).toEqual({
      key: 'errors.odometerRecordedBeforeVehicleCreationFrom',
      params: { date: '20/10/2026 · 08:00' },
    });
  });

  it('laisse la borne inchangée quand la création tombe sur une minute exacte', () => {
    expect(dateBeforeCreationRefusal('2026-10-20T08:00:00.000Z').params?.['date']).toBe(
      '20/10/2026 · 08:00',
    );
  });

  it('arrondit à la minute supérieure quand la création a des secondes', () => {
    expect(dateBeforeCreationRefusal('2026-10-20T08:00:35Z').params?.['date']).toBe(
      '20/10/2026 · 08:01',
    );
  });

  it('arrondit à la minute supérieure pour des millisecondes seules', () => {
    expect(dateBeforeCreationRefusal('2026-10-20T08:00:00.001Z').params?.['date']).toBe(
      '20/10/2026 · 08:01',
    );
  });

  it('passe au jour suivant à 00:00 pour une création à 23:59:30 heure de Dakar', () => {
    expect(dateBeforeCreationRefusal('2026-10-20T23:59:30Z').params?.['date']).toBe(
      '21/10/2026 · 00:00',
    );
  });

  it('se limite à l’explication sans date de création lisible', () => {
    const expected = { key: 'errors.odometerRecordedBeforeVehicleCreation' };
    expect(dateBeforeCreationRefusal(undefined)).toEqual(expected);
    expect(dateBeforeCreationRefusal('')).toEqual(expected);
    expect(dateBeforeCreationRefusal('pas une date')).toEqual(expected);
  });
});
