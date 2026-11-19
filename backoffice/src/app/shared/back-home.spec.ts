import { Component } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';

import { expectBackHome } from '../../testing/back-home';
import { provideI18n } from '../i18n/i18n';
import { BackHome } from './back-home';

@Component({ template: '' })
class Page {}

describe('Retour à l’accueil (fj-back-home)', () => {
  let fixture: ComponentFixture<BackHome>;
  let root: HTMLElement;

  beforeEach(async () => {
    TestBed.configureTestingModule({
      providers: [
        provideI18n(),
        provideRouter([
          { path: 'flotte', component: Page },
          { path: 'ailleurs', component: Page },
        ]),
      ],
    });
    fixture = TestBed.createComponent(BackHome);
    root = fixture.nativeElement as HTMLElement;
    await fixture.whenStable();
  });

  it('affiche « Retour à l’accueil » vers la flotte en direct, en bouton secondaire', () => {
    expectBackHome(root);
    const link = root.querySelector('a') as HTMLAnchorElement;
    expect(link.classList).toContain('btn');
    expect(link.classList).toContain('btn-secondary');
    expect(link.classList).not.toContain('btn-small');
  });

  it('prend la version compacte à la demande', async () => {
    fixture.componentRef.setInput('small', true);
    await fixture.whenStable();

    expect(root.querySelector('a')?.classList).toContain('btn-small');
  });

  it('ramène à l’accueil au clic', async () => {
    const router = TestBed.inject(Router);
    await router.navigateByUrl('/ailleurs');
    expect(router.url).toBe('/ailleurs');

    (root.querySelector('a') as HTMLAnchorElement).click();
    await fixture.whenStable();

    expect(router.url).toBe('/flotte');
  });
});
