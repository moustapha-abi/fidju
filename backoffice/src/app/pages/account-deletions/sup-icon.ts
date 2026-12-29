import { ChangeDetectionStrategy, Component, input } from '@angular/core';

export type SupIconName =
  'phone' | 'search' | 'user' | 'trash' | 'warning' | 'error' | 'lock' | 'refresh';

/** Pictogrammes des maquettes (`docs/design/prototype/js/icones.js`), décoratifs. */
@Component({
  selector: 'fj-sup-icon',
  template: `
    <svg
      viewBox="0 0 24 24"
      width="20"
      height="20"
      fill="none"
      stroke="currentColor"
      stroke-width="2"
      stroke-linecap="round"
      stroke-linejoin="round"
      aria-hidden="true"
      focusable="false"
    >
      @switch (name()) {
        @case ('phone') {
          <svg:path
            d="M5 3h4l2 5-2.5 1.5a11 11 0 0 0 6 6L16 13l5 2v4a2 2 0 0 1-2 2A17 17 0 0 1 3 5a2 2 0 0 1 2-2z"
          />
        }
        @case ('search') {
          <svg:circle cx="11" cy="11" r="7" />
          <svg:path d="M20 20l-4.2-4.2" />
        }
        @case ('user') {
          <svg:circle cx="12" cy="8" r="4" />
          <svg:path d="M4 21c1.2-4 4.4-6 8-6s6.8 2 8 6" />
        }
        @case ('trash') {
          <svg:path d="M4 7h16M9.5 7V4.5h5V7M6 7l1 13h10l1-13M10 11v5.5M14 11v5.5" />
        }
        @case ('warning') {
          <svg:path d="M12 3l9.5 17H2.5zM12 10v4.5M12 17.3v.1" />
        }
        @case ('error') {
          <svg:circle cx="12" cy="12" r="9" />
          <svg:path d="M12 7.5v5.5M12 16.3v.1" />
        }
        @case ('lock') {
          <svg:rect x="4.5" y="10.5" width="15" height="10" rx="2" />
          <svg:path d="M8 10.5V7.5a4 4 0 0 1 8 0v3" />
        }
        @case ('refresh') {
          <svg:path
            d="M20 11a8 8 0 0 0-14.3-4.6L4 8.5M4 3.5v5h5M4 13a8 8 0 0 0 14.3 4.6L20 15.5M20 20.5v-5h-5"
          />
        }
      }
    </svg>
  `,
  styles: `
    :host {
      display: inline-flex;
      flex: none;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SupIcon {
  readonly name = input.required<SupIconName>();
}
