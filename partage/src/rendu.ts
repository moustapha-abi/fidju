import type { VueCarte } from './carte/vue.js';
import type { Course, Phase } from './course.js';
import type { Ecran } from './ecran.js';
import { heureDakar } from './heure.js';
import { icone, NomIcone } from './icones.js';
import { CleTexte, t } from './textes.fr.js';

export interface Contexte {
  enLigne: boolean;
  /** Relit la course : « Actualiser » et « Réessayer ». */
  relire: () => void;
  /** Carte gardée d'un affichage à l'autre. */
  carte: VueCarte;
}

/** Page de licence des données cartographiques : simple lien, rien n'en est chargé. */
const OSM = 'https://www.openstreetmap.org/copyright';

const STATUTS: Record<
  Exclude<Phase, 'terminee' | 'annulee'>,
  { icone: NomIcone; titre: CleTexte; texte: CleTexte }
> = {
  recherche: { icone: 'attente', titre: 'web.st.recherche', texte: 'web.st.rechercheTexte' },
  acceptee: { icone: 'horloge', titre: 'web.st.acceptee', texte: 'web.st.accepteeTexte' },
  surplace: { icone: 'repere', titre: 'web.st.surplace', texte: 'web.st.surplaceTexte' },
  encourse: { icone: 'navigation', titre: 'web.st.encourse', texte: 'web.st.encourseTexte' },
};

type Enfant = Node | string | null;

/* Les valeurs reçues du cœur sont toujours posées comme du texte, jamais comme du HTML. */
function el<K extends keyof HTMLElementTagNameMap>(
  balise: K,
  classes = '',
  ...enfants: Enfant[]
): HTMLElementTagNameMap[K] {
  const element = document.createElement(balise);
  if (classes) element.className = classes;
  element.append(...enfants.filter((e): e is Node | string => e !== null));
  return element;
}

/** Texte d'une clé dont l'emplacement `{h}` est mis en gras. */
function avecHeure(cle: CleTexte, heure: string): HTMLElement {
  const [avant = '', apres = ''] = t(cle).split('{h}');
  return el('span', '', avant, el('b', '', heure), apres);
}

function bouton(
  classes: string,
  cle: CleTexte,
  nom: NomIcone,
  action: () => void,
): HTMLButtonElement {
  const b = el('button', `btn ${classes}`, icone(nom, 22), el('span', '', t(cle)));
  b.type = 'button';
  b.id = 'relire';
  b.addEventListener('click', action);
  return b;
}

/** Message seul : chargement, échec, lien indisponible, course close. */
function message(
  visuel: Node,
  titre: CleTexte,
  texte: CleTexte | null,
  action: HTMLElement | null = null,
): HTMLElement {
  return el(
    'div',
    'pw-message',
    visuel,
    el('h1', '', t(titre)),
    texte ? el('p', '', t(texte)) : null,
    action,
  );
}

function rond(nom: NomIcone, couleur: 'gris' | 'vert' | 'rouge'): HTMLElement {
  return el('span', `icone-ronde ${couleur}`, icone(nom, 32));
}

function carteChauffeur(course: Course): HTMLElement | null {
  const { prenom, tricycle } = course;
  if (prenom === null && tricycle === null) return null;
  const engin = tricycle
    ? [tricycle.numero ? t('web.tricycle', { n: tricycle.numero }) : null, tricycle.plaque]
        .filter((partie) => partie !== null)
        .join(' · ')
    : null;
  const avatar = prenom ? el('span', 'avatar', prenom.charAt(0).toLocaleUpperCase('fr')) : null;
  avatar?.setAttribute('aria-hidden', 'true');
  return el(
    'section',
    'chauffeur',
    avatar,
    el(
      'div',
      '',
      el('small', '', t('web.chauffeur')),
      prenom ? el('b', '', prenom) : null,
      engin ? el('span', '', engin) : null,
    ),
  );
}

function attribution(): HTMLAnchorElement {
  const lien = el('a', 'pw-attrib', el('span', '', t('web.attribution')));
  lien.id = 'attribution';
  lien.href = OSM;
  lien.target = '_blank';
  lien.rel = 'noopener noreferrer';
  return lien;
}

/** La carte et l'heure du relevé ; l'heure seule si la carte ne peut pas être dessinée. */
function position(course: Course, carte: VueCarte): HTMLElement | null {
  if (course.position && course.releveA) {
    const heure = heureDakar(course.releveA);
    const releve = el('p', 'pw-releve', icone('horloge', 22), avecHeure('web.releve', heure));
    const plan = carte.plan(course.position, t('web.carteA11y', { h: heure }));
    if (!plan) return releve;
    return el('section', 'pw-carte', el('div', 'pw-cadre', plan, attribution()), releve);
  }
  carte.retirer();
  /* Sans chauffeur attribué, il n'y a pas de position à attendre. */
  if (course.prenom === null && course.tricycle === null) return null;
  return el(
    'p',
    'msg msg-info pw-sanspos',
    icone('repere', 22),
    el('span', '', t('web.sansPosition')),
  );
}

function corpsCourse(
  ecran: Extract<Ecran, { type: 'course' }>,
  contexte: Contexte,
): HTMLElement {
  const { course } = ecran;
  /* Course close : plus de position, la carte est détruite. */
  if (course.phase === 'terminee' || course.phase === 'annulee') contexte.carte.retirer();
  if (course.phase === 'terminee') {
    return message(rond('valide', 'vert'), 'web.st.terminee', 'web.st.termineeTexte');
  }
  if (course.phase === 'annulee') {
    return message(rond('fermer', 'gris'), 'web.st.annulee', 'web.st.annuleeTexte');
  }
  const statut = STATUTS[course.phase];
  const heure = heureDakar(course.releveA ?? ecran.lueA);
  const avis = !contexte.enLigne
    ? el(
        'p',
        'msg msg-hl pw-avis',
        icone('horsreseau', 22),
        el('span', '', t('web.hl', { h: heure })),
      )
    : ecran.enEchec
      ? el(
          'p',
          'msg msg-err pw-avis',
          icone('erreur', 22),
          el('span', '', t('web.actualiserEchec', { h: heure })),
        )
      : null;
  const actualiser = bouton(
    'btn-s',
    ecran.enCours ? 'web.actualisation' : 'web.actualiser',
    'actualiser',
    contexte.relire,
  );
  actualiser.disabled = !contexte.enLigne;
  /* Pendant la demande, le bouton garde le focus : il n'est pas désactivé. */
  if (ecran.enCours) actualiser.setAttribute('aria-disabled', 'true');
  const situation = position(course, contexte.carte);
  return el(
    'div',
    situation?.classList.contains('pw-carte') ? 'pw-corps avec-carte' : 'pw-corps',
    avis,
    el(
      'div',
      'pw-statut',
      icone(statut.icone, 28),
      el('div', '', el('h1', '', t(statut.titre)), el('p', '', t(statut.texte))),
    ),
    carteChauffeur(course),
    situation,
    actualiser,
  );
}

export function rendre(cible: HTMLElement, ecran: Ecran, contexte: Contexte): void {
  const focus = cible.contains(document.activeElement) ? document.activeElement?.id : undefined;
  let corps: HTMLElement;
  if (ecran.type !== 'course') contexte.carte.retirer();
  switch (ecran.type) {
    case 'chargement': {
      const tourne = el('span', 'spinner');
      tourne.setAttribute('aria-hidden', 'true');
      corps = message(tourne, 'web.chargement', null);
      break;
    }
    case 'echec':
      corps = message(
        contexte.enLigne ? rond('erreur', 'rouge') : rond('horsreseau', 'gris'),
        'web.echecTitre',
        contexte.enLigne ? 'web.echecTexte' : 'web.echecHl',
        bouton('btn-p', 'web.reessayer', 'actualiser', contexte.relire),
      );
      break;
    case 'indisponible':
      corps = message(rond('info', 'gris'), 'web.indispoTitre', 'web.indispoTexte');
      break;
    case 'course':
      corps = corpsCourse(ecran, contexte);
      break;
  }
  cible.replaceChildren(corps);
  if (focus) cible.querySelector<HTMLElement>(`#${focus}`)?.focus();
}

/** Phrase lue par un lecteur d'écran quand l'écran change. */
export function annonce(ecran: Ecran, enLigne: boolean): string {
  switch (ecran.type) {
    case 'chargement':
      return t('web.chargement');
    case 'echec':
      return t('web.echecTitre');
    case 'indisponible':
      return t('web.indispoTitre');
    case 'course': {
      const { phase, releveA } = ecran.course;
      if (phase === 'terminee') return t('web.st.terminee');
      if (phase === 'annulee') return t('web.st.annulee');
      if (ecran.enCours) return t('web.actualisation');
      const heure = heureDakar(releveA ?? ecran.lueA);
      if (!enLigne) return t('web.hl', { h: heure });
      if (ecran.enEchec) return t('web.actualiserEchec', { h: heure });
      const releve = releveA ? ` ${t('web.releve', { h: heure })}` : '';
      return `${t(STATUTS[phase].titre)}.${releve}`;
    }
  }
}
