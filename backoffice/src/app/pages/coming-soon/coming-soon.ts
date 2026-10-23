import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';

/** Page vide d'une entrée du menu, en attendant l'écran du lot 1. */
@Component({
  selector: 'fj-coming-soon',
  imports: [TranslatePipe],
  templateUrl: './coming-soon.html',
  styleUrl: './coming-soon.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ComingSoon {
  /** Clé de traduction du titre, fournie par la route (`data.titleKey`). */
  readonly titleKey = input.required<string>();
}
