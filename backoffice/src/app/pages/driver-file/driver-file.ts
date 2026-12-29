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
import { DocumentDelete } from './document-delete/document-delete';
import { DocumentEdit } from './document-edit/document-edit';
import { DocumentUpload } from './document-upload/document-upload';
import { DocumentView } from './document-view/document-view';
import { daysSinceExpiry } from './driver-file-format';

type FileState =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly items: readonly DriverDocument[] }
  | { readonly kind: 'error'; readonly error: ApiError };

/** Contenu du volet : un seul volet, qui change de contenu depuis la fiche. */
type Panel =
  | { readonly kind: 'upload'; readonly type: DriverDocumentType }
  | { readonly kind: 'view'; readonly document: DriverDocument }
  | { readonly kind: 'edit'; readonly document: DriverDocument; readonly loaded: boolean }
  | { readonly kind: 'delete'; readonly document: DriverDocument };

/** Confirmation affichée après un ajout, une modification ou une suppression. */
interface Notice {
  readonly title: string;
  readonly text: string;
  readonly date?: string;
  /** L'ancienne pièce est gardée. */
  readonly kept?: string;
}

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
 * repliées, ajout, consultation, modification et suppression dans un volet. Gestionnaire de flotte
 * et administrateur (`DRIVER_DOCUMENT_ROLES`, garde de la route ; l'API reste la seule garantie).
 * Rien n'est gardé sur le poste. Un refus 401 ou 403 efface tout, nom du chauffeur compris. Sans
 * réseau, le dossier déjà lu reste affiché avec un avertissement et les envois sont inactifs.
 */
@Component({
  selector: 'fj-driver-file',
  imports: [
    BackHome,
    CalendarDayPipe,
    DocumentBadge,
    DocumentDelete,
    DocumentEdit,
    DocumentUpload,
    DocumentView,
    Drawer,
    NgTemplateOutlet,
    RouterLink,
    TranslatePipe,
  ],
  templateUrl: './driver-file.html',
  styleUrls: ['../drivers-shifts/drivers-shifts.css', './driver-file.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '(window:online)': 'reconnected()',
    '(window:offline)': 'online.set(false)',
  },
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
  protected readonly panel = signal<Panel | null>(null);
  protected readonly fileShown = signal(false);
  /** Envoi en cours dans le volet : il ne se ferme pas. */
  protected readonly panelBusy = signal(false);
  protected readonly notice = signal<Notice | null>(null);
  protected readonly online = signal(navigator.onLine);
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
  protected readonly currents = computed(() =>
    this.items().filter((item) => item.status === 'CURRENT'),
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
    this.panel.set(null);
    this.panelBusy.set(false);
    this.notice.set(null);
    this.stale = false;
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

  protected add(type: DriverDocumentType): void {
    this.openPanel({ kind: 'upload', type });
  }

  protected open(document: DriverDocument): void {
    this.openPanel({ kind: 'view', document });
  }

  /** `loaded` : pièce lue par la fiche, numéro compris ; sinon le formulaire la relit. */
  protected edit(document: DriverDocument, loaded = false): void {
    this.openPanel({ kind: 'edit', document, loaded });
  }

  protected remove(document: DriverDocument): void {
    this.openPanel({ kind: 'delete', document });
  }

  protected closeView(): void {
    this.panel.set(null);
    this.panelBusy.set(false);
    this.reloadIfStale();
  }

  protected reconnected(): void {
    this.online.set(true);
    if (!this.panel()) {
      this.reloadIfStale();
    }
  }

  protected viewDenied(error: ApiError): void {
    this.panel.set(null);
    this.panelBusy.set(false);
    this.notice.set(null);
    this.state.set({ kind: 'error', error });
  }

  protected viewGone(): void {
    this.stale = true;
  }

  /** Ferme le volet et relit le dossier ; la ligne d'origine disparaît, le focus va au titre. */
  protected refreshFile(): void {
    this.stale = true;
    this.closeView();
    this.focusLater('#documents-title');
  }

  protected added({ document, replaced }: { document: DriverDocument; replaced: boolean }): void {
    const type = document.type;
    const expired = type === 'DRIVING_LICENSE' && daysSinceExpiry(document) !== null;
    this.saved({
      title: 'bo.dc.ajouteeOk',
      text: expired ? 'bo.dc.ajoutExpireTexte' : `bo.dc.ajoutTexte.${type}`,
      date: formatCalendarDay(document.expiresOn),
      kept: replaced ? `bo.dc.gardeTexte.${type}` : undefined,
    });
  }

  protected modified(document: DriverDocument): void {
    this.saved({ title: 'bo.dc.modifieeOk', text: `bo.dc.modifieeTexte.${document.type}` });
  }

  protected removed(document: DriverDocument): void {
    const texts = document.status === 'REPLACED' ? 'supprimeeRemplaceeTexte' : 'supprimeeTexte';
    this.saved({ title: 'bo.dc.supprimeeOk', text: `bo.dc.${texts}.${document.type}` });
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

  /** Sans réseau, le dossier déjà lu reste affiché : la relecture attend le retour du réseau. */
  private reloadIfStale(): void {
    if (this.stale && this.online()) {
      this.stale = false;
      this.load();
    }
  }

  private openPanel(panel: Panel): void {
    // Depuis la fiche, le bouton activé disparaît : le focus va au nouveau contenu du volet.
    const switched = this.panel() !== null;
    this.fileShown.set(false);
    this.notice.set(null);
    this.panel.set(panel);
    if (switched) {
      this.focusLater('fj-drawer .drawer-body input:not([hidden]), fj-drawer .drawer-body button');
    }
  }

  /** La confirmation reçoit le focus : la ligne qui a ouvert le volet a pu changer. */
  private saved(notice: Notice): void {
    this.stale = true;
    this.closeView();
    this.notice.set(notice);
    this.focusLater('[data-testid="file-notice"]');
  }

  private focusLater(selector: string): void {
    afterNextRender(() => this.host.nativeElement.querySelector<HTMLElement>(selector)?.focus(), {
      injector: this.injector,
    });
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
