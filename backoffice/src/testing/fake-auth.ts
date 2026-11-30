import { computed, Provider, signal } from '@angular/core';
import { of } from 'rxjs';

import { AuthService, AuthStatus, UserSession } from '../app/auth/auth.service';
import { BackofficeRole } from '../app/auth/roles';

/** Session simulée pour les tests des composants : aucun appel à Keycloak. */
export class FakeAuthService {
  readonly status = signal<AuthStatus>('authenticated');
  readonly session = signal<UserSession | null>(null);
  readonly signedOutForInactivity = signal(false);
  readonly roles = computed(() => this.session()?.roles ?? []);
  readonly hasBackofficeRole = computed(() => this.roles().length > 0);

  readonly login = vi.fn();
  readonly logout = vi.fn();
  readonly accessToken = vi.fn(() => of('jeton-de-test'));
  readonly renewAccessToken = vi.fn(() => of<string | null>('jeton-renouvele-de-test'));
  readonly signInAgain = vi.fn();
  readonly markAccountDisabled = vi.fn();

  constructor(roles: readonly BackofficeRole[] = ['ADMIN'], displayName = 'Awa Diatta') {
    this.signIn(roles, displayName);
  }

  signIn(roles: readonly BackofficeRole[], displayName = 'Awa Diatta'): void {
    this.session.set({ username: 'compte-test', displayName, roles });
    this.status.set('authenticated');
  }

  hasAnyRole(roles: readonly BackofficeRole[]): boolean {
    const own = this.roles();
    return roles.some((role) => own.includes(role));
  }
}

export function provideFakeAuth(fake: FakeAuthService): Provider {
  return { provide: AuthService, useValue: fake };
}
