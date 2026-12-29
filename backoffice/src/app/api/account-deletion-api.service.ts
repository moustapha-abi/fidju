import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable } from 'rxjs';

import {
  AccountDeletionChannel,
  AccountDeletionRequest,
  AccountDeletionRequestCreate,
  AccountDeletionRequestPage,
  AccountDeletionStatus,
  PassengerAccountLookupResult,
} from './account-deletion.models';
import { Uuid } from './fleet.models';
import { API_BASE, idempotencyHeaders, toParams } from './http-options';

/** Paramètres de `listAccountDeletionRequests` ; les valeurs absentes ne sont pas envoyées. */
export interface AccountDeletionQuery {
  cursor?: string;
  limit?: number;
  status?: AccountDeletionStatus;
  channel?: AccountDeletionChannel;
  overdue?: boolean;
}

const REQUESTS_URL = `${API_BASE}/admin/account-deletion-requests`;

/**
 * Suppression des comptes passager hors de l'app (L1-ACC-03, `docs/api/openapi.yaml`). Rôles
 * (`x-roles`) des quatre opérations : `SUPPORT` et `ADMIN`.
 */
@Injectable({ providedIn: 'root' })
export class AccountDeletionApi {
  private readonly http = inject(HttpClient);

  /** `lookUpPassengerAccount` : le numéro voyage dans le corps, jamais dans l'adresse. */
  lookUp(phoneNumber: string): Observable<PassengerAccountLookupResult> {
    return this.http.post<PassengerAccountLookupResult>(
      `${API_BASE}/admin/passenger-accounts/lookup`,
      { phoneNumber },
    );
  }

  /** `listAccountDeletionRequests` : triées par `requestedAt` décroissant par le serveur. */
  list(query: AccountDeletionQuery = {}): Observable<AccountDeletionRequestPage> {
    return this.http.get<AccountDeletionRequestPage>(REQUESTS_URL, { params: toParams(query) });
  }

  /** `getAccountDeletionRequest`. */
  get(deletionRequestId: Uuid): Observable<AccountDeletionRequest> {
    return this.http.get<AccountDeletionRequest>(
      `${REQUESTS_URL}/${encodeURIComponent(deletionRequestId)}`,
    );
  }

  /** `createAccountDeletionRequest`. */
  create(
    body: AccountDeletionRequestCreate,
    idempotencyKey: string,
  ): Observable<AccountDeletionRequest> {
    return this.http.post<AccountDeletionRequest>(REQUESTS_URL, body, {
      headers: idempotencyHeaders(idempotencyKey),
    });
  }
}
