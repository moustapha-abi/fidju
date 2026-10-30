import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { ApplicationInitStatus } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { AbstractSecurityStorage, StsConfigLoader } from 'angular-auth-oidc-client';
import { firstValueFrom } from 'rxjs';

import { APP_LOCATION } from './app-location';
import { provideBackofficeAuth } from './auth.providers';
import { AuthService } from './auth.service';
import { SplitSecurityStorage } from './split-security-storage';

describe('provideBackofficeAuth', () => {
  const initialize = vi.fn(() => Promise.resolve());

  beforeEach(() => {
    initialize.mockClear();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideBackofficeAuth(),
        { provide: APP_LOCATION, useValue: { origin: 'https://recette.fidju.sn', search: '' } },
        { provide: AuthService, useValue: { initialize } },
      ],
    });
  });

  it('remplace le stockage de session de la bibliothèque par le stockage en mémoire', () => {
    expect(TestBed.inject(AbstractSecurityStorage)).toBeInstanceOf(SplitSecurityStorage);
  });

  it('calcule la configuration à partir de l’origine de la page', async () => {
    const [config] = await firstValueFrom(TestBed.inject(StsConfigLoader).loadConfigs());

    expect(config.authority).toBe('https://recette.fidju.sn/auth/realms/fidju');
    expect(config.redirectUrl).toBe('https://recette.fidju.sn/');
  });

  it('vérifie la session avant la première navigation', async () => {
    await TestBed.inject(ApplicationInitStatus).donePromise;

    expect(initialize).toHaveBeenCalledOnce();
  });
});
