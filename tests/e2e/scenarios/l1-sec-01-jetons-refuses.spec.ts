import { type TestInfo } from '@playwright/test';
import { ClientApi, type ReponseApi } from '../outils/api';
import { pause } from '../outils/attente';
import {
  CHAUFFEUR_DE_TEST,
  SECOND_CHAUFFEUR_DE_TEST,
  identifiantClientTablette,
  jetonChauffeur,
  preparerChauffeurUneFois,
  revendicationsDuJeton,
  type IdentiteChauffeur,
} from '../outils/chauffeur';
import { lireConfig } from '../outils/config';
import { expect, test } from '../outils/fixtures';
import { jetonDe, jetonParMotDePasse, viderCacheJetons } from '../outils/jetons';
import { AdminKeycloak, exigerPileDeDeveloppement, motDePasseAdminKeycloak } from '../outils/keycloak-admin';
import { avecNettoyage, ecartsDuRefus, imeiJetable, jetonAltere, jetonSansSignature, jetonSigneParUneAutreCle } from '../outils/refus';

/**
 * L1-SEC-01, partie 3 : jetons refusés par le cœur avec le vrai Keycloak de développement (contrat, « Sécurité et
 * rôles » : `401 UNAUTHENTICATED`, `403 ACCOUNT_DISABLED`, `403 TABLET_REVOKED`). Catalogue `tests/e2e/README.md`,
 * section 6.31.
 *
 * Aucun jeton n'est joint ni affiché : le journal du client ne garde pas l'en-tête `Authorization`, et les assertions
 * portent sur le statut, le code et les propriétés du corps.
 */

const config = lireConfig();

/** Tolérance d'horloge du cœur sur `exp` (validateur de Spring Security, valeur par défaut). */
const TOLERANCE_HORLOGE_MS = 60_000;
const DUREE_COURTE_SECONDES = 1;

const avecJeton = (compte: string, jeton: string): ClientApi => new ClientApi(compte, config, async () => jeton);

function exigerRefus(reponse: ReponseApi<unknown>, statut: number, code: string, cas: string, aTaire: string[] = []): void {
  expect([reponse.statut, reponse.code], cas).toEqual([statut, code]);
  expect(ecartsDuRefus(reponse.corps, aTaire), `${cas} : corps du refus`).toEqual([]);
}

async function joindre(testInfo: TestInfo, clients: Record<string, ClientApi>): Promise<void> {
  for (const [nom, client] of Object.entries(clients)) {
    await testInfo.attach(`JRN-API (${nom})`, {
      body: JSON.stringify(client.journal, null, 2),
      contentType: 'application/json',
    });
  }
}

/** Tablette fictive neuve, non associée, et son client Keycloak de développement. */
async function creerTabletteJetable(gestionnaire: ClientApi): Promise<{ tabletId: string; clientId: string; admin: AdminKeycloak }> {
  await exigerPileDeDeveloppement(config);
  const creation = await gestionnaire.creerTablette({
    imei: imeiJetable(),
    model: 'Téléphone jetable e2e',
    simNumber: 'SIM-E2E-JET',
  });
  expect(creation.statut, `createTablet : ${JSON.stringify(creation.corps)}`).toBe(201);
  const clientId = identifiantClientTablette(creation.corps.id);
  const admin = await AdminKeycloak.ouvrir(config);
  try {
    await admin.garantirClientTablette(clientId);
  } catch (echec) {
    // Le client a pu être créé avant l'échec (remise en état, mappeur, rôles) : il ne doit pas rester.
    await admin.supprimerClient(clientId).catch((erreur: unknown) => console.warn(`Client jetable non supprimé : ${String(erreur)}`));
    throw echec;
  }
  return { tabletId: creation.corps.id, clientId, admin };
}

async function secondChauffeur(): Promise<IdentiteChauffeur> {
  return (await preparerChauffeurUneFois(config, SECOND_CHAUFFEUR_DE_TEST)).identite;
}

test.describe('L1-SEC-01 — jetons refusés', () => {
  test('jeton d\'un autre émetteur, forgé, altéré ou sans signature : 401 UNAUTHENTICATED, sans donnée', async ({}, testInfo) => {
    await exigerPileDeDeveloppement(config);
    const legitime = await jetonDe('admin-test', config);
    const clients: Record<string, ClientApi> = {};
    const lire = (cas: string, jeton: string) => {
      const client = (clients[cas] = avecJeton(cas, jeton));
      return client.get('/api/v1/admin/users');
    };
    expect((await lire('témoin', legitime)).statut, 'témoin : jeton légitime accepté').toBe(200);

    // Vrai jeton, signé par le vrai Keycloak, mais d'un autre royaume (`master`) : autre émetteur, autre clé.
    const autreRoyaume = await fetch(`${config.keycloakUrl}/realms/master/protocol/openid-connect/token`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams({
        grant_type: 'password',
        client_id: 'admin-cli',
        username: config.kcAdminUser,
        password: motDePasseAdminKeycloak(config),
      }),
    });
    expect(autreRoyaume.status, 'jeton du royaume master obtenu').toBe(200);
    const { access_token: jetonMaster } = (await autreRoyaume.json()) as { access_token: string };

    const revendications = revendicationsDuJeton(legitime);
    const cas: Array<[string, string]> = [
      ['émis par un autre royaume', jetonMaster],
      ['autre émetteur, autre clé', jetonSigneParUneAutreCle(legitime, { iss: 'https://emetteur.invalid/realms/fidju' })],
      ['émetteur annoncé juste, autre clé', jetonSigneParUneAutreCle(legitime)],
      ['revendications modifiées', jetonAltere(legitime, { exp: Number(revendications['exp']) + 3600 })],
      ['sans signature', jetonSansSignature(legitime)],
    ];
    for (const [nom, jeton] of cas) {
      exigerRefus(await lire(nom, jeton), 401, 'UNAUTHENTICATED', nom);
    }
    await joindre(testInfo, clients);
  });

  test('jeton expiré : accepté à son émission, 401 UNAUTHENTICATED après son échéance et la tolérance d\'horloge', async ({
    scene,
  }, testInfo) => {
    test.setTimeout(150_000);
    const gestionnaire = scene.client('gestionnaire-test');
    const identite = await secondChauffeur();
    const { clientId, admin } = await creerTabletteJetable(gestionnaire);
    await avecNettoyage(
      async () => {
        await admin.raccourcirJetonDAcces(clientId, DUREE_COURTE_SECONDES);
        const jeton = await jetonParMotDePasse(identite.username, clientId, config);
        const client = avecJeton('jeton court', jeton);
        const { exp, iat } = revendicationsDuJeton(jeton) as { exp: number; iat: number };
        expect(exp - iat, 'durée du jeton raccourcie').toBeLessThanOrEqual(DUREE_COURTE_SECONDES + 1);
        const avant = await client.get('/api/v1/rides');
        expect(avant.statut, `témoin : jeton accepté avant l'échéance ${JSON.stringify(avant.code)}`).toBe(200);

        await pause(Math.max(0, exp * 1000 + TOLERANCE_HORLOGE_MS - Date.now()) + 3_000);

        exigerRefus(await client.get('/api/v1/rides'), 401, 'UNAUTHENTICATED', 'jeton expiré', [identite.driverId]);
        await joindre(testInfo, { 'jeton court': client });
      },
      () => admin.supprimerClient(clientId),
    );
  });

  test('téléphone révoqué : le jeton déjà émis et un jeton neuf reçoivent 403 TABLET_REVOKED [revokeTablet]', async ({
    scene,
  }, testInfo) => {
    const gestionnaire = scene.client('gestionnaire-test');
    const identite = await secondChauffeur();
    const { tabletId, clientId, admin } = await creerTabletteJetable(gestionnaire);
    await avecNettoyage(
      async () => {
        const ancien = avecJeton('avant la révocation', await jetonParMotDePasse(identite.username, clientId, config));
        expect((await ancien.get('/api/v1/rides')).statut, 'témoin : jeton accepté avant la révocation').toBe(200);

        const revocation = await gestionnaire.post(`/api/v1/tablets/${tabletId}/revoke`, undefined);
        expect(revocation.statut, `revokeTablet : ${JSON.stringify(revocation.corps)}`).toBe(200);

        exigerRefus(await ancien.get('/api/v1/rides'), 403, 'TABLET_REVOKED', 'jeton émis avant', [identite.driverId]);
        exigerRefus(await ancien.ouvrirService(0), 403, 'TABLET_REVOKED', 'écriture refusée', [identite.driverId]);
        viderCacheJetons();
        const neuf = avecJeton('après la révocation', await jetonParMotDePasse(identite.username, clientId, config));
        exigerRefus(await neuf.get('/api/v1/rides'), 403, 'TABLET_REVOKED', 'jeton neuf', [identite.driverId]);
        await joindre(testInfo, { 'avant la révocation': ancien, 'après la révocation': neuf });
      },
      () => admin.supprimerClient(clientId),
    );
  });

  test('compte désactivé : son jeton encore valable reçoit 403 ACCOUNT_DISABLED, sans donnée [deactivateUser]', async ({
    scene,
  }, testInfo) => {
    const administrateur = scene.client('admin-test');
    const identite = await secondChauffeur();
    const aTaire = [identite.driverId, identite.matricule, SECOND_CHAUFFEUR_DE_TEST.nom, SECOND_CHAUFFEUR_DE_TEST.telephone];
    expect(identite.matricule).not.toBe(CHAUFFEUR_DE_TEST.matricule);
    const chauffeur = avecJeton('chauffeur désactivé', await jetonChauffeur(identite, config));
    const service = await chauffeur.lireServiceCourant();
    if (service.statut === 200 && service.corps) {
      await chauffeur.fermerService(service.corps.id, service.corps.startOdometerKm);
    }
    expect((await chauffeur.get('/api/v1/rides')).statut, 'témoin : jeton accepté avant la désactivation').toBe(200);

    try {
      const desactivation = await administrateur.post(`/api/v1/admin/users/${identite.driverId}/deactivate`, undefined);
      expect(desactivation.statut, `deactivateUser : ${JSON.stringify(desactivation.corps)}`).toBe(200);

      exigerRefus(await chauffeur.get('/api/v1/rides'), 403, 'ACCOUNT_DISABLED', 'lecture', aTaire);
      exigerRefus(await chauffeur.ouvrirService(0), 403, 'ACCOUNT_DISABLED', 'écriture', aTaire);
    } finally {
      const reactivation = await administrateur.activerCompte(identite.driverId);
      viderCacheJetons();
      await joindre(testInfo, { 'chauffeur désactivé': chauffeur });
      expect(reactivation.statut, 'activateUser (remise en état)').toBe(200);
    }
  });
});
