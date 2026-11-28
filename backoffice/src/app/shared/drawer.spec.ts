import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TranslatePipe } from '@ngx-translate/core';

import { ApiError } from '../api/problem';
import { provideI18n } from '../i18n/i18n';
import { BusyButton } from './busy-button';
import { Drawer } from './drawer';
import { ErrorAlert } from './error-alert';

const NETWORK_ERROR: ApiError = { status: 0, code: null, fieldErrors: [], traceId: null };

/** Page qui ouvre un volet d'enregistrement, comme les écrans du back-office. */
@Component({
  imports: [Drawer, BusyButton, ErrorAlert, TranslatePipe],
  template: `
    <button id="opener" type="button" (click)="open.set(true)">Ouvrir</button>
    @if (open()) {
      <fj-drawer
        title="Volet"
        [busy]="busy()"
        [doneAnnouncement]="done()"
        (closed)="open.set(false)"
      >
        <input id="name" [attr.aria-invalid]="fieldRefused()" />
        @if (sideError(); as failure) {
          <!-- Liste annexe en échec, au-dessus du message de l'enregistrement. -->
          <fj-error-alert id="side" [error]="failure" [focusTarget]="false" />
        }
        @if (error(); as failure) {
          <fj-error-alert [error]="failure" />
        }
        <button id="save" type="button" class="btn btn-primary" [fjBusy]="busy()">
          {{ (busy() ? 'common.saving' : 'common.save') | translate }}
        </button>
      </fj-drawer>
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Host {
  readonly open = signal(false);
  readonly busy = signal(false);
  readonly error = signal<ApiError | null>(null);
  readonly fieldRefused = signal(false);
  readonly sideError = signal<ApiError | null>(null);
  readonly done = signal<string | null>(null);
}

describe('Volet : annonce et focus pendant l’enregistrement', () => {
  let fixture: ComponentFixture<Host>;
  let host: Host;
  let root: HTMLElement;

  beforeEach(async () => {
    TestBed.configureTestingModule({ providers: [provideI18n()] });
    fixture = TestBed.createComponent(Host);
    host = fixture.componentInstance;
    root = fixture.nativeElement as HTMLElement;
    document.body.appendChild(root);
    await settle();
  });

  afterEach(() => root.remove());

  async function settle() {
    await fixture.whenStable();
    fixture.detectChanges();
    await fixture.whenStable();
  }

  function el<T extends HTMLElement>(selector: string): T {
    const found = root.querySelector<T>(selector);
    if (!found) {
      throw new Error(`Élément introuvable : ${selector}`);
    }
    return found;
  }

  function status(): HTMLElement {
    return el('[data-fj-drawer-status]');
  }

  /** Ouverture au clavier, puis activation de « Enregistrer » : la requête part. */
  async function openAndSave() {
    const opener = el<HTMLButtonElement>('#opener');
    opener.focus();
    opener.click();
    await settle();
    el<HTMLButtonElement>('#save').focus();
    host.busy.set(true);
    await settle();
  }

  /** Réponse de la requête : fin de l'enregistrement, avec ou sans refus. */
  async function answer(change: () => void = () => undefined) {
    host.busy.set(false);
    change();
    await settle();
  }

  it('a une zone d’annonce polie, hors du contenu marqué occupé', async () => {
    host.open.set(true);
    await settle();
    expect(status().getAttribute('aria-live')).toBe('polite');
    expect(status().getAttribute('role')).toBe('status');
    expect(status().textContent?.trim()).toBe('');
    expect(el('dialog').hasAttribute('aria-busy')).toBe(false);
    expect(el('.drawer-body').contains(status())).toBe(false);
  });

  it('annonce l’enregistrement en cours et garde le focus sur le bouton', async () => {
    await openAndSave();
    expect(status().textContent?.trim()).toBe('Enregistrement en cours…');
    // Un seul libellé pour cet état : celui du bouton occupé (anomalie #128).
    expect(el('#save').textContent?.trim()).toBe(status().textContent?.trim());
    expect(el('.drawer-body').getAttribute('aria-busy')).toBe('true');
    const save = el<HTMLButtonElement>('#save');
    expect(save.getAttribute('aria-disabled')).toBe('true');
    expect(document.activeElement).toBe(save);
  });

  it('après un échec, place le focus sur le message d’erreur, seule annonce du refus', async () => {
    await openAndSave();
    await answer(() => host.error.set(NETWORK_ERROR));

    const alert = el('[data-fj-error-alert]');
    expect(alert.getAttribute('tabindex')).toBe('-1');
    expect(document.activeElement).toBe(alert);
    // Une seule annonce de l'échec, le focus sur le message (anomalie #128) : ni zone
    // d'alerte qui s'annonce d'elle-même, ni texte dans la zone d'annonce du volet.
    expect(alert.getAttribute('role')).toBe('group');
    expect(root.querySelectorAll('[role="alert"]')).toHaveLength(0);
    expect(alert.closest('[aria-live]')).toBeNull();
    expect(status().textContent?.trim()).toBe('');
    // Le focus lit le message : le groupe porte son nom.
    const name = root.querySelector(`#${alert.getAttribute('aria-labelledby')}`);
    expect(name?.textContent?.trim()).toBe(
      'Le serveur ne répond pas. Vérifiez la connexion, puis réessayez.',
    );
    expect(el('.drawer-body').hasAttribute('aria-busy')).toBe(false);

    // Nouvel essai : l'annonce repart.
    el<HTMLButtonElement>('#save').focus();
    host.error.set(null);
    host.busy.set(true);
    await settle();
    expect(status().textContent?.trim()).toBe('Enregistrement en cours…');
  });

  it('sans message général, place le focus sur le champ refusé', async () => {
    await openAndSave();
    await answer(() => host.fieldRefused.set(true));
    expect(document.activeElement).toBe(el('#name'));
    // Le champ qui reçoit le focus porte l'annonce du refus : zone d'annonce vide.
    expect(status().textContent?.trim()).toBe('');
  });

  it('laisse le focus sur le champ refusé où le formulaire l’a placé', async () => {
    await openAndSave();
    await answer(() => {
      host.fieldRefused.set(true);
      host.error.set(NETWORK_ERROR);
      // Le formulaire remet le focus sur le champ concerné (tarif refusé, par exemple).
      el<HTMLInputElement>('#name').focus();
    });
    expect(document.activeElement).toBe(el('#name'));
    // Le champ qui reçoit le focus porte seul l'annonce : ni zone d'alerte, ni zone d'annonce.
    expect(root.querySelectorAll('[role="alert"]')).toHaveLength(0);
    expect(status().textContent?.trim()).toBe('');
  });

  it('annonce la fin de l’enregistrement si le volet reste ouvert sans refus', async () => {
    await openAndSave();
    await answer();
    expect(status().textContent?.trim()).toBe('Enregistrement terminé.');
    expect(document.activeElement).toBe(el('#save'));
  });

  it('annonce le message affiché par le contenu à la place de la fin générique', async () => {
    await openAndSave();
    await answer(() => host.done.set('accounts.status.activated'));
    expect(status().textContent?.trim()).toBe('Compte réactivé : il peut de nouveau se connecter.');
  });

  it('après un succès, ferme le volet et rend le focus à l’élément qui l’a ouvert', async () => {
    await openAndSave();
    await answer(() => host.open.set(false));
    expect(root.querySelector('dialog')).toBeNull();
    expect(document.activeElement).toBe(el('#opener'));
  });

  it('après un échec, ne place jamais le focus sur un message qui s’est annoncé seul', async () => {
    host.sideError.set(NETWORK_ERROR);
    await openAndSave();
    const side = el('#side [data-fj-error-alert]');
    expect(side.getAttribute('role')).toBe('alert');
    await answer(() => host.error.set(NETWORK_ERROR));

    const alerts = Array.from(root.querySelectorAll<HTMLElement>('[data-fj-error-alert]'));
    const saveAlert = alerts.find((alert) => alert !== side);
    // Le message de l'enregistrement, et lui seul, porte l'annonce par le focus (anomalie #128).
    expect(document.activeElement).toBe(saveAlert);
    expect(saveAlert?.getAttribute('role')).toBe('group');
    expect(Array.from(root.querySelectorAll('[role="alert"]'))).toEqual([side]);
    expect(status().textContent?.trim()).toBe('');
  });

  it('sans refus, ignore le message d’une liste annexe : fin annoncée, focus sur le bouton', async () => {
    host.sideError.set(NETWORK_ERROR);
    await openAndSave();
    await answer();
    expect(document.activeElement).toBe(el('#save'));
    expect(status().textContent?.trim()).toBe('Enregistrement terminé.');
  });
});
