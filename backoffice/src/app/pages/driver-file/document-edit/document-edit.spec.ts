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
  });
});
