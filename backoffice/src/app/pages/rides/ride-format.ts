import { isExactAmount } from '../../api/pricing.models';
import { Place, Ride, RIDE_ORIGINS, RIDE_STATUSES } from '../../api/ride.models';

/** Numéro sénégalais E.164 du contrat (`PhoneNumber`). */
const SENEGAL_PHONE = /^\+221(\d{2})(\d{3})(\d{2})(\d{2})$/;

/**
 * Numéro E.164 sénégalais lisible au téléphone : `+221 77 000 00 01`. Tout autre texte est rendu
 * tel quel (le serveur reste seul juge de la validité du numéro).
 */
export function formatPhoneNumber(value: string | null | undefined): string {
  if (!value) {
    return '';
  }
  const match = SENEGAL_PHONE.exec(value);
  return match ? `+221 ${match[1]} ${match[2]} ${match[3]} ${match[4]}` : value;
}

/** Clé de traduction du statut ; un statut inconnu du client a un libellé fixe. */
export function rideStatusKey(status: string): string {
  return (RIDE_STATUSES as readonly string[]).includes(status)
    ? `rides.status.${status}`
    : 'rides.status.unknown';
}

/** Clé de traduction de l'origine ; une origine inconnue du client a un libellé fixe. */
export function rideOriginKey(origin: string): string {
  return (RIDE_ORIGINS as readonly string[]).includes(origin)
    ? `rides.origin.${origin}`
    : 'rides.origin.unknown';
}

/**
 * Montant en francs CFA entiers reçu du serveur : valeur exacte seulement (`int64` décodé sans
 * arrondi), jamais négative. Sinon `null`, et l'écran affiche « Montant non affichable ».
 */
export function exactXof(value: unknown): number | null {
  return isExactAmount(value) && value >= 0 ? value : null;
}

/** Prénom et nom du chauffeur (le nom n'est servi qu'au back-office) ; jamais sa note. */
export function rideDriverName(item: Ride): string {
  const driver = item.driver;
  if (!driver) {
    return '';
  }
  return [driver.firstName, driver.lastName].filter((part) => !!part).join(' ');
}

/** Libellé d'un lieu ; jamais ses coordonnées. */
export function ridePlaceLabel(place: Place | null | undefined): string {
  return place?.label?.trim() ?? '';
}
