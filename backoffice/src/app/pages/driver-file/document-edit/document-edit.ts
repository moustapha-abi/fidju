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
import { DriverDocument, DriverDocumentUpdate } from '../../../api/driver-document.models';
import { Uuid } from '../../../api/fleet.models';
import { IdempotencyKey } from '../../../api/idempotency';
import { ApiError, isAccessDenied, toApiError } from '../../../api/problem';
import { BusyButton } from '../../../shared/busy-button';
import { ErrorAlert } from '../../../shared/error-alert';
import { formatCalendarDay } from '../../../shared/format.pipes';
import { isoDay } from '../driver-file-format';

interface Errors {
  readonly issuedOn?: string;
  readonly expiresOn?: string;
}

/**
 * « Modifier la pièce » (`updateDriverDocument`, L1-DRV-03) : numéro et dates, seuls les champs
 * changés sont envoyés. Le numéro n'est pas dans la liste : sans pièce déjà lue par la fiche, elle
 * est relue ici (consultation journalisée). Après un résultat inconnu, la saisie est verrouillée :
 * seul le renvoi à l'identique, même clé, reste possible. La changer demande d'actualiser le
 * dossier, ce qui relit la pièce : la différence ne se calcule jamais contre une référence périmée.
 */
@Component({
  selector: 'fj-document-edit',
  imports: [BusyButton, ErrorAlert, TranslatePipe],
  templateUrl: './document-edit.html',
  styleUrl: '../document-form.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DocumentEdit implements OnInit {
  readonly driverId = input.required<Uuid>();
  readonly documentId = input.required<Uuid>();
  /** Pièce déjà lue par la fiche, numéro compris. */
  readonly initial = input<DriverDocument | null>(null);
  readonly online = input(true);

  readonly saved = output<DriverDocument>();
  readonly cancelled = output<void>();
  readonly stale = output<void>();
  readonly refresh = output<void>();
  readonly denied = output<ApiError>();
  readonly busy = output<boolean>();

  private readonly api = inject(DriverDocumentApi);
  private readonly key = new IdempotencyKey();
  private request?: Subscription;

  protected readonly piece = signal<DriverDocument | null>(null);
  protected readonly gone = signal(false);
  protected readonly loadError = signal<ApiError | null>(null);

  protected readonly documentNumber = signal('');
  protected readonly issuedOn = signal('');
  protected readonly expiresOn = signal('');

  protected readonly errors = signal<Errors>({});
  protected readonly saving = signal(false);
  /** Résultat inconnu : la modification peut avoir été appliquée, `piece` n'est plus sûre. */
  protected readonly unconfirmed = signal(false);
  protected readonly error = signal<ApiError | null>(null);

  protected readonly changed = computed(() => {
    const piece = this.piece();
    return (
      !!piece &&
      (this.documentNumber().trim() !== (piece.documentNumber ?? '') ||
        this.issuedOn().trim() !== formatCalendarDay(piece.issuedOn) ||
        this.expiresOn().trim() !== formatCalendarDay(piece.expiresOn))
    );
  });

  constructor() {
    inject(DestroyRef).onDestroy(() => this.request?.unsubscribe());
  }

  ngOnInit(): void {
    const initial = this.initial();
    if (initial) {
      this.fill(initial);
    } else {
      this.load();
    }
  }

  protected load(): void {
    this.loadError.set(null);
    this.request = this.api.get(this.driverId(), this.documentId()).subscribe({
      next: (piece) => this.fill(piece),
      error: (failure: unknown) => {
        const error = this.refused(toApiError(failure));
        if (error) {
          this.loadError.set(error);
        }
      },
    });
  }

  /** Une date corrigée efface son message ; elle est revérifiée à l'envoi. */
  protected typed(field: 'issuedOn' | 'expiresOn', value: string): void {
    this[field].set(value);
    this.errors.update((errors) => ({ ...errors, [field]: undefined }));
  }

  protected submit(event: Event): void {
    event.preventDefault();
    const piece = this.piece();
    if (!piece || this.saving() || !this.online() || !this.changed()) {
      return;
    }
    const errors = this.validate(piece);
    this.errors.set(errors);
    if (Object.values(errors).some(Boolean)) {
      return;
    }
    const body = this.body(piece);
    this.saving.set(true);
    this.error.set(null);
    this.busy.emit(true);
    this.request = this.api
      .update(this.driverId(), piece.id, body, this.key.for({ documentId: piece.id, ...body }))
      .subscribe({
        next: (saved) => {
          this.key.reset();
          this.saving.set(false);
          this.busy.emit(false);
          this.saved.emit(saved);
        },
        error: (failure: unknown) => this.failed(toApiError(failure)),
      });
  }

  private failed(failure: ApiError): void {
    this.key.afterFailure(failure);
    this.saving.set(false);
    const error = this.refused(failure);
    if (!error) {
      this.busy.emit(false);
      return;
    }
    // Un `429` sur un renvoi ne dit rien du premier envoi.
    const limited = error.status === 429 && this.unconfirmed();
    const unknown =
      error.status === 0 ||
      error.status >= 500 ||
      error.code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS' ||
      limited;
    this.unconfirmed.set(unknown);
    if (unknown) {
      this.stale.emit();
      this.error.set(limited ? error : null);
    } else if (error.code === 'DOCUMENT_EXPIRY_REQUIRED') {
      this.errors.set({ expiresOn: 'bo.dc.f.errExpiration' });
    } else {
      this.error.set(error);
    }
    this.busy.emit(false);
  }

  /** Refus d'accès ou pièce disparue traités ici ; `null` quand il n'y a plus rien à afficher. */
  private refused(error: ApiError): ApiError | null {
    if (isAccessDenied(error)) {
      this.denied.emit(error);
      return null;
    }
    if (error.status === 404) {
      this.gone.set(true);
      this.stale.emit();
      return null;
    }
    return error;
  }

  private fill(piece: DriverDocument): void {
    this.piece.set(piece);
    this.documentNumber.set(piece.documentNumber ?? '');
    this.issuedOn.set(formatCalendarDay(piece.issuedOn));
    this.expiresOn.set(formatCalendarDay(piece.expiresOn));
  }

  private validate(piece: DriverDocument): Errors {
    const errors: { -readonly [K in keyof Errors]: string } = {};
    for (const [name, typed] of [
      ['issuedOn', this.issuedOn()],
      ['expiresOn', this.expiresOn()],
    ] as const) {
      if (typed.trim() && !isoDay(typed)) {
        errors[name] = 'bo.dc.f.errDate';
      }
    }
    if (piece.type === 'DRIVING_LICENSE' && !this.expiresOn().trim()) {
      errors.expiresOn = 'bo.dc.f.errExpiration';
    }
    return errors;
  }

  private body(piece: DriverDocument): DriverDocumentUpdate {
    const body: DriverDocumentUpdate = {};
    const documentNumber = this.documentNumber().trim() || null;
    const issuedOn = isoDay(this.issuedOn());
    const expiresOn = isoDay(this.expiresOn());
    if (documentNumber !== (piece.documentNumber || null)) {
      body.documentNumber = documentNumber;
    }
    if (issuedOn !== (piece.issuedOn ?? null)) {
      body.issuedOn = issuedOn;
    }
    if (expiresOn !== (piece.expiresOn ?? null)) {
      body.expiresOn = expiresOn;
    }
    return body;
  }
}
