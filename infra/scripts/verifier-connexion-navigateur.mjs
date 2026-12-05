#!/usr/bin/env node
// Connexion du chauffeur dans un vrai navigateur (Chrome, protocole CDP), pour la page de Keycloak
// au thème FIDJU (issue #294, ADR 0055, avis de conformité sur la PR #402, point B2).
// Sans aucune dépendance : Node 22 (WebSocket intégré) et Chrome ou Chromium installés.
//
// Usage (matricule et mot de passe d'un compte d'essai sur l'entrée standard, en JSON, jamais en argument) :
//   printf '%s' '{"matricule":"…","motDePasse":"…"[,"matriculeInitial":"…","motDePasseInitial":"…","nouveauMotDePasse":"…"]}' | node infra/scripts/verifier-connexion-navigateur.mjs \
//     --royaume https://localhost/auth/realms/fidju --client fidju-tablette-ci-1 \
//     --retour sn.fidju.chauffeur:/retour [--captures dossier] [--ignorer-certificat] [--chrome chemin]
//     [--sans-form-action-prive]
//
// Ce que le script contrôle, dans l'ordre :
//   1. la page de connexion se charge sans aucune violation de la politique CSP, et chaque requête du
//      navigateur (page, feuille de style, script, police, images) va à l'origine de Keycloak ;
//   2. la police Outfit est bien chargée (servie par Keycloak) ;
//   3. le bouton « Afficher » : mot de passe masqué au chargement, affiché au toucher, masqué seul en
//      moins de 5 secondes, à la sortie du champ et à l'envoi ;
//   4. un échec de connexion : même texte et même page pour un matricule inconnu et pour un matricule
//      existant ; au bout de 5 échecs, l'état « Trop d'essais » (champs et boutons désactivés) ;
//   5. (sur demande) le mot de passe initial : un second compte, créé avec un mot de passe temporaire
//      (action requise UPDATE_PASSWORD), voit la page « Choisissez votre mot de passe » ; deux mots
//      de passe différents sont refusés ; le nouveau est accepté et Keycloak redirige vers l'adresse de retour ;
//   6. une connexion réussie, avec la politique CSP du royaume : le formulaire est envoyé, Keycloak
//      répond par une redirection vers l'adresse de retour du schéma privé, et le navigateur ne la
//      bloque pas (form-action) : c'est le point que la liste blanche de l'app ne peut pas filtrer,
//      Android n'appelant pas shouldOverrideUrlLoading pour l'envoi d'un formulaire.
// Option --sans-form-action-prive : contrôle négatif. Le script retire le schéma privé de form-action
// avant l'étape 5 (en réécrivant l'en-tête de la réponse) et vérifie que le navigateur bloque alors
// la redirection : preuve que l'étape 5 mesure bien quelque chose.
// Option --captures : captures d'écran à 360 × 800, densité 2 (téléphone en portrait, ADR 0056).
import { spawn } from 'node:child_process';
import { mkdtempSync, rmSync, writeFileSync, mkdirSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as attendre } from 'node:timers/promises';

const options = { captures: null, chrome: null, ignorerCertificat: false, sansFormActionPrive: false };
const requis = {};
for (let i = 2; i < process.argv.length; i += 1) {
  const a = process.argv[i];
  if (a === '--ignorer-certificat') options.ignorerCertificat = true;
  else if (a === '--sans-form-action-prive') options.sansFormActionPrive = true;
  else if (a === '--captures') options.captures = process.argv[++i];
  else if (a === '--chrome') options.chrome = process.argv[++i];
  else if (a === '--royaume' || a === '--client' || a === '--retour') requis[a.slice(2)] = process.argv[++i];
  else { console.error(`option inconnue : ${a}`); process.exit(2); }
}
if (!requis.royaume || !requis.client || !requis.retour) {
  console.error('usage : --royaume <url du royaume> --client <client> --retour <adresse de retour> [--captures dossier] [--ignorer-certificat] [--sans-form-action-prive]');
  process.exit(2);
}
const royaume = new URL(requis.royaume);
const origine = royaume.origin;
// Chemin du royaume (…/realms/fidju) ; les ressources du thème sont sous <préfixe>/resources/.
const prefixe = royaume.pathname.replace(/\/realms\/[^/]+\/?$/, '');

let entree = '';
for await (const morceau of process.stdin) entree += morceau;
const { matricule, motDePasse, matriculeInitial, motDePasseInitial, nouveauMotDePasse } = JSON.parse(entree);
if (!matricule || !motDePasse) { console.error('identifiants attendus sur l\'entrée standard'); process.exit(2); }

let echecs = 0;
const ok = (t) => console.log(`  [ok]     ${t}`);
const ko = (t) => { console.log(`  [ÉCHEC]  ${t}`); echecs += 1; };
const verifier = (condition, bon, mauvais) => (condition ? ok(bon) : ko(mauvais ?? bon));

// ---------------------------------------------------------------------------------------------
// Chrome
const chemins = [options.chrome, process.env.CHROME_BIN, 'google-chrome', 'google-chrome-stable', 'chromium', 'chromium-browser'].filter(Boolean);
const profil = mkdtempSync(join(tmpdir(), 'fidju-chrome-'));
const port = 9300 + Math.floor(Math.random() * 500);
let chrome = null;
for (const chemin of chemins) {
  const lancement = spawn(chemin, [
    '--headless=new', '--no-sandbox', '--disable-gpu', '--disable-extensions', '--no-first-run',
    '--disable-background-networking', '--disable-component-update', `--user-data-dir=${profil}`,
    `--remote-debugging-port=${port}`, '--remote-allow-origins=*',
    ...(options.ignorerCertificat ? ['--ignore-certificate-errors'] : []),
    'about:blank',
  ], { stdio: 'ignore' });
  const erreurLancement = await new Promise((resolve) => {
    lancement.once('error', (e) => resolve(e));
    setTimeout(() => resolve(null), 800);
  });
  if (!erreurLancement) { chrome = lancement; break; }
}
if (!chrome) { console.error('Chrome ou Chromium introuvable (option --chrome)'); process.exit(2); }
const nettoyer = () => { try { chrome.kill('SIGKILL'); } catch { /* déjà arrêté */ } try { rmSync(profil, { recursive: true, force: true }); } catch { /* sans effet */ } };
process.on('exit', nettoyer);

let cible = null;
for (let i = 0; i < 60 && !cible; i += 1) {
  try {
    const liste = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json();
    cible = liste.find((c) => c.type === 'page');
  } catch { /* Chrome démarre */ }
  if (!cible) await attendre(250);
}
if (!cible) { console.error('Chrome ne répond pas'); process.exit(2); }

// ---------------------------------------------------------------------------------------------
// CDP
const ws = new WebSocket(cible.webSocketDebuggerUrl);
await new Promise((resolve, reject) => { ws.addEventListener('open', resolve); ws.addEventListener('error', reject); });
let compteur = 0;
const attentes = new Map();
const ecouteurs = new Map();
ws.addEventListener('message', (m) => {
  const msg = JSON.parse(m.data);
  if (msg.id && attentes.has(msg.id)) {
    const { resolve, reject } = attentes.get(msg.id);
    attentes.delete(msg.id);
    if (msg.error) reject(new Error(`${msg.error.message}`)); else resolve(msg.result);
  } else if (msg.method) {
    for (const f of ecouteurs.get(msg.method) ?? []) f(msg.params);
  }
});
const cdp = (methode, params = {}) => new Promise((resolve, reject) => {
  compteur += 1;
  attentes.set(compteur, { resolve, reject });
  ws.send(JSON.stringify({ id: compteur, method: methode, params }));
});
const sur = (evenement, f) => { ecouteurs.set(evenement, [...(ecouteurs.get(evenement) ?? []), f]); };

const requetes = []; // { url, type }
const redirections = []; // { de, vers, statut }
const violations = []; // textes de console de type violation CSP
const documents = []; // { url, statut, entetes } des pages principales
let refuses = []; // requêtes bloquées par le navigateur (CSP)
sur('Network.requestWillBeSent', (p) => {
  requetes.push({ url: p.request.url, type: p.type });
  if (p.redirectResponse) redirections.push({ de: p.redirectResponse.url, vers: p.request.url, statut: p.redirectResponse.status, location: p.redirectResponse.headers?.location ?? p.redirectResponse.headers?.Location });
});
sur('Network.responseReceived', (p) => {
  if (p.type === 'Document') documents.push({ url: p.response.url, statut: p.response.status, entetes: p.response.headers });
});
sur('Network.loadingFailed', (p) => { refuses.push({ raison: p.blockedReason ?? p.errorText, requete: p.requestId }); });
sur('Log.entryAdded', (p) => {
  if (/Content Security Policy|Refused to/i.test(p.entry.text)) violations.push(p.entry.text);
});
sur('Runtime.consoleAPICalled', (p) => {
  const texte = p.args.map((a) => a.value ?? a.description ?? '').join(' ');
  if (/Content Security Policy|Refused to/i.test(texte)) violations.push(texte);
});

await cdp('Page.enable');
await cdp('Network.enable');
await cdp('Log.enable');
await cdp('Runtime.enable');
await cdp('Network.setCacheDisabled', { cacheDisabled: true });
// Téléphone en portrait : 360 × 800, densité 2 (ADR 0056).
await cdp('Emulation.setDeviceMetricsOverride', { width: 360, height: 800, deviceScaleFactor: 2, mobile: true });

const evaluer = async (expression) => {
  const r = await cdp('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true });
  if (r.exceptionDetails) throw new Error(r.exceptionDetails.text + ' ' + (r.exceptionDetails.exception?.description ?? ''));
  return r.result.value;
};
const attendreChargement = async (delai = 15000) => {
  const fin = Date.now() + delai;
  let charge = false;
  const marque = () => { charge = true; };
  sur('Page.loadEventFired', marque);
  while (!charge && Date.now() < fin) await attendre(50);
  ecouteurs.set('Page.loadEventFired', (ecouteurs.get('Page.loadEventFired') ?? []).filter((f) => f !== marque));
  await attendre(250);
  return charge;
};
const naviguer = async (url) => { const p = attendreChargement(); await cdp('Page.navigate', { url }); return p; };
const capture = async (nom) => {
  if (!options.captures) return;
  mkdirSync(options.captures, { recursive: true });
  const { data } = await cdp('Page.captureScreenshot', { format: 'png' });
  writeFileSync(join(options.captures, nom), Buffer.from(data, 'base64'));
};
const remplir = (id, valeur) => evaluer(`(() => { const e = document.getElementById(${JSON.stringify(id)}); e.focus(); e.value = ${JSON.stringify(valeur)}; return true; })()`);
const texte = () => evaluer(`document.querySelector('main').innerText.replace(/\\s+/g, ' ').trim()`);

// Contrôle négatif : retirer le schéma privé de form-action dans l'en-tête de la page de connexion.
if (options.sansFormActionPrive) {
  await cdp('Fetch.enable', { patterns: [{ urlPattern: '*login-actions*', requestStage: 'Response' }, { urlPattern: '*openid-connect/auth*', requestStage: 'Response' }] });
  sur('Fetch.requestPaused', async (p) => {
    const entetes = (p.responseHeaders ?? []).map((h) => (h.name.toLowerCase() === 'content-security-policy'
      ? { name: h.name, value: h.value.replace(/ sn\.fidju\.[a-z]+:/g, '') } : h));
    try {
      if (p.responseStatusCode >= 300 && p.responseStatusCode < 400) {
        await cdp('Fetch.continueRequest', { requestId: p.requestId });
      } else {
        const corps = await cdp('Fetch.getResponseBody', { requestId: p.requestId });
        await cdp('Fetch.fulfillRequest', { requestId: p.requestId, responseCode: p.responseStatusCode, responseHeaders: entetes, body: corps.body });
      }
    } catch { try { await cdp('Fetch.continueRequest', { requestId: p.requestId }); } catch { /* sans effet */ } }
  });
}

const urlConnexion = () => {
  const url = new URL(`${royaume.href.replace(/\/$/, '')}/protocol/openid-connect/auth`);
  const defi = Buffer.from(globalThis.crypto.getRandomValues(new Uint8Array(32))).toString('base64url');
  const etat = Buffer.from(globalThis.crypto.getRandomValues(new Uint8Array(12))).toString('base64url');
  for (const [k, v] of Object.entries({ client_id: requis.client, redirect_uri: requis.retour, response_type: 'code', scope: 'openid',
    code_challenge: defi, code_challenge_method: 'S256', state: etat, prompt: 'login' })) url.searchParams.set(k, v);
  return url.href;
};
// Comme l'app avant chaque demande de connexion (ADR 0055, règle 4 e) : cookies et stockage de la page effacés.
const ouvrir = async () => {
  await cdp('Network.clearBrowserCookies');
  await naviguer(urlConnexion());
  await evaluer(`sessionStorage.clear()`);
};
const envoyer = async () => { const p = attendreChargement(8000); await evaluer(`document.getElementById('kc-login').click()`); return p; };

// ---------------------------------------------------------------------------------------------
console.log(`Navigateur : ${origine}, client ${requis.client}`);

if (!options.sansFormActionPrive) {
  // 1 et 2. Chargement
  await ouvrir();
  const page = documents.find((d) => d.url.includes('/openid-connect/auth'));
  verifier(page?.statut === 200, 'page de connexion : HTTP 200', `page de connexion : HTTP ${page?.statut}`);
  const csp = Object.entries(page?.entetes ?? {}).find(([k]) => k.toLowerCase() === 'content-security-policy')?.[1] ?? '';
  verifier(/form-action [^;]*sn\.fidju\.[a-z]+:/.test(csp) && /default-src 'none'/.test(csp), 'page de connexion : politique CSP du royaume reçue (form-action avec le schéma privé)', `page de connexion : CSP absente ou incomplète (${csp})`);
  verifier(violations.length === 0, 'page de connexion : aucune violation de la politique CSP', `page de connexion : violations CSP : ${violations.join(' | ')}`);
  const etrangeres = requetes.filter((r) => { try { return new URL(r.url).origin !== origine; } catch { return true; } });
  verifier(etrangeres.length === 0, `page de connexion : ${requetes.length} requêtes du navigateur, toutes vers l'origine de Keycloak`, `requêtes hors de l'origine de Keycloak : ${etrangeres.map((r) => r.url).join(', ')}`);
  const types = new Set(requetes.map((r) => r.type));
  verifier(['Document', 'Stylesheet', 'Script', 'Font', 'Image'].every((t) => types.has(t)) || (types.has('Document') && types.has('Stylesheet') && types.has('Script') && types.has('Font')),
    `page de connexion : page, feuille de style, script et police servis par Keycloak (${[...types].join(', ')})`, `page de connexion : ressources manquantes (${[...types].join(', ')})`);
  verifier(requetes.filter((r) => r.type !== 'Document').every((r) => new URL(r.url).pathname.startsWith(`${prefixe}/resources/`)),
    `page de connexion : sous-ressources toutes sous ${prefixe}/resources/`, 'page de connexion : sous-ressource hors du chemin des ressources');
  const police = await evaluer(`document.fonts.ready.then(() => [...document.fonts].some(f => f.family.replace(/["']/g, '') === 'Outfit' && f.status === 'loaded'))`);
  verifier(police === true, 'police Outfit chargée depuis Keycloak', 'police Outfit non chargée');
  verifier((await evaluer(`getComputedStyle(document.querySelector('h1')).fontFamily`)).includes('Outfit'), 'titre en Outfit');
  verifier(await evaluer(`document.getElementById('password').type`) === 'password', 'champ du mot de passe de type password');
  verifier(await evaluer(`document.getElementById('username').value`) === '', 'matricule non prérempli');
  verifier((await texte()).startsWith('Connexion chauffeur Matricule Mot de passe Afficher'), `libellés : « Connexion chauffeur », « Matricule », « Mot de passe », « Afficher » (${await texte()})`);
  verifier(!/\bwo\b|ui_locales|Wolof/i.test(await evaluer('document.documentElement.outerHTML')), 'aucune langue wo ni ui_locales dans la page (ADR 0057)');
  await capture('01-connexion-nominal-fr.png');

  // 3. Bouton « Afficher »
  const centre = async (id) => evaluer(`(() => { const r = document.getElementById(${JSON.stringify(id)}).getBoundingClientRect(); return [r.x + r.width / 2, r.y + r.height / 2, r.width, r.height]; })()`);
  const toucher = async (id) => {
    const [x, y] = await centre(id);
    await cdp('Input.dispatchMouseEvent', { type: 'mousePressed', x, y, button: 'left', clickCount: 1 });
    await cdp('Input.dispatchMouseEvent', { type: 'mouseReleased', x, y, button: 'left', clickCount: 1 });
  };
  const type = () => evaluer(`document.getElementById('password').type`);
  await remplir('password', 'valeur-fictive-1');
  const bouton = `document.querySelector('[data-fj-afficher]')`;
  const [, , largeurBouton, hauteurBouton] = await evaluer(`(() => { const r = ${bouton}.getBoundingClientRect(); return [0, 0, r.width, r.height]; })()`);
  verifier(largeurBouton >= 48 && hauteurBouton >= 48, `bouton « Afficher » : zone tactile ${Math.round(largeurBouton)} × ${Math.round(hauteurBouton)} px (48 au moins)`);
  const hauteurChamp = await evaluer(`document.getElementById('username').parentElement.getBoundingClientRect().height`);
  verifier(Math.round(hauteurChamp) >= 64, `champs de 64 px de haut (${Math.round(hauteurChamp)}), zone tactile de 64 dp (ADR 0058)`);
  const [, , , hauteurEnvoi] = await centre('kc-login');
  verifier(Math.round(hauteurEnvoi) >= 72, `bouton « Se connecter » de 72 px de haut (${Math.round(hauteurEnvoi)})`);
  await evaluer(`${bouton}.id = 'fj-test-afficher'`);
  await toucher('fj-test-afficher');
  verifier(await type() === 'text' && (await evaluer(`${bouton}.textContent`)) === 'Masquer', 'bouton « Afficher » : mot de passe affiché au toucher');
  await capture('08-mot-de-passe-affiche-fr.png');
  const debut = Date.now();
  while (await type() === 'text' && Date.now() - debut < 7000) await attendre(100);
  const duree = Date.now() - debut;
  verifier(await type() === 'password' && duree <= 5000, `bouton « Afficher » : masqué de nouveau seul après ${(duree / 1000).toFixed(1)} s (5 s au plus)`);
  await toucher('fj-test-afficher');
  await evaluer(`document.getElementById('password').focus()`);
  await evaluer(`document.getElementById('username').focus()`);
  verifier(await type() === 'password', 'bouton « Afficher » : masqué à la sortie du champ');
  await toucher('fj-test-afficher');
  await evaluer(`document.getElementById('password').focus()`);
  verifier(await type() === 'text', 'bouton « Afficher » : affiché de nouveau, champ actif');
  await evaluer(`document.getElementById('kc-form-login').addEventListener('submit', (e) => { window.__typeALEnvoi = document.getElementById('password').type; e.preventDefault(); }, true)`);
  await evaluer(`document.getElementById('kc-login').click()`);
  await attendre(200);
  verifier(await type() === 'password', 'bouton « Afficher » : masqué à l\'envoi du formulaire');

  // 4. Échecs : matricule inconnu, puis matricule existant, même texte
  const echec = async (id) => {
    await ouvrir();
    await remplir('username', id);
    await remplir('password', 'mauvais-mot-de-passe-1');
    await envoyer();
    return texte();
  };
  const inconnu = await echec(`inconnu-${Math.random().toString(36).slice(2, 8)}`);
  await capture('02-connexion-echec-fr.png');
  const existant = await echec(matricule);
  verifier(inconnu.includes('Matricule ou mot de passe incorrect. Vérifiez et réessayez.'), 'échec : « Matricule ou mot de passe incorrect. Vérifiez et réessayez. »', `échec : texte inattendu (${inconnu})`);
  verifier(inconnu === existant, 'échec : même page pour un matricule inconnu et pour un matricule existant', `échec : pages différentes (${inconnu} / ${existant})`);
  verifier(await evaluer(`document.getElementById('username').value`) === '', 'échec : matricule vide après un échec (ADR 0055, décision 3)');
  verifier(!/trop d'essais/i.test(existant), 'échec : « Trop d\'essais » ne s\'affiche pas dès le premier échec');
  verifier(await evaluer(`document.querySelector('[role=alert]:not([hidden])') !== null && getComputedStyle(document.getElementById('username').parentElement).borderColor === 'rgb(180, 35, 24)'`), 'échec : champs cerclés de rouge, message annoncé (role=alert)');
  const statutEchec = documents.filter((d) => d.url.includes('login-actions/authenticate')).map((d) => d.statut);
  console.log(`  [info]   statut HTTP de la page d'échec d'authentification : ${[...new Set(statutEchec)].join(', ')}`);

  // « Trop d'essais » : 5 échecs de suite, matricule inconnu.
  await ouvrir();
  const inconnuBloc = `inconnu-${Math.random().toString(36).slice(2, 8)}`;
  for (let i = 0; i < 5; i += 1) {
    await remplir('username', inconnuBloc);
    await remplir('password', 'mauvais-mot-de-passe-2');
    await envoyer();
  }
  const bloque = await evaluer(`[...document.querySelectorAll('#kc-form-login input:not([type=hidden]), #kc-form-login button')].every((e) => e.disabled)`);
  verifier(bloque, 'trop d\'essais : après 5 échecs, champs et boutons désactivés (« Afficher » compris, ADR 0059)');
  verifier((await texte()).includes('Trop d\'essais. Réessayez dans quelques minutes, ou appelez le gestionnaire de flotte.') && !(await texte()).includes('Vérifiez et réessayez'),
    'trop d\'essais : texte « Trop d\'essais. Réessayez dans quelques minutes, ou appelez le gestionnaire de flotte. » à la place du message d\'échec');
  await capture('03-connexion-trop-d-essais-fr.png');
  await evaluer(`sessionStorage.clear()`);
  // Même état pour un matricule existant : le comptage ne dépend d'aucun compte. (Un seul échec ici : le blocage de Keycloak n'est pas cherché.)

  // Un page « Mot de passe » : retour à une page neuve sans trace des essais.
  await naviguer(urlConnexion());
  verifier(await evaluer(`document.getElementById('kc-login').disabled === false`), 'page neuve : champs et bouton actifs');
  violations.length = 0;
}

// 5. Mot de passe initial (compte avec action requise UPDATE_PASSWORD), si demandé
if (matriculeInitial && motDePasseInitial && nouveauMotDePasse && !options.sansFormActionPrive) {
  await ouvrir();
  await remplir('username', matriculeInitial);
  await remplir('password', motDePasseInitial);
  await envoyer();
  const t = await texte();
  verifier(t.startsWith('Choisissez votre mot de passe') && t.includes('Le mot de passe qui vous a été remis est temporaire.'), `mot de passe initial : page « Choisissez votre mot de passe » (${t.slice(0, 60)}…)`, `mot de passe initial : page inattendue (${t})`);
  verifier(await evaluer(`['password-new', 'password-confirm'].every((id) => document.getElementById(id)?.type === 'password') && document.querySelectorAll('[data-fj-afficher]').length === 2`),
    'mot de passe initial : deux champs de type password, chacun avec son bouton « Afficher »');
  verifier(violations.length === 0, 'mot de passe initial : aucune violation de la politique CSP', `mot de passe initial : violations CSP : ${violations.join(' | ')}`);
  await capture('04-mot-de-passe-initial-fr.png');
  await remplir('password-new', nouveauMotDePasse);
  await remplir('password-confirm', `${nouveauMotDePasse}-autre`);
  await attendreChargement(1).catch(() => {});
  const p = attendreChargement(8000);
  await evaluer(`document.querySelector('#kc-passwd-update-form button[type=submit]').click()`);
  await p;
  verifier(await evaluer(`document.getElementById('password-new') !== null && document.querySelector('.fj-message-error') !== null`), 'mot de passe initial : deux mots de passe différents refusés, message d\'erreur affiché');
  await capture('05-mot-de-passe-initial-erreur-fr.png');
  redirections.length = 0;
  await remplir('password-new', nouveauMotDePasse);
  await remplir('password-confirm', nouveauMotDePasse);
  await evaluer(`document.querySelector('#kc-passwd-update-form button[type=submit]').click()`);
  await attendre(1500);
  const r = redirections.find((x) => (x.location ?? x.vers).startsWith(`${requis.retour.split(':')[0]}:`));
  if (r === undefined) console.log(`  [info]   page après l'envoi : ${(await texte()).slice(0, 200)}`);
  verifier(r !== undefined && violations.filter((v) => /form-action/.test(v)).length === 0, 'mot de passe initial : nouveau mot de passe accepté, redirection vers l\'adresse de retour sans refus de la politique CSP', 'mot de passe initial : pas de retour vers l\'app après le changement');
  violations.length = 0;
}

// 6. Connexion réussie avec la politique CSP du royaume
await ouvrir();
refuses = [];
redirections.length = 0;
violations.length = 0;
await remplir('username', matricule);
await remplir('password', motDePasse);
await envoyer();
await attendre(1000);
const retour = redirections.find((r) => r.vers.startsWith(requis.retour.split(':')[0] + ':') || (r.location ?? '').startsWith(requis.retour.split(':')[0] + ':'));
const location = retour?.location ?? retour?.vers ?? '';
const attenduRetour = new RegExp(`^${requis.retour.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\?(?=.*\\bcode=)(?=.*\\bstate=)`);
const violationFormAction = violations.filter((v) => /form-action/.test(v));
if (options.sansFormActionPrive) {
  verifier(violationFormAction.length > 0, 'contrôle négatif : sans le schéma privé dans form-action, le navigateur bloque la redirection après l\'envoi du formulaire',
    'contrôle négatif : la redirection n\'est pas bloquée sans le schéma privé : le contrôle ne mesure rien');
} else {
  verifier(retour !== undefined && attenduRetour.test(location.replace(/code=[^&]*/, 'code=X')),
    'connexion réussie : Keycloak redirige vers l\'adresse de retour du schéma privé, avec code et state',
    `connexion réussie : pas de redirection vers ${requis.retour} (${retour ? 'Location inattendue' : 'aucune redirection'})`);
  verifier(violationFormAction.length === 0, 'connexion réussie : le navigateur n\'applique aucun refus form-action à l\'envoi du formulaire ni à la redirection vers le schéma privé',
    `connexion réussie : refus form-action : ${violationFormAction.join(' | ')}`);
  verifier(!refuses.some((r) => r.raison === 'csp'), 'connexion réussie : aucune requête bloquée par la politique CSP', 'connexion réussie : requête bloquée par la politique CSP');
}

ws.close();
nettoyer();
if (echecs > 0) { console.log(`${echecs} contrôle(s) en échec.`); process.exit(1); }
console.log('Tous les contrôles du navigateur sont passés.');
process.exit(0);
