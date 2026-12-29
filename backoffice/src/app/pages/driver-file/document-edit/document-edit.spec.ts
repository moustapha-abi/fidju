import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { driverDocument } from '../../../../testing/driver-document-fixtures';
import { problem } from '../../../../testing/fleet-fixtures';
import { provideI18n } from '../../../i18n/i18n';
import { DocumentEdit } from './document-edit';

const URL = '/api/v1/drivers/d-1/documents/doc-permis';

describe('Modification d’une pièce', () => {
  let fixture: ComponentFixture<DocumentEdit>;
  let http: HttpTestingController;

  const root = () => fixture.nativeElement as HTMLElement;
  const text = () => (root().textContent ?? '').replace(/\s+/g, ' ').trim();
  const find = <T extends Element = HTMLElement>(selector: string) =>
    root().querySelector<T>(selector);
  const save = () => find<HTMLButtonElement>('button[type="submit"]')!;

  async function open(): Promise<void> {
    fixture = TestBed.createComponent(DocumentEdit);
    fixture.componentRef.setInput('driverId', 'd-1');
    fixture.componentRef.setInput('documentId', 'doc-permis');
    await fixture.whenStable();
    http.expectOne(URL).flush(driverDocument());
    await fixture.whenStable();
  }

  async function type(selector: string, value: string): Promise<void> {
    const input = find<HTMLInputElement>(selector)!;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    await fixture.whenStable();
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [DocumentEdit],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideI18n()],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('relit la pièce et n’envoie que les champs changés', async () => {
    await open();
    expect(find<HTMLInputElement>('#edit-expires')!.value).toBe('09/01/2032');
    expect(save().disabled).toBe(true);
    const saved = vi.fn();
    fixture.componentInstance.saved.subscribe(saved);

    await type('#edit-number', '');
    save().click();
    const request = http.expectOne(URL);
    expect(request.request.method).toBe('PATCH');
    expect(request.request.body).toEqual({ documentNumber: null });
    request.flush(driverDocument({ documentNumber: null }));
    expect(saved).toHaveBeenCalled();
  });

  it('refuse d’effacer l’expiration du permis', async () => {
    await open();
    await type('#edit-expires', '');
    save().click();
    await fixture.whenStable();
    expect(text()).toContain('La date d’expiration est obligatoire pour le permis.');
    http.expectNone(URL);
  });

  it('sans réponse, propose de réessayer avec la même clé', async () => {
    await open();
    await type('#edit-number', 'DEMO-PERMIS-0170');
    save().click();
    const first = http.expectOne(URL);
    first.error(new ProgressEvent('error'));
    await fixture.whenStable();
    expect(text()).toContain('Modification non confirmée');

    save().click();
    const second = http.expectOne(URL);
    expect(second.request.headers.get('Idempotency-Key')).toBe(
      first.request.headers.get('Idempotency-Key'),
    );
    second.flush(driverDocument());
  });

  // Premier envoi appliqué, réponse perdue : la référence du formulaire est périmée.
  it.each([
    [0, 'UNKNOWN'],
    [500, 'INTERNAL_ERROR'],
    [409, 'IDEMPOTENCY_REQUEST_IN_PROGRESS'],
  ])(
    'après un résultat inconnu (%i), verrouille la saisie sur la demande envoyée',
    async (status, code) => {
      await open();
      const refresh = vi.fn();
      fixture.componentInstance.refresh.subscribe(refresh);
      await type('#edit-number', 'DEMO-PERMIS-0170');
      save().click();
      const first = http.expectOne(URL);
      if (status === 0) {
        first.error(new ProgressEvent('error'));
      } else {
        first.flush(problem(status, code), { status, statusText: code });
      }
      await fixture.whenStable();

      for (const id of ['#edit-number', '#edit-issued', '#edit-expires']) {
        expect(find<HTMLInputElement>(id)!.readOnly).toBe(true);
      }
      expect(text()).toContain('Pour changer la saisie, actualisez d’abord le dossier.');
      expect(text()).not.toContain('Annuler');

      // Seul envoi possible : le même corps et la même clé, même après un `429`.
      save().click();
      const second = http.expectOne(URL);
      expect(second.request.body).toEqual(first.request.body);
      expect(second.request.headers.get('Idempotency-Key')).toBe(
        first.request.headers.get('Idempotency-Key'),
      );
      second.flush(problem(429, 'RATE_LIMITED'), { status: 429, statusText: 'limite' });
      await fixture.whenStable();
      expect(find<HTMLInputElement>('#edit-number')!.readOnly).toBe(true);

      find<HTMLButtonElement>('[data-testid="edit-refresh"]')!.click();
      expect(refresh).toHaveBeenCalledOnce();
    },
  );

  async function connection(online: boolean): Promise<void> {
    fixture.componentRef.setInput('online', online);
    await fixture.whenStable();
  }

  async function send(): Promise<void> {
    await type('#edit-number', 'DEMO-PERMIS-0170');
    save().click();
  }

  async function refuse(status: number, code: string): Promise<string | null> {
    const request = http.expectOne(URL);
    request.flush(problem(status, code), { status, statusText: code });
    await fixture.whenStable();
    return request.request.headers.get('Idempotency-Key');
  }

  it('n’envoie qu’une demande sur un double clic, et ne se ferme pas pendant l’envoi', async () => {
    await open();
    const busy = vi.fn();
    fixture.componentInstance.busy.subscribe(busy);
    await send();
    save().click();
    const request = http.expectOne(URL);
    expect(busy).toHaveBeenLastCalledWith(true);
    request.flush(driverDocument());
    expect(busy).toHaveBeenLastCalledWith(false);
  });

  it('sans réseau, n’envoie rien et garde la saisie', async () => {
    await open();
    await type('#edit-number', 'DEMO-PERMIS-0170');
    await connection(false);
    expect(save().disabled).toBe(true);
    expect(text()).toContain('La modification n’est pas possible.');
    find('form')!.dispatchEvent(new Event('submit'));
    http.expectNone(URL);
    expect(find<HTMLInputElement>('#edit-number')!.value).toBe('DEMO-PERMIS-0170');
  });

  it('envoi non confirmé puis réseau coupé : dit que le renvoi n’est pas possible', async () => {
    await open();
    await send();
    http.expectOne(URL).error(new ProgressEvent('error'));
    await connection(false);
    expect(text()).toContain(
      'Le renvoi n’est pas possible. La demande est gardée tant que ce volet reste ouvert.',
    );
    expect(save().disabled).toBe(true);

    await connection(true);
    expect(save().disabled).toBe(false);
    expect(text()).not.toContain('Le renvoi n’est pas possible.');
  });

  it.each([
    [409, 'CONFLICT'],
    [422, 'VALIDATION_ERROR'],
  ])('affiche un refus %i et prend une nouvelle clé au renvoi', async (status, code) => {
    await open();
    await send();
    const first = await refuse(status, code);
    expect(find('fj-error-alert .alert-error')).not.toBeNull();
    expect(text()).not.toContain('Modification non confirmée');

    save().click();
    expect(await refuse(status, code)).not.toBe(first);
  });

  it('garde la clé tant que la première demande est en cours de traitement', async () => {
    await open();
    await send();
    const first = await refuse(409, 'IDEMPOTENCY_REQUEST_IN_PROGRESS');
    save().click();
    expect(await refuse(500, 'INTERNAL_ERROR')).toBe(first);
  });

  it('rattache le refus d’expiration obligatoire du serveur au champ', async () => {
    await open();
    await send();
    await refuse(422, 'DOCUMENT_EXPIRY_REQUIRED');
    expect(find('#edit-expires-error')?.textContent).toContain(
      'La date d’expiration est obligatoire pour le permis.',
    );
  });

  it.each([
    [401, 'UNAUTHENTICATED'],
    [403, 'FORBIDDEN'],
  ])('remonte un %i à la page', async (status, code) => {
    await open();
    const denied = vi.fn();
    fixture.componentInstance.denied.subscribe(denied);
    await send();
    await refuse(status, code);
    expect(denied).toHaveBeenCalledOnce();
  });

  it('dit qu’une pièce supprimée entre-temps est introuvable', async () => {
    await open();
    await type('#edit-number', 'X');
    save().click();
    http.expectOne(URL).flush(problem(404, 'RESOURCE_NOT_FOUND'), {
      status: 404,
      statusText: 'absente',
    });
    await fixture.whenStable();
    expect(find('[data-testid="edit-gone"]')?.classList).toContain('alert-info');

    await connection(false);
    expect(find<HTMLButtonElement>('[data-testid="edit-refresh"]')!.disabled).toBe(true);
  });
});
