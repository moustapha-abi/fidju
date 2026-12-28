/**
 * Lecture, dans le journal du cœur, de ce que le module `notification` a fait des étapes d'une course de l'app
 * (L1-NOT-01 ; G2-2.13). Deux lignes seulement sont lues, telles que le cœur les écrit :
 *
 * - `RideStepPush` : `Push d'étape : course <id> version <v>, <n> installation(s), <n> envoyée(s), <n> jeton(s)
 *   invalide(s) retiré(s), <n> échec(s).` ;
 * - `RideStepSms` : `SMS de secours : course <id> statut <STATUT> <issue>.`
 *
 * Ni l'une ni l'autre ne porte de numéro, de texte ni de jeton. Si le cœur change ces libellés, les scénarios ne
 * trouvent plus leurs lignes et échouent : ils ne passent pas à tort sur une étape attendue.
 */

/** Une ligne « Push d'étape » : les décomptes d'un envoi pour une étape. */
export interface EnvoiPush {
  version: number;
  installations: number;
  envoyees: number;
  jetonsInvalides: number;
  echecs: number;
}

/** Une ligne « SMS de secours » : l'étape et l'issue écrite par le cœur (sans la ponctuation de liaison ni le point). */
export interface SmsDeSecours {
  statut: string;
  issue: string;
}

const echapper = (valeur: string): string => valeur.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/** Envois push des étapes de la course, dans l'ordre du journal. */
export function envoisPush(journal: string, rideId: string): EnvoiPush[] {
  const motif = new RegExp(
    `Push d'étape : course ${echapper(rideId)} version (\\d+), (\\d+) installation\\(s\\), (\\d+) envoyée\\(s\\), ` +
      `(\\d+) jeton\\(s\\) invalide\\(s\\) retiré\\(s\\), (\\d+) échec\\(s\\)\\.`,
    'g',
  );
  return [...journal.matchAll(motif)].map((m) => ({
    version: Number(m[1]),
    installations: Number(m[2]),
    envoyees: Number(m[3]),
    jetonsInvalides: Number(m[4]),
    echecs: Number(m[5]),
  }));
}

/** Traitements du SMS de secours de la course, dans l'ordre du journal, quelle qu'en soit l'issue. */
export function smsDeSecours(journal: string, rideId: string): SmsDeSecours[] {
  const motif = new RegExp(`SMS de secours : course ${echapper(rideId)} statut ([A-Z_]+),? ([^\\r\\n]*)`, 'g');
  return [...journal.matchAll(motif)].map((m) => ({
    statut: m[1] as string,
    issue: (m[2] as string).trim().replace(/\.$/, ''),
  }));
}
