import { dateBeforeCreationRefusal } from './date-refusal';

describe('dateBeforeCreationRefusal', () => {
  it('propose la date de création, en heure de Dakar', () => {
    expect(dateBeforeCreationRefusal('2026-10-20T08:00:00Z')).toEqual({
      key: 'errors.odometerRecordedBeforeVehicleCreationFrom',
      params: { date: '20/10/2026 · 08:00' },
    });
  });

  it('se limite à l’explication sans date de création lisible', () => {
    const expected = { key: 'errors.odometerRecordedBeforeVehicleCreation' };
    expect(dateBeforeCreationRefusal(undefined)).toEqual(expected);
    expect(dateBeforeCreationRefusal('')).toEqual(expected);
    expect(dateBeforeCreationRefusal('pas une date')).toEqual(expected);
  });
});
