import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { map, Observable } from 'rxjs';

import {
  DriverDocument,
  DriverDocumentPage,
  DriverDocumentUpdate,
  DriverDocumentUpload,
} from './driver-document.models';
import { collectPages, MAX_PAGE_SIZE } from './fleet-api.service';
import { Uuid } from './fleet.models';
import { API_BASE, idempotencyHeaders, toParams } from './http-options';

/**
 * Client des pièces du dossier chauffeur (L1-DRV-03 ; `x-roles` : FLEET_MANAGER et ADMIN). Chaque
 * lecture et chaque écriture est journalisée par le cœur. Données personnelles : rien n'est gardé
 * ni écrit dans le journal du navigateur ici.
 */
@Injectable({ providedIn: 'root' })
export class DriverDocumentApi {
  private readonly http = inject(HttpClient);

  /**
   * `listDriverDocuments`, toutes les pages. Le numéro de pièce est écarté : la liste ne le montre
   * pas (choix 5 de la maquette), il n'est lu que pour la fiche (`get`).
   */
  listAll(driverId: Uuid): Observable<DriverDocument[]> {
    return collectPages((cursor) =>
      this.http
        .get<DriverDocumentPage>(documentsUrl(driverId), {
          params: toParams({ cursor, limit: MAX_PAGE_SIZE }),
        })
        .pipe(
          map((page) => ({
            nextCursor: page.nextCursor ?? null,
            items: (page.items ?? []).map(withoutNumber),
          })),
        ),
    );
  }

  /** `getDriverDocument` : la fiche d'une pièce, numéro compris. */
  get(driverId: Uuid, documentId: Uuid): Observable<DriverDocument> {
    return this.http.get<DriverDocument>(documentUrl(driverId, documentId));
  }

  /** `downloadDriverDocumentFile` : le fichier, pour l'afficher ou l'enregistrer. */
  file(driverId: Uuid, documentId: Uuid): Observable<Blob> {
    return this.http.get(`${documentUrl(driverId, documentId)}/file`, { responseType: 'blob' });
  }

  /** `uploadDriverDocument` : la pièce et son fichier en un seul envoi `multipart/form-data`. */
  upload(driverId: Uuid, body: DriverDocumentUpload, key: string): Observable<DriverDocument> {
    const form = new FormData();
    for (const [name, value] of Object.entries(body) as [string, string | File][]) {
      form.append(name, value);
    }
    return this.http.post<DriverDocument>(documentsUrl(driverId), form, {
      headers: idempotencyHeaders(key),
    });
  }

  /** `updateDriverDocument` : numéro et dates seulement, le fichier ne se remplace pas. */
  update(
    driverId: Uuid,
    documentId: Uuid,
    body: DriverDocumentUpdate,
    key: string,
  ): Observable<DriverDocument> {
    return this.http.patch<DriverDocument>(documentUrl(driverId, documentId), body, {
      headers: idempotencyHeaders(key),
    });
  }

  /** `deleteDriverDocument` : suppression définitive de la pièce et de son fichier. */
  remove(driverId: Uuid, documentId: Uuid, key: string): Observable<void> {
    return this.http.delete<void>(documentUrl(driverId, documentId), {
      headers: idempotencyHeaders(key),
    });
  }
}

function withoutNumber(item: DriverDocument): DriverDocument {
  const kept = { ...item };
  delete kept.documentNumber;
  return kept;
}

function documentsUrl(driverId: Uuid): string {
  return `${API_BASE}/drivers/${encodeURIComponent(driverId)}/documents`;
}

function documentUrl(driverId: Uuid, documentId: Uuid): string {
  return `${documentsUrl(driverId)}/${encodeURIComponent(documentId)}`;
}
