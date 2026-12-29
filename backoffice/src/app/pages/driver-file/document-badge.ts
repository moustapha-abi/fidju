import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';

import { DriverDocument } from '../../api/driver-document.models';
import { daysSinceExpiry } from './driver-file-format';

/**
 * État d'une pièce, écrit en clair. « Expiré » est en noir avec une icône (le rouge reste aux
 * erreurs et aux alertes de sécurité, charte). `document` absent : aucune pièce de ce type.
 */
@Component({
  selector: 'fj-document-badge',
  imports: [TranslatePipe],
  template: `
    @if (!document()) {
      <span class="doc-badge absent">{{ 'bo.dc.etat.absente' | translate }}</span>
    } @else if (document()?.status === 'REPLACED') {
      <span class="doc-badge replaced">{{ 'bo.dc.etat.remplacee' | translate }}</span>
    } @else if (expired()) {
      <span class="doc-badge expired">
        <svg viewBox="0 0 24 24" width="14" height="14" aria-hidden="true" focusable="false">
          <path d="M12 3 2 21h20zM12 10v5M12 17.5v.5" />
        </svg>
        {{ 'bo.dc.etat.expire' | translate }}
      </span>
    } @else {
      <span class="doc-badge current">{{ 'bo.dc.etat.enVigueur' | translate }}</span>
    }
  `,
  styles: `
    .doc-badge {
      display: inline-flex;
      align-items: center;
      gap: 5px;
      padding: 3px 10px;
      border-radius: 999px;
      font-size: 0.8rem;
      font-weight: 700;
      white-space: nowrap;
    }

    .current {
      background: var(--fj-green);
      color: var(--fj-on-green);
    }

    .expired {
      background: var(--fj-black);
      color: var(--fj-on-black);
    }

    .replaced {
      background: var(--fj-field-bg);
      color: var(--fj-text-secondary);
      box-shadow: inset 0 0 0 1px var(--fj-border-strong);
    }

    .absent {
      color: var(--fj-text-secondary);
      outline: 1px dashed var(--fj-border-strong);
      outline-offset: -1px;
    }

    svg {
      fill: none;
      stroke: currentColor;
      stroke-width: 2.2;
      stroke-linejoin: round;
      stroke-linecap: round;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DocumentBadge {
  readonly document = input<DriverDocument | null>(null);

  protected readonly expired = computed(() => {
    const document = this.document();
    return !!document && daysSinceExpiry(document) !== null;
  });
}
