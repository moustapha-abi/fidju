// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { repondre } from '../bouchon/reponses.js';
import { lireTrajet, Resultat } from '../src/api.js';
import type { CreerCarte } from '../src/carte/vue.js';
import type { Position } from '../src/course.js';
import { demarrer } from '../src/page.js';

const lireBouchon = (jeton: string) =>
  lireTrajet(jeton, async () => {
    const { status, corps } = repondre(jeton);
    return new Response(JSON.stringify(corps), { status });
  });

let enLigne = true;

/* Carte de test : la vraie demande WebGL, elle est contrôlée par les captures. */
function fausseCarte() {
  const carte = { placer: vi.fn<(position: Position) => void>(), detruire: vi.fn() };
  return { ...carte, creer: vi.fn<CreerCarte>(async () => carte) };
}

async function ouvrir(
  fragment: string,
  lire: (jeton: string) => Promise<Resultat> = lireBouchon,
  creerCarte: CreerCarte = fausseCarte().creer,
): Promise<HTMLElement> {
  document.body.innerHTML = '<main id="c"></main><p id="a"></p>';
  window.history.replaceState(null, '', `/${fragment}`);
  const cible = document.getElementById('c') as HTMLElement;
  /* Une fenêtre neuve par test : les écouteurs des tests précédents ne s'accumulent pas. */
  const ecouteurs = new EventTarget();
  fenetre = Object.assign(ecouteurs, {
    location: window.location,
    navigator: {
      get onLine() {
        return enLigne;
      },
    },
  }) as unknown as Window;
  demarrer({
    cible,
    annonces: document.getElementById('a') as HTMLElement,
    fenetre,
    lire,
    creerCarte,
    maintenant: () => new Date('2027-01-02T10:26:00Z'),
  });
  await attendre();
  return cible;
}

let fenetre: Window;
const attendre = () => new Promise((fin) => setTimeout(fin, 0));
const texte = (e: HTMLElement) => e.textContent ?? '';

describe('page du proche', () => {
  beforeEach(() => {
    enLigne = true;
  });

  it.each([
    ['bouchon-recherche', 'En attente d’un chauffeur'],
    ['bouchon-acceptee', 'Chauffeur en route'],
    ['bouchon-sur-place', 'Chauffeur sur place'],
    ['bouchon-en-course', 'Course en cours'],
    ['bouchon-sans-position', 'La position du tricycle n’est pas encore disponible.'],
    ['bouchon-terminee', 'Course terminée'],
    ['bouchon-course-annulee', 'Course annulée'],
    ['inconnu-0000000000', 'Ce lien n’est pas disponible'],
    ['bouchon-erreur-serveur', 'La page ne peut pas se charger'],
    ['bouchon-trop-de-demandes', 'La page ne peut pas se charger'],
  ])('%s affiche « %s »', async (jeton, attendu) => {
    expect(texte(await ouvrir(`#${jeton}`))).toContain(attendu);
  });

  it('montre le chauffeur, le tricycle et l’heure du relevé', async () => {
    const page = texte(await ouvrir('#bouchon-acceptee'));
    for (const attendu of ['Modou', 'Tricycle 02 · DEMO-ZG-02', 'Position relevée à 10:25']) {
      expect(page).toContain(attendu);
    }
  });

  it('n’affiche ni numéro, ni montant, ni coordonnée, ni jeton', async () => {
    const page = await ouvrir('#bouchon-en-course');
    expect(texte(page)).not.toMatch(/\+221|FCFA|XOF|12[.,]56|16[.,]27|bouchon/);
    expect(page.innerHTML).not.toContain('bouchon-en-course');
  });

  it('ne montre ni chauffeur ni bouton une fois la course terminée', async () => {
    const page = await ouvrir('#bouchon-terminee');
    expect(texte(page)).not.toContain('Modou');
    expect(page.querySelector('button')).toBeNull();
  });

  it('n’appelle pas le cœur pour une adresse incomplète', async () => {
    const lire = vi.fn(lireBouchon);
    const page = await ouvrir('#abc', lire);
    expect(texte(page)).toContain('Ce lien n’est pas disponible');
    expect(lire).not.toHaveBeenCalled();
  });

  it('ne relit qu’à l’appui sur « Actualiser » et garde les informations après un échec', async () => {
    const lire = vi.fn(lireBouchon);
    const page = await ouvrir('#bouchon-acceptee', lire);
    expect(lire).toHaveBeenCalledTimes(1);
    lire.mockResolvedValueOnce({ type: 'erreur' });
    page.querySelector('button')?.click();
    await attendre();
    expect(lire).toHaveBeenCalledTimes(2);
    expect(texte(page)).toContain(
      'Impossible d’actualiser pour le moment. Dernières informations\u00a0:\u00a010:25.',
    );
    expect(texte(page)).toContain('Modou');
  });

  it('ignore un second appui pendant la demande et garde le focus', async () => {
    const lire = vi.fn(lireBouchon);
    const page = await ouvrir('#bouchon-acceptee', lire);
    lire.mockReturnValue(new Promise<Resultat>(() => undefined));
    page.querySelector('button')?.focus();
    page.querySelector('button')?.click();
    page.querySelector('button')?.click();
    expect(lire).toHaveBeenCalledTimes(2);
    expect(document.activeElement).toBe(page.querySelector('button'));
    expect(texte(page)).toContain('Actualisation…');
  });

  it('signale la perte du réseau et désactive « Actualiser »', async () => {
    const page = await ouvrir('#bouchon-acceptee');
    enLigne = false;
    fenetre.dispatchEvent(new Event('offline'));
    expect(texte(page)).toContain('Pas de réseau. Dernières informations\u00a0:\u00a010:25.');
    expect(page.querySelector('button')?.disabled).toBe(true);
    enLigne = true;
    fenetre.dispatchEvent(new Event('online'));
    expect(page.querySelector('button')?.disabled).toBe(false);
  });

  it('propose de réessayer après un premier échec', async () => {
    const lire = vi.fn(lireBouchon);
    lire.mockResolvedValueOnce({ type: 'erreur' });
    const page = await ouvrir('#bouchon-acceptee', lire);
    page.querySelector('button')?.click();
    await attendre();
    expect(texte(page)).toContain('Chauffeur en route');
  });

  it('change de course quand le fragment change, sans afficher la réponse en retard', async () => {
    let finir: (r: Resultat) => void = () => undefined;
    const lire = vi.fn(lireBouchon);
    lire.mockReturnValueOnce(new Promise<Resultat>((fin) => (finir = fin)));
    const page = await ouvrir('#bouchon-acceptee', lire);
    window.history.replaceState(null, '', '/#bouchon-course-annulee');
    fenetre.dispatchEvent(new Event('hashchange'));
    await attendre();
    finir(await lireBouchon('bouchon-acceptee'));
    await attendre();
    expect(texte(page)).toContain('Course annulée');
  });

  it('pose les valeurs reçues comme du texte', async () => {
    const page = await ouvrir('#bouchon-acceptee', async () => ({
      type: 'course',
      course: {
        phase: 'acceptee',
        prenom: '<img src=x>',
        tricycle: null,
        position: null,
        releveA: null,
      },
    }));
    expect(page.querySelector('img')).toBeNull();
    expect(texte(page)).toContain('<img src=x>');
  });
});

const ICI = { lat: 12.5681, lng: -16.2719 };
const LA = { lat: 12.575, lng: -16.265 };

/** Réponse « Chauffeur en route » à la position donnée. */
async function a(position: Position | null, heure = '2027-01-02T10:28:00Z'): Promise<Resultat> {
  return {
    type: 'course',
    course: {
      phase: 'acceptee',
      prenom: 'Modou',
      tricycle: null,
      position,
      releveA: position ? new Date(heure) : null,
    },
  };
}

describe('carte de la page du proche', () => {
  beforeEach(() => {
    enLigne = true;
  });

  const appuyer = async (page: HTMLElement) => {
    page.querySelector('button')?.click();
    await attendre();
  };

  it.each(['bouchon-acceptee', 'bouchon-sur-place', 'bouchon-en-course'])(
    '%s : carte à la position reçue, avec texte alternatif et attribution',
    async (jeton) => {
      const carte = fausseCarte();
      const page = await ouvrir(`#${jeton}`, lireBouchon, carte.creer);
      expect(carte.creer).toHaveBeenCalledTimes(1);
      expect(carte.creer.mock.calls[0]?.[1]).toEqual(ICI);
      expect(page.querySelector('.pw-plan')?.getAttribute('role')).toBe('img');
      expect(page.querySelector('.pw-plan')?.getAttribute('aria-label')).toBe(
        'Carte\u00a0: position du tricycle relevée à 10:25',
      );
      const lien = page.querySelector<HTMLAnchorElement>('.pw-attrib');
      expect(lien?.textContent).toBe('© les contributeurs d’OpenStreetMap');
      expect(lien?.href).toBe('https://www.openstreetmap.org/copyright');
      expect(lien?.rel).toContain('noreferrer');
    },
  );

  it.each([
    'bouchon-recherche',
    'bouchon-sans-position',
    'bouchon-terminee',
    'bouchon-course-annulee',
    'bouchon-erreur-serveur',
    'inconnu-0000000000',
  ])('%s : pas de carte', async (jeton) => {
    const carte = fausseCarte();
    const page = await ouvrir(`#${jeton}`, lireBouchon, carte.creer);
    expect(page.querySelector('.pw-carte, .pw-plan')).toBeNull();
    expect(carte.creer).not.toHaveBeenCalled();
  });

  it('déplace la même carte après « Actualiser »', async () => {
    const carte = fausseCarte();
    const lire = vi.fn(lireBouchon);
    const page = await ouvrir('#bouchon-acceptee', lire, carte.creer);
    const plan = page.querySelector('.pw-plan');
    lire.mockReturnValueOnce(a(LA));
    await appuyer(page);
    expect(carte.creer).toHaveBeenCalledTimes(1);
    expect(carte.placer).toHaveBeenLastCalledWith(LA);
    expect(page.querySelector('.pw-plan')).toBe(plan);
    expect(plan?.getAttribute('aria-label')).toContain('10:28');
    expect(page.textContent).toContain('Position relevée à 10:28');
  });

  it('garde la carte après un échec d’actualisation et sans réseau', async () => {
    const carte = fausseCarte();
    const lire = vi.fn(lireBouchon);
    const page = await ouvrir('#bouchon-acceptee', lire, carte.creer);
    lire.mockResolvedValueOnce({ type: 'erreur' });
    await appuyer(page);
    enLigne = false;
    fenetre.dispatchEvent(new Event('offline'));
    expect(page.querySelector('.pw-plan')).not.toBeNull();
    expect(carte.detruire).not.toHaveBeenCalled();
  });

  it.each<[string, () => Promise<Resultat>]>([
    ['la position disparaît', () => a(null)],
    ['la course se termine', () => lireBouchon('bouchon-terminee')],
    ['le lien expire', () => lireBouchon('inconnu-0000000000')],
  ])('détruit la carte quand %s', async (_, reponse) => {
    const carte = fausseCarte();
    const lire = vi.fn(lireBouchon);
    const page = await ouvrir('#bouchon-acceptee', lire, carte.creer);
    lire.mockReturnValueOnce(reponse());
    await appuyer(page);
    expect(page.querySelector('.pw-plan')).toBeNull();
    expect(carte.detruire).toHaveBeenCalledTimes(1);
  });

  it('garde l’heure seule si la carte ne peut pas être dessinée, et réessaie ensuite', async () => {
    const carte = fausseCarte();
    carte.creer.mockRejectedValueOnce(new Error('WebGL indisponible'));
    const page = await ouvrir('#bouchon-acceptee', lireBouchon, carte.creer);
    expect(page.querySelector('.pw-carte, .pw-plan')).toBeNull();
    expect(page.textContent).toContain('Position relevée à 10:25');
    await appuyer(page);
    expect(carte.creer).toHaveBeenCalledTimes(2);
    expect(page.querySelector('.pw-plan')).not.toBeNull();
  });

  it('détruit une carte prête après la disparition de la position', async () => {
    const carte = fausseCarte();
    let finir: () => void = () => undefined;
    carte.creer.mockReturnValueOnce(
      new Promise((fin) => (finir = () => fin({ placer: carte.placer, detruire: carte.detruire }))),
    );
    const lire = vi.fn(lireBouchon);
    const page = await ouvrir('#bouchon-acceptee', lire, carte.creer);
    lire.mockReturnValueOnce(a(null));
    await appuyer(page);
    finir();
    await attendre();
    expect(carte.detruire).toHaveBeenCalledTimes(1);
    expect(carte.placer).not.toHaveBeenCalled();
  });
});
