import { AccountDeletionRequest } from '../../api/account-deletion.models';
import { BackofficeRole } from '../../auth/roles';
import { formatDakarDateTime } from '../../shared/format.pipes';

/** Rôles du contrat (`x-roles`) des opérations de suppression : support et administrateur. */
export const ACCOUNT_DELETION_ROLES: readonly BackofficeRole[] = ['SUPPORT', 'ADMIN'];

/** Jour civil de Dakar d'un instant : `03/10/2026`. */
export function dakarDay(value: string): string {
  return formatDakarDateTime(value).split(' · ')[0];
}

/** Masque du serveur affiché avec les points de la maquette ; `null` s'il n'y a pas de numéro. */
export function maskedPhone(value: string | null): string | null {
  return value ? value.replace(/\*/g, '•') : null;
}

export interface StatusBadge {
  readonly labelKey: string;
  readonly tone: 'yellow' | 'black' | 'green' | 'red';
}

/** Libellé et couleur de l'état ; `null` pour un état inconnu. */
export function statusBadge(request: AccountDeletionRequest): StatusBadge | null {
  switch (request.status) {
    case 'RECEIVED':
      return { labelKey: 'bo.sup.etat.recue', tone: 'yellow' };
    case 'ACCOUNT_DISABLED':
      return { labelKey: 'bo.sup.etat.desactive', tone: 'black' };
    case 'DATA_ERASED':
      return { labelKey: 'bo.sup.etat.efface', tone: 'green' };
    case 'FAILED':
      return {
        labelKey:
          request.failure?.step === 'DEACTIVATION'
            ? 'bo.sup.etat.echecDesactivation'
            : 'bo.sup.etat.echec',
        tone: 'red',
      };
    default:
      return null;
  }
}

export function channelKey(channel: string): string | null {
  if (channel === 'EMAIL') return 'bo.sup.canal.courriel';
  if (channel === 'APP') return 'bo.sup.canal.app';
  return null;
}

/** Réunit les lectures, sans doublon, dans l'ordre du contrat (`requestedAt` décroissant, `id`). */
export function mergeRequests(
  ...lists: readonly (readonly AccountDeletionRequest[])[]
): AccountDeletionRequest[] {
  const byId = new Map<string, AccountDeletionRequest>();
  for (const list of lists) {
    for (const item of list) {
      byId.set(item.id, item);
    }
  }
  return [...byId.values()].sort(
    (a, b) => Date.parse(b.requestedAt) - Date.parse(a.requestedAt) || a.id.localeCompare(b.id),
  );
}
