import { Injectable, Provider } from '@angular/core';
import {
  provideTranslateLoader,
  provideTranslateService,
  TranslateLoader,
  TranslationObject,
} from '@ngx-translate/core';
import { Observable, of } from 'rxjs';

import fr from './fr.json';

/**
 * Le back-office est en français seul (ADR 0016). Une autre langue demanderait
 * une nouvelle décision ; elle s'ajouterait ici par un fichier de traduction.
 */
export const DEFAULT_LANGUAGE = 'fr';

/** Fichier de traduction, embarqué dans le paquet : aucun appel réseau au démarrage. */
export const TRANSLATIONS: TranslationObject = fr;

@Injectable()
export class BundledTranslateLoader implements TranslateLoader {
  /** Toute langue demandée reçoit les textes français. */
  getTranslation(): Observable<TranslationObject> {
    return of(TRANSLATIONS);
  }
}

export function provideI18n(): Provider[] {
  return provideTranslateService({
    loader: provideTranslateLoader(BundledTranslateLoader),
    lang: DEFAULT_LANGUAGE,
    fallbackLang: DEFAULT_LANGUAGE,
  });
}
