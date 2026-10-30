/**
 * Types du tarif unique (tag `pricing` de `docs/api/openapi.yaml`, ADR 0007), recopiés champ
 * pour champ : mêmes noms, mêmes champs obligatoires, `null` là où le contrat déclare
 * `[type, 'null']`. Le contrat fait foi : toute évolution s'y fait d'abord, puis ici.
 */
import { DateTimeUtc, PageInfo, Uuid } from './fleet.models';

/** `components.schemas.Fare` : tarif unique en vigueur. */
export interface Fare {
  /** Identifiant de cette version du tarif. */
  id: Uuid;
  /** Prix d'une course en francs CFA entiers, au moins 1 (valeur initiale 500). */
  priceXof: number;
  currency: 'XOF';
  /** Date d'effet du tarif. */
  effectiveFrom: DateTimeUtc;
}

/** `components.schemas.Actor`, valeurs de `role`. */
export type ActorRole =
  'PASSENGER' | 'DRIVER' | 'OPERATOR' | 'FLEET_MANAGER' | 'SUPPORT' | 'ADMIN' | 'SYSTEM';

export const ACTOR_ROLES: readonly ActorRole[] = [
  'PASSENGER',
  'DRIVER',
  'OPERATOR',
  'FLEET_MANAGER',
  'SUPPORT',
  'ADMIN',
  'SYSTEM',
];

/** `components.schemas.Actor` : auteur d'une action. */
export interface Actor {
  /** Absent pour une action du système. */
  userId?: Uuid | null;
  role: ActorRole;
  displayName?: string | null;
}

/** `components.schemas.FareRecord` : version du tarif dans l'historique. */
export interface FareRecord extends Fare {
  /** Fin de validité ; `null` pour le tarif en vigueur. */
  effectiveUntil: DateTimeUtc | null;
  createdBy: Actor;
}

/** `components.schemas.FareRecordPage` : du plus récent au plus ancien. */
export interface FareRecordPage extends PageInfo {
  items: FareRecord[];
}

/** `components.schemas.FareUpdate`. */
export interface FareUpdate {
  /** Nouveau prix d'une course en francs CFA entiers, au moins 1. */
  priceXof: number;
}

/** Bornes de `FareUpdate.priceXof` : `minimum: 1`, aucun maximum dans le contrat. */
export const FARE_LIMITS = {
  priceXofMin: 1,
} as const;

/**
 * Montant reçu (`priceXof` du tarif, de l'historique ou de la réponse de `updateFare`)
 * représentable exactement par le navigateur. Le contrat déclare `int64` sans maximum : un
 * entier au-delà de `Number.MAX_SAFE_INTEGER` (2^53 − 1) est arrondi par le décodage JSON
 * (`9007199254740993` devient `9007199254740992`) et n'est jamais « sûr ». Un tel montant n'est
 * ni affiché ni comparé comme s'il était exact.
 */
export function isExactAmount(value: unknown): value is number {
  return Number.isSafeInteger(value);
}
