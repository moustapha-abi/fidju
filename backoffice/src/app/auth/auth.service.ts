import { Location } from '@angular/common';
import { computed, DestroyRef, inject, Injectable, signal } from '@angular/core';
import {
  EventTypes,
  LoginResponse,
  OidcSecurityService,
  PublicEventsService,
} from 'angular-auth-oidc-client';
import { catchError, filter, firstValueFrom, map, Observable, of, switchMap, take } from 'rxjs';

import { APP_LOCATION } from './app-location';
import { InactivityMonitor } from './inactivity-monitor';
import { backofficeRolesFromClaims, BackofficeRole } from './roles';
import { clearLoginTransients } from './split-security-storage';

/**
 * État de la session du back-office.
 * - `pending` : vérification au démarrage ;
 * - `redirecting` : départ vers la page de connexion Keycloak ;
 * - `signingOut` : départ vers Keycloak pour fermer la session ;
 * - `authenticated` : jetons valides en mémoire ;
 * - `unauthenticated` : aucune session, la garde lance la connexion ;
 * - `error` : retour de Keycloak refusé ou invalide, pas de nouvelle tentative automatique ;
 * - `expired` : renouvellement refusé par Keycloak, l'utilisateur se reconnecte d'un geste ;
 * - `disabled` : le cœur a fermé la session pour compte désactivé (`ACCOUNT_DISABLED`), jetons
 *   effacés ; état final, la connexion ne repart qu'au clic, pour ne jamais boucler si la
 *   désactivation est restée inachevée dans Keycloak.
 */
export type AuthStatus =
  | 'pending'
  | 'redirecting'
  | 'signingOut'
  | 'authenticated'
  | 'unauthenticated'
  | 'error'
  | 'expired'
  | 'disabled';

export interface UserSession {
  /** Identifiant de connexion Keycloak (`preferred_username`). */
  readonly username: string;
  /** Nom affiché dans l'en-tête. */
  readonly displayName: string;
  /** Rôles du back-office portés par le jeton d'accès. */
  readonly roles: readonly BackofficeRole[];
}

/** Adresse à rouvrir après le retour de Keycloak (chemin de l'application, jamais une URL). */
export const RETURN_URL_STORAGE_KEY = 'fidju.oidc.returnUrl';

@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly oidc = inject(OidcSecurityService);
  private readonly events = inject(PublicEventsService);
  private readonly location = inject(Location);
  private readonly appLocation = inject(APP_LOCATION);

  private readonly statusState = signal<AuthStatus>('pending');
  private readonly sessionState = signal<UserSession | null>(null);
  private readonly idleSignOutState = signal(false);
  private readonly inactivity = inject(InactivityMonitor);

  readonly status = this.statusState.asReadonly();
  readonly session = this.sessionState.asReadonly();
  /** La session s'est fermée après 30 minutes sans activité (texte propre de l'écran « déconnecté »). */
  readonly signedOutForInactivity = this.idleSignOutState.asReadonly();
  readonly roles = computed(() => this.sessionState()?.roles ?? []);
  /** Le compte porte au moins un rôle du back-office. */
  readonly hasBackofficeRole = computed(() => this.roles().length > 0);

  constructor() {
    const subscription = this.events
      .registerForEvents()
      .pipe(
        filter(
          (event) =>
            event.type === EventTypes.NewAuthenticationResult ||
            event.type === EventTypes.SilentRenewFailed,
        ),
      )
      .subscribe((event) => {
        if (event.type === EventTypes.SilentRenewFailed) {
          this.markExpired();
        } else if (this.statusState() === 'authenticated') {
          // Jetons renouvelés : rôles et nom relus dans les nouveaux jetons.
          void this.refreshSession();
        }
      });
    inject(DestroyRef).onDestroy(() => subscription.unsubscribe());
  }

  /**
   * Appelée une fois au démarrage, avant la première navigation : traite le retour de Keycloak
   * (code d'autorisation) s'il y en a un, puis rouvre la page demandée avant la connexion.
   */
  async initialize(): Promise<void> {
    const callback = isAuthorizationCallback(this.appLocation.search);
    const response = await firstValueFrom(
      this.oidc.checkAuth().pipe(catchError(() => of<LoginResponse | null>(null))),
    );

    if (response?.isAuthenticated) {
      await this.refreshSession();
      this.setStatus('authenticated');
      if (callback) {
        this.location.replaceState(this.takeReturnUrl());
      }
      return;
    }

    if (callback) {
      // Retour de Keycloak refusé (erreur, état ou jeton invalide) : rien de la tentative ne
      // reste dans le navigateur, et pas de nouvel essai automatique, pour ne jamais boucler
      // entre le back-office et Keycloak.
      this.endLocally();
      this.location.replaceState('/');
      this.setStatus('error');
      return;
    }
    this.setStatus('unauthenticated');
  }

  /** Part vers la page de connexion Keycloak (mot de passe et double facteur saisis là-bas). */
  login(returnUrl = '/'): void {
    storeReturnUrl(returnUrl);
    this.idleSignOutState.set(false);
    this.setStatus('redirecting');
    this.oidc.authorize();
  }

  /**
   * Ferme la session Keycloak puis revient au back-office, qui redemande la connexion. Sans
   * redirection possible (Keycloak n'annonce pas de fin de session, ou erreur), la session est
   * fermée dans le navigateur seulement et l'écran « Vous êtes déconnecté » s'affiche.
   */
  logout(): void {
    this.idleSignOutState.set(false);
    this.closeSession();
  }

  /**
   * Fermeture commune à `logout()` et à l'inactivité. Le repli `signOutLocally` ne joue que si la
   * bibliothèque de connexion échoue ou qu'aucune fin de session n'est annoncée.
   */
  private closeSession(): void {
    clearReturnUrl();
    this.setStatus('signingOut');
    let redirected = false;
    this.oidc
      .logoff(undefined, {
        urlHandler: (endSessionUrl) => {
          redirected = true;
          this.appLocation.assign(endSessionUrl);
        },
      })
      .subscribe({
        complete: () => {
          if (!redirected) {
            this.signOutLocally();
          }
        },
        error: () => this.signOutLocally(),
      });
  }

  /** Jeton d'accès courant, ou chaîne vide sans session. */
  accessToken(): Observable<string> {
    return this.oidc.getAccessToken().pipe(take(1));
  }

  /**
   * Renouvellement forcé : demande un nouveau jeton d'accès à Keycloak (jeton de rafraîchissement),
   * même si l'actuel n'a pas expiré (`TOKEN_EXPIRED` après un changement de rôles,
   * `docs/api/websocket.md`, section 5, étape 3). Émet le nouveau jeton, ou `null` si Keycloak
   * refuse (sessions révoquées) : l'ancien jeton n'est jamais renvoyé.
   */
  renewAccessToken(): Observable<string | null> {
    return this.accessToken().pipe(
      catchError(() => of('')),
      switchMap((current) =>
        this.oidc.forceRefreshSession().pipe(
          take(1),
          // Le même jeton qu'avant l'appel (renouvellement déjà en cours, bibliothèque qui rend
          // le jeton en mémoire) n'est pas un renouvellement : échec.
          map((response) => {
            const token = response?.isAuthenticated ? response.accessToken : '';
            return token && token !== current ? token : null;
          }),
          catchError(() => of(null)),
        ),
      ),
    );
  }

  /**
   * Compte désactivé (`ACCOUNT_DISABLED`, `docs/api/websocket.md`, section 5, étape 3) : jetons
   * effacés, puis état final affiché à l'utilisateur. Aucune redirection automatique : la connexion
   * ne repart qu'au clic (`login`).
   */
  markAccountDisabled(): void {
    if (this.statusState() === 'disabled') {
      // Plusieurs refus simultanés (appels REST, temps réel) : un seul passage à l'état final.
      return;
    }
    this.endLocally();
    this.sessionState.set(null);
    this.setStatus('disabled');
  }

  /**
   * Efface les jetons (accès, identité, rafraîchissement) et l'état de connexion du navigateur,
   * puis renvoie l'utilisateur à la page de connexion Keycloak. Sans adresse, la page courante
   * est rouverte après la connexion.
   */
  signInAgain(returnUrl?: string): void {
    this.endLocally();
    this.sessionState.set(null);
    this.login(returnUrl ?? (this.location.path() || '/'));
  }

  hasAnyRole(roles: readonly BackofficeRole[]): boolean {
    const own = this.roles();
    return roles.some((role) => own.includes(role));
  }

  /** Le suivi de l'inactivité ne tourne que pendant que la session est ouverte. */
  private setStatus(status: AuthStatus): void {
    this.statusState.set(status);
    if (status === 'authenticated') {
      this.inactivity.start(() => this.signOutForInactivity());
    } else {
      this.inactivity.stop();
    }
  }

  /**
   * Échéance de l'inactivité : même fermeture que `logout()` : départ vers la fin de session
   * Keycloak (`logoff` avec `urlHandler` ne fait aucun appel réseau lui-même) ; repli local
   * (`signOutLocally`) seulement si la bibliothèque échoue ou n'annonce aucune fin de session. L'état « signingOut » retire aussitôt la coquille, donc toute saisie en cours, volet
   * ouvert compris ; l'écran « déconnecté » dit alors que c'est l'inactivité.
   */
  private signOutForInactivity(): void {
    if (this.statusState() !== 'authenticated') {
      return;
    }
    this.idleSignOutState.set(true);
    this.closeSession();
  }

  private signOutLocally(): void {
    this.endLocally();
    this.sessionState.set(null);
    this.setStatus('unauthenticated');
  }

  /** Jetons, état de connexion et page à rouvrir effacés du navigateur. */
  private endLocally(): void {
    this.oidc.logoffLocal();
    clearLoginTransients();
    clearReturnUrl();
  }

  private markExpired(): void {
    if (this.statusState() === 'authenticated') {
      this.setStatus('expired');
    }
  }

  private async refreshSession(): Promise<void> {
    const [idClaims, accessClaims] = await Promise.all([
      firstValueFrom(this.oidc.getPayloadFromIdToken().pipe(catchError(() => of(null)))),
      firstValueFrom(this.oidc.getPayloadFromAccessToken().pipe(catchError(() => of(null)))),
    ]);
    this.sessionState.set(sessionFromClaims(idClaims, accessClaims));
  }

  private takeReturnUrl(): string {
    const url = readReturnUrl();
    clearReturnUrl();
    return url;
  }
}

/** Retour de Keycloak : réponse d'autorisation (`state` avec `code` ou `error`). */
export function isAuthorizationCallback(search: string): boolean {
  const params = new URLSearchParams(search);
  return params.has('state') && (params.has('code') || params.has('error'));
}

export function sessionFromClaims(idClaims: unknown, accessClaims: unknown): UserSession {
  const claims = (idClaims ?? {}) as Record<string, unknown>;
  const text = (name: string) => {
    const value = claims[name];
    return typeof value === 'string' ? value.trim() : '';
  };
  const username = text('preferred_username');
  const fullName = [text('given_name'), text('family_name')].filter(Boolean).join(' ');
  return {
    username,
    displayName: text('name') || fullName || username,
    roles: backofficeRolesFromClaims(accessClaims),
  };
}

/** Chemin interne seulement : jamais une adresse absolue ni `//hôte` (redirection ouverte). */
export function sanitizeReturnUrl(url: string | null | undefined): string {
  if (!url || !url.startsWith('/') || url.startsWith('//') || url.startsWith('/\\')) {
    return '/';
  }
  return url;
}

function storeReturnUrl(url: string): void {
  try {
    sessionStorage.setItem(RETURN_URL_STORAGE_KEY, sanitizeReturnUrl(url));
  } catch {
    // Sans sessionStorage, retour à l'accueil après la connexion.
  }
}

function readReturnUrl(): string {
  try {
    return sanitizeReturnUrl(sessionStorage.getItem(RETURN_URL_STORAGE_KEY));
  } catch {
    return '/';
  }
}

function clearReturnUrl(): void {
  try {
    sessionStorage.removeItem(RETURN_URL_STORAGE_KEY);
  } catch {
    // Rien à nettoyer.
  }
}
