import { Injectable } from '@angular/core';

/**
 * Course créée depuis un autre écran (« Flotte en direct ») : « Courses », où l'opérateur est
 * renvoyé, affiche son message de création une seule fois. Rien de la course n'est transmis, et
 * rien ne passe par l'URL ni par le stockage du navigateur.
 */
@Injectable({ providedIn: 'root' })
export class CreatedRideHandoff {
  private pending = false;

  leave(): void {
    this.pending = true;
  }

  /** `true` si une course vient d'être créée ailleurs ; le message n'est alors plus dû. */
  take(): boolean {
    const due = this.pending;
    this.pending = false;
    return due;
  }
}
