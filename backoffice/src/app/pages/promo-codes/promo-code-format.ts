/** Affichage des codes promotionnels : valeurs tirées du contrat, sans règle ajoutée. */
import { isExactAmount } from '../../api/pricing.models';
import { PromoCode } from '../../api/promo-code.models';
import { ApiError } from '../../api/problem';
import { formatInteger } from '../../shared/format.pipes';

export interface PromoText {
  readonly key: string;
  readonly params?: Record<string, string>;
}

/** Réduction : montant en FCFA entiers ou pourcentage ; jamais un montant arrondi au décodage. */
export function discountText(promo: PromoCode): PromoText {
  if (promo.discountType === 'PERCENTAGE') {
    return { key: 'promoCodes.percent', params: { value: String(promo.discountPercent) } };
  }
  return isExactAmount(promo.discountAmountXof)
    ? { key: 'promoCodes.amount', params: { value: formatInteger(promo.discountAmountXof) } }
    : { key: 'promoCodes.amountUnavailable' };
}

/**
 * Précision à côté de l'état (maquette) : période terminée (`validUntil`, exclue), pas encore
 * commencée, ou usages tous pris. Lue sur les dates et le compteur reçus ; `null` sinon.
 */
export function stateNoteKey(promo: PromoCode, now: number): string | null {
  if (promo.validUntil && Date.parse(promo.validUntil) <= now) {
    return 'promoCodes.state.ended';
  }
  if (Date.parse(promo.validFrom) > now) {
    return 'promoCodes.state.upcoming';
  }
  return promo.maxTotalUses && promo.usageCount >= promo.maxTotalUses
    ? 'promoCodes.state.exhausted'
    : null;
}

/** Échec après lequel le serveur a pu enregistrer (ou le fait encore). */
export function isOutcomeUnknown(error: ApiError): boolean {
  return (
    error.status === 0 ||
    error.status >= 500 ||
    error.status === 429 ||
    error.code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS'
  );
}
