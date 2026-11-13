import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';

import { AuthService } from '../../auth/auth.service';
import { BackofficeRole } from '../../auth/roles';

/** Vue de la page « Courses » : toutes les courses, ou les courses terminées non payées. */
export type RidesView = 'all' | 'unpaid';

/** Valeur du paramètre d'URL `vue` qui ouvre la vue « Non payées ». */
export const UNPAID_VIEW_PARAM = 'non-payees';

/**
 * Rôles du contrat (`x-roles`) de `listUnpaidRides`. ADMIN y figure, mais n'ouvre pas la page
 * « Courses » (`listRides`, sans ADMIN) : le menu n'est pas modifié.
 */
export const UNPAID_RIDE_ROLES: readonly BackofficeRole[] = [
  'OPERATOR',
  'FLEET_MANAGER',
  'SUPPORT',
  'ADMIN',
];

/**
 * Onglets de la page « Courses » (maquette du prototype, « Toutes les courses » et « Non
 * payées ») : deux liens vers la même page, la vue étant portée par l'URL (`?vue=non-payees`),
 * pour qu'elle survive à un rechargement et au bouton « Précédent ». Le lien de la vue affichée
 * porte `aria-current="page"`. L'onglet « Non payées » n'est montré qu'aux rôles de
 * `listUnpaidRides`.
 */
@Component({
  selector: 'fj-rides-tabs',
  imports: [TranslatePipe, RouterLink],
  template: `
    <nav class="tabs" [attr.aria-label]="'rides.tabs.label' | translate">
      <a
        class="tab"
        routerLink="/courses"
        [attr.aria-current]="active() === 'all' ? 'page' : null"
        data-testid="rides-tab-all"
        >{{ 'rides.tabs.all' | translate }}</a
      >
      @if (canSeeUnpaid()) {
        <a
          class="tab"
          routerLink="/courses"
          [queryParams]="{ vue: unpaidParam }"
          [attr.aria-current]="active() === 'unpaid' ? 'page' : null"
          data-testid="rides-tab-unpaid"
          >{{ 'rides.tabs.unpaid' | translate }}</a
        >
      }
    </nav>
  `,
  styles: `
    :host {
      display: block;
      margin-bottom: 16px;
    }

    .tabs {
      display: flex;
      gap: 8px;
    }

    /* Onglet (charte : onglet actif jaune, texte noir, 11,1:1) ; zone de 48 px de haut. */
    .tab {
      display: inline-flex;
      align-items: center;
      min-height: 48px;
      padding: 0 18px;
      border-radius: 14px;
      background: var(--fj-surface);
      box-shadow: inset 0 0 0 1px var(--fj-border-strong);
      color: var(--fj-text);
      font-weight: 600;
      text-decoration: none;
    }

    .tab:hover:not([aria-current='page']) {
      background: var(--fj-field-bg);
    }

    .tab[aria-current='page'] {
      background: var(--fj-yellow);
      box-shadow: none;
      color: var(--fj-black);
      font-weight: 700;
    }

    .tab:focus-visible {
      outline: 3px solid var(--fj-black);
      outline-offset: 2px;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RidesTabs {
  private readonly auth = inject(AuthService);

  /** Vue affichée. */
  readonly active = input.required<RidesView>();

  protected readonly unpaidParam = UNPAID_VIEW_PARAM;
  protected readonly canSeeUnpaid = computed(() => this.auth.hasAnyRole(UNPAID_RIDE_ROLES));
}
