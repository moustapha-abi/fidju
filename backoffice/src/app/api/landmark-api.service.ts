import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { defer, EMPTY, expand, map, Observable, reduce } from 'rxjs';

import { API_BASE, toParams } from './http-options';
import { Landmark, LandmarkPage } from './ride.models';

export interface LandmarkQuery {
  /** Curseur opaque renvoyé dans `nextCursor` de la page précédente. */
  cursor?: string;
  /** De 1 à 100 ; 20 par défaut côté serveur. */
  limit?: number;
}

/** Taille de page demandée pour lire la liste des repères (maximum du contrat). */
export const LANDMARK_PAGE_SIZE = 100;

/**
 * Nombre maximal de pages lues : 10 pages de 100, soit 1 000 repères au plus. La liste validée
 * compte 60 repères et ne change que par une migration du cœur (une seule page aujourd'hui) ; la
 * borne laisse une large marge à la liste tout en limitant le nombre de requêtes et la taille de
 * la liste affichée dans le volet. Au-delà, la liste est signalée incomplète.
 */
export const LANDMARK_MAX_PAGES = 10;

/** Repères lus, et si la liste est complète (dernière page atteinte). */
export interface LandmarkList {
  readonly items: readonly Landmark[];
  readonly complete: boolean;
}

/**
 * Client des repères locaux (`listLandmarks`, tag `ride` de `docs/api/openapi.yaml`). Rôles
 * (`x-roles`) : PASSENGER, DRIVER, OPERATOR ; au back-office, seul l'opérateur les lit, dans
 * « Nouvelle course ».
 */
@Injectable({ providedIn: 'root' })
export class LandmarkApi {
  private readonly http = inject(HttpClient);

  /** `listLandmarks` : une page, triée par nom par le serveur. */
  listLandmarks(query: LandmarkQuery = {}): Observable<LandmarkPage> {
    return this.http.get<LandmarkPage>(`${API_BASE}/places/landmarks`, {
      params: toParams(query),
    });
  }

  /**
   * Les repères, page après page (curseur `nextCursor`), dans l'ordre du serveur, jusqu'à la
   * dernière page ou jusqu'à `maxPages` pages. Un curseur déjà reçu arrête la lecture : un serveur
   * qui renverrait toujours le même ne boucle pas ; la liste est alors dite incomplète.
   */
  listAllLandmarks(maxPages = LANDMARK_MAX_PAGES): Observable<LandmarkList> {
    // État propre à chaque abonnement (relecture après « Réessayer »).
    return defer(() => {
      const seen = new Set<string>();
      let pages = 1;
      let complete = false;
      return this.listLandmarks({ limit: LANDMARK_PAGE_SIZE }).pipe(
        expand((page) => {
          const cursor = page.nextCursor;
          if (!cursor) {
            complete = true;
            return EMPTY;
          }
          if (seen.has(cursor) || pages >= maxPages) {
            return EMPTY;
          }
          seen.add(cursor);
          pages++;
          return this.listLandmarks({ cursor, limit: LANDMARK_PAGE_SIZE });
        }),
        reduce((items, page) => [...items, ...page.items], [] as Landmark[]),
        map((items): LandmarkList => ({ items, complete })),
      );
    });
  }
}
