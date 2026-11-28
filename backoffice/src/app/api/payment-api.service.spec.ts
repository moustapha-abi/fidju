import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';

import { problem } from '../../testing/fleet-fixtures';
import { payment, unpaidRide } from '../../testing/payment-fixtures';
import { PaymentApi } from './payment-api.service';
import { toApiError } from './problem';

const UNPAID_URL = '/api/v1/payments/unpaid-rides';

describe('PaymentApi', () => {
  let api: PaymentApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(PaymentApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lit une page de courses non payées sans paramètre (listUnpaidRides)', async () => {
    const result = firstValueFrom(api.listUnpaidRides());

    const request = http.expectOne((r) => r.url === UNPAID_URL);
    expect(request.request.method).toBe('GET');
    expect(request.request.params.keys()).toEqual([]);
    request.flush({ items: [unpaidRide()], nextCursor: null });

    const page = await result;
    expect(page.items).toHaveLength(1);
    expect(page.items[0].ride.status).toBe('TERMINEE');
    expect(page.nextCursor).toBeNull();
  });

  it('envoie le curseur, la taille de page et les filtres du contrat', () => {
    api
      .listUnpaidRides({ cursor: 'curseur-2', limit: 20, overdue: true, paymentMethod: 'WAVE' })
      .subscribe();

    const params = http.expectOne((r) => r.url === UNPAID_URL).request.params;
    expect(params.get('cursor')).toBe('curseur-2');
    expect(params.get('limit')).toBe('20');
    expect(params.get('overdue')).toBe('true');
    expect(params.get('paymentMethod')).toBe('WAVE');
  });

  it('envoie overdue=false, valeur à part entière du filtre', () => {
    api.listUnpaidRides({ overdue: false }).subscribe();

    const params = http.expectOne((r) => r.url === UNPAID_URL).request.params;
    expect(params.get('overdue')).toBe('false');
    expect(params.keys()).toEqual(['overdue']);
  });

  it('rend le refus du serveur (403) en erreur lisible', async () => {
    const result = firstValueFrom(api.listUnpaidRides());
    http
      .expectOne((r) => r.url === UNPAID_URL)
      .flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });

    const failure = await result.catch((error: unknown) => toApiError(error));
    expect(failure).toMatchObject({ status: 403 });
  });

  describe('listRidePayments', () => {
    const RIDE_ID = '0193f0c2-0000-7000-8000-0000000000d1';
    const PAYMENTS_URL = `/api/v1/rides/${RIDE_ID}/payments`;

    it('lit les paiements de la course, sans paramètre par défaut', async () => {
      const result = firstValueFrom(api.listRidePayments(RIDE_ID));

      const request = http.expectOne((r) => r.url === PAYMENTS_URL);
      expect(request.request.method).toBe('GET');
      expect(request.request.params.keys()).toEqual([]);
      request.flush({
        items: [payment({ method: 'CASH', status: 'SUCCEEDED', discrepancyReason: 'Monnaie' })],
        nextCursor: 'suite',
      });

      const page = await result;
      expect(page.items).toHaveLength(1);
      expect(page.items[0]).toMatchObject({ method: 'CASH', discrepancyReason: 'Monnaie' });
      expect(page.nextCursor).toBe('suite');
    });

    it('envoie le curseur et la taille de page du contrat', () => {
      api.listRidePayments(RIDE_ID, { cursor: 'curseur-2', limit: 50 }).subscribe();

      const params = http.expectOne((r) => r.url === PAYMENTS_URL).request.params;
      expect(params.get('cursor')).toBe('curseur-2');
      expect(params.get('limit')).toBe('50');
    });

    it("encode l'identifiant de course dans le chemin", () => {
      api.listRidePayments('a/b').subscribe();

      http.expectOne('/api/v1/rides/a%2Fb/payments').flush({ items: [], nextCursor: null });
    });

    it.each([401, 403, 404])('rend le refus %i du serveur en erreur lisible', async (status) => {
      const result = firstValueFrom(api.listRidePayments(RIDE_ID));
      http
        .expectOne((r) => r.url === PAYMENTS_URL)
        .flush(problem(status, 'ERREUR'), { status, statusText: 'Erreur' });

      const failure = await result.catch((error: unknown) => toApiError(error));
      expect(failure).toMatchObject({ status });
    });
  });

  describe('paramètres de paiement', () => {
    const SETTINGS_URL = '/api/v1/admin/payment/settings';
    /** Valeurs d'exemple des tests : aucune n'est une valeur recommandée. */
    const SAMPLE = { mobilePaymentTimeoutSeconds: 321, unpaidRideListingDays: 90 };

    it('lit les paramètres en vigueur (getPaymentSettings, 200)', async () => {
      const result = firstValueFrom(api.getPaymentSettings());

      const request = http.expectOne(SETTINGS_URL);
      expect(request.request.method).toBe('GET');
      request.flush(SAMPLE);

      expect(await result).toEqual(SAMPLE);
    });

    it('rend un délai à null tel quel quand il n’a jamais été saisi', async () => {
      const result = firstValueFrom(api.getPaymentSettings());

      http
        .expectOne(SETTINGS_URL)
        .flush({ mobilePaymentTimeoutSeconds: null, unpaidRideListingDays: 90 });

      expect((await result).mobilePaymentTimeoutSeconds).toBeNull();
    });

    it('enregistre en PUT avec la clé d’idempotence (updatePaymentSettings)', async () => {
      const body = { mobilePaymentTimeoutSeconds: 321, unpaidRideListingDays: 120 };
      const result = firstValueFrom(api.updatePaymentSettings(body, 'cle-1'));

      const request = http.expectOne(SETTINGS_URL);
      expect(request.request.method).toBe('PUT');
      expect(request.request.body).toEqual(body);
      expect(request.request.headers.get('Idempotency-Key')).toBe('cle-1');
      request.flush({ ...SAMPLE, unpaidRideListingDays: 120 });

      expect(await result).toEqual({
        settings: { ...SAMPLE, unpaidRideListingDays: 120 },
        replayed: false,
      });
    });

    it('n’envoie pas d’en-tête Idempotency-Key sans clé (facultatif dans le contrat)', () => {
      api.updatePaymentSettings({ mobilePaymentTimeoutSeconds: 321 }).subscribe();

      const request = http.expectOne(SETTINGS_URL);
      expect(request.request.headers.has('Idempotency-Key')).toBe(false);
      request.flush(SAMPLE);
    });

    it('signale une réponse rejouée (en-tête Idempotent-Replayed: true)', async () => {
      const result = firstValueFrom(
        api.updatePaymentSettings({ mobilePaymentTimeoutSeconds: 321 }, 'cle-1'),
      );

      http.expectOne(SETTINGS_URL).flush(SAMPLE, { headers: { 'Idempotent-Replayed': 'true' } });

      expect((await result).replayed).toBe(true);
    });

    it.each([400, 401, 403])('rend le refus %i du serveur en erreur lisible', async (status) => {
      const result = firstValueFrom(
        api.updatePaymentSettings({ mobilePaymentTimeoutSeconds: 321 }, 'cle-1'),
      );
      http
        .expectOne(SETTINGS_URL)
        .flush(problem(status, 'ERREUR'), { status, statusText: 'Erreur' });

      const failure = await result.catch((error: unknown) => toApiError(error));
      expect(failure).toMatchObject({ status });
    });
  });
});
