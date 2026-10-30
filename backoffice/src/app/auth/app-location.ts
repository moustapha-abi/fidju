import { DOCUMENT } from '@angular/common';
import { inject, InjectionToken } from '@angular/core';

/**
 * Adresse de la page (origine, chemin, paramètres). Jeton injectable pour que les tests
 * simulent la recette ou le poste de développement sans toucher à `window.location`.
 */
export const APP_LOCATION = new InjectionToken<Pick<Location, 'origin' | 'search'>>(
  'APP_LOCATION',
  { providedIn: 'root', factory: () => inject(DOCUMENT).location },
);
