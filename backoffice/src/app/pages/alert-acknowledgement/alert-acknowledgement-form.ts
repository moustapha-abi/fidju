import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  Injector,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NonNullableFormBuilder, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';

import { AlertApi } from '../../api/alert-api.service';
import {
  Alert,
  ALERT_ACKNOWLEDGEMENT_COMMENT_MAX,
  AlertAcknowledgement,
} from '../../api/alert.models';
import { IdempotencyKey } from '../../api/idempotency';
import { ApiError, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { BusyButton } from '../../shared/busy-button';
import { ErrorAlert } from '../../shared/error-alert';
import { formatInteger } from '../../shared/format.pipes';
import {
  acknowledgementIntroKey,
  commentLength,
  commentProblem,
  hasExpiredActions,
  isReconciliationAlert,
  isSafetyAlert,
} from './alert-acknowledgement';
import { isHeldSafety, isLostHeldSafety } from '../live-fleet/held-safety';

/** Échec après lequel le serveur a pu enregistrer la prise en charge (ou le fait encore). */
function isOutcomeUnknown(error: ApiError): boolean {
  return (
    error.status === 0 ||
    error.status >= 500 ||
    error.status === 429 ||
    error.code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS'
  );
}

/**
 * Refus après lequel l'alerte ne peut plus être prise en charge depuis ce volet : déjà prise en
 * charge ou close (`409`), disparue ou hors de portée du compte (`404`), action interdite (`403`).
 */
function isFinalRefusal(error: ApiError): boolean {
  return (
    error.status === 403 ||
    error.status === 404 ||
    (error.status === 409 && error.code !== 'IDEMPOTENCY_REQUEST_IN_PROGRESS')
  );
}

/** Nombre avec séparateur des milliers en espace insécable ordinaire (U+00A0), voir `#177`. */
function thousands(value: number): string {
  return formatInteger(value).replace(/\u202f/g, '\u00a0');
}

/**
 * Saisie de la prise en charge d'une alerte (`acknowledgeAlert`, L1-TRK-02), dans un volet : un
 * commentaire facultatif (1 000 caractères au plus, comptés comme le serveur), « Prendre en
 * charge » et « Annuler ». Une saisie vide ou faite d'espaces part sans commentaire (`{}`).
 * Le texte d'introduction dépend du type de l'alerte (`acknowledgementIntroKey`) : sa fermeture
 * automatique n'est pas la même pour une tablette silencieuse et pour un entretien dû.
 *
 * Une `Idempotency-Key` par tentative : la même à chaque renvoi du même commentaire après une
 * coupure, une erreur serveur, un `429` ou une requête encore en cours, pour que la prise en
 * charge ne soit enregistrée qu'une fois ; une nouvelle après un refus mémorisé ou si le
 * commentaire change.
 *
 * Refus : `409` (alerte déjà prise en charge ou close entre-temps) et `404` (alerte disparue) :
 * message en clair, plus de bouton d'envoi, et la liste est relue (`stale`) ; `400` : message sur
 * le commentaire, saisie gardée, focus sur le champ. Aucun texte reçu du serveur n'est affiché.
 *
 * Paiement à rapprocher (`PAYMENT_RECONCILIATION_REQUIRED`) : la consigne du contrat remplace
 * l'aide générale, et le bouton devient « Réessayer » après un échec qui permet un nouvel envoi
 * (erreur serveur, absence de réponse, refus corrigeable). Un refus définitif le retire, comme pour
 * les autres alertes.
 *
 * Alerte de sécurité (`SAFETY`) : l'accusé de réception arrête l'escalade par SMS ; sous le champ,
 * « Ne notez aucun détail médical » (issue #59) ; pas de compte rendu structuré (question ouverte
 * de l'issue #59).
 *
 * Le commentaire est un texte libre : ni journalisé ni gardé dans le stockage du navigateur.
 */
@Component({
  selector: 'fj-alert-acknowledgement-form',
  imports: [ReactiveFormsModule, TranslatePipe, ErrorAlert, BusyButton],
  templateUrl: './alert-acknowledgement-form.html',
  styleUrl: './alert-acknowledgement-form.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AlertAcknowledgementForm {
  /** Alerte à prendre en charge, telle que la liste l'a lue. */
  readonly alert = input.required<Alert>();
  /** Prise en charge enregistrée : l'alerte rendue par le serveur. */
  readonly acknowledged = output<Alert>();
  /** « Annuler » ou « Fermer » : le parent retire le volet. */
  readonly cancelled = output<void>();
  /** Envoi en cours : le volet ne se ferme pas. */
  readonly busy = output<boolean>();
  /** L'alerte a changé sur le serveur (`409`, `404`) : la liste doit être relue. */
  readonly stale = output<void>();
  /** Échec d'issue inconnue : la prise en charge a pu être enregistrée ; la liste sera relue. */
  readonly uncertain = output<void>();

  private readonly api = inject(AlertApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly key = new IdempotencyKey();

  protected readonly maxText = thousands(ALERT_ACKNOWLEDGEMENT_COMMENT_MAX);

  /** Effet de la prise en charge, avec la fermeture automatique propre au type de l'alerte. */
  protected readonly introKey = computed(() => acknowledgementIntroKey(this.alert()));

  /** Alerte de sécurité : consigne médicale sous le champ, « Accuser réception » pour envoyer. */
  protected readonly safety = computed(() => isSafetyAlert(this.alert()));
  /** Consigne médicale : alerte de sécurité, reçue ou gardée sur le téléphone. */
  protected readonly medical = computed(() => this.safety() || isHeldSafety(this.alert()));

  /** Paiement à rapprocher : consigne propre, messages propres et « Réessayer » après un échec. */
  protected readonly reconciliation = computed(() => isReconciliationAlert(this.alert()));

  /** Actions supprimées à 72 heures : « Accuser réception » pour envoyer. */
  protected readonly expired = computed(() => hasExpiredActions(this.alert()));
  /** Actions gardées : le volet rappelle les nombres avant le commentaire. */
  protected readonly held = computed(() => this.alert().type === 'HELD_DRIVER_ACTIONS');

  protected readonly form = inject(NonNullableFormBuilder).group({ comment: [''] });

  private readonly commentValue = toSignal(this.form.controls.comment.valueChanges, {
    initialValue: this.form.controls.comment.value,
  });

  protected readonly saving = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  /** Message qui remplace celui du statut, quand le formulaire en sait plus. */
  protected readonly errorMessage = signal<string | null>(null);
  /** Refus du serveur qui porte sur le commentaire (`400` ou `422`). */
  protected readonly commentRefused = signal(false);
  /** Refus définitif : plus d'envoi possible depuis ce volet. */
  protected readonly closedOut = signal(false);
  /** Envoi tenté : les problèmes de saisie sont signalés sous le champ. */
  protected readonly attempted = signal(false);

  protected readonly length = computed(() => commentLength(this.commentValue()));
  protected readonly lengthText = computed(() => thousands(this.length()));
  protected readonly problem = computed(() => commentProblem(this.commentValue()));

  /** Message sous le champ : problème de saisie (après un essai, ou dès le dépassement) ou refus. */
  protected readonly fieldErrorKey = computed(() => {
    if (this.commentRefused()) {
      return 'alertAck.commentRefused';
    }
    const problem = this.problem();
    if (problem === 'tooLong') {
      return 'alertAck.commentTooLong';
    }
    if (problem === 'controlCharacter' && this.attempted()) {
      return 'alertAck.commentControlCharacter';
    }
    return null;
  });

  protected readonly submitKey = computed(() => {
    if (this.saving()) {
      return 'common.saving';
    }
    if (this.reconciliation()) {
      return this.error() ? 'common.retry' : 'alertAck.submitSafety';
    }
    return this.safety() || this.expired() || isLostHeldSafety(this.alert())
      ? 'alertAck.submitSafety'
      : 'alertAck.submit';
  });

  private readonly commentInput = viewChild<ElementRef<HTMLTextAreaElement>>('commentInput');

  constructor() {
    this.form.controls.comment.valueChanges.subscribe(() => this.commentRefused.set(false));
    // Le volet s'ouvre sur le champ du commentaire.
    afterNextRender(() => this.commentInput()?.nativeElement.focus());
  }

  /** Envoi ; un renvoi après un échec reprend la même clé si le commentaire n'a pas changé. */
  protected submit(): void {
    if (this.saving() || this.closedOut()) {
      return;
    }
    this.attempted.set(true);
    if (this.problem() !== null) {
      this.focusComment();
      return;
    }
    const comment = this.commentValue().trim();
    const body: AlertAcknowledgement = comment ? { comment } : {};
    const alertId = this.alert().id;
    this.saving.set(true);
    this.busy.emit(true);
    this.error.set(null);
    this.errorMessage.set(null);
    this.api.acknowledgeAlert(alertId, body, this.key.for({ alertId, ...body })).subscribe({
      next: (alert) => {
        this.key.reset();
        this.saving.set(false);
        this.acknowledged.emit(alert);
        this.busy.emit(false);
      },
      error: (failure: unknown) => this.failed(toApiError(failure)),
    });
  }

  protected cancel(): void {
    if (!this.saving()) {
      this.cancelled.emit();
    }
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  private failed(error: ApiError): void {
    // Clé gardée sans réponse, après une 5xx, une 429 ou une requête encore en cours.
    this.key.afterFailure(error);
    this.saving.set(false);
    if (isOutcomeUnknown(error)) {
      this.uncertain.emit();
    }
    const onComment = error.status === 400 || error.status === 422;
    this.commentRefused.set(onComment && error.code !== 'IDEMPOTENCY_KEY_REUSED');
    if (isFinalRefusal(error)) {
      this.closedOut.set(true);
    }
    // Les messages reçus ne sont jamais affichés tels quels.
    this.error.set({ ...error, fieldErrors: [] });
    this.errorMessage.set(this.messageFor(error));
    if (error.status === 404 || (error.status === 409 && !isOutcomeUnknown(error))) {
      this.stale.emit();
    }
    if (this.commentRefused()) {
      this.focusComment();
    }
    // Fin de l'envoi : le volet place le focus sur le message d'erreur, sauf si le champ refusé
    // l'a déjà ; c'est la seule annonce de l'échec.
    this.busy.emit(false);
  }

  private messageFor(error: ApiError): string | null {
    const key = this.sharedMessageFor(error);
    // Même message, au vocabulaire de l'accusé et sans relecture immédiate de la liste.
    return key && this.reconciliation()
      ? key.replace('alertAck.', 'alertAck.reconciliation.')
      : key;
  }

  private sharedMessageFor(error: ApiError): string | null {
    if (error.status === 409 && error.code !== 'IDEMPOTENCY_REQUEST_IN_PROGRESS') {
      return 'alertAck.alreadyHandled';
    }
    if (error.status === 404) {
      return 'alertAck.notFound';
    }
    if (this.commentRefused()) {
      return 'alertAck.refused';
    }
    if (error.status === 0 || error.status >= 500) {
      return 'alertAck.uncertain';
    }
    return null;
  }

  private focusComment(): void {
    afterNextRender(() => this.commentInput()?.nativeElement.focus(), {
      injector: this.injector,
    });
  }
}
