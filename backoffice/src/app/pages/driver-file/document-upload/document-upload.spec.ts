import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { driverDocument } from '../../../../testing/driver-document-fixtures';
import { problem } from '../../../../testing/fleet-fixtures';
import { provideI18n } from '../../../i18n/i18n';
import { DocumentUpload } from './document-upload';

const URL = '/api/v1/drivers/d-1/documents';
const JPEG = new File(['image'], 'permis.jpg', { type: 'image/jpeg' });

describe('Ajout d’une pièce', () => {
  let fixture: ComponentFixture<DocumentUpload>;
  let http: HttpTestingController;

  const root = () => fixture.nativeElement as HTMLElement;
  const text = () => (root().textContent ?? '').replace(/\s+/g, ' ').trim();
  const find = <T extends Element = HTMLElement>(selector: string) =>
    root().querySelector<T>(selector);
  const submitButton = () => find<HTMLButtonElement>('button[type="submit"]')!;
  const resendButton = () => find<HTMLButtonElement>('[data-testid="upload-resend"]')!;

  async function open(): Promise<void> {
    fixture = TestBed.createComponent(DocumentUpload);
    fixture.componentRef.setInput('driverId', 'd-1');
    fixture.componentRef.setInput('currents', [driverDocument()]);
    await fixture.whenStable();
  }

  function choose(file: File): void {
    const input = find<HTMLInputElement>('[data-testid="file-input"]')!;
    Object.defineProperty(input, 'files', { configurable: true, value: [file] });
    input.dispatchEvent(new Event('change'));
  }

  function type(selector: string, value: string): void {
    const input = find<HTMLInputElement>(selector)!;
    input.value = value;
    input.dispatchEvent(new Event('input'));
  }

  async function send(): Promise<void> {
    choose(JPEG);
    type('#upload-expires', '08/01/2032');
    submitButton().click();
    await fixture.whenStable();
  }

  async function refuse(status: number, code: string, headers: Record<string, string> = {}) {
    const request = http.expectOne(URL);
    request.flush(problem(status, code), { status, statusText: code, headers });
    await fixture.whenStable();
    return request.request;
  }

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] });
    vi.setSystemTime(new Date('2026-12-28T12:00:00Z'));
    TestBed.configureTestingModule({
      imports: [DocumentUpload],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideI18n()],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    http.verify();
    vi.useRealTimers();
  });

  it('exige un fichier et, pour le permis, une date d’expiration lisible', async () => {
    await open();
    submitButton().click();
    await fixture.whenStable();
    expect(text()).toContain('Choisissez un fichier.');
    expect(text()).toContain('La date d’expiration est obligatoire pour le permis.');

    choose(JPEG);
    type('#upload-expires', '31/02/2032');
    await fixture.whenStable();
    expect(find('#upload-expires-error')).toBeNull();
    submitButton().click();
    await fixture.whenStable();
    expect(text()).toContain('Écrivez la date au format JJ/MM/AAAA.');
    http.expectNone(URL);
  });

  it('accepte les trois formats du contrat et refuse les autres avant l’envoi', async () => {
    await open();
    expect(find<HTMLInputElement>('[data-testid="file-input"]')!.accept).toBe(
      'image/jpeg,image/png,application/pdf',
    );
    for (const format of ['image/png', 'application/pdf']) {
      choose(new File(['x'], 'piece', { type: format }));
      await fixture.whenStable();
      expect(text()).not.toContain('Format non accepté.');
    }
    choose(new File(['x'], 'piece.docx', { type: 'application/msword' }));
    type('#upload-expires', '08/01/2032');
    submitButton().click();
    await fixture.whenStable();
    expect(text()).toContain('Format non accepté.');
    http.expectNone(URL);
  });

  it('envoie la pièce, annonce le remplacement et le succès', async () => {
    await open();
    const saved = vi.fn();
    const busy: boolean[] = [];
    fixture.componentInstance.saved.subscribe(saved);
    fixture.componentInstance.busy.subscribe((value) => busy.push(value));
    expect(text()).toContain('Cette pièce remplacera celle du 01/12/2026');

    type('#upload-number', '  DEMO-PERMIS-0107 ');
    await send();
    submitButton().click();
    expect(text()).toContain('Envoi en cours…');

    const request = http.expectOne(URL);
    const form = request.request.body as FormData;
    expect(form.get('type')).toBe('DRIVING_LICENSE');
    expect(form.get('documentNumber')).toBe('DEMO-PERMIS-0107');
    expect(form.get('expiresOn')).toBe('2032-01-08');
    expect(form.has('issuedOn')).toBe(false);
    request.flush(driverDocument({ id: 'new' }), { status: 201, statusText: 'créée' });
    expect(saved).toHaveBeenCalledWith({ document: driverDocument({ id: 'new' }), replaced: true });
    expect(busy).toEqual([true, false]);
  });

  it('n’envoie pour la photo ni numéro ni date', async () => {
    await open();
    type('#upload-number', 'DEMO');
    find<HTMLInputElement>('input[value="PHOTO"]')!.click();
    await fixture.whenStable();
    expect(find('#upload-number')).toBeNull();
    choose(JPEG);
    submitButton().click();
    const request = http.expectOne(URL);
    expect([...(request.request.body as FormData).keys()]).toEqual(['type', 'file']);
    request.flush(driverDocument({ type: 'PHOTO' }));
  });

  it('après un 503, attend le délai Retry-After puis renvoie avec la même clé', async () => {
    await open();
    await send();
    const first = await refuse(503, 'DOCUMENT_PROCESSING_BUSY', { 'Retry-After': '3' });

    expect(text()).toContain('Rien n’est enregistré.');
    expect(text()).toMatch(/dans 3.s\./);
    expect(resendButton().disabled).toBe(true);
    resendButton().click();
    http.expectNone(URL);

    vi.advanceTimersByTime(3000);
    await fixture.whenStable();
    expect(resendButton().disabled).toBe(false);
    resendButton().click();
    const second = http.expectOne(URL);
    expect(second.request.headers.get('Idempotency-Key')).toBe(
      first.headers.get('Idempotency-Key'),
    );
    second.flush(driverDocument());
  });

  it('sans réponse, dit l’envoi non confirmé et renvoie la même demande avec la même clé', async () => {
    await open();
    const stale = vi.fn();
    fixture.componentInstance.stale.subscribe(stale);
    await send();
    const lost = http.expectOne(URL);
    lost.error(new ProgressEvent('error'));
    await fixture.whenStable();

    expect(text()).toContain('Envoi non confirmé');
    expect(text()).toContain('n’enregistre jamais de pièce partielle');
    expect(stale).toHaveBeenCalled();
    resendButton().click();
    await refuse(500, 'INTERNAL_ERROR');
    expect(text()).toContain('L’enregistrement n’est pas confirmé.');
    resendButton().click();
    const retry = http.expectOne(URL);
    expect(retry.request.body).toBeInstanceOf(FormData);
    expect(retry.request.headers.get('Idempotency-Key')).toBe(
      lost.request.headers.get('Idempotency-Key'),
    );
    retry.flush(driverDocument());
  });

  it('sans réseau, garde la demande et désactive le renvoi et l’actualisation', async () => {
    await open();
    await send();
    http.expectOne(URL).error(new ProgressEvent('error'));
    fixture.componentRef.setInput('online', false);
    await fixture.whenStable();

    expect(find('[data-testid="resend-offline"]')?.textContent?.replace(/\s+/g, ' ').trim()).toBe(
      'Pas de réseau Le renvoi n’est pas possible. La demande est gardée tant que ce volet reste ouvert.',
    );
    const refresh = find<HTMLButtonElement>('[data-testid="upload-refresh"]')!;
    expect(resendButton().disabled).toBe(true);
    expect(refresh.disabled).toBe(true);
    resendButton().click();
    http.expectNone(URL);

    fixture.componentRef.setInput('online', true);
    await fixture.whenStable();
    expect(find('[data-testid="resend-offline"]')).toBeNull();
    expect(resendButton().disabled).toBe(false);
    expect(refresh.disabled).toBe(false);
  });

  it('montre le refus du fichier par le serveur, avec une nouvelle clé ensuite', async () => {
    await open();
    await send();
    const first = await refuse(422, 'DOCUMENT_FILE_INVALID');
    expect(text()).toContain('Fichier refusé');
    expect(find('#upload-file-error')).not.toBeNull();

    submitButton().click();
    const second = await refuse(422, 'DOCUMENT_EXPIRY_REQUIRED');
    expect(second.headers.get('Idempotency-Key')).not.toBe(first.headers.get('Idempotency-Key'));
    expect(find('#upload-expires-error')).not.toBeNull();
  });

  it('remonte un refus d’accès à la page', async () => {
    await open();
    const denied = vi.fn();
    fixture.componentInstance.denied.subscribe(denied);
    await send();
    await refuse(403, 'FORBIDDEN');
    expect(denied).toHaveBeenCalled();
  });
});
