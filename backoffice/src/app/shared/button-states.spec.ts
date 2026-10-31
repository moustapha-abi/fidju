import globalStyles from '../../styles.css' with { loader: 'text' };

/**
 * État désactivé des boutons (charte §5, anomalie #125) : fond gris, texte gris foncé, pour
 * toutes les variantes, sans opacité, avec un contraste AA. La feuille de style globale est lue
 * telle quelle et analysée par le navigateur de test.
 */
describe('Boutons désactivés (feuille de style globale)', () => {
  let sheet: CSSStyleSheet;
  let style: HTMLStyleElement;

  const VARIANTS = ['btn-primary', 'btn-secondary', 'btn-dark'];

  beforeAll(() => {
    style = document.createElement('style');
    style.textContent = globalStyles;
    document.head.appendChild(style);
    sheet = style.sheet as CSSStyleSheet;
  });

  afterAll(() => style.remove());

  function styleRules(): CSSStyleRule[] {
    return Array.from(sheet.cssRules).filter(
      (rule): rule is CSSStyleRule => rule instanceof CSSStyleRule,
    );
  }

  function ruleFor(selector: string): CSSStyleRule {
    const found = styleRules().find((rule) =>
      rule.selectorText.split(',').some((part) => part.trim() === selector),
    );
    if (!found) {
      throw new Error(`Règle introuvable : ${selector}`);
    }
    return found;
  }

  /** Valeur d'une variable de `:root`, variables imbriquées résolues. */
  function token(name: string): string {
    const value = ruleFor(':root').style.getPropertyValue(name).trim();
    const nested = /^var\((--[\w-]+)\)$/.exec(value);
    return nested ? token(nested[1]) : value.toLowerCase();
  }

  function luminance(hex: string): number {
    const [r, g, b] = [1, 3, 5]
      .map((index) => parseInt(hex.slice(index, index + 2), 16) / 255)
      .map((c) => (c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4));
    return 0.2126 * r + 0.7152 * g + 0.0722 * b;
  }

  function contrast(a: string, b: string): number {
    const [light, dark] = [luminance(a), luminance(b)].sort((x, y) => y - x);
    return (light + 0.05) / (dark + 0.05);
  }

  function makeButton(variant: string, state: 'disabled' | 'busy'): HTMLButtonElement {
    const button = document.createElement('button');
    button.className = `btn ${variant}`;
    if (state === 'disabled') {
      button.disabled = true;
    } else {
      button.setAttribute('aria-disabled', 'true');
    }
    return button;
  }

  it('applique fond gris et texte gris foncé, sans contour ni opacité', () => {
    const rule = ruleFor('.btn:disabled');
    expect(rule.style.getPropertyValue('background')).toBe('var(--fj-disabled-bg)');
    expect(rule.style.getPropertyValue('color')).toBe('var(--fj-disabled-text)');
    expect(rule.style.getPropertyValue('box-shadow')).toBe('none');
    expect(rule.style.getPropertyValue('opacity')).toBe('');
    // Plus aucune opacité sur les boutons.
    for (const btnRule of styleRules().filter((r) => r.selectorText.includes('.btn'))) {
      expect(btnRule.style.getPropertyValue('opacity'), btnRule.selectorText).toBe('');
    }
  });

  it('prend ses couleurs dans la charte (gris-200, gris-600), contraste AA', () => {
    const background = token('--fj-disabled-bg');
    const text = token('--fj-disabled-text');
    expect(background).toBe('#e2e4db');
    expect(text).toBe('#5a5d55');
    const ratio = contrast(text, background);
    expect(ratio).toBeGreaterThanOrEqual(4.5);
    expect(ratio.toFixed(2)).toBe('5.22');
  });

  it.each(VARIANTS)('couvre la variante %s, désactivée ou en cours d’enregistrement', (variant) => {
    const rule = ruleFor('.btn:disabled');
    expect(makeButton(variant, 'disabled').matches(rule.selectorText)).toBe(true);
    expect(makeButton(variant, 'busy').matches(rule.selectorText)).toBe(true);
  });

  it('l’emporte sur les variantes, déclarées avant elle', () => {
    const rules = styleRules();
    const disabledIndex = rules.indexOf(ruleFor('.btn:disabled'));
    for (const variant of VARIANTS) {
      expect(rules.indexOf(ruleFor(`.${variant}`))).toBeLessThan(disabledIndex);
    }
  });

  it('ne change pas de fond au survol quand le bouton est inactif', () => {
    const hoverRules = styleRules().filter(
      (rule) => rule.selectorText.includes('.btn') && rule.selectorText.includes(':hover'),
    );
    expect(hoverRules.length).toBeGreaterThan(0);
    for (const rule of hoverRules) {
      const withoutHover = rule.selectorText.replace(':hover', '');
      for (const variant of VARIANTS) {
        expect(makeButton(variant, 'disabled').matches(withoutHover), rule.selectorText).toBe(
          false,
        );
        expect(makeButton(variant, 'busy').matches(withoutHover), rule.selectorText).toBe(false);
      }
    }
  });
});
