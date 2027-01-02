/*
 * Lecture de `SharedRideView`. Seuls les champs que la page montre sont repris : tout autre champ
 * de la réponse est ignoré, et les coordonnées ne sont pas gardées (pas de carte en partie 1).
 */
export const STATUTS = [
  'DEMANDEE',
  'RECHERCHE',
  'DISPATCH_OPERATEUR',
  'ACCEPTEE',
  'SUR_PLACE',
  'EN_COURSE',
  'TERMINEE',
  'PAYEE',
  'ANNULEE',
] as const;

export type Statut = (typeof STATUTS)[number];

/** État montré au proche. `PAYEE` s'affiche comme `TERMINEE` : rien sur le paiement. */
export type Phase = 'recherche' | 'acceptee' | 'surplace' | 'encourse' | 'terminee' | 'annulee';

const PHASES: Record<Statut, Phase> = {
  DEMANDEE: 'recherche',
  RECHERCHE: 'recherche',
  DISPATCH_OPERATEUR: 'recherche',
  ACCEPTEE: 'acceptee',
  SUR_PLACE: 'surplace',
  EN_COURSE: 'encourse',
  TERMINEE: 'terminee',
  PAYEE: 'terminee',
  ANNULEE: 'annulee',
};

export interface Course {
  phase: Phase;
  prenom: string | null;
  tricycle: { numero: string | null; plaque: string } | null;
  /** Heure du relevé de la dernière position, `null` sans position. */
  releveA: Date | null;
}

function objet(valeur: unknown): Record<string, unknown> | null {
  return typeof valeur === 'object' && valeur !== null ? (valeur as Record<string, unknown>) : null;
}

function texte(valeur: unknown): string | null {
  return typeof valeur === 'string' && valeur.trim() !== '' ? valeur : null;
}

function date(valeur: unknown): Date | null {
  const lu = texte(valeur);
  if (lu === null) return null;
  const instant = new Date(lu);
  return Number.isNaN(instant.getTime()) ? null : instant;
}

/** `null` si la réponse ne ressemble pas à `SharedRideView`. */
export function lireCourse(corps: unknown): Course | null {
  const vue = objet(corps);
  const statut = STATUTS.find((s) => s === vue?.['status']);
  if (!vue || !statut) return null;
  const phase = PHASES[statut];
  /* Après la fin de la course, rien d'autre que le statut, quoi que porte la réponse. */
  if (phase === 'terminee' || phase === 'annulee') {
    return { phase, prenom: null, tricycle: null, releveA: null };
  }
  const vehicule = objet(vue['vehicle']);
  const plaque = texte(vehicule?.['plateNumber']);
  return {
    phase,
    prenom: texte(vue['driverFirstName']),
    tricycle: plaque === null ? null : { numero: texte(vehicule?.['fleetNumber']), plaque },
    releveA: objet(vue['lastPosition']) ? date(vue['lastPositionAt']) : null,
  };
}
