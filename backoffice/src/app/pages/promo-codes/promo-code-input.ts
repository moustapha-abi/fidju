/**
 * Saisie du formulaire d'un code : contrôles tirés des schémas `PromoCodeCreate` et
 * `PromoCodeUpdate` et de leurs opérations (contrat 3.35.0 ; le serveur fait foi), puis corps envoyé.
 */
import {
  PROMO_CODE_LIMITS,
  PromoCode,
  PromoCodeCreate,
  PromoCodeUpdate,
  PromoDiscountType,
} from '../../api/promo-code.models';
import { dakarDateTimeLocal, dakarDateTimeUtc } from '../../shared/dakar-time';

/** Valeurs des champs, en texte ; dates d'un champ `datetime-local`, à l'heure de Dakar. */
export interface PromoInput {
  code: string;
  description: string;
  discountType: PromoDiscountType;
  discount: string;
  validFrom: string;
  validUntil: string;
  maxTotalUses: string;
  maxUsesPerPassenger: string;
  active: boolean;
}

export type PromoField = Exclude<keyof PromoInput, 'discountType' | 'active'>;

/** Champs en erreur, dans l'ordre du formulaire : clé de `fr.json`. */
export type PromoErrors = Partial<Record<PromoField, string>>;

const ERRORS = 'promoCodes.form.errors.';

export function emptyInput(): PromoInput {
  return {
    code: '',
    description: '',
    discountType: 'FIXED_AMOUNT',
    discount: '',
    validFrom: '',
    validUntil: '',
    maxTotalUses: '',
    maxUsesPerPassenger: '',
    active: true,
  };
}

const asText = (value: number | null | undefined): string =>
  value === null || value === undefined ? '' : String(value);

export function inputFrom(promo: PromoCode): PromoInput {
  return {
    code: promo.code,
    description: promo.description ?? '',
    discountType: promo.discountType,
    discount: asText(
      promo.discountType === 'PERCENTAGE' ? promo.discountPercent : promo.discountAmountXof,
    ),
    validFrom: dakarDateTimeLocal(promo.validFrom),
    validUntil: promo.validUntil ? dakarDateTimeLocal(promo.validUntil) : '',
    maxTotalUses: asText(promo.maxTotalUses),
    maxUsesPerPassenger: asText(promo.maxUsesPerPassenger),
    active: promo.active,
  };
}

/** Entier d'au moins 1 et au plus `max` : clé de l'erreur, ou `null`. */
function integerError(value: string, max: number, key: string): string | null {
  const text = value.trim();
  if (!/^\d+$/.test(text) || Number(text) < 1) {
    return ERRORS + key;
  }
  return Number(text) > max ? `${ERRORS}tooLarge` : null;
}

/** Pas de course gratuite : 99 % au plus, et un montant strictement sous le tarif en vigueur. */
function discountError(input: PromoInput, farePriceXof: number | null): string | null {
  const value = input.discount.trim();
  const percent = input.discountType === 'PERCENTAGE';
  const max = percent ? PROMO_CODE_LIMITS.percentMax : Number.MAX_SAFE_INTEGER;
  const error = integerError(value, max, percent ? 'percent' : 'amount');
  if (percent) {
    if (!error) return null;
    return ERRORS + (error.endsWith('tooLarge') ? 'percentPrice' : 'percent');
  }
  if (error) return error;
  return farePriceXof !== null && Number(value) >= farePriceXof ? `${ERRORS}amountPrice` : null;
}

/**
 * @param checked champs contrôlés : en modification, le code et une réduction verrouillée ne sont
 *   ni saisis ni envoyés, et une réduction inchangée n'est ni envoyée ni contrôlée (un montant
 *   devenu supérieur au tarif après une baisse reste valable).
 * @param farePriceXof tarif en vigueur ; `null` s'il n'est pas lu : le serveur seul juge le montant.
 */
export function validateInput(
  input: PromoInput,
  checked: { readonly code: boolean; readonly discount: boolean },
  farePriceXof: number | null,
): PromoErrors {
  const errors: PromoErrors = {};
  const code = input.code.trim();
  if (checked.code && !PROMO_CODE_LIMITS.codePattern.test(code)) {
    errors.code = ERRORS + (code ? 'codeFormat' : 'codeRequired');
  }
  if (input.description.trim().length > PROMO_CODE_LIMITS.descriptionMaxLength) {
    errors.description = `${ERRORS}description`;
  }
  if (checked.discount) {
    const error = discountError(input, farePriceXof);
    if (error) {
      errors.discount = error;
    }
  }
  const from = dakarDateTimeUtc(input.validFrom);
  if (!from) {
    errors.validFrom = `${ERRORS}date`;
  }
  if (input.validUntil) {
    const until = dakarDateTimeUtc(input.validUntil);
    if (!until) {
      errors.validUntil = `${ERRORS}date`;
    } else if (from && Date.parse(until) <= Date.parse(from)) {
      errors.validUntil = `${ERRORS}order`;
    }
  }
  for (const field of ['maxTotalUses', 'maxUsesPerPassenger'] as const) {
    if (input[field].trim()) {
      const error = integerError(input[field], PROMO_CODE_LIMITS.usesMax, 'uses');
      if (error) {
        errors[field] = error;
      }
    }
  }
  return errors;
}

/** Corps de `createPromoCode` d'une saisie contrôlée : les champs vides sont absents. */
export function createBody(input: PromoInput): PromoCodeCreate {
  const body: PromoCodeCreate = {
    code: input.code.trim(),
    discountType: input.discountType,
    validFrom: dakarDateTimeUtc(input.validFrom) as string,
    active: input.active,
  };
  const description = input.description.trim();
  if (description) body.description = description;
  if (input.discountType === 'PERCENTAGE') body.discountPercent = Number(input.discount.trim());
  else body.discountAmountXof = Number(input.discount.trim());
  if (input.validUntil) body.validUntil = dakarDateTimeUtc(input.validUntil) as string;
  if (input.maxTotalUses.trim()) body.maxTotalUses = Number(input.maxTotalUses.trim());
  if (input.maxUsesPerPassenger.trim()) {
    body.maxUsesPerPassenger = Number(input.maxUsesPerPassenger.trim());
  }
  return body;
}

/**
 * Corps de `updatePromoCode` : seuls les champs que l'administrateur a changés par rapport à la
 * saisie initiale (les secondes d'une date inchangée ne sont donc jamais perdues). `null` efface.
 */
export function updateBody(initial: PromoInput, input: PromoInput): PromoCodeUpdate {
  const body: PromoCodeUpdate = {};
  const changed = (field: PromoField) => input[field].trim() !== initial[field].trim();
  const numberOrNull = (value: string) => (value.trim() ? Number(value.trim()) : null);
  if (changed('description')) body.description = input.description.trim() || null;
  if (changed('discount')) {
    if (input.discountType === 'PERCENTAGE') body.discountPercent = Number(input.discount.trim());
    else body.discountAmountXof = Number(input.discount.trim());
  }
  if (changed('validFrom')) body.validFrom = dakarDateTimeUtc(input.validFrom) as string;
  if (changed('validUntil')) {
    body.validUntil = input.validUntil ? dakarDateTimeUtc(input.validUntil) : null;
  }
  if (changed('maxTotalUses')) body.maxTotalUses = numberOrNull(input.maxTotalUses);
  if (changed('maxUsesPerPassenger')) {
    body.maxUsesPerPassenger = numberOrNull(input.maxUsesPerPassenger);
  }
  return body;
}
