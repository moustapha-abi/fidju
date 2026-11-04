import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable } from 'rxjs';

import { StaffRole, User, UserPage } from './account.models';
import { Uuid } from './fleet.models';
import { API_BASE, toParams } from './http-options';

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
 * `listUsers` comme pour `getUser`. La création et la modification des comptes ne sont pas
 * encore servies par le back-office (parties suivantes de L1-ACC-02).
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
}
