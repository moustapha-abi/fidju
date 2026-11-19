import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { provideI18n } from '../../i18n/i18n';
import { AccessDenied } from './access-denied';

describe('Accès refusé', () => {
  let fixture: ComponentFixture<AccessDenied>;
  let root: HTMLElement;

  async function render(roles: Parameters<FakeAuthService['signIn']>[0]): Promise<void> {
    TestBed.configureTestingModule({
      providers: [provideRouter([]), provideI18n(), provideFakeAuth(new FakeAuthService(roles))],
    });
    fixture = TestBed.createComponent(AccessDenied);
    root = fixture.nativeElement as HTMLElement;
    await fixture.whenStable();
  }

  it('compte avec rôle : « Retour à l’accueil » vers la flotte en direct', async () => {
    await render(['SUPPORT']);

    const link = root.querySelector('a.btn-primary') as HTMLAnchorElement;
    expect(link.textContent?.trim()).toBe("Retour à l'accueil");
    expect(link.getAttribute('href')).toBe('/flotte');
  });

  it('compte sans rôle : seule la déconnexion est proposée', async () => {
    await render([]);

    expect(root.querySelector('a')).toBeNull();
    expect(root.querySelector('button')?.textContent?.trim()).toBe('Se déconnecter');
  });
});
