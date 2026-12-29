import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { expect, test, type TestInfo } from '@playwright/test';
import {
  ClientConnexionPassager,
  CLIENT_PASSAGER,
  chercherFuites,
  codeDifferent,
  masquerCorps,
  type DemandeCode,
  type Jetons,
  type PageDeCourses,
  type Profil,
  type Reponse,
  type Secrets,
} from '../outils/connexion-passager';
import { lireConfig } from '../outils/config';
import { FauxLAfricaMobile } from '../outils/faux-sms';
import { FichierDesSecrets, type CategorieSecret } from '../outils/secrets-scenario';
import { AdminKeycloak, attributsObligatoires, exigerPileDeDeveloppement, profilDeLaRecette } from '../outils/keycloak-admin';
import { revendicationsDuJeton } from '../outils/chauffeur';
import { masquerNumero, numerosDeConnexion } from '../donnees/numeros-fictifs';

/**
 * Connexion du passager avec le VRAI cœur, le VRAI Keycloak et son extension « ticket passager » (L1-ACC-01, #671,
 * « essai complet » exigé avant l'ouverture de la route ; L1-QA-01, #510).
 *
 * Ce qui n'était pas prouvé avant : `verifyOtp` du cœur était testé contre un faux Keycloak, et l'extension contre un
 * ticket fabriqué par script. Ici le cœur signe le ticket avec sa clé privée jetable (générée par le job), Keycloak le
 * vérifie avec la clé publique importée avec le royaume, et délivre des jetons que le cœur accepte ensuite.
 *
 * Pile exigée (`tests/e2e/README.md`, section 6.16, et `.github/workflows/e2e.yml`) : cœur en profil `dev` avec
 * - l'administration Keycloak réelle (`FIDJU_KC_ADMIN_PROVIDER=keycloak`, client `fidju-backend`) ;
 * - la clé privée du ticket, l'adresse de Keycloak, l'émetteur et l'audience du ticket ;
 * - les limites de `verifyOtp` de l'ADR 0090 (60 par 15 minutes) ;
 * - l'adaptateur LAfricaMobile pointé vers le bouchon local de ce test (`outils/faux-sms.ts`), avec la liste fermée des
 *   numéros fictifs de `donnees/numeros-fictifs.ts`. Le code n'étant gardé qu'en empreinte et jamais journalisé, le
 *   bouchon le lit dans le texte du SMS, comme le téléphone du passager. Aucun appel au vrai LAfricaMobile.
 *
 * Aucun jeton, code, ticket ni numéro complet dans les preuves (critère 5) : le client masque tout (`masquerCorps`), et
 * chaque pièce jointe est contrôlée avant d'être jointe.
 *
 * Base neuve exigée : un numéro n'est « nouveau » qu'à sa première connexion.
 */

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const JOURS = 24 * 3600;

/** Rôles techniques admis dans un jeton de passager par le contrat de `verifyOtp` et l'ADR 0086. */
const ROLES_TECHNIQUES = ['default-roles-fidju', 'offline_access'];

function exiger(condition: boolean, message: string): void {
  expect(condition, message).toBe(true);
}

/** Description d'une réponse pour un message d'échec : statut, code métier, corps masqué. Jamais un secret. */
function detail(reponse: Reponse<unknown>): string {
  return JSON.stringify({ statut: reponse.statut, code: reponse.code, corps: masquerCorps(reponse.corps) });
}

/** Vrai si un corps de réponse porte des jetons (un refus n'en porte jamais). */
function porteDesJetons(corps: unknown): boolean {
  return typeof corps === 'object' && corps !== null && ('accessToken' in corps || 'refreshToken' in corps);
}

function roles(revendications: Record<string, unknown>): string[] {
  return (revendications['realm_access'] as { roles?: string[] } | undefined)?.roles ?? [];
}

test.describe.configure({ mode: 'serial' });

test.describe("L1-ACC-01 — connexion du passager : vrai cœur, vrai Keycloak, extension du ticket (#671)", () => {
  const config = lireConfig();
  const client = new ClientConnexionPassager(config);
  const secrets: Secrets = { codes: [], jetons: [], numeros: [] };
  let sms: FauxLAfricaMobile;
  let fichierSecrets: FichierDesSecrets;
  let admin: AdminKeycloak;
  let numeroA = '';
  let numeroB = '';
  let numeroC = '';
  let numeroD = '';
  let dejaJoint = 0;
  const profilKeycloak: { obligatoiresAvant: string[]; obligatoiresApres: string[] } = { obligatoiresAvant: [], obligatoiresApres: [] };

  // État transmis d'un test au suivant (la suite est en série).
  let premiere: Jetons | undefined;
  let comptesAvant = 0;

  /**
   * Retient un secret pour les recherches du scénario ET l'écrit, tout de suite, dans le fichier des secrets que le
   * contrôle de fuite du workflow lit (`outils/secrets-scenario.ts`) : ainsi un code ou un jeton est cherché même si
   * le dernier test est sauté. Rien n'est affiché.
   */
  function noter(categorie: CategorieSecret, ...valeurs: string[]): void {
    for (const valeur of valeurs) {
      secrets[categorie === 'code' ? 'codes' : 'jetons'].push(valeur);
      fichierSecrets.noter(categorie, valeur);
    }
  }

  /** Profil utilisateur du royaume avant que le scénario le remplace ; rendu en `afterAll`. */
  let profilInitial: Awaited<ReturnType<AdminKeycloak['lireProfilUtilisateur']>> | undefined;

  test.beforeAll(async () => {
    // Garde-fou AVANT tout le reste (bouchon SMS, connexion administrateur, écriture du profil Keycloak) : ce scénario
    // écrit dans Keycloak et crée des comptes ; il ne se joue que sur la pile de développement locale (cœur sur un hôte
    // de développement, Keycloak sans chemin, royaume `fidju`, émetteur OIDC attendu). Un `FIDJU_E2E_API_URL` ou
    // `FIDJU_E2E_KEYCLOAK_URL` qui vise la recette est refusé ici, sans aucune requête d'écriture.
    await exigerPileDeDeveloppement(config);
    // Aussitôt après le garde-fou : ouvrir le fichier des secrets (marque de début). Le contrôle de fuite sait ainsi que
    // le scénario a commencé et que le fichier doit exister ; un code SMS est noté dès qu'il arrive au bouchon. Une pile
    // refusée par le garde-fou n'a manipulé aucun secret : pas de marque, rien à chercher.
    fichierSecrets = FichierDesSecrets.ouvrir();
    const tires = numerosDeConnexion(4);
    numeroA = tires[0] as string;
    numeroB = tires[1] as string;
    numeroC = tires[2] as string;
    numeroD = tires[3] as string;
    secrets.numeros.push(...tires);
    sms = await FauxLAfricaMobile.demarrer(config.smsBouchonPort, (code) => noter('code', code));
    admin = await AdminKeycloak.ouvrir(config);

    // Préalable : le profil utilisateur de la recette (prénom, nom et adresse facultatifs). Le cœur crée un passager sans
    // aucun des trois (`backend/README.md`) ; avec le profil par défaut de Keycloak que le royaume de développement
    // garde, la connexion est refusée : « Account is not fully set up » (`LOGIN_ERROR resolve_required_actions`), donc
    // `502 IDENTITY_PROVIDER_ERROR`. Voir le rapport du scénario et `README.md`, section 6.16, écart n° 1.
    const profilAvant = await admin.lireProfilUtilisateur();
    profilInitial = profilAvant;
    profilKeycloak.obligatoiresAvant = attributsObligatoires(profilAvant);
    const script = readFileSync(resolve(__dirname, '..', '..', '..', 'infra', 'recette', 'keycloak', 'demarrer.sh'), 'utf8');
    await admin.remplacerProfilUtilisateur(profilDeLaRecette(script));
    profilKeycloak.obligatoiresApres = attributsObligatoires(await admin.lireProfilUtilisateur());
  });

  test.afterAll(async () => {
    // Le profil du royaume est rendu tel qu'il était avant le scénario (royaume de développement jetable).
    if (admin !== undefined && profilInitial !== undefined) {
      try {
        await admin.remplacerProfilUtilisateur(profilInitial);
      } catch {
        console.warn('Profil utilisateur du royaume non restauré (le royaume de développement est jetable).');
      }
    }
    await sms?.arreter();
  });

  test.afterEach(async ({}, testInfo) => {
    await joindreJournal(testInfo);
  });

  /** Joint les échanges du test, masqués, après avoir contrôlé qu'ils ne portent aucun secret (critère 5). */
  async function joindreJournal(testInfo: TestInfo): Promise<void> {
    const echanges = client.journal.slice(dejaJoint);
    dejaJoint = client.journal.length;
    const corps = JSON.stringify(echanges, null, 2);
    const fuites = chercherFuites(corps, secrets);
    if (fuites.length > 0) {
      throw new Error(`Preuve JRN-API non jointe : elle contiendrait des secrets (${JSON.stringify(fuites)}).`);
    }
    await testInfo.attach('JRN-API (connexion du passager, masqué)', { body: corps, contentType: 'application/json' });
  }

  /** Demande un code, lit le SMS au bouchon et vérifie le code : le parcours d'une connexion. */
  async function seConnecter(numero: string): Promise<{ demande: Reponse<DemandeCode>; code: string; verification: Reponse<Jetons> }> {
    const dejaRecus = sms.codesRecus(numero).length;
    const demande = await client.demanderCode(numero);
    expect(demande.statut, `requestOtp : ${detail(demande)}`).toBe(202);
    const code = await sms.attendreCode(numero, dejaRecus);
    noter('code', code);
    const verification = await client.verifierCode(demande.corps.otpRequestId, numero, code);
    if (verification.statut === 200) {
      noter('jeton', verification.corps.accessToken, verification.corps.refreshToken);
      if (verification.corps.idToken) {
        noter('jeton', verification.corps.idToken);
      }
    }
    return { demande, code, verification };
  }

  test('critère 1 — première connexion : code par SMS, jetons du client fidju-passenger-app, lecture authentifiée, rôle PASSENGER seul', async () => {
    await test.info().attach('PROFIL-KEYCLOAK (préalable)', {
      body: JSON.stringify(
        {
          attributsObligatoiresAvant: profilKeycloak.obligatoiresAvant,
          attributsObligatoiresApres: profilKeycloak.obligatoiresApres,
          note: 'Profil de la recette appliqué au royaume de développement : voir README, section 6.16, écart n° 1.',
        },
        null,
        2,
      ),
      contentType: 'application/json',
    });
    comptesAvant = await admin.compterUtilisateursDuRole('PASSENGER');

    // Étape 1 : requestOtp, contrat de la réponse.
    const dejaRecus = sms.codesRecus(numeroA).length;
    const demande = await client.demanderCode(numeroA);
    expect(demande.statut, `requestOtp : ${detail(demande)}`).toBe(202);
    exiger(UUID.test(demande.corps.otpRequestId), 'otpRequestId doit être un UUID');
    exiger(Date.parse(demande.corps.expiresAt) > Date.now(), 'expiresAt doit être dans le futur');
    exiger(Number.isFinite(Date.parse(demande.corps.resendAvailableAt)), 'resendAvailableAt doit être une date');
    exiger(!/code|phone|\+221/i.test(JSON.stringify(demande.corps)), 'requestOtp ne doit rendre ni code ni numéro');

    // Étape 2 : le SMS part après la réponse (ADR 0076) ; le bouchon lit le code (6 chiffres, ADR 0031).
    const code = await sms.attendreCode(numeroA, dejaRecus);
    noter('code', code);
    exiger(/^[0-9]{6}$/.test(code), 'le code du SMS doit compter 6 chiffres (ADR 0031)');

    // Étape 3 : verifyOtp, le cœur signe le ticket, Keycloak l'accepte et rend les jetons.
    const verification = await client.verifierCode(demande.corps.otpRequestId, numeroA, code);
    expect(verification.statut, `verifyOtp : ${detail(verification)}`).toBe(200);
    const jetons = verification.corps;
    noter('jeton', jetons.accessToken, jetons.refreshToken);
    if (jetons.idToken) {
      noter('jeton', jetons.idToken);
    }
    premiere = jetons;
    expect(jetons.tokenType).toBe('Bearer');
    exiger(UUID.test(jetons.userId), 'userId doit être un UUID');
    expect(jetons.newAccount, 'première connexion du numéro : newAccount').toBe(true);
    exiger(Number.isInteger(jetons.expiresIn) && jetons.expiresIn > 0, 'expiresIn doit être un entier positif');
    // ADR 0086 : 30 jours d'inactivité (90 au plus) ; refreshExpiresIn toujours renseigné, jamais nul.
    exiger(
      Number.isInteger(jetons.refreshExpiresIn) && jetons.refreshExpiresIn > 0 && jetons.refreshExpiresIn <= 30 * JOURS,
      `refreshExpiresIn hors de 1 s à 30 jours (valeur reçue : ${jetons.refreshExpiresIn})`,
    );
    exiger(jetons.refreshExpiresIn >= 29 * JOURS, `refreshExpiresIn devrait être proche de 30 jours (reçu : ${jetons.refreshExpiresIn})`);

    // Jeton d'accès : émis par Keycloak pour le client de l'app passager, au nom du compte, rôle PASSENGER seulement.
    const acces = revendicationsDuJeton(jetons.accessToken);
    expect(acces['iss'], 'émetteur du jeton').toBe(`${config.keycloakUrl}/realms/${config.realm}`);
    expect(acces['azp'], 'client émetteur du jeton').toBe(CLIENT_PASSAGER);
    expect(acces['sub'], 'sub du jeton = userId de la réponse').toBe(jetons.userId);
    const rolesJeton = roles(acces);
    exiger(rolesJeton.includes('PASSENGER'), 'le rôle PASSENGER manque au jeton');
    const autres = rolesJeton.filter((role) => role !== 'PASSENGER' && !ROLES_TECHNIQUES.includes(role));
    exiger(autres.length === 0, `rôles inattendus dans le jeton : ${autres.join(', ')}`);
    const clientsAvecRoles = Object.keys((acces['resource_access'] as Record<string, unknown> | undefined) ?? {});
    exiger(clientsAvecRoles.length === 0, `rôles de client inattendus dans le jeton : ${clientsAvecRoles.join(', ')}`);
    const audience = acces['aud'];
    exiger(
      (Array.isArray(audience) ? audience : [audience]).includes('fidju-backend'),
      "l'audience fidju-backend manque au jeton",
    );
    // Session hors ligne (ADR 0086) : le jeton de renouvellement est un jeton « Offline ».
    expect(revendicationsDuJeton(jetons.refreshToken)['typ'], 'type du jeton de renouvellement').toBe('Offline');

    // Lecture authentifiée du cœur avec ce jeton : listRides (« Mes courses »). getMyProfile refuse encore le passager
    // (403) : voir le test « getMyProfile » plus bas (écart n° 2 de README, section 6.16).
    const courses = await client.lire<PageDeCourses>('/api/v1/rides', jetons.accessToken);
    expect(courses.statut, `listRides : ${detail(courses)}`).toBe(200);
    exiger(Array.isArray(courses.corps.items) && courses.corps.items.length === 0, 'un passager neuf n\'a aucune course');

    // Le jeton sert à la route du passager et à elle seule : une route du back-office le refuse.
    const refus = await client.lire('/api/v1/admin/users', jetons.accessToken);
    expect(refus.statut, `listUsers avec un jeton de passager : ${detail(refus)}`).toBe(403);
    // Sans jeton : refusé.
    const sansJeton = await client.lire('/api/v1/rides');
    expect(sansJeton.statut, `listRides sans jeton : ${detail(sansJeton)}`).toBe(401);

    // Un compte de plus côté Keycloak.
    expect(await admin.compterUtilisateursDuRole('PASSENGER'), 'comptes PASSENGER après la première connexion').toBe(comptesAvant + 1);
  });

  test('critère 2 — renouvellement du jeton par Keycloak (session hors ligne) : nouveau jeton accepté par le cœur', async () => {
    exiger(premiere !== undefined, 'dépend du critère 1');
    const depart = premiere as Jetons;
    const renouvellement = await client.renouveler(depart.refreshToken);
    expect(renouvellement.statut, `renouvellement : ${detail(renouvellement)}`).toBe(200);
    const nouveau = renouvellement.corps;
    noter('jeton', nouveau.access_token, nouveau.refresh_token);
    exiger(nouveau.access_token !== depart.accessToken, "le jeton d'accès doit être nouveau");
    exiger(nouveau.refresh_token !== depart.refreshToken, 'le jeton de renouvellement tourne : chaque jeton ne sert qu\'une fois');
    exiger(nouveau.refresh_expires_in > 0 && nouveau.refresh_expires_in <= 30 * JOURS, 'refresh_expires_in hors de 1 s à 30 jours');
    const revendications = revendicationsDuJeton(nouveau.access_token);
    expect(revendications['sub'], 'même compte après le renouvellement').toBe(depart.userId);
    expect(revendications['azp']).toBe(CLIENT_PASSAGER);
    exiger(
      roles(revendications).filter((role) => role !== 'PASSENGER' && !ROLES_TECHNIQUES.includes(role)).length === 0,
      'le jeton renouvelé ne porte que PASSENGER (et des rôles techniques)',
    );

    // Le cœur accepte le nouveau jeton.
    const courses = await client.lire<PageDeCourses>('/api/v1/rides', nouveau.access_token);
    expect(courses.statut, `listRides avec le jeton renouvelé : ${detail(courses)}`).toBe(200);
    const refus = await client.lire('/api/v1/admin/users', nouveau.access_token);
    expect(refus.statut, `listUsers avec le jeton renouvelé : ${detail(refus)}`).toBe(403);

    // L'ancien jeton de renouvellement ne sert plus (rotation, contrat de `account`, point 4).
    const rejeu = await client.renouveler(depart.refreshToken);
    expect(rejeu.statut, `rejeu de l'ancien jeton de renouvellement : ${detail(rejeu)}`).toBe(400);
    expect(rejeu.code).toBe('invalid_grant');
  });

  test('critère 3 — seconde connexion du même numéro : même utilisateur, pas de second compte', async () => {
    exiger(premiere !== undefined, 'dépend du critère 1');
    const depart = premiere as Jetons;
    const comptes = await admin.compterUtilisateursDuRole('PASSENGER');

    const { verification } = await seConnecter(numeroA);
    expect(verification.statut, `seconde connexion : ${detail(verification)}`).toBe(200);
    expect(verification.corps.newAccount, 'seconde connexion : newAccount').toBe(false);
    expect(verification.corps.userId, 'même utilisateur').toBe(depart.userId);
    expect(revendicationsDuJeton(verification.corps.accessToken)['sub']).toBe(depart.userId);

    const courses = await client.lire<PageDeCourses>('/api/v1/rides', verification.corps.accessToken);
    expect(courses.statut, `listRides après la seconde connexion : ${detail(courses)}`).toBe(200);
    const acces = revendicationsDuJeton(verification.corps.accessToken);
    exiger(
      roles(acces).filter((role) => role !== 'PASSENGER' && !ROLES_TECHNIQUES.includes(role)).length === 0,
      'le jeton de la seconde connexion ne porte que PASSENGER (et des rôles techniques)',
    );

    expect(await admin.compterUtilisateursDuRole('PASSENGER'), 'aucun compte PASSENGER de plus côté Keycloak').toBe(comptes);
  });

  test('getMyProfile (contrat) — ÉCART CONNU : la route est servie, mais refusée au passager, réponse attendue 403', async () => {
    // `GET /api/v1/me` est au contrat (`getMyProfile`, rôles dont PASSENGER). Le cœur la sert depuis la PR #881 pour les
    // rôles du personnel, mais refuse encore le passager (403) tant que la question 92 de docs/api/README.md (langue d'un
    // passager sans langue) et la note du passager ne sont pas tranchées (choix ME1 de la PR #881). Le test attend
    // EXPLICITEMENT ce 403 : le jour où le passager est servi il devient rouge, et il faut le remplacer par les attentes
    // du contrat (200, id = userId, rôle PASSENGER seul, numéro du passager). README, section 6.16, écart n° 2.
    exiger(premiere !== undefined, 'dépend du critère 1');
    const depart = premiere as Jetons;
    const profil = await client.lire<Profil>('/api/v1/me', depart.accessToken);
    expect(profil.statut, 'GET /api/v1/me : 403 attendu tant que le passager n\'est pas servi (écart n° 2, choix ME1 de #881) ; si le passager est servi, remplacer ce test par les attentes du contrat').toBe(403);
  });

  test('critère 4a — refus : code faux, code inconnu ou mal formé, code déjà consommé', async () => {
    const dejaRecus = sms.codesRecus(numeroB).length;
    const demande = await client.demanderCode(numeroB);
    expect(demande.statut, `requestOtp : ${detail(demande)}`).toBe(202);
    const code = await sms.attendreCode(numeroB, dejaRecus);
    noter('code', code);
    const faux = codeDifferent(code);
    noter('code', faux);
    const idDemande = demande.corps.otpRequestId;

    // Code faux : 422 OTP_INVALID, aucun jeton.
    const invalide = await client.verifierCode(idDemande, numeroB, faux);
    expect(invalide.statut, `code faux : ${detail(invalide)}`).toBe(422);
    expect(invalide.code).toBe('OTP_INVALID');
    exiger(!porteDesJetons(invalide.corps), 'un refus ne porte aucun jeton');

    // Code mal formé (hors du motif ^[0-9]{4,8}$) : 400 VALIDATION_ERROR, aucun essai compté.
    const malForme = await client.verifierCode(idDemande, numeroB, '12');
    expect(malForme.statut, `code mal formé : ${detail(malForme)}`).toBe(400);
    expect(malForme.code).toBe('VALIDATION_ERROR');

    // Demande inconnue, ou émise pour un autre numéro : 422 OTP_EXPIRED, sans comparer le code.
    const inconnue = await client.verifierCode('00000000-0000-4000-8000-000000000000', numeroB, code);
    expect(inconnue.statut, `demande inconnue : ${detail(inconnue)}`).toBe(422);
    expect(inconnue.code).toBe('OTP_EXPIRED');
    const autreNumero = await client.verifierCode(idDemande, numeroD, code);
    expect(autreNumero.statut, `demande d'un autre numéro : ${detail(autreNumero)}`).toBe(422);
    expect(autreNumero.code).toBe('OTP_EXPIRED');

    // Le bon code marche encore (un seul essai erroné compté, loin du blocage).
    const bon = await client.verifierCode(idDemande, numeroB, code);
    expect(bon.statut, `bon code après un essai erroné : ${detail(bon)}`).toBe(200);
    noter('jeton', bon.corps.accessToken, bon.corps.refreshToken);
    expect(bon.corps.newAccount).toBe(true);

    // Code déjà consommé : 422 OTP_EXPIRED, ni second compte ni nouveaux jetons.
    const comptes = await admin.compterUtilisateursDuRole('PASSENGER');
    const rejoue = await client.verifierCode(idDemande, numeroB, code);
    expect(rejoue.statut, `code déjà consommé : ${detail(rejoue)}`).toBe(422);
    expect(rejoue.code).toBe('OTP_EXPIRED');
    exiger(!porteDesJetons(rejoue.corps), 'un refus ne porte aucun jeton');
    expect(await admin.compterUtilisateursDuRole('PASSENGER')).toBe(comptes);
  });

  test('critère 4b — blocage au cinquième essai faux sur un autre numéro : 429 OTP_LOCKED', async () => {
    const dejaRecus = sms.codesRecus(numeroC).length;
    const demande = await client.demanderCode(numeroC);
    expect(demande.statut, `requestOtp : ${detail(demande)}`).toBe(202);
    const code = await sms.attendreCode(numeroC, dejaRecus);
    noter('code', code);
    const faux = codeDifferent(code);
    noter('code', faux);
    const idDemande = demande.corps.otpRequestId;

    for (let essai = 1; essai <= 4; essai++) {
      const reponse = await client.verifierCode(idDemande, numeroC, faux);
      expect(reponse.statut, `essai faux n° ${essai} : ${detail(reponse)}`).toBe(422);
      expect(reponse.code, `essai faux n° ${essai}`).toBe('OTP_INVALID');
    }
    const cinquieme = await client.verifierCode(idDemande, numeroC, faux);
    expect(cinquieme.statut, `cinquième essai faux : ${detail(cinquieme)}`).toBe(429);
    expect(cinquieme.code).toBe('OTP_LOCKED');
    exiger(
      cinquieme.retryAfterSecondes !== undefined && cinquieme.retryAfterSecondes > 0 && cinquieme.retryAfterSecondes <= 15 * 60,
      `Retry-After du blocage attendu entre 1 s et 15 minutes (reçu : ${String(cinquieme.retryAfterSecondes)})`,
    );

    // Même avec le bon code : toujours bloqué, aucun jeton.
    const bonCode = await client.verifierCode(idDemande, numeroC, code);
    expect(bonCode.statut, `bon code pendant le blocage : ${detail(bonCode)}`).toBe(429);
    expect(bonCode.code).toBe('OTP_LOCKED');
    exiger(!porteDesJetons(bonCode.corps), 'un refus ne porte aucun jeton');

    // Une nouvelle demande ne lève pas le blocage et n'envoie aucun SMS.
    const nouvelle = await client.demanderCode(numeroC);
    expect(nouvelle.statut, `requestOtp pendant le blocage : ${detail(nouvelle)}`).toBe(429);
    expect(nouvelle.code).toBe('OTP_LOCKED');
    exiger(nouvelle.retryAfterSecondes !== undefined && nouvelle.retryAfterSecondes > 0, 'Retry-After attendu');
    await new Promise((resolve) => setTimeout(resolve, 2500));
    expect(sms.codesRecus(numeroC).length, 'aucun SMS pour une demande refusée').toBe(dejaRecus + 1);

    // Le blocage suit le numéro : le numéro A, lui, se connecte toujours.
    const autre = await seConnecter(numeroA);
    expect(autre.verification.statut, `un autre numéro n'est pas bloqué : ${detail(autre.verification)}`).toBe(200);
  });

  test("limite par adresse IP de verifyOtp (ADR 0090) : la 61e vérification reçoit 429 RATE_LIMITED", async () => {
    // Tous les appels de ce fichier viennent de la même adresse : ils comptent tous, refus compris.
    let derniere: Reponse<Jetons> | undefined;
    for (let essai = 0; essai < 80; essai++) {
      derniere = await client.verifierCode('00000000-0000-4000-8000-000000000001', numeroD, '000000');
      if (derniere.statut === 429) {
        break;
      }
      expect(derniere.statut, `vérification d'une demande inconnue : ${detail(derniere)}`).toBe(422);
    }
    exiger(derniere !== undefined, 'aucune vérification faite');
    const refus = derniere as Reponse<Jetons>;
    expect(refus.statut, `limite par adresse IP : ${detail(refus)}`).toBe(429);
    expect(refus.code).toBe('RATE_LIMITED');
    exiger(
      refus.retryAfterSecondes !== undefined && refus.retryAfterSecondes > 0 && refus.retryAfterSecondes <= 15 * 60,
      `Retry-After attendu entre 1 s et 15 minutes (reçu : ${String(refus.retryAfterSecondes)})`,
    );
    // 60 vérifications admises dans la fenêtre, la suivante refusée : valeur de l'ADR 0090.
    expect(client.verifications - 1, 'vérifications admises avant le refus').toBe(60);
  });

  test('critère 5 — aucun jeton, code, ticket ni numéro complet dans les preuves ni dans le journal du cœur', async ({}, testInfo) => {
    // Preuves du test : le contrôle de chaque pièce jointe est fait avant sa jonction (voir `joindreJournal`).
    // Ici, le résumé des SMS reçus par le bouchon, masqué, et le journal du cœur.
    const resume = JSON.stringify(sms.resume(), null, 2);
    expect(chercherFuites(resume, secrets), 'le résumé des SMS ne porte aucun secret').toEqual([]);
    await testInfo.attach('SMS-RECUS (bouchon, masqué)', { body: resume, contentType: 'application/json' });
    exiger(sms.refus.identifiants + sms.refus.corps + sms.refus.methode === 0, `le bouchon a refusé des envois : ${JSON.stringify(sms.refus)}`);

    if (config.journalCoeur === undefined) {
      // En CI, ne pas relire le journal serait une preuve manquante, pas un cas toléré.
      exiger(!process.env['CI'], 'FIDJU_E2E_JOURNAL_COEUR est exigé en CI : le journal du cœur doit être relu (critère 5)');
      await testInfo.attach('JOURNAL-COEUR', {
        body: "FIDJU_E2E_JOURNAL_COEUR absent : le journal du cœur n'a pas été relu par ce scénario.",
        contentType: 'text/plain',
      });
      test.info().annotations.push({ type: 'non joué', description: 'journal du cœur (FIDJU_E2E_JOURNAL_COEUR absent)' });
      return;
    }
    const journal = readFileSync(config.journalCoeur, 'utf8');
    const lignes = journal.split('\n').length;
    const fuites = chercherFuites(journal, secrets);
    exiger(lignes > 100, `le journal du cœur semble vide ou tronqué (${lignes} lignes)`);
    // Sans secret : un nombre de lignes et de secrets cherchés, visibles dans le journal de la CI.
    console.log(
      `Journal du cœur relu : ${lignes} lignes ; recherché : ${secrets.codes.length} codes, ${secrets.jetons.length} jetons, ` +
        `${secrets.numeros.length} numéros ; trouvé : ${fuites.length === 0 ? 'rien' : JSON.stringify(fuites)}.`,
    );
    await testInfo.attach('JOURNAL-COEUR', {
      body: JSON.stringify({ lignesLues: lignes, fuites, numerosVusMasques: secrets.numeros.map(masquerNumero) }, null, 2),
      contentType: 'application/json',
    });
    expect(fuites, `le journal du cœur (${lignes} lignes) porte des secrets : catégories et nombres seulement`).toEqual([]);
  });
});
