import { maintenanceDueAlert, silentAlert } from '../../../testing/tracking-fixtures';
import {
  ALERT_ACKNOWLEDGE_ROLES,
  acknowledgementComment,
  acknowledgementIntroKey,
  acknowledgerRoleKey,
  commentLength,
  commentProblem,
} from './alert-acknowledgement';

describe('Prise en charge d’une alerte : règles d’affichage', () => {
  it('reprend les rôles du contrat de acknowledgeAlert, sans le support', () => {
    expect(ALERT_ACKNOWLEDGE_ROLES).toEqual(['OPERATOR', 'FLEET_MANAGER', 'ADMIN']);
  });

  it('compte les caractères comme le serveur : un émoji compte pour un', () => {
    expect(commentLength('')).toBe(0);
    expect(commentLength('abc')).toBe(3);
    expect(commentLength('🙂')).toBe(1);
    expect('🙂'.length).toBe(2);
  });

  it('admet un commentaire vide et 1 000 caractères, refuse au-delà', () => {
    expect(commentProblem('')).toBeNull();
    expect(commentProblem('a'.repeat(1000))).toBeNull();
    expect(commentProblem('🙂'.repeat(1000))).toBeNull();
    expect(commentProblem('a'.repeat(1001))).toBe('tooLong');
  });

  it('refuse les caractères de contrôle, sauf tabulation et fins de ligne', () => {
    expect(commentProblem('ligne 1\nligne 2\r\n\tfin')).toBeNull();
    expect(commentProblem('a\u0000b')).toBe('controlCharacter');
    expect(commentProblem('a\u001bb')).toBe('controlCharacter');
    expect(commentProblem('a\u0085b')).toBe('controlCharacter');
  });

  it('traduit le rôle de l’auteur, jamais son nom ni son identifiant', () => {
    const acknowledged = (role: string) =>
      silentAlert({
        status: 'ACKNOWLEDGED',
        acknowledgedBy: { userId: 'u-1', role, displayName: 'Nom' } as never,
      });
    expect(acknowledgerRoleKey(acknowledged('OPERATOR'))).toBe('alertAck.actorRole.OPERATOR');
    expect(acknowledgerRoleKey(acknowledged('ADMIN'))).toBe('alertAck.actorRole.ADMIN');
    expect(acknowledgerRoleKey(acknowledged('NOUVEAU'))).toBe('alertAck.actorRole.unknown');
    expect(acknowledgerRoleKey(silentAlert({ acknowledgedBy: null }))).toBeNull();
  });

  it('n’affiche pas un commentaire absent, vide ou fait d’espaces', () => {
    expect(acknowledgementComment(silentAlert({ acknowledgementComment: null }))).toBeNull();
    expect(acknowledgementComment(silentAlert({ acknowledgementComment: '  ' }))).toBeNull();
    expect(acknowledgementComment(silentAlert({ acknowledgementComment: 'Vu' }))).toBe('Vu');
  });

  it('choisit le texte d’introduction selon le type de l’alerte', () => {
    expect(acknowledgementIntroKey(silentAlert())).toBe('alertAck.intro.TABLET_SILENT');
    expect(acknowledgementIntroKey(maintenanceDueAlert())).toBe('alertAck.intro.MAINTENANCE_DUE');
    expect(acknowledgementIntroKey(silentAlert({ type: 'SAFETY' }))).toBe('alertAck.intro.SAFETY');
    expect(acknowledgementIntroKey(silentAlert({ type: 'OUT_OF_ZONE' }))).toBe(
      'alertAck.intro.OUT_OF_ZONE',
    );
    expect(acknowledgementIntroKey(silentAlert({ type: 'OFF_DUTY_MOVEMENT' }))).toBe(
      'alertAck.intro.other',
    );
  });
});
