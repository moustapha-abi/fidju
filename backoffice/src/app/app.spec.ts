import { Location } from '@angular/common';
import { TestBed } from '@angular/core/testing';
import { Title } from '@angular/platform-browser';
import { provideRouter, Router, TitleStrategy, withComponentInputBinding } from '@angular/router';

import { App } from './app';
import { routes } from './app.routes';
import { provideI18n } from './i18n/i18n';
import { TranslatedTitleStrategy } from './i18n/translated-title-strategy';
import { NAVIGATION } from './layout/navigation';

describe('App', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [App],
      providers: [
        provideRouter(routes, withComponentInputBinding()),
        { provide: TitleStrategy, useExisting: TranslatedTitleStrategy },
        provideI18n(),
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

  it('affiche les sept entrées du menu de la maquette 5, traduites en français', async () => {
    const root = await render('/');
    const labels = Array.from(root.querySelectorAll('nav .nav-link')).map((link) =>
      link.textContent?.trim(),
    );

    expect(labels).toEqual([
      'Flotte en direct',
      'Courses',
      'Chauffeurs et services',
      'Caisse',
      'Véhicules et tablettes',
      'Tarifs et zones',
      'Support',
    ]);
    expect(root.querySelector('nav')?.getAttribute('aria-label')).toBe('Menu principal');
  });

  it('ouvre la flotte en direct par défaut et marque l’entrée active', async () => {
    const root = await render('/');

    expect(TestBed.inject(Location).path()).toBe('/flotte');
    expect(root.querySelector('h1')?.textContent?.trim()).toBe('Flotte en direct');
    const active = root.querySelector('nav [aria-current="page"]');
    expect(active?.textContent?.trim()).toBe('Flotte en direct');
  });

  it('affiche une page « à venir » pour chaque entrée et met à jour le titre de l’onglet', async () => {
    const root = await render('/caisse');

    expect(root.querySelector('h1')?.textContent?.trim()).toBe('Caisse');
    expect(root.querySelector('.badge')?.textContent?.trim()).toBe('À venir');
    expect(TestBed.inject(Title).getTitle()).toBe('Caisse · FIDJU');
  });

  it('renvoie une adresse inconnue vers la flotte en direct', async () => {
    await render('/inconnue');

    expect(TestBed.inject(Location).path()).toBe('/flotte');
  });

  it('donne une route à chaque entrée du menu', () => {
    const paths = routes.map((route) => route.path);
    for (const item of NAVIGATION) {
      expect(paths).toContain(item.path);
    }
  });
});
