import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { TranslateService } from '@ngx-translate/core';

/** Valeurs non décidées, affichées dans un emplacement repérable (clé de `fr.json`). */
export type UnsetValues = Readonly<Record<string, string>>;

const HOLE = '\u0001';

/**
 * Texte de `fr.json` dont certains paramètres ne sont pas décidés (délai, procédure de
 * vérification) : chacun est affiché dans un repère surligné, comme sur les maquettes. Français
 * seul, traductions embarquées : la lecture est immédiate.
 */
@Component({
  selector: 'fj-sup-text',
  // Chaque morceau est un élément : aucune espace ajoutée autour des repères et de la ponctuation.
  template: `@for (part of parts(); track $index) {
    @if (part.unset) {
      <mark class="to-set">{{ part.text }}</mark>
    } @else {
      <span>{{ part.text }}</span>
    }
  }`,
  styles: `
    .to-set {
      padding: 0 6px;
      border: 1.5px dashed var(--fj-text);
      border-radius: 6px;
      background: var(--fj-yellow-light);
      color: var(--fj-text);
      font-weight: 700;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SupText {
  readonly key = input.required<string>();
  /** Paramètre du texte vers la clé du repère affiché à sa place. */
  readonly unset = input.required<UnsetValues>();

  private readonly translate = inject(TranslateService);

  protected readonly parts = computed(() => {
    const names = Object.keys(this.unset());
    const holes = Object.fromEntries(names.map((name) => [name, `${HOLE}${name}${HOLE}`]));
    const text = String(this.translate.instant(this.key(), holes));
    return text
      .split(HOLE)
      .map((piece, index) =>
        index % 2 === 1
          ? { unset: true, text: String(this.translate.instant(this.unset()[piece])) }
          : { unset: false, text: piece },
      );
  });
}
