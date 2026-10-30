/**
 * Clé `Idempotency-Key` d'une action métier (contrat, section « Idempotence ») : la même clé
 * tant que l'utilisateur renvoie le même corps (réessai après une coupure), une nouvelle clé dès
 * que le corps change ou après un succès. Le serveur ne traite ainsi l'action qu'une fois, et ne
 * reçoit jamais la même clé avec un autre corps (`422 IDEMPOTENCY_KEY_REUSED`).
 */
export class IdempotencyKey {
  private last: { readonly body: string; readonly key: string } | null = null;

  constructor(private readonly generate: () => string = () => globalThis.crypto.randomUUID()) {}

  for(body: unknown): string {
    const serialized = JSON.stringify(body ?? null);
    if (this.last?.body !== serialized) {
      this.last = { body: serialized, key: this.generate() };
    }
    return this.last.key;
  }

  /** À appeler après une réponse du serveur qui clôt l'action (succès ou refus métier). */
  reset(): void {
    this.last = null;
  }

  /**
   * Après un échec : la clé est gardée quand le serveur n'a rien mémorisé (pas de réponse,
   * erreur 5xx, `429`) ou traite encore la requête (`409 IDEMPOTENCY_REQUEST_IN_PROGRESS`).
   * Après un refus 4xx mémorisé, une nouvelle clé : sinon le renvoi rejouerait le même refus,
   * même une fois la cause levée (service fermé entre-temps, par exemple).
   */
  afterFailure(error: { readonly status: number; readonly code: string | null }): void {
    const replayable =
      error.status === 0 ||
      error.status >= 500 ||
      error.status === 429 ||
      error.code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS';
    if (!replayable) {
      this.reset();
    }
  }
}
