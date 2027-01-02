/*
 * Textes de la page du proche, en français seul (ADR 0057). Les clés reprennent celles de la
 * maquette (docs/design/captures/2026-12-28-partage-trajet/README.md). `{h}` et `{n}` sont des
 * emplacements.
 */
export const textes = {
  'web.titre': 'Trajet partagé',
  'web.titreDocument': 'Trajet partagé · FIDJU',
  'web.logo': 'FIDJU',
  'web.st.recherche': 'En attente d’un chauffeur',
  'web.st.rechercheTexte': 'Aucun chauffeur n’est attribué pour le moment.',
  'web.st.acceptee': 'Chauffeur en route',
  'web.st.accepteeTexte': 'Il va chercher votre proche.',
  'web.st.surplace': 'Chauffeur sur place',
  'web.st.surplaceTexte': 'Il est au point de départ.',
  'web.st.encourse': 'Course en cours',
  'web.st.encourseTexte': 'Votre proche est en route.',
  'web.st.terminee': 'Course terminée',
  'web.st.termineeTexte': 'Le partage de ce trajet est fini.',
  'web.st.annulee': 'Course annulée',
  'web.st.annuleeTexte': 'Le partage de ce trajet est fini.',
  'web.chauffeur': 'Chauffeur',
  'web.tricycle': 'Tricycle {n}',
  'web.releve': 'Position relevée à {h}',
  'web.carteA11y': 'Carte\u00a0: position du tricycle relevée à {h}',
  'web.attribution': '© les contributeurs d’OpenStreetMap',
  'web.sansPosition': 'La position du tricycle n’est pas encore disponible.',
  'web.actualiser': 'Actualiser',
  'web.actualisation': 'Actualisation…',
  'web.actualiserEchec': 'Impossible d’actualiser pour le moment. Dernières informations\u00a0:\u00a0{h}.',
  'web.hl': 'Pas de réseau. Dernières informations\u00a0:\u00a0{h}.',
  'web.chargement': 'Chargement du trajet…',
  'web.echecTitre': 'La page ne peut pas se charger',
  'web.echecTexte': 'Réessayez dans un moment.',
  'web.echecHl': 'Vérifiez votre réseau, puis réessayez.',
  'web.reessayer': 'Réessayer',
  'web.indispoTitre': 'Ce lien n’est pas disponible',
  'web.indispoTexte':
    'Il a peut-être expiré, ou l’adresse est incomplète. Si vous attendez quelqu’un, appelez cette personne.',
  'web.confidentialite': 'Confidentialité',
  'web.sansScript': 'Cette page a besoin de JavaScript. Activez-le, puis rechargez la page.',
} as const;

export type CleTexte = keyof typeof textes;

export function t(cle: CleTexte, valeurs: Record<string, string> = {}): string {
  return textes[cle].replace(/\{(\w+)\}/g, (entier, nom: string) => valeurs[nom] ?? entier);
}
