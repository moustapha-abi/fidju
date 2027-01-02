import { Course, lireCourse } from './course.js';

export type Resultat =
  | { type: 'course'; course: Course }
  | { type: 'indisponible' }
  | { type: 'erreur' };

/** Au-delà, la demande est abandonnée et la page propose de réessayer. */
export const DELAI_MS = 15_000;

/**
 * `getSharedRide`, sur la même origine que la page (ADR 0097 : `connect-src 'self'`), sans cookie,
 * sans `Referer` et sans cache.
 */
export async function lireTrajet(
  jeton: string,
  appel: typeof fetch = (entree, options) => fetch(entree, options),
): Promise<Resultat> {
  const abandon = new AbortController();
  const minuteur = setTimeout(() => abandon.abort(), DELAI_MS);
  try {
    const reponse = await appel(`/api/v1/shared-rides/${encodeURIComponent(jeton)}`, {
      headers: { Accept: 'application/json' },
      cache: 'no-store',
      credentials: 'omit',
      referrerPolicy: 'no-referrer',
      redirect: 'error',
      signal: abandon.signal,
    });
    if (reponse.ok) {
      const course = lireCourse(await reponse.json());
      return course ? { type: 'course', course } : { type: 'erreur' };
    }
    /* Jeton refusé par le cœur : l'adresse est fausse, réessayer n'y changerait rien. */
    if (reponse.status === 400) return { type: 'indisponible' };
    if (reponse.status === 404) {
      /* Seul le code du contrat dit que le lien est arrêté ; un autre 404 est une panne. */
      const probleme = (await reponse.json()) as { code?: unknown } | null;
      if (probleme?.code === 'SHARE_LINK_NOT_FOUND') return { type: 'indisponible' };
    }
    return { type: 'erreur' };
  } catch {
    return { type: 'erreur' };
  } finally {
    clearTimeout(minuteur);
  }
}
