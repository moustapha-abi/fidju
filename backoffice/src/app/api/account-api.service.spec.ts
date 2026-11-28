import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';

import { user } from '../../testing/account-fixtures';
import { AccountApi } from './account-api.service';

const URL = '/api/v1/admin/users';

describe('AccountApi', () => {
  let api: AccountApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(AccountApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lit une page de comptes sans paramètre (listUsers)', async () => {
    const result = firstValueFrom(api.listUsers());

    const request = http.expectOne((r) => r.url === URL);
    expect(request.request.method).toBe('GET');
    expect(request.request.params.keys()).toEqual([]);
    request.flush({ items: [user()], nextCursor: 'curseur-2' });

    const page = await result;
    expect(page.items).toEqual([user()]);
    expect(page.nextCursor).toBe('curseur-2');
  });

  it('envoie le curseur, la taille de page, le rôle et l’état du contrat', () => {
    api.listUsers({ cursor: 'curseur-2', limit: 20, role: 'OPERATOR', enabled: false }).subscribe();

    const params = http.expectOne((r) => r.url === URL).request.params;
    expect(params.get('cursor')).toBe('curseur-2');
    expect(params.get('limit')).toBe('20');
    expect(params.get('role')).toBe('OPERATOR');
    expect(params.get('enabled')).toBe('false');
  });

  it('n’envoie pas les filtres absents', () => {
    api.listUsers({ role: undefined, enabled: undefined, limit: 20 }).subscribe();

    const request = http.expectOne((r) => r.url === URL);
    expect(request.request.params.keys()).toEqual(['limit']);
    request.flush({ items: [], nextCursor: null });
  });

  it('lit un compte par son identifiant, encodé dans le chemin (getUser)', async () => {
    const result = firstValueFrom(api.getUser('compte/1'));

    const request = http.expectOne(`${URL}/compte%2F1`);
    expect(request.request.method).toBe('GET');
    request.flush(user());

    expect(await result).toEqual(user());
  });

  it('crée un compte avec le corps et l’Idempotency-Key fournis (createUser)', async () => {
    const body = {
      phoneNumber: '+221770000013',
      firstName: 'Awa',
      lastName: 'Démo',
      roles: ['OPERATOR' as const],
    };
    const result = firstValueFrom(api.createUser(body, 'cle-1'));

    const request = http.expectOne(URL);
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual(body);
    expect(request.request.headers.get('Idempotency-Key')).toBe('cle-1');
    request.flush(user(), { status: 201, statusText: 'Created' });

    expect(await result).toEqual(user());
  });

  it('n’envoie pas d’Idempotency-Key vide', () => {
    api
      .createUser({
        phoneNumber: '+221770000013',
        firstName: 'A',
        lastName: 'B',
        roles: ['SUPPORT'],
      })
      .subscribe();

    const request = http.expectOne(URL);
    expect(request.request.headers.has('Idempotency-Key')).toBe(false);
    request.flush(user(), { status: 201, statusText: 'Created' });
  });

  describe('désactivation et réactivation', () => {
    it('désactive un compte, sans corps, avec l’Idempotency-Key fournie (deactivateUser)', async () => {
      const result = firstValueFrom(api.deactivateUser('compte/1', 'cle-2'));

      const request = http.expectOne(`${URL}/compte%2F1/deactivate`);
      expect(request.request.method).toBe('POST');
      expect(request.request.body).toBeNull();
      expect(request.request.headers.get('Idempotency-Key')).toBe('cle-2');
      request.flush(user({ enabled: false }));

      expect((await result).enabled).toBe(false);
    });

    it('réactive un compte, sans corps, avec l’Idempotency-Key fournie (activateUser)', async () => {
      const result = firstValueFrom(api.activateUser('compte/1', 'cle-3'));

      const request = http.expectOne(`${URL}/compte%2F1/activate`);
      expect(request.request.method).toBe('POST');
      expect(request.request.body).toBeNull();
      expect(request.request.headers.get('Idempotency-Key')).toBe('cle-3');
      request.flush(user({ enabled: true }));

      expect((await result).enabled).toBe(true);
    });

    it('n’envoie pas d’Idempotency-Key sans clé fournie', () => {
      api.deactivateUser('u1').subscribe();
      api.activateUser('u1').subscribe();

      const deactivate = http.expectOne(`${URL}/u1/deactivate`);
      const activate = http.expectOne(`${URL}/u1/activate`);
      expect(deactivate.request.headers.has('Idempotency-Key')).toBe(false);
      expect(activate.request.headers.has('Idempotency-Key')).toBe(false);
      deactivate.flush(user({ enabled: false }));
      activate.flush(user());
    });

    it('transmet le refus 409 RIDE_IN_PROGRESS à l’appelant', async () => {
      const result = firstValueFrom(api.deactivateUser('u1', 'cle-4')).catch((error) => error);

      http
        .expectOne(`${URL}/u1/deactivate`)
        .flush(
          { type: 'about:blank', title: 'Conflict', status: 409, code: 'RIDE_IN_PROGRESS' },
          { status: 409, statusText: 'Conflict' },
        );

      const error = await result;
      expect(error.status).toBe(409);
      expect(error.error.code).toBe('RIDE_IN_PROGRESS');
    });
  });

  describe('modification (updateUser)', () => {
    it('envoie un PATCH avec les seuls champs donnés et l’Idempotency-Key fournie', async () => {
      const body = { firstName: 'Alioune', email: null };
      const result = firstValueFrom(api.updateUser('compte/1', body, 'cle-5'));

      const request = http.expectOne(`${URL}/compte%2F1`);
      expect(request.request.method).toBe('PATCH');
      expect(request.request.body).toEqual({ firstName: 'Alioune', email: null });
      expect(request.request.headers.get('Idempotency-Key')).toBe('cle-5');
      request.flush(user({ firstName: 'Alioune' }));

      expect((await result).firstName).toBe('Alioune');
    });

    it('n’envoie pas d’Idempotency-Key sans clé fournie', () => {
      api.updateUser('u1', { lastName: 'Démo' }).subscribe();

      const request = http.expectOne(`${URL}/u1`);
      expect(request.request.method).toBe('PATCH');
      expect(request.request.headers.has('Idempotency-Key')).toBe(false);
      request.flush(user());
    });

    it('transmet le refus 409 EMPLOYEE_NUMBER_ALREADY_EXISTS à l’appelant', async () => {
      const result = firstValueFrom(
        api.updateUser('u1', { driverProfile: { employeeNumber: 'X', licenseNumber: 'Y' } }, 'k'),
      ).catch((error) => error);

      http.expectOne(`${URL}/u1`).flush(
        {
          type: 'about:blank',
          title: 'Conflict',
          status: 409,
          code: 'EMPLOYEE_NUMBER_ALREADY_EXISTS',
        },
        { status: 409, statusText: 'Conflict' },
      );

      const error = await result;
      expect(error.status).toBe(409);
      expect(error.error.code).toBe('EMPLOYEE_NUMBER_ALREADY_EXISTS');
    });
  });
});
