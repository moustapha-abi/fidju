import { driverDocument } from '../../../testing/driver-document-fixtures';
import { daysSinceExpiry, fileSize, isoDay, retryAfterSeconds } from './driver-file-format';

const NOW = Date.parse('2026-12-28T12:00:00Z');

describe('Format du dossier chauffeur', () => {
  it('dit un permis expiré à partir du lendemain de la date d’expiration', () => {
    expect(daysSinceExpiry(driverDocument({ expiresOn: '2026-12-28' }), NOW)).toBeNull();
    expect(daysSinceExpiry(driverDocument({ expiresOn: '2026-12-27' }), NOW)).toBe(1);
    expect(daysSinceExpiry(driverDocument({ expiresOn: '2026-12-18' }), NOW)).toBe(10);
  });

  it('ne signale ni les autres types, ni les pièces remplacées, ni une date absente', () => {
    const past = { expiresOn: '2020-01-01' };
    expect(daysSinceExpiry(driverDocument({ ...past, type: 'ID_CARD' }), NOW)).toBeNull();
    expect(daysSinceExpiry(driverDocument({ ...past, status: 'REPLACED' }), NOW)).toBeNull();
    expect(daysSinceExpiry(driverDocument({ expiresOn: null }), NOW)).toBeNull();
  });

  it('écrit la taille en Ko puis en Mo, avec une virgule', () => {
    expect(fileSize(418_000)).toEqual({ key: 'bo.dc.v.ko', value: '418' });
    expect(fileSize(2_500_000)).toEqual({ key: 'bo.dc.v.mo', value: '2,5' });
  });
});

describe('saisie et délai de renvoi', () => {
  it('lit un jour JJ/MM/AAAA et refuse un jour qui n’existe pas', () => {
    expect(isoDay(' 08/01/2032 ')).toBe('2032-01-08');
    expect(isoDay('31/02/2032')).toBeNull();
    expect(isoDay('2032-01-08')).toBeNull();
  });

  it('retient une seconde quand Retry-After manque', () => {
    expect(retryAfterSeconds(new Error('réseau'))).toBe(1);
  });
});
