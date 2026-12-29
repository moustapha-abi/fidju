import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  input,
  OnInit,
  output,
  signal,
} from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { DriverDocumentApi } from '../../../api/driver-document-api.service';
import {
  DRIVER_DOCUMENT_TYPES,
  DriverDocument,
  DriverDocumentType,
  DriverDocumentUpload,
} from '../../../api/driver-document.models';
import { Uuid } from '../../../api/fleet.models';
import { IdempotencyKey } from '../../../api/idempotency';
import { ApiError, isAccessDenied, toApiError } from '../../../api/problem';
import { BusyButton } from '../../../shared/busy-button';
import { dakarDay } from '../../../shared/dakar-time';
import { ErrorAlert } from '../../../shared/error-alert';
import { formatCalendarDay } from '../../../shared/format.pipes';
import { ACCEPTED_TYPES, isoDay, retryAfterSeconds } from '../driver-file-format';

/** Envoi resté sans résultat : la même demande se renvoie, avec la même clé. */
interface Pending {
  /** `unconfirmed` : pas de réponse ; `server` : erreur 5xx ; `busy` : image non traitée. */
  readonly kind: 'unconfirmed' | 'server' | 'busy';
  readonly body: DriverDocumentUpload;
  readonly key: string;
}

interface Errors {
  readonly file?: string;
  readonly issuedOn?: string;
  readonly expiresOn?: string;
}

/**
 * « Ajouter une pièce » (`uploadDriverDocument`, L1-DRV-03). Une pièce d'un type remplace la pièce
 * en vigueur de ce type, que le cœur garde. Quand le résultat d'un envoi est inconnu ou le
 * traitement occupé (`503 DOCUMENT_PROCESSING_BUSY`), la demande est gardée telle quelle et
 * renvoyée avec la même `Idempotency-Key`, au bout du délai `Retry-After` pour le second cas. La
 * taille maximale est un réglage du serveur : elle n'est pas contrôlée ici.
 */
@Component({
  selector: 'fj-document-upload',
  imports: [BusyButton, ErrorAlert, TranslatePipe],
  templateUrl: './document-upload.html',
  styleUrl: '../document-form.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DocumentUpload implements OnInit {
  readonly driverId = input.required<Uuid>();
  readonly initialType = input<DriverDocumentType>('DRIVING_LICENSE');
  /** Pièces en vigueur du dossier, pour annoncer le remplacement. */
  readonly currents = input<readonly DriverDocument[]>([]);
  readonly online = input(true);

  readonly saved = output<{ document: DriverDocument; replaced: boolean }>();
  readonly cancelled = output<void>();
  /** La liste du dossier est peut-être périmée. */
  readonly stale = output<void>();
  /** « Actualiser le dossier » : la page ferme le volet et relit la liste. */
  readonly refresh = output<void>();
  readonly denied = output<ApiError>();
  readonly busy = output<boolean>();

  private readonly api = inject(DriverDocumentApi);
  private readonly key = new IdempotencyKey();
  private request?: Subscription;
  private timer?: ReturnType<typeof setInterval>;
  /** Change à chaque fichier choisi : deux fichiers de même nom ne partagent pas une clé. */
  private selection = 0;

  protected readonly types = DRIVER_DOCUMENT_TYPES;
  protected readonly accept = ACCEPTED_TYPES.join(',');

  protected readonly type = signal<DriverDocumentType>('DRIVING_LICENSE');
  protected readonly file = signal<File | null>(null);
  protected readonly documentNumber = signal('');
  protected readonly issuedOn = signal('');
  protected readonly expiresOn = signal('');

  protected readonly errors = signal<Errors>({});
  protected readonly saving = signal(false);
  protected readonly pending = signal<Pending | null>(null);
  /** Secondes restantes avant de pouvoir renvoyer (`Retry-After`). */
  protected readonly wait = signal(0);
  /** Autre refus, affiché avec le formulaire. */
  protected readonly error = signal<ApiError | null>(null);

  /** Date d'ajout de la pièce qui sera remplacée, `''` sans pièce en vigueur. */
  protected readonly replacedOn = computed(() => {
    const current = this.current(this.type());
    return current ? formatCalendarDay(dakarDay(Date.parse(current.uploadedAt))) : '';
  });
  /** La date d'expiration saisie pour le permis est passée. */
  protected readonly alreadyExpired = computed(() => {
    const day = isoDay(this.expiresOn());
    return this.type() === 'DRIVING_LICENSE' && day !== null && day < dakarDay(Date.now());
  });

  constructor() {
    inject(DestroyRef).onDestroy(() => {
      this.request?.unsubscribe();
      clearInterval(this.timer);
    });
  }

  ngOnInit(): void {
    this.type.set(this.initialType());
  }

  protected chooseType(type: DriverDocumentType): void {
    this.type.set(type);
    this.errors.set({});
    this.error.set(null);
  }

  protected chooseFile(input: HTMLInputElement): void {
    const file = input.files?.[0];
    // Vidé : choisir de nouveau le même fichier doit être signalé.
    input.value = '';
    if (!file) {
      return;
    }
    this.selection++;
    this.file.set(file);
    this.error.set(null);
    this.errors.update((errors) => ({ ...errors, file: this.formatError(file) }));
  }

  /** Une date corrigée efface son message ; elle est revérifiée à l'envoi. */
  protected typed(field: 'issuedOn' | 'expiresOn', value: string): void {
    this[field].set(value);
    this.errors.update((errors) => ({ ...errors, [field]: undefined }));
  }

  protected submit(event: Event): void {
    event.preventDefault();
    if (this.saving() || !this.online()) {
      return;
    }
    const errors = this.validate();
    this.errors.set(errors);
    const file = this.file();
    if (!file || Object.values(errors).some(Boolean)) {
      return;
    }
    const body = this.body(file);
    const key = this.key.for({ ...body, file: this.selection, driverId: this.driverId() });
    this.send(body, key);
  }

  protected resend(): void {
    const pending = this.pending();
    if (pending && this.online() && this.wait() === 0 && !this.saving()) {
      this.send(pending.body, pending.key);
    }
  }

  private send(body: DriverDocumentUpload, key: string): void {
    const replaced = this.current(body.type) !== null;
    this.saving.set(true);
    this.error.set(null);
    this.busy.emit(true);
    this.request = this.api.upload(this.driverId(), body, key).subscribe({
      next: (document) => {
        this.key.reset();
        this.saving.set(false);
        this.busy.emit(false);
        this.saved.emit({ document, replaced });
      },
      error: (failure: unknown) => this.failed(failure, body, key),
    });
  }

  private failed(failure: unknown, body: DriverDocumentUpload, key: string): void {
    const error = toApiError(failure);
    this.key.afterFailure(error);
    this.saving.set(false);
    this.pending.set(null);
    if (isAccessDenied(error)) {
      this.busy.emit(false);
      this.denied.emit(error);
      return;
    }
    if (error.code === 'DOCUMENT_PROCESSING_BUSY') {
      this.pending.set({ kind: 'busy', body, key });
      this.countDown(retryAfterSeconds(failure));
    } else if (error.status === 0 || error.status >= 500) {
      this.pending.set({ kind: error.status === 0 ? 'unconfirmed' : 'server', body, key });
      this.stale.emit();
    } else if (error.code === 'DOCUMENT_FILE_INVALID' || error.status === 413) {
      this.errors.set({ file: 'bo.dc.f.errServeurFichier' });
    } else if (error.code === 'DOCUMENT_EXPIRY_REQUIRED') {
      this.errors.set({ expiresOn: 'bo.dc.f.errExpiration' });
    } else {
      this.error.set(error);
    }
    this.busy.emit(false);
  }

  private countDown(seconds: number): void {
    clearInterval(this.timer);
    this.wait.set(seconds);
    this.timer = setInterval(() => {
      this.wait.update((left) => left - 1);
      if (this.wait() <= 0) {
        clearInterval(this.timer);
      }
    }, 1000);
  }

  private current(type: DriverDocumentType): DriverDocument | null {
    return this.currents().find((item) => item.type === type) ?? null;
  }

  private formatError(file: File): string | undefined {
    // Type vide (inconnu du navigateur) : le serveur tranche.
    return file.type && !ACCEPTED_TYPES.includes(file.type) ? 'bo.dc.f.errFormat' : undefined;
  }

  private validate(): Errors {
    const file = this.file();
    const errors: { -readonly [K in keyof Errors]: string } = {
      file: file ? this.formatError(file) : 'bo.dc.f.errFichier',
    };
    if (this.type() === 'PHOTO') {
      return errors;
    }
    for (const [name, typed] of [
      ['issuedOn', this.issuedOn()],
      ['expiresOn', this.expiresOn()],
    ] as const) {
      if (typed.trim() && !isoDay(typed)) {
        errors[name] = 'bo.dc.f.errDate';
      }
    }
    if (this.type() === 'DRIVING_LICENSE' && !this.expiresOn().trim()) {
      errors.expiresOn = 'bo.dc.f.errExpiration';
    }
    return errors;
  }

  /** La photo n'a ni numéro ni dates : une saisie faite pour un autre type n'est pas envoyée. */
  private body(file: File): DriverDocumentUpload {
    const type = this.type();
    if (type === 'PHOTO') {
      return { type, file };
    }
    const documentNumber = this.documentNumber().trim();
    const issuedOn = isoDay(this.issuedOn());
    const expiresOn = isoDay(this.expiresOn());
    return {
      type,
      ...(documentNumber ? { documentNumber } : {}),
      ...(issuedOn ? { issuedOn } : {}),
      ...(expiresOn ? { expiresOn } : {}),
      file,
    };
  }
}
