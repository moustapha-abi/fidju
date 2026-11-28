/**
 * Message d'échec (`fj-error-alert`) annoncé par le focus : dans un volet, ou avec `focusTarget`.
 * C'est le seul message sur lequel un écran place le focus après un échec. Un message
 * `role="alert"` s'annonce de lui-même ; le focus le ferait lire une seconde fois (anomalie #128).
 */
export const FOCUS_ERROR_ALERT = '[data-fj-error-alert="focus"]';

/** Valeur de `data-fj-error-alert` : annoncé par le focus, ou de lui-même (`role="alert"`). */
export type ErrorAnnouncement = 'focus' | 'live';

/** Premier message d'échec annoncé par le focus dans `root`, ou `null`. */
export function focusErrorAlertIn(root: ParentNode): HTMLElement | null {
  return root.querySelector<HTMLElement>(FOCUS_ERROR_ALERT);
}
