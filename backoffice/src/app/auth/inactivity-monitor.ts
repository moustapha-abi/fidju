import { DestroyRef, inject, Injectable, NgZone } from '@angular/core';

/**
 * Durée sans activité de l'utilisateur après laquelle le back-office ferme la session. Alignée sur
 * `ssoSessionIdleTimeout` (1800 s) du royaume Keycloak (ADR 0034, point 2) ; ce n'est pas un
 * paramètre : la changer suppose de changer aussi Keycloak.
 */
export const INACTIVITY_TIMEOUT_MS = 30 * 60 * 1000;

/**
 * Gestes de l'utilisateur qui comptent comme une activité : clics, touches, molette, toucher et
 * pointeur. Les relectures automatiques (minuteurs), le renouvellement silencieux des jetons et les
 * messages STOMP ne passent par aucun de ces événements : ils ne repoussent jamais l'échéance.
 * `scroll` est volontairement absent : il part aussi sans geste (lignes insérées par une relecture,
 * ancrage du navigateur, défilement vers un élément). Le défilement voulu passe par `wheel`, les
 * touches, `pointerdown` (barre de défilement) et `touchstart`.
 */
const ACTIVITY_EVENTS = [
  'pointerdown',
  'pointermove',
  'mousedown',
  'keydown',
  'wheel',
  'touchstart',
] as const;

/**
 * Suit l'inactivité réelle du poste. Un seul minuteur, réarmé pour le temps restant à l'échéance ;
 * chaque geste ne fait qu'écrire l'heure du dernier geste (écouteurs passifs, hors zone Angular).
 * Pas de cohérence entre onglets : chaque onglet suit ses propres gestes.
 */
@Injectable({ providedIn: 'root' })
export class InactivityMonitor {
  private readonly zone = inject(NgZone);

  private lastActivity = 0;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private onTimeout: (() => void) | null = null;
  /**
   * Geste de l'utilisateur. Si l'échéance est déjà passée (poste sorti de veille : le minuteur,
   * mesuré sur une horloge arrêtée pendant la veille, n'a pas encore sonné), le geste ne repousse
   * rien : la session se ferme.
   */
  private readonly onGesture = () => {
    if (!this.expireIfDue()) {
      this.lastActivity = Date.now();
    }
  };
  /** Retour d'onglet ou de veille : contrôle l'échéance, sans compter comme une activité. */
  private readonly onResume = () => {
    this.expireIfDue();
  };

  constructor() {
    inject(DestroyRef).onDestroy(() => this.stop());
  }

  /** Démarre le suivi (sans effet s'il est déjà démarré) ; `onTimeout` est appelé une seule fois. */
  start(onTimeout: () => void): void {
    if (this.onTimeout) {
      return;
    }
    this.onTimeout = onTimeout;
    this.lastActivity = Date.now();
    this.zone.runOutsideAngular(() => {
      for (const type of ACTIVITY_EVENTS) {
        // `capture` : un geste dans un conteneur dont l'événement ne remonte pas est compté aussi.
        document.addEventListener(type, this.onGesture, { passive: true, capture: true });
      }
      document.addEventListener('visibilitychange', this.onResume);
      window.addEventListener('pageshow', this.onResume);
      this.arm(INACTIVITY_TIMEOUT_MS);
    });
  }

  /** Arrête le suivi : écouteurs retirés, minuteur annulé. */
  stop(): void {
    if (!this.onTimeout) {
      return;
    }
    this.onTimeout = null;
    if (this.timer !== null) {
      clearTimeout(this.timer);
      this.timer = null;
    }
    for (const type of ACTIVITY_EVENTS) {
      document.removeEventListener(type, this.onGesture, { capture: true });
    }
    document.removeEventListener('visibilitychange', this.onResume);
    window.removeEventListener('pageshow', this.onResume);
  }

  private arm(delay: number): void {
    this.timer = setTimeout(() => this.check(), delay);
  }

  private check(): void {
    this.timer = null;
    if (!this.onTimeout || this.expireIfDue()) {
      return;
    }
    this.arm(INACTIVITY_TIMEOUT_MS - (Date.now() - this.lastActivity));
  }

  /**
   * Constate l'échéance à l'heure réelle (`Date`, pas le minuteur) : si elle est passée, arrête le
   * suivi et appelle le callback dans la zone Angular. Renvoie vrai si la session se ferme.
   */
  private expireIfDue(): boolean {
    const callback = this.onTimeout;
    if (!callback || Date.now() - this.lastActivity < INACTIVITY_TIMEOUT_MS) {
      return false;
    }
    this.stop();
    this.zone.run(callback);
    return true;
  }
}
