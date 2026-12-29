import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { expectBackHome } from '../../../testing/back-home';
import { driverDocument } from '../../../testing/driver-document-fixtures';
import { driver } from '../../../testing/driver-fixtures';
import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { problem } from '../../../testing/fleet-fixtures';
import { routes } from '../../app.routes';
import { DriverDocument } from '../../api/driver-document.models';
import { provideI18n } from '../../i18n/i18n';
import { DriverFile } from './driver-file';
import { DRIVER_DOCUMENT_ROLES } from './driver-file-format';

const DOCUMENTS = '/api/v1/drivers/d-1/documents?limit=100';
const DRIVERS = '/api/v1/drivers?limit=100';
const AWA = driver({ id: 'd-1', firstName: 'Awa', lastName: 'Démo', employeeNumber: 'DEMO-CH-01' });

describe('Dossier du chauffeur', () => {
  let fixture: ComponentFixture<DriverFile>;
  let http: HttpTestingController;
  let auth: FakeAuthService;

  function text(selector?: string): string {
    const root = fixture.nativeElement as HTMLElement;
    const node = selector ? root.querySelector(selector) : root;
    return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
  }

  function all<T extends Element = HTMLElement>(selector: string): T[] {
    return Array.from((fixture.nativeElement as HTMLElement).querySelectorAll<T>(selector));
  }

  async function render(): Promise<void> {
    fixture = TestBed.createComponent(DriverFile);
    fixture.componentRef.setInput('driverId', 'd-1');
    await fixture.whenStable();
  }

  async function answer(items: DriverDocument[]): Promise<void> {
    http.expectOne(DRIVERS).flush({ items: [AWA], nextCursor: null });
    http.expectOne(DOCUMENTS).flush({ items, nextCursor: null });
    await fixture.whenStable();
  }

  async function fail(status: number, code: string): Promise<void> {
    http.expectOne(DRIVERS).flush({ items: [AWA], nextCursor: null });
    http.expectOne(DOCUMENTS).flush(problem(status, code), { status, statusText: code });
    await fixture.whenStable();
  }

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(new Date('2026-12-28T12:00:00Z'));
    auth = new FakeAuthService(['FLEET_MANAGER']);
    TestBed.configureTestingModule({
      imports: [DriverFile],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    http.verify();
    vi.useRealTimers();
  });

  it('réserve la route au gestionnaire de flotte et à l’administrateur', () => {
    const route = routes[0].children?.find(
      (item) => item.path === 'chauffeurs-services/:driverId/dossier',
    );
    expect(DRIVER_DOCUMENT_ROLES).toEqual(['FLEET_MANAGER', 'ADMIN']);
    expect(route?.data?.['roles']).toBe(DRIVER_DOCUMENT_ROLES);
    expect(route?.canActivate).toHaveLength(1);
  });

  it('montre le chargement, puis une ligne par type attendu avec son nom et son matricule', async () => {
    await render();
    expect(text()).toContain('Chargement du dossier…');
    await answer([driverDocument()]);

    expect(text('h1')).toBe('Dossier de Awa Démo');
    expect(text()).toContain('Matricule DEMO-CH-01');
    expect(all('tbody tr').map((line) => line.getAttribute('data-type'))).toEqual([
      'ID_CARD',
      'DRIVING_LICENSE',
      'PHOTO',
    ]);
    expect(text('tr[data-type="ID_CARD"]')).toContain('Aucune pièce');
    expect(all('tr[data-type="ID_CARD"] button').map((b) => b.textContent?.trim())).toEqual([
      'Ajouter',
    ]);
    expect(text('tr[data-type="DRIVING_LICENSE"]')).toContain('En vigueur');
    expect(text('tr[data-type="DRIVING_LICENSE"]')).toContain('09/01/2032');
    expect(text('tr[data-type="DRIVING_LICENSE"]')).toMatch(/01\/12\/2026 ?par Gestionnaire démo/);
    expect(
      all('tr[data-type="DRIVING_LICENSE"] button')[0]
        .getAttribute('aria-label')
        ?.replace(/\s/g, ' '),
    ).toBe('Consulter : Permis de conduire');
    // Choix 5 : le numéro de pièce n'est pas dans la liste.
    expect(text()).not.toContain('DEMO-PERMIS-0042');
    expect(text()).not.toContain('Expire bientôt');
  });

  it('signale un permis expiré, avec libellé et bandeau', async () => {
    await render();
    await answer([driverDocument({ expiresOn: '2026-12-18' })]);
    expect(text('tr[data-type="DRIVING_LICENSE"]')).toContain('Expiré');
    expect(text('tr[data-type="DRIVING_LICENSE"]')).toMatch(/depuis 10.jours/);
    expect(text('[data-testid="license-expired"]')).toBe(
      'Le permis de conduire a expiré le 18/12/2026Pour un permis renouvelé, ajoutez la nouvelle pièce.',
    );
    const icon = all('[data-testid="license-expired"] svg')[0];
    expect(icon.getAttribute('aria-hidden')).toBe('true');
  });

  it('replie les pièces remplacées', async () => {
    await render();
    await answer([driverDocument(), driverDocument({ id: 'ancien', status: 'REPLACED' })]);
    const toggle = all<HTMLButtonElement>('[data-testid="toggle-replaced"]')[0];
    expect(toggle.getAttribute('aria-expanded')).toBe('false');
    expect(all('[data-testid="replaced-table"]')).toHaveLength(0);

    toggle.click();
    await fixture.whenStable();
    expect(toggle.getAttribute('aria-expanded')).toBe('true');
    expect(text('[data-testid="replaced-table"]')).toContain('Remplacée');
  });

  it('montre un dossier vide', async () => {
    await render();
    await answer([]);
    expect(text('[data-testid="file-empty"]')).toContain('Aucune pièce dans ce dossier');
    expect(all('table')).toHaveLength(0);
  });

  it('après un 403, n’affiche ni pièce ni nom du chauffeur, sans nouvel essai', async () => {
    await render();
    await fail(403, 'FORBIDDEN');
    expect(text()).toContain('Accès refusé');
    expect(text()).not.toContain('Awa');
    expect(text()).not.toContain('DEMO-CH-01');
    expect(text()).not.toContain('Réessayer');
    expectBackHome(fixture.nativeElement);
  });

  it('propose de se reconnecter après un 401', async () => {
    await render();
    await fail(401, 'UNAUTHENTICATED');
    expect(text()).not.toContain('Awa');
    all<HTMLButtonElement>('[data-testid="file-error-state"] button')[0].click();
    expect(auth.login).toHaveBeenCalled();
  });

  it('propose de réessayer après une erreur du serveur', async () => {
    await render();
    await fail(500, 'INTERNAL_ERROR');
    expect(text()).toContain('Erreur du serveur. Réessayez dans un instant.');
    all<HTMLButtonElement>('[data-testid="file-error-state"] button')[0].click();
    http.expectOne(DOCUMENTS).flush({ items: [driverDocument()], nextCursor: null });
    await fixture.whenStable();
    expect(all('tbody tr')).toHaveLength(3);
  });

  it('affiche le dossier sans nom si la liste des chauffeurs échoue', async () => {
    await render();
    http.expectOne(DRIVERS).flush(null, { status: 500, statusText: 'erreur' });
    http.expectOne(DOCUMENTS).flush({ items: [driverDocument()], nextCursor: null });
    await fixture.whenStable();
    expect(text('h1')).toBe('Dossier du chauffeur');
  });

  it('ouvre la fiche d’une pièce, et un 403 à la lecture efface le dossier', async () => {
    await render();
    await answer([driverDocument()]);
    all<HTMLButtonElement>('tr[data-type="DRIVING_LICENSE"] button')[0].click();
    await fixture.whenStable();
    expect(all('fj-drawer')).toHaveLength(1);

    http
      .expectOne('/api/v1/drivers/d-1/documents/doc-permis')
      .flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'refus' });
    await fixture.whenStable();
    expect(all('fj-drawer')).toHaveLength(0);
    expect(all('table')).toHaveLength(0);
    expect(text()).not.toContain('Awa');
  });
  it('« Actualiser le dossier » ferme la fiche disparue et relit le dossier', async () => {
    await render();
    await answer([driverDocument()]);
    all<HTMLButtonElement>('tr[data-type="DRIVING_LICENSE"] button')[0].click();
    await fixture.whenStable();
    http
      .expectOne('/api/v1/drivers/d-1/documents/doc-permis')
      .flush(problem(404, 'RESOURCE_NOT_FOUND'), { status: 404, statusText: 'absente' });
    await fixture.whenStable();

    const refresh = all<HTMLButtonElement>('[data-doc-refresh]')[0];
    expect(refresh.textContent?.trim()).toBe('Actualiser le dossier');
    refresh.click();
    http.expectOne(DOCUMENTS).flush({ items: [], nextCursor: null });
    await fixture.whenStable();

    expect(all('fj-drawer')).toHaveLength(0);
    expect(text('[data-testid="file-empty"]')).toContain('Aucune pièce dans ce dossier');
  });

  function click(selector: string): void {
    all<HTMLButtonElement>(selector)[0].click();
  }

  function rowButton(type: string, label: string): HTMLButtonElement {
    return all<HTMLButtonElement>(`tr[data-type="${type}"] button`).find(
      (item) => item.textContent?.trim() === label,
    )!;
  }

  it('guide dans un dossier vide, et la confirmation d’un ajout suit la relecture', async () => {
    await render();
    await answer([]);
    expect(text('[data-testid="file-empty"]')).toContain(
      'Ajoutez la pièce d’identité, le permis de conduire avec sa date d’expiration et une photo.',
    );

    click('[data-testid="add-document"]');
    await fixture.whenStable();
    const input = all<HTMLInputElement>('[data-testid="file-input"]')[0];
    Object.defineProperty(input, 'files', {
      configurable: true,
      value: [new File(['x'], 'identite.jpg', { type: 'image/jpeg' })],
    });
    input.dispatchEvent(new Event('change'));
    click('fj-document-upload button[type="submit"]');
    http
      .expectOne('/api/v1/drivers/d-1/documents')
      .flush(driverDocument({ id: 'new', type: 'ID_CARD' }), { status: 201, statusText: 'créée' });
    http.expectOne(DOCUMENTS).flush({
      items: [driverDocument({ id: 'new', type: 'ID_CARD' })],
      nextCursor: null,
    });
    await fixture.whenStable();

    expect(all('fj-drawer')).toHaveLength(0);
    expect(text('[data-testid="file-notice"]')).toBe(
      'Pièce enregistrée. La pièce d’identité est ajoutée au dossier.',
    );
    const notice = all('[data-testid="file-notice"]')[0];
    expect(text(`#${notice.getAttribute('aria-labelledby')}`)).toContain('Pièce enregistrée.');
  });

  it.each([
    [403, 'FORBIDDEN'],
    [401, 'UNAUTHENTICATED'],
  ])(
    'un %i pendant l’ajout ferme le volet, efface pièces et nom, sans nouvelle requête',
    async (status, code) => {
      await render();
      await answer([driverDocument()]);
      click('[data-testid="add-document"]');
      await fixture.whenStable();
      const input = all<HTMLInputElement>('[data-testid="file-input"]')[0];
      Object.defineProperty(input, 'files', {
        configurable: true,
        value: [new File(['x'], 'permis.jpg', { type: 'image/jpeg' })],
      });
      input.dispatchEvent(new Event('change'));
      const expiry = all<HTMLInputElement>('#upload-expires')[0];
      expiry.value = '08/01/2032';
      expiry.dispatchEvent(new Event('input'));
      click('fj-document-upload button[type="submit"]');
      http
        .expectOne('/api/v1/drivers/d-1/documents')
        .flush(problem(status, code), { status, statusText: code });
      await fixture.whenStable();

      expect(all('fj-drawer')).toHaveLength(0);
      expect(all('table')).toHaveLength(0);
      expect(all('[data-testid="file-error-state"]')).toHaveLength(1);
      expect(text()).not.toContain('Awa');
      expect(text()).not.toContain('DEMO-CH-01');
      expect(text()).not.toContain('Permis de conduire');
      http.expectNone(() => true);
    },
  );

  it('ne propose pas de modifier la photo ni une pièce remplacée', async () => {
    await render();
    await answer([
      driverDocument({ id: 'photo', type: 'PHOTO' }),
      driverDocument({ id: 'ancien', status: 'REPLACED' }),
    ]);
    click('[data-testid="toggle-replaced"]');
    await fixture.whenStable();
    const labels = (selector: string) => all(selector).map((item) => item.textContent?.trim());
    expect(labels('tr[data-type="PHOTO"] button')).toEqual(['Consulter', 'Supprimer']);
    expect(labels('[data-testid="replaced-table"] button')).toEqual(['Consulter', 'Supprimer']);
  });

  it('confirme une suppression, puis relit le dossier', async () => {
    await render();
    await answer([driverDocument()]);
    rowButton('DRIVING_LICENSE', 'Supprimer').click();
    await fixture.whenStable();
    click('[data-testid="delete-confirm"]');
    http
      .expectOne('/api/v1/drivers/d-1/documents/doc-permis')
      .flush(null, { status: 204, statusText: 'supprimée' });
    http.expectOne(DOCUMENTS).flush({ items: [], nextCursor: null });
    await fixture.whenStable();

    expect(all('fj-drawer')).toHaveLength(0);
    expect(text('[data-testid="file-notice"]')).toBe(
      'Pièce supprimée. Le permis de conduire et son fichier sont effacés.',
    );
  });

  const PIECE = '/api/v1/drivers/d-1/documents/doc-permis';

  async function startDelete(): Promise<void> {
    await render();
    await answer([driverDocument()]);
    rowButton('DRIVING_LICENSE', 'Supprimer').click();
    await fixture.whenStable();
    click('[data-testid="delete-confirm"]');
  }

  async function startEdit(): Promise<void> {
    await render();
    await answer([driverDocument()]);
    rowButton('DRIVING_LICENSE', 'Modifier').click();
    await fixture.whenStable();
    http.expectOne(PIECE).flush(driverDocument());
    await fixture.whenStable();
    const number = all<HTMLInputElement>('#edit-number')[0];
    number.value = 'DEMO-PERMIS-0170';
    number.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    click('fj-document-edit button[type="submit"]');
  }

  it('confirme une modification après la relecture, confirmation nommée', async () => {
    await startEdit();
    http.expectOne(PIECE).flush(driverDocument({ documentNumber: 'DEMO-PERMIS-0170' }));
    http.expectOne(DOCUMENTS).flush({ items: [driverDocument()], nextCursor: null });
    await fixture.whenStable();

    expect(all('fj-drawer')).toHaveLength(0);
    const notice = all('[data-testid="file-notice"]')[0];
    expect(text(`#${notice.getAttribute('aria-labelledby')}`)).toBe(
      'Pièce modifiée. Les informations du permis de conduire sont à jour.',
    );
  });

  it('modification appliquée mais réponse perdue : la nouvelle saisie part de la pièce relue', async () => {
    const applied = driverDocument({ documentNumber: 'DEMO-PERMIS-0170' });
    await startEdit();
    http.expectOne(PIECE).error(new ProgressEvent('error'));
    await fixture.whenStable();
    expect(all<HTMLInputElement>('#edit-number')[0].readOnly).toBe(true);

    click('[data-testid="edit-refresh"]');
    http.expectOne(DOCUMENTS).flush({ items: [applied], nextCursor: null });
    await fixture.whenStable();
    rowButton('DRIVING_LICENSE', 'Modifier').click();
    await fixture.whenStable();
    http.expectOne(PIECE).flush(applied);
    await fixture.whenStable();

    // Le gestionnaire remet l'ancien numéro et change une date : les deux champs partent.
    for (const [selector, value] of [
      ['#edit-number', 'DEMO-PERMIS-0042'],
      ['#edit-expires', '09/01/2033'],
    ]) {
      const input = all<HTMLInputElement>(selector)[0];
      input.value = value;
      input.dispatchEvent(new Event('input'));
    }
    await fixture.whenStable();
    click('fj-document-edit button[type="submit"]');
    const request = http.expectOne(PIECE);
    expect(request.request.body).toEqual({
      documentNumber: 'DEMO-PERMIS-0042',
      expiresOn: '2033-01-09',
    });
    request.flush(driverDocument({ expiresOn: '2033-01-09' }));
    http.expectOne(DOCUMENTS).flush({ items: [driverDocument()], nextCursor: null });
  });

  it.each([
    ['la modification', startEdit, 403, 'FORBIDDEN'],
    ['la modification', startEdit, 401, 'UNAUTHENTICATED'],
    ['la suppression', startDelete, 403, 'FORBIDDEN'],
    ['la suppression', startDelete, 401, 'UNAUTHENTICATED'],
  ])(
    'un refus pendant %s ferme le volet et efface pièces et nom (%#)',
    async (_, start, status, code) => {
      await start();
      http.expectOne(PIECE).flush(problem(status, code), { status, statusText: code });
      await fixture.whenStable();

      expect(all('fj-drawer')).toHaveLength(0);
      expect(all('table')).toHaveLength(0);
      expect(text()).not.toContain('Awa');
      expect(text()).not.toContain('DEMO-CH-01');
      http.expectNone(() => true);
    },
  );

  it('fermé sans réseau après un résultat inconnu, garde le dossier et le relit au retour', async () => {
    await startDelete();
    http.expectOne(PIECE).error(new ProgressEvent('error'));
    window.dispatchEvent(new Event('offline'));
    await fixture.whenStable();
    click('fj-drawer .drawer-head button');
    await fixture.whenStable();

    http.expectNone(DOCUMENTS);
    expect(all('fj-drawer')).toHaveLength(0);
    expect(all('tbody tr')).toHaveLength(3);
    expect(all('[data-testid="file-offline"]')).toHaveLength(1);

    window.dispatchEvent(new Event('online'));
    http.expectOne(DOCUMENTS).flush({ items: [], nextCursor: null });
    await fixture.whenStable();
    expect(all('[data-testid="file-empty"]')).toHaveLength(1);
  });

  it('au retour du réseau, ne relit pas le dossier tant que le volet est ouvert', async () => {
    await startDelete();
    http.expectOne(PIECE).error(new ProgressEvent('error'));
    window.dispatchEvent(new Event('offline'));
    await fixture.whenStable();
    window.dispatchEvent(new Event('online'));
    await fixture.whenStable();
    http.expectNone(DOCUMENTS);
    expect(all('fj-drawer')).toHaveLength(1);
  });

  it('passe de la fiche à la modification sans relire la pièce', async () => {
    await render();
    await answer([driverDocument()]);
    rowButton('DRIVING_LICENSE', 'Consulter').click();
    await fixture.whenStable();
    http.expectOne('/api/v1/drivers/d-1/documents/doc-permis').flush(driverDocument());
    await fixture.whenStable();
    click('[data-doc-edit]');
    await fixture.whenStable();

    expect(all<HTMLInputElement>('#edit-number')[0].value).toBe('DEMO-PERMIS-0042');
  });

  it('sans réseau, garde le dossier avec un avertissement et désactive les envois', async () => {
    await render();
    await answer([driverDocument()]);
    window.dispatchEvent(new Event('offline'));
    await fixture.whenStable();

    expect(text('[data-testid="file-offline"]')).toContain(
      'Le dossier affiché peut ne plus être à jour.',
    );
    expect(all<HTMLButtonElement>('[data-testid="add-document"]')[0].disabled).toBe(true);
    expect(rowButton('ID_CARD', 'Ajouter').disabled).toBe(true);

    window.dispatchEvent(new Event('online'));
    await fixture.whenStable();
    expect(all('[data-testid="file-offline"]')).toHaveLength(0);
  });
});
