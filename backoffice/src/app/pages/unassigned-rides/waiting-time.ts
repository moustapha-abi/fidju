/** Durée d'attente affichée : clé de traduction et paramètres. */
export interface WaitingTime {
  readonly key: string;
  readonly params: Record<string, number>;
}

/**
 * Attente depuis la demande (`Ride.createdAt`) jusqu'à `now`, arrondie à la minute inférieure :
 * « moins d'1 min », « 12 min », « 1 h 5 min ». Le contrat n'expose pas l'heure d'entrée en
 * `DISPATCH_OPERATEUR` : l'heure de la demande est la seule référence (ADR 0039 : la bascule est
 * immédiate tant que L1-DSP-01 n'est pas livrée). `null` pour une date illisible ; une heure de
 * demande en avance sur le poste compte pour une attente nulle. Aucun seuil ni aucune couleur :
 * le contrat ne fixe pas de délai d'alerte.
 */
export function waitingTime(createdAt: string, now: Date): WaitingTime | null {
  const start = new Date(createdAt).getTime();
  if (Number.isNaN(start)) {
    return null;
  }
  const minutes = Math.max(0, Math.floor((now.getTime() - start) / 60_000));
  if (minutes < 1) {
    return { key: 'unassigned.waiting.lessThanMinute', params: {} };
  }
  if (minutes < 60) {
    return { key: 'unassigned.waiting.minutes', params: { minutes } };
  }
  return {
    key: 'unassigned.waiting.hours',
    params: { hours: Math.floor(minutes / 60), minutes: minutes % 60 },
  };
}
