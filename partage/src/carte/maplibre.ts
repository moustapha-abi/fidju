/*
 * Carte MapLibre GL de la page du proche. Les bibliothèques sont des fichiers de la page
 * (`vendor/`, copiés des paquets npm à la construction), chargés à la première carte. Non couvert
 * par les tests unitaires (WebGL) : contrôlé par `npm run captures`.
 */
import type * as Basemaps from '@protomaps/basemaps';
import type * as MapLibre from 'maplibre-gl';
import type * as PMTiles from 'pmtiles';

import type { Position } from '../course.js';
import { icone } from '../icones.js';
import { adresseTuiles, FOND, SOURCE, styleCarte, ZOOM } from './style.js';
import type { Carte } from './vue.js';

interface Bibliotheques {
  maplibre: typeof MapLibre;
  basemaps: typeof Basemaps;
  pmtiles: typeof PMTiles;
}

const vendor = (fichier: string) => new URL(`../../vendor/${fichier}`, import.meta.url).href;

function ajouter(balise: HTMLScriptElement | HTMLLinkElement): Promise<void> {
  return new Promise((charge, echoue) => {
    balise.onload = () => charge();
    balise.onerror = () => {
      balise.remove();
      echoue(new Error('Bibliothèque de carte non chargée'));
    };
    document.head.append(balise);
  });
}

async function charger(): Promise<Bibliotheques> {
  const feuille = document.createElement('link');
  feuille.rel = 'stylesheet';
  feuille.href = vendor('maplibre-gl.css');
  /* PMTiles n'existe sans empaqueteur qu'en script classique : il pose `window.pmtiles`. */
  const script = document.createElement('script');
  script.src = vendor('pmtiles.js');
  const [maplibre, basemaps] = await Promise.all([
    import(vendor('maplibre-gl.mjs')) as Promise<typeof MapLibre>,
    import(vendor('basemaps.mjs')) as Promise<typeof Basemaps>,
    ajouter(feuille),
    ajouter(script),
  ]);
  const { pmtiles } = window as unknown as { pmtiles: typeof PMTiles };
  /* Fil de calcul servi par la page : la politique de contenu refuse les adresses `blob:`. */
  maplibre.setWorkerUrl(vendor('maplibre-gl-worker.mjs'));
  maplibre.addProtocol('pmtiles', new pmtiles.Protocol().tile);
  return { maplibre, basemaps, pmtiles };
}

let bibliotheques: Promise<Bibliotheques> | null = null;

function marqueur(): HTMLElement {
  const element = document.createElement('div');
  element.className = 'pw-marqueur';
  element.append(icone('tricycle', 22));
  return element;
}

export async function creerCarte(plan: HTMLElement, position: Position): Promise<Carte> {
  bibliotheques ??= charger().catch((erreur: unknown) => {
    bibliotheques = null;
    throw erreur;
  });
  const { maplibre, basemaps, pmtiles } = await bibliotheques;
  const origine = window.location.origin;
  /* Fond de carte injoignable : pas de marqueur posé sur du vide. */
  await new pmtiles.PMTiles(adresseTuiles(origine)).getHeader();

  const couleurs = { ...basemaps.namedFlavor('light'), background: FOND, earth: FOND };
  const carte = new maplibre.Map({
    container: plan,
    style: styleCarte(origine, basemaps.layers(SOURCE, couleurs, { lang: 'fr' })),
    center: [position.lng, position.lat],
    zoom: ZOOM,
    /* Carte à regarder : elle ne retient pas le défilement de la page. */
    interactive: false,
    attributionControl: false,
  });
  /* Le style Protomaps nomme des icônes que FIDJU ne sert pas : image vide. */
  carte.on('styleimagemissing', (evenement: { id: string }) => {
    if (!carte.hasImage(evenement.id)) {
      carte.addImage(evenement.id, { width: 1, height: 1, data: new Uint8Array(4) });
    }
  });
  /* Repère lu par le script de captures : tuiles dessinées. */
  carte.on('idle', () => (plan.dataset['prete'] = ''));
  const tricycle = new maplibre.Marker({ element: marqueur() })
    .setLngLat([position.lng, position.lat])
    .addTo(carte);
  carte.getCanvasContainer().setAttribute('aria-hidden', 'true');

  return {
    placer({ lat, lng }) {
      tricycle.setLngLat([lng, lat]);
      carte.jumpTo({ center: [lng, lat] });
    },
    detruire() {
      carte.remove();
    },
  };
}
