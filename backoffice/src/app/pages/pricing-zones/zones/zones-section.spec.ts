import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { problem } from '../../../../testing/fleet-fixtures';
import { FakeZoneMap, zone } from '../../../../testing/zone-fixtures';
import { Position, Zone } from '../../../api/zone.models';
import { BackofficeRole } from '../../../auth/roles';
import { provideI18n } from '../../../i18n/i18n';
import { ZONE_MAP_FACTORY } from './zone-map-adapter';
import { ZonesSection } from './zones-section';

const ZONES_URL = '/api/v1/zones';

// Positions de test, pas la zone de Ziguinchor.
const P1: Position = [-16.28, 12.56];
const P2: Position = [-16.27, 12.56];
const P3: Position = [-16.27, 12.57];

const EXISTING = zone({ id: 'zone-1', name: 'Zone de démonstration' });

/** Espaces insécables (guillemets à la française) ramenées à des espaces simples. */
function normalize(value: string | null | undefined): string {
  return (value ?? '').replace(/\s+/g, ' ').trim();
}

function text(node: Element | null | undefined): string {
  return normalize(node?.textContent);
}

describe('Zones (Tarifs et zones)', () => {
  let fixture: ComponentFixture<ZonesSection>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;
  let map: FakeZoneMap;

  async function render(roles: readonly BackofficeRole[], factory?: () => Promise<never>) {
    auth = new FakeAuthService(roles);
    map = new FakeZoneMap();
    TestBed.configureTestingModule({
      imports: [ZonesSection],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
        { provide: ZONE_MAP_FACTORY, useValue: factory ?? map.factory() },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(ZonesSection);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  async function settle() {
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      await fixture.whenStable();
    }
  }

  function expectList(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === ZONES_URL);
  }

  async function load(roles: readonly BackofficeRole[], zones: Zone[] = [EXISTING]) {
    await render(roles);
    expectList().flush({ items: zones, nextCursor: null });
    await settle();
  }

  /** Zone d'annonce du volet de tracé. */
  function editorStatus(): Element | null {
    return root.querySelector('fj-zone-editor [role="status"][aria-live="polite"]');
  }

  function button(label: string): HTMLButtonElement {
    const found = Array.from(root.querySelectorAll('button')).find(
      (item) => text(item) === label || normalize(item.getAttribute('aria-label')) === label,
    );
    if (!found) {
      throw new Error(`Bouton introuvable : ${label}`);
    }
    return found;
  }

  function hasButton(label: string): boolean {
    return Array.from(root.querySelectorAll('button')).some(
      (item) => text(item) === label || normalize(item.getAttribute('aria-label')) === label,
    );
  }

  async function click(label: string) {
    button(label).click();
    await settle();
  }

  async function clickMap(position: Position) {
    map.options.events.mapClicked(position);
    await settle();
  }

  async function typeName(value: string) {
    const input = root.querySelector('#zone-name') as HTMLInputElement;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    input.dispatchEvent(new Event('blur'));
    await settle();
  }

  function radios(): HTMLInputElement[] {
    return Array.from(root.querySelectorAll<HTMLInputElement>('input[type="radio"]'));
  }

  /** Bouton radio d'après le début de son libellé (« Zone de service », « Zone interdite »). */
  async function chooseType(label: string) {
    const radio = radios().find((item) => text(item.closest('label')).startsWith(label));
    if (!radio) {
      throw new Error(`Type introuvable : ${label}`);
    }
    radio.click();
    await settle();
  }

  async function submit() {
    root.querySelector('form')?.dispatchEvent(new Event('submit'));
    await settle();
  }

  async function traceTriangle() {
    await clickMap(P1);
    await clickMap(P2);
    await clickMap(P3);
  }

  afterEach(() => http.verify());

  describe('lecture', () => {
    it.each<BackofficeRole>(['OPERATOR', 'SUPPORT'])(
      'montre les zones à %s, sans création ni modification',
      async (role) => {
        await load([role]);

        expect(text(root.querySelector('.zone-list'))).toContain('Zone de démonstration');
        expect(text(root.querySelector('.zone-list'))).toContain('Zone de service');
        expect(text(root.querySelector('.zone-list'))).toContain(
          '4 sommets · modifiée le 30/10/2026 · 09:15',
        );
        expect(hasButton('Nouvelle zone')).toBe(false);
        expect(hasButton('Modifier la zone « Zone de démonstration »')).toBe(false);
        expect(root.textContent).toContain(
          "Seuls le gestionnaire de flotte et l'administrateur créent ou modifient une zone.",
        );
      },
    );

    it.each<BackofficeRole>(['FLEET_MANAGER', 'ADMIN'])(
      'propose la création et la modification à %s',
      async (role) => {
        await load([role]);

        expect(hasButton('Nouvelle zone')).toBe(true);
        expect(hasButton('Modifier la zone « Zone de démonstration »')).toBe(true);
      },
    );

    it('dessine les zones sur la carte et cadre la zone choisie', async () => {
      await load(['OPERATOR']);
      expect(map.zones.map((item) => item.id)).toEqual(['zone-1']);
      expect(map.options.origin).toBe(document.location.origin);
      expect(map.options.texts.attribution).toBe("© les contributeurs d'OpenStreetMap");

      await click('Voir la zone « Zone de démonstration » sur la carte');

      expect(map.selectedId).toBe('zone-1');
      expect(map.fitted).toEqual([
        [
          [-16.28, 12.56],
          [-16.27, 12.57],
        ],
      ]);
      expect(
        button('Voir la zone « Zone de démonstration » sur la carte').getAttribute('aria-pressed'),
      ).toBe('true');
    });

    it('choisit une zone touchée sur la carte', async () => {
      await load(['OPERATOR']);
      map.options.events.zoneClicked('zone-1');
      await settle();

      expect(map.selectedId).toBe('zone-1');
      expect(root.querySelector('.zone-selected')).not.toBeNull();
    });

    it('n’invente aucune zone quand il n’y en a pas', async () => {
      await load(['FLEET_MANAGER'], []);

      expect(map.zones).toEqual([]);
      expect(root.textContent).toContain("Aucune zone n'est encore tracée.");
      expect(root.querySelector('.state-empty')).not.toBeNull();
      expect(text(root)).toContain('Choisissez « Nouvelle zone »');
    });

    it('dit au lecteur qui trace la zone quand il n’y en a pas', async () => {
      await load(['SUPPORT'], []);

      expect(root.textContent).toContain(
        "Le gestionnaire de flotte ou l'administrateur la trace sur la carte.",
      );
    });

    it('signale une erreur réseau et relit la liste à la demande', async () => {
      await render(['OPERATOR']);
      expectList().error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      expect(root.querySelector('[role="alert"]')?.textContent).toContain(
        'Le serveur ne répond pas',
      );
      await click('Réessayer');
      expectList().flush({ items: [EXISTING], nextCursor: null });
      await settle();

      expect(text(root.querySelector('.zone-list'))).toContain('Zone de démonstration');
    });

    it('signale un refus 403 sans proposer de réessayer, et un 401 avec reconnexion', async () => {
      await render(['OPERATOR']);
      expectList().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();
      expect(root.textContent).toContain("Votre compte n'a pas le droit");
      expect(hasButton('Réessayer')).toBe(false);
    });

    it('propose de se reconnecter sur un 401', async () => {
      await render(['OPERATOR']);
      expectList().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      await click('Se reconnecter');
      expect(auth.login).toHaveBeenCalled();
    });

    it('garde la liste si la carte ne peut pas s’afficher (sans WebGL)', async () => {
      await render(['OPERATOR'], () => Promise.reject(new Error('WebGL')));
      expectList().flush({ items: [EXISTING], nextCursor: null });
      await settle();

      expect(root.textContent).toContain("La carte ne peut pas s'afficher sur ce poste");
      expect(text(root.querySelector('.zone-list'))).toContain('Zone de démonstration');
    });

    it('prévient quand le fond de carte n’a pas pu être lu', async () => {
      await load(['OPERATOR']);
      map.options.events.basemapFailed();
      await settle();

      expect(root.textContent).toContain("Le fond de carte de Ziguinchor n'a pas pu être chargé");
    });
  });

  describe('création', () => {
    it('part d’un tracé vide et d’aucun type choisi', async () => {
      await load(['FLEET_MANAGER'], []);
      await click('Nouvelle zone');

      expect(map.draft).toEqual({ vertices: [], selected: null, holes: [] });
      expect(radios().map((radio) => text(radio.closest('label')))).toEqual([
        "Zone de service Les courses partent et arrivent à l'intérieur ; une sortie pendant un service crée une alerte.",
        'Zone interdite Enregistrée seulement : aucun traitement pour le moment.',
      ]);
      expect(radios().some((radio) => radio.checked)).toBe(false);
      expect((root.querySelector('#zone-name') as HTMLInputElement).value).toBe('');
      expect(document.activeElement).toBe(root.querySelector('#zone-name'));
      const undo = button('Annuler la dernière action');
      expect(undo.disabled).toBe(true);
      expect(
        root.querySelector(`#${undo.getAttribute('aria-describedby')}`)?.textContent,
      ).toContain('Rien à annuler.');
    });

    it('pose les sommets par clic sur la carte et les liste', async () => {
      await load(['FLEET_MANAGER'], []);
      await click('Nouvelle zone');
      await traceTriangle();

      expect(map.draft?.vertices).toEqual([P1, P2, P3]);
      expect(root.querySelectorAll('.vertex-row').length).toBe(3);
      expect(text(root.querySelector('.vertex-row'))).toContain(
        'lat. 12,560000 · long. −16,280000',
      );
      expect(root.textContent).toContain('Sommets du contour (3)');
      expect(root.textContent).toContain('Sommet 3 ajouté.');
    });

    it('enregistre la zone : anneau fermé, [lng, lat], clé d’idempotence', async () => {
      await load(['ADMIN'], []);
      await click('Nouvelle zone');
      await typeName('  Zone de test  ');
      await chooseType('Zone de service');
      await traceTriangle();
      await submit();

      const request = http.expectOne((r) => r.method === 'POST' && r.url === ZONES_URL);
      expect(request.request.body).toEqual({
        name: 'Zone de test',
        type: 'SERVICE',
        geometry: { type: 'Polygon', coordinates: [[P1, P2, P3, P1]] },
      });
      expect(request.request.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
      expect(button('Enregistrement en cours…').getAttribute('aria-disabled')).toBe('true');
      // Même libellé sur le bouton et dans l'annonce (anomalie #128).
      expect(text(editorStatus())).toBe('Enregistrement en cours…');

      const created = zone({ id: 'zone-2', name: 'Zone de test' });
      request.flush(created, { status: 201, statusText: 'Created' });
      await settle();
      expectList().flush({ items: [created], nextCursor: null });
      await settle();

      expect(root.querySelector('fj-zone-editor')).toBeNull();
      expect(text(root)).toContain('Zone « Zone de test » enregistrée.');
      expect(map.draft).toBeNull();
      expect(map.selectedId).toBe('zone-2');
    });

    it('n’envoie rien sans nom, sans type ou avec moins de 3 sommets', async () => {
      await load(['FLEET_MANAGER'], []);
      await click('Nouvelle zone');
      await clickMap(P1);
      await clickMap(P2);
      await submit();

      expect(root.textContent).toContain('Ce champ est obligatoire.');
      expect(root.textContent).toContain('Choisissez le type de la zone.');
      expect(root.querySelector('.draft-issue-error')?.textContent).toContain(
        'Posez au moins 3 sommets distincts (2 posés).',
      );
      expect(document.activeElement).toBe(root.querySelector('#zone-name'));
      // Aucune requête (vérifié par `http.verify`).
    });

    it('refuse un contour qui se croise avant tout envoi', async () => {
      await load(['FLEET_MANAGER'], []);
      await click('Nouvelle zone');
      await typeName('Zone de test');
      await chooseType('Zone interdite');
      for (const point of [P1, P3, P2, [-16.28, 12.57] as Position]) {
        await clickMap(point);
      }
      await submit();

      expect(root.textContent).toContain('Le contour se croise');
    });

    it('trace au clavier : sommet au centre de la carte, choix, déplacement, retrait, annulation', async () => {
      await load(['FLEET_MANAGER'], []);
      await click('Nouvelle zone');

      map.mapCenter = P1;
      await click('Ajouter un sommet au centre');
      map.mapCenter = P2;
      await click('Ajouter un sommet au centre');
      expect(map.draft?.vertices).toEqual([P1, P2]);

      await click('1Sommet 1 lat. 12,560000 · long. −16,280000');
      expect(map.centered).toEqual([P1]);
      expect(map.draft?.selected).toBe(0);

      map.mapCenter = P3;
      await click('Placer le sommet 1 au centre');
      expect(map.draft?.vertices).toEqual([P3, P2]);

      await click('Retirer le sommet 2');
      expect(map.draft?.vertices).toEqual([P3]);
      expect(root.textContent).toContain('Sommet 2 retiré.');

      await click('Annuler la dernière action');
      expect(map.draft?.vertices).toEqual([P3, P2]);
      await click('Annuler la dernière action');
      expect(map.draft?.vertices).toEqual([P1, P2]);
    });

    it('garde la même clé après une coupure, puis signale l’issue inconnue à la fermeture', async () => {
      await load(['FLEET_MANAGER'], []);
      await click('Nouvelle zone');
      await typeName('Zone de test');
      await chooseType('Zone de service');
      await traceTriangle();

      await submit();
      const first = http.expectOne((r) => r.method === 'POST');
      const key = first.request.headers.get('Idempotency-Key');
      first.error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();
      expect(root.querySelector('[data-fj-error-alert]')?.textContent).toContain(
        'Le serveur ne répond pas',
      );
      expect(document.activeElement).toBe(root.querySelector('[data-fj-error-alert]'));
      // Le message qui prend le focus porte seul l'annonce de l'échec (anomalie #128).
      expect(text(editorStatus())).toBe('');

      await submit();
      expect(text(editorStatus())).toBe('Enregistrement en cours…');
      const second = http.expectOne((r) => r.method === 'POST');
      expect(second.request.headers.get('Idempotency-Key')).toBe(key);
      second.flush(problem(503, 'SERVER_ERROR'), { status: 503, statusText: 'Unavailable' });
      await settle();

      // Abandon : le serveur a pu enregistrer, la liste est relue.
      await click('Annuler');
      await click('Abandonner');
      expectList().flush({ items: [], nextCursor: null });
      await settle();
      expect(root.querySelector('fj-zone-editor')).toBeNull();
    });

    it('affiche en français un polygone refusé par le serveur (422 ZONE_GEOMETRY_INVALID)', async () => {
      await load(['FLEET_MANAGER'], []);
      await click('Nouvelle zone');
      await typeName('Zone de test');
      await chooseType('Zone de service');
      await traceTriangle();
      await submit();

      http
        .expectOne((r) => r.method === 'POST')
        .flush(
          problem(422, 'ZONE_GEOMETRY_INVALID', {
            errors: [{ field: 'geometry', message: 'Polygon invalid (server text)' }],
          }),
          { status: 422, statusText: 'Unprocessable' },
        );
      await settle();

      expect(root.textContent).toContain('Le serveur a refusé ce contour\u00a0: il se croise');
      expect(root.textContent).toContain('Corrigez le tracé, puis réessayez.');
      expect(root.textContent).not.toContain('server text');
      expect(root.querySelector('fj-zone-editor')).not.toBeNull();
    });

    it('signale un nom refusé par le serveur sous le champ', async () => {
      await load(['FLEET_MANAGER'], []);
      await click('Nouvelle zone');
      await typeName('Zone de test');
      await chooseType('Zone de service');
      await traceTriangle();
      await submit();

      http
        .expectOne((r) => r.method === 'POST')
        .flush(
          problem(400, 'VALIDATION_ERROR', { errors: [{ field: 'name', message: 'trop long' }] }),
          { status: 400, statusText: 'Bad Request' },
        );
      await settle();

      expect(root.textContent).toContain('Le serveur a refusé ce nom.');
      expect(root.querySelector('#zone-name')?.getAttribute('aria-invalid')).toBe('true');
      expect(root.textContent).not.toContain('trop long');
    });

    it('ferme sans confirmation un tracé vide, et demande confirmation sinon', async () => {
      await load(['FLEET_MANAGER'], []);
      await click('Nouvelle zone');
      await click('Annuler');
      expect(root.querySelector('fj-zone-editor')).toBeNull();

      await click('Nouvelle zone');
      await clickMap(P1);
      await click('Annuler');
      expect(root.textContent).toContain('Abandonner le tracé\u00a0?');
      await click('Continuer le tracé');
      expect(map.draft?.vertices).toEqual([P1]);

      await click('Annuler');
      await click('Abandonner');
      expect(root.querySelector('fj-zone-editor')).toBeNull();
      expect(map.draft).toBeNull();
    });

    it('ignore les clics sur la carte hors édition', async () => {
      await load(['FLEET_MANAGER'], []);
      await clickMap(P1);

      expect(map.draft).toBeNull();
    });
  });

  describe('modification', () => {
    it('reprend le nom, le type et les sommets de la zone, sans la redessiner deux fois', async () => {
      await load(['FLEET_MANAGER']);
      await click('Modifier la zone « Zone de démonstration »');

      expect((root.querySelector('#zone-name') as HTMLInputElement).value).toBe(
        'Zone de démonstration',
      );
      expect(root.querySelector('input[type="radio"]')).toBeNull();
      expect(root.textContent).toContain("Le type d'une zone ne change pas après sa création.");
      expect(map.draft?.vertices.length).toBe(4);
      expect(map.zones).toEqual([]);
      expect(map.fitted.length).toBe(1);
    });

    it('déplace un sommet à la souris puis enregistre en PUT, sans le type', async () => {
      await load(['ADMIN']);
      await click('Modifier la zone « Zone de démonstration »');
      map.options.events.vertexMoved(2, [-16.265, 12.575]);
      await settle();
      await submit();

      const request = http.expectOne((r) => r.method === 'PUT' && r.url === `${ZONES_URL}/zone-1`);
      expect(request.request.body).toEqual({
        name: 'Zone de démonstration',
        geometry: {
          type: 'Polygon',
          coordinates: [
            [
              [-16.28, 12.56],
              [-16.27, 12.56],
              [-16.265, 12.575],
              [-16.28, 12.57],
              [-16.28, 12.56],
            ],
          ],
        },
      });
      expect(request.request.headers.has('Idempotency-Key')).toBe(true);
      request.flush(zone({ id: 'zone-1' }));
      await settle();
      expectList().flush({ items: [EXISTING], nextCursor: null });
      await settle();

      expect(text(root)).toContain('Zone « Zone de démonstration » enregistrée.');
    });

    it('signale une zone disparue (404)', async () => {
      await load(['FLEET_MANAGER']);
      await click('Modifier la zone « Zone de démonstration »');
      await submit();

      http
        .expectOne((r) => r.method === 'PUT')
        .flush(problem(404, 'RESOURCE_NOT_FOUND'), { status: 404, statusText: 'Not Found' });
      await settle();

      expect(root.textContent).toContain("Cet élément n'existe plus.");
    });

    it('choisit un sommet touché sur la carte', async () => {
      await load(['FLEET_MANAGER']);
      await click('Modifier la zone « Zone de démonstration »');
      map.options.events.vertexClicked(3);
      await settle();

      expect(map.draft?.selected).toBe(3);
      expect(hasButton('Placer le sommet 4 au centre')).toBe(true);
    });
  });

  it('n’affiche aucune clé de traduction brute', async () => {
    await load(['ADMIN']);
    await click('Nouvelle zone');
    await clickMap(P1);

    expect(root.textContent).not.toMatch(/\b(zones|pricing|errors|form|common)\.[a-zA-Z]/);
  });
});
