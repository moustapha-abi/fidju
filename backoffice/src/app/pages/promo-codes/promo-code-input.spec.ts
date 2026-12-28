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
    expect(validateInput(VALID, ALL)).toEqual({});
    expect(createBody(VALID)).toEqual({
      code: 'DEMO-UN',
      discountType: 'FIXED_AMOUNT',
      discountAmountXof: 100,
      validFrom: '2026-11-01T00:00:00.000Z',
      active: true,
    });
  });

  it('refuse un code vide, avec une espace, un accent ou plus de 30 caractères', () => {
    const code = (value: string) => validateInput({ ...VALID, code: value }, ALL).code;
    expect(code('')).toBe('promoCodes.form.errors.codeRequired');
    for (const value of ['DEMO FETE', 'FÊTE', 'A'.repeat(31)]) {
      expect(code(value)).toBe('promoCodes.form.errors.codeFormat');
    }
    expect(code('a'.repeat(30))).toBeUndefined();
  });

  it('borne le montant (au moins 1, entier) et le pourcentage (1 à 100)', () => {
    const discount = (value: string, discountType: PromoInput['discountType']) =>
      validateInput({ ...VALID, discount: value, discountType }, ALL).discount;
    for (const value of ['', '0', '12,5', '-1']) {
      expect(discount(value, 'FIXED_AMOUNT')).toBe('promoCodes.form.errors.amount');
    }
    expect(discount('9007199254740993', 'FIXED_AMOUNT')).toBe('promoCodes.form.errors.tooLarge');
    expect(discount('101', 'PERCENTAGE')).toBe('promoCodes.form.errors.percent');
    expect(discount('100', 'PERCENTAGE')).toBeUndefined();
  });

  it('exige un début et une fin postérieure au début', () => {
    expect(validateInput({ ...VALID, validFrom: '' }, ALL).validFrom).toBe(
      'promoCodes.form.errors.date',
    );
    expect(validateInput({ ...VALID, validUntil: VALID.validFrom }, ALL).validUntil).toBe(
      'promoCodes.form.errors.order',
    );
  });

  it('borne les nombres d’usages (int32, au moins 1)', () => {
    const errors = validateInput(
      { ...VALID, maxTotalUses: '0', maxUsesPerPassenger: '2147483648' },
      ALL,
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
