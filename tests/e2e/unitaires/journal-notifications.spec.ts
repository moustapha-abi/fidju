import { expect, test } from '@playwright/test';
import { FauxLAfricaMobile, IDENTIFIANTS_SMS_FACTICES } from '../outils/faux-sms';
import { envoisPush, smsDeSecours } from '../outils/journal-notifications';

const COURSE = '11111111-2222-3333-4444-555555555555';
const AUTRE = '99999999-2222-3333-4444-555555555555';

const push = (course: string, version: number, installations: number, envoyees: number): string =>
  `2027-01-05T10:00:00.000Z  INFO 1 --- s.f.notification.RideStepPush : Push d'étape : course ${course} version ` +
  `${version}, ${installations} installation(s), ${envoyees} envoyée(s), 0 jeton(s) invalide(s) retiré(s), 0 échec(s).`;

test.describe('Lecture du journal des notifications d\'étape (G2-2.13)', () => {
  test('envois push : ceux de la course seulement, avec leurs décomptes, dans l\'ordre', () => {
    const journal = [push(COURSE, 4, 0, 0), push(AUTRE, 4, 1, 1), push(COURSE, 5, 1, 1)].join('\n');
    expect(envoisPush(journal, COURSE)).toEqual([
      { version: 4, installations: 0, envoyees: 0, jetonsInvalides: 0, echecs: 0 },
      { version: 5, installations: 1, envoyees: 1, jetonsInvalides: 0, echecs: 0 },
    ]);
    expect(envoisPush('', COURSE)).toEqual([]);
  });

  test('SMS de secours : étape et issue, pour chaque forme de ligne du cœur ; les autres courses et SMS sont ignorés', () => {
    const journal = [
      `x : SMS de secours : course ${COURSE} statut ACCEPTEE, compte du passager inconnu, rien envoyé.`,
      `x : SMS de secours : course ${COURSE} statut SUR_PLACE remis à la passerelle.\r`,
      `x : SMS de secours : course ${COURSE} statut SUR_PLACE non envoyé (refus ou panne), pas de nouvelle tentative.`,
      `x : SMS de secours : course ${AUTRE} statut ACCEPTEE remis à la passerelle.`,
      `x : SMS client de course saisie : course ${COURSE} statut ACCEPTEE remis à la passerelle.`,
    ].join('\n');
    expect(smsDeSecours(journal, COURSE)).toEqual([
      { statut: 'ACCEPTEE', issue: 'compte du passager inconnu, rien envoyé' },
      { statut: 'SUR_PLACE', issue: 'remis à la passerelle' },
      { statut: 'SUR_PLACE', issue: 'non envoyé (refus ou panne), pas de nouvelle tentative' },
    ]);
  });

  test('bouchon SMS : le nombre des SMS autres que de code couvre tous les destinataires', async () => {
    const faux = await FauxLAfricaMobile.demarrer(0);
    const envoyer = (to: string, text: string): Promise<Response> =>
      fetch(`http://127.0.0.1:${faux.portEcoute}/`, {
        method: 'POST',
        body: JSON.stringify({ ...IDENTIFIANTS_SMS_FACTICES, to, text }),
      });
    try {
      expect(faux.nombreAutresMessages()).toBe(0);
      await envoyer('+221000000001', 'Votre code FIDJU : 123456. Ne le donnez a personne.');
      expect(faux.nombreAutresMessages()).toBe(0);
      await envoyer('+221000000001', 'Texte fictif');
      await envoyer('+221000000002', 'Texte fictif');
      expect(faux.nombreAutresMessages()).toBe(2);
    } finally {
      await faux.arreter();
    }
  });
});
