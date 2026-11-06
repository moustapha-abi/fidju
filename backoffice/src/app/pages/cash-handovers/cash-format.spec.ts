import { driver } from '../../../testing/driver-fixtures';
import {
  cashAmount,
  cashStatusClass,
  cashStatusKey,
  declaredGap,
  driverName,
  gapOf,
} from './cash-format';

describe('Caisse : mise en forme', () => {
  it('donne le libellé et la pastille de chaque statut du contrat, et un repli pour un inconnu', () => {
    expect(cashStatusKey('PENDING_VALIDATION')).toBe('cash.status.PENDING_VALIDATION');
    expect(cashStatusKey('VALIDATED')).toBe('cash.status.VALIDATED');
    expect(cashStatusKey('CORRECTED')).toBe('cash.status.unknown');
    expect(cashStatusClass('VALIDATED')).toBe('status-VALIDATED');
    expect(cashStatusClass('<b>')).toBe('status-unknown');
  });

  it('ne garde que les montants entiers exacts et positifs ou nuls', () => {
    expect(cashAmount(0)).toBe(0);
    expect(cashAmount(1900)).toBe(1900);
    expect(cashAmount(-100)).toBeNull();
    expect(cashAmount(19.5)).toBeNull();
    expect(cashAmount('1900')).toBeNull();
    expect(cashAmount(2 ** 60)).toBeNull();
    expect(cashAmount(null)).toBeNull();
  });

  it('lit un écart signé en excédent, manque ou aucun écart', () => {
    expect(gapOf(0)).toEqual({ key: 'cash.gap.none', amount: 0 });
    expect(gapOf(200)).toEqual({ key: 'cash.gap.surplus', amount: 200 });
    expect(gapOf(-100)).toEqual({ key: 'cash.gap.shortfall', amount: 100 });
    expect(gapOf(null)).toBeNull();
    expect(gapOf(1.5)).toBeNull();
  });

  it('calcule l’écart déclaré : montant déclaré moins montant attendu', () => {
    expect(declaredGap(1800, 1900)).toEqual({ key: 'cash.gap.shortfall', amount: 100 });
    expect(declaredGap(2000, 1900)).toEqual({ key: 'cash.gap.surplus', amount: 100 });
    expect(declaredGap(1900, 1900)).toEqual({ key: 'cash.gap.none', amount: 0 });
    expect(declaredGap(undefined, 1900)).toBeNull();
  });

  it('compose le nom du chauffeur, vide s’il n’est pas connu', () => {
    expect(driverName(driver())).toBe('Modou Démo');
    expect(driverName(null)).toBe('');
  });
});
