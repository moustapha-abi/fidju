// Captures des écrans de l'app chauffeur en téléphone portrait (360 × 800), rendues depuis le prototype cliquable.
//
// Usage (depuis la racine du dépôt, Playwright et Chromium installés sur le poste) :
//   node docs/design/apercus/capturer-chauffeur.js <dossier de sortie> [--lot=connexion|service|course|encaissement|wave-qr|alertes|position|alerte-decisions|paye-en-file|annulation-incertaine|rappel-encaissement|signalement|signalement-perdu|course-annulee|mise-en-service|panne-connexion|course-carte|connecte|tout] [--sans-outfit]
//
// Lots : « connexion » (écran de connexion, PR #305), « service » (planning, contrôle, kilométrage, hors planning,
// disponible, service fermé : deuxième pull request de l'issue #301), « course » (course proposée, refusée, vers le passager,
// sur place, en course, course hélée et sa destination : troisième pull request), « encaissement » (paiement, encaissement,
// course payée, récapitulatif, fermetures refusées : quatrième pull request), « alertes » (alerte du chauffeur et états
// d'exception : position indisponible, session expirée, téléphone désactivé, actions en attente d'envoi, rappel hors
// service : cinquième et dernière pull request), « position » (écran de position du chauffeur selon les choix A2, B1 et C1,
// message de fin de proposition, échec de lecture avec « Actualiser » : L1-TRK-01), « alerte-decisions » (alerte du chauffeur après les décisions du 6 décembre 2026, L1-SAF-01 : EN_COURSE seulement, envoi inactif sans réseau, seconde alerte). « paye-en-file » (course payée dont l'encaissement ou la déclaration Wave est en file sans réseau, choix C du 9 décembre 2026, issue #562 ; une capture à 200 % de taille de texte), « annulation-incertaine » (annulation du chauffeur non confirmée et indice de défilement, issue #151 et #301 : états sans réseau, réseau de retour, en cours de traitement, renvoi, et trois captures à 200 % de taille de texte). « rappel-encaissement » (rappel d'un encaissement en espèces en file ou refusé sur « Disponible » et à la fermeture du service, issue #199 : douze captures dont quatre à 130 % de taille de texte). « course-annulee » (course annulée par le passager ou l'opérateur, bouton « Je suis disponible », issue #654 : neuf états à 100 % et quatre à 130 % de taille de texte, contrôle en plus qu'aucun rouge n'est utilisé). « mise-en-service » (écran de mise en service du téléphone de test, APK de recette seulement, ADR 0087, issue #641, proposition 61 : vingt et une captures dont huit à 130 % de taille de texte). « panne-connexion » (service de connexion en panne alors que le réseau marche : encaissement en espèces et déclaration Wave gardés, actions en attente d'envoi ; accueil « Hors service » après une coupure au démarrage, service non lu, options A et B, avec « Actualiser » : issue #699, proposition 63, vingt captures dont sept à 130 % ou 200 % de taille de texte). « signalement-perdu » (signalement resté sans suite parce qu'une course est passée devant l'écran de saisie, issue #635, proposition 66 : états à 100 % et à 130 % de taille de texte, options B comprises). « connecte » (chauffeur connecté sur l’accueil « Hors service » et confirmation « Ce n’est pas moi », options A, B et C, issue #837, proposition 72 : dix-sept captures dont sept à 130 % de taille de texte). « course-carte » (« Vers le passager » : carte indisponible et course sans point de prise en charge, issue #801 : sept captures dont trois à 130 % de taille de texte). Sans --lot, tous les états sont joués.
//
// Le script ouvre docs/design/prototype/index.html (file://), joue chaque état listé dans CAPTURES, enregistre
// l'écran du téléphone (360 × 800 dp, densité 2) puis contrôle l'écran : aucun élément ne déborde du cadre,
// aucun défilement dans la colonne, zones tactiles d'au moins 48 dp (64 dp pour les champs, 72 dp pour le
// bouton principal, 96 dp pour un geste clé), espace d'au moins 8 dp entre deux boutons, contraste WCAG AA de chaque
// texte visible. Le script échoue si un contrôle échoue ou si
// la console du prototype signale une erreur.
//
// Police : le prototype ne charge aucune police depuis Internet. Pour que les captures soient en Outfit, le
// script injecte la police du site (site/fonts/outfit-latin-wght.woff2, fichier local). Avec --sans-outfit,
// la police de repli du poste est utilisée : c'est le cas le plus défavorable pour les débordements.
//
// Données affichées : celles du prototype, toutes fictives (matricule DEMO-002, plaque DEMO-ZG-02).

const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const RACINE = path.resolve(__dirname, '..', '..', '..');
const PROTOTYPE = 'file://' + path.join(RACINE, 'docs', 'design', 'prototype', 'index.html');
const POLICE = 'file://' + path.join(RACINE, 'site', 'fonts', 'outfit-latin-wght.woff2');
const L = 360, H = 800;

// Chaque capture : lot, adresse du parcours, actions jouées avant la capture (variante, clics, réseau, focus).
// `clics` : sélecteurs cliqués dans l'ordre, après la variante et le passage hors ligne.
const KM = (n) => Array.from(String(n)).map((ch) => '.chf-clavier button[data-v="' + ch + '"]');
// Pavé de la part Wave (ADR 0081) : touches 0 à 9 de la saisie, repérées par leur action « part »
const CH = (act, n) => Array.from(String(n)).map((ch) => '.chf-clavier button[data-act="' + act + '"][data-v="' + ch + '"]');
const WQR = ['button[data-go="wave-qr"]'];
const PART = ['button[data-go="part-wave"]'];
const PANNE = '.pn-bloc .var:has-text("service de connexion")';
const PANNE_FILE = '.pn-bloc .var:has-text("service de connexion")';
const PARTQR = PART.concat(CH('part', 200), ['[data-act="partValider"]']);
const CONFIRMER = ['button[data-go="pas-moi"]'];
const CAPTURES = [
  { lot: 'connexion', f: '01-connexion-nominal', hash: 'p4/connexion' },
  { lot: 'connexion', f: '02-connexion-echec', hash: 'p4/connexion', variante: 0 },
  { lot: 'connexion', f: '03-connexion-trop-d-essais', hash: 'p4/connexion', variante: 1 },
  { lot: 'connexion', f: '04-connexion-sans-reseau', hash: 'p4/connexion', horsLigne: true },
  { lot: 'connexion', f: '05-connexion-zone-keycloak', hash: 'p4/connexion', variante: 2 },
  { lot: 'connexion', f: '06-connexion-apres-fermeture-du-service', hash: 'p5/connexion' },
  { lot: 'connexion', f: '07-connexion-clavier-ouvert', hash: 'p4/connexion', focus: '#ident' },

  { lot: 'service', f: '01-planning-nominal', hash: 'p4/planning' },
  { lot: 'service', f: '02-planning-sans-reseau', hash: 'p4/planning', horsLigne: true },
  { lot: 'service', f: '03-controle-aucun-point', hash: 'p4/controle' },
  { lot: 'service', f: '04-controle-deux-points-coches', hash: 'p4/controle', clics: ['[data-act="check"][data-v="0"]', '[data-act="check"][data-v="1"]'] },
  { lot: 'service', f: '05-controle-sans-reseau-deux-points', hash: 'p4/controle', horsLigne: true, clics: ['[data-act="check"][data-v="0"]', '[data-act="check"][data-v="1"]'] },
  { lot: 'service', f: '20-controle-quatre-points-coches', hash: 'p4/controle', clics: [0, 1, 2, 3].map((i) => '[data-act="check"][data-v="' + i + '"]') },
  { lot: 'service', f: '06-km-debut-nominal', hash: 'p4/km-debut' },
  { lot: 'service', f: '07-km-debut-erreur-inferieur', hash: 'p4/km-debut', variante: 0, clics: ['[data-act="kmValider"]'] },
  { lot: 'service', f: '08-km-debut-erreur-vide', hash: 'p4/km-debut', clics: Array(5).fill('.chf-clavier .eff').concat(['[data-act="kmValider"]']) },
  { lot: 'service', f: '09-km-debut-sans-reseau-erreur', hash: 'p4/km-debut', horsLigne: true, variante: 0, clics: ['[data-act="kmValider"]'] },
  { lot: 'service', f: '10-km-debut-saisie-en-cours', hash: 'p4/km-debut', clics: Array(5).fill('.chf-clavier .eff').concat(KM(12512)) },
  { lot: 'service', f: '11-hors-planning-nominal', hash: 'p4/hors-planning' },
  { lot: 'service', f: '12-hors-planning-sans-reseau', hash: 'p4/hors-planning', horsLigne: true },
  { lot: 'service', f: '13-disponible-nominal', hash: 'p4/dispo' },
  { lot: 'service', f: '14-disponible-avec-courses-du-jour', hash: 'p3/dispo' },
  { lot: 'service', f: '15-disponible-sans-reseau', hash: 'p3/dispo', horsLigne: true },
  { lot: 'service', f: '16-km-fin-nominal', hash: 'p5/km-fin' },
  { lot: 'service', f: '17-km-fin-erreur-inferieur', hash: 'p5/km-fin', variante: 0, clics: ['[data-act="kmFinValider"]'] },
  { lot: 'service', f: '21-km-debut-avertissement-releve-eleve', hash: 'p4/km-debut', variante: 2, clics: ['[data-act="kmValider"]'] },
  { lot: 'service', f: '22-km-debut-avertissement-sans-reseau', hash: 'p4/km-debut', horsLigne: true, variante: 2, clics: ['[data-act="kmValider"]'] },
  { lot: 'service', f: '23-km-fin-avertissement-releve-eleve', hash: 'p5/km-fin', variante: 1, clics: ['[data-act="kmFinValider"]'] },
  { lot: 'service', f: '18-service-ferme', hash: 'p5/ferme' },
  { lot: 'service', f: '19-service-ferme-sans-reseau', hash: 'p5/ferme', horsLigne: true },

  { lot: 'course', f: '01-offre-nominal', hash: 'p1/c-offre' },
  { lot: 'course', f: '02-offre-operateur', hash: 'p2/c-offre' },
  { lot: 'course', f: '03-offre-sans-reseau', hash: 'p1/c-offre', horsLigne: true },
  { lot: 'course', f: '04-offre-refusee', hash: 'p1/c-offre', clics: ['[data-act="refuser"]'] },
  { lot: 'course', f: '05-offre-delai-ecoule', hash: 'p1/c-offre', variante: 0 },
  { lot: 'course', f: '06-offre-refusee-sans-reseau', hash: 'p1/offre-refusee', horsLigne: true },
  { lot: 'course', f: '07-vers-le-passager-nominal', hash: 'p1/c-vers' },
  { lot: 'course', f: '08-vers-le-passager-operateur', hash: 'p2/c-vers' },
  { lot: 'course', f: '09-vers-le-passager-sans-reseau', hash: 'p1/c-vers', horsLigne: true },
  { lot: 'course', f: '10-sur-place-nominal', hash: 'p1/c-surplace' },
  { lot: 'course', f: '11-sur-place-sans-reseau', hash: 'p1/c-surplace', horsLigne: true },
  { lot: 'course', f: '12-en-course-nominal', hash: 'p1/c-encourse' },
  { lot: 'course', f: '13-en-course-operateur', hash: 'p2/c-encourse' },
  { lot: 'course', f: '14-en-course-sans-reseau', hash: 'p1/c-encourse', horsLigne: true },
  { lot: 'course', f: '15-helee-nominal', hash: 'p3/helee' },
  { lot: 'course', f: '16-helee-destination-choisie', hash: 'p3/helee-dest', clics: ['[data-act="heleeDest"][data-v="gare"]'] },
  { lot: 'course', f: '17-helee-sans-reseau', hash: 'p3/helee', horsLigne: true },
  { lot: 'course', f: '18-helee-destination-choix', hash: 'p3/helee-dest' },
  { lot: 'course', f: '19-helee-destination-sans-reseau', hash: 'p3/helee-dest', horsLigne: true },
  // Option A (6 décembre 2026, PR #541) : la fin d'une course hélée exige une destination. Le refus vient du serveur
  // (422 DROPOFF_REQUIRED) : pas de capture « refus sans réseau ». 20 : clic réel sur « Terminer la course » sans destination.
  { lot: 'course', f: '20-helee-destination-requise', hash: 'p3/helee', clics: ['[data-act="terminerHelee"]'] },
  // Les fermetures refusées viennent du serveur : sans réseau, la fermeture est seulement enregistrée (capture « service fermé sans réseau »)
  // et le refus n'apparaît qu'au renvoi (capture 22).
  // Encaissement : variante n = n-ième bouton « variante » du panneau de gauche du prototype ; [data-evt] = événement de l'étape.
  { lot: 'encaissement', f: '01-paiement-wave-attente', hash: 'p1/paiement' },
  { lot: 'encaissement', f: '02-paiement-wave-attente-sans-reseau', hash: 'p1/paiement', horsLigne: true },
  { lot: 'encaissement', f: '03-paiement-wave-refuse', hash: 'p1/wave-refuse', clics: ['[data-evt]'] },
  { lot: 'encaissement', f: '04-choix-du-mode-helee', hash: 'p3/paiement' },
  { lot: 'encaissement', f: '05-paiement-especes-operateur-sans-reseau', hash: 'p2/paiement', horsLigne: true },
  { lot: 'encaissement', f: '06-encaissement-nominal', hash: 'p3/encaisser' },
  { lot: 'encaissement', f: '07-encaissement-sans-reseau', hash: 'p3/encaisser', horsLigne: true },
  { lot: 'encaissement', f: '08-encaissement-ecart-motif-a-choisir', hash: 'p3/encaisser', clics: ['[data-act="ecart"]'] },
  { lot: 'encaissement', f: '09-encaissement-ecart-motif-choisi', hash: 'p3/encaisser', clics: ['[data-act="ecart"]', '[data-act="motif"][data-v="0"]'] },
  { lot: 'encaissement', f: '10-encaissement-ecart-sans-reseau', hash: 'p3/encaisser', horsLigne: true, clics: ['[data-act="ecart"]', '[data-act="motif"][data-v="1"]'] },
  { lot: 'encaissement', f: '11-course-payee-especes', hash: 'p3/encaisser', clics: ['[data-act="encaisser"]'] },
  { lot: 'encaissement', f: '12-course-payee-avec-ecart', hash: 'p3/encaisser', clics: ['[data-act="ecart"]', '[data-act="motif"][data-v="0"]', '[data-act="encaisser"]'] },
  { lot: 'encaissement', f: '13-course-payee-sans-reseau', hash: 'p3/encaisser', horsLigne: true, clics: ['[data-act="encaisser"]'] },
  { lot: 'encaissement', f: '14-course-payee-wave', hash: 'p1/paiement', variante: 0 },
  { lot: 'encaissement', f: '15-course-payee-avant-fermeture', hash: 'p5/dispo', variante: 1, clics: ['[data-go="encaisser-fin"]', '[data-act="encaisser"]'] },
  { lot: 'encaissement', f: '16-recapitulatif-nominal', hash: 'p5/recap' },
  { lot: 'encaissement', f: '17-recapitulatif-sans-reseau', hash: 'p5/recap', horsLigne: true },
  { lot: 'encaissement', f: '18-recapitulatif-course-non-payee', hash: 'p5/dispo', variante: 1, clics: ['.pn-bloc .var >> nth=0'] },
  { lot: 'encaissement', f: '19-recapitulatif-course-non-payee-sans-reseau', hash: 'p5/dispo', horsLigne: true, variante: 1, clics: ['.pn-bloc .var >> nth=0'] },
  { lot: 'encaissement', f: '20-fermeture-refusee-course-en-cours', hash: 'p5/dispo', variante: 0 },
  { lot: 'encaissement', f: '21-fermeture-refusee-wave-en-attente', hash: 'p5/dispo', variante: 1 },
  { lot: 'encaissement', f: '22-fermeture-refusee-au-renvoi', hash: 'p5/ferme', horsLigne: true, variante: 0 },

  // Paiement par Wave avec le QR fixe du marchand et paiement en deux parts (ADR 0081, issue #547). Les captures jouent le
  // parcours au clic : choix du mode, QR du tricycle, saisie de la part Wave (pavé), solde en espèces, course payée.
  { lot: 'wave-qr', f: '01-choix-du-mode-helee', hash: 'p3/paiement' },
  { lot: 'wave-qr', f: '02-choix-du-mode-helee-sans-reseau', hash: 'p3/paiement', horsLigne: true },
  { lot: 'wave-qr', f: '03-paiement-par-wave-qr', hash: 'p3/paiement', clics: WQR },
  { lot: 'wave-qr', f: '04-paiement-par-wave-qr-sans-reseau', hash: 'p3/paiement', horsLigne: true, clics: WQR },
  { lot: 'wave-qr', f: '05-course-payee-par-wave-qr', hash: 'p3/paiement', clics: WQR.concat(['[data-act="declarerWave"]']) },
  { lot: 'wave-qr', f: '06-course-payee-par-wave-qr-sans-reseau', hash: 'p3/paiement', horsLigne: true, clics: WQR.concat(['[data-act="declarerWave"]']) },
  { lot: 'wave-qr', f: '07-part-wave-saisie-vide', hash: 'p3/paiement', clics: PART },
  { lot: 'wave-qr', f: '08-part-wave-saisie-200', hash: 'p3/paiement', clics: PART.concat(CH('part', 200)) },
  { lot: 'wave-qr', f: '09-part-wave-erreur-montant-du-atteint', hash: 'p3/paiement', clics: PART.concat(CH('part', 500), ['[data-act="partValider"]']) },
  { lot: 'wave-qr', f: '10-part-wave-erreur-vide', hash: 'p3/paiement', clics: PART.concat(['[data-act="partValider"]']) },
  { lot: 'wave-qr', f: '11-part-wave-sans-reseau', hash: 'p3/paiement', horsLigne: true, clics: PART.concat(CH('part', 200)) },
  { lot: 'wave-qr', f: '12-part-wave-a-payer-par-qr', hash: 'p3/paiement', clics: PARTQR },
  { lot: 'wave-qr', f: '13-solde-en-especes-apres-la-part-wave', hash: 'p3/paiement', clics: PARTQR.concat(['[data-act="declarerPart"]']) },
  { lot: 'wave-qr', f: '14-solde-en-especes-ecart', hash: 'p3/paiement', clics: PARTQR.concat(['[data-act="declarerPart"]', '[data-act="ecart"]', '[data-act="motif"][data-v="0"]']) },
  { lot: 'wave-qr', f: '15-course-payee-deux-parts', hash: 'p3/paiement', clics: PARTQR.concat(['[data-act="declarerPart"]', '[data-act="encaisser"]']) },
  { lot: 'wave-qr', f: '16-course-payee-deux-parts-sans-reseau', hash: 'p3/paiement', horsLigne: true, clics: PARTQR.concat(['[data-act="declarerPart"]', '[data-act="encaisser"]']) },
  { lot: 'wave-qr', f: '17-course-payee-deux-parts-ecart', hash: 'p3/paiement', clics: PARTQR.concat(['[data-act="declarerPart"]', '[data-act="ecart"]', '[data-act="motif"][data-v="0"]', '[data-act="encaisser"]']) },
  { lot: 'wave-qr', f: '18-paiement-espece-operateur-avec-lien-deux-parts', hash: 'p2/paiement' },
  { lot: 'wave-qr', f: '19-recapitulatif-wave-declare', hash: 'p5/recap', variante: 0 },
  { lot: 'wave-qr', f: '20-recapitulatif-wave-declare-sans-reseau', hash: 'p5/recap', horsLigne: true, variante: 0 },
  { lot: 'wave-qr', f: '21-solde-50-ecart-borne-au-solde', hash: 'p3/paiement', clics: PART.concat(CH('part', 450), ['[data-act="partValider"]', '[data-act="declarerPart"]', '[data-act="ecart"]', '[data-act="motif"][data-v="0"]']) },

  // Alertes et états d'exception. Les étapes d'alerte sont celles du parcours 3 (course hélée), seules à rendre « Revenir » vers la course hélée.
  { lot: 'alertes', f: '01-alerte-confirmation', hash: 'p3/c-alerte' },
  { lot: 'alertes', f: '02-alerte-confirmation-sans-reseau', hash: 'p3/c-alerte', horsLigne: true },
  { lot: 'alertes', f: '03-alerte-envoyee', hash: 'p3/c-alerte-envoyee' },
  { lot: 'alertes', f: '04-alerte-en-attente-sans-reseau', hash: 'p3/c-alerte-envoyee', horsLigne: true },
  { lot: 'alertes', f: '05-position-introuvable', hash: 'p4/gps' },
  { lot: 'alertes', f: '06-position-introuvable-sans-reseau', hash: 'p4/gps', horsLigne: true },
  { lot: 'alertes', f: '07-localisation-coupee', hash: 'p4/gps', variante: 0 },
  { lot: 'alertes', f: '08-localisation-coupee-sans-reseau', hash: 'p4/gps', horsLigne: true, variante: 0 },
  { lot: 'alertes', f: '09-session-expiree', hash: 'p4/session' },
  { lot: 'alertes', f: '10-session-expiree-sans-reseau', hash: 'p4/session', horsLigne: true },
  { lot: 'alertes', f: '11-telephone-desactive', hash: 'p4/desactive' },
  { lot: 'alertes', f: '12-actions-en-attente-sans-reseau', hash: 'p4/file', horsLigne: true },
  { lot: 'alertes', f: '13-actions-en-attente-reseau-revenu', hash: 'p4/file' },
  { lot: 'alertes', f: '14-hors-service-rappel-adr-0065', hash: 'p7/c-hs' },

  // Écran de position selon A2, B1 et C1 (9 décembre 2026) : trois causes, un seul bouton, message de fin de proposition et échec de lecture.
  { lot: 'position', f: '01-position-introuvable', hash: 'p4/gps' },
  { lot: 'position', f: '02-localisation-coupee', hash: 'p4/gps', variante: 0 },
  { lot: 'position', f: '03-autorisation-refusee', hash: 'p4/gps', variante: 1 },
  { lot: 'position', f: '04-position-introuvable-sans-reseau', hash: 'p4/gps', horsLigne: true },
  { lot: 'position', f: '05-proposition-pendant-le-probleme', hash: 'p4/gps', clics: ['[data-evt]'] },
  { lot: 'position', f: '06-fin-de-proposition-refusee', hash: 'p4/gps', clics: ['[data-evt]', '[data-act="gpsRefus"]'] },
  { lot: 'position', f: '07-fin-de-proposition-delai-ecoule', hash: 'p4/gps', variante: 0, clics: ['.pn-bloc .var >> nth=4'] },
  { lot: 'position', f: '08-fin-de-proposition-plus-disponible', hash: 'p4/gps', variante: 1, clics: ['.pn-bloc .var >> nth=5'] },
  { lot: 'position', f: '09-lecture-en-echec', hash: 'p4/gps', variante: 6 },
  { lot: 'position', f: '10-lecture-en-echec-sans-reseau', hash: 'p4/gps', horsLigne: true, variante: 6 },
  { lot: 'position', f: '11-lecture-en-echec-delai-demande', hash: 'p4/gps', variante: 7 },
  // Alerte du chauffeur après les décisions du 6 décembre 2026 (PR #545) : EN_COURSE seulement, sans réseau l'envoi est inactif et expliqué
  // (partie livrée), la mise en file et « Appeler l'opérateur » sont la partie 2, le bouton Alerte reste offert après un envoi.
  { lot: 'alerte-decisions', f: '01-en-course-bouton-alerte', hash: 'p1/c-encourse' },
  { lot: 'alerte-decisions', f: '02-vers-le-passager-sans-alerte', hash: 'p1/c-vers' },
  { lot: 'alerte-decisions', f: '03-sur-place-sans-alerte', hash: 'p1/c-surplace' },
  { lot: 'alerte-decisions', f: '04-confirmation', hash: 'p1/c-alerte' },
  { lot: 'alerte-decisions', f: '05-confirmation-sans-reseau-envoi-inactif', hash: 'p1/c-alerte', horsLigne: true },
  { lot: 'alerte-decisions', f: '06-confirmation-sans-reseau-mise-en-file-partie-2', hash: 'p1/c-alerte', variante: 1 },
  { lot: 'alerte-decisions', f: '07-alerte-envoyee', hash: 'p1/c-alerte-envoyee' },
  { lot: 'alerte-decisions', f: '08-alerte-en-attente-partie-2', hash: 'p1/c-alerte-envoyee', horsLigne: true },
  { lot: 'alerte-decisions', f: '09-en-course-apres-un-envoi', hash: 'p1/c-alerte-envoyee', clics: ['.appareil button:has-text("Revenir à la course")'] },

  // Course payée en file (choix C, 9 décembre 2026, issue #562) : la pastille dit « Payée · en file », l'écran dit que
  // l'encaissement ou la déclaration est en file, pas encore reçu par FIDJU. Références : payé en ligne, « Course payée ».
  // « texte: 2 » : taille de texte à 200 % (cas extrême, la colonne défile ; seuls les débordements en largeur sont contrôlés).
  { lot: 'paye-en-file', f: '01-especes-en-file', hash: 'p3/encaisser', horsLigne: true, clics: ['[data-act="encaisser"]'] },
  { lot: 'paye-en-file', f: '02-wave-qr-en-file', hash: 'p3/paiement', horsLigne: true, clics: WQR.concat(['[data-act="declarerWave"]']) },
  { lot: 'paye-en-file', f: '03-payee-en-ligne-especes-reference', hash: 'p3/encaisser', clics: ['[data-act="encaisser"]'] },
  { lot: 'paye-en-file', f: '04-payee-en-ligne-wave-qr-reference', hash: 'p3/paiement', clics: WQR.concat(['[data-act="declarerWave"]']) },
  { lot: 'paye-en-file', f: '05-especes-en-file-texte-200', hash: 'p3/encaisser', horsLigne: true, clics: ['[data-act="encaisser"]'], texte: 2 },
  { lot: 'paye-en-file', f: '06-wave-qr-en-file-texte-200', hash: 'p3/paiement', horsLigne: true, clics: WQR.concat(['[data-act="declarerWave"]']), texte: 2 },

  // Annulation par le chauffeur : état « non confirmée » (c_annuler_incertain) et indice de défilement sous le champ du motif.
  // Les trois premières captures sont les écrans de l'annulation tels qu'ils s'affichent après la mise en page « zone qui défile + bloc fixe ».
  // « defiler: fin » : la zone qui défile est amenée en bas, l'indice doit disparaître.
  { lot: 'annulation-incertaine', f: '01-annuler-motif-vide-reference', hash: 'p1/c-annuler' },
  { lot: 'annulation-incertaine', f: '02-annuler-motif-saisi-reference', hash: 'p1/c-annuler-saisi' },
  { lot: 'annulation-incertaine', f: '03-annuler-sans-reseau-reference', hash: 'p1/c-annuler-saisi', horsLigne: true },
  { lot: 'annulation-incertaine', f: '04-non-confirmee-sans-reseau', hash: 'p1/c-annuler-incertain', horsLigne: true },
  { lot: 'annulation-incertaine', f: '05-non-confirmee-reseau-de-retour', hash: 'p1/c-annuler-incertain' },
  { lot: 'annulation-incertaine', f: '06-en-cours-de-traitement', hash: 'p1/c-annuler-incertain-cours' },
  { lot: 'annulation-incertaine', f: '07-passager-absent-non-confirmee', hash: 'p1/c-annuler-sp-incertain', horsLigne: true },
  { lot: 'annulation-incertaine', f: '08-parcours-reseau-perdu-a-l-envoi', hash: 'p1/c-annuler-perdu', clics: ['[data-ann-ok]'] },
  { lot: 'annulation-incertaine', f: '09-parcours-renvoi-course-annulee', hash: 'p1/c-annuler-incertain', clics: ['[data-ann-ok]'] },
  { lot: 'annulation-incertaine', f: '10-motif-saisi-texte-200-indice', hash: 'p1/c-annuler-saisi', texte: 2, indice: true },
  { lot: 'annulation-incertaine', f: '11-non-confirmee-sans-reseau-texte-200-indice', hash: 'p1/c-annuler-incertain', horsLigne: true, texte: 2, indice: true },
  { lot: 'annulation-incertaine', f: '12-non-confirmee-sans-reseau-texte-200-champ-et-indice', hash: 'p1/c-annuler-incertain', horsLigne: true, texte: 2, defiler: 'champ', indice: true },
  { lot: 'annulation-incertaine', f: '13-non-confirmee-sans-reseau-texte-200-fin-de-zone', hash: 'p1/c-annuler-incertain', horsLigne: true, texte: 2, defiler: 'fin', indice: false },
  // Rappel d'un encaissement en espèces en file ou refusé, sur « Disponible » et à la fermeture du service (L1-PAY-01, issue #199,
  // proposition 52). Variantes : parcours 3 « De nouveau disponible » (0 en file sans réseau, 1 réseau revenu, 2 refusé, 3 reçu) et
  // parcours 5 « Fin de journée » (2 en file, 3 refusé). La carte de rappel ouvre la course concernée (étape « enc-suivi »).
  { lot: 'rappel-encaissement', f: '01-disponible-encaissement-en-file', hash: 'p3/dispo-apres', variante: 0 },
  { lot: 'rappel-encaissement', f: '02-disponible-encaissement-refuse', hash: 'p3/dispo-apres', variante: 2 },
  { lot: 'rappel-encaissement', f: '03-disponible-encaissement-en-file-reseau-revenu', hash: 'p3/dispo-apres', variante: 1 },
  { lot: 'rappel-encaissement', f: '04-fermeture-rappel-encaissement-en-file', hash: 'p5/dispo', variante: 2, clics: ['[data-go="km-fin"]'] },
  { lot: 'rappel-encaissement', f: '05-fermeture-rappel-encaissement-refuse', hash: 'p5/dispo', variante: 3, clics: ['[data-go="km-fin"]'] },
  { lot: 'rappel-encaissement', f: '06-course-concernee-encaissement-en-file', hash: 'p3/dispo-apres', horsLigne: true, variante: 0, clics: ['.chf-rappel'] },
  { lot: 'rappel-encaissement', f: '07-course-concernee-encaissement-refuse', hash: 'p3/dispo-apres', variante: 2, clics: ['.chf-rappel'] },
  { lot: 'rappel-encaissement', f: '08-disponible-encaissement-refuse-texte-130', panneauDefile: true, hash: 'p3/dispo-apres', variante: 2, texte: 1.3 },
  { lot: 'rappel-encaissement', f: '09-disponible-encaissement-en-file-texte-130', panneauDefile: true, hash: 'p3/dispo-apres', variante: 0, texte: 1.3 },
  { lot: 'rappel-encaissement', f: '10-fermeture-rappel-encaissement-refuse-texte-130', hash: 'p5/dispo', variante: 3, clics: ['[data-go="km-fin"]'], texte: 1.3 },
  { lot: 'rappel-encaissement', f: '11-disponible-sans-rappel-reference', hash: 'p3/dispo-apres', variante: 3 },
  { lot: 'rappel-encaissement', f: '12-disponible-sans-rappel-texte-130-reference', panneauDefile: true, hash: 'p3/dispo-apres', variante: 3, texte: 1.3 },

  // Signalement resté sans suite parce qu'une course est passée devant (issue #635, proposition 66).
  { lot: 'signalement-perdu', f: '01-non-envoye-course-annulee', hash: 'p1/sig-perdu', sansRouge: true },
  { lot: 'signalement-perdu', f: '02-non-envoye-course-payee', hash: 'p1/sig-perdu-payee', sansRouge: true },
  { lot: 'signalement-perdu', f: '03-non-confirme', hash: 'p1/sig-perdu-doute', sansRouge: true },
  { lot: 'signalement-perdu', f: '04-refuse', hash: 'p1/sig-perdu-refus', sansRouge: true },
  { lot: 'signalement-perdu', f: '05-non-envoye-sans-reseau', hash: 'p1/sig-perdu', horsLigne: true, sansRouge: true },
  { lot: 'signalement-perdu', f: '06-refaire-saisie-vide', hash: 'p1/sig-perdu', clics: ['[data-act="sigRefaire"]'], sansRouge: true },
  { lot: 'signalement-perdu', f: '07-refaire-enregistre', hash: 'p1/sig-reprise-fait', sansRouge: true },
  { lot: 'signalement-perdu', f: '08-option-b-choix-1-sur-course-payee', hash: 'p1/sig-perdu-paye-b', sansRouge: true },
  { lot: 'signalement-perdu', f: '09-option-b-choix-2-sans-reprise', hash: 'p1/sig-perdu-sans-reprise', sansRouge: true },
  { lot: 'signalement-perdu', f: '10-parcours-course-passe-devant', hash: 'p1/c-signaler-an-saisi', clics: ['.pn-bloc .var:has-text("nouvelle course arrive")'], sansRouge: true },
  { lot: 'signalement-perdu', f: '11-parcours-refus-puis-avis', hash: 'p1/c-signaler-an-saisi', clics: ['.pn-bloc .var:has-text("nouvelle course arrive")', '.appareil button[data-go="sig-perdu"]'], sansRouge: true },
  { lot: 'signalement-perdu', f: '12-non-envoye-texte-130', hash: 'p1/sig-perdu', texte: 1.3, sansRouge: true },
  { lot: 'signalement-perdu', f: '13-non-confirme-texte-130', hash: 'p1/sig-perdu-doute', texte: 1.3, sansRouge: true },
  { lot: 'signalement-perdu', f: '14-refuse-texte-130', hash: 'p1/sig-perdu-refus', texte: 1.3, sansRouge: true },
  { lot: 'signalement-perdu', f: '15-non-envoye-sans-reseau-texte-130', hash: 'p1/sig-perdu', horsLigne: true, texte: 1.3, sansRouge: true },
  { lot: 'signalement-perdu', f: '16-non-envoye-course-payee-operateur-texte-130', hash: 'p2/sig-perdu-payee', texte: 1.3, sansRouge: true },
  { lot: 'signalement-perdu', f: '17-option-b-choix-1-sur-course-payee-texte-130', hash: 'p1/sig-perdu-paye-b', texte: 1.3, sansRouge: true },
  { lot: 'signalement-perdu', f: '18-option-b-choix-2-sans-reprise-texte-130', hash: 'p1/sig-perdu-sans-reprise', texte: 1.3, sansRouge: true },
  { lot: 'signalement-perdu', f: '19-refaire-saisie-texte-130', hash: 'p1/sig-reprise-saisi', texte: 1.3, sansRouge: true },
  { lot: 'signalement-perdu', f: '20-refaire-saisie-course-payee', hash: 'p1/sig-perdu-payee', clics: ['[data-act="sigRefaire"]'], saisie: 'Le passager a insulté le chauffeur pendant la course.', sansRouge: true },

  // Signalement d'un passager par le chauffeur (L1-SAF-02, issue #635, proposition 58) : porte d'entrée sur « Course payée » et sur
  // « Disponible » après l'annulation, écran de saisie (vide, saisi, sans réseau), envoi en cours, enregistré, refus 409, 403 et 404,
  // et trois captures à 130 % de taille de texte.
  { lot: 'signalement', f: '01-course-payee-porte-d-entree', hash: 'p1/paye' },
  { lot: 'signalement', f: '02-course-payee-porte-d-entree-sans-reseau', hash: 'p1/paye', horsLigne: true },
  { lot: 'signalement', f: '03-disponible-apres-annulation-porte-d-entree', hash: 'p1/c-annulee' },
  { lot: 'signalement', f: '04-signaler-champ-vide', hash: 'p1/c-signaler' },
  { lot: 'signalement', f: '05-signaler-champ-rempli', hash: 'p1/c-signaler-saisi' },
  { lot: 'signalement', f: '06-signaler-apres-annulation-champ-rempli', hash: 'p1/c-signaler-an-saisi' },
  { lot: 'signalement', f: '07-signaler-sans-reseau', hash: 'p1/c-signaler-saisi', horsLigne: true },
  { lot: 'signalement', f: '08-envoi-en-cours', hash: 'p1/c-signaler-envoi' },
  { lot: 'signalement', f: '09-enregistre-course-payee', hash: 'p1/c-signaler-fait' },
  { lot: 'signalement', f: '10-enregistre-disponible-apres-annulation', hash: 'p1/c-signaler-an-fait' },
  { lot: 'signalement', f: '11-refus-409-statut-non-admis', hash: 'p1/c-signaler-409' },
  { lot: 'signalement', f: '12-refus-403', hash: 'p1/c-signaler-403' },
  { lot: 'signalement', f: '13-refus-404', hash: 'p1/c-signaler-404' },
  { lot: 'signalement', f: '14-parcours-ouverture-saisie-et-envoi', hash: 'p1/paye', clics: ['[data-act="sigOuvrir"]'], envoyer: true, saisie: 'Le passager a insulté le chauffeur pendant la course.' },
  { lot: 'signalement', f: '15-signaler-champ-rempli-texte-130', hash: 'p1/c-signaler-saisi', texte: 1.3 },
  { lot: 'signalement', f: '16-signaler-sans-reseau-texte-130', hash: 'p1/c-signaler-saisi', horsLigne: true, texte: 1.3 },
  { lot: 'signalement', f: '17-course-payee-porte-d-entree-texte-130', hash: 'p1/paye', texte: 1.3 },
  // Course annulée par le passager ou l'opérateur, vue du chauffeur (L1-RID-04, issue #654, proposition 60) : l'écran « Course annulée »
  // et son geste « Je suis disponible », depuis « vers le passager » et « sur place » ; l'annulation apprise après une coupure montre
  // le même écran (code de l'écran comparé, pas de capture de plus). « sansRouge » : aucun rouge de la charte.
  { lot: 'course-annulee', f: '01-annulee-par-le-passager', hash: 'p1/c-annulee-passager', sansRouge: true },
  { lot: 'course-annulee', f: '02-annulee-par-l-operateur', hash: 'p2/c-annulee-operateur', sansRouge: true },
  { lot: 'course-annulee', f: '03-annulee-auteur-non-precise', hash: 'p1/c-annulee-sans-auteur', sansRouge: true },
  { lot: 'course-annulee', f: '04-annulee-par-le-passager-sans-reseau', hash: 'p1/c-annulee-passager', horsLigne: true, sansRouge: true },
  { lot: 'course-annulee', f: '05-parcours-apres-je-suis-disponible', hash: 'p1/c-vers', clics: ['button[data-variante]:has-text("Le passager annule")', 'button[data-go="c-dispo-apres"]'], sansRouge: true },
  { lot: 'course-annulee', f: '06-disponible-existant-sans-reseau-apres-annulation', hash: 'p1/c-dispo-apres', horsLigne: true, sansRouge: true },
  { lot: 'course-annulee', f: '07-nouvelle-proposition-apres-disponible', hash: 'p1/c-dispo-apres', clics: ['[data-evt]'], sansRouge: true },
  { lot: 'course-annulee', f: '08-proposition-recue-sur-l-ecran-d-annulation', hash: 'p1/c-annulee-passager', clics: ['button[data-variante]:has-text("nouvelle proposition arrive")'], sansRouge: true },
  { lot: 'course-annulee', f: '09-attribution-recue-sur-l-ecran-d-annulation', hash: 'p2/c-annulee-operateur', clics: ['button[data-variante]:has-text("attribuée par")'], sansRouge: true },
  { lot: 'course-annulee', f: '10-annulee-par-le-passager-texte-130', hash: 'p1/c-annulee-passager', texte: 1.3, sansRouge: true },
  { lot: 'course-annulee', f: '11-annulee-par-l-operateur-texte-130', hash: 'p2/c-annulee-operateur', texte: 1.3, sansRouge: true },
  { lot: 'course-annulee', f: '12-annulee-auteur-non-precise-texte-130', hash: 'p1/c-annulee-sans-auteur', texte: 1.3, sansRouge: true },
  { lot: 'course-annulee', f: '13-annulee-sans-reseau-texte-130', hash: 'p1/c-annulee-passager', horsLigne: true, texte: 1.3, sansRouge: true },

  // Mise en service du téléphone de test, APK de recette seulement (ADR 0087, issue #641, proposition 61) : saisie de l'identifiant de la fiche,
  // format refusé, préparation de la clé, échec de création de la clé, clé publique et empreinte (identifiant verrouillé), redémarrage,
  // connexion de recette avec sa porte « Identifiant et clé », clé remplacée et connexion refusée tant que l'enrôlement n'est pas fait ; sans réseau ; textes à 130 %.
  { lot: 'mise-en-service', f: '01-saisie-champ-vide', hash: 'p4/ms-saisie' },
  { lot: 'mise-en-service', f: '02-saisie-identifiant-colle', hash: 'p4/ms-saisie-pret' },
  { lot: 'mise-en-service', f: '03-format-refuse', hash: 'p4/ms-saisie-mauvais', clics: ['[data-act="msValider"]'] },
  { lot: 'mise-en-service', f: '04-preparation-de-la-cle', hash: 'p4/ms-prepare' },
  { lot: 'mise-en-service', f: '05-echec-de-creation-de-la-cle', hash: 'p4/ms-echec' },
  { lot: 'mise-en-service', f: '06-cle-creee-empreinte-a-comparer', hash: 'p4/ms-cle' },
  { lot: 'mise-en-service', f: '08-porte-identifiant-et-cle-identifiant-verrouille', hash: 'p4/ms-connexion', clics: ['.ms-porte'] },
  { lot: 'mise-en-service', f: '07-connexion-de-recette-avec-la-porte', hash: 'p4/ms-connexion' },
  { lot: 'mise-en-service', f: '09-connexion-refusee-enrolement-pas-fait', hash: 'p4/ms-refus' },
  { lot: 'mise-en-service', f: '10-saisie-champ-vide-sans-reseau', hash: 'p4/ms-saisie', horsLigne: true },
  { lot: 'mise-en-service', f: '11-cle-creee-sans-reseau', hash: 'p4/ms-cle', horsLigne: true },
  { lot: 'mise-en-service', f: '12-saisie-champ-vide-texte-130', hash: 'p4/ms-saisie', texte: 1.3 },
  { lot: 'mise-en-service', f: '13-format-refuse-texte-130', hash: 'p4/ms-saisie-mauvais', clics: ['[data-act="msValider"]'], texte: 1.3 },
  { lot: 'mise-en-service', f: '14-preparation-de-la-cle-texte-130', hash: 'p4/ms-prepare', texte: 1.3 },
  { lot: 'mise-en-service', f: '15-echec-de-creation-de-la-cle-texte-130', hash: 'p4/ms-echec', texte: 1.3 },
  { lot: 'mise-en-service', f: '16-cle-creee-texte-130', hash: 'p4/ms-cle', texte: 1.3 },
  { lot: 'mise-en-service', f: '17-cle-creee-texte-130-bas-de-zone', hash: 'p4/ms-cle', texte: 1.3, defiler: 'fin' },
  { lot: 'mise-en-service', f: '18-connexion-refusee-texte-130', hash: 'p4/ms-refus', texte: 1.3 },
  { lot: 'mise-en-service', f: '19-cle-remplacee-telephone-a-enroler-de-nouveau', hash: 'p4/ms-cle-perdue' },
  { lot: 'mise-en-service', f: '20-cle-remplacee-texte-130', hash: 'p4/ms-cle-perdue', texte: 1.3 },
  { lot: 'mise-en-service', f: '21-connexion-de-recette-sans-reseau', hash: 'p4/ms-connexion', horsLigne: true },

  // Service de connexion en panne alors que le réseau marche (issue #699, proposition 63). `PANNE` : cas à tester « Le service de connexion est en panne ».
  // Les captures « hors réseau » servent de référence : même carte et même texte, avec le bandeau en plus.
  { lot: 'panne-connexion', f: '01-especes-ouverture-reseau-present', hash: 'p3/encaisser', clics: [PANNE] },
  { lot: 'panne-connexion', f: '02-especes-gardees-reseau-present', hash: 'p3/encaisser', clics: [PANNE, '[data-act="encaisser"]'] },
  { lot: 'panne-connexion', f: '03-especes-gardees-hors-reseau-reference', hash: 'p3/encaisser', horsLigne: true, clics: ['[data-act="encaisser"]'] },
  { lot: 'panne-connexion', f: '04-especes-gardees-reseau-present-texte-200', hash: 'p3/encaisser', clics: [PANNE, '[data-act="encaisser"]'], texte: 2 },
  { lot: 'panne-connexion', f: '05-wave-ouverture-reseau-present', hash: 'p3/paiement', clics: WQR.concat([PANNE]) },
  { lot: 'panne-connexion', f: '06-wave-declaration-gardee-reseau-present', hash: 'p3/paiement', clics: WQR.concat([PANNE, '[data-act="declarerWave"]']) },
  { lot: 'panne-connexion', f: '07-wave-declaration-gardee-hors-reseau-reference', hash: 'p3/paiement', horsLigne: true, clics: WQR.concat(['[data-act="declarerWave"]']) },
  { lot: 'panne-connexion', f: '08-wave-declaration-gardee-reseau-present-texte-200', hash: 'p3/paiement', clics: WQR.concat([PANNE, '[data-act="declarerWave"]']), texte: 2 },
  { lot: 'panne-connexion', f: '09-actions-en-attente-reseau-revenu', hash: 'p3/file', clics: [PANNE_FILE] },
  { lot: 'panne-connexion', f: '10-actions-en-attente-apres-reessayer', hash: 'p3/file', clics: [PANNE_FILE, '[data-act="fileEssai"]'] },
  { lot: 'panne-connexion', f: '11-actions-en-attente-hors-reseau-reference', hash: 'p3/file', horsLigne: true },
  { lot: 'panne-connexion', f: '12-hors-service-service-lu', hash: 'p4/hors-service' },
  { lot: 'panne-connexion', f: '13-service-non-lu-option-b-apres-coupure', hash: 'p4/hs-coupure', horsLigne: true },
  { lot: 'panne-connexion', f: '14-lecture-du-service-en-cours', hash: 'p4/hs-lecture', horsLigne: true },
  { lot: 'panne-connexion', f: '15-lecture-aboutie-reseau-revenu', hash: 'p4/hs-coupure', horsLigne: true, clics: ['[data-evt]', '[data-evt]'] },
  { lot: 'panne-connexion', f: '16-service-non-lu-option-b-texte-130', hash: 'p4/hs-coupure', horsLigne: true, texte: 1.3 },
  { lot: 'panne-connexion', f: '17-service-non-lu-option-b-texte-200', hash: 'p4/hs-coupure', horsLigne: true, texte: 2 },
  { lot: 'panne-connexion', f: '19-hors-service-option-a-apres-coupure', hash: 'p4/hs-coupure', horsLigne: true, variante: 0 },
  { lot: 'panne-connexion', f: '20-hors-service-option-a-texte-200', hash: 'p4/hs-coupure', horsLigne: true, variante: 0, texte: 2 },
  { lot: 'panne-connexion', f: '18-wave-ouverture-reseau-present-texte-130', hash: 'p3/paiement', clics: WQR.concat([PANNE]), texte: 1.3 },
  // « Vers le passager » avec la carte réelle : carte indisponible et course sans point (issue #801)
  { lot: 'course-carte', f: '01-carte-indisponible', hash: 'p1/c-vers-carte-indispo' },
  { lot: 'course-carte', f: '02-carte-indisponible-texte-130', hash: 'p1/c-vers-carte-indispo', texte: 1.3 },
  { lot: 'course-carte', f: '03-carte-indisponible-hors-reseau', hash: 'p1/c-vers-carte-indispo', horsLigne: true },
  { lot: 'course-carte', f: '04-carte-indisponible-hors-reseau-texte-130', hash: 'p1/c-vers-carte-indispo', horsLigne: true, texte: 1.3 },
  { lot: 'course-carte', f: '05-course-sans-point', hash: 'p1/c-vers-sans-point' },
  { lot: 'course-carte', f: '06-course-sans-point-texte-130', hash: 'p1/c-vers-sans-point', texte: 1.3 },
  { lot: 'course-carte', f: '07-course-sans-point-hors-reseau', hash: 'p1/c-vers-sans-point', horsLigne: true },
  // Chauffeur connecté sur l'accueil « Hors service » et confirmation « Ce n'est pas moi » (issue #837, proposition 72) : options A, B, C,
  // sans réseau, nom pas encore lu, textes à 130 %.
  { lot: 'connecte', f: '01-option-a-accueil', hash: 'p4/planning', variante: 3 },
  { lot: 'connecte', f: '02-option-b-accueil', hash: 'p4/planning', variante: 4 },
  { lot: 'connecte', f: '03-option-c-accueil', hash: 'p4/planning', variante: 5 },
  { lot: 'connecte', f: '04-option-a-confirmation', hash: 'p4/planning', variante: 3, clics: CONFIRMER },
  { lot: 'connecte', f: '05-option-b-confirmation', hash: 'p4/planning', variante: 4, clics: CONFIRMER },
  { lot: 'connecte', f: '06-option-c-confirmation', hash: 'p4/planning', variante: 5, clics: CONFIRMER },
  { lot: 'connecte', f: '07-option-b-accueil-sans-reseau', hash: 'p4/planning', horsLigne: true },
  { lot: 'connecte', f: '08-option-b-service-non-lu-sans-reseau', hash: 'p4/hs-coupure', horsLigne: true },
  { lot: 'connecte', f: '09-option-b-confirmation-sans-reseau-action-en-attente', hash: 'p4/pas-moi', variante: 4, clics: ['.pn-bloc .var:has-text("Une action")'] },
  { lot: 'connecte', f: '10-nom-pas-encore-lu', hash: 'p4/planning', horsLigne: true, variante: 7 },
  { lot: 'connecte', f: '11-option-a-accueil-texte-130', hash: 'p4/planning', variante: 3, texte: 1.3 },
  { lot: 'connecte', f: '12-option-b-accueil-texte-130', hash: 'p4/planning', texte: 1.3 },
  { lot: 'connecte', f: '13-option-c-accueil-texte-130', hash: 'p4/planning', variante: 5, texte: 1.3 },
  { lot: 'connecte', f: '14-option-b-prenom-long-accueil-texte-130', hash: 'p4/planning', variante: 6, texte: 1.3 },
  { lot: 'connecte', f: '15-option-b-confirmation-texte-130', hash: 'p4/planning', clics: CONFIRMER, texte: 1.3 },
  { lot: 'connecte', f: '16-option-b-accueil-sans-reseau-texte-130', hash: 'p4/planning', horsLigne: true, texte: 1.3 },
  { lot: 'connecte', f: '17-option-b-confirmation-sans-reseau-action-texte-130', hash: 'p4/pas-moi', clics: ['.pn-bloc .var:has-text("Une action")'], texte: 1.3 },
];

// Luminance relative et rapport de contraste (WCAG 2.1), exécutés dans la page.
function controleDansLaPage({ L, H, texte, indice }) {
  const app = document.querySelector('.appareil.app-chf');
  const boite = app.getBoundingClientRect();
  const lum = ([r, g, b]) => {
    const f = (v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); };
    return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b);
  };
  const lire = (c) => { const m = c.match(/rgba?\(([^)]+)\)/); const p = m[1].split(',').map(Number); return { rgb: p.slice(0, 3), a: p.length > 3 ? p[3] : 1 }; };
  const fond = (el) => {
    for (let n = el; n && n !== document.documentElement; n = n.parentElement) {
      const c = lire(getComputedStyle(n).backgroundColor);
      if (c.a > 0.99) return c.rgb;
    }
    return [255, 255, 255];
  };
  const ratio = (a, b) => { const x = lum(a), y = lum(b); return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05); };
  const pb = [];
  const decrit = (el) => (el.className && typeof el.className === 'string' ? '.' + el.className.split(' ')[0] : el.tagName.toLowerCase()) + ' « ' + (el.textContent || '').trim().slice(0, 28) + ' »';
  // 1. Débordements : tout élément visible doit rester dans le cadre (hors toast, invisible)
  app.querySelectorAll('*').forEach((el) => {
    // Le contenu d'une carte SVG est rogné par son cadre (overflow masqué) : on contrôle le cadre, pas ses tracés
    if (el.closest('.toast') || (el.closest('svg') && el.closest('svg') !== el)) return;
    const r = el.getBoundingClientRect();
    if (!r.width || !r.height) return;
    if (r.left < boite.left - 0.5 || r.right > boite.right + 0.5 || (!texte && (r.top < boite.top - 0.5 || r.bottom > boite.bottom + 0.5))) pb.push('déborde du cadre : ' + decrit(el));
    if ((el.textContent || '').trim() && el.scrollWidth > el.clientWidth + 1 && getComputedStyle(el).display !== 'inline' && !el.closest('svg')) pb.push('texte plus large que sa boîte : ' + decrit(el));
  });
  // Aucune zone ne défile : les actions principales restent visibles (taille de texte par défaut)
  app.querySelectorAll('.chf-bas, .chf-cnx, .chf-pan, .chf-dispo, .chf-corps').forEach((z) => {
    if (!texte && z.scrollHeight > z.clientHeight + 1) pb.push('la zone ' + decrit(z) + ' défile (' + z.scrollHeight + ' > ' + z.clientHeight + ')');
  });
  // Avis « signalement non envoyé » : tout tient sans défilement, à 100 % comme à 130 %
  app.querySelectorAll('.chf-dispo.avec-retour .chf-pan').forEach((z) => {
    if (z.scrollHeight > z.clientHeight + 1 || z.getBoundingClientRect().top < boite.top + 31 || z.getBoundingClientRect().bottom > boite.bottom + 0.5) pb.push('avis de signalement : le panneau dépasse ou défile (' + z.scrollHeight + ' / ' + z.clientHeight + ', haut ' + Math.round(z.getBoundingClientRect().top - boite.top) + ')');
  });
  app.querySelectorAll('.chf-dispo.avec-retour .btn').forEach((b) => { const r = b.getBoundingClientRect(); if (r.bottom > boite.bottom + 0.5 || r.top < boite.top) pb.push('bouton hors écran : ' + decrit(b)); });
  // Indice de défilement : visible exactement quand la zone qui défile a du contenu en dessous (et seulement alors), sans toucher ni lecture
  app.querySelectorAll('.chf-defile').forEach((z) => {
    const ind = z.parentElement.querySelector('.indice-defile');
    const reste = z.scrollTop < z.scrollHeight - z.clientHeight - 1;
    if (!ind) { pb.push('indice de défilement absent'); return; }
    const visible = !ind.hidden && ind.getBoundingClientRect().height > 0;
    if (visible !== reste) pb.push('indice de défilement ' + (visible ? 'visible sans contenu dessous' : 'absent alors qu\'il reste du contenu'));
    if (indice === true && !visible) pb.push('indice de défilement attendu (texte agrandi) mais absent');
    if (indice === false && visible) pb.push('indice de défilement attendu masqué (fin de zone) mais visible');
    if (indice == null && !texte && z.scrollHeight > z.clientHeight + 1) pb.push('la zone .chf-defile défile à la taille de texte par défaut');
    if (visible) {
      const r = ind.getBoundingClientRect(), zr = z.getBoundingClientRect();
      if (Math.abs(r.height - 24) > 0.5 || Math.abs(r.bottom - zr.bottom) > 0.5) pb.push('indice de défilement : 24 dp au pied de la zone attendus');
      if (getComputedStyle(ind).pointerEvents !== 'none' || ind.getAttribute('aria-hidden') !== 'true') pb.push('indice de défilement : doit ignorer le toucher et rester muet pour la lecture d\'écran');
    }
  });
  // 2. Zones tactiles
  const tactiles = [];
  app.querySelectorAll('button, input').forEach((el) => {
    const r = el.getBoundingClientRect();
    const zone = el.closest('label.champ') && el.tagName === 'INPUT' ? el.closest('label.champ').getBoundingClientRect() : r;
    let mini = 48;
    if (el.classList.contains('tres-grand')) mini = 96;
    else if (el.classList.contains('tab-btn')) mini = 72;
    else if (el.tagName === 'INPUT' || el.classList.contains('tab-btn2') || el.closest('.chf-clavier') || el.classList.contains('ctl')) mini = 64;
    tactiles.push(decrit(el) + ' : ' + Math.round(zone.width) + ' × ' + Math.round(zone.height) + ' (mini ' + mini + ')');
    if (zone.height < mini - 0.5 || zone.width < 48 - 0.5) pb.push('zone tactile trop petite : ' + decrit(el) + ' ' + Math.round(zone.width) + ' × ' + Math.round(zone.height));
  });
  // Espace d'au moins 8 dp entre deux boutons, et aucun chevauchement
  // Fenêtre de confirmation ouverte : les boutons de l'écran voilé ne sont pas comparés à ceux de la fenêtre
  const boutons = Array.from((app.querySelector('.chf-dlg') || app).querySelectorAll('button')).filter((b) => b.getBoundingClientRect().width);
  // Taille de texte agrandie : un bouton coupé par sa zone qui défile n'est compté que pour sa partie visible
  const visible = (el) => {
    const r = el.getBoundingClientRect();
    let h = { top: r.top, bottom: r.bottom, left: r.left, right: r.right };
    if (!texte) return h;
    for (let n = el.parentElement; n && n !== app; n = n.parentElement) {
      const oy = getComputedStyle(n).overflowY;
      if (oy === 'auto' || oy === 'scroll') { const z = n.getBoundingClientRect(); h = { top: Math.max(h.top, z.top), bottom: Math.min(h.bottom, z.bottom), left: h.left, right: h.right }; }
    }
    return h;
  };
  for (let i = 0; i < boutons.length; i++) {
    for (let j = i + 1; j < boutons.length; j++) {
      const a = visible(boutons[i]), b = visible(boutons[j]);
      if (a.bottom <= a.top || b.bottom <= b.top) continue;
      const ecartX = Math.max(b.left - a.right, a.left - b.right), ecartY = Math.max(b.top - a.bottom, a.top - b.bottom);
      if (Math.max(ecartX, ecartY) < 8 - 0.5) pb.push('boutons trop proches (' + Math.round(Math.max(ecartX, ecartY)) + ' dp) : ' + decrit(boutons[i]) + ' / ' + decrit(boutons[j]));
    }
  }
  // 3. Contrastes : chaque nœud de texte visible
  const contrastes = {};
  const w = document.createTreeWalker(app, NodeFilter.SHOW_TEXT);
  for (let n = w.nextNode(); n; n = w.nextNode()) {
    if (!n.nodeValue.trim()) continue;
    const el = n.parentElement;
    if (el.closest('.toast')) continue;
    const r = el.getBoundingClientRect(); if (!r.width || !r.height) continue;
    const cs = getComputedStyle(el);
    const c = lire(cs.color); let f = fond(el);
    const rr = ratio(c.rgb, f);
    const px = parseFloat(cs.fontSize), gras = parseInt(cs.fontWeight, 10) >= 700;
    const seuil = px >= 24 || (px >= 18.66 && gras) ? 3 : 4.5;
    const cle = cs.color + ' sur rgb(' + f.join(', ') + ')';
    contrastes[cle] = Math.round(rr * 100) / 100;
    if (rr < seuil) pb.push('contraste insuffisant ' + rr.toFixed(2) + ' (seuil ' + seuil + ') : ' + decrit(el));
  }
  const rect = (sel) => { const e = app.querySelector(sel); if (!e) return null; const r = e.getBoundingClientRect(); return { bas: Math.round(r.bottom - boite.top), haut: Math.round(r.top - boite.top) }; };
  return { cadre: [Math.round(boite.width), Math.round(boite.height)], pb, tactiles, contrastes, bouton: rect('.btn-p'), aide: rect('.chf-kc .aide') };
}

(async () => {
  const sortie = process.argv[2];
  if (!sortie) { console.error('usage : node docs/design/apercus/capturer-chauffeur.js <dossier de sortie> [--sans-outfit]'); process.exit(2); }
  const sansOutfit = process.argv.includes('--sans-outfit');
  const lotArg = (process.argv.find((a) => a.startsWith('--lot=')) || '--lot=tout').slice(6);
  const aJouer = CAPTURES.filter((c) => lotArg === 'tout' || c.lot === lotArg);
  if (!aJouer.length) { console.error('lot inconnu : ' + lotArg); process.exit(2); }
  fs.mkdirSync(sortie, { recursive: true });
  const navigateur = await chromium.launch({ args: ['--allow-file-access-from-files'] });
  const page = await navigateur.newPage({ viewport: { width: 1700, height: 1000 }, deviceScaleFactor: 2, locale: 'fr-FR', timezoneId: 'Africa/Dakar' });
  const erreurs = [];
  page.on('console', (m) => { if (m.type() === 'error' || m.type() === 'warning') erreurs.push(m.text()); });
  page.on('pageerror', (e) => erreurs.push(String(e)));
  page.on('requestfailed', (r) => erreurs.push('requête échouée : ' + r.url()));

  let echecs = 0;
  const rapport = [];
  for (const cap of aJouer) {
    for (const lang of ['fr']) {
      await page.goto(PROTOTYPE + '#' + cap.hash);
      await page.reload();
      await page.waitForSelector('.appareil');
      if (!sansOutfit) {
        await page.addStyleTag({ content: "@font-face { font-family: 'Outfit'; font-weight: 100 900; src: url('" + POLICE + "') format('woff2'); }" });
        await page.evaluate(() => document.fonts.ready);
      }
      // Pas d'ombre ni de cadre autour de l'écran : on capture les 360 × 800 dp du téléphone
      // La barre de temps restant de la course proposée est figée à mi-course : l'animation de démonstration finit à zéro
      await page.addStyleTag({ content: '.appareil.app-chf { box-shadow: none !important; border-radius: 0 !important; } .echelle { transform: none !important; } .minuteur-barre { animation: none !important; width: 62% !important; }' });
      if (cap.horsLigne) await page.click('[data-net]');
      if (cap.variante != null) await page.click('.pn-bloc .var >> nth=' + cap.variante);
      for (const sel of cap.clics || []) await page.click(sel);
      // Signalement : saisie du texte au clavier dans le champ, puis envoi (la mise à jour du bouton passe par l'événement de saisie)
      if (cap.saisie) await page.fill('[data-sig]', cap.saisie);
      if (cap.envoyer) await page.click('[data-sig-ok]');
      await page.waitForSelector('.appareil.app-chf');
      if (cap.texte) {
        // Taille de texte à N × : chaque élément qui porte du texte voit sa taille multipliée (les boîtes de hauteur fixe restent)
        await page.evaluate((k) => {
          const app = document.querySelector('.appareil.app-chf');
          // Texte agrandi : classe lue par le style (les compteurs se replient sous l'avis « signalement non envoyé », comme dans la maquette)
          app.classList.add('texte-grand');
          // Annulation : au-delà de 130 %, la raison passe dans la zone qui défile, sous le compteur, comme dans l'app (seuls les boutons restent fixés)
          const raison = app.querySelector('.chf-ann .chf-fixe .chf-raison');
          if (raison && k > 1.3) app.querySelector('.chf-ann .chf-defile').appendChild(raison);
          const els = Array.from(app.querySelectorAll('.chf-pan *, .chf-corps *, .chf-rec .chf-actions *, .chf-def .chf-actions *, .chf-dlg *')).filter((e) => !e.closest('svg') && Array.from(e.childNodes).some((n) => n.nodeType === 3 && n.textContent.trim()));
          const tailles = els.map((e) => parseFloat(getComputedStyle(e).fontSize));
          els.forEach((e, i) => { e.style.fontSize = (tailles[i] * k) + 'px'; });
          // Mise en service : le champ de l'identifiant, même vide (son indication de saisie), suit la taille de texte
          app.querySelectorAll('.ms-champ textarea').forEach((t) => { t.style.fontSize = (15.5 * k) + 'px'; });
        }, cap.texte);
        // « panneauDefile » : sur « Disponible », le panneau noir prend la hauteur restante et défile (la carte disparaît), comme l'app à grande taille de texte
        if (cap.panneauDefile) await page.addStyleTag({ content: '.appareil.app-chf .chf-dispo .chf-pan { flex: 0 1 auto !important; min-height: 0; margin-top: 0 !important; border-radius: 0 !important; } .appareil.app-chf .chf-dispo .chf-pan > * { flex: none !important; } .appareil.app-chf .chf-dispo .chf-carte { min-height: 0 !important; flex: 0 1 0px !important; }' });
        await page.addStyleTag({ content: '.appareil.app-chf .chf-corps, .appareil.app-chf .chf-pan { overflow-y: auto !important; } .appareil.app-chf .chf-pan * { overflow-wrap: anywhere; min-width: 0; } .appareil.app-chf .chf-pan .compteurs { grid-template-columns: 1fr !important; } .appareil.app-chf .chf-pan .paie-montant b { font-size: 56px !important; overflow-wrap: normal; } .appareil.app-chf .chf-ann .tab-btn { height: auto !important; min-height: 72px; padding-top: 10px; padding-bottom: 10px; line-height: 1.15; } .appareil.app-chf .chf-ann .tab-btn2 { height: auto !important; min-height: 64px; padding-top: 10px; padding-bottom: 10px; line-height: 1.15; } .appareil.app-chf .chf-dispo:has(.chf-ann) .chf-carte { min-height: 0 !important; } .appareil.app-chf .chf-pan.chf-ann { margin-top: 0 !important; } .appareil.app-chf .chf-ann .champ.ann { min-height: 0; } .appareil.app-chf .chf-ann .champ.ann textarea { height: 160px !important; line-height: 1.25; } .appareil.app-chf .chf-rec .tab-btn { height: auto !important; min-height: 72px; padding-top: 10px; padding-bottom: 10px; line-height: 1.15; } .appareil.app-chf .chf-rec .tab-btn2 { height: auto !important; min-height: 64px; padding-top: 10px; padding-bottom: 10px; line-height: 1.15; } .appareil.app-chf .chf-rec .ms-champ textarea { height: 100px !important; line-height: 1.3; } .appareil.app-chf .chf-rec .ms-champ.ms-err textarea { height: 94px !important; }' });
      }
      // « defiler: champ » : le champ du motif est amené en haut de la zone, l'indice reste visible sous lui (reste : compteur, raison)
      if (cap.defiler === 'champ') await page.evaluate(() => { document.querySelectorAll('.appareil.app-chf .chf-defile').forEach((z) => { const c = z.querySelector('.champ.ann'); z.scrollTop += c.getBoundingClientRect().top - z.getBoundingClientRect().top - 40; }); });
      if (cap.defiler === 'fin') await page.evaluate(() => { document.querySelectorAll('.appareil.app-chf .chf-defile').forEach((z) => { z.scrollTop = z.scrollHeight; }); });
      if (cap.focus) await page.focus(cap.focus);
      await page.mouse.move(0, 0); // pas de survol : la couleur du bouton reste celle de la charte
      await page.waitForTimeout(250);
      const el = page.locator('.appareil.app-chf');
      const res = await page.evaluate(controleDansLaPage, { L, H, texte: !!cap.texte, indice: cap.indice });
      if (cap.sansRouge) {
        // Le rouge (#B42318) et son fond clair (#FCE9E7) sont réservés à l'alerte : aucun élément de l'écran ne les emploie
        const rouges = await page.evaluate(() => {
          const app = document.querySelector('.appareil.app-chf'); const trouve = [];
          app.querySelectorAll('*').forEach((el) => { const cs = getComputedStyle(el); [cs.color, cs.backgroundColor, cs.borderTopColor, cs.fill, cs.boxShadow].forEach((v) => { if (/rgb\(180, 35, 24\)|rgb\(252, 233, 231\)/.test(v || '')) trouve.push(el.className || el.tagName); }); });
          return trouve;
        });
        rouges.forEach((r) => res.pb.push('rouge utilisé hors alerte : ' + r));
      }
      const nom = cap.f + '-' + lang + '.png';
      await el.screenshot({ path: path.join(sortie, nom), animations: 'disabled' });
      const ok = res.cadre[0] === L && res.cadre[1] === H && res.pb.length === 0;
      if (!ok) echecs++;
      rapport.push({ nom, ok, res });
      console.log((ok ? 'OK    ' : 'ECHEC ') + nom + '  cadre ' + res.cadre.join(' × ') + (res.bouton ? '  bouton bas=' + res.bouton.bas : '') + (res.aide ? '  aide bas=' + res.aide.bas : ''));
      res.pb.forEach((p) => console.log('      - ' + p));
    }
  }
  // Synthèse : contraste le plus faible de tous les textes visibles, toutes captures confondues
  let pire = null;
  rapport.forEach((r) => Object.entries(r.res.contrastes).forEach(([k, v]) => { if (!pire || v < pire.v) pire = { v, k, f: r.nom }; }));
  if (pire) console.log('Contraste le plus faible : ' + pire.v + ' (' + pire.k + ') dans ' + pire.f);
  // FIDJU_DETAIL=1 : liste de tous les couples texte / fond rencontrés, du plus faible au plus fort contraste
  if (process.env.FIDJU_DETAIL) {
    const couples = {};
    rapport.forEach((r) => Object.entries(r.res.contrastes).forEach(([k, v]) => { couples[k] = v; }));
    Object.entries(couples).sort((x, y) => x[1] - y[1]).forEach(([k, v]) => console.log(v.toFixed(2) + '  ' + k));
  }
  await navigateur.close();
  if (erreurs.length) { console.error('Erreurs dans la console du prototype :\n' + erreurs.join('\n')); process.exit(1); }
  if (echecs) { console.error(echecs + ' capture(s) en échec'); process.exit(1); }
})();
