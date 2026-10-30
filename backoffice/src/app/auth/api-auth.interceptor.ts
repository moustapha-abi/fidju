import { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { switchMap } from 'rxjs';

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

/** Ajoute `Authorization: Bearer <jeton d'accès>` aux seules requêtes /api/ de même origine. */
export const apiAuthInterceptor: HttpInterceptorFn = (request, next) => {
  const { origin } = inject(APP_LOCATION);
  if (!isSameOriginApiRequest(request.url, origin)) {
    return next(request);
  }
  return inject(AuthService)
    .accessToken()
    .pipe(
      switchMap((token) =>
        next(token ? request.clone({ setHeaders: { Authorization: `Bearer ${token}` } }) : request),
      ),
    );
};
