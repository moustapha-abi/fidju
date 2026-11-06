import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';

import {
  maintenancePlan,
  maintenanceRecord,
  odometerReading,
  tablet,
  vehicle,
} from '../../testing/fleet-fixtures';
import { FleetApi } from './fleet-api.service';

describe('FleetApi', () => {
  let api: FleetApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(FleetApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lit une page de véhicules avec curseur, limite et statut', () => {
    api.listVehicles({ cursor: 'c1', limit: 50, status: 'MAINTENANCE' }).subscribe();

    const request = http.expectOne((r) => r.url === '/api/v1/vehicles');
    expect(request.request.method).toBe('GET');
    expect(request.request.params.get('cursor')).toBe('c1');
    expect(request.request.params.get('limit')).toBe('50');
    expect(request.request.params.get('status')).toBe('MAINTENANCE');
    request.flush({ items: [], nextCursor: null });
  });

  it('suit nextCursor jusqu’à la dernière page de véhicules', async () => {
    const all = firstValueFrom(api.listAllVehicles());

    const first = http.expectOne((r) => r.url === '/api/v1/vehicles' && !r.params.has('cursor'));
    expect(first.request.params.get('limit')).toBe('100');
    first.flush({ items: [vehicle({ id: 'a' })], nextCursor: 'page-2' });
    const second = http.expectOne(
      (r) => r.url === '/api/v1/vehicles' && r.params.get('cursor') === 'page-2',
    );
    second.flush({ items: [vehicle({ id: 'b' })], nextCursor: null });

    expect((await all).map((item) => item.id)).toEqual(['a', 'b']);
  });

  it('lit les tablettes, avec le filtre « associées » si demandé', async () => {
    const all = firstValueFrom(api.listAllTablets(false));

    const request = http.expectOne((r) => r.url === '/api/v1/tablets');
    expect(request.request.params.get('associated')).toBe('false');
    request.flush({ items: [tablet()], nextCursor: null });

    expect(await all).toHaveLength(1);
  });

  it('crée un véhicule avec la clé d’idempotence', () => {
    const body = { plateNumber: 'DEMO-ZG-04', model: 'Tricycle', seatCapacity: 3, odometerKm: 0 };
    api.createVehicle(body, 'cle-1').subscribe();

    const request = http.expectOne('/api/v1/vehicles');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual(body);
    expect(request.request.headers.get('Idempotency-Key')).toBe('cle-1');
    request.flush(vehicle(), { status: 201, statusText: 'Created' });
  });

  it('modifie un véhicule par PATCH, champs présents seulement', () => {
    api.updateVehicle('v/1', { status: 'MAINTENANCE' }, 'cle-2').subscribe();

    const request = http.expectOne('/api/v1/vehicles/v%2F1');
    expect(request.request.method).toBe('PATCH');
    expect(request.request.body).toEqual({ status: 'MAINTENANCE' });
    expect(request.request.headers.get('Idempotency-Key')).toBe('cle-2');
    request.flush(vehicle({ status: 'MAINTENANCE' }));
  });

  it('enregistre et modifie une tablette', () => {
    api
      .createTablet({ imei: '000000000000044', model: 'Tab', simNumber: '1' }, 'cle-3')
      .subscribe();
    const create = http.expectOne('/api/v1/tablets');
    expect(create.request.method).toBe('POST');
    expect(create.request.headers.get('Idempotency-Key')).toBe('cle-3');
    create.flush(tablet(), { status: 201, statusText: 'Created' });

    api.updateTablet('t1', { simNumber: '2' }).subscribe();
    const update = http.expectOne('/api/v1/tablets/t1');
    expect(update.request.method).toBe('PATCH');
    expect(update.request.body).toEqual({ simNumber: '2' });
    expect(update.request.headers.has('Idempotency-Key')).toBe(false);
    update.flush(tablet());
  });

  it('associe une tablette par PUT et la dissocie par DELETE', () => {
    api.assignTablet('t1', 'v1', 'cle-4').subscribe();
    const assign = http.expectOne('/api/v1/tablets/t1/vehicle');
    expect(assign.request.method).toBe('PUT');
    expect(assign.request.body).toEqual({ vehicleId: 'v1' });
    expect(assign.request.headers.get('Idempotency-Key')).toBe('cle-4');
    assign.flush(tablet({ vehicleId: 'v1' }));

    api.unassignTablet('t1', 'cle-5').subscribe();
    const unassign = http.expectOne('/api/v1/tablets/t1/vehicle');
    expect(unassign.request.method).toBe('DELETE');
    expect(unassign.request.headers.get('Idempotency-Key')).toBe('cle-5');
    unassign.flush(tablet());
  });

  it('révoque une tablette sans corps, avec la clé d’idempotence, et rend la fiche révoquée', async () => {
    const revoked = firstValueFrom(api.revokeTablet('t 1', 'cle-6'));

    const request = http.expectOne('/api/v1/tablets/t%201/revoke');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toBeNull();
    expect(request.request.headers.get('Idempotency-Key')).toBe('cle-6');
    request.flush(tablet({ id: 't 1', revokedAt: '2026-11-05T14:30:00Z' }));

    expect((await revoked).revokedAt).toBe('2026-11-05T14:30:00Z');
  });

  it('consulte un véhicule et une tablette', () => {
    api.getVehicle('v1').subscribe();
    http.expectOne({ method: 'GET', url: '/api/v1/vehicles/v1' }).flush(vehicle());
    api.getTablet('t1').subscribe();
    http.expectOne({ method: 'GET', url: '/api/v1/tablets/t1' }).flush(tablet());
  });

  it('lit une page de plans d’entretien avec curseur, limite et véhicule', () => {
    api.listMaintenancePlans({ cursor: 'c2', limit: 20, vehicleId: 'v1' }).subscribe();

    const request = http.expectOne((r) => r.url === '/api/v1/maintenance-plans');
    expect(request.request.method).toBe('GET');
    expect(request.request.params.get('cursor')).toBe('c2');
    expect(request.request.params.get('limit')).toBe('20');
    expect(request.request.params.get('vehicleId')).toBe('v1');
    expect(request.request.params.has('active')).toBe(false);
    request.flush({ items: [], nextCursor: null });
  });

  it('planifie un entretien par POST et le modifie par PATCH', () => {
    const body = { vehicleId: 'v1', label: 'Entretien', dueDate: '2026-12-01' };
    api.createMaintenancePlan(body, 'cle-6').subscribe();
    const create = http.expectOne('/api/v1/maintenance-plans');
    expect(create.request.method).toBe('POST');
    expect(create.request.body).toEqual(body);
    expect(create.request.headers.get('Idempotency-Key')).toBe('cle-6');
    create.flush(maintenancePlan(), { status: 201, statusText: 'Created' });

    api.updateMaintenancePlan('p1', { noticeKm: null, active: false }, 'cle-7').subscribe();
    const update = http.expectOne('/api/v1/maintenance-plans/p1');
    expect(update.request.method).toBe('PATCH');
    expect(update.request.body).toEqual({ noticeKm: null, active: false });
    expect(update.request.headers.get('Idempotency-Key')).toBe('cle-7');
    update.flush(maintenancePlan({ active: false, dueStatus: 'INACTIVE' }));
  });

  it('lit tous les plans actifs d’un véhicule en suivant nextCursor', async () => {
    const all = firstValueFrom(api.listAllMaintenancePlans({ vehicleId: 'v1', active: true }));

    const first = http.expectOne(
      (r) => r.url === '/api/v1/maintenance-plans' && !r.params.has('cursor'),
    );
    expect(first.request.params.get('limit')).toBe('100');
    expect(first.request.params.get('vehicleId')).toBe('v1');
    expect(first.request.params.get('active')).toBe('true');
    first.flush({ items: [maintenancePlan({ id: 'p1' })], nextCursor: 'page-2' });
    const second = http.expectOne(
      (r) => r.url === '/api/v1/maintenance-plans' && r.params.get('cursor') === 'page-2',
    );
    expect(second.request.params.get('vehicleId')).toBe('v1');
    second.flush({ items: [maintenancePlan({ id: 'p2' })], nextCursor: null });

    expect((await all).map((item) => item.id)).toEqual(['p1', 'p2']);
  });

  it('lit une page d’entretiens réalisés avec curseur, limite, véhicule et plan', () => {
    api
      .listMaintenanceRecords({ cursor: 'c3', limit: 20, vehicleId: 'v1', maintenancePlanId: 'p1' })
      .subscribe();

    const request = http.expectOne((r) => r.url === '/api/v1/maintenance-records');
    expect(request.request.method).toBe('GET');
    expect(request.request.params.get('cursor')).toBe('c3');
    expect(request.request.params.get('limit')).toBe('20');
    expect(request.request.params.get('vehicleId')).toBe('v1');
    expect(request.request.params.get('maintenancePlanId')).toBe('p1');
    request.flush({ items: [maintenanceRecord()], nextCursor: null });
  });

  it('enregistre un entretien réalisé par POST avec la clé d’idempotence', () => {
    const body = {
      vehicleId: 'v1',
      maintenancePlanId: 'p1',
      performedAt: '2026-10-30T09:45:00.000Z',
      odometerKm: 12500,
      description: 'Vidange (démo)',
    };
    api.recordMaintenance(body, 'cle-8').subscribe();

    const request = http.expectOne('/api/v1/maintenance-records');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual(body);
    expect(request.request.headers.get('Idempotency-Key')).toBe('cle-8');
    request.flush(maintenanceRecord(), { status: 201, statusText: 'Created' });
  });

  it('lit une page de relevés de kilométrage d’un véhicule avec curseur, limite et période', () => {
    api
      .listOdometerReadings('v 1', {
        cursor: 'c4',
        limit: 20,
        from: '2026-11-01T00:00:00Z',
        to: '2026-11-06T00:00:00Z',
      })
      .subscribe();

    const request = http.expectOne((r) => r.url === '/api/v1/vehicles/v%201/odometer-readings');
    expect(request.request.method).toBe('GET');
    expect(request.request.params.get('cursor')).toBe('c4');
    expect(request.request.params.get('limit')).toBe('20');
    expect(request.request.params.get('from')).toBe('2026-11-01T00:00:00Z');
    expect(request.request.params.get('to')).toBe('2026-11-06T00:00:00Z');
    request.flush({ items: [odometerReading()], nextCursor: null });
  });

  it('n’envoie aucun paramètre absent à la lecture des relevés', () => {
    api.listOdometerReadings('v1').subscribe();

    const request = http.expectOne('/api/v1/vehicles/v1/odometer-readings');
    expect(request.request.params.keys()).toEqual([]);
    request.flush({ items: [], nextCursor: null });
  });

  it('saisit un relevé manuel par POST avec la clé d’idempotence', () => {
    const body = { odometerKm: 12500, note: 'Contrôle (démo)' };
    api.recordOdometerReading('v1', body, 'cle-9').subscribe();

    const request = http.expectOne('/api/v1/vehicles/v1/odometer-readings');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual(body);
    expect(request.request.headers.get('Idempotency-Key')).toBe('cle-9');
    request.flush(odometerReading({ source: 'MANUAL', odometerKm: 12500 }), {
      status: 201,
      statusText: 'Created',
    });
  });

  it('corrige un relevé par POST sur sa route de correction, avec la clé d’idempotence', async () => {
    const body = { odometerKm: 12460, reason: 'Chiffre en trop (démo)' };
    const result = firstValueFrom(api.correctOdometerReading('v1', 'o1', body, 'cle-10'));

    const request = http.expectOne('/api/v1/vehicles/v1/odometer-readings/o1/correction');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual(body);
    expect(request.request.headers.get('Idempotency-Key')).toBe('cle-10');
    const response = {
      invalidatedReading: odometerReading({ id: 'o1', odometerKm: 124600, status: 'INVALIDATED' }),
      replacementReading: odometerReading({
        id: 'o2',
        odometerKm: 12460,
        source: 'CORRECTION',
        correctsReadingId: 'o1',
      }),
      vehicleOdometerKm: 12460,
    };
    request.flush(response, { status: 201, statusText: 'Created' });

    expect(await result).toEqual(response);
  });

  it('n’envoie pas d’en-tête d’idempotence sans clé', () => {
    api.correctOdometerReading('v1', 'o1', { odometerKm: 1, reason: 'x' }).subscribe();

    const request = http.expectOne('/api/v1/vehicles/v1/odometer-readings/o1/correction');
    expect(request.request.headers.has('Idempotency-Key')).toBe(false);
    request.flush({});
  });
});
