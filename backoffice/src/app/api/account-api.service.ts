import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable } from 'rxjs';

import { StaffRole, User, UserCreate, UserPage } from './account.models';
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
 * `listUsers`, `getUser` et `createUser`. La modification des comptes n'est pas encore servie
 * par le back-office (partie suivante de L1-ACC-02).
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
    return this.http.get<User>(`${API_BASE}/admin/users/${encodeURIComponent(userId)}`);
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
}
