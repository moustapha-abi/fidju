/**
 * Rôles du back-office (rôles de royaume Keycloak, `docs/api/openapi.yaml`, extension `x-roles`).
 * Ils ne servent qu'à adapter l'interface : l'API reste la seule garantie de sécurité.
 */
export const BACKOFFICE_ROLES = ['OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN'] as const;

export type BackofficeRole = (typeof BACKOFFICE_ROLES)[number];

export function isBackofficeRole(value: unknown): value is BackofficeRole {
  return typeof value === 'string' && (BACKOFFICE_ROLES as readonly string[]).includes(value);
}

/**
 * Rôles du back-office lus dans le jeton d'accès Keycloak (`realm_access.roles`), dans l'ordre de
 * `BACKOFFICE_ROLES`. Les autres rôles (`PASSENGER`, `DRIVER`, `TABLET`…) sont ignorés.
 */
export function backofficeRolesFromClaims(claims: unknown): BackofficeRole[] {
  if (claims === null || typeof claims !== 'object') {
    return [];
  }
  const realmAccess = (claims as Record<string, unknown>)['realm_access'];
  if (realmAccess === null || typeof realmAccess !== 'object') {
    return [];
  }
  const roles = (realmAccess as Record<string, unknown>)['roles'];
  if (!Array.isArray(roles)) {
    return [];
  }
  return BACKOFFICE_ROLES.filter((role) => roles.includes(role));
}
