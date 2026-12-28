import { DriverDocument } from '../../api/driver-document.models';
import { BackofficeRole } from '../../auth/roles';
import { dakarDay } from '../../shared/dakar-time';

/** Rôles du contrat (`x-roles`) des pièces du dossier chauffeur. */
export const DRIVER_DOCUMENT_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER', 'ADMIN'];

/**
 * Nombre de jours écoulés depuis l'expiration d'un permis en vigueur, à la date de Dakar ; `null`
 * s'il n'est pas expiré. Le jour de l'expiration ne compte pas comme expiré (maquette). Les autres
 * types et les pièces remplacées ne portent pas de badge.
 */
export function daysSinceExpiry(document: DriverDocument, now = Date.now()): number | null {
  if (document.type !== 'DRIVING_LICENSE' || document.status !== 'CURRENT') {
    return null;
  }
  const expiry = Date.parse(`${document.expiresOn}T00:00:00Z`);
  const today = Date.parse(`${dakarDay(now)}T00:00:00Z`);
  return expiry < today ? Math.round((today - expiry) / 86_400_000) : null;
}

const SIZE = new Intl.NumberFormat('fr-FR', { maximumFractionDigits: 1 });

/** Taille d'un fichier : clé d'unité et valeur (« 418 Ko », « 2,5 Mo »). */
export function fileSize(bytes: number): { key: string; value: string } {
  return bytes < 1_000_000
    ? { key: 'bo.dc.v.ko', value: SIZE.format(Math.max(1, Math.round(bytes / 1000))) }
    : { key: 'bo.dc.v.mo', value: SIZE.format(bytes / 1_000_000) };
}

/** Format écrit en clair, et extension du fichier enregistré. */
export const FILE_FORMATS: Record<string, { label: string; extension: string }> = {
  'image/jpeg': { label: 'JPEG', extension: 'jpg' },
  'image/png': { label: 'PNG', extension: 'png' },
  'application/pdf': { label: 'PDF', extension: 'pdf' },
};
