import { EnvironmentProviders, inject, provideAppInitializer, Provider } from '@angular/core';
import {
  AbstractSecurityStorage,
  provideAuth,
  StsConfigLoader,
  StsConfigStaticLoader,
} from 'angular-auth-oidc-client';

import { APP_LOCATION } from './app-location';
import { buildOidcConfig } from './auth-config';
import { AuthService } from './auth.service';
import { SplitSecurityStorage } from './split-security-storage';

/**
 * Connexion OIDC du back-office : configuration calculée au démarrage à partir de l'origine de
 * la page, jetons en mémoire, vérification de la session avant la première navigation.
 * L'intercepteur `apiAuthInterceptor` est déclaré avec le client HTTP (`app.config.ts`).
 */
export function provideBackofficeAuth(): (Provider | EnvironmentProviders)[] {
  return [
    provideAuth({
      loader: {
        provide: StsConfigLoader,
        useFactory: () => new StsConfigStaticLoader(buildOidcConfig(inject(APP_LOCATION))),
      },
    }),
    // Remplace le stockage par défaut de la bibliothèque (sessionStorage) : jetons en mémoire.
    { provide: AbstractSecurityStorage, useClass: SplitSecurityStorage },
    provideAppInitializer(() => inject(AuthService).initialize()),
  ];
}
