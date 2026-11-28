import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable } from 'rxjs';

import { StaffRole, User, UserCreate, UserPage, UserUpdate } from './account.models';
import { Uuid } from './fleet.models';
import { API_BASE, idempotencyHeaders, toParams } from './http-options';

/** Paramètres de `listUsers` ; les valeurs absentes ou vides ne sont pas envoyées. */
export interface UserListQuery {
  /** Curseur opaque renvoyé dans `nextCursor` de la page précédente. */
  cursor?: string;
  /** De 1 à 100 ; 20 par défaut côté serveur. */
  limit?: number;
  /** Filtre sur un rôle. */
  role?: StaffRole;
  /** Filtre sur l'état actif (`true`) ou désactivé (`false`) du compte. */
  enabled?: boolean;
}

/**
 * Client de l'annuaire des comptes chauffeurs et back-office (tag `account` de
 * `docs/api/openapi.yaml`, `/api/v1/admin/users`). Rôle (`x-roles`) : `ADMIN` seul, pour
 * `listUsers`, `getUser`, `createUser`, `updateUser`, `deactivateUser` et `activateUser`.
 */
@Injectable({ providedIn: 'root' })
export class AccountApi {
  private readonly http = inject(HttpClient);

  /** `listUsers` : une page, triée par date de création décroissante par le serveur. */
  listUsers(query: UserListQuery = {}): Observable<UserPage> {
    return this.http.get<UserPage>(`${API_BASE}/admin/users`, { params: toParams(query) });
  }

  /** `getUser` : un compte par son identifiant, quels que soient les filtres de la liste. */
  getUser(userId: Uuid): Observable<User> {
    return this.http.get<User>(userUrl(userId));
  }

  /**
   * `createUser` : compte chauffeur ou back-office, avec une `Idempotency-Key` facultative au
   * contrat. Aucun mot de passe ne transite : le mot de passe initial est défini dans Keycloak.
   */
  createUser(body: UserCreate, idempotencyKey?: string): Observable<User> {
    return this.http.post<User>(`${API_BASE}/admin/users`, body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /**
   * `updateUser` (`PATCH`) : seuls les champs présents sont modifiés ; `email: null` efface le
   * courriel ; `roles` remplace les rôles du personnel. `Idempotency-Key` facultative au contrat.
   */
  updateUser(userId: Uuid, body: UserUpdate, idempotencyKey?: string): Observable<User> {
    return this.http.patch<User>(userUrl(userId), body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /**
   * `deactivateUser` : compte désactivé dans Keycloak, sessions révoquées ; l'API refuse ensuite
   * ses jetons (`403 ACCOUNT_DISABLED`). Sans corps. `409 RIDE_IN_PROGRESS` pour un chauffeur en
   * course. `Idempotency-Key` facultative au contrat.
   */
  deactivateUser(userId: Uuid, idempotencyKey?: string): Observable<User> {
    return this.http.post<User>(`${userUrl(userId)}/deactivate`, null, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }

  /** `activateUser` : compte réactivé, sans corps ; `Idempotency-Key` facultative au contrat. */
  activateUser(userId: Uuid, idempotencyKey?: string): Observable<User> {
    return this.http.post<User>(`${userUrl(userId)}/activate`, null, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }
}

function userUrl(userId: Uuid): string {
  return `${API_BASE}/admin/users/${encodeURIComponent(userId)}`;
}
