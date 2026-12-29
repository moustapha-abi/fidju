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
const FARE_URL = '/api/v1/pricing/fare';
const FARE = { id: 'f1', priceXof: 500, currency: 'XOF', effectiveFrom: '2026-10-01T00:00:00Z' };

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

  /**
   * `farePriceXof` : tarif rendu à la lecture faite à l'ouverture ; `null` : lecture en échec, sans
   * réponse ou avec le statut `fareStatus`.
   */
  async function render(
    promo: PromoCode | null = null,
    farePriceXof: number | null = 500,
    fareStatus = 0,
  ) {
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
    // Pas de lecture pour une réduction verrouillée ou en pourcentage.
    for (const request of http.match(FARE_URL)) {
      if (farePriceXof === null && fareStatus === 0) {
        request.error(new ProgressEvent('error'));
      } else if (farePriceXof === null) {
        request.flush(problem(fareStatus, 'ERROR'), { status: fareStatus, statusText: 'x' });
      } else {
        request.flush({ ...FARE, priceXof: farePriceXof });
      }
    }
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
    expect(text(root)).toContain('Code refusé : de 6 à 30 lettres');
    expect(field('code').getAttribute('aria-invalid')).toBe('true');
    expect(field('discount').getAttribute('aria-invalid')).toBe('true');
  });

  const discountError = () => text(root.querySelector('#promo-discount-error'));
  const discountHelp = () => text(root.querySelector('#promo-discount-help'));
  const choosePercent = () =>
    root.querySelector<HTMLInputElement>('input[value="PERCENTAGE"]')!.click();

  it.each(['ABCDE', 'A'.repeat(31)])('n’envoie pas un code hors de 6 à 30 : %s', async (code) => {
    await render();
    await fill();
    type('code', code);
    await submit();

    expect(field('code').getAttribute('aria-invalid')).toBe('true');
    expect(text(root)).toContain('Code refusé : de 6 à 30 lettres');
  });

  it('refuse 100 % et envoie 99 %', async () => {
    await render();
    await fill();
    choosePercent();
    type('discount', '100');
    await submit();
    expect(discountError()).toBe(
      'Réduction refusée : elle doit rester sous le prix de la course, 99 % au plus.',
    );

    type('discount', '99');
    await submit();
    const request = http.expectOne(URL);
    expect(request.request.body.discountPercent).toBe(99);
    request.flush(promoCode());
  });

  it('refuse un montant égal au tarif en vigueur et envoie le tarif moins 1', async () => {
    await render();
    expect(discountHelp()).toContain('499 au plus');
    await fill();
    type('discount', '500');
    await submit();
    expect(discountError()).toBe(
      'Réduction refusée : elle doit rester sous le prix de la course, 499 FCFA au plus.',
    );

    type('discount', '499');
    await submit();
    const request = http.expectOne(URL);
    expect(request.request.body.discountAmountXof).toBe(499);
    request.flush(promoCode());
  });

  it('affiche sur le montant le refus 400 du serveur et relit le tarif', async () => {
    await render(null, null);
    expect(discountHelp()).toContain('sous le prix de la course');
    await fill();
    type('discount', '500');
    await submit();
    http.expectOne(URL).flush(
      {
        ...problem(400, 'VALIDATION_ERROR'),
        errors: [{ field: 'discountAmountXof', message: 'texte du serveur' }],
      },
      { status: 400, statusText: 'x' },
    );
    http.expectOne(FARE_URL).flush(FARE);
    await fixture.whenStable();

    expect(field('discount').getAttribute('aria-invalid')).toBe('true');
    expect(discountError()).toBe('Réduction refusée : elle doit rester sous le prix de la course.');
    expect(discountHelp()).toContain('499 au plus');
    expect(field('discount').value).toBe('500');
    expect(text(root)).not.toContain('texte du serveur');
  });

  it.each([401, 403])('remonte à la page un %i sur la lecture du tarif', async (status) => {
    await render(null, null, status);

    expect(lost.map((error) => error.status)).toEqual([status]);
  });

  it('sans tarif lu après un 500, envoie le montant fixe et laisse le serveur juger', async () => {
    await render(null, null, 500);
    expect(lost).toEqual([]);
    expect(discountHelp()).toContain('sous le prix de la course');
    expect(discountHelp()).not.toMatch(/\d/);
    await fill();
    type('discount', '100000');
    await submit();

    expect(field('discount').getAttribute('aria-invalid')).not.toBe('true');
    expect(root.querySelector('#promo-discount-error')).toBeNull();
    const request = http.expectOne(URL);
    expect(request.request.body.discountAmountXof).toBe(100000);
    request.flush(promoCode());
  });

  it('en modification, borne un montant changé et laisse un montant inchangé', async () => {
    // Tarif descendu sous le montant du code : le code reste valable (contrat).
    await render(promoCode({ usageCount: 0 }), 80);
    type('discount', '90');
    await submit();
    expect(discountError()).toContain('79 FCFA au plus');

    type('discount', '100');
    type('maxTotalUses', '80');
    await submit();
    const request = http.expectOne(`${URL}/p1`);
    expect(request.request.body).toEqual({ maxTotalUses: 80 });
    request.flush(promoCode());
  });

  it('en modification, refuse 100 % sur un code jamais utilisé', async () => {
    await render(
      promoCode({
        usageCount: 0,
        discountType: 'PERCENTAGE',
        discountPercent: 10,
        discountAmountXof: null,
      }),
    );
    type('discount', '100');
    await submit();

    expect(discountError()).toContain('99 % au plus');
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
