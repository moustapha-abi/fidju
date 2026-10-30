import { isExactAmount } from '../../api/pricing.models';
import { IntegerPipe } from '../../shared/format.pipes';
import { fareAmountText, UNAVAILABLE_AMOUNT } from './fare-amount';

describe('Montant reçu du serveur', () => {
  it('reconnaît un montant exact', () => {
    expect(isExactAmount(500)).toBe(true);
    expect(isExactAmount(Number.MAX_SAFE_INTEGER)).toBe(true);
  });

  it('refuse un montant arrondi par le décodage JSON, décimal ou absent', () => {
    const decoded = (JSON.parse('{"priceXof":9007199254740993}') as { priceXof: number }).priceXof;
    expect(decoded).toBe(9007199254740992);
    expect(isExactAmount(decoded)).toBe(false);
    expect(isExactAmount(500.5)).toBe(false);
    expect(isExactAmount('500')).toBe(false);
    expect(isExactAmount(null)).toBe(false);
    expect(isExactAmount(undefined)).toBe(false);
  });

  it('donne le montant en FCFA s’il est exact, un texte fixe sinon', () => {
    expect(fareAmountText(1500)).toEqual({
      key: 'pricing.amount',
      params: { amount: new IntegerPipe().transform(1500) },
    });
    expect(fareAmountText(9007199254740992)).toBe(UNAVAILABLE_AMOUNT);
    expect(UNAVAILABLE_AMOUNT.key).toBe('pricing.amountUnavailable');
  });
});
