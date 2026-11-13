import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';

import { problem } from '../../testing/fleet-fixtures';
import { unpaidRide } from '../../testing/payment-fixtures';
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
});
