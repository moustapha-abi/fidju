import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';

import { AuthService } from '../../auth/auth.service';
import { HOME_PATH } from '../../layout/navigation';

/**
 * « Accès refusé » : compte sans aucun rôle du back-office, ou page réservée à d'autres rôles.
 * Le compte reste connecté ; il peut se déconnecter depuis l'en-tête ou depuis cette page.
 */
@Component({
  selector: 'fj-access-denied',
  imports: [RouterLink, TranslatePipe],
  templateUrl: './access-denied.html',
  styleUrl: './access-denied.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AccessDenied {
  protected readonly auth = inject(AuthService);
  protected readonly homePath = HOME_PATH;
}
