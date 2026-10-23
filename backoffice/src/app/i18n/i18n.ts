import { Injectable, Provider } from '@angular/core';
import {
  provideTranslateLoader,
  provideTranslateService,
  TranslateLoader,
  TranslationObject,
} from '@ngx-translate/core';
import { Observable, of } from 'rxjs';

import fr from './fr.json';
import wo from './wo.json';

/** Langues de l'interface. Le français est la langue de référence. */
export const SUPPORTED_LANGUAGES = ['fr', 'wo'] as const;
export type Language = (typeof SUPPORTED_LANGUAGES)[number];

export const DEFAULT_LANGUAGE: Language = 'fr';

/** Fichiers de traduction, embarqués dans le paquet : aucun appel réseau au démarrage. */
export const TRANSLATIONS: Readonly<Record<Language, TranslationObject>> = { fr, wo };

function isLanguage(lang: string): lang is Language {
  return (SUPPORTED_LANGUAGES as readonly string[]).includes(lang);
}

@Injectable()
export class BundledTranslateLoader implements TranslateLoader {
  getTranslation(lang: string): Observable<TranslationObject> {
    return of(TRANSLATIONS[isLanguage(lang) ? lang : DEFAULT_LANGUAGE]);
  }
}

export function provideI18n(): Provider[] {
  return provideTranslateService({
    loader: provideTranslateLoader(BundledTranslateLoader),
    lang: DEFAULT_LANGUAGE,
    fallbackLang: DEFAULT_LANGUAGE,
  });
}
