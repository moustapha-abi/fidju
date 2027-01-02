// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { repondre } from '../bouchon/reponses.js';
import { lireTrajet, Resultat } from '../src/api.js';
import { demarrer } from '../src/page.js';

const lireBouchon = (jeton: string) =>
  lireTrajet(jeton, async () => {
    const { status, corps } = repondre(jeton);
    return new Response(JSON.stringify(corps), { status });
  });

let enLigne = true;

async function ouvrir(
  fragment: string,
  lire: (jeton: string) => Promise<Resultat> = lireBouchon,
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
      course: { phase: 'acceptee', prenom: '<img src=x>', tricycle: null, releveA: null },
    }));
    expect(page.querySelector('img')).toBeNull();
    expect(texte(page)).toContain('<img src=x>');
  });
});
