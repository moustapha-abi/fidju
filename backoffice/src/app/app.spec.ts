import { Location } from '@angular/common';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Title } from '@angular/platform-browser';
import { provideRouter, Router, TitleStrategy, withComponentInputBinding } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../testing/fake-auth';
import { FakeRealtimeService } from '../testing/fake-realtime';
import { FakeFleetMap } from '../testing/tracking-fixtures';
import { App } from './app';
import { routes } from './app.routes';
import { BackofficeRole } from './auth/roles';
import { provideI18n } from './i18n/i18n';
import { TranslatedTitleStrategy } from './i18n/translated-title-strategy';
import { NAVIGATION } from './layout/navigation';
import { FLEET_MAP_FACTORY } from './pages/live-fleet/fleet-map-adapter';
import { KnownRides } from './pages/rides/ride-feed';
import { RealtimeService } from './realtime/realtime.service';

describe('App', () => {
  let auth: FakeAuthService;

  beforeEach(async () => {
    auth = new FakeAuthService(['ADMIN', 'SUPPORT', 'OPERATOR', 'FLEET_MANAGER']);
    await TestBed.configureTestingModule({
      imports: [App],
      providers: [
        provideRouter(routes, withComponentInputBinding()),
        { provide: TitleStrategy, useExisting: TranslatedTitleStrategy },
        provideI18n(),
        provideFakeAuth(auth),
        // « Flotte en direct », page d'accueil, lit l'API, s'abonne aux positions et ouvre une
        // carte : ni réseau, ni WebSocket, ni WebGL.
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: FLEET_MAP_FACTORY, useValue: new FakeFleetMap().factory() },
        { provide: RealtimeService, useValue: new FakeRealtimeService() },
      ],
    }).compileComponents();
  });

  async function render(url: string) {
    const fixture = TestBed.createComponent(App);
    await TestBed.inject(Router).navigateByUrl(url);
    await fixture.whenStable();
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  function navLabels(root: HTMLElement) {
    return Array.from(root.querySelectorAll('nav .nav-link')).map((link) =>
      link.textContent?.trim(),
    );
  }

  it('affiche les sept entrées du menu de la maquette 5, plus « Demandes sans chauffeur » et « Comptes », à un compte qui a tous les rôles', async () => {
    const root = await render('/');

    expect(navLabels(root)).toEqual([
      'Flotte en direct',
      'Demandes sans chauffeur',
      'Courses',
      'Chauffeurs et services',
      'Caisse',
      'Véhicules et tablettes',
      'Tarifs et zones',
      'Codes promotionnels',
      "Réglages d'attribution",
      'Paramètres de paiement',
      "Paramètres d'escalade des alertes",
      'Paramètres de suivi',
      'Paramètres des chauffeurs',
      'Support',
      'Comptes',
    ]);
    expect(root.querySelector('nav')?.getAttribute('aria-label')).toBe('Menu principal');
  });

  it.each<[BackofficeRole, string[]]>([
    [
      'OPERATOR',
      [
        'Flotte en direct',
        'Demandes sans chauffeur',
        'Courses',
        'Chauffeurs et services',
        'Véhicules et tablettes',
        'Tarifs et zones',
        "Réglages d'attribution",
        'Paramètres de paiement',
        "Paramètres d'escalade des alertes",
      ],
    ],
    [
      'FLEET_MANAGER',
      [
        'Flotte en direct',
        'Courses',
        'Chauffeurs et services',
        'Caisse',
        'Véhicules et tablettes',
        'Tarifs et zones',
        'Paramètres de paiement',
        'Paramètres de suivi',
        'Paramètres des chauffeurs',
      ],
    ],
    [
      'SUPPORT',
      [
        'Flotte en direct',
        'Courses',
        'Véhicules et tablettes',
        'Tarifs et zones',
        'Paramètres de paiement',
        'Support',
      ],
    ],
    [
      'ADMIN',
      [
        'Flotte en direct',
        'Chauffeurs et services',
        'Caisse',
        'Véhicules et tablettes',
        'Tarifs et zones',
        'Codes promotionnels',
        "Réglages d'attribution",
        'Paramètres de paiement',
        "Paramètres d'escalade des alertes",
        'Paramètres de suivi',
        'Paramètres des chauffeurs',
        'Support',
        'Comptes',
      ],
    ],
  ])('n’affiche au rôle %s que ses entrées', async (role, expected) => {
    auth.signIn([role]);
    const root = await render('/');

    expect(navLabels(root)).toEqual(expected);
  });

  it.each<BackofficeRole>(['OPERATOR', 'FLEET_MANAGER', 'SUPPORT'])(
    'refuse les codes promotionnels au rôle %s, sans lire l’API',
    async (role) => {
      auth.signIn([role]);
      await render('/codes-promotionnels');

      expect(TestBed.inject(Router).url).toBe('/acces-refuse');
      TestBed.inject(HttpTestingController).expectNone((request) =>
        request.url.includes('/promo-codes'),
      );
    },
  );

  function expectLogo(logo: HTMLImageElement | null) {
    expect(logo).not.toBeNull();
    expect(logo?.getAttribute('src')).toBe('images/logo-fidju-entete.webp');
    expect(logo?.getAttribute('srcset')).toBe(
      'images/logo-fidju-entete.webp 1x, images/logo-fidju-entete-2x.webp 2x',
    );
    expect(logo?.getAttribute('alt')).toBe('FIDJU');
    expect(logo?.getAttribute('width')).toBe('166');
    expect(logo?.getAttribute('height')).toBe('40');
  }

  it('affiche le logo du client sur une plaque blanche dans le menu, pas un texte', async () => {
    const root = await render('/');
    const brand = root.querySelector('.sidebar .brand') as HTMLElement;

    expectLogo(brand.querySelector('.brand-plate > img'));
    expect(brand.querySelector('.brand-name')).toBeNull();
    expect(brand.querySelector('.brand-area')?.textContent?.trim()).toBe('Back-office');
    expect(brand.querySelector('.brand-plate .brand-area')).toBeNull();
  });

  it('affiche le nom, les rôles et le bouton de déconnexion dans l’en-tête', async () => {
    auth.signIn(['FLEET_MANAGER', 'ADMIN'], 'Awa Diatta');
    const root = await render('/');
    const header = root.querySelector('header.topbar') as HTMLElement;

    expect(header.querySelector('.user-name')?.textContent?.trim()).toBe('Awa Diatta');
    expect(header.querySelector('.avatar')?.textContent?.trim()).toBe('AD');
    expect(
      Array.from(header.querySelectorAll('.user-roles li')).map((li) => li.textContent?.trim()),
    ).toEqual(['Gestionnaire de flotte', 'Administrateur']);

    const logout = header.querySelector('button') as HTMLButtonElement;
    expect(logout.textContent?.trim()).toBe('Se déconnecter');
    logout.click();
    expect(auth.logout).toHaveBeenCalledOnce();
  });

  it('ouvre la flotte en direct par défaut et marque l’entrée active', async () => {
    const root = await render('/');

    expect(TestBed.inject(Location).path()).toBe('/flotte');
    expect(root.querySelector('main h1')?.textContent?.trim()).toBe('Flotte en direct');
    const active = root.querySelector('nav [aria-current="page"]');
    expect(active?.textContent?.trim()).toBe('Flotte en direct');
  });

  it('affiche une page « à venir » et met à jour le titre de l’onglet', async () => {
    const root = await render('/support');

    expect(root.querySelector('main h1')?.textContent?.trim()).toBe('Support');
    expect(root.querySelector('.badge')?.textContent?.trim()).toBe('À venir');
    expect(TestBed.inject(Title).getTitle()).toBe('Support · FIDJU');
  });

  it('renvoie une adresse inconnue vers la flotte en direct', async () => {
    await render('/inconnue');

    expect(TestBed.inject(Location).path()).toBe('/flotte');
  });

  it('refuse une page réservée à d’autres rôles', async () => {
    auth.signIn(['OPERATOR']);
    const root = await render('/caisse');

    expect(TestBed.inject(Location).path()).toBe('/acces-refuse');
    expect(root.querySelector('main h1')?.textContent?.trim()).toBe('Accès refusé');
    expect(root.querySelector('.denied')?.textContent).toContain(
      "Votre compte n'a pas accès à cet écran.",
    );
  });

  it('affiche « Accès refusé » à un compte sans rôle du back-office, sans menu', async () => {
    auth.signIn([], 'Passager Test');
    const root = await render('/');

    expect(TestBed.inject(Location).path()).toBe('/acces-refuse');
    expect(navLabels(root)).toEqual([]);
    expect(root.querySelector('.user-roles')?.textContent?.trim()).toBe(
      'Aucun rôle du back-office',
    );
    const denied = root.querySelector('.denied') as HTMLElement;
    expect(denied.textContent).toContain('aucun rôle du back-office');
    (denied.querySelector('button') as HTMLButtonElement).click();
    expect(auth.logout).toHaveBeenCalledOnce();
  });

  it('lance la connexion Keycloak sans session, sans afficher la coquille', async () => {
    auth.status.set('unauthenticated');
    const root = await render('/vehicules-tablettes');

    expect(auth.login).toHaveBeenCalledWith('/vehicules-tablettes');
    expect(root.querySelector('nav')).toBeNull();
    expect(root.querySelector('.status-card')).not.toBeNull();
    expectLogo(root.querySelector('.status-card > img'));
    expect(root.querySelector('.status-card .brand-name')).toBeNull();
  });

  it('annonce la déconnexion locale et propose de se reconnecter', async () => {
    auth.status.set('unauthenticated');
    const fixture = TestBed.createComponent(App);
    fixture.detectChanges();
    const root = fixture.nativeElement as HTMLElement;

    expect(root.querySelector('h1')?.textContent?.trim()).toBe('Vous êtes déconnecté');
    (root.querySelector('.status-card button') as HTMLButtonElement).click();
    expect(auth.login).toHaveBeenCalledOnce();
  });

  it('dit que la déconnexion vient de l’inactivité, sur le même écran « déconnecté »', async () => {
    auth.status.set('unauthenticated');
    auth.signedOutForInactivity.set(true);
    const fixture = TestBed.createComponent(App);
    fixture.detectChanges();
    const root = fixture.nativeElement as HTMLElement;

    expect(root.querySelector('h1')?.textContent?.trim()).toBe('Vous êtes déconnecté');
    expect(root.querySelector('.status-text')?.textContent).toContain(
      'après 30 minutes sans activité',
    );
    expect(root.querySelector('.status-text')?.textContent).toContain(
      "saisies en cours n'ont pas été conservées",
    );
    expect(root.querySelector('nav')).toBeNull();
  });

  it('propose de réessayer après un échec de connexion', async () => {
    auth.status.set('error');
    const root = await render('/');

    expect(root.querySelector('h1')?.textContent?.trim()).toBe("La connexion n'a pas abouti");
    expect(auth.login).not.toHaveBeenCalled();
    (root.querySelector('.status-card button') as HTMLButtonElement).click();
    expect(auth.login).toHaveBeenCalledOnce();
  });

  it('propose de se reconnecter quand la session a expiré, avec retour sur la page', async () => {
    const fixture = TestBed.createComponent(App);
    await TestBed.inject(Router).navigateByUrl('/flotte');
    await fixture.whenStable();

    auth.status.set('expired');
    fixture.detectChanges();
    const root = fixture.nativeElement as HTMLElement;

    expect(root.querySelector('nav')).toBeNull();
    expect(root.querySelector('h1')?.textContent?.trim()).toBe('Votre session a expiré');
    (root.querySelector('.status-card button') as HTMLButtonElement).click();
    expect(auth.login).toHaveBeenCalledWith('/flotte');
  });

  it('affiche « Compte désactivé » sans redirection, et ne se reconnecte qu’au clic', async () => {
    const fixture = TestBed.createComponent(App);
    await TestBed.inject(Router).navigateByUrl('/flotte');
    await fixture.whenStable();

    auth.status.set('disabled');
    fixture.detectChanges();
    const root = fixture.nativeElement as HTMLElement;

    expect(root.querySelector('nav')).toBeNull();
    expect(root.querySelector('h1')?.textContent?.trim()).toBe('Compte désactivé');
    expect(root.querySelector('.status-text')?.textContent?.trim()).toBe(
      'Votre compte est désactivé. Prévenez un administrateur de FIDJU.',
    );
    expect(auth.login).not.toHaveBeenCalled();
    (root.querySelector('.status-card button') as HTMLButtonElement).click();
    expect(auth.login).toHaveBeenCalledWith('/flotte');
  });

  for (const status of ['expired', 'signingOut', 'unauthenticated'] as const) {
    it(`ferme la page « Courses » et vide sa mémoire des courses (statut ${status})`, async () => {
      TestBed.overrideProvider(RealtimeService, { useValue: new FakeRealtimeService() });
      const clear = vi.spyOn(KnownRides.prototype, 'clear');
      const fixture = TestBed.createComponent(App);
      await TestBed.inject(Router).navigateByUrl('/courses');
      await fixture.whenStable();
      fixture.detectChanges();
      const root = fixture.nativeElement as HTMLElement;
      expect(root.querySelector('fj-rides')).not.toBeNull();
      TestBed.inject(HttpTestingController)
        .expectOne((r) => r.url === '/api/v1/rides')
        .flush({ items: [], nextCursor: null });

      // Expiration de la session, ou déconnexion (départ vers Keycloak, ou fin locale).
      auth.status.set(status);
      fixture.detectChanges();

      expect(root.querySelector('fj-rides')).toBeNull();
      expect(clear).toHaveBeenCalledOnce();
      clear.mockRestore();
    });
  }

  it('donne une route et des rôles à chaque entrée du menu', () => {
    const children = routes[0].children ?? [];
    for (const item of NAVIGATION) {
      const route = children.find((child) => child.path === item.path);
      expect(route).toBeDefined();
      expect(route?.data?.['roles']).toEqual(item.roles);
      expect(item.roles.length).toBeGreaterThan(0);
    }
  });
});
