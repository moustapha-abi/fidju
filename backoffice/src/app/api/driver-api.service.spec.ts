import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';

import {
  cashHandover,
  cashHandoverPayment,
  driver,
  plannedShift,
  shift,
  shiftSummary,
} from '../../testing/driver-fixtures';
import { DriverApi } from './driver-api.service';
import { CashHandoverPayment } from './driver.models';

describe('DriverApi', () => {
  let api: DriverApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(DriverApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lit une page de services sans paramètre (listShifts)', async () => {
    const result = firstValueFrom(api.listShifts());

    const request = http.expectOne((r) => r.url === '/api/v1/shifts');
    expect(request.request.method).toBe('GET');
    expect(request.request.params.keys()).toEqual([]);
    request.flush({ items: [shift()], nextCursor: null });

    const page = await result;
    expect(page.items).toHaveLength(1);
    expect(page.nextCursor).toBeNull();
  });

  it('envoie les filtres, le curseur et la taille de page du contrat', () => {
    api
      .listShifts({
        cursor: 'curseur-2',
        limit: 20,
        status: 'CLOSED',
        driverId: 'chauffeur-1',
        vehicleId: 'vehicule-1',
        from: '2026-10-01T00:00:00.000Z',
        to: '2026-10-31T00:00:00.000Z',
      })
      .subscribe();

    const request = http.expectOne((r) => r.url === '/api/v1/shifts');
    const params = request.request.params;
    expect(params.get('cursor')).toBe('curseur-2');
    expect(params.get('limit')).toBe('20');
    expect(params.get('status')).toBe('CLOSED');
    expect(params.get('driverId')).toBe('chauffeur-1');
    expect(params.get('vehicleId')).toBe('vehicule-1');
    expect(params.get('from')).toBe('2026-10-01T00:00:00.000Z');
    expect(params.get('to')).toBe('2026-10-31T00:00:00.000Z');
    request.flush({ items: [], nextCursor: null });
  });

  it('n’envoie pas les paramètres absents ou vides', () => {
    api.listShifts({ status: undefined, vehicleId: '', limit: 20 }).subscribe();

    const request = http.expectOne((r) => r.url === '/api/v1/shifts');
    expect(request.request.params.keys()).toEqual(['limit']);
    request.flush({ items: [], nextCursor: null });
  });

  it('lit les chauffeurs disponibles (listDrivers) avec le filtre et la taille de page', async () => {
    const result = firstValueFrom(api.listDrivers({ availability: 'AVAILABLE', limit: 100 }));

    const request = http.expectOne((r) => r.url === '/api/v1/drivers');
    expect(request.request.method).toBe('GET');
    expect(request.request.params.get('availability')).toBe('AVAILABLE');
    expect(request.request.params.get('limit')).toBe('100');
    expect(request.request.params.has('cursor')).toBe(false);
    request.flush({ items: [driver()], nextCursor: 'curseur-2' });

    const page = await result;
    expect(page.items).toEqual([driver()]);
    expect(page.nextCursor).toBe('curseur-2');
  });

  it('retire la note moyenne et le numéro de chaque chauffeur reçu (ADR 0033)', async () => {
    const result = firstValueFrom(api.listDrivers({ availability: 'AVAILABLE' }));

    http
      .expectOne((r) => r.url === '/api/v1/drivers')
      .flush({
        items: [{ ...driver(), averageRating: 4.8, phoneNumber: '+221770000009', extra: 'x' }],
        nextCursor: null,
      });

    const [item] = (await result).items;
    expect(item).toEqual(driver());
    expect('averageRating' in item).toBe(false);
    expect('phoneNumber' in item).toBe(false);
  });

  it('garde la note moyenne reçue, sans le numéro, pour le gestionnaire (listDriversWithRating)', async () => {
    const result = firstValueFrom(
      api.listDriversWithRating({ availability: 'ON_RIDE', cursor: 'c-2', limit: 20 }),
    );

    const request = http.expectOne((r) => r.url === '/api/v1/drivers');
    expect(request.request.method).toBe('GET');
    expect(request.request.params.get('availability')).toBe('ON_RIDE');
    expect(request.request.params.get('cursor')).toBe('c-2');
    expect(request.request.params.get('limit')).toBe('20');
    request.flush({
      items: [
        { ...driver(), averageRating: 4.8, phoneNumber: '+221770000009', extra: 'x' },
        { ...driver({ id: 'd-2' }), averageRating: null },
        driver({ id: 'd-3' }),
        { ...driver({ id: 'd-4' }), averageRating: 7 },
        { ...driver({ id: 'd-5' }), averageRating: '4,5' },
        { ...driver({ id: 'd-6' }), averageRating: 4.75 },
        { ...driver({ id: 'd-7' }), averageRating: 4.3 },
        { ...driver({ id: 'd-8' }), averageRating: 5 },
      ],
      nextCursor: 'c-3',
    });

    const page = await result;
    expect(page.nextCursor).toBe('c-3');
    expect(page.items[0]).toEqual({ ...driver(), averageRating: 4.8 });
    expect('phoneNumber' in page.items[0]).toBe(false);
    expect('extra' in page.items[0]).toBe(false);
    // Absente, nulle, hors intervalle, pas un nombre, pas un multiple de 0,1 : hors contrat.
    expect(page.items.slice(1).map((item) => item.averageRating)).toEqual([
      null,
      null,
      null,
      null,
      null,
      4.3,
      5,
    ]);
  });

  it('rend le curseur de la page suivante', async () => {
    const result = firstValueFrom(api.listShifts({ limit: 1 }));

    http
      .expectOne((r) => r.url === '/api/v1/shifts')
      .flush({ items: [shift()], nextCursor: 'curseur-suivant' });

    expect((await result).nextCursor).toBe('curseur-suivant');
  });

  it('lit tous les chauffeurs en suivant le curseur (listDrivers), note retirée', async () => {
    const result = firstValueFrom(api.listAllDrivers());

    const first = http.expectOne((r) => r.url === '/api/v1/drivers');
    expect(first.request.params.get('limit')).toBe('100');
    expect(first.request.params.has('cursor')).toBe(false);
    first.flush({ items: [{ ...driver(), averageRating: 4.6 }], nextCursor: 'curseur-2' });

    const second = http.expectOne((r) => r.url === '/api/v1/drivers');
    expect(second.request.params.get('cursor')).toBe('curseur-2');
    second.flush({ items: [driver({ id: 'chauffeur-2' })], nextCursor: null });

    const items = await result;
    expect(items.map((item) => item.id)).toEqual([driver().id, 'chauffeur-2']);
    expect('averageRating' in items[0]).toBe(false);
  });

  describe('créneaux planifiés (L1-DRV-04)', () => {
    const URL = '/api/v1/planned-shifts';

    it('lit une page du planning avec les filtres du contrat (listPlannedShifts)', async () => {
      const result = firstValueFrom(
        api.listPlannedShifts({
          cursor: 'curseur-2',
          limit: 20,
          driverId: 'chauffeur-1',
          vehicleId: 'vehicule-1',
          status: 'PLANNED',
          from: '2026-11-01T00:00:00.000Z',
          to: '2026-11-08T00:00:00.000Z',
        }),
      );

      const request = http.expectOne((r) => r.url === URL);
      expect(request.request.method).toBe('GET');
      const params = request.request.params;
      expect(params.keys().sort()).toEqual(
        ['cursor', 'driverId', 'from', 'limit', 'status', 'to', 'vehicleId'].sort(),
      );
      expect(params.get('cursor')).toBe('curseur-2');
      expect(params.get('limit')).toBe('20');
      expect(params.get('driverId')).toBe('chauffeur-1');
      expect(params.get('vehicleId')).toBe('vehicule-1');
      expect(params.get('status')).toBe('PLANNED');
      expect(params.get('from')).toBe('2026-11-01T00:00:00.000Z');
      expect(params.get('to')).toBe('2026-11-08T00:00:00.000Z');
      expect(request.request.headers.has('Idempotency-Key')).toBe(false);
      request.flush({ items: [plannedShift()], nextCursor: 'curseur-3' });

      const page = await result;
      expect(page.items).toEqual([plannedShift()]);
      expect(page.nextCursor).toBe('curseur-3');
    });

    it('n’envoie pas les filtres absents ou vides', () => {
      api.listPlannedShifts({ driverId: '', status: undefined }).subscribe();

      const request = http.expectOne((r) => r.url === URL);
      expect(request.request.params.keys()).toEqual([]);
      request.flush({ items: [], nextCursor: null });
    });

    it('lit un créneau par son identifiant (getPlannedShift)', async () => {
      const result = firstValueFrom(api.getPlannedShift('créneau/1'));

      const request = http.expectOne(`${URL}/cr%C3%A9neau%2F1`);
      expect(request.request.method).toBe('GET');
      request.flush(plannedShift());

      expect(await result).toEqual(plannedShift());
    });

    it('crée un créneau avec le corps et la clé d’idempotence (createPlannedShift)', async () => {
      const body = {
        driverId: 'chauffeur-1',
        vehicleId: 'vehicule-1',
        startsAt: '2026-11-03T07:00:00.000Z',
        endsAt: '2026-11-03T15:00:00.000Z',
        note: 'Relève à la gare routière (démo)',
      };
      const result = firstValueFrom(api.createPlannedShift(body, 'cle-1'));

      const request = http.expectOne(URL);
      expect(request.request.method).toBe('POST');
      expect(request.request.body).toEqual(body);
      expect(request.request.headers.get('Idempotency-Key')).toBe('cle-1');
      request.flush(plannedShift(), { status: 201, statusText: 'Created' });

      expect((await result).id).toBe(plannedShift().id);
    });

    it('n’envoie pas d’en-tête d’idempotence sans clé', () => {
      api
        .createPlannedShift({
          driverId: 'chauffeur-1',
          vehicleId: 'vehicule-1',
          startsAt: '2026-11-03T07:00:00.000Z',
          endsAt: '2026-11-03T15:00:00.000Z',
        })
        .subscribe();

      const request = http.expectOne(URL);
      expect(request.request.headers.has('Idempotency-Key')).toBe(false);
      request.flush(plannedShift());
    });

    it('modifie un créneau avec les seuls champs donnés et la clé d’idempotence (updatePlannedShift)', async () => {
      const result = firstValueFrom(
        api.updatePlannedShift(
          'creneau/1',
          { startsAt: '2026-11-03T08:00:00.000Z', note: null },
          'cle-3',
        ),
      );

      const request = http.expectOne(`${URL}/creneau%2F1`);
      expect(request.request.method).toBe('PATCH');
      expect(request.request.body).toEqual({ startsAt: '2026-11-03T08:00:00.000Z', note: null });
      expect(request.request.headers.get('Idempotency-Key')).toBe('cle-3');
      request.flush(plannedShift({ startsAt: '2026-11-03T08:00:00Z' }));

      expect((await result).startsAt).toBe('2026-11-03T08:00:00Z');
    });

    it('annule un créneau sans corps, avec la clé d’idempotence (cancelPlannedShift)', async () => {
      const result = firstValueFrom(api.cancelPlannedShift('creneau-1', 'cle-2'));

      const request = http.expectOne(`${URL}/creneau-1/cancel`);
      expect(request.request.method).toBe('POST');
      expect(request.request.body).toBeNull();
      expect(request.request.headers.get('Idempotency-Key')).toBe('cle-2');
      request.flush(plannedShift({ status: 'CANCELLED' }));

      expect((await result).status).toBe('CANCELLED');
    });
  });

  describe('remises de caisse', () => {
    const URL = '/api/v1/cash-handovers';

    it('lit une page sans paramètre (listCashHandovers)', async () => {
      const result = firstValueFrom(api.listCashHandovers());

      const request = http.expectOne((r) => r.url === URL);
      expect(request.request.method).toBe('GET');
      expect(request.request.params.keys()).toEqual([]);
      request.flush({ items: [cashHandover()], nextCursor: 'curseur-2' });

      const page = await result;
      expect(page.items).toHaveLength(1);
      expect(page.items[0].expectedAmountXof).toBe(1900);
      expect(page.nextCursor).toBe('curseur-2');
    });

    it('envoie le statut, le chauffeur, le curseur et la taille de page du contrat', () => {
      api
        .listCashHandovers({
          cursor: 'curseur-2',
          limit: 20,
          status: 'PENDING_VALIDATION',
          driverId: 'chauffeur-1',
        })
        .subscribe();

      const request = http.expectOne((r) => r.url === URL);
      const params = request.request.params;
      expect(params.get('cursor')).toBe('curseur-2');
      expect(params.get('limit')).toBe('20');
      expect(params.get('status')).toBe('PENDING_VALIDATION');
      expect(params.get('driverId')).toBe('chauffeur-1');
      request.flush({ items: [], nextCursor: null });
    });

    it('tolère une page sans curseur ni éléments', async () => {
      const result = firstValueFrom(api.listCashHandovers());
      http.expectOne((r) => r.url === URL).flush({});

      expect(await result).toEqual({ items: [], nextCursor: null });
    });

    it('lit le véhicule porté par la remise (contrat 3.4.0)', async () => {
      const result = firstValueFrom(api.listCashHandovers());
      http.expectOne((r) => r.url === URL).flush({ items: [cashHandover()], nextCursor: null });

      expect((await result).items[0].vehicle).toEqual({
        id: '0193f0c2-0000-7000-8000-000000000001',
        plateNumber: 'DEMO-ZG-01',
        fleetNumber: '01',
      });
    });

    it('lit une page des encaissements d’une remise (listCashHandoverPayments)', async () => {
      const result = firstValueFrom(api.listCashHandoverPayments('remise/1'));

      const request = http.expectOne((r) => r.url === `${URL}/remise%2F1/cash-payments`);
      expect(request.request.method).toBe('GET');
      expect(request.request.params.keys()).toEqual([]);
      const item = cashHandoverPayment({
        amountDueXof: 600,
        amountXof: 500,
        discrepancyXof: -100,
        discrepancyReason: 'Motif démo',
      });
      request.flush({
        items: [{ ...item, passengerPhone: '+221 77 000 00 00', note: 'hors contrat' }],
        nextCursor: 'curseur-2',
      });

      // Seuls les champs affichés sont gardés : ni `rideId`, ni champ hors contrat.
      expect(await result).toEqual({
        items: [
          {
            paymentId: item.paymentId,
            collectedAt: item.collectedAt,
            amountDueXof: 600,
            amountXof: 500,
            discrepancyXof: -100,
            discrepancyReason: 'Motif démo',
          },
        ],
        nextCursor: 'curseur-2',
      });
    });

    it('envoie le curseur et la taille de page des encaissements', () => {
      api.listCashHandoverPayments('remise-1', { cursor: 'curseur-2', limit: 20 }).subscribe();

      const request = http.expectOne((r) => r.url === `${URL}/remise-1/cash-payments`);
      expect(request.request.params.get('cursor')).toBe('curseur-2');
      expect(request.request.params.get('limit')).toBe('20');
      request.flush({ items: [], nextCursor: null });
    });

    it('tolère une page d’encaissements sans curseur, sans éléments ou sans motif', async () => {
      const empty = firstValueFrom(api.listCashHandoverPayments('remise-1'));
      http.expectOne((r) => r.url === `${URL}/remise-1/cash-payments`).flush({});
      expect(await empty).toEqual({ items: [], nextCursor: null });

      const withoutReason = firstValueFrom(api.listCashHandoverPayments('remise-1'));
      const item: Partial<CashHandoverPayment> = cashHandoverPayment();
      delete item.discrepancyReason;
      http
        .expectOne((r) => r.url === `${URL}/remise-1/cash-payments`)
        .flush({ items: [item], nextCursor: null });
      expect((await withoutReason).items[0].discrepancyReason).toBeNull();
    });

    it('lit une remise par son identifiant (getCashHandover)', async () => {
      const result = firstValueFrom(api.getCashHandover('remise/1'));

      const request = http.expectOne(`${URL}/remise%2F1`);
      expect(request.request.method).toBe('GET');
      request.flush(cashHandover({ status: 'VALIDATED' }));

      expect((await result).status).toBe('VALIDATED');
    });

    it('valide une remise avec le montant remis, le commentaire et la clé (validateCashHandover)', async () => {
      const result = firstValueFrom(
        api.validateCashHandover(
          'remise/1',
          { receivedAmountXof: 1800, comment: 'Manque de 100 FCFA' },
          'cle-3',
        ),
      );

      const request = http.expectOne(`${URL}/remise%2F1/validate`);
      expect(request.request.method).toBe('POST');
      expect(request.request.body).toEqual({
        receivedAmountXof: 1800,
        comment: 'Manque de 100 FCFA',
      });
      expect(request.request.headers.get('Idempotency-Key')).toBe('cle-3');
      request.flush(
        cashHandover({ status: 'VALIDATED', receivedAmountXof: 1800, discrepancyXof: -100 }),
      );

      const validated = await result;
      expect(validated.status).toBe('VALIDATED');
      expect(validated.discrepancyXof).toBe(-100);
    });

    it('valide sans commentaire ni clé quand elle n’est pas fournie', async () => {
      const result = firstValueFrom(api.validateCashHandover('remise-2', { receivedAmountXof: 0 }));

      const request = http.expectOne(`${URL}/remise-2/validate`);
      expect(request.request.body).toEqual({ receivedAmountXof: 0 });
      expect(request.request.headers.has('Idempotency-Key')).toBe(false);
      request.flush(cashHandover({ status: 'VALIDATED' }));

      expect((await result).status).toBe('VALIDATED');
    });

    it('lit le récapitulatif d’un service (getShiftSummary)', async () => {
      const result = firstValueFrom(api.getShiftSummary('service-1'));

      const request = http.expectOne('/api/v1/shifts/service-1/summary');
      expect(request.request.method).toBe('GET');
      request.flush(shiftSummary());

      expect((await result).shift.vehicle.plateNumber).toBe('DEMO-ZG-01');
    });
  });

  describe('paramètres du module chauffeurs', () => {
    const URL = '/api/v1/admin/driver/settings';
    // Valeurs d'exemple : aucune n'est décidée ni recommandée.
    const SAMPLE = { licenseExpiryNoticeDays: 11, plannedShiftToleranceMinutes: 22 };

    it('lit les paramètres (getDriverSettings)', async () => {
      const result = firstValueFrom(api.getDriverSettings());

      const request = http.expectOne(URL);
      expect(request.request.method).toBe('GET');
      request.flush(SAMPLE);

      expect(await result).toEqual(SAMPLE);
    });

    it('envoie les deux valeurs avec la clé d’idempotence (updateDriverSettings)', async () => {
      const result = firstValueFrom(api.updateDriverSettings(SAMPLE, 'cle-1'));

      const request = http.expectOne(URL);
      expect(request.request.method).toBe('PUT');
      expect(request.request.body).toEqual(SAMPLE);
      expect(request.request.headers.get('Idempotency-Key')).toBe('cle-1');
      request.flush(SAMPLE);

      expect(await result).toEqual({ settings: SAMPLE, replayed: false });
    });

    it('signale une réponse rejouée et n’envoie pas d’en-tête sans clé', async () => {
      const result = firstValueFrom(api.updateDriverSettings(SAMPLE));

      const request = http.expectOne(URL);
      expect(request.request.headers.has('Idempotency-Key')).toBe(false);
      request.flush(SAMPLE, { headers: { 'Idempotent-Replayed': 'true' } });

      expect((await result).replayed).toBe(true);
    });
  });
});
