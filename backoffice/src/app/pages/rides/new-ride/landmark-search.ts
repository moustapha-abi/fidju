import { Landmark } from '../../../api/ride.models';

/**
 * Texte comparable : minuscules, sans accents ni cédilles, apostrophes et tirets ramenés à une
 * espace, espaces regroupées. « Église », « eglise » et « EGLISE » se valent, comme
 * « Sitoé » et « sitoe », « l’Escale » et « l'escale ».
 */
export function normalizeSearch(value: string): string {
  return value
    .normalize('NFD')
    .replace(/\p{M}/gu, '')
    .toLowerCase()
    .replace(/['’`´\-–—_.,;:()]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

/**
 * Repères dont le nom ou le quartier contient chaque mot de la recherche, dans l'ordre du serveur
 * (tri par nom). Recherche vide : toute la liste. Filtre côté client, sur la liste déjà chargée.
 */
export function filterLandmarks(landmarks: readonly Landmark[], query: string): Landmark[] {
  const words = normalizeSearch(query).split(' ').filter(Boolean);
  if (words.length === 0) {
    return [...landmarks];
  }
  return landmarks.filter((landmark) => {
    const haystack = normalizeSearch(`${landmark.name} ${landmark.neighborhood ?? ''}`);
    return words.every((word) => haystack.includes(word));
  });
}
