import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { problem } from '../../../testing/fleet-fixtures';
import { promoCode } from '../../../testing/promo-code-fixtures';
import { ApiError } from '../../api/problem';
import { PromoCode } from '../../api/promo-code.models';
import { provideI18n } from '../../i18n/i18n';
import { PromoCodeForm } from './promo-code-form';

const URL = '/api/v1/admin/promo-codes';

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Formulaire d’un code promotionnel', () => {
  let fixture: ComponentFixture<PromoCodeForm>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let saved: PromoCode[];
  let cancelled: number;
  let lost: ApiError[];

  async function render(promo: PromoCode | null = null) {
    TestBed.configureTestingModule({
      imports: [PromoCodeForm],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
      ],
    });
    fixture = TestBed.createComponent(PromoCodeForm);
    fixture.componentRef.setInput('promo', promo);
    saved = [];
    cancelled = 0;
    lost = [];
    fixture.componentInstance.saved.subscribe((value) => saved.push(value));
    fixture.componentInstance.cancelled.subscribe(() => cancelled++);
    fixture.componentInstance.accessLost.subscribe((value) => lost.push(value));
    root = fixture.nativeElement as HTMLElement;
    http = TestBed.inject(HttpTestingController);
    await fixture.whenStable();
  }

  afterEach(() => http.verify());

  const field = (name: string) => root.querySelector<HTMLInputElement>(`#promo-${name}`)!;

  function type(name: string, value: string) {
    field(name).value = value;
    field(name).dispatchEvent(new Event('input'));
  }

  async function submit() {
    root.querySelector<HTMLButtonElement>('[data-testid="promo-submit"]')!.click();
    await fixture.whenStable();
  }

  async function fill() {
    type('code', 'demo-neuf');
    type('discount', '10');
    type('validFrom', '2026-11-01T08:30');
    await fixture.whenStable();
  }

  it('n’envoie rien et montre chaque saisie refusée', async () => {
    await render();
    type('code', 'DEMO FÊTE');
    await submit();

    expect(text(root.querySelector('[data-testid="promo-invalid"]'))).toContain(
      '3 saisies à corriger',
    );
    expect(text(root)).toContain('Lettres sans accent');
    expect(field('code').getAttribute('aria-invalid')).toBe('true');
    expect(field('discount').getAttribute('aria-invalid')).toBe('true');
  });

  it('refuse une date de fin à moitié saisie au lieu de l’ignorer', async () => {
    await render();
    await fill();
    Object.defineProperty(field('validUntil'), 'validity', { value: { badInput: true } });
    await submit();

    expect(field('validUntil').getAttribute('aria-invalid')).toBe('true');
  });

  it('crée un code en pourcentage, à l’heure de Dakar', async () => {
    await render();
    await fill();
    root.querySelector<HTMLInputElement>('input[value="PERCENTAGE"]')!.click();
    type('maxTotalUses', '50');
    await submit();

    const request = http.expectOne(URL);
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({
      code: 'demo-neuf',
      discountType: 'PERCENTAGE',
      discountPercent: 10,
      validFrom: '2026-11-01T08:30:00.000Z',
      maxTotalUses: 50,
      active: true,
    });
    const created = promoCode({ code: 'DEMO-NEUF' });
    request.flush(created);
    await fixture.whenStable();
    expect(saved).toEqual([created]);
  });

  it('signale un code déjà utilisé et garde la saisie', async () => {
    await render();
    await fill();
    await submit();
    http
      .expectOne(URL)
      .flush(problem(409, 'PROMO_CODE_ALREADY_EXISTS'), { status: 409, statusText: 'x' });
    await fixture.whenStable();

    expect(text(root.querySelector('fj-error-alert'))).toContain('Ce code existe déjà');
    expect(text(root.querySelector('[data-testid="promo-submit"]'))).toBe('Créer le code');
    expect(field('code').value).toBe('demo-neuf');
    expect(field('code').getAttribute('aria-invalid')).toBe('true');
  });

  it.each([
    [0, 'Le code est peut-être déjà créé'],
    [500, 'Le serveur a signalé une erreur'],
  ])('après un échec %i, réessaie avec la même clé', async (status, message) => {
    await render();
    await fill();
    await submit();
    const first = http.expectOne(URL);
    if (status === 0) {
      first.error(new ProgressEvent('error'));
    } else {
      first.flush(problem(status, 'INTERNAL_ERROR'), { status, statusText: 'x' });
    }
    await fixture.whenStable();
    expect(text(root.querySelector('fj-error-alert'))).toContain(message);
    expect(text(root.querySelector('[data-testid="promo-submit"]'))).toBe('Réessayer');

    await submit();
    const second = http.expectOne(URL);
    expect(second.request.headers.get('Idempotency-Key')).toBe(
      first.request.headers.get('Idempotency-Key'),
    );
    second.flush(promoCode());
  });

  it('remonte un 403 à la page', async () => {
    await render();
    await fill();
    await submit();
    http.expectOne(URL).flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'x' });
    await fixture.whenStable();

    expect(lost.map((error) => error.status)).toEqual([403]);
  });

  it('en modification, verrouille la réduction d’un code utilisé et envoie le seul champ changé', async () => {
    await render(promoCode());

    expect(root.querySelector('#promo-code')).toBeNull();
    expect(root.querySelector('input[type="radio"]')).toBeNull();
    expect(field('discount').readOnly).toBe(true);
    expect(field('validFrom').value).toBe('2026-10-01T00:00');

    type('maxTotalUses', '80');
    await submit();
    const request = http.expectOne(`${URL}/p1`);
    expect(request.request.method).toBe('PATCH');
    expect(request.request.body).toEqual({ maxTotalUses: 80 });
    request.flush(promoCode({ maxTotalUses: 80 }));
    await fixture.whenStable();
    expect(saved).toHaveLength(1);
  });

  it('en modification, n’envoie rien sans changement', async () => {
    await render(promoCode({ usageCount: 0 }));
    expect(field('discount').readOnly).toBe(false);

    await submit();

    expect(cancelled).toBe(1);
  });

  it('verrouille la réduction refusée par le serveur et rend la valeur enregistrée', async () => {
    await render(promoCode({ usageCount: 0 }));
    type('discount', '200');
    await submit();
    http
      .expectOne(`${URL}/p1`)
      .flush(problem(409, 'PROMO_CODE_NOT_EDITABLE'), { status: 409, statusText: 'x' });
    await fixture.whenStable();

    expect(text(root.querySelector('fj-error-alert'))).toContain('Ce code a servi entre-temps');
    expect(field('discount').value).toBe('100');
    expect(field('discount').readOnly).toBe(true);
  });
});
