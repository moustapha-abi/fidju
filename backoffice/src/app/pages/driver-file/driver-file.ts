import { NgTemplateOutlet } from '@angular/common';
import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  ElementRef,
  inject,
  Injector,
  input,
  OnChanges,
  signal,
} from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { DriverApi } from '../../api/driver-api.service';
import { Driver } from '../../api/driver.models';
import { DriverDocumentApi } from '../../api/driver-document-api.service';
import {
  DRIVER_DOCUMENT_TYPES,
  DriverDocument,
  DriverDocumentType,
} from '../../api/driver-document.models';
import { Uuid } from '../../api/fleet.models';
import { ApiError, isAccessDenied, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { BackHome } from '../../shared/back-home';
import { dakarDay } from '../../shared/dakar-time';
import { Drawer } from '../../shared/drawer';
import { CalendarDayPipe, formatCalendarDay } from '../../shared/format.pipes';
import { DocumentBadge } from './document-badge';
import { DocumentView } from './document-view/document-view';
import { daysSinceExpiry } from './driver-file-format';

type FileState =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly items: readonly DriverDocument[] }
  | { readonly kind: 'error'; readonly error: ApiError };

interface Row {
  readonly type: DriverDocumentType;
  readonly document: DriverDocument | null;
  /** Jour d'ajout (date de Dakar), `''` sans pièce. */
  readonly addedOn: string;
  readonly expiredSince: number | null;
}

function row(type: DriverDocumentType, document: DriverDocument | null): Row {
  return {
    type,
    document,
    addedOn: document ? formatCalendarDay(dakarDay(Date.parse(document.uploadedAt))) : '',
    expiredSince: document ? daysSinceExpiry(document) : null,
  };
}

/**
 * « Dossier de {nom} » (L1-DRV-03) : une ligne par type de pièce attendu, pièces remplacées
 * repliées. Gestionnaire de flotte et administrateur (`DRIVER_DOCUMENT_ROLES`, garde de la route ;
 * l'API reste la seule garantie). Rien n'est gardé sur le poste. Un refus 401 ou 403 efface tout,
 * nom du chauffeur compris. Lecture seule : l'ajout, la modification et la suppression ne sont pas
 * encore proposés.
 */
@Component({
  selector: 'fj-driver-file',
  imports: [
    BackHome,
    CalendarDayPipe,
    DocumentBadge,
    DocumentView,
    Drawer,
    NgTemplateOutlet,
    RouterLink,
    TranslatePipe,
  ],
  templateUrl: './driver-file.html',
  styleUrls: ['../drivers-shifts/drivers-shifts.css', './driver-file.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DriverFile implements OnChanges {
  /** Paramètre de la route. */
  readonly driverId = input.required<Uuid>();

  private readonly api = inject(DriverDocumentApi);
  private readonly driverApi = inject(DriverApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);
  private request?: Subscription;
  private driverRequest?: Subscription;

  protected readonly state = signal<FileState>({ kind: 'loading' });
  private readonly foundDriver = signal<Driver | null>(null);
  /** Nom et matricule, jamais montrés après un refus d'accès. */
  protected readonly driver = computed(() => {
    const state = this.state();
    return state.kind === 'error' && isAccessDenied(state.error) ? null : this.foundDriver();
  });
  protected readonly showReplaced = signal(false);
  /** Pièce dont la fiche est ouverte. */
  protected readonly opened = signal<DriverDocument | null>(null);
  protected readonly fileShown = signal(false);
  private stale = false;

  protected readonly rows = computed<Row[]>(() => {
    const current = this.items().filter((item) => item.status === 'CURRENT');
    return DRIVER_DOCUMENT_TYPES.map((type) =>
      row(type, current.find((item) => item.type === type) ?? null),
    );
  });
  protected readonly replacedRows = computed<Row[]>(() =>
    this.items()
      .filter((item) => item.status === 'REPLACED')
      .map((item) => row(item.type, item)),
  );
  protected readonly license = computed(() =>
    this.rows().find((item) => item.type === 'DRIVING_LICENSE' && item.expiredSince !== null),
  );

  constructor() {
    inject(DestroyRef).onDestroy(() => {
      this.request?.unsubscribe();
      this.driverRequest?.unsubscribe();
    });
  }

  ngOnChanges(): void {
    this.foundDriver.set(null);
    this.opened.set(null);
    this.showReplaced.set(false);
    this.load();
    this.loadDriver();
  }

  protected load(): void {
    this.state.set({ kind: 'loading' });
    this.request?.unsubscribe();
    this.request = this.api.listAll(this.driverId()).subscribe({
      next: (items) => this.state.set({ kind: 'loaded', items }),
      error: (failure: unknown) => this.state.set({ kind: 'error', error: toApiError(failure) }),
    });
  }

  protected retry(): void {
    this.load();
    if (!this.foundDriver()) {
      this.loadDriver();
    }
  }

  protected open(document: DriverDocument): void {
    this.fileShown.set(false);
    this.opened.set(document);
  }

  protected closeView(): void {
    this.opened.set(null);
    if (this.stale) {
      this.stale = false;
      this.load();
    }
  }

  protected viewDenied(error: ApiError): void {
    this.opened.set(null);
    this.state.set({ kind: 'error', error });
  }

  protected viewGone(): void {
    this.stale = true;
  }

  /** Ferme le volet et relit le dossier ; la ligne d'origine disparaît, le focus va au titre. */
  protected refreshFile(): void {
    this.stale = true;
    this.closeView();
    afterNextRender(
      () => this.host.nativeElement.querySelector<HTMLElement>('#documents-title')?.focus(),
      { injector: this.injector },
    );
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  protected errorTextKey(error: ApiError): string {
    switch (error.status) {
      case 0:
        return 'bo.dc.horsReseauOuverture';
      case 401:
        return 'errors.unauthenticated';
      case 403:
        return 'bo.dc.refusTexte';
      case 404:
        return 'bo.dc.introuvableTexte';
      default:
        return 'bo.dc.erreurTexte';
    }
  }

  protected errorTitleKey(error: ApiError): string {
    switch (error.status) {
      case 0:
        return 'bo.dc.horsReseauTitre';
      case 403:
        return 'bo.dc.refusTitre';
      default:
        return 'bo.dc.erreurTitre';
    }
  }

  private items(): readonly DriverDocument[] {
    const state = this.state();
    return state.kind === 'loaded' ? state.items : [];
  }

  /**
   * Le contrat n'a pas de lecture d'un seul chauffeur : le nom vient de `listDrivers`. Un échec ne
   * bloque pas le dossier, qui s'affiche alors sans nom.
   */
  private loadDriver(): void {
    this.driverRequest?.unsubscribe();
    this.driverRequest = this.driverApi.listAllDrivers().subscribe({
      next: (drivers) =>
        this.foundDriver.set(drivers.find((item) => item.id === this.driverId()) ?? null),
      error: () => this.foundDriver.set(null),
    });
  }
}
