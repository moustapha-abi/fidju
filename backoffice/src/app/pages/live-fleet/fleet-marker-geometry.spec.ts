import globalStyles from '../../../styles.css' with { loader: 'text' };

import {
  FLEET_DISC_SIZE,
  FLEET_MARKER_HIT_PADDING,
  FLEET_MARKER_HIT_SIZE,
  FLEET_MARKER_OFFSET_X,
} from './fleet-marker-geometry';

/**
 * Repère d'un tricycle sur la carte « Flotte en direct » : zone cliquable d'au moins 48 × 48 px
 * (zone tactile minimale, CLAUDE.md) autour du disque visible de 36 px, centre du disque sur la
 * position. Le navigateur de test ne calcule pas les tailles : la feuille de style globale est lue
 * telle quelle et ses règles sont confrontées à la géométrie utilisée par la carte.
 */
describe('Repère de tricycle (Flotte en direct)', () => {
  let sheet: CSSStyleSheet;
  let style: HTMLStyleElement;

  beforeAll(() => {
    style = document.createElement('style');
    style.textContent = globalStyles;
    document.head.appendChild(style);
    sheet = style.sheet as CSSStyleSheet;
  });

  afterAll(() => style.remove());

  function ruleFor(selector: string): CSSStyleDeclaration {
    const found = Array.from(sheet.cssRules)
      .filter((rule): rule is CSSStyleRule => rule instanceof CSSStyleRule)
      .find((rule) => rule.selectorText.split(',').some((part) => part.trim() === selector));
    if (!found) {
      throw new Error(`Règle introuvable : ${selector}`);
    }
    return found.style;
  }

  function pixels(value: string): number {
    const match = /^(\d+(?:\.\d+)?)px$/.exec(value.trim());
    if (!match) {
      throw new Error(`Longueur en pixels attendue : « ${value} »`);
    }
    return Number(match[1]);
  }

  it('offre une zone interactive d’au moins 48 × 48 px', () => {
    const marker = ruleFor('.fj-fleet-marker');
    expect(FLEET_MARKER_HIT_SIZE).toBeGreaterThanOrEqual(48);
    expect(pixels(marker.minWidth)).toBeGreaterThanOrEqual(FLEET_MARKER_HIT_SIZE);
    expect(pixels(marker.minHeight)).toBeGreaterThanOrEqual(FLEET_MARKER_HIT_SIZE);
    // Marge comprise dans la taille minimale.
    expect(marker.boxSizing).toBe('border-box');
    expect(marker.cursor).toBe('pointer');
  });

  it('garde le disque visible de 36 px, centré verticalement dans la zone', () => {
    const disc = ruleFor('.fj-fleet-disc');
    expect(pixels(disc.height)).toBe(FLEET_DISC_SIZE);
    expect(pixels(disc.minWidth)).toBe(FLEET_DISC_SIZE);
    expect(ruleFor('.fj-fleet-marker').alignItems).toBe('center');
  });

  it('fixe la largeur du disque à 36 px, quel que soit son texte', () => {
    // Le décalage du `Marker` suppose un disque de 36 px exactement : un texte long ne doit pas
    // l'élargir, sinon son centre visible quitte la position du tricycle.
    const disc = ruleFor('.fj-fleet-disc');
    expect(pixels(disc.width)).toBe(FLEET_DISC_SIZE);
    expect(pixels(disc.minWidth)).toBe(FLEET_DISC_SIZE);
    expect(pixels(disc.maxWidth)).toBe(FLEET_DISC_SIZE);
    expect(disc.boxSizing).toBe('border-box');
    expect(disc.flexShrink).toBe('0');
    expect(disc.flexGrow).toBe('0');
  });

  it('déborde du disque de 6 px à gauche, autant qu’en hauteur', () => {
    const marker = ruleFor('.fj-fleet-marker');
    expect(pixels(marker.paddingLeft)).toBe(FLEET_MARKER_HIT_PADDING);
    expect(FLEET_MARKER_HIT_PADDING * 2 + FLEET_DISC_SIZE).toBe(FLEET_MARKER_HIT_SIZE);
  });

  it('place le centre du disque sur la position du tricycle', () => {
    // Ancre `left` : le bord gauche du repère tombe sur la position, puis le décalage le ramène
    // de la marge et d'un demi-disque.
    const discCenterFromLeftEdge = FLEET_MARKER_HIT_PADDING + FLEET_DISC_SIZE / 2;
    expect(FLEET_MARKER_OFFSET_X + discCenterFromLeftEdge).toBe(0);
    expect(FLEET_MARKER_OFFSET_X).toBe(-24);
  });
});
