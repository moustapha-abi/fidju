/**
 * Numéros de téléphone fictifs des scénarios de bout en bout (catalogue, section 2 : « données fictives seulement »).
 *
 * À FAIRE VALIDER PAR LE TITULAIRE COMME N'APPARTENANT À PERSONNE (catalogue, section 5, point 6). Tant que cette
 * validation n'est pas donnée, ces numéros ne servent que sur la pile de développement, où le fournisseur de SMS est
 * `fake` : aucun SMS ne part. Ils ne doivent jamais être utilisés en recette avec un fournisseur réel.
 *
 * Format du contrat (`PhoneNumber`) : `^\+221[0-9]{9}$`. Les neuf chiffres suivant l'indicatif commencent par 0, ce qui
 * n'est pas un début de numéro d'abonné sénégalais (mobiles en 7, fixes en 3) : les numéros ne correspondent à aucune
 * ligne attribuée. Le cœur ne contrôle que ce format (`sn.fidju.shared.PhoneNumber`).
 */
export const NUMEROS_FICTIFS: readonly string[] = [
  '+221000000001',
  '+221000000002',
  '+221000000003',
  '+221000000004',
  '+221000000005',
  '+221000000006',
  '+221000000007',
  '+221000000008',
];

/** Motif du contrat pour un numéro (`PhoneNumber`). */
export const MOTIF_NUMERO = /^\+221[0-9]{9}$/;

/**
 * Numéro fictif du test : pris dans la liste, au hasard, pour que deux exécutions successives ne butent pas sur le
 * même client (le cœur n'impose aucune unicité, mais la course ouverte d'un client est plus facile à isoler).
 */
export function numeroFictif(): string {
  const index = Math.floor(Math.random() * NUMEROS_FICTIFS.length);
  return NUMEROS_FICTIFS[index] as string;
}
