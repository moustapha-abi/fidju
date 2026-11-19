import { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, switchMap, throwError } from 'rxjs';

import { toApiError } from '../api/problem';

import { APP_LOCATION } from './app-location';
import { AuthService } from './auth.service';

/**
 * Vrai pour une requête vers l'API du cœur sur la même origine que le back-office : même
 * schéma, même hôte, même port, chemin sous `/api/` après normalisation (`/api/../auth` n'en est
 * pas une). Les appels à Keycloak, aux tuiles de carte ou à tout autre hôte n'en sont pas.
 */
export function isSameOriginApiRequest(url: string, origin: string): boolean {
  let target: URL;
  try {
    target = new URL(url, `${origin}/`);
  } catch {
    return false;
  }
  return target.origin === origin && target.pathname.startsWith('/api/');
}

/**
 * Ajoute `Authorization: Bearer <jeton d'accès>` aux seules requêtes /api/ de même origine.
 * Un refus `403` de code `ACCOUNT_DISABLED` sur ces requêtes ferme la session comme la fermeture
 * temps réel du même code (`AuthService.markAccountDisabled`) ; l'erreur reste transmise à
 * l'appelant. Rien n'est écrit dans la console.
 */
export const apiAuthInterceptor: HttpInterceptorFn = (request, next) => {
  const { origin } = inject(APP_LOCATION);
  if (!isSameOriginApiRequest(request.url, origin)) {
    return next(request);
  }
  const auth = inject(AuthService);
  return auth.accessToken().pipe(
    switchMap((token) =>
      next(token ? request.clone({ setHeaders: { Authorization: `Bearer ${token}` } }) : request),
    ),
    catchError((error: unknown) => {
      const { status, code } = toApiError(error);
      if (status === 403 && code === 'ACCOUNT_DISABLED') {
        auth.markAccountDisabled();
      }
      return throwError(() => error);
    }),
  );
};
