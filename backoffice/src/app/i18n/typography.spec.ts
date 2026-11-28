import fr from './fr.json';

/**
 * Typographie française des textes du back-office (#177, charte section 3) :
 * espace insécable U+00A0 devant « : ; ! ? », à l'intérieur des guillemets « » et entre un
 * nombre et son unité, même en toutes lettres (ADR 0051), sans les noms comptés.
 * Les espaces fines (U+202F) et le trait d'union insécable (U+2011) ne
 * sont pas utilisés : leur rendu n'est pas vérifié dans la police Outfit embarquée.
 */

const NBSP = '\u00a0';

/** Unités de mesure précédées d'un nombre ou d'un paramètre d'interpolation (`{{km}} km`). */
const UNIT_AFTER_ORDINARY_SPACE =
  /(?:\d|\}\}) (?:s|min|h|km|m|j|FCFA|%|secondes?|minutes?|heures?|jours?|semaines?|mois|ans?|années?|mètres?|kilomètres?|francs? CFA)(?![\p{L}\d])/u;

interface Entry {
  readonly key: string;
  readonly value: string;
}

function flatten(node: unknown, prefix = ''): Entry[] {
  if (typeof node === 'string') {
    return [{ key: prefix, value: node }];
  }
  return Object.entries(node as Record<string, unknown>).flatMap(([key, value]) =>
    flatten(value, prefix ? `${prefix}.${key}` : key),
  );
}

/** Retire ce qui ne relève pas de la typographie : paramètres, URL, heures (`10:30`). */
function prose(value: string): string {
  return value
    .replace(/\{\{[^}]*\}\}/g, (param) => 'X'.repeat(param.length))
    .replace(/[a-z][a-z0-9+.-]*:\/\/\S+/gi, (url) => 'X'.repeat(url.length))
    .replace(/(\d):(?=\d)/g, '$1X');
}

/** Écarts à la règle d'un texte, décrits pour le message d'échec. */
function typographyIssues(value: string): string[] {
  const text = prose(value);
  const issues: string[] = [];
  for (let i = 0; i < text.length; i++) {
    const char = text[i];
    if (':;!?»'.includes(char) && i > 0 && text[i - 1] !== NBSP) {
      issues.push(`« ${char} » sans espace insécable avant (position ${i})`);
    }
    if (char === '«' && text[i + 1] !== NBSP) {
      issues.push(`« « » sans espace insécable après (position ${i})`);
    }
  }
  if (text.length > 0 && ':;!?»'.includes(text[0])) {
    issues.push(`« ${text[0]} » en début de texte`);
  }
  if (UNIT_AFTER_ORDINARY_SPACE.test(value)) {
    issues.push('espace ordinaire entre un nombre et son unité');
  }
  if (/[\u202f\u2011]/.test(value)) {
    issues.push('espace fine U+202F ou trait d’union insécable U+2011');
  }
  return issues;
}

describe('Typographie française des textes', () => {
  const entries = flatten(fr);

  it('parcourt tout le fichier de traduction', () => {
    expect(entries.length).toBeGreaterThan(100);
  });

  it('respecte les espaces insécables dans chaque texte de fr.json', () => {
    const failures = entries
      .map(({ key, value }) => ({ key, issues: typographyIssues(value) }))
      .filter(({ issues }) => issues.length > 0)
      .map(({ key, issues }) => `${key} : ${issues.join(', ')}`);
    expect(failures).toEqual([]);
  });

  describe('règle', () => {
    it('accepte les textes conformes', () => {
      expect(typographyIssues(`Tarif${NBSP}: {{amount}}${NBSP}FCFA.`)).toEqual([]);
      expect(typographyIssues(`Zone «${NBSP}{{name}}${NBSP}» enregistrée${NBSP}?`)).toEqual([]);
      expect(typographyIssues(`Réessayez${NBSP}; puis${NBSP}!`)).toEqual([]);
    });

    it('ignore les heures, les URL et les paramètres', () => {
      expect(typographyIssues('Début à 10:30')).toEqual([]);
      expect(typographyIssues('Voir https://fidju.sn/aide?x=1')).toEqual([]);
      expect(typographyIssues('{{a:b}}')).toEqual([]);
    });

    it('refuse une espace ordinaire ou une absence d’espace devant « : ; ! ? »', () => {
      for (const char of [':', ';', '!', '?']) {
        expect(typographyIssues(`Texte ${char} suite`)).toHaveLength(1);
        expect(typographyIssues(`Texte${char} suite`)).toHaveLength(1);
      }
    });

    it('refuse une espace ordinaire à l’intérieur des guillemets', () => {
      expect(typographyIssues('le statut « Annulée »')).toHaveLength(2);
      expect(typographyIssues('le statut «Annulée»')).toHaveLength(2);
    });

    it('refuse une espace ordinaire entre un nombre et son unité', () => {
      expect(typographyIssues('{{km}} km')).toHaveLength(1);
      expect(typographyIssues('500 FCFA')).toHaveLength(1);
      expect(typographyIssues('10 min')).toHaveLength(1);
      for (const unit of [
        'seconde',
        'secondes',
        'minute',
        'minutes',
        'heure',
        'heures',
        'jour',
        'jours',
        'semaine',
        'semaines',
        'mois',
        'an',
        'ans',
        'année',
        'années',
        'mètre',
        'mètres',
        'kilomètre',
        'kilomètres',
        'franc CFA',
        'francs CFA',
      ]) {
        expect(typographyIssues(`10 ${unit}`)).toHaveLength(1);
        expect(typographyIssues(`10${NBSP}${unit}`)).toEqual([]);
        expect(typographyIssues(`{{value}} ${unit}`)).toHaveLength(1);
        expect(typographyIssues(`{{value}}${NBSP}${unit}`)).toEqual([]);
      }
    });

    it('conserve les espaces ordinaires devant les noms comptés', () => {
      for (const text of ['{{max}} caractères', '9 chiffres', '10 courses', '2 comptes']) {
        expect(typographyIssues(text)).toEqual([]);
      }
    });

    it('refuse les espaces fines et le trait d’union insécable', () => {
      expect(typographyIssues('Tarif\u202f: 500\u00a0FCFA')).toHaveLength(2);
      expect(typographyIssues('entre\u2011temps')).toHaveLength(1);
    });
  });
});
