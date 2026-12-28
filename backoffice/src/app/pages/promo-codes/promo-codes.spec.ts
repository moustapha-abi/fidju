import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { expectBackHome, expectNoBackHome } from '../../../testing/back-home';
import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { problem } from '../../../testing/fleet-fixtures';
import { promoCode } from '../../../testing/promo-code-fixtures';
import { PromoCode } from '../../api/promo-code.models';
import { provideI18n } from '../../i18n/i18n';
import { PromoCodes } from './promo-codes';

const URL = '/api/v1/admin/promo-codes';

const ACTIVE = promoCode();
const OTHER = promoCode({
  id: 'p2',
  code: 'DEMO-DEUX',
  description: null,
  discountType: 'PERCENTAGE',
  discountAmountXof: null,
  discountPercent: 20,
  validFrom: '2999-01-01T00:00:00Z',
  validUntil: null,
  maxTotalUses: null,
  maxUsesPerPassenger: null,
  usageCount: 0,
  active: false,
});

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Codes promotionnels', () => {
  let fixture: ComponentFixture<PromoCodes>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;

  beforeEach(async () => {
    auth = new FakeAuthService(['ADMIN']);
    TestBed.configureTestingModule({
      imports: [PromoCodes],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
      ],
    });
    fixture = TestBed.createComponent(PromoCodes);
    root = fixture.nativeElement as HTMLElement;
    http = TestBed.inject(HttpTestingController);
    await fixture.whenStable();
  });

  afterEach(() => http.verify());

  const listRequest = (): TestRequest => http.expectOne((request) => request.url === URL);
  const byId = <T extends Element = HTMLButtonElement>(id: string) =>
    root.querySelector<T>(`[data-testid="${id}"]`);
  const button = (label: string) =>
    Array.from(root.querySelectorAll('button')).find((item) => text(item) === label);

  async function load(items: PromoCode[], nextCursor: string | null = null) {
    listRequest().flush({ items, nextCursor });
    await fixture.whenStable();
  }

  async function open(promo: PromoCode) {
    await load([promo]);
    root.querySelector<HTMLButtonElement>(`[data-promo-view="${promo.id}"]`)!.click();
    http.expectOne(`${URL}/${promo.id}`).flush(promo);
    await fixture.whenStable();
  }

  it('montre le chargement puis la liste : réduction, période, usages et état', async () => {
    expect(text(byId('promo-loading'))).toContain('Chargement des codes');

    await load([ACTIVE, OTHER]);

    const [first, second] = Array.from(root.querySelectorAll('tbody tr')).map(text);
    expect(first).toContain('DEMO-UN');
    expect(first).toContain('100 FCFA');
    expect(first).toContain('Du 01/10/2026 · 00:00');
    expect(first).toContain('4 sur 50');
    expect(first).toContain('Actif');
    expect(second).toContain('20 %');
    expect(second).toContain('sans date de fin');
    expect(second).toContain('0 sans limite');
    expect(second).toContain('Inactif');
    expect(second).toContain('Pas encore commencé');
  });

  it('filtre par état et ajoute la page suivante avec le même filtre', async () => {
    await load([ACTIVE]);

    root.querySelectorAll<HTMLInputElement>('input[name="promo-filter"]')[2].click();
    const filtered = listRequest();
    expect(filtered.request.params.get('active')).toBe('false');
    filtered.flush({ items: [OTHER], nextCursor: 'c2' });
    await fixture.whenStable();

    byId('promo-more')!.click();
    const next = listRequest();
    expect(next.request.params.get('active')).toBe('false');
    expect(next.request.params.get('cursor')).toBe('c2');
    next.flush({ items: [ACTIVE], nextCursor: null });
    await fixture.whenStable();
    expect(root.querySelectorAll('tbody tr')).toHaveLength(2);
    expect(byId('promo-more')).toBeNull();
  });

  it('cherche un code exact, sans filtre d’état, et permet de revenir à tous les codes', async () => {
    await load([ACTIVE]);
    const input = root.querySelector<HTMLInputElement>('#promo-search')!;
    input.value = ' demo-absent ';
    input.dispatchEvent(new Event('input'));
    button('Rechercher')!.click();

    const search = listRequest();
    expect(search.request.params.get('code')).toBe('DEMO-ABSENT');
    expect(search.request.params.has('active')).toBe(false);
    search.flush({ items: [], nextCursor: null });
    await fixture.whenStable();
    expect(text(byId('promo-none'))).toContain('Aucun code « DEMO-ABSENT »');

    button('Afficher tous les codes')!.click();
    expect(listRequest().request.params.has('code')).toBe(false);
  });

  it('montre une liste vide avec la création, sans filtres', async () => {
    await load([]);

    expect(text(byId('promo-empty'))).toContain('Aucun code promotionnel');
    expect(root.querySelector('#promo-search')).toBeNull();
  });

  it.each([
    [0, 'Le serveur ne répond pas'],
    [500, 'Le serveur a rencontré une erreur'],
  ])('après un échec %i, explique et propose de réessayer', async (status, message) => {
    if (status === 0) {
      listRequest().error(new ProgressEvent('error'));
    } else {
      listRequest().flush(problem(status, 'INTERNAL_ERROR'), { status, statusText: 'x' });
    }
    await fixture.whenStable();

    expect(text(byId('promo-error'))).toContain(message);
    expectNoBackHome(root);
    byId('promo-retry')!.click();
    await load([ACTIVE]);
    expect(root.querySelectorAll('tbody tr')).toHaveLength(1);
  });

  it('après un 403, ne propose que le retour à l’accueil', async () => {
    listRequest().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
    await fixture.whenStable();

    expect(byId('promo-retry')).toBeNull();
    expectBackHome(root);
    expect(byId('promo-create')!.disabled).toBe(true);
  });

  it('après un 401, propose de se reconnecter', async () => {
    listRequest().flush(problem(401, 'UNAUTHENTICATED'), { status: 401, statusText: 'x' });
    await fixture.whenStable();

    button('Se reconnecter')!.click();
    expect(auth.login).toHaveBeenCalled();
  });

  it('ouvre le détail relu au serveur, sans lire ni les usages ni un journal', async () => {
    await open(ACTIVE);

    expect(text(root.querySelector('h1'))).toBe('DEMO-UN');
    expect(text(root.querySelector('.summary'))).toContain('Usages par passager 1');
    expect(text(root.querySelector('.summary'))).toContain('Admin Démo');

    byId('promo-back')!.click();
    await load([ACTIVE]);
  });

  it('désactive après confirmation, puis propose d’activer', async () => {
    await open(ACTIVE);
    byId('promo-deactivate')!.click();
    await fixture.whenStable();
    expect(text(root.querySelector('fj-drawer'))).toContain('Désactiver « DEMO-UN » ?');

    byId('promo-deactivate-submit')!.click();
    const request = http.expectOne(`${URL}/p1`);
    expect(request.request.method).toBe('PATCH');
    expect(request.request.body).toEqual({ active: false });
    expect(request.request.headers.get('Idempotency-Key')).toBeTruthy();
    request.flush({ ...ACTIVE, active: false });
    await fixture.whenStable();

    expect(root.querySelector('fj-drawer')).toBeNull();
    expect(text(byId('promo-notice'))).toContain('Code DEMO-UN désactivé.');

    byId('promo-activate')!.click();
    const activation = http.expectOne(`${URL}/p1`);
    expect(activation.request.body).toEqual({ active: true });
    activation.flush(ACTIVE);
    await fixture.whenStable();
    expect(text(byId('promo-notice'))).toContain(
      'Code DEMO-UN activé. Il est accepté pendant sa période de validité, dans la limite de ses usages.',
    );
    expect(byId('promo-deactivate')).not.toBeNull();
  });

  it('renvoie la désactivation avec la même clé après une réponse non reçue', async () => {
    await open(ACTIVE);
    byId('promo-deactivate')!.click();
    await fixture.whenStable();
    byId('promo-deactivate-submit')!.click();
    const first = http.expectOne(`${URL}/p1`);
    first.error(new ProgressEvent('error'));
    await fixture.whenStable();
    expect(text(root.querySelector('fj-drawer'))).toContain('peut-être déjà désactivé');

    byId('promo-deactivate-submit')!.click();
    const second = http.expectOne(`${URL}/p1`);
    expect(second.request.headers.get('Idempotency-Key')).toBe(
      first.request.headers.get('Idempotency-Key'),
    );
    second.flush({ ...ACTIVE, active: false });
    await fixture.whenStable();
  });

  it('ferme un volet sans rien relire, sauf après une issue inconnue', async () => {
    await open(ACTIVE);
    byId('promo-deactivate')!.click();
    await fixture.whenStable();
    button('Annuler')!.click();
    await fixture.whenStable();
    http.expectNone(`${URL}/p1`);

    byId('promo-deactivate')!.click();
    await fixture.whenStable();
    byId('promo-deactivate-submit')!.click();
    http.expectOne(`${URL}/p1`).error(new ProgressEvent('error'));
    await fixture.whenStable();
    button('Annuler')!.click();
    http.expectOne(`${URL}/p1`).flush({ ...ACTIVE, active: false });
    await fixture.whenStable();
    expect(byId('promo-activate')).not.toBeNull();
  });

  it('efface les données du code quand le droit est retiré pendant une action', async () => {
    await open(ACTIVE);
    byId('promo-deactivate')!.click();
    await fixture.whenStable();
    byId('promo-deactivate-submit')!.click();
    http.expectOne(`${URL}/p1`).flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'x' });
    await fixture.whenStable();

    expect(root.querySelector('fj-drawer')).toBeNull();
    expect(root.textContent).not.toContain('DEMO-UN');
    expectBackHome(root);
  });
});
