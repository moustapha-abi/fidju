import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  effect,
  ElementRef,
  inject,
  Injector,
  input,
  OnDestroy,
  output,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { DOCUMENT } from '@angular/common';
import { TranslatePipe } from '@ngx-translate/core';

import { focusErrorAlertIn } from './error-focus';

let nextId = 0;

/**
 * Volet latéral de 460 px (charte, navigation du back-office), en dialogue modal natif : le
 * focus reste dans le volet, Échap le ferme, et le focus revient à l'élément qui l'a ouvert.
 * Le parent l'affiche avec `@if` et le retire à l'événement `closed`.
 * Pendant un enregistrement (`busy`), le volet ne se ferme pas : bouton « Fermer » désactivé,
 * Échap sans effet, et le dialogue rouvert si le navigateur l'a fermé malgré tout.
 *
 * Annonce et focus (anomalie #125) :
 * - `aria-busy` porte sur le contenu du volet, pas sur le dialogue : un lecteur d'écran tait les
 *   changements d'une zone occupée, et la zone d'annonce doit rester hors de cette zone ;
 * - une zone `aria-live="polite"`, présente dès l'ouverture, annonce l'enregistrement en cours
 *   avec le libellé du bouton occupé (`common.saving`, un seul texte pour un même état,
 *   anomalie #128) ; un succès ferme le volet, et la page l'annonce dans sa propre zone de
 *   message ; si le volet reste ouvert sans refus, elle annonce la fin de l'enregistrement, ou
 *   le message que le contenu affiche alors (`doneAnnouncement`, un seul texte annoncé) ;
 * - le bouton qui lance l'enregistrement garde le focus (directive `fjBusy`, sans `disabled`) ;
 * - après un échec, le focus va au message d'erreur (`fj-error-alert`), ou au premier champ
 *   refusé s'il n'y a pas de message général, sauf si le formulaire l'a déjà placé sur un champ
 *   refusé ; le refus est annoncé par ce focus seul : le message d'un volet n'est pas une zone
 *   d'alerte (`role="group"`, voir `ErrorAlert`), et la zone d'annonce est vidée. Une seule
 *   annonce de l'échec (anomalie #128) ; le message d'une liste annexe en échec (encaissements,
 *   repères, suite des chauffeurs : `role="alert"`, déjà annoncé) n'est jamais visé ;
 * - à la fermeture, le focus revient à l'élément qui a ouvert le volet.
 */
@Component({
  selector: 'fj-drawer',
  imports: [TranslatePipe],
  template: `
    <dialog
      #dialog
      class="drawer"
      [class.drawer-fill]="fill()"
      [class.drawer-wide]="wide()"
      [attr.aria-labelledby]="titleId"
      [attr.aria-describedby]="subtitle() ? subtitleId : null"
      (cancel)="onCancel($event)"
      (close)="onClose()"
    >
      <header class="drawer-head">
        <div>
          <h2 class="drawer-title" [id]="titleId">{{ title() }}</h2>
          @if (subtitle()) {
            <p class="drawer-subtitle" [id]="subtitleId">{{ subtitle() }}</p>
          }
        </div>
        @if (!hideClose()) {
          <button
            type="button"
            class="btn btn-secondary btn-small"
            [disabled]="busy()"
            (click)="requestClose()"
          >
            {{ closeLabelKey() | translate }}
          </button>
        }
      </header>
      <div #body class="drawer-body" [attr.aria-busy]="busy() || null">
        <ng-content />
      </div>
      <p class="visually-hidden" role="status" aria-live="polite" data-fj-drawer-status>
        @if (announcement(); as key) {
          {{ key | translate }}
        }
      </p>
    </dialog>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Drawer implements OnDestroy {
  readonly title = input.required<string>();
  readonly subtitle = input<string>('');
  /** Enregistrement en cours : aucune fermeture possible. */
  readonly busy = input(false);
  /**
   * Clé du message affiché par le contenu quand un enregistrement réussit sans fermer le volet
   * (compte désactivé, par exemple) ; annoncé à la place de « Enregistrement terminé ».
   */
  readonly doneAnnouncement = input<string | null>(null);
  /** Libellé du bouton d'en-tête, quand le volet n'emploie pas « Fermer ». */
  readonly closeLabelKey = input('common.close');
  /** Aucun bouton d'en-tête : le contenu porte le sien en pied (Échap ferme toujours). */
  readonly hideClose = input(false);
  /** Texte annoncé pendant l'envoi : le même que celui du bouton occupé. */
  readonly savingKey = input('common.saving');
  /** Volet dont le contenu occupe toute la hauteur (actions en pied de volet). */
  readonly fill = input(false);
  /** Volet élargi, pour l'aperçu d'un fichier. */
  readonly wide = input(false);
  readonly closed = output<void>();

  protected readonly titleId = `fj-drawer-title-${++nextId}`;
  protected readonly subtitleId = `fj-drawer-subtitle-${nextId}`;

  /** Clé de traduction du texte annoncé par la zone `aria-live`. */
  protected readonly announcement = signal<string | null>(null);

  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');
  private readonly body = viewChild.required<ElementRef<HTMLElement>>('body');
  private readonly document = inject(DOCUMENT);
  private readonly injector = inject(Injector);
  private readonly opener = this.document.activeElement as HTMLElement | null;
  private destroyed = false;
  private wasBusy = false;

  constructor() {
    afterNextRender(() => {
      const dialog = this.dialog().nativeElement;
      if (typeof dialog.showModal === 'function') {
        dialog.showModal();
      } else {
        dialog.setAttribute('open', '');
      }
    });
    effect(() => {
      const busy = this.busy();
      untracked(() => this.busyChanged(busy));
    });
  }

  ngOnDestroy(): void {
    this.destroyed = true;
    const dialog = this.dialog().nativeElement;
    if (typeof dialog.close === 'function' && dialog.open) {
      dialog.close();
    }
    this.opener?.focus?.();
  }

  private busyChanged(busy: boolean): void {
    if (busy === this.wasBusy) {
      return;
    }
    this.wasBusy = busy;
    if (busy) {
      // Même texte que le bouton occupé (`fjBusy`) : un seul libellé pour cet état.
      this.announcement.set(this.savingKey());
      return;
    }
    // Phase « read » : après le rendu du message d'erreur et le focus posé par le formulaire.
    afterNextRender({ read: () => this.saveEnded() }, { injector: this.injector });
  }

  /**
   * Fin d'enregistrement, volet toujours ouvert. Sans refus, la zone d'annonce le dit ; après un
   * refus, elle est vidée, car le message d'erreur ou le champ refusé porte seul l'annonce.
   */
  private saveEnded(): void {
    if (this.destroyed || this.busy()) {
      return;
    }
    const body = this.body().nativeElement;
    // Seul un message annoncé par le focus convient : un message `role="alert"` (liste annexe en
    // échec) s'est déjà annoncé seul, et le focus le relirait (anomalie #128).
    const target =
      focusErrorAlertIn(body) ?? body.querySelector<HTMLElement>('[aria-invalid="true"]');
    if (!target) {
      this.announcement.set(this.doneAnnouncement() ?? 'drawer.announce.done');
      return;
    }
    this.announcement.set(null);
    const active = this.document.activeElement;
    const onRefusedField =
      active instanceof HTMLElement &&
      body.contains(active) &&
      active.getAttribute('aria-invalid') === 'true';
    if (!onRefusedField) {
      target.focus();
    }
  }

  protected requestClose(): void {
    if (!this.busy()) {
      this.closed.emit();
    }
  }

  protected onCancel(event: Event): void {
    // Échap : le parent décide de la fermeture (il retire le volet).
    event.preventDefault();
    this.requestClose();
  }

  /**
   * Un navigateur peut fermer le dialogue sans tenir compte de `preventDefault` (Échap répété) :
   * pendant un enregistrement, le volet est rouvert, car le parent le garde affiché.
   */
  protected onClose(): void {
    const dialog = this.dialog().nativeElement;
    if (this.destroyed || !this.busy() || dialog.open) {
      return;
    }
    if (typeof dialog.showModal === 'function') {
      dialog.showModal();
    } else {
      dialog.setAttribute('open', '');
    }
  }
}
