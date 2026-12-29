import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';

import { AuthService } from './auth.service';
import { BackofficeRole } from './roles';

/** Segment de la page « Accès refusé ». */
export const ACCESS_DENIED_PATH = 'acces-refuse';

/**
 * Toutes les pages exigent une session. Sans session, départ vers Keycloak avec retour sur la
 * page demandée. Après un échec de connexion ou une session expirée, aucune redirection
 * automatique : la coquille affiche l'état et propose de se reconnecter.
 */
export const authGuard: CanActivateFn = (_route, state) => {
  const auth = inject(AuthService);
  switch (auth.status()) {
    case 'authenticated':
      return true;
    case 'unauthenticated':
      auth.login(state.url);
      return false;
    default:
      return false;
  }
};

/**
 * Rôles de la route (`data.roles`). Un compte sans aucun rôle du back-office, ou sans l'un des
 * rôles de la page, est conduit à « Accès refusé ». Une page `data.refusedByPage` s'ouvre à tout
 * rôle du back-office et affiche son propre refus, sans appeler l'API.
 */
export const roleGuard: CanActivateFn = (route) => {
  const auth = inject(AuthService);
  const roles = route.data['roles'] as readonly BackofficeRole[] | undefined;
  const refusedByPage = route.data['refusedByPage'] === true;
  if (auth.hasBackofficeRole() && (refusedByPage || !roles || auth.hasAnyRole(roles))) {
    return true;
  }
  return inject(Router).createUrlTree(['/', ACCESS_DENIED_PATH]);
};
