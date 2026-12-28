/**
 * Recherche du numéro d'un client dans tout ce qu'un compte a reçu (corps REST, messages temps réel) : le contrôle ne
 * se limite pas au champ `passenger.phoneNumber`, un numéro recopié ailleurs (libellé, indication, motif) serait aussi
 * une fuite (ADR 0019).
 */

/** Chiffres du numéro national (format du contrat : `+221` puis 9 chiffres). */
function numeroNational(numero: string): string {
  const chiffres = /^\+221([0-9]{9})$/.exec(numero)?.[1];
  if (!chiffres) {
    throw new Error('Numéro attendu au format du contrat : +221 suivi de 9 chiffres.');
  }
  return chiffres;
}

/**
 * Chemins (`$.passenger.phoneNumber`, `$.items[0].note`) des valeurs ou des clés qui portent le numéro, avec ou sans
 * indicatif, chiffres éventuellement séparés par des espaces ou des points. Une suite collée à des lettres, à des
 * chiffres ou à un tiret n'est pas retenue : un identifiant UUID peut se terminer par les mêmes chiffres.
 */
export function cheminsAvecNumero(valeur: unknown, numero: string): string[] {
  const motif = new RegExp(`(?<![0-9A-Za-z-])(?:\\+?221)?${numeroNational(numero)}(?![0-9A-Za-z-])`);
  const porte = (texte: string): boolean => motif.test(texte.replace(/(?<=[0-9])[ .\u00a0](?=[0-9])/g, ''));
  const chemins: string[] = [];
  const parcourir = (courant: unknown, chemin: string): void => {
    if (typeof courant === 'string' || typeof courant === 'number') {
      if (porte(String(courant))) {
        chemins.push(chemin);
      }
    } else if (Array.isArray(courant)) {
      courant.forEach((element, rang) => parcourir(element, `${chemin}[${rang}]`));
    } else if (courant && typeof courant === 'object') {
      for (const [cle, contenu] of Object.entries(courant)) {
        if (porte(cle)) {
          chemins.push(`${chemin} (clé)`);
        }
        parcourir(contenu, `${chemin}.${cle}`);
      }
    }
  };
  parcourir(valeur, '$');
  return chemins;
}
