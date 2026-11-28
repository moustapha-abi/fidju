import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { ApiError } from '../api/problem';
import { provideI18n } from '../i18n/i18n';
import { ErrorAlert } from './error-alert';
import { FOCUS_ERROR_ALERT, focusErrorAlertIn } from './error-focus';

const REFUSED: ApiError = {
  status: 400,
  code: 'VALIDATION_ERROR',
  fieldErrors: [{ field: 'model', message: 'Texte refusé.' }],
  traceId: 'trace-demo',
};

@Component({
  imports: [ErrorAlert],
  template: `
    <fj-error-alert
      [error]="error()"
      [fieldLabels]="{ model: 'fleet.vehicle.model' }"
      [focusTarget]="focusTarget()"
    />
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Host {
  readonly error = signal<ApiError>(REFUSED);
  readonly focusTarget = signal<boolean | undefined>(undefined);
}

describe('Message d’échec (fj-error-alert)', () => {
  let fixture: ComponentFixture<Host>;
  let root: HTMLElement;

  beforeEach(async () => {
    TestBed.configureTestingModule({ providers: [provideI18n()] });
    fixture = TestBed.createComponent(Host);
    root = fixture.nativeElement as HTMLElement;
    await fixture.whenStable();
  });

  function alert(): HTMLElement {
    return root.querySelector('[data-fj-error-alert]') as HTMLElement;
  }

  function textOf(ids: string | null): string {
    return (ids ?? '')
      .split(' ')
      .filter(Boolean)
      .map((id) => root.querySelector(`#${id}`)?.textContent?.trim() ?? '')
      .join(' | ');
  }

  it('hors d’un volet, s’annonce de lui-même (role="alert")', () => {
    expect(alert().getAttribute('role')).toBe('alert');
    expect(alert().hasAttribute('aria-labelledby')).toBe(false);
    expect(alert().hasAttribute('aria-describedby')).toBe(false);
    expect(alert().getAttribute('tabindex')).toBe('-1');
  });

  it('quand l’écran y place le focus, n’est pas une zone d’alerte : une seule annonce', async () => {
    fixture.componentInstance.focusTarget.set(true);
    await fixture.whenStable();

    expect(alert().getAttribute('role')).toBe('group');
    expect(root.querySelectorAll('[role="alert"], [aria-live]')).toHaveLength(0);
    // Le focus lit le message, puis les erreurs de champ et la référence de trace.
    expect(textOf(alert().getAttribute('aria-labelledby'))).toBe(
      'Le serveur a refusé un ou plusieurs champs. Corrigez-les, puis réessayez.',
    );
    const details = textOf(alert().getAttribute('aria-describedby'));
    expect(details).toContain('Texte refusé.');
    expect(details).toContain('trace-demo');
  });

  it('sans détail, n’a pas de description vide', async () => {
    fixture.componentInstance.focusTarget.set(true);
    fixture.componentInstance.error.set({
      status: 0,
      code: null,
      fieldErrors: [],
      traceId: null,
    });
    await fixture.whenStable();

    expect(alert().hasAttribute('aria-describedby')).toBe(false);
    expect(textOf(alert().getAttribute('aria-labelledby'))).toBe(
      'Le serveur ne répond pas. Vérifiez la connexion, puis réessayez.',
    );
  });

  it('dit aux écrans s’il attend le focus : seul ce message est visé (anomalie #128)', async () => {
    expect(alert().getAttribute('data-fj-error-alert')).toBe('live');
    expect(focusErrorAlertIn(root)).toBeNull();

    fixture.componentInstance.focusTarget.set(true);
    await fixture.whenStable();
    expect(alert().getAttribute('data-fj-error-alert')).toBe('focus');
    expect(alert().matches(FOCUS_ERROR_ALERT)).toBe(true);
    expect(focusErrorAlertIn(root)).toBe(alert());
  });
});
