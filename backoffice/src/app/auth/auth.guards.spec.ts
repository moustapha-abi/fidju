import { computed, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import {
  ActivatedRouteSnapshot,
  provideRouter,
  RouterStateSnapshot,
  UrlTree,
} from '@angular/router';

import { ACCESS_DENIED_PATH, authGuard, roleGuard } from './auth.guards';
import { AuthService, AuthStatus } from './auth.service';
import { BackofficeRole } from './roles';

describe('Gardes de navigation', () => {
  const status = signal<AuthStatus>('authenticated');
  const roles = signal<readonly BackofficeRole[]>([]);
  const login = vi.fn();

  beforeEach(() => {
    status.set('authenticated');
    roles.set([]);
    login.mockReset();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        {
          provide: AuthService,
          useValue: {
            status,
            login,
            hasBackofficeRole: computed(() => roles().length > 0),
            hasAnyRole: (wanted: readonly BackofficeRole[]) =>
              wanted.some((role) => roles().includes(role)),
          },
        },
      ],
    });
  });

  function runAuthGuard(url: string) {
    return TestBed.runInInjectionContext(() =>
      authGuard({} as ActivatedRouteSnapshot, { url } as RouterStateSnapshot),
    );
  }

  function runRoleGuard(routeRoles?: readonly BackofficeRole[]) {
    const route = { data: routeRoles ? { roles: routeRoles } : {} } as ActivatedRouteSnapshot;
    return TestBed.runInInjectionContext(() => roleGuard(route, {} as RouterStateSnapshot));
  }

  function deniedUrl(result: unknown): string | null {
    return result instanceof UrlTree ? result.toString() : null;
  }

  it('laisse passer une session ouverte', () => {
    expect(runAuthGuard('/caisse')).toBe(true);
    expect(login).not.toHaveBeenCalled();
  });

  it('lance la connexion sans session, avec retour sur la page demandée', () => {
    status.set('unauthenticated');

    expect(runAuthGuard('/caisse')).toBe(false);
    expect(login).toHaveBeenCalledWith('/caisse');
  });

  it('ne relance rien après un échec ou une expiration', () => {
    for (const state of ['error', 'expired', 'pending', 'redirecting'] as const) {
      status.set(state);
      expect(runAuthGuard('/')).toBe(false);
    }
    expect(login).not.toHaveBeenCalled();
  });

  it('ouvre la page aux rôles prévus', () => {
    roles.set(['FLEET_MANAGER']);

    expect(runRoleGuard(['FLEET_MANAGER', 'ADMIN'])).toBe(true);
  });

  it('renvoie vers « Accès refusé » une page réservée à d’autres rôles', () => {
    roles.set(['OPERATOR']);

    expect(deniedUrl(runRoleGuard(['FLEET_MANAGER', 'ADMIN']))).toBe(`/${ACCESS_DENIED_PATH}`);
  });

  it('renvoie vers « Accès refusé » un compte sans rôle du back-office', () => {
    expect(deniedUrl(runRoleGuard())).toBe(`/${ACCESS_DENIED_PATH}`);
    expect(deniedUrl(runRoleGuard(['OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN']))).toBe(
      `/${ACCESS_DENIED_PATH}`,
    );
  });
});
