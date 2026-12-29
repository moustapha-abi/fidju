import { DateTimeUtc, PageInfo, Uuid } from './fleet.models';

/** `components.schemas.DriverDocumentType`, dans l'ordre d'affichage du dossier. */
export const DRIVER_DOCUMENT_TYPES = ['ID_CARD', 'DRIVING_LICENSE', 'PHOTO'] as const;
export type DriverDocumentType = (typeof DRIVER_DOCUMENT_TYPES)[number];

/** `components.schemas.DriverDocumentStatus`. */
export type DriverDocumentStatus = 'CURRENT' | 'REPLACED';

/** Formats de fichier du contrat (`DriverDocument.contentType`). */
export type DriverDocumentContentType = 'image/jpeg' | 'image/png' | 'application/pdf';

/** `components.schemas.DriverDocument` : métadonnées d'une pièce (données personnelles). */
export interface DriverDocument {
  id: Uuid;
  driverId: Uuid;
  type: DriverDocumentType;
  status: DriverDocumentStatus;
  documentNumber?: string | null;
  issuedOn?: string | null;
  expiresOn?: string | null;
  contentType: DriverDocumentContentType;
  sizeBytes: number;
  uploadedBy: { role: string; userId?: Uuid | null; displayName?: string | null };
  uploadedAt: DateTimeUtc;
}

/** `components.schemas.DriverDocumentPage`. */
export type DriverDocumentPage = PageInfo & { items: DriverDocument[] };

/** `components.schemas.DriverDocumentUpload` : corps `multipart/form-data` de l'ajout. */
export interface DriverDocumentUpload {
  type: DriverDocumentType;
  file: File;
  documentNumber?: string;
  issuedOn?: string;
  expiresOn?: string;
}

/** `components.schemas.DriverDocumentUpdate` : au moins un champ, `null` pour l'effacer. */
export interface DriverDocumentUpdate {
  documentNumber?: string | null;
  issuedOn?: string | null;
  expiresOn?: string | null;
}
