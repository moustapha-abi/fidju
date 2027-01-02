/*
 * La carte survit aux réaffichages de l'écran (« Actualiser », réseau coupé) : son élément est
 * gardé et remis en place, la bibliothèque n'est pas rechargée. Sans dépendance à MapLibre.
 */
import type { Position } from '../course.js';

export interface Carte {
  /** Déplace le marqueur du tricycle et recentre la carte dessus. */
  placer(position: Position): void;
  detruire(): void;
}

export type CreerCarte = (plan: HTMLElement, position: Position) => Promise<Carte>;

export interface VueCarte {
  /** Élément de la carte à la position donnée, ou `null` si elle ne peut pas être dessinée. */
  plan(position: Position, libelle: string): HTMLElement | null;
  retirer(): void;
  reessayer(): void;
}

interface Instance {
  plan: HTMLElement;
  position: Position;
  carte: Carte | null;
}

export function vueCarte(creer: CreerCarte, surEchec: () => void): VueCarte {
  let instance: Instance | null = null;
  let enEchec = false;

  function nouvelle(position: Position): Instance {
    const plan = document.createElement('div');
    plan.className = 'pw-plan';
    /* Image avec son texte alternatif : le contenu dessiné n'est pas lu. */
    plan.setAttribute('role', 'img');
    const creee: Instance = { plan, position, carte: null };
    /* Après la pose de l'élément dans la page : MapLibre mesure son conteneur. */
    void Promise.resolve()
      .then(() => creer(plan, creee.position))
      .then(
        (carte) => {
          if (instance !== creee) {
            carte.detruire();
            return;
          }
          creee.carte = carte;
          carte.placer(creee.position);
        },
        () => {
          if (instance !== creee) return;
          instance = null;
          enEchec = true;
          surEchec();
        },
      );
    return creee;
  }

  return {
    plan(position, libelle) {
      if (enEchec) return null;
      if (instance) {
        instance.position = position;
        instance.carte?.placer(position);
      } else {
        instance = nouvelle(position);
      }
      instance.plan.setAttribute('aria-label', libelle);
      return instance.plan;
    },
    retirer() {
      instance?.carte?.detruire();
      instance = null;
      enEchec = false;
    },
    reessayer() {
      enEchec = false;
    },
  };
}
