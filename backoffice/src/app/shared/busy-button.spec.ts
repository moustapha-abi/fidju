import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { BusyButton } from './busy-button';

@Component({
  imports: [BusyButton],
  template: `
    <form (submit)="submits = submits + 1; $event.preventDefault()">
      <input id="field" />
      <button type="submit" class="btn btn-primary" [fjBusy]="busy()" (click)="clicks = clicks + 1">
        Enregistrer
      </button>
    </form>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Host {
  readonly busy = signal(false);
  clicks = 0;
  submits = 0;
}

describe('Bouton d’enregistrement en cours (fjBusy)', () => {
  let fixture: ComponentFixture<Host>;
  let button: HTMLButtonElement;

  beforeEach(async () => {
    fixture = TestBed.createComponent(Host);
    document.body.appendChild(fixture.nativeElement);
    await fixture.whenStable();
    button = (fixture.nativeElement as HTMLElement).querySelector('button') as HTMLButtonElement;
  });

  afterEach(() => (fixture.nativeElement as HTMLElement).remove());

  async function setBusy(busy: boolean) {
    fixture.componentInstance.busy.set(busy);
    await fixture.whenStable();
  }

  it('reste actif hors enregistrement', () => {
    expect(button.hasAttribute('aria-disabled')).toBe(false);
    button.click();
    expect(fixture.componentInstance.clicks).toBe(1);
    expect(fixture.componentInstance.submits).toBe(1);
  });

  it('devient inactif sans `disabled` : le focus reste sur le bouton', async () => {
    button.focus();
    await setBusy(true);
    expect(button.getAttribute('aria-disabled')).toBe('true');
    expect(button.disabled).toBe(false);
    expect(document.activeElement).toBe(button);
  });

  it('ignore les clics et n’envoie pas le formulaire pendant l’enregistrement', async () => {
    await setBusy(true);
    button.click();
    expect(fixture.componentInstance.clicks).toBe(0);
    expect(fixture.componentInstance.submits).toBe(0);

    await setBusy(false);
    expect(button.hasAttribute('aria-disabled')).toBe(false);
    button.click();
    expect(fixture.componentInstance.clicks).toBe(1);
    expect(fixture.componentInstance.submits).toBe(1);
  });
});
