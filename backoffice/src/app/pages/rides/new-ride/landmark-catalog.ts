import { DestroyRef, inject, Injectable, signal } from '@angular/core';
import { Subscription } from 'rxjs';

import { LandmarkApi, LandmarkStop } from '../../../api/landmark-api.service';
import { ApiError, toApiError } from '../../../api/problem';
import { Landmark } from '../../../api/ride.models';

export type LandmarkLoadState = 'idle' | 'loading' | 'ready' | 'failed';

/**
 * Liste des repères du formulaire « Nouvelle course », partagée par le départ et la destination.
 * Fournie par le formulaire (une par volet ouvert) ; lue à la première ouverture d'une liste, pas
 * à l'ouverture du volet : la saisie sur la carte ne dépend pas de cette lecture. Relue après un
 * échec par « Réessayer ».
 */
@Injectable()
export class LandmarkCatalog {
  private readonly api = inject(LandmarkApi);
  private request?: Subscription;

  readonly state = signal<LandmarkLoadState>('idle');
  readonly items = signal<readonly Landmark[]>([]);
  /** Fausse si la lecture s'est arrêtée avant la dernière page. */
  readonly complete = signal(true);
  /** Raison de l'arrêt : limite de pages (`LANDMARK_MAX_PAGES`) ou curseur déjà reçu. */
  readonly stoppedBy = signal<LandmarkStop>(null);
  readonly error = signal<ApiError | null>(null);

  constructor() {
    inject(DestroyRef).onDestroy(() => this.request?.unsubscribe());
  }

  /** Lit la liste si elle ne l'est pas déjà, ou si la lecture précédente a échoué. */
  load(): void {
    const state = this.state();
    if (state === 'loading' || state === 'ready') {
      return;
    }
    this.state.set('loading');
    this.error.set(null);
    this.request = this.api.listAllLandmarks().subscribe({
      next: (list) => {
        this.items.set(list.items);
        this.complete.set(list.complete);
        this.stoppedBy.set(list.stoppedBy);
        this.state.set('ready');
      },
      error: (failure: unknown) => {
        // Les messages du serveur ne sont pas affichés : seuls le statut et la trace sont gardés.
        this.error.set({ ...toApiError(failure), fieldErrors: [] });
        this.state.set('failed');
      },
    });
  }
}
