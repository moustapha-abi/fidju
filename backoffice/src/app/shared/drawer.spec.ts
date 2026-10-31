import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { ApiError } from '../api/problem';
import { provideI18n } from '../i18n/i18n';
import { BusyButton } from './busy-button';
import { Drawer } from './drawer';
import { ErrorAlert } from './error-alert';

const NETWORK_ERROR: ApiError = { status: 0, code: null, fieldErrors: [], traceId: null };

/** Page qui ouvre un volet d'enregistrement, comme les écrans du back-office. */
@Component({
  imports: [Drawer, BusyButton, ErrorAlert],
  template: `
    <button id="opener" type="button" (click)="open.set(true)">Ouvrir</button>
    @if (open()) {
      <fj-drawer title="Volet" [busy]="busy()" (closed)="open.set(false)">
        <input id="name" [attr.aria-invalid]="fieldRefused()" />
        @if (error(); as failure) {
          <fj-error-alert [error]="failure" />
        }
        <button id="save" type="button" class="btn btn-primary" [fjBusy]="busy()">
          Enregistrer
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
    expect(el('.drawer-body').getAttribute('aria-busy')).toBe('true');
    const save = el<HTMLButtonElement>('#save');
    expect(save.getAttribute('aria-disabled')).toBe('true');
    expect(document.activeElement).toBe(save);
  });

  it('après un échec, annonce le résultat et place le focus sur le message d’erreur', async () => {
    await openAndSave();
    await answer(() => host.error.set(NETWORK_ERROR));

    const alert = el('[data-fj-error-alert]');
    expect(alert.getAttribute('tabindex')).toBe('-1');
    expect(document.activeElement).toBe(alert);
    expect(status().textContent?.trim()).toBe(
      "L'enregistrement n'a pas abouti. Le motif est affiché dans le volet.",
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
    expect(status().textContent?.trim()).toContain("n'a pas abouti");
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
  });

  it('annonce la fin de l’enregistrement si le volet reste ouvert sans refus', async () => {
    await openAndSave();
    await answer();
    expect(status().textContent?.trim()).toBe('Enregistrement terminé.');
    expect(document.activeElement).toBe(el('#save'));
  });

  it('après un succès, ferme le volet et rend le focus à l’élément qui l’a ouvert', async () => {
    await openAndSave();
    await answer(() => host.open.set(false));
    expect(root.querySelector('dialog')).toBeNull();
    expect(document.activeElement).toBe(el('#opener'));
  });
});
