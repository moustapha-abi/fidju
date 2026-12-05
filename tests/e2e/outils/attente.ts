/**
 * Attente active : rappelle `lire` jusqu'à ce qu'elle rende une valeur définie (autre que `undefined`, `null` ou
 * `false`), ou lève une erreur au bout de `delaiMs` en nommant ce qui était attendu. Sert aux effets asynchrones du
 * cœur (par exemple la bascule en `DISPATCH_OPERATEUR`, faite après validation de la transaction de création).
 */
export async function attendreJusqua<T>(
  description: string,
  lire: () => Promise<T | undefined | null | false> | T | undefined | null | false,
  options: { delaiMs?: number; intervalleMs?: number } = {},
): Promise<T> {
  const delaiMs = options.delaiMs ?? 10_000;
  const intervalleMs = options.intervalleMs ?? 200;
  const limite = Date.now() + delaiMs;
  for (;;) {
    const valeur = await lire();
    if (valeur !== undefined && valeur !== null && valeur !== false) {
      return valeur;
    }
    if (Date.now() >= limite) {
      throw new Error(`Délai de ${delaiMs} ms dépassé en attendant : ${description}`);
    }
    await new Promise((resolve) => setTimeout(resolve, intervalleMs));
  }
}

/** Pause, pour laisser une trame indésirable arriver avant de constater son absence. */
export function pause(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}
