import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';

import { HOME_PATH } from '../layout/navigation';

/**
 * « Retour à l'accueil » après un refus 403 (ADR 0063, décision 6). Un refus 403 n'a pas de
 * réessai possible : l'écran ne reste pas sans issue, le lien ramène à l'accueil du back-office
 * (« Flotte en direct », ouverte à tous les rôles). Placé là où le bouton « Réessayer » est
 * absent faute de sens ; le refus 401 propose, lui, « Se reconnecter ».
 */
@Component({
  selector: 'fj-back-home',
  imports: [RouterLink, TranslatePipe],
  template: `
    <a
      class="btn btn-secondary"
      [class.btn-small]="small()"
      data-testid="back-home"
      [routerLink]="['/', homePath]"
    >
      {{ 'common.backHome' | translate }}
    </a>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class BackHome {
  /** Version compacte, pour une erreur en ligne sous une liste ou dans un volet. */
  readonly small = input(false);

  protected readonly homePath = HOME_PATH;
}
