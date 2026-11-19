import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  OnInit,
  signal,
  viewChild,
} from '@angular/core';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { ApiError, errorMessageKey, toApiError } from '../../../api/problem';
import { ZoneApi } from '../../../api/zone-api.service';
import { Position, Zone } from '../../../api/zone.models';
import { AuthService } from '../../../auth/auth.service';
import { BackofficeRole } from '../../../auth/roles';
import { DakarDateTimePipe } from '../../../shared/format.pipes';
import { draftFromPolygon, PolygonEditor } from './polygon-draft';
import { CenterRequest, ZoneEditor } from './zone-editor';
import { ZoneMap } from './zone-map';
import { BackHome } from '../../../shared/back-home';

/** Rôles du contrat (`x-roles`) de `createZone` et de `updateZone`. */
export const ZONE_WRITE_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER', 'ADMIN'];

type ListState =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly zones: readonly Zone[] }
  | { readonly kind: 'error'; readonly error: ApiError };

/** Édition en cours : nouvelle zone (`zone: null`) ou zone existante. */
interface Editing {
  readonly zone: Zone | null;
}

/**
 * Zones de « Tarifs et zones » (L1-TRK-03, partie 2b) : carte des zones existantes pour tous les
 * rôles du back-office (`listZones`), création et modification du polygone pour le gestionnaire
 * de flotte et l'administrateur (`createZone`, `updateZone`). Aucune zone n'est fournie par
 * défaut : la zone de service de Ziguinchor est tracée ici par le client.
 */
@Component({
  selector: 'fj-zones-section',
  imports: [BackHome, TranslatePipe, DakarDateTimePipe, ZoneMap, ZoneEditor],
  templateUrl: './zones-section.html',
  styleUrl: './zones-section.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ZonesSection implements OnInit {
  private readonly api = inject(ZoneApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private request?: Subscription;

  protected readonly canWrite = computed(() => this.auth.hasAnyRole(ZONE_WRITE_ROLES));
  protected readonly list = signal<ListState>({ kind: 'loading' });
  protected readonly selectedId = signal<string | null>(null);
  protected readonly editing = signal<Editing | null>(null);
  protected readonly saving = signal(false);
  protected readonly notice = signal<{ key: string; params: Record<string, string> } | null>(null);
  /** Le dernier envoi a échoué sans issue connue : la liste est relue à la fermeture. */
  protected outcomeUnknown = false;

  /** Tracé partagé entre la carte et le volet d'édition. */
  protected readonly polygon = new PolygonEditor();

  protected readonly zones = computed(() => {
    const state = this.list();
    return state.kind === 'loaded' ? state.zones : [];
  });
  protected readonly listError = computed(() => {
    const state = this.list();
    return state.kind === 'error' ? state.error : null;
  });
  protected readonly draft = computed(() => (this.editing() ? this.polygon.draft() : null));
  protected readonly editedZoneId = computed(() => this.editing()?.zone?.id ?? null);

  protected readonly errorKey = errorMessageKey;

  private readonly map = viewChild.required(ZoneMap);
  private readonly editor = viewChild(ZoneEditor);

  ngOnInit(): void {
    this.load();
  }

  protected load(): void {
    if (this.list().kind !== 'loaded') {
      this.list.set({ kind: 'loading' });
    }
    this.request?.unsubscribe();
    this.request = this.api.listAllZones().subscribe({
      next: (zones) => {
        this.list.set({ kind: 'loaded', zones });
        const selected = this.selectedId();
        if (selected && !zones.some((zone) => zone.id === selected)) {
          this.selectedId.set(null);
        }
      },
      error: (failure: unknown) => this.list.set({ kind: 'error', error: toApiError(failure) }),
    });
  }

  protected select(zone: Zone): void {
    this.selectedId.set(zone.id);
    this.map().fitZone(zone);
  }

  protected zoneClicked(zoneId: string): void {
    const zone = this.zones().find((item) => item.id === zoneId);
    if (zone && !this.editing()) {
      this.selectedId.set(zone.id);
    }
  }

  protected startCreate(): void {
    this.startEditing({ zone: null });
  }

  protected startEdit(zone: Zone): void {
    this.startEditing({ zone });
    this.selectedId.set(zone.id);
    this.map().fitZone(zone);
  }

  private startEditing(editing: Editing): void {
    if (!this.canWrite() || this.editing()) {
      return;
    }
    this.notice.set(null);
    this.outcomeUnknown = false;
    this.saving.set(false);
    this.polygon.reset(editing.zone ? draftFromPolygon(editing.zone.geometry) : undefined);
    this.editing.set(editing);
  }

  protected closeEditor(): void {
    if (this.saving()) {
      return;
    }
    this.editing.set(null);
    this.polygon.reset();
    if (this.outcomeUnknown) {
      this.outcomeUnknown = false;
      this.load();
    }
  }

  protected zoneSaved(zone: Zone): void {
    this.saving.set(false);
    this.outcomeUnknown = false;
    this.editing.set(null);
    this.polygon.reset();
    this.selectedId.set(zone.id);
    this.notice.set({ key: 'zones.notice.saved', params: { name: zone.name } });
    this.load();
  }

  // Tracé sur la carte : ignoré hors édition et pendant l'enregistrement.

  protected mapClicked(position: Position): void {
    if (this.editing() && !this.saving()) {
      this.polygon.add(position);
      this.editor()?.vertexAdded();
    }
  }

  protected vertexMoved(event: { index: number; position: Position }): void {
    if (this.editing() && !this.saving()) {
      this.polygon.move(event.index, event.position);
      this.editor()?.vertexMoved(event.index);
    } else {
      // Glisser refusé : la poignée revient à sa place.
      this.polygon.select(this.polygon.draft().selected);
    }
  }

  protected vertexClicked(index: number): void {
    if (this.editing() && !this.saving()) {
      this.polygon.select(index);
    }
  }

  /** Tracé au clavier : sommet posé, ou sommet choisi déplacé, au centre de la carte. */
  protected centerRequested(request: CenterRequest): void {
    const center = this.map().center();
    if (!center || !this.editing() || this.saving()) {
      return;
    }
    if (request === 'add') {
      this.polygon.add(center);
      this.editor()?.vertexAdded();
      return;
    }
    const selected = this.polygon.draft().selected;
    if (selected !== null) {
      this.polygon.move(selected, center);
      this.editor()?.vertexMoved(selected);
    }
  }

  /** Contour importé dans le tracé : la carte se cadre sur lui. */
  protected contourImported(vertices: readonly Position[]): void {
    this.map().fitPositions(vertices);
  }

  protected vertexFocused(position: Position): void {
    this.map().centerOn(position);
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  protected outerVertexCount(zone: Zone): number {
    const ring = zone.geometry.coordinates[0] ?? [];
    return Math.max(0, ring.length - 1);
  }
}
