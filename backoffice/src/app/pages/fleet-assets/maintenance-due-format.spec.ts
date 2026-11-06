import { maintenanceDueLines } from './maintenance-due-format';

describe('Échéance d’une alerte « entretien dû »', () => {
  it('donne le kilométrage puis la date, au format français', () => {
    expect(maintenanceDueLines({ dueOdometerKm: 12500, dueDate: '2026-11-20' })).toEqual([
      { key: 'maintenanceDue.dueKm', params: { km: '12\u202f500' } },
      { key: 'maintenanceDue.dueDate', params: { date: '20/11/2026' } },
    ]);
  });

  it('donne le kilométrage seul', () => {
    expect(maintenanceDueLines({ dueOdometerKm: 1250000, dueDate: null })).toEqual([
      { key: 'maintenanceDue.dueKm', params: { km: '1\u202f250\u202f000' } },
    ]);
  });

  it('accepte une échéance à 0 km', () => {
    expect(maintenanceDueLines({ dueOdometerKm: 0 })).toEqual([
      { key: 'maintenanceDue.dueKm', params: { km: '0' } },
    ]);
  });

  it('donne la date seule, jour civil de Dakar reçu sans conversion de fuseau', () => {
    // Le 31 décembre reste le 31 décembre quel que soit le fuseau du poste.
    expect(maintenanceDueLines({ dueOdometerKm: null, dueDate: '2026-12-31' })).toEqual([
      { key: 'maintenanceDue.dueDate', params: { date: '31/12/2026' } },
    ]);
  });

  it('signale une échéance absente ou illisible, sans rien calculer', () => {
    const unknown = [{ key: 'maintenanceDue.dueUnknown', params: {} }];
    expect(maintenanceDueLines({})).toEqual(unknown);
    expect(maintenanceDueLines({ dueOdometerKm: null, dueDate: null })).toEqual(unknown);
    expect(maintenanceDueLines({ dueDate: '20/11/2026' })).toEqual(unknown);
  });
});
