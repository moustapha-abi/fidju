/**
 * Numéros de téléphone fictifs des scénarios de bout en bout (catalogue, section 2 : « données fictives seulement »).
 *
 * À FAIRE VALIDER PAR LE TITULAIRE COMME N'APPARTENANT À PERSONNE (catalogue, section 5, point 6). Tant que cette
 * validation n'est pas donnée, ces numéros ne servent que sur la pile de développement, où aucun SMS réel ne part :
 * en local, le fournisseur de SMS est `fake` ; dans la CI (`.github/workflows/e2e.yml`), le cœur utilise l'adaptateur
 * LAfricaMobile pointé vers une adresse locale, que seuls les scénarios des SMS du client (G2-3) et de connexion du
 * passager écoutent, le temps de leur passage (bouchon `outils/faux-sms.ts`) : en dehors, un SMS échoue (connexion
 * refusée). Ils ne doivent jamais être utilisés en recette avec un fournisseur réel.
 *
 * Format du contrat (`PhoneNumber`) : `^\+221[0-9]{9}$`. Les neuf chiffres suivant l'indicatif commencent par 0, ce qui
 * n'est pas un début de numéro d'abonné sénégalais (mobiles en 7, fixes en 3) : les numéros ne correspondent à aucune
 * ligne attribuée. Le cœur ne contrôle que ce format (`sn.fidju.shared.PhoneNumber`).
 */
export const NUMEROS_FICTIFS: readonly string[] = [
  '+221000000001',
  '+221000000002',
  '+221000000003',
  '+221000000004',
  '+221000000005',
  '+221000000006',
  '+221000000007',
  '+221000000008',
];

/**
 * Numéro fictif tenu HORS de la liste fermée des envois de SMS (`FIDJU_NOTIFICATION_SMS_ALLOWED_NUMBERS` du workflow) :
 * il sert à constater le refus de la politique d'envoi (ADR 0062, décision 4 ; G2-3.3). Mêmes réserves que ci-dessus.
 */
export const NUMERO_HORS_LISTE_FICTIF = '+221000000099';

/** Motif du contrat pour un numéro (`PhoneNumber`). */
export const MOTIF_NUMERO = /^\+221[0-9]{9}$/;

/**
 * Numéro fictif du test : pris dans la liste, au hasard, pour que deux exécutions successives ne butent pas sur le
 * même client (le cœur n'impose aucune unicité, mais la course ouverte d'un client est plus facile à isoler).
 */
export function numeroFictif(): string {
  const index = Math.floor(Math.random() * NUMEROS_FICTIFS.length);
  return NUMEROS_FICTIFS[index] as string;
}

/**
 * Numéros fictifs des comptes chauffeurs créés par la préparation du préalable P2 (`outils/chauffeur.ts`). Séparés de
 * la liste des clients pour qu'aucun numéro de client ne tombe sur celui d'un compte de l'annuaire (le numéro d'un
 * compte est unique). Même format et mêmes réserves que ci-dessus : à faire valider par le titulaire.
 */
export const NUMEROS_CHAUFFEURS_FICTIFS: readonly string[] = ['+221000000101', '+221000000102', '+221000000103'];

/**
 * Numéros fictifs des comptes chauffeurs des tricycles 3 à 8 de la flotte d'essai (`outils/flotte.ts`, G2-5.2). Même
 * format et mêmes réserves que ci-dessus. Ils ne sont pas dans la liste fermée des envois du workflow : le scénario ne
 * provoque aucun SMS à un chauffeur.
 */
export const NUMEROS_FLOTTE_FICTIFS: readonly string[] = [
  '+221000000104',
  '+221000000105',
  '+221000000106',
  '+221000000107',
  '+221000000108',
  '+221000000109',
];

/**
 * Numéros fictifs de la connexion du passager (L1-ACC-01, #671, scénario `scenarios/l1-acc-01-connexion-passager.spec.ts`).
 *
 * Ce scénario fait envoyer de VRAIS codes par l'adaptateur LAfricaMobile du cœur... vers un bouchon local du test
 * (`outils/faux-sms.ts`), jamais vers le fournisseur. Le cœur n'envoie qu'aux numéros d'une liste fermée
 * (`FIDJU_NOTIFICATION_SMS_ALLOWED_NUMBERS`, ADR 0062, décision 4). Dans la CI, cette liste contient les cent numéros
 * ci-dessous (`+2210000030` suivi de `00` à `99`, construits de la même façon par `.github/workflows/e2e.yml` ; un test
 * des utilitaires vérifie l'accord) ET les numéros fictifs des autres scénarios ci-dessus (clients et chauffeurs). Ces
 * derniers n'y changent rien au résultat de la connexion : le bouchon ne tourne que pendant les scénarios qui lisent des
 * SMS, donc un SMS d'un autre scénario part vers une adresse locale sans écoute, échoue, et cet échec reste sans
 * effet sur la course (un SMS en échec n'est pas retenté, `backend/README.md`). Aucun numéro réel n'y figure.
 *
 * Même convention que les numéros ci-dessus : les neuf chiffres après l'indicatif commencent par 0, aucune ligne attribuée.
 * Un numéro identifie un passager pour toute la vie de la base : le premier passage d'un numéro crée le compte. Le
 * scénario tire donc ses numéros au hasard dans cette liste et exige une base neuve (README, section 6.16).
 */
export const PREFIXE_NUMEROS_CONNEXION = '+2210000030';

export const NUMEROS_CONNEXION_FICTIFS: readonly string[] = Array.from(
  { length: 100 },
  (_, rang) => `${PREFIXE_NUMEROS_CONNEXION}${String(rang).padStart(2, '0')}`,
);

/** Tire des numéros distincts de `NUMEROS_CONNEXION_FICTIFS` (mélange de Fisher-Yates ; `hasard` est injectable pour les tests). */
export function numerosDeConnexion(nombre: number, hasard: () => number = Math.random): string[] {
  if (!Number.isInteger(nombre) || nombre < 1 || nombre > NUMEROS_CONNEXION_FICTIFS.length) {
    throw new Error(`Nombre de numéros demandé hors bornes : ${nombre}.`);
  }
  const reste = [...NUMEROS_CONNEXION_FICTIFS];
  const tires: string[] = [];
  for (let i = 0; i < nombre; i++) {
    const index = Math.min(reste.length - 1, Math.floor(hasard() * reste.length));
    tires.push(reste.splice(index, 1)[0] as string);
  }
  return tires;
}

/** Numéro masqué pour les preuves : l'indicatif et les deux derniers chiffres seulement. */
export function masquerNumero(numero: string): string {
  return numero.replace(/^(\+221)[0-9]{7}([0-9]{2})$/, '$1*******$2');
}
