/**
 * Types des codes promotionnels (L1-PRC-02, ADR 0013 ; tag `pricing` de
 * `docs/api/openapi.yaml`), recopiés champ pour champ : mêmes noms, mêmes champs obligatoires,
 * `null` là où le contrat déclare `[type, 'null']`. Le contrat fait foi.
 */
import { DateTimeUtc, PageInfo, Uuid } from './fleet.models';
import { Actor } from './pricing.models';

/** `components.schemas.PromoDiscountType`. */
export type PromoDiscountType = 'FIXED_AMOUNT' | 'PERCENTAGE';

/** `components.schemas.PromoCode`. */
export interface PromoCode {
  id: Uuid;
  /** Code saisi par le passager, normalisé en majuscules. */
  code: string;
  /** Libellé interne (campagne, partenaire). */
  description?: string | null;
  discountType: PromoDiscountType;
  /** Francs CFA entiers, pour `FIXED_AMOUNT`. */
  discountAmountXof?: number | null;
  /** Pour `PERCENTAGE`. */
  discountPercent?: number | null;
  validFrom: DateTimeUtc;
  /** Fin de validité, exclue ; `null` sans date de fin. */
  validUntil?: DateTimeUtc | null;
  /** `null` sans limite. */
  maxTotalUses?: number | null;
  /** `null` sans limite. */
  maxUsesPerPassenger?: number | null;
  /** Usages en cours, hors usages libérés par une annulation. */
  usageCount: number;
  active: boolean;
  createdBy: Actor;
  createdAt: DateTimeUtc;
}

/** `components.schemas.PromoCodeCreate` : montant ou pourcentage selon le type, jamais les deux. */
export interface PromoCodeCreate {
  code: string;
  description?: string;
  discountType: PromoDiscountType;
  discountAmountXof?: number;
  discountPercent?: number;
  validFrom: DateTimeUtc;
  validUntil?: DateTimeUtc;
  maxTotalUses?: number;
  maxUsesPerPassenger?: number;
  active?: boolean;
}

/** `components.schemas.PromoCodeUpdate` : seuls les champs présents sont modifiés. */
export interface PromoCodeUpdate {
  description?: string | null;
  discountAmountXof?: number;
  discountPercent?: number;
  validFrom?: DateTimeUtc;
  validUntil?: DateTimeUtc | null;
  maxTotalUses?: number | null;
  maxUsesPerPassenger?: number | null;
  active?: boolean;
}

/** `components.schemas.PromoCodePage` : du plus récemment créé au plus ancien. */
export interface PromoCodePage extends PageInfo {
  items: PromoCode[];
}

/**
 * Bornes et format de `PromoCodeCreate` et `PromoCodeUpdate` (contrat 3.35.0). La borne du montant
 * fixe (strictement sous le tarif en vigueur) dépend de `getCurrentFare` : elle n'est pas ici.
 */
export const PROMO_CODE_LIMITS = {
  codePattern: /^[A-Za-z0-9-]{6,30}$/,
  codeMaxLength: 30,
  descriptionMaxLength: 200,
  percentMax: 99,
  /** `format: int32`. */
  usesMax: 2_147_483_647,
} as const;
