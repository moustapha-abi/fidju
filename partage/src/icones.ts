/* Icônes au trait reprises du prototype (docs/design/prototype/js/icones.js). */
export const ICONES = {
  horloge: '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3.5 2"/>',
  repere: '<path d="M12 21s-7-6.2-7-11.5A7 7 0 0 1 19 9.5C19 14.8 12 21 12 21z"/><circle cx="12" cy="9.5" r="2.5"/>',
  attente: '<path d="M7 3h10M7 21h10"/><path d="M8 3v3.5L12 11l4-4.5V3M8 21v-3.5L12 13l4 4.5V21"/>',
  navigation: '<path d="M12 2.5l7.5 18-7.5-4-7.5 4z"/>',
  actualiser: '<path d="M20 11a8 8 0 0 0-14.3-4.6L4 8.5"/><path d="M4 3.5v5h5"/><path d="M4 13a8 8 0 0 0 14.3 4.6L20 15.5"/><path d="M20 20.5v-5h-5"/>',
  erreur: '<circle cx="12" cy="12" r="9"/><path d="M12 7.5v5.5"/><circle cx="12" cy="16.3" r="0.6" fill="currentColor"/>',
  horsreseau: '<path d="M2 8.5a15 15 0 0 1 5-2.9M22 8.5A15 15 0 0 0 12 4.8"/><path d="M5.5 12a10 10 0 0 1 3.7-2.2M18.5 12a10 10 0 0 0-2.6-1.8"/><path d="M9 15.5a5 5 0 0 1 6 0"/><circle cx="12" cy="19" r="1" fill="currentColor"/><path d="M3 3l18 18"/>',
  info: '<circle cx="12" cy="12" r="9"/><path d="M12 11v5.5"/><circle cx="12" cy="7.8" r="0.6" fill="currentColor"/>',
  valide: '<path d="M4.5 12.5l5 5 10-11"/>',
  fermer: '<path d="M6 6l12 12M18 6L6 18"/>',
  tricycle: '<circle cx="6" cy="17.5" r="2.5"/><circle cx="18" cy="17.5" r="2.5"/><path d="M3.5 17.5V9.5a3 3 0 0 1 3-3H14l3.5 5.5H21v5.5h-.5"/><path d="M8.5 17.5h7"/><path d="M14 6.5V12h3.5"/><path d="M8 6.5V12h6"/>',
} as const;

export type NomIcone = keyof typeof ICONES;

export function icone(nom: NomIcone, taille: number): SVGSVGElement {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  const attributs = {
    class: 'ic',
    width: String(taille),
    height: String(taille),
    viewBox: '0 0 24 24',
    fill: 'none',
    stroke: 'currentColor',
    'stroke-width': '2',
    'stroke-linecap': 'round',
    'stroke-linejoin': 'round',
    'aria-hidden': 'true',
    focusable: 'false',
  };
  for (const [cle, valeur] of Object.entries(attributs)) svg.setAttribute(cle, valeur);
  svg.innerHTML = ICONES[nom];
  return svg;
}
