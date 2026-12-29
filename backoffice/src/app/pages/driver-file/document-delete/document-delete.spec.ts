import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { driverDocument } from '../../../../testing/driver-document-fixtures';
import { problem } from '../../../../testing/fleet-fixtures';
import { provideI18n } from '../../../i18n/i18n';
import { DocumentDelete } from './document-delete';

const URL = '/api/v1/drivers/d-1/documents/doc-permis';

describe('Suppression d’une pièce', () => {
  let fixture: ComponentFixture<DocumentDelete>;
  let http: HttpTestingController;
  let removed: ReturnType<typeof vi.fn<() => void>>;

  const root = () => fixture.nativeElement as HTMLElement;
  const text = () => (root().textContent ?? '').replace(/\s+/g, ' ').trim();
  const confirm = () => root().querySelector<HTMLButtonElement>('[data-testid="delete-confirm"]')!;

  async function answer(status: number, code: string): Promise<void> {
    http.expectOne(URL).flush(problem(status, code), { status, statusText: code });
    await fixture.whenStable();
  }

  beforeEach(async () => {
    TestBed.configureTestingModule({
      imports: [DocumentDelete],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideI18n()],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(DocumentDelete);
    fixture.componentRef.setInput('document', driverDocument());
    removed = vi.fn<() => void>();
    fixture.componentInstance.removed.subscribe(() => removed());
    await fixture.whenStable();
  });

  afterEach(() => http.verify());

  it('ne supprime qu’après la confirmation', async () => {
    expect(text()).toContain('La fiche et le fichier seront effacés définitivement.');
    http.expectNone(URL);

    confirm().click();
    confirm().click();
    const request = http.expectOne(URL);
    expect(request.request.method).toBe('DELETE');
    request.flush(null, { status: 204, statusText: 'supprimée' });
    expect(removed).toHaveBeenCalledOnce();
  });

  it('sans réponse, réessaie avec la même clé', async () => {
    confirm().click();
    const first = http.expectOne(URL);
    first.error(new ProgressEvent('error'));
    await fixture.whenStable();
    expect(text()).toContain('Suppression non confirmée');

    confirm().click();
    const second = http.expectOne(URL);
    expect(second.request.headers.get('Idempotency-Key')).toBe(
      first.request.headers.get('Idempotency-Key'),
    );
    second.flush(null, { status: 204, statusText: 'supprimée' });
    expect(removed).toHaveBeenCalledOnce();
  });

  const refresh = () => root().querySelector<HTMLButtonElement>('[data-testid="delete-refresh"]')!;

  async function connection(online: boolean): Promise<void> {
    fixture.componentRef.setInput('online', online);
    await fixture.whenStable();
  }

  it('sans réseau, ne supprime pas', async () => {
    await connection(false);
    expect(confirm().disabled).toBe(true);
    expect(text()).toContain('La pièce est toujours dans le dossier.');
    confirm().click();
    http.expectNone(URL);
  });

  it.each([
    [0, 'NETWORK'],
    [500, 'INTERNAL_ERROR'],
  ])(
    'résultat inconnu (%i) puis réseau coupé : ne dit pas que la pièce est toujours là',
    async (status, code) => {
      confirm().click();
      if (status === 0) {
        http.expectOne(URL).error(new ProgressEvent('error'));
        await fixture.whenStable();
      } else {
        await answer(status, code);
      }
      await connection(false);

      expect(text()).toContain(
        'Le renvoi n’est pas possible. La demande est gardée tant que ce volet reste ouvert.',
      );
      expect(text()).not.toContain('La pièce est toujours dans le dossier.');
      expect(confirm().disabled).toBe(true);
      expect(refresh().disabled).toBe(true);

      await connection(true);
      expect(refresh().disabled).toBe(false);
    },
  );

  it.each([
    [409, 'CONFLICT'],
    [422, 'VALIDATION_ERROR'],
  ])('affiche un refus %i, pièce non supprimée, puis une nouvelle clé', async (status, code) => {
    confirm().click();
    const first = http.expectOne(URL);
    first.flush(problem(status, code), { status, statusText: code });
    await fixture.whenStable();
    expect(root().querySelector('fj-error-alert .alert-error')).not.toBeNull();
    expect(text()).not.toContain('Suppression non confirmée');
    expect(removed).not.toHaveBeenCalled();

    confirm().click();
    const second = http.expectOne(URL);
    expect(second.request.headers.get('Idempotency-Key')).not.toBe(
      first.request.headers.get('Idempotency-Key'),
    );
    second.flush(null, { status: 204, statusText: 'supprimée' });
  });

  it.each([
    [401, 'UNAUTHENTICATED'],
    [403, 'FORBIDDEN'],
  ])('remonte un %i à la page', async (status, code) => {
    const denied = vi.fn();
    fixture.componentInstance.denied.subscribe(denied);
    confirm().click();
    await answer(status, code);
    expect(denied).toHaveBeenCalledOnce();
    expect(removed).not.toHaveBeenCalled();
  });

  it('distingue l’erreur du serveur et la pièce déjà supprimée', async () => {
    confirm().click();
    await answer(500, 'INTERNAL_ERROR');
    expect(text()).toContain('la suppression n’est pas confirmée');

    confirm().click();
    await answer(404, 'RESOURCE_NOT_FOUND');
    expect(text()).toContain('Elle a déjà été supprimée.');
    expect(confirm()).toBeNull();
    await connection(false);
    expect(refresh().disabled).toBe(true);
    expect(removed).not.toHaveBeenCalled();
  });
});
