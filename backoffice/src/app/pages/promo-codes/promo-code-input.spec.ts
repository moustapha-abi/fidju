import { promoCode } from '../../../testing/promo-code-fixtures';
import {
  createBody,
  emptyInput,
  inputFrom,
  PromoInput,
  updateBody,
  validateInput,
} from './promo-code-input';

const ALL = { code: true, discount: true };

const VALID: PromoInput = {
  ...emptyInput(),
  code: 'DEMO-UN',
  discount: '100',
  validFrom: '2026-11-01T00:00',
};

describe('Saisie d’un code promotionnel (contrôles du contrat)', () => {
  it('admet la saisie minimale : ni fin, ni limite', () => {
    expect(validateInput(VALID, ALL, 500)).toEqual({});
    expect(createBody(VALID)).toEqual({
      code: 'DEMO-UN',
      discountType: 'FIXED_AMOUNT',
      discountAmountXof: 100,
      validFrom: '2026-11-01T00:00:00.000Z',
      active: true,
    });
  });

  it('admet un code de 6 à 30 lettres, chiffres ou tirets', () => {
    const code = (value: string) => validateInput({ ...VALID, code: value }, ALL, 500).code;
    expect(code('')).toBe('promoCodes.form.errors.codeRequired');
    for (const value of ['ABCDE', 'A'.repeat(31), 'DEMO FETE', 'DEMO-FÊTE']) {
      expect(code(value)).toBe('promoCodes.form.errors.codeFormat');
    }
    expect(code('ABCDEF')).toBeUndefined();
    expect(code('a'.repeat(30))).toBeUndefined();
  });

  const discount = (
    value: string,
    discountType: PromoInput['discountType'],
    fare: number | null = 500,
  ) => validateInput({ ...VALID, discount: value, discountType }, ALL, fare).discount;

  it('borne le pourcentage de 1 à 99', () => {
    expect(discount('1', 'PERCENTAGE')).toBeUndefined();
    expect(discount('99', 'PERCENTAGE')).toBeUndefined();
    for (const value of ['', '0', '12,5', '-1']) {
      expect(discount(value, 'PERCENTAGE')).toBe('promoCodes.form.errors.percent');
    }
    for (const value of ['100', '101', '9007199254740993']) {
      expect(discount(value, 'PERCENTAGE')).toBe('promoCodes.form.errors.percentPrice');
    }
  });

  it('exige un montant entier, au moins 1 et strictement sous le tarif en vigueur', () => {
    for (const value of ['', '0', '12,5', '-1']) {
      expect(discount(value, 'FIXED_AMOUNT')).toBe('promoCodes.form.errors.amount');
    }
    expect(discount('499', 'FIXED_AMOUNT')).toBeUndefined();
    expect(discount('500', 'FIXED_AMOUNT')).toBe('promoCodes.form.errors.amountPrice');
    expect(discount('501', 'FIXED_AMOUNT')).toBe('promoCodes.form.errors.amountPrice');
    expect(discount('9007199254740993', 'FIXED_AMOUNT')).toBe('promoCodes.form.errors.tooLarge');
  });

  it('sans tarif lu, laisse le serveur juger le montant', () => {
    expect(discount('500', 'FIXED_AMOUNT', null)).toBeUndefined();
  });

  it('exige un début et une fin postérieure au début', () => {
    expect(validateInput({ ...VALID, validFrom: '' }, ALL, 500).validFrom).toBe(
      'promoCodes.form.errors.date',
    );
    expect(validateInput({ ...VALID, validUntil: VALID.validFrom }, ALL, 500).validUntil).toBe(
      'promoCodes.form.errors.order',
    );
  });

  it('borne les nombres d’usages (int32, au moins 1)', () => {
    const errors = validateInput(
      { ...VALID, maxTotalUses: '0', maxUsesPerPassenger: '2147483648' },
      ALL,
      500,
    );
    expect(errors.maxTotalUses).toBe('promoCodes.form.errors.uses');
    expect(errors.maxUsesPerPassenger).toBe('promoCodes.form.errors.tooLarge');
  });

  it('n’envoie que les champs changés, et `null` pour effacer', () => {
    const initial = inputFrom(promoCode({ validFrom: '2026-10-01T00:00:42Z' }));
    expect(updateBody(initial, initial)).toEqual({});
    expect(
      updateBody(initial, {
        ...initial,
        description: '',
        validUntil: '',
        maxTotalUses: '',
        maxUsesPerPassenger: '3',
      }),
    ).toEqual({
      description: null,
      validUntil: null,
      maxTotalUses: null,
      maxUsesPerPassenger: 3,
    });
  });
});
