import { lireTrajet, Resultat } from './api.js';
import { CreerCarte, vueCarte } from './carte/vue.js';
import { Ecran, ecranSuivant } from './ecran.js';
import { lireJeton } from './jeton.js';
import { annonce, rendre } from './rendu.js';

export interface Dependances {
  cible: HTMLElement;
  /** Zone lue par les lecteurs d'écran, présente dès le chargement. */
  annonces: HTMLElement;
  fenetre: Window;
  lire?: (jeton: string) => Promise<Resultat>;
  maintenant?: () => Date;
  creerCarte?: CreerCarte;
}

/* La bibliothèque de carte n'est chargée que lorsqu'une position est à montrer. */
const creerCarteMapLibre: CreerCarte = async (plan, position) =>
  (await import('./carte/maplibre.js')).creerCarte(plan, position);

/*
 * La course est lue à l'ouverture puis à chaque appui sur « Actualiser » : ni relecture
 * automatique, ni temps réel (décision du 28 décembre 2026).
 */
export function demarrer({
  cible,
  annonces,
  fenetre,
  lire = lireTrajet,
  maintenant = () => new Date(),
  creerCarte = creerCarteMapLibre,
}: Dependances): void {
  let ecran: Ecran = { type: 'chargement' };
  let jeton = lireJeton(fenetre.location.hash);
  /* Numéro de la dernière demande : la réponse d'un autre lien ou d'une autre demande est ignorée. */
  let demande = 0;

  const enLigne = () => fenetre.navigator.onLine;

  /* Carte impossible à dessiner : l'écran est refait sans elle. */
  const carte = vueCarte(creerCarte, () => afficher(ecran));

  function afficher(suivant: Ecran): void {
    ecran = suivant;
    rendre(cible, ecran, { enLigne: enLigne(), relire: () => void relire(), carte });
    annonces.textContent = annonce(ecran, enLigne());
  }

  async function relire(): Promise<void> {
    if (jeton === null) return;
    if (ecran.type === 'course') {
      if (ecran.enCours || !enLigne()) return;
      afficher({ ...ecran, enCours: true, enEchec: false });
    } else {
      afficher({ type: 'chargement' });
    }
    /* Une carte qui n'a pas pu s'afficher est retentée à chaque nouvelle lecture. */
    carte.reessayer();
    const numero = ++demande;
    const resultat = await lire(jeton);
    if (numero === demande) afficher(ecranSuivant(ecran, resultat, maintenant()));
  }

  function ouvrir(): void {
    demande++;
    jeton = lireJeton(fenetre.location.hash);
    ecran = { type: 'chargement' };
    if (jeton === null) afficher({ type: 'indisponible' });
    else void relire();
  }

  fenetre.addEventListener('hashchange', ouvrir);
  fenetre.addEventListener('online', () => afficher(ecran));
  fenetre.addEventListener('offline', () => afficher(ecran));
  ouvrir();
}
