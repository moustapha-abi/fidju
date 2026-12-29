import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  inject,
  Injector,
  input,
  OnInit,
  output,
  signal,
} from '@angular/core';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { DriverDocumentApi } from '../../../api/driver-document-api.service';
import { DriverDocument } from '../../../api/driver-document.models';
import { Uuid } from '../../../api/fleet.models';
import { ApiError, isAccessDenied, toApiError } from '../../../api/problem';
import { BusyButton } from '../../../shared/busy-button';
import { CalendarDayPipe, DakarDateTimePipe } from '../../../shared/format.pipes';
import { DocumentBadge } from '../document-badge';
import { FILE_FORMATS, fileSize } from '../driver-file-format';

type Sheet =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly document: DriverDocument }
  | { readonly kind: 'error'; readonly error: ApiError };

/** Lecture du fichier demandée : affichage à l'écran ou enregistrement. */
type FileAction = 'show' | 'download';

/**
 * Fiche d'une pièce, dans un volet (L1-DRV-03). La fiche est relue à l'ouverture
 * (`getDriverDocument`, consultation journalisée). Le fichier n'est lu que sur un geste, « Voir le
 * fichier » ou « Télécharger le fichier ». L'image est affichée par une adresse `data:`, seule
 * admise par la politique de sécurité du contenu du back-office (`img-src 'self' data:`) ; un PDF
 * ne s'affiche pas (`frame-src` et `object-src` à `'none'`), il se télécharge. Un refus 401 ou 403
 * remonte à la page, qui ferme le volet et efface le dossier.
 */
@Component({
  selector: 'fj-document-view',
  imports: [BusyButton, CalendarDayPipe, DakarDateTimePipe, DocumentBadge, TranslatePipe],
  templateUrl: './document-view.html',
  styleUrl: './document-view.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DocumentView implements OnInit {
  readonly driverId = input.required<Uuid>();
  readonly documentId = input.required<Uuid>();
  readonly online = input(true);
  readonly denied = output<ApiError>();
  /** La pièce n'existe plus : la liste de la page est à relire. */
  readonly gone = output<void>();
  /** « Actualiser le dossier » : la page ferme le volet et relit la liste. */
  readonly refresh = output<void>();
  /** « Modifier » et « Supprimer » : la page change le contenu du volet. */
  readonly edit = output<DriverDocument>();
  readonly remove = output<DriverDocument>();
  /** Le fichier est affiché : le volet s'élargit. */
  readonly showingFile = output<boolean>();

  private readonly api = inject(DriverDocumentApi);
  private readonly translate = inject(TranslateService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);
  private sheetRequest?: Subscription;
  private fileRequest?: Subscription;
  private destroyed = false;

  protected readonly sheet = signal<Sheet>({ kind: 'loading' });
  /** Image affichée (adresse `data:`), gardée en mémoire tant que le volet la montre. */
  protected readonly image = signal<string | null>(null);
  protected readonly reading = signal<FileAction | null>(null);
  protected readonly fileError = signal<{ error: ApiError; action: FileAction } | null>(null);
  protected readonly downloaded = signal(false);

  protected readonly formats = FILE_FORMATS;
  protected readonly size = fileSize;

  constructor() {
    inject(DestroyRef).onDestroy(() => {
      this.destroyed = true;
      this.sheetRequest?.unsubscribe();
      this.fileRequest?.unsubscribe();
    });
  }

  ngOnInit(): void {
    this.load();
  }

  protected load(): void {
    this.sheet.set({ kind: 'loading' });
    this.sheetRequest?.unsubscribe();
    this.sheetRequest = this.api.get(this.driverId(), this.documentId()).subscribe({
      next: (document) => this.sheet.set({ kind: 'loaded', document }),
      error: (failure: unknown) => {
        const error = this.failed(failure);
        if (error) {
          this.sheet.set({ kind: 'error', error });
        }
      },
    });
  }

  /** Lit le fichier sur un geste voulu : pour l'afficher ou pour l'enregistrer. */
  protected read(document: DriverDocument, action: FileAction): void {
    if (this.reading()) {
      return;
    }
    this.reading.set(action);
    this.fileError.set(null);
    this.downloaded.set(false);
    this.fileRequest = this.api.file(this.driverId(), this.documentId()).subscribe({
      next: (blob) => {
        const file = new Blob([blob], { type: document.contentType });
        if (action === 'download') {
          this.save(document, file);
        } else {
          this.show(file);
        }
      },
      error: (failure: unknown) => {
        this.reading.set(null);
        const error = this.failed(failure);
        if (error) {
          this.fileError.set({ error, action });
        }
      },
    });
  }

  protected backToSheet(): void {
    this.image.set(null);
    this.showingFile.emit(false);
    this.focusLater('[data-doc-show]');
  }

  protected imageFailed(): void {
    this.backToSheet();
    this.fileError.set({
      error: { status: 200, code: null, fieldErrors: [], traceId: null },
      action: 'show',
    });
  }

  /** Refus d'accès ou pièce disparue signalés à la page ; `null` quand elle reprend la main. */
  private failed(failure: unknown): ApiError | null {
    const error = toApiError(failure);
    if (isAccessDenied(error)) {
      this.denied.emit(error);
      return null;
    }
    if (error.status === 404) {
      this.gone.emit();
      this.sheet.set({ kind: 'error', error });
      this.image.set(null);
      return null;
    }
    return error;
  }

  private show(file: Blob): void {
    const reader = new FileReader();
    reader.onload = () => {
      if (this.destroyed) {
        return;
      }
      this.reading.set(null);
      this.image.set(String(reader.result));
      this.showingFile.emit(true);
      this.focusLater('[data-doc-back]');
    };
    reader.readAsDataURL(file);
  }

  private save(document: DriverDocument, file: Blob): void {
    const url = URL.createObjectURL(file);
    const link = this.host.nativeElement.ownerDocument.createElement('a');
    link.href = url;
    // Nom de fichier sans donnée du chauffeur : il reste dans l'historique du poste.
    link.download = `${this.translate.instant(`bo.dc.nomFichier.${document.type}`)}.${this.formats[document.contentType]?.extension}`;
    link.click();
    setTimeout(() => URL.revokeObjectURL(url));
    this.reading.set(null);
    this.downloaded.set(true);
  }

  private focusLater(selector: string): void {
    afterNextRender(() => this.host.nativeElement.querySelector<HTMLElement>(selector)?.focus(), {
      injector: this.injector,
    });
  }
}
