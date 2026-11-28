import { STAFF_ROLES, User } from '../../api/account.models';

/** Clé de traduction d'un rôle du compte ; un rôle inconnu du client a un libellé fixe. */
export function accountRoleKey(role: string): string {
  return (STAFF_ROLES as readonly string[]).includes(role)
    ? `accounts.role.${role}`
    : 'accounts.role.unknown';
}

/**
 * Clé de traduction de la langue du compte. Français seul (ADR 0057) : `fr` et `wo` (réservée, un
 * compte `wo` reçoit ses messages en français) s'affichent « Français » ; absente ou inconnue,
 * un libellé fixe.
 */
export function accountLanguageKey(language: string | null | undefined): string {
  return language === 'fr' || language === 'wo'
    ? 'accounts.language.fr'
    : 'accounts.language.unknown';
}

/** Prénom puis nom, tels que servis par le serveur (rendus par interpolation seulement). */
export function accountName(user: Pick<User, 'firstName' | 'lastName'>): string {
  return [user.firstName, user.lastName]
    .map((part) => (part ?? '').trim())
    .filter((part) => part.length > 0)
    .join(' ');
}

/** Matricule d'un compte chauffeur, ou chaîne vide. */
export function accountEmployeeNumber(user: Pick<User, 'driverProfile'>): string {
  return user.driverProfile?.employeeNumber?.trim() ?? '';
}
