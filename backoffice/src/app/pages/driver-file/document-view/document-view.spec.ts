import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { driverDocument } from '../../../../testing/driver-document-fixtures';
import { problem } from '../../../../testing/fleet-fixtures';
import { DriverDocument } from '../../../api/driver-document.models';
import { provideI18n } from '../../../i18n/i18n';
import { DocumentView } from './document-view';

const URL = '/api/v1/drivers/d-1/documents/doc-permis';

describe('Fiche d’une pièce', () => {
  let fixture: ComponentFixture<DocumentView>;
  let http: HttpTestingController;

  function root(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function text(): string {
    return (root().textContent ?? '').replace(/\s+/g, ' ').trim();
  }

  function button(selector: string): HTMLButtonElement | null {
    return root().querySelector<HTMLButtonElement>(selector);
  }

  async function open(document?: DriverDocument): Promise<void> {
    fixture = TestBed.createComponent(DocumentView);
    fixture.componentRef.setInput('driverId', 'd-1');
    fixture.componentRef.setInput('documentId', 'doc-permis');
    await fixture.whenStable();
    if (document) {
      http.expectOne(URL).flush(document);
      await fixture.whenStable();
    }
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [DocumentView],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideI18n()],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    http.verify();
    vi.restoreAllMocks();
  });

  it('lit la fiche avec son numéro, sans lire le fichier', async () => {
    await open(driverDocument());
    expect(text()).toContain('DEMO-PERMIS-0042');
    expect(text()).toMatch(/JPEG · 418.Ko/);
    expect(text()).toContain('09/01/2032');
    http.expectNone(`${URL}/file`);
  });

  it('lit le fichier sur « Voir le fichier » seulement, et l’affiche en adresse data:', async () => {
    await open(driverDocument());
    const widened: boolean[] = [];
    fixture.componentInstance.showingFile.subscribe((value) => widened.push(value));

    button('[data-doc-show]')?.click();
    button('[data-doc-show]')?.click();
    http.expectOne(`${URL}/file`).flush(new Blob(['image'], { type: 'image/jpeg' }));
    await vi.waitFor(() => expect(root().querySelector('img')).not.toBeNull());

    expect(root().querySelector('img')?.getAttribute('src')).toMatch(/^data:image\/jpeg;base64,/);
    expect(root().querySelector('img')?.getAttribute('alt')).toContain('Permis de conduire');
    button('[data-doc-back]')?.click();
    await fixture.whenStable();
    expect(root().querySelector('img')).toBeNull();
    expect(widened).toEqual([true, false]);
  });

  it('ne propose pas d’afficher un PDF, qui se télécharge sous un nom sans donnée du chauffeur', async () => {
    const create = vi.fn(() => 'blob:fichier');
    const revoke = vi.fn();
    globalThis.URL.createObjectURL = create;
    globalThis.URL.revokeObjectURL = revoke;
    let name = '';
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (
      this: HTMLAnchorElement,
    ) {
      name = this.download;
    });

    await open(driverDocument({ contentType: 'application/pdf' }));
    expect(button('[data-doc-show]')).toBeNull();
    expect(text()).toContain('Un fichier PDF ne s’affiche pas à l’écran.');

    button('[data-doc-download]')?.click();
    http.expectOne(`${URL}/file`).flush(new Blob(['pdf']));
    await fixture.whenStable();

    expect(name).toBe('permis-de-conduire.pdf');
    expect(text()).toContain('n’est plus protégée par FIDJU');
    await vi.waitFor(() => expect(revoke).toHaveBeenCalledWith('blob:fichier'));
  });

  it('dit que le fichier n’a pas pu être lu, sans réseau ou après une erreur', async () => {
    await open(driverDocument());
    button('[data-doc-show]')?.click();
    http.expectOne(`${URL}/file`).error(new ProgressEvent('error'));
    await fixture.whenStable();
    expect(text()).toContain('Le fichier ne peut être ni affiché ni téléchargé.');

    button('[data-doc-show]')?.click();
    http.expectOne(`${URL}/file`).flush(new Blob(), { status: 500, statusText: 'erreur' });
    await fixture.whenStable();
    expect(text()).toContain('Fichier non affiché');
  });

  it('signale à la page un refus d’accès et une pièce disparue', async () => {
    await open();
    const denied = vi.fn();
    fixture.componentInstance.denied.subscribe(denied);
    http.expectOne(URL).flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'refus' });
    expect(denied).toHaveBeenCalled();

    await open(driverDocument());
    const gone = vi.fn();
    fixture.componentInstance.gone.subscribe(gone);
    button('[data-doc-show]')?.click();
    http.expectOne(`${URL}/file`).flush(new Blob(), { status: 404, statusText: 'introuvable' });
    await fixture.whenStable();
    expect(gone).toHaveBeenCalled();
    expect(text()).toContain('Pièce introuvable');
    expect(root().querySelector('[data-testid="sheet-error"]')?.classList).toContain('alert-info');
    const refresh = vi.fn();
    fixture.componentInstance.refresh.subscribe(refresh);
    button('[data-doc-refresh]')?.click();
    expect(refresh).toHaveBeenCalledOnce();

    fixture.componentRef.setInput('online', false);
    await fixture.whenStable();
    expect(button('[data-doc-refresh]')?.disabled).toBe(true);
    expect(text()).toContain('Le dossier affiché peut ne plus être à jour.');
  });

  it('propose « Modifier » et « Supprimer », sauf modifier une photo ou une pièce remplacée', async () => {
    await open(driverDocument());
    const asked: string[] = [];
    fixture.componentInstance.edit.subscribe(() => asked.push('edit'));
    fixture.componentInstance.remove.subscribe(() => asked.push('remove'));
    button('[data-doc-edit]')?.click();
    button('[data-doc-remove]')?.click();
    expect(asked).toEqual(['edit', 'remove']);

    for (const piece of [{ type: 'PHOTO' as const }, { status: 'REPLACED' as const }]) {
      await open(driverDocument(piece));
      expect(button('[data-doc-edit]')).toBeNull();
      expect(button('[data-doc-remove]')).not.toBeNull();
    }
  });
});
