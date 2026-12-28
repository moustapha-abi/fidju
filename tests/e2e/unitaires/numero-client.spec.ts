import { expect, test } from '@playwright/test';
import { cheminsAvecNumero } from '../outils/numero-client';

const NUMERO = '+221000000001';

test.describe('Recherche du numéro du client dans une réponse', () => {
  test('trouve le numéro avec indicatif, sans « + », national, espacé, et dit où', () => {
    const corps = {
      passenger: { phoneNumber: NUMERO },
      items: [{ note: 'rappeler le 000000001.' }, { note: '221000000001' }, { note: 'tel:+221 00 000 00 01' }],
      compte: 221000000001,
    };
    expect(cheminsAvecNumero(corps, NUMERO)).toEqual([
      '$.passenger.phoneNumber',
      '$.items[0].note',
      '$.items[1].note',
      '$.items[2].note',
      '$.compte',
    ]);
  });

  test('trouve le numéro utilisé comme clé', () => {
    expect(cheminsAvecNumero({ [NUMERO]: true }, NUMERO)).toEqual(['$ (clé)']);
  });

  test('ne retient ni un numéro absent ou nul, ni un identifiant qui finit par les mêmes chiffres, ni un autre numéro', () => {
    const corps = {
      id: '0192b5a0-2222-7000-8000-000000000001',
      autre: '+221000000002',
      plusLong: '1000000001',
      passenger: { phoneNumber: null },
      vide: undefined,
    };
    expect(cheminsAvecNumero(corps, NUMERO)).toEqual([]);
    expect(cheminsAvecNumero(undefined, NUMERO)).toEqual([]);
  });

  test('refuse un numéro qui n\'est pas au format du contrat : un contrôle ne passe pas à vide', () => {
    expect(() => cheminsAvecNumero({}, '')).toThrow(/format du contrat/);
    expect(() => cheminsAvecNumero({}, '000000001')).toThrow(/format du contrat/);
  });
});
