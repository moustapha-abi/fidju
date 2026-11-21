import { AlertMapMarker, FleetMapMarker } from './fleet-map-adapter';

/**
 * Remplit l'élément du repère d'un tricycle (charte § 7) : disque jaune cerclé de noir de 36 px
 * avec le numéro du tricycle et la pastille d'état, puis l'étiquette blanche qui écrit l'état en
 * clair. Le disque a une largeur fixe (`fleet-marker-geometry.ts`) : sans numéro de flotte, il
 * reste vide et l'immatriculation, trop longue pour lui, passe dans l'étiquette au-dessus de
 * l'état. Décor pour les lecteurs d'écran (repère `aria-hidden`) : la liste des véhicules donne les
 * mêmes informations en texte. Sans MapLibre, pour être couvert par les tests unitaires.
 */
export function fillFleetMarker(
  element: HTMLElement,
  marker: FleetMapMarker,
  selected: boolean,
): void {
  // Les classes de MapLibre (`maplibregl-marker`…) placent le repère : seules les nôtres changent.
  Array.from(element.classList)
    .filter((name) => name.startsWith('fj-fleet-marker-'))
    .forEach((name) => element.classList.remove(name));
  element.classList.add('fj-fleet-marker', `fj-fleet-marker-${marker.state}`);
  element.classList.toggle('fj-fleet-marker-dimmed', marker.dimmed);
  element.classList.toggle('fj-fleet-marker-selected', selected);
  element.title = marker.title;

  const disc = document.createElement('span');
  disc.className = 'fj-fleet-disc';
  if (marker.fleetNumber) {
    disc.textContent = marker.fleetNumber;
  }
  const dot = document.createElement('span');
  dot.className = 'fj-fleet-dot';
  disc.append(dot);

  const chip = document.createElement('span');
  chip.className = 'fj-fleet-chip';
  if (!marker.fleetNumber) {
    const plate = document.createElement('span');
    plate.className = 'fj-fleet-plate';
    plate.textContent = marker.plateNumber;
    chip.append(plate);
  }
  const state = document.createElement('span');
  state.className = 'fj-fleet-state';
  state.textContent = marker.stateText;
  chip.append(state);
  if (marker.silentText) {
    const silent = document.createElement('span');
    silent.className = 'fj-fleet-silent';
    silent.textContent = marker.silentText;
    chip.append(silent);
  }
  element.replaceChildren(disc, chip);
}

/**
 * Remplit l'élément de la dernière position connue d'une tablette silencieuse : cercle en
 * pointillé centré sur la position (traitement « avertissement » du badge « Tablette silencieuse » :
 * jaune clair, contour #6E5200), point central, et étiquette blanche écrite en #6E5200 sous le
 * cercle. Décor pour les lecteurs d'écran ; ne capte pas les clics (le repère du tricycle, au-dessus,
 * reste cliquable).
 */
export function fillAlertMarker(
  element: HTMLElement,
  marker: AlertMapMarker,
  selected: boolean,
): void {
  Array.from(element.classList)
    .filter((name) => name.startsWith('fj-alert-marker-'))
    .forEach((name) => element.classList.remove(name));
  element.classList.add('fj-alert-marker');
  element.classList.toggle('fj-alert-marker-safety', marker.kind === 'safety');
  element.classList.toggle('fj-alert-marker-zone', marker.kind === 'zone');
  element.classList.toggle('fj-alert-marker-selected', selected);
  element.title = marker.title;

  const dot = document.createElement('span');
  dot.className = 'fj-alert-dot';
  const label = document.createElement('span');
  label.className = 'fj-alert-label';
  label.textContent = marker.label;
  element.replaceChildren(dot, label);
}
