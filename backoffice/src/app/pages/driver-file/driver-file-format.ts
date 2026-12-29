import { HttpErrorResponse } from '@angular/common/http';

import { DriverDocument } from '../../api/driver-document.models';
import { BackofficeRole } from '../../auth/roles';
import { dakarDay, dakarDayStartUtc } from '../../shared/dakar-time';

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

/** Formats acceptés par le contrat (`uploadDriverDocument`), pour le sélecteur et son contrôle. */
export const ACCEPTED_TYPES = Object.keys(FILE_FORMATS);

const TYPED_DAY = /^(\d{2})\/(\d{2})\/(\d{4})$/;

/** Jour saisi `JJ/MM/AAAA` au format du contrat `AAAA-MM-JJ` ; `null` s'il n'existe pas. */
export function isoDay(typed: string): string | null {
  const match = TYPED_DAY.exec(typed.trim());
  if (!match) {
    return null;
  }
  const day = `${match[3]}-${match[2]}-${match[1]}`;
  return dakarDayStartUtc(day) === null ? null : day;
}

/** Délai de l'en-tête `Retry-After`, en secondes entières ; 1 (minimum du contrat) s'il manque. */
export function retryAfterSeconds(failure: unknown): number {
  const header = failure instanceof HttpErrorResponse ? failure.headers.get('Retry-After') : null;
  const seconds = Number(header);
  return Number.isInteger(seconds) && seconds > 0 ? seconds : 1;
}
