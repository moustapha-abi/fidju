import { randomInt } from 'node:crypto';
import { closeSync, fstatSync, openSync, readSync } from 'node:fs';
import { request } from 'node:http';
import type { Point } from './api';

/**
 * Preuve « appel sans compte non journalisé » (contrat, `createPriceEstimate`, « Appel sans compte » : le cœur ne
 * journalise aucun appel anonyme avec ses points ni avec l'adresse IP de l'appelant). Méthode et limites : catalogue,
 * section 6.21.
 */

/** Décimales gardées pour chercher une coordonnée : un journal qui en écrit 4, 5, 6 ou plus est reconnu. */
const DECIMALES = 4;

/** Début d'une coordonnée, sans signe : partie entière et quatre premières décimales, tronquées. */
export function prefixeCoordonnee(valeur: number): string {
  const [entier, decimales = ''] = Math.abs(valeur).toFixed(8).split('.');
  return `${entier}.${decimales.slice(0, DECIMALES)}`;
}

/**
 * Point témoin proche de `base`, propre à un passage : coordonnées à six décimales terminées par « 23 », pour que la
 * troncature et l'arrondi à 4 ou 5 décimales gardent le même début. `accepte` contrôle la zone ; les points d'`exclus`
 * (envoyés par des appels avec jeton) ne doivent partager aucun début de coordonnée avec le témoin.
 */
export function pointTemoin(base: Point, accepte: (point: Point) => boolean, exclus: Point[] = []): Point {
  const decaler = (valeur: number): number => {
    const ecart = (randomInt(11, 90) / 10_000) * (randomInt(2) === 0 ? -1 : 1);
    const arrondi = Math.round((valeur + ecart) * 10_000) / 10_000;
    return Number((arrondi + Math.sign(arrondi) * 0.000023).toFixed(6));
  };
  const pris = new Set(exclus.flatMap((point) => [prefixeCoordonnee(point.lat), prefixeCoordonnee(point.lng)]));
  for (let essai = 0; essai < 200; essai += 1) {
    const candidat: Point = { lat: decaler(base.lat), lng: decaler(base.lng) };
    if (accepte(candidat) && !pris.has(prefixeCoordonnee(candidat.lat)) && !pris.has(prefixeCoordonnee(candidat.lng))) {
      return candidat;
    }
  }
  throw new Error('Aucun point témoin trouvé près du point de base.');
}

/**
 * Adresse de boucle locale tirée au hasard (127.0.0.0/8), prise comme adresse de départ des appels anonymes : aucune
 * autre ligne du journal n'a de raison de la porter, au contraire de 127.0.0.1.
 */
export function adresseSourceTemoin(): string {
  return `127.${randomInt(1, 255)}.${randomInt(0, 255)}.${randomInt(2, 255)}`;
}

/**
 * `fetch` réduit aux besoins de `ClientApi`, qui part de `adresseSource`. Seulement pour un cœur en `http` sur la
 * boucle locale IPv4 ; Linux accepte toute adresse 127.x.y.z, ce que d'autres systèmes refusent (`EADDRNOTAVAIL`).
 */
export function envoiDepuis(adresseSource: string): typeof fetch {
  return (async (entree: string | URL | Request, options: RequestInit = {}) => {
    const url = new URL(String(entree));
    if (url.protocol !== 'http:' || !(url.hostname === 'localhost' || url.hostname.startsWith('127.'))) {
      throw new Error(`Adresse source témoin impossible : le cœur doit être en http sur la boucle locale (${url.origin}).`);
    }
    return new Promise<Response>((resoudre, rejeter) => {
      const requete = request(
        {
          host: url.hostname === 'localhost' ? '127.0.0.1' : url.hostname,
          port: url.port || 80,
          path: `${url.pathname}${url.search}`,
          method: options.method ?? 'GET',
          headers: options.headers as Record<string, string>,
          localAddress: adresseSource,
          agent: false,
        },
        (reponse) => {
          const morceaux: Buffer[] = [];
          reponse.on('data', (morceau: Buffer) => morceaux.push(morceau));
          reponse.on('error', rejeter);
          reponse.on('end', () => {
            const entetes = new Headers();
            for (const [nom, valeur] of Object.entries(reponse.headers)) {
              if (valeur !== undefined) {
                entetes.set(nom, Array.isArray(valeur) ? valeur.join(', ') : valeur);
              }
            }
            const texte = Buffer.concat(morceaux).toString('utf8');
            resoudre(new Response(texte.length > 0 ? texte : null, { status: reponse.statusCode, headers: entetes }));
          });
        },
      );
      requete.on('error', rejeter);
      requete.end(typeof options.body === 'string' ? options.body : undefined);
    });
  }) as typeof fetch;
}

/** Taille actuelle du journal, en octets. Lève une erreur si le fichier n'existe pas. */
export function tailleJournal(chemin: string): number {
  const fichier = openSync(chemin, 'r');
  try {
    return fstatSync(fichier).size;
  } finally {
    closeSync(fichier);
  }
}

/** Partie du journal écrite depuis `depuis` (en octets). */
export function lireJournalDepuis(chemin: string, depuis: number): string {
  const fichier = openSync(chemin, 'r');
  try {
    const taille = fstatSync(fichier).size;
    if (taille < depuis) {
      throw new Error('Le journal du cœur a été tronqué ou remplacé pendant le scénario.');
    }
    const tampon = Buffer.alloc(taille - depuis);
    const lus = readSync(fichier, tampon, 0, tampon.length, depuis);
    return tampon.subarray(0, lus).toString('utf8');
  } finally {
    closeSync(fichier);
  }
}

/** Une ligne fautive : numéro dans la partie lue et nature de ce qui y figure. Le contenu n'est pas recopié. */
export interface ConstatJournal {
  ligne: number;
  nature: string;
}

/**
 * Cherche dans `texte` les coordonnées des `points` (point ou virgule décimale, 4 décimales ou plus) et les
 * `adresses` exactes.
 */
export function chercherDansJournal(texte: string, points: Point[], adresses: string[]): ConstatJournal[] {
  const echapper = (valeur: string): string => valeur.replace(/\./g, '\\.');
  const motifs: Array<{ nature: string; motif: RegExp }> = [];
  points.forEach((point, rang) => {
    for (const axe of ['lat', 'lng'] as const) {
      const [entier, decimales] = prefixeCoordonnee(point[axe]).split('.');
      motifs.push({
        nature: `${axe} du point témoin ${rang + 1}`,
        motif: new RegExp(`(?<![0-9])${entier}[.,]${decimales}`),
      });
    }
  });
  for (const adresse of adresses) {
    motifs.push({ nature: `adresse ${adresse}`, motif: new RegExp(`(?<![0-9.])${echapper(adresse)}(?![0-9])`) });
  }
  return texte
    .split('\n')
    .flatMap((contenu, index) =>
      motifs.filter(({ motif }) => motif.test(contenu)).map(({ nature }) => ({ ligne: index + 1, nature })),
    );
}
