import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { tablet } from '../../../testing/fleet-fixtures';
import { TABLET_CLIENT_PREFIX, Tablet } from '../../api/fleet.models';
import { ANNOUNCE_DELAY_MS } from '../../shared/live-message';
import { provideI18n } from '../../i18n/i18n';
import { TabletForm } from './tablet-form';

const UUID = '0193f0c2-0000-7000-8000-0000000000a1';
const CLIENT_ID = `fidju-tablette-${UUID}`;

describe('Fiche de tablette : identifiant du téléphone', () => {
  let fixture: ComponentFixture<TabletForm>;
  let root: HTMLElement;
  let http: HttpTestingController | undefined;
  let writeText: ReturnType<typeof vi.fn>;
  const original = Object.getOwnPropertyDescriptor(Navigator.prototype, 'clipboard');

  function setClipboard(value: unknown) {
    Object.defineProperty(navigator, 'clipboard', { value, configurable: true });
  }

  async function render(current: Tablet | null) {
    TestBed.configureTestingModule({
      imports: [TabletForm],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideI18n()],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(TabletForm);
    fixture.componentRef.setInput('tablet', current);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function field(): HTMLTextAreaElement | null {
    return root.querySelector<HTMLTextAreaElement>('[data-testid="tablet-client-id"]');
  }

  function copyButton(): HTMLButtonElement | null {
    return root.querySelector<HTMLButtonElement>('[data-copy-client-id]');
  }

  function status(): HTMLElement {
    return root.querySelector<HTMLElement>('[data-testid="client-id-copy-status"]')!;
  }

  /** Clic, puis écriture du message après le vidage de la zone d'annonce. */
  async function copy() {
    copyButton()!.click();
    await fixture.whenStable();
    vi.advanceTimersByTime(ANNOUNCE_DELAY_MS);
    await settle();
  }

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    writeText = vi.fn().mockResolvedValue(undefined);
    setClipboard({ writeText });
  });

  afterEach(() => {
    vi.useRealTimers();
    if (original) {
      Object.defineProperty(Navigator.prototype, 'clipboard', original);
    }
    Reflect.deleteProperty(navigator, 'clipboard');
    http?.verify();
    http = undefined;
  });

  it('le préfixe est celui de TabletDirectory.CLIENT_PREFIX', () => {
    expect(TABLET_CLIENT_PREFIX).toBe('fidju-tablette-');
  });

  it('montre l’identifiant complet d’une fiche existante, non modifiable', async () => {
    await render(tablet({ id: UUID }));

    const input = field()!;
    expect(input.value).toBe(CLIENT_ID);
    expect(input.value).toHaveLength(51);
    expect(input.readOnly).toBe(true);
    expect(root.querySelector('label[for="tablet-client-id"]')?.textContent).toContain(
      'Identifiant du téléphone',
    );
    expect(root.querySelector('#tablet-client-id-help')?.textContent).toContain(
      'écran de mise en service du téléphone de test',
    );
    expect(input.getAttribute('aria-describedby')).toBe('tablet-client-id-help');
  });

  it('copie la valeur exacte, sans espace ni retour à la ligne, et l’annonce', async () => {
    await render(tablet({ id: UUID }));
    expect(status().getAttribute('role')).toBe('status');
    expect(status().textContent?.trim()).toBe('');

    await copy();

    expect(writeText).toHaveBeenCalledTimes(1);
    expect(writeText).toHaveBeenCalledWith(CLIENT_ID);
    expect(writeText.mock.calls[0][0]).not.toMatch(/\s/);
    expect(status().textContent?.trim()).toBe('Identifiant copié dans le presse-papiers.');
    expect(status().classList.contains('copy-status--failed')).toBe(false);
  });

  it('annonce une seconde copie identique de nouveau', async () => {
    await render(tablet({ id: UUID }));
    await copy();
    copyButton()!.click();
    await fixture.whenStable();
    await settle();

    // Zone vidée avant la nouvelle écriture : le lecteur d'écran perçoit un changement.
    expect(status().textContent?.trim()).toBe('');
    vi.advanceTimersByTime(ANNOUNCE_DELAY_MS);
    await settle();
    expect(status().textContent?.trim()).toBe('Identifiant copié dans le presse-papiers.');
  });

  it('ne soumet pas le formulaire et ne le rend pas modifié', async () => {
    await render(tablet({ id: UUID }));
    const saved = vi.fn();
    fixture.componentInstance.saved.subscribe(saved);
    const submit = vi.fn();
    root.querySelector('form')!.addEventListener('submit', submit);

    expect(copyButton()!.type).toBe('button');
    await copy();

    expect(submit).not.toHaveBeenCalled();
    expect(saved).not.toHaveBeenCalled();
    http!.expectNone(() => true);
    const form = fixture.componentInstance['form'];
    expect(form.dirty).toBe(false);
    expect(form.touched).toBe(false);
    expect(fixture.componentInstance['unchanged']()).toBe(false);
  });

  it('dit que le navigateur a refusé la copie, et laisse l’identifiant sélectionnable', async () => {
    writeText.mockRejectedValue(new DOMException('refus', 'NotAllowedError'));
    await render(tablet({ id: UUID }));

    await copy();

    expect(status().textContent?.trim()).toBe(
      "Le navigateur a refusé la copie. Sélectionnez l'identifiant ci-dessus et copiez-le à la main.",
    );
    expect(status().classList.contains('copy-status--failed')).toBe(true);
    expect(field()!.value).toBe(CLIENT_ID);
    expect(field()!.disabled).toBe(false);
  });

  it('dit que la copie est indisponible quand le presse-papiers est absent', async () => {
    setClipboard(undefined);
    await render(tablet({ id: UUID }));

    await copy();

    expect(status().textContent?.trim()).toBe(
      "La copie n'est pas disponible dans ce contexte (page non sécurisée). Sélectionnez l'identifiant ci-dessus et copiez-le à la main.",
    );
    expect(status().classList.contains('copy-status--failed')).toBe(true);
    expect(field()!.value).toBe(CLIENT_ID);
  });

  it('dit aussi la copie indisponible quand writeText lève tout de suite', async () => {
    writeText.mockImplementation(() => {
      throw new Error('non sécurisé');
    });
    await render(tablet({ id: UUID }));

    await copy();

    expect(status().textContent).toContain('Le navigateur a refusé la copie.');
  });

  it('n’écrit rien dans la console', async () => {
    const spies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((method) =>
      vi.spyOn(console, method).mockImplementation(() => undefined),
    );
    writeText.mockRejectedValueOnce(new Error('refus'));
    await render(tablet({ id: UUID }));
    await copy();
    await copy();
    setClipboard(undefined);
    await copy();

    for (const spy of spies) {
      expect(spy).not.toHaveBeenCalled();
      spy.mockRestore();
    }
  });

  it('ne montre aucun identifiant à la création', async () => {
    await render(null);

    expect(field()).toBeNull();
    expect(copyButton()).toBeNull();
    expect(root.textContent).not.toContain(TABLET_CLIENT_PREFIX);
    expect(root.textContent).not.toContain('Identifiant du téléphone');
    expect(root.querySelector('#tablet-imei')).not.toBeNull();
  });

  it('garde l’identifiant lisible et copiable pour une tablette révoquée', async () => {
    await render(tablet({ id: UUID, revokedAt: '2026-12-01T10:00:00Z' }));

    expect(field()!.value).toBe(CLIENT_ID);
    await copy();
    expect(writeText).toHaveBeenCalledWith(CLIENT_ID);
    expect(status().textContent?.trim()).toBe('Identifiant copié dans le presse-papiers.');
  });
});
