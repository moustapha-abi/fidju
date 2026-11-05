import { User } from '../app/api/account.models';

/**
 * Compte fictif conforme au schéma `User` du contrat : noms « Démo », matricule `CH-DEMO-0x`,
 * numéro fictif de la plage de démonstration, aucun vrai courriel.
 */
export function user(overrides: Partial<User> = {}): User {
  return {
    id: '0193f0c2-0000-7000-8000-0000000000c1',
    phoneNumber: '+221770000011',
    email: null,
    firstName: 'Aliou',
    lastName: 'Démo',
    language: 'fr',
    roles: ['DRIVER'],
    enabled: true,
    driverProfile: { employeeNumber: 'CH-DEMO-01', licenseNumber: 'PERMIS-DEMO-01' },
    createdAt: '2026-11-02T08:30:00Z',
    ...overrides,
  };
}
