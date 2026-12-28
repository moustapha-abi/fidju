/**
 * Recherches dans ce qu'un passager a reçu (réponses REST et messages temps réel) : une clé, à toute profondeur, ou un
 * texte. Servent à prouver qu'une donnée (motif d'annulation saisi par le chauffeur ou l'opérateur, ADR 0084 ; nom de
 * famille du chauffeur, ADR 0033) n'y est pas. Une preuve d'absence n'a de valeur qu'avec un témoin positif : chaque
 * scénario vérifie aussi que la même recherche trouve la donnée dans la vue du back-office.
 */

/** Chemins (`a.b[0].cle`) où la clé porte une valeur non nulle. Une clé absente ou à `null` n'est pas rendue. */
export function cheminsDeLaCle(valeur: unknown, cle: string, prefixe = ''): string[] {
  if (Array.isArray(valeur)) {
    return valeur.flatMap((element, rang) => cheminsDeLaCle(element, cle, `${prefixe}[${rang}]`));
  }
  if (typeof valeur !== 'object' || valeur === null) {
    return [];
  }
  return Object.entries(valeur).flatMap(([nom, contenu]) => {
    const chemin = prefixe ? `${prefixe}.${nom}` : nom;
    const ici = nom === cle && contenu !== null && contenu !== undefined ? [chemin] : [];
    return [...ici, ...cheminsDeLaCle(contenu, cle, chemin)];
  });
}

/** Vrai si le texte figure quelque part dans la valeur (clés et valeurs, sous leur forme JSON). */
export function contientLeTexte(valeur: unknown, texte: string): boolean {
  if (!texte) {
    throw new Error('Texte recherché vide : la recherche ne prouverait rien.');
  }
  return JSON.stringify(valeur ?? null).includes(JSON.stringify(texte).slice(1, -1));
}
