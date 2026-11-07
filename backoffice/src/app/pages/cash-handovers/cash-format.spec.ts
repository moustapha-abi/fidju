import { FormControl } from '@angular/forms';

import { driver } from '../../../testing/driver-fixtures';
import {
  cashAmount,
  cashStatusClass,
  cashStatusKey,
  declaredGap,
  driverName,
  gapOf,
  parseReceivedAmount,
  receivedAmountValidator,
  vehicleOf,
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

  it('accepte un montant remis entier positif ou nul, tel qu’il est écrit', () => {
    const check = (value: unknown) => receivedAmountValidator(new FormControl(value));

    expect(check('0')).toBeNull();
    expect(check(' 1800 ')).toBeNull();
    expect(check('')).toEqual({ required: true });
    expect(check('   ')).toEqual({ required: true });
    expect(check(null)).toEqual({ required: true });
    expect(check('-5')).toEqual({ min: { min: 0, actual: -5 } });
    for (const refused of ['1800,5', '1800.5', '1e3', '1 800', '1800 FCFA', 'abc', '+5']) {
      expect(check(refused)).toEqual({ integer: true });
    }
    expect(check('9007199254740993')).toEqual({ tooLarge: true });
  });

  it('lit le montant remis valide, sinon rien', () => {
    expect(parseReceivedAmount('0')).toBe(0);
    expect(parseReceivedAmount(' 1800 ')).toBe(1800);
    expect(parseReceivedAmount('-5')).toBeNull();
    expect(parseReceivedAmount('1800,5')).toBeNull();
    expect(parseReceivedAmount('9007199254740993')).toBeNull();
    expect(parseReceivedAmount(1800)).toBeNull();
  });

  it('lit le véhicule porté par la remise, sinon rien', () => {
    const vehicle = { id: 'v-1', plateNumber: 'DEMO-ZG-01', fleetNumber: null };
    expect(vehicleOf({ vehicle })).toBe(vehicle);
    expect(vehicleOf({})).toBeNull();
    expect(vehicleOf({ vehicle: null })).toBeNull();
    expect(vehicleOf({ vehicle: { id: 'v-1', plateNumber: '  ' } })).toBeNull();
  });
});
