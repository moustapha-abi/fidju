import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  ElementRef,
  inject,
  Injector,
  input,
  output,
  signal,
  untracked,
  viewChild,
  viewChildren,
} from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';

import { ApiError, isAccessDenied } from '../../../api/problem';
import { Landmark } from '../../../api/ride.models';
import { ErrorAlert } from '../../../shared/error-alert';
import { LandmarkCatalog } from './landmark-catalog';
import { filterLandmarks } from './landmark-search';
import { PlaceRole } from './place-map-adapter';

/**
 * Choix d'un repère pour le départ ou la destination (L1-RID-02, partie 4b) : un bouton qui
 * ouvre, sous lui, une recherche et la liste des repères (`listLandmarks`, filtrée côté client
 * par nom ou quartier). Choisir un repère le transmet au formulaire, ferme la liste et rend le
 * focus au bouton. La saisie sur la carte reste possible : la liste n'est qu'un raccourci.
 *
 * Clavier : la liste ne compte qu'un arrêt de tabulation (le repère actif) ; flèches haut et bas,
 * Début et Fin s'y déplacent ; flèche bas depuis la recherche va au premier repère, flèche haut
 * depuis le premier revient à la recherche ; Entrée ou Espace choisit ; Entrée dans la recherche
 * ne soumet pas le formulaire ; Échap ferme la liste sans fermer le volet.
 *
 * Attribution ODbL (constat 3 de la conformité de #189) : « © les contributeurs
 * d'OpenStreetMap », avec le lien vers la page de droits d'auteur, sous la liste, dans tous ses
 * états.
 */
/**
 * Page des droits d'auteur d'OpenStreetMap (même adresse que `OSM_COPYRIGHT_URL` de la carte des
 * zones, recopiée pour ne pas charger le style de la carte avec le formulaire).
 */
export const LANDMARKS_COPYRIGHT_URL = 'https://www.openstreetmap.org/copyright';

@Component({
  selector: 'fj-landmark-picker',
  imports: [TranslatePipe, ErrorAlert],
  templateUrl: './landmark-picker.html',
  styleUrl: './landmark-picker.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class LandmarkPicker {
  readonly role = input.required<PlaceRole>();
  readonly expanded = input(false);
  readonly expandedChange = output<boolean>();
  readonly chosen = output<Landmark>();
  /**
   * Refus d'accès (401 ou 403) de la lecture des repères : le parent ferme le volet et efface les
   * données de l'écran, la liste n'affiche pas elle-même le refus.
   */
  readonly denied = output<ApiError>();

  protected readonly catalog = inject(LandmarkCatalog);
  private readonly injector = inject(Injector);

  protected readonly copyrightUrl = LANDMARKS_COPYRIGHT_URL;
  protected readonly query = signal('');
  /** Repère qui porte l'arrêt de tabulation de la liste. */
  protected readonly active = signal(0);

  constructor() {
    effect(() => {
      const failure = this.catalog.error();
      if (failure && isAccessDenied(failure)) {
        untracked(() => this.denied.emit(failure));
      }
    });
  }

  protected readonly filtered = computed(() => filterLandmarks(this.catalog.items(), this.query()));

  /** Annonce du nombre de repères proposés, mise à jour à chaque frappe (zone `status`). */
  protected readonly countKey = computed(() => {
    const total = this.catalog.items().length;
    const shown = this.filtered().length;
    const searching = this.query().trim() !== '';
    if (total === 0) {
      return 'rides.new.landmarks.empty';
    }
    if (shown === 0) {
      return 'rides.new.landmarks.noMatch';
    }
    if (searching) {
      return shown === 1 ? 'rides.new.landmarks.matchOne' : 'rides.new.landmarks.matchMany';
    }
    return shown === 1 ? 'rides.new.landmarks.countOne' : 'rides.new.landmarks.countMany';
  });

  private readonly toggleButton = viewChild.required<ElementRef<HTMLButtonElement>>('toggleButton');
  private readonly searchInput = viewChild<ElementRef<HTMLInputElement>>('search');
  private readonly options = viewChildren<ElementRef<HTMLButtonElement>>('option');

  protected ids(): Record<'panel' | 'search' | 'help' | 'count' | 'list', string> {
    const base = `new-ride-${this.role()}-landmarks`;
    return {
      panel: base,
      search: `${base}-search`,
      help: `${base}-help`,
      count: `${base}-count`,
      list: `${base}-list`,
    };
  }

  protected toggle(): void {
    if (this.expanded()) {
      this.close();
      return;
    }
    this.query.set('');
    this.active.set(0);
    this.catalog.load();
    this.expandedChange.emit(true);
    afterNextRender(() => this.searchInput()?.nativeElement.focus(), {
      injector: this.injector,
    });
  }

  protected onQuery(event: Event): void {
    this.query.set((event.target as HTMLInputElement).value);
    this.active.set(0);
  }

  /**
   * Flèche bas depuis la recherche : premier repère proposé. Entrée ne fait rien : sans cela, elle
   * soumettrait le formulaire englobant (estimation ou création de la course avec l'ancien lieu).
   */
  protected onSearchKeydown(event: KeyboardEvent): void {
    if (event.key === 'Enter') {
      event.preventDefault();
      return;
    }
    if (event.key === 'ArrowDown' && this.filtered().length > 0) {
      event.preventDefault();
      this.focusOption(0);
    }
  }

  protected onOptionKeydown(event: KeyboardEvent, index: number): void {
    const last = this.filtered().length - 1;
    let target: number;
    switch (event.key) {
      case 'ArrowDown':
        target = Math.min(index + 1, last);
        break;
      case 'ArrowUp':
        if (index === 0) {
          event.preventDefault();
          this.searchInput()?.nativeElement.focus();
          return;
        }
        target = index - 1;
        break;
      case 'Home':
        target = 0;
        break;
      case 'End':
        target = last;
        break;
      default:
        return;
    }
    event.preventDefault();
    this.focusOption(target);
  }

  /** Échap dans la liste : elle se ferme, le volet reste ouvert (pas de fermeture du dialogue). */
  protected onPanelKeydown(event: KeyboardEvent): void {
    if (event.key === 'Escape') {
      event.preventDefault();
      event.stopPropagation();
      this.close();
    }
  }

  protected choose(landmark: Landmark): void {
    this.chosen.emit(landmark);
    this.close();
  }

  protected retry(): void {
    this.catalog.load();
  }

  private close(): void {
    this.expandedChange.emit(false);
    this.toggleButton().nativeElement.focus();
  }

  private focusOption(index: number): void {
    this.active.set(index);
    this.options()[index]?.nativeElement.focus();
  }
}
