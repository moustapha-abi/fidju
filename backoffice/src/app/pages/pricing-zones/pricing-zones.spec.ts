import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { problem } from '../../../testing/fleet-fixtures';
import { fare, fareRecord } from '../../../testing/pricing-fixtures';
import { Fare, FareRecord } from '../../api/pricing.models';
import { BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { PricingZones } from './pricing-zones';
import { ZonesSection } from './zones/zones-section';
import { expectBackHome, expectNoBackHome } from '../../../testing/back-home';

/** Partie « zones » remplacée : elle a ses propres tests (`zones-section.spec.ts`). */
@Component({ selector: 'fj-zones-section', template: '<section>Zones (simulées)</section>' })
class ZonesSectionStub {}

const FARE_URL = '/api/v1/pricing/fare';
const UPDATE_URL = '/api/v1/admin/pricing/fare';
const HISTORY_URL = '/api/v1/admin/pricing/fares';

const CURRENT = fareRecord({
  id: 'f3',
  priceXof: 500,
  effectiveFrom: '2026-10-25T08:05:00Z',
  effectiveUntil: null,
  createdBy: { userId: 'auteur-0193f0c2-a1', role: 'ADMIN', displayName: 'Admin Démo' },
});
const PREVIOUS = fareRecord({
  id: 'f2',
  priceXof: 450,
  effectiveFrom: '2026-10-22T09:00:00Z',
  effectiveUntil: '2026-10-25T08:05:00Z',
  createdBy: { userId: 'auteur-0193f0c2-b2', role: 'ADMIN', displayName: null },
});
const INITIAL = fareRecord({
  id: 'f1',
  priceXof: 500,
  effectiveFrom: '2026-10-20T00:00:00Z',
  effectiveUntil: '2026-10-22T09:00:00Z',
  createdBy: { userId: null, role: 'SYSTEM', displayName: null },
});

/**
 * Réponse décodée comme par `HttpClient` (`JSON.parse` du texte reçu) : un entier au-delà de
 * 2^53 − 1 y est réellement arrondi, comme dans le navigateur.
 */
function decoded<T>(json: string): T {
  return JSON.parse(json) as T;
}

/** Montant permis par le contrat (`int64` sans maximum) mais hors des entiers exacts. */
const HUGE_JSON = '9007199254740993';
const HUGE_FARE = decoded<FareRecord>(
  `{"id":"f9","priceXof":${HUGE_JSON},"currency":"XOF","effectiveFrom":"2026-10-28T10:00:00Z",` +
    `"effectiveUntil":null,"createdBy":{"userId":null,"role":"SYSTEM","displayName":null}}`,
);

/** Espaces insécables (séparateur des milliers à la française) ramenées à des espaces simples. */
function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Tarifs et zones', () => {
  let fixture: ComponentFixture<PricingZones>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;

  async function render(roles: readonly BackofficeRole[]) {
    auth = new FakeAuthService(roles);
    TestBed.configureTestingModule({
      imports: [PricingZones],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
      ],
    });
    TestBed.overrideComponent(PricingZones, {
      remove: { imports: [ZonesSection] },
      add: { imports: [ZonesSectionStub] },
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(PricingZones);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function expectFare(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === FARE_URL);
  }

  function expectHistory(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === HISTORY_URL);
  }

  function expectUpdate(): TestRequest {
    return http.expectOne((r) => r.method === 'PUT' && r.url === UPDATE_URL);
  }

  async function loadAdmin(current: Fare = CURRENT, items: FareRecord[] = [CURRENT, PREVIOUS]) {
    await render(['ADMIN']);
    expectFare().flush(current);
    expectHistory().flush({ items, nextCursor: null });
    await settle();
  }

  function button(label: string, scope: ParentNode = root): HTMLButtonElement {
    const found = Array.from(scope.querySelectorAll('button')).find(
      (item) => text(item) === label || item.getAttribute('aria-label') === label,
    );
    if (!found) {
      throw new Error(`Bouton introuvable : ${label}`);
    }
    return found;
  }

  function hasButton(label: string): boolean {
    return Array.from(root.querySelectorAll('button')).some((item) => text(item) === label);
  }

  function drawer(): HTMLDialogElement {
    const dialog = root.querySelector('dialog');
    if (!dialog) {
      throw new Error('Volet fermé');
    }
    return dialog;
  }

  function historyRows(): string[] {
    return Array.from(root.querySelectorAll('tbody tr')).map((row) => text(row));
  }

  async function openEditor() {
    const opener = button('Modifier le tarif');
    opener.focus();
    opener.click();
    await settle();
  }

  async function typeAmount(value: string) {
    const input = drawer().querySelector('#fare-amount') as HTMLInputElement;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    input.dispatchEvent(new Event('blur'));
    await settle();
  }

  async function review() {
    drawer().querySelector('form')?.dispatchEvent(new Event('submit'));
    await settle();
  }

  async function confirm() {
    button('Confirmer le nouveau tarif', drawer()).click();
    await settle();
  }

  async function goToConfirmation(value: string) {
    await openEditor();
    await typeAmount(value);
    await review();
  }

  afterEach(() => http.verify());

  describe('tarif en vigueur', () => {
    it('affiche le montant en gros, en FCFA entiers, avec sa date d’effet à Dakar', async () => {
      await render(['OPERATOR']);
      expect(root.textContent).toContain('Chargement du tarif…');

      expectFare().flush(fare({ priceXof: 500, effectiveFrom: '2026-10-23T23:30:00Z' }));
      await settle();

      expect(text(root.querySelector('[data-testid="fare-amount"]'))).toBe('500 FCFA');
      expect(root.textContent).toContain('En vigueur depuis le 23/10/2026 · 23:30');
      expect(root.textContent).toContain("jusqu'à 3");
    });

    it('sépare les milliers à la française', async () => {
      await render(['SUPPORT']);
      expectFare().flush(fare({ priceXof: 1500 }));
      await settle();

      expect(text(root.querySelector('[data-testid="fare-amount"]'))).toBe('1 500 FCFA');
    });

    it.each<BackofficeRole>(['OPERATOR', 'FLEET_MANAGER', 'SUPPORT'])(
      'montre le tarif à %s sans modification ni historique',
      async (role) => {
        await render([role]);
        expectFare().flush(fare());
        await settle();

        expect(text(root.querySelector('[data-testid="fare-amount"]'))).toBe('500 FCFA');
        expect(hasButton('Modifier le tarif')).toBe(false);
        expect(root.textContent).not.toContain('Historique du tarif');
        expect(root.textContent).toContain("Seul l'administrateur modifie le tarif");
        // Aucun appel aux routes réservées à l'administrateur (vérifié par `http.verify`).
      },
    );

    it('affiche la partie « zones » sous le tarif', async () => {
      await render(['OPERATOR']);
      expectFare().flush(fare());
      await settle();

      const zones = root.querySelector('fj-zones-section');
      expect(text(zones)).toBe('Zones (simulées)');
      expect(root.textContent).not.toContain('À venir');
    });

    it('signale une erreur réseau et relit le tarif à la demande', async () => {
      await render(['OPERATOR']);
      expectFare().error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      expect(root.querySelector('[role="alert"]')?.textContent).toContain(
        'Le serveur ne répond pas',
      );
      button('Réessayer').click();
      expectFare().flush(fare());
      await settle();

      expect(text(root.querySelector('[data-testid="fare-amount"]'))).toBe('500 FCFA');
    });

    it('signale un refus 403 sans proposer de réessayer', async () => {
      await render(['OPERATOR']);
      expectFare().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(root.textContent).toContain("Votre compte n'a pas le droit");
      expect(hasButton('Réessayer')).toBe(false);
      expectBackHome(root);
    });

    it('propose de se reconnecter sur un 401', async () => {
      await render(['OPERATOR']);
      expectFare().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      button('Se reconnecter').click();
      expect(auth.login).toHaveBeenCalled();
      expectNoBackHome(root);
    });

    it('place le focus sur le champ du montant à l’ouverture du volet', async () => {
      await loadAdmin();
      await openEditor();

      expect(document.activeElement).toBe(drawer().querySelector('#fare-amount'));
    });

    it('n’affiche aucune clé de traduction brute', async () => {
      await loadAdmin();
      await openEditor();

      expect(root.textContent).not.toMatch(/\b(pricing|errors|form|common|nav)\.[a-zA-Z]/);
    });
  });

  describe('historique (administrateur)', () => {
    it('liste les tarifs du plus récent au plus ancien, avec leur auteur', async () => {
      await render(['ADMIN']);
      expectFare().flush(CURRENT);
      const request = expectHistory();
      expect(request.request.params.has('cursor')).toBe(false);
      expect(request.request.params.get('limit')).toBe('20');
      request.flush({ items: [CURRENT, PREVIOUS, INITIAL], nextCursor: null });
      await settle();

      const [current, previous, initial] = historyRows();
      expect(current).toContain('500 FCFA');
      expect(current).toContain('25/10/2026 · 08:05');
      expect(current).toContain('En vigueur');
      expect(current).toContain('Admin Démo');
      expect(current).toContain('Administrateur');
      expect(previous).toContain('450 FCFA');
      expect(previous).toContain('22/10/2026 · 09:00');
      expect(previous).toContain('25/10/2026 · 08:05');
      expect(previous).not.toContain('En vigueur');
      expect(previous).toContain('Administrateur');
      expect(initial).toContain('Système');
      // L'identifiant de l'auteur n'est jamais affiché.
      for (const row of [current, previous, initial]) {
        expect(row).not.toContain('auteur-0193f0c2');
      }
      expect(root.textContent).not.toContain('auteur-0193f0c2');
      expect(hasButton('Afficher plus')).toBe(false);
    });

    it('affiche la page suivante avec le curseur, sous les lignes déjà chargées', async () => {
      await render(['ADMIN']);
      expectFare().flush(CURRENT);
      expectHistory().flush({ items: [CURRENT], nextCursor: 'page-2' });
      await settle();
      expect(historyRows()).toHaveLength(1);

      button('Afficher plus').click();
      await settle();
      const second = expectHistory();
      expect(second.request.params.get('cursor')).toBe('page-2');
      expect(second.request.params.get('limit')).toBe('20');
      second.flush({ items: [PREVIOUS], nextCursor: 'page-3' });
      await settle();
      expect(historyRows()).toHaveLength(2);

      button('Afficher plus').click();
      await settle();
      const third = expectHistory();
      expect(third.request.params.get('cursor')).toBe('page-3');
      third.flush({ items: [INITIAL], nextCursor: null });
      await settle();

      expect(historyRows()).toHaveLength(3);
      expect(historyRows()[2]).toContain('Système');
      expect(hasButton('Afficher plus')).toBe(false);
    });

    it('garde les lignes et propose de réessayer si « Afficher plus » échoue', async () => {
      await render(['ADMIN']);
      expectFare().flush(CURRENT);
      expectHistory().flush({ items: [CURRENT], nextCursor: 'page-2' });
      await settle();

      button('Afficher plus').click();
      expectHistory().error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();
      expect(historyRows()).toHaveLength(1);
      expect(root.textContent).toContain('Le serveur ne répond pas');

      button('Réessayer').click();
      const retry = expectHistory();
      expect(retry.request.params.get('cursor')).toBe('page-2');
      retry.flush({ items: [PREVIOUS], nextCursor: null });
      await settle();
      expect(historyRows()).toHaveLength(2);
    });

    it('ne mélange pas les pages pendant le rechargement qui suit un enregistrement', async () => {
      await render(['ADMIN']);
      expectFare().flush(CURRENT);
      expectHistory().flush({ items: [CURRENT, PREVIOUS], nextCursor: 'ancienne-page-2' });
      await settle();

      await goToConfirmation('600');
      await confirm();
      const saved = fareRecord({ id: 'f4', priceXof: 600, effectiveFrom: '2026-10-30T12:00:00Z' });
      expectUpdate().flush(saved);
      await settle();
      expectFare().flush(saved);
      const reload = expectHistory();
      expect(reload.request.params.has('cursor')).toBe(false);

      // Rechargement en cours : anciennes lignes affichées, « Afficher plus » inactif.
      const more = button('Afficher plus');
      expect(more.disabled).toBe(true);
      more.click();
      fixture.componentInstance['loadMore']();
      await settle();
      http.expectNone((r) => r.url === HISTORY_URL && r.params.has('cursor'));
      expect(reload.cancelled).toBe(false);

      reload.flush({
        items: [saved, { ...CURRENT, effectiveUntil: saved.effectiveFrom }],
        nextCursor: 'nouvelle-page-2',
      });
      await settle();
      expect(historyRows()).toHaveLength(2);
      expect(historyRows()[0]).toContain('600 FCFA');

      // Le curseur suivi est celui du nouveau chargement.
      expect(button('Afficher plus').disabled).toBe(false);
      button('Afficher plus').click();
      await settle();
      const next = expectHistory();
      expect(next.request.params.get('cursor')).toBe('nouvelle-page-2');
      next.flush({ items: [PREVIOUS], nextCursor: null });
      await settle();
      expect(historyRows()).toHaveLength(3);
    });

    it('rend « Afficher plus » actif si le rechargement de l’historique échoue', async () => {
      await render(['ADMIN']);
      expectFare().flush(CURRENT);
      expectHistory().flush({ items: [CURRENT], nextCursor: 'page-2' });
      await settle();

      await goToConfirmation('600');
      await confirm();
      expectUpdate().flush(fareRecord({ id: 'f4', priceXof: 600 }));
      await settle();
      expectFare().flush(fare({ priceXof: 600 }));
      expectHistory().error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      expect(historyRows()).toHaveLength(1);
      expect(root.textContent).toContain('Le serveur ne répond pas');
      expect(button('Afficher plus').disabled).toBe(false);

      button('Réessayer').click();
      const retry = expectHistory();
      expect(retry.request.params.has('cursor')).toBe(false);
      retry.flush({ items: [CURRENT], nextCursor: null });
      await settle();
    });

    it('signale un historique refusé (403) sans masquer le tarif', async () => {
      await render(['ADMIN']);
      expectFare().flush(CURRENT);
      expectHistory().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(text(root.querySelector('[data-testid="fare-amount"]'))).toBe('500 FCFA');
      expect(root.textContent).toContain("Votre compte n'a pas le droit");
    });
  });

  describe('modification (administrateur)', () => {
    it.each([
      ['', 'Ce champ est obligatoire.'],
      ['   ', 'Ce champ est obligatoire.'],
      ['500.5', 'Saisissez un nombre entier.'],
      ['500,5', 'Saisissez un nombre entier.'],
      ['5e2', 'Saisissez un nombre entier.'],
      ['abc', 'Saisissez un nombre entier.'],
      ['500 FCFA', 'Saisissez un nombre entier.'],
      ['-5', 'La valeur doit être au moins 1.'],
      ['0', 'La valeur doit être au moins 1.'],
      ['9007199254740993', 'Ce nombre est trop grand.'],
    ])('refuse « %s » sans appeler l’API', async (value, message) => {
      await loadAdmin();
      await openEditor();
      await typeAmount(value);
      await review();

      const input = drawer().querySelector('#fare-amount') as HTMLInputElement;
      expect(input.getAttribute('aria-invalid')).toBe('true');
      expect(text(drawer().querySelector('#fare-amount-error'))).toBe(message);
      expect(drawer().textContent).not.toContain('Tarif actuel');
    });

    it('n’impose aucun plafond métier', async () => {
      await loadAdmin();
      await goToConfirmation('250000');

      expect(text(drawer())).toContain('250 000 FCFA');
    });

    it('indique un montant identique au tarif en vigueur et n’envoie rien', async () => {
      await loadAdmin();
      await openEditor();
      await typeAmount('500');
      await review();

      expect(drawer().textContent).toContain('Ce montant est déjà le tarif en vigueur');
      expect(drawer().textContent).not.toContain('Tarif actuel');
    });

    it('confirme en montrant l’ancien et le nouveau prix, puis enregistre et recharge', async () => {
      await loadAdmin();
      await goToConfirmation(' 600 ');

      const dialog = drawer();
      expect(text(dialog.querySelector('.compare-old'))).toBe('500 FCFA');
      expect(text(dialog.querySelector('.compare-new'))).toBe('600 FCFA');
      expect(dialog.textContent).toContain('aux seules courses créées ensuite');
      expect(dialog.textContent).toContain('gardent le prix annoncé');
      expect(text(document.activeElement)).toBe("Vérifiez avant d'enregistrer");

      await confirm();
      const update = expectUpdate();
      expect(update.request.body).toEqual({ priceXof: 600 });
      expect(update.request.headers.get('Idempotency-Key')).toMatch(
        /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/,
      );
      const saved = fareRecord({ id: 'f4', priceXof: 600, effectiveFrom: '2026-10-30T12:00:00Z' });
      update.flush(saved);
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expect(root.querySelector('[role="status"]')?.textContent).toContain(
        'Nouveau tarif enregistré\u00a0: 600\u00a0FCFA',
      );
      expectFare().flush(saved);
      expectHistory().flush({
        items: [saved, { ...CURRENT, effectiveUntil: saved.effectiveFrom }, PREVIOUS],
        nextCursor: null,
      });
      await settle();

      expect(text(root.querySelector('[data-testid="fare-amount"]'))).toBe('600 FCFA');
      expect(historyRows()).toHaveLength(3);
      expect(historyRows()[0]).toContain('600 FCFA');
      expect(historyRows()[0]).toContain('En vigueur');
    });

    it('revient à la saisie sans rien envoyer, le montant gardé', async () => {
      await loadAdmin();
      await goToConfirmation('600');

      button('Modifier le montant', drawer()).click();
      await settle();

      const input = drawer().querySelector('#fare-amount') as HTMLInputElement;
      expect(input.value).toBe('600');
      expect(document.activeElement).toBe(input);
    });

    it('renvoie la même clé après une coupure, une nouvelle pour une nouvelle saisie', async () => {
      await loadAdmin();
      await goToConfirmation('600');

      await confirm();
      const first = expectUpdate();
      first.error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();
      expect(drawer().querySelector('[data-fj-error-alert]')?.textContent).toContain(
        'Le serveur ne répond pas',
      );

      await confirm();
      const second = expectUpdate();
      expect(second.request.headers.get('Idempotency-Key')).toBe(
        first.request.headers.get('Idempotency-Key'),
      );
      second.error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      button('Modifier le montant', drawer()).click();
      await settle();
      await typeAmount('650');
      await review();
      await confirm();
      const third = expectUpdate();
      expect(third.request.body).toEqual({ priceXof: 650 });
      expect(third.request.headers.get('Idempotency-Key')).not.toBe(
        first.request.headers.get('Idempotency-Key'),
      );
      third.flush(fareRecord({ priceXof: 650 }));
      await settle();
      expectFare().flush(fare({ priceXof: 650 }));
      expectHistory().flush({ items: [], nextCursor: null });
    });

    it('signale sous le champ un montant refusé (400), sans recopier le message reçu', async () => {
      await loadAdmin();
      await goToConfirmation('600');
      await confirm();

      expectUpdate().flush(
        problem(400, 'VALIDATION_ERROR', {
          errors: [{ field: 'priceXof', message: 'message du serveur à ne pas afficher' }],
        }),
        { status: 400, statusText: 'Bad Request' },
      );
      await settle();

      const input = drawer().querySelector('#fare-amount') as HTMLInputElement;
      expect(input.getAttribute('aria-invalid')).toBe('true');
      expect(text(drawer().querySelector('#fare-amount-error'))).toBe(
        'Le serveur a refusé ce montant. Vérifiez-le, puis réessayez.',
      );
      expect(drawer().textContent).toContain('Le serveur a refusé un ou plusieurs champs');
      expect(drawer().textContent).not.toContain('message du serveur');
    });

    it('signale un refus 403 dans la confirmation', async () => {
      await loadAdmin();
      await goToConfirmation('600');
      await confirm();

      expectUpdate().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(drawer().querySelector('[data-fj-error-alert]')?.textContent).toContain(
        "Votre compte n'a pas le droit",
      );
      expect(text(drawer().querySelector('.compare-new'))).toBe('600 FCFA');
    });

    it('signale un conflit (409) et relit le tarif en vigueur', async () => {
      await loadAdmin();
      await goToConfirmation('600');
      await confirm();

      expectUpdate().flush(problem(409, 'CONFLICT', { detail: 'texte du serveur' }), {
        status: 409,
        statusText: 'Conflict',
      });
      await settle();

      expect(drawer().querySelector('[data-fj-error-alert]')?.textContent).toContain(
        "Cette action est en conflit avec l'état actuel",
      );
      expect(drawer().textContent).not.toContain('texte du serveur');
      expectFare().flush(fare({ id: 'autre', priceXof: 550 }));
      expectHistory().flush({ items: [], nextCursor: null });
      await settle();

      expect(text(drawer().querySelector('.compare-old'))).toBe('550 FCFA');
    });

    it('ne renvoie pas un montant devenu le tarif en vigueur entre-temps', async () => {
      await loadAdmin();
      await goToConfirmation('600');
      await confirm();

      expectUpdate().flush(problem(409, 'CONFLICT'), { status: 409, statusText: 'Conflict' });
      await settle();
      expectFare().flush(fare({ id: 'autre', priceXof: 600 }));
      expectHistory().flush({ items: [], nextCursor: null });
      await settle();

      await confirm();
      expect(drawer().textContent).toContain('Ce montant est déjà le tarif en vigueur');
    });

    it('signale un refus 422 avec le message du statut', async () => {
      await loadAdmin();
      await goToConfirmation('600');
      await confirm();

      expectUpdate().flush(problem(422, 'IDEMPOTENCY_KEY_REUSED'), {
        status: 422,
        statusText: 'Unprocessable Entity',
      });
      await settle();

      expect(drawer().querySelector('[data-fj-error-alert]')?.textContent).toContain(
        'Le serveur a refusé',
      );
      // Focus sur le message (anomalie #125), seule annonce de l'échec (anomalie #128).
      expect(document.activeElement).toBe(drawer().querySelector('[data-fj-error-alert]'));
      expect(drawer().querySelector('[data-fj-drawer-status]')?.textContent?.trim()).toBe('');
    });

    it('garde le volet ouvert pendant l’enregistrement, puis recharge le tarif', async () => {
      await loadAdmin();
      await goToConfirmation('600');
      button('Confirmer le nouveau tarif', drawer()).focus();
      await confirm();
      const update = expectUpdate();

      // Le bouton de confirmation garde le focus, et l'enregistrement est annoncé.
      const busyButton = button('Enregistrement en cours…', drawer());
      expect(busyButton.getAttribute('aria-disabled')).toBe('true');
      expect(document.activeElement).toBe(busyButton);
      expect(drawer().querySelector('[data-fj-drawer-status]')?.textContent?.trim()).toBe(
        'Enregistrement en cours…',
      );

      // « Fermer », Échap et « Modifier le montant » sont sans effet tant que le PUT est en cours.
      const close = button('Fermer', drawer());
      expect(close.disabled).toBe(true);
      expect(button('Modifier le montant', drawer()).disabled).toBe(true);
      close.click();
      await settle();
      const escape = new Event('cancel', { cancelable: true });
      drawer().dispatchEvent(escape);
      await settle();
      expect(escape.defaultPrevented).toBe(true);
      fixture.componentInstance['closeEditor']();
      await settle();
      expect(drawer().querySelector('.drawer-body')?.getAttribute('aria-busy')).toBe('true');

      // Fermeture native malgré `preventDefault` (Échap répété) : le volet est rouvert.
      const dialog = drawer();
      if (typeof dialog.close === 'function') {
        dialog.close();
      } else {
        dialog.removeAttribute('open');
      }
      dialog.dispatchEvent(new Event('close'));
      await settle();
      expect(drawer().open).toBe(true);

      const saved = fareRecord({ id: 'f4', priceXof: 600, effectiveFrom: '2026-10-30T12:00:00Z' });
      update.flush(saved);
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expect(text(root.querySelector('[data-testid="fare-amount"]'))).toBe('600 FCFA');
      expectFare().flush(saved);
      expectHistory().flush({ items: [saved, CURRENT], nextCursor: null });
      await settle();
      expect(text(root.querySelector('[data-testid="fare-amount"]'))).toBe('600 FCFA');
      expect(historyRows()[0]).toContain('600 FCFA');
    });

    it.each<[string, number, string]>([
      ['sans réponse', 0, ''],
      ['5xx', 503, 'SERVICE_UNAVAILABLE'],
      ['429', 429, 'RATE_LIMITED'],
      ['en cours de traitement', 409, 'IDEMPOTENCY_REQUEST_IN_PROGRESS'],
    ])(
      'relit tarif et historique à la fermeture après un échec d’issue inconnue (%s)',
      async (_label, status, code) => {
        await loadAdmin();
        await goToConfirmation('600');
        await confirm();
        if (status === 0) {
          expectUpdate().error(new ProgressEvent('error'), { status: 0, statusText: '' });
        } else {
          expectUpdate().flush(problem(status, code), { status, statusText: 'Erreur' });
        }
        await settle();

        button('Fermer', drawer()).click();
        await settle();
        expect(root.querySelector('dialog')).toBeNull();

        // Le serveur avait en fait enregistré le nouveau tarif.
        const saved = fareRecord({ id: 'f4', priceXof: 600 });
        expectFare().flush(saved);
        expectHistory().flush({ items: [saved, CURRENT], nextCursor: null });
        await settle();
        expect(text(root.querySelector('[data-testid="fare-amount"]'))).toBe('600 FCFA');
        expect(historyRows()[0]).toContain('600 FCFA');

        // Une nouvelle ouverture puis fermeture sans envoi ne relit plus rien.
        await openEditor();
        button('Annuler', drawer()).click();
        await settle();
        http.expectNone(FARE_URL);
      },
    );

    it('ne relit rien à la fermeture après un refus certain (403)', async () => {
      await loadAdmin();
      await goToConfirmation('600');
      await confirm();
      expectUpdate().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      button('Fermer', drawer()).click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
      http.expectNone(FARE_URL);
      http.expectNone(HISTORY_URL);
    });

    it('permet de fermer le volet après un échec de l’enregistrement', async () => {
      await loadAdmin();
      await goToConfirmation('600');
      await confirm();
      expectUpdate().error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      const close = button('Fermer', drawer());
      expect(close.disabled).toBe(false);
      expect(drawer().querySelector('.drawer-body')?.hasAttribute('aria-busy')).toBe(false);
      close.click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
      // Issue inconnue : la page est relue.
      expectFare().flush(CURRENT);
      expectHistory().flush({ items: [CURRENT, PREVIOUS], nextCursor: null });
    });

    it('ferme le volet sans rien envoyer et rend le focus au bouton', async () => {
      await loadAdmin();
      await openEditor();
      await typeAmount('600');

      button('Annuler', drawer()).click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
      expect(document.activeElement).toBe(button('Modifier le tarif'));

      await openEditor();
      drawer().dispatchEvent(new Event('cancel', { cancelable: true }));
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
    });
  });

  describe('montant hors des entiers exacts du navigateur', () => {
    it('décode bien un montant arrondi (prérequis des tests suivants)', () => {
      expect(HUGE_FARE.priceXof).toBe(9007199254740992);
      expect(Number.isSafeInteger(HUGE_FARE.priceXof)).toBe(false);
    });

    it('n’affiche pas le tarif en vigueur arrondi', async () => {
      await render(['OPERATOR']);
      expectFare().flush(HUGE_FARE);
      await settle();

      expect(text(root.querySelector('[data-testid="fare-amount"]'))).toBe(
        'Montant non affichable',
      );
      expect(root.textContent).toContain('trop grand pour être affiché exactement');
      expect(text(root)).not.toMatch(/9 ?007 ?199/);
    });

    it('n’affiche pas une ligne d’historique arrondie, les autres restent exactes', async () => {
      await loadAdmin(CURRENT, [HUGE_FARE, PREVIOUS]);

      const rows = historyRows();
      expect(rows[0]).toContain('Montant non affichable');
      expect(rows[0]).not.toMatch(/9 ?007 ?199/);
      expect(rows[1]).toContain('450 FCFA');
    });

    it('permet la modification et montre l’ancien prix comme non affichable', async () => {
      await loadAdmin(HUGE_FARE, [HUGE_FARE]);
      await openEditor();
      expect(text(drawer())).toContain('Tarif en vigueur : Montant non affichable.');

      await typeAmount('600');
      await review();

      const dialog = drawer();
      expect(text(dialog.querySelector('.compare-old'))).toBe('Montant non affichable');
      expect(text(dialog.querySelector('.compare-new'))).toBe('600 FCFA');
      expect(text(dialog)).not.toMatch(/9 ?007 ?199/);

      await confirm();
      const update = expectUpdate();
      expect(update.request.body).toEqual({ priceXof: 600 });
      const saved = fareRecord({ id: 'f10', priceXof: 600 });
      update.flush(decoded<FareRecord>(JSON.stringify(saved)));
      await settle();
      expect(root.querySelector('.notice-zone')?.textContent).toContain(
        'Nouveau tarif enregistré\u00a0: 600\u00a0FCFA',
      );
      expectFare().flush(saved);
      expectHistory().flush({ items: [saved], nextCursor: null });
      await settle();

      expect(text(root.querySelector('[data-testid="fare-amount"]'))).toBe('600 FCFA');
    });

    it('n’annonce pas un montant arrondi renvoyé par l’enregistrement', async () => {
      await loadAdmin();
      await goToConfirmation('600');
      await confirm();
      expectUpdate().flush(HUGE_FARE);
      await settle();

      const notice = text(root.querySelector('.notice-zone'));
      expect(notice).toContain('Nouveau tarif enregistré');
      expect(notice).toContain('ne peut pas être affiché exactement');
      expect(notice).not.toMatch(/\d/);
      expect(text(root.querySelector('[data-testid="fare-amount"]'))).toBe(
        'Montant non affichable',
      );
      expectFare().flush(HUGE_FARE);
      expectHistory().flush({ items: [HUGE_FARE, CURRENT], nextCursor: null });
      await settle();
      expect(historyRows()[0]).toContain('Montant non affichable');
    });

    it('affiche normalement le plus grand entier exact', async () => {
      const largest = decoded<Fare>(
        '{"id":"f11","priceXof":9007199254740991,"currency":"XOF",' +
          '"effectiveFrom":"2026-10-28T10:00:00Z"}',
      );
      await render(['SUPPORT']);
      expectFare().flush(largest);
      await settle();

      expect(text(root.querySelector('[data-testid="fare-amount"]'))).toBe(
        '9 007 199 254 740 991 FCFA',
      );
      expect(root.textContent).not.toContain('trop grand');
    });
  });
});
