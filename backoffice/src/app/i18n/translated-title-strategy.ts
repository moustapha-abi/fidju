import { inject, Injectable } from '@angular/core';
import { Title } from '@angular/platform-browser';
import { RouterStateSnapshot, TitleStrategy } from '@angular/router';
import { TranslateService } from '@ngx-translate/core';

/**
 * Le `title` des routes contient une clé de traduction ; le titre de l'onglet
 * devient « <page> · FIDJU ».
 */
@Injectable({ providedIn: 'root' })
export class TranslatedTitleStrategy extends TitleStrategy {
  private readonly title = inject(Title);
  private readonly translate = inject(TranslateService);

  override updateTitle(snapshot: RouterStateSnapshot): void {
    const pageKey = this.buildTitle(snapshot);
    const keys = pageKey ? ['app.name', pageKey] : ['app.name'];

    this.translate.get(keys).subscribe((texts: Record<string, string>) => {
      const app = texts['app.name'];
      this.title.setTitle(
        pageKey ? this.translate.instant('app.pageTitle', { page: texts[pageKey], app }) : app,
      );
    });
  }
}
