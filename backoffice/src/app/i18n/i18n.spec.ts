import { TranslationObject } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';

import { NAVIGATION } from '../layout/navigation';
import { BundledTranslateLoader, DEFAULT_LANGUAGE, TRANSLATIONS } from './i18n';

function flattenKeys(object: TranslationObject, prefix = ''): string[] {
  return Object.entries(object).flatMap(([key, value]) => {
    const path = prefix ? `${prefix}.${key}` : key;
    return value !== null && typeof value === 'object' && !Array.isArray(value)
      ? flattenKeys(value as TranslationObject, path)
      : [path];
  });
}

describe('Traductions', () => {
  const frKeys = flattenKeys(TRANSLATIONS.fr).sort();

  it('utilise le français par défaut', () => {
    expect(DEFAULT_LANGUAGE).toBe('fr');
  });

  it('a les mêmes clés en wolof qu’en français', () => {
    expect(flattenKeys(TRANSLATIONS.wo).sort()).toEqual(frKeys);
  });

  it('traduit chaque entrée du menu', () => {
    for (const item of NAVIGATION) {
      expect(frKeys).toContain(item.labelKey);
    }
  });

  it('n’a aucun texte vide en français', () => {
    const values = frKeys.map((key) =>
      key
        .split('.')
        .reduce<unknown>((node, part) => (node as TranslationObject)[part], TRANSLATIONS.fr),
    );
    for (const value of values) {
      expect(typeof value === 'string' && value.trim().length > 0).toBe(true);
    }
  });

  it('se replie sur le français pour une langue inconnue', async () => {
    const loader = new BundledTranslateLoader();
    expect(await firstValueFrom(loader.getTranslation('xx'))).toBe(TRANSLATIONS.fr);
    expect(await firstValueFrom(loader.getTranslation('wo'))).toBe(TRANSLATIONS.wo);
  });
});
