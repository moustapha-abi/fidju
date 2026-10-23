import { TestBed } from '@angular/core/testing';
import { TranslateService, TranslationObject } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';

import { NAVIGATION } from '../layout/navigation';
import fr from './fr.json';
import { BundledTranslateLoader, DEFAULT_LANGUAGE, provideI18n, TRANSLATIONS } from './i18n';

function flattenKeys(object: TranslationObject, prefix = ''): string[] {
  return Object.entries(object).flatMap(([key, value]) => {
    const path = prefix ? `${prefix}.${key}` : key;
    return value !== null && typeof value === 'object' && !Array.isArray(value)
      ? flattenKeys(value as TranslationObject, path)
      : [path];
  });
}

describe('Traductions', () => {
  const frKeys = flattenKeys(TRANSLATIONS).sort();

  it('utilise le français par défaut', () => {
    expect(DEFAULT_LANGUAGE).toBe('fr');
  });

  it('charge les textes français au démarrage', async () => {
    TestBed.configureTestingModule({ providers: [provideI18n()] });
    const translate = TestBed.inject(TranslateService);

    expect(translate.getCurrentLang()).toBe('fr');
    expect(await firstValueFrom(translate.get('app.name'))).toBe(fr.app.name);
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
        .reduce<unknown>((node, part) => (node as TranslationObject)[part], TRANSLATIONS),
    );
    for (const value of values) {
      expect(typeof value === 'string' && value.trim().length > 0).toBe(true);
    }
  });

  it('sert les textes français pour toute langue demandée', async () => {
    const loader = new BundledTranslateLoader();
    expect(await firstValueFrom(loader.getTranslation())).toBe(TRANSLATIONS);
  });
});
