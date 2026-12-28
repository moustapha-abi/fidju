/* FIDJU — prototype : codes promotionnels (L1-PRC-02, issue #818, proposition 74).
   App passager : variantes ajoutées au parcours 1 (écran « Prix et paiement »). Back-office : parcours 13, administrateur seul.
   Écrans dans ecrans-codes-promo.js, textes dans i18n.js. Données fictives. */
(function () {
  var p1 = window.PARCOURS.filter(function (p) { return p.id === 'p1'; })[0];

  /* État du bloc « code » : chaque variante repose le sien, pour s'ouvrir seule par son adresse */
  function etat(plus) {
    return function (d) {
      var base = { visiteur: false, promoPlace: 'A', promo: null, promoSaisie: true, promoValeur: 'BIENVENUE', promoErreur: null, promoAvis: null, promoVerif: false, promoRefusCmd: false, promoPrixMaj: false }, k;
      for (k in base) d[k] = base[k];
      for (k in plus) d[k] = plus[k];
    };
  }
  function e(titre, note, set, plus) {
    var o = { app: 'tel', ecran: 'p_prix', ref: 2, titre: titre, heure: '10:24', note: note, set: etat(set) }, k;
    for (k in plus) o[k] = plus[k];
    return o;
  }

  /* Vérification simulée d'un code, comme le ferait le cœur. Les codes reconnus sont des exemples fictifs */
  window.PROMO_VERIFIER = function (d, code) {
    if (code === 'BIENVENUE') { d.promo = code; d.promoSaisie = false; }
    else d.promoAvis = { 'DEMO-EPUISE': 'epuise', 'DEMO-DEJA': 'deja' }[code] || 'invalide';
  };

  /* Après la connexion. Au clic (depuis un écran « visiteur ») : le code saisi est gardé puis vérifié.
     Ouverte seule par son adresse : valeurs d'exemple */
  var exemple = etat({ promo: 'BIENVENUE', promoSaisie: false, promoPrixMaj: true });
  function apresConnexion(d) {
    if (!d.visiteur) return exemple(d);
    /* Choix B et C : rien n'a été saisi avant la connexion */
    var code = d.promoPlace === 'A' ? String(d.promoValeur || '').trim().toUpperCase() : '';
    etat({ promoPlace: d.promoPlace, promoSaisie: d.promoPlace !== 'C', promoValeur: code })(d);
    if (!code) return;
    if (window.FIDJU && !window.FIDJU.etat.online) d.promoErreur = 'p.prix.promoHl';
    else window.PROMO_VERIFIER(d, code);
    d.promoPrixMaj = !!d.promo;
  }

  /* L'écran principal ne garde rien des variantes « visiteur », « vérification » et « refus à la commande » */
  p1.etapes.prix.set = function (d) { d.visiteur = false; d.promoVerif = false; d.promoRefusCmd = false; d.promoPrixMaj = false; d.promoAvis = null; };

  p1.etapes.prix.variantes = p1.etapes.prix.variantes.concat([
    { label: 'Code : visiteur sans compte', go: 'promo-visiteur', aide: 'ADR 0063, décision 9 : refus et invitation à se connecter.' },
    { label: 'Code : vérification en cours', go: 'promo-verif' },
    { label: 'Code : épuisé', go: 'promo-epuise', erreur: true },
    { label: 'Code : déjà utilisé', go: 'promo-deja', erreur: true },
    { label: 'Code : non vérifié (pas de réponse)', go: 'promo-erreur', erreur: true },
    { label: 'Code : sans réseau', go: 'promo-hl', net: false, erreur: true },
    { label: 'Code : refusé au moment de commander', go: 'promo-refus-commande', erreur: true },
    { label: 'Code : motifs détaillés (choix B)', go: 'promo-inconnu', erreur: true },
    { label: 'Code : course gratuite (non tranché)', go: 'promo-gratuit' }
  ]);

  var p1e = p1.etapes;
  p1e['promo-visiteur'] = e('Visiteur sans compte : code refusé', 'Choix A (recommandé) : le champ est proposé avant la connexion. « Appliquer » n\'envoie rien au cœur (le contrat refuse un code sans compte) : l\'app invite à se connecter. La commande reste possible.', { visiteur: true, promoAvis: 'visiteur' },
    { evt: { label: 'Le passager touche « Se connecter » et saisit son code SMS (L1-ACC-01)', go: 'promo-apres-connexion' },
      variantes: [{ label: 'Avant d\'appliquer', go: 'promo-visiteur-saisie' }, { label: 'Choix B : invitation sans champ', go: 'promo-visiteur-b' }, { label: 'Choix C : aucune ligne avant la connexion', go: 'promo-visiteur-c' }] });
  p1e['promo-visiteur-saisie'] = e('Visiteur sans compte : saisie', 'Même champ que pour un passager connecté.', { visiteur: true });
  p1e['promo-visiteur-b'] = e('Choix B : invitation sans champ', 'La ligne ouvre directement l\'invitation : rien n\'est saisi avant la connexion. Écart avec le critère « quand il saisit un code ».', { visiteur: true, promoPlace: 'B' });
  p1e['promo-visiteur-c'] = e('Choix C : aucune ligne avant la connexion', 'Le code n\'apparaît qu\'après la connexion. Écart avec le critère « quand il saisit un code ».', { visiteur: true, promoPlace: 'C', promoSaisie: false });
  p1e['promo-apres-connexion'] = e('Après la connexion : code vérifié', 'L\'app redemande le prix avec le compte et le code gardé à l\'écran : réduction si le code est accepté, sinon le refus correspondant. Rien n\'est commandé sans un nouvel appui sur « Commander ».', {});
  p1e['promo-apres-connexion'].set = apresConnexion;
  p1e['promo-verif'] = e('Vérification du code', 'L\'app attend la réponse du cœur ; « Commander » est inactif pendant ce temps.', { promoVerif: true },
    { evt: { label: 'Le cœur accepte le code', go: 'promo-ok' } });
  p1e['promo-ok'] = e('Code valide', 'Réduction et montant dû affichés avant la commande (critère de la story). Le prix annoncé reste 500 FCFA.', { promo: 'BIENVENUE', promoSaisie: false });
  p1e['promo-invalide'] = e('Code non valable (inconnu, expiré ou hors période)', 'Choix A (recommandé) : le contrat renvoie un seul code d\'erreur (PROMO_CODE_INVALID) pour ces trois cas.', { promoValeur: 'FIDJU2025', promoAvis: 'invalide' });
  p1e['promo-inconnu'] = e('Choix B : code inconnu', 'Demande une évolution du contrat : trois motifs distincts au lieu d\'un.', { promoValeur: 'DEMO-ABSENT', promoAvis: 'inconnu' },
    { variantes: [{ label: 'Expiré', go: 'promo-expire', erreur: true }, { label: 'Pas encore valable', go: 'promo-pas-encore', erreur: true }, { label: 'Retour au choix A', go: 'promo-invalide' }] });
  p1e['promo-expire'] = e('Choix B : code expiré', 'Demande une évolution du contrat.', { promoValeur: 'DEMO-RENTREE', promoAvis: 'expire' });
  p1e['promo-pas-encore'] = e('Choix B : code pas encore valable', 'Demande une évolution du contrat.', { promoValeur: 'DEMO-MARCHE', promoAvis: 'pasencore' });
  p1e['promo-epuise'] = e('Code épuisé', 'PROMO_CODE_EXHAUSTED. La commande reste possible sans réduction.', { promoValeur: 'DEMO-EPUISE', promoAvis: 'epuise' });
  p1e['promo-deja'] = e('Code déjà utilisé par ce passager', 'PROMO_CODE_PASSENGER_LIMIT_REACHED. La commande reste possible sans réduction.', { promoValeur: 'DEMO-DEJA', promoAvis: 'deja' });
  p1e['promo-erreur'] = e('Code non vérifié : pas de réponse', 'Aucune réduction affichée. « Appliquer » renvoie la demande ; la commande reste possible au prix du tarif.', { promoAvis: 'injoignable' });
  p1e['promo-hl'] = e('Code sans réseau', 'Code non vérifié, aucune réduction. La commande attend le réseau (L1-RID-01). Couper le réseau si l\'écran s\'ouvre par son adresse.', { promoErreur: 'p.prix.promoHl' },
    { hl: 'Sans réseau : le code ne peut pas être vérifié et la commande est impossible.' });
  p1e['promo-refus-commande'] = e('Code refusé au moment de commander', 'Dernier usage pris entre l\'affichage du prix et « Commander » : aucune course n\'est créée ; le passager voit le nouveau montant et décide.', { promoSaisie: false, promoRefusCmd: true });
  p1e['promo-gratuit'] = { app: 'tel', ecran: 'p_promo_gratuit', ref: 2, titre: 'Course gratuite (non tranché)', heure: '10:24', set: etat({ promo: null, promoSaisie: false }),
    note: 'Choix ouvert : une réduction égale au prix est-elle permise ? Le contrat la permet (course payée sans paiement) ; la story ne l\'a pas tranché.' };

  /* ---------- Back-office : parcours 13 ---------- */

  var VIERGE = { prListe: null, prFiltre: 'tous', prRech: '', prCode: 'BIENVENUE', prOnglet: 'usages', prUsages: null, prNotice: null, prf: null, prErr: null, prRefus: null, prEnvoi: false, prMaj: null, prJournal: null };
  var SAISIE = { code: 'DEMO-FETE', lib: 'Exemple : fête', type: 'montant', val: '100', debut: '01/11/2026 00:00', fin: '', total: '50', parp: '1', actif: true };
  function copie(o) { var r = {}, k; for (k in o) r[k] = o[k]; return r; }
  function bo(plus) {
    return function (d) {
      var k;
      for (k in VIERGE) d[k] = VIERGE[k];
      for (k in plus) d[k] = typeof plus[k] === 'object' && plus[k] ? copie(plus[k]) : plus[k];
    };
  }
  /* Retour à la liste dans un parcours : la vue repart de zéro, les codes créés ou changés et le journal restent */
  function vueListe(d) {
    var maj = d.prMaj, journal = d.prJournal;
    bo({})(d);
    d.prMaj = maj; d.prJournal = journal;
  }
  var MODIF = { code: 'BIENVENUE', lib: 'Exemple : lancement', type: 'montant', val: '100', debut: '01/10/2026 00:00', fin: '31/12/2026 00:00', total: '50', parp: '1' };
  function b(ecran, titre, note, set, plus) {
    var o = { app: 'bo', ecran: ecran, titre: titre, heure: '10:24', note: note }, k;
    if (set) o.set = set;
    for (k in plus) o[k] = plus[k];
    return o;
  }

  /* Activation et désactivation : le cœur les journalise comme une modification. Aucune ligne si l'état ne change pas */
  function changerEtat(d, code, actif) {
    d.prCode = code;
    if (window.PR_LE_CODE(d).actif === actif) return;
    var maj = d.prMaj || {}; maj[code] = maj[code] || {}; maj[code].actif = actif; d.prMaj = maj;
    function etatCle(v) { return v ? 'bo.pr.actif' : 'bo.pr.inactif'; }
    d.prJournal = [{ code: code, le: '23/10/2026 · 10:24', qui: 'Administrateur démo', champ: 'bo.pr.champ.etat', avant: etatCle(!actif), apres: etatCle(actif), traduire: true }].concat(d.prJournal || []);
  }

  window.PARCOURS.push({
    id: 'p13', num: 13, titre: 'Codes promotionnels', acteur: 'Administrateur', appareils: ['bo'],
    resume: 'L’administrateur liste les codes, en crée un, le consulte avec ses usages et son journal, le modifie puis le désactive. Rubrique réservée à l’administrateur.',
    erreurs: ['Liste vide ou en échec', 'Code déjà utilisé', 'Saisie refusée', 'Erreur et réponse non reçue', 'Réduction d’un code déjà utilisé', 'Autre rôle : refus'],
    init: function () { var d = {}; bo({})(d); return d; },
    chemin: ['prl-liste', 'prl-creation', 'prl-envoi', 'prl-cree', 'prl-detail', 'prl-journal', 'prl-modif', 'prl-desactiver', 'prl-desactive'],
    etapes: {
      'prl-liste': b('bo_promo_liste', 'Liste des codes', 'Actif ou non, période, usages consommés sur le total. Un usage libéré par une annulation ne compte pas.', vueListe,
        { variantes: [{ label: 'Liste vide', go: 'prl-vide' }, { label: 'Chargement', go: 'prl-chargement' }, { label: 'Erreur du serveur', go: 'prl-erreur', erreur: true }, { label: 'Recherche sans résultat', go: 'prl-aucun' }, { label: 'Rôle opérateur : refus', go: 'prl-refus', erreur: true }] }),
      'prl-creation': b('bo_promo_creation', 'Créer un code', 'Touchez « Créer le code » : les champs sont contrôlés. Aucune valeur n\'est proposée par défaut dans l\'application ; ici la saisie d\'exemple est prête.', function (d) { if (!d.prf) { d.prf = copie(SAISIE); d.prErr = null; d.prRefus = null; d.prEnvoi = false; } },
        { variantes: [{ label: 'Volet vide', go: 'prl-creation-vide' }, { label: 'Saisies refusées', go: 'prl-invalide', erreur: true }, { label: 'Code déjà utilisé', go: 'prl-existe', erreur: true }, { label: 'Pourcentage à 100', go: 'prl-pourcent' }] }),
      'prl-envoi': b('bo_promo_creation', 'Envoi en cours', 'La demande porte une clé d\'idempotence : un renvoi ne crée pas un second code.', function (d) { if (!d.prf) d.prf = copie(SAISIE); d.prEnvoi = true; d.prRefus = null; },
        { evt: { label: 'Le serveur accepte', go: 'prl-cree' }, variantes: [{ label: 'Erreur du serveur', go: 'prl-serveur', erreur: true }, { label: 'Réponse non reçue', go: 'prl-incertain', erreur: true }, { label: 'Code déjà utilisé', go: 'prl-existe', erreur: true }] }),
      'prl-cree': b('bo_promo_detail', 'Code créé', 'La page du code s\'ouvre, sans usage.', function (d) { var code = d.prf ? d.prf.code.toUpperCase() : SAISIE.code; var p = d.prf || SAISIE; var maj = d.prMaj || {}; maj[code] = { lib: p.lib || null, type: p.type, val: +p.val, debut: p.debut, fin: p.fin || null, total: p.total ? +p.total : null, parp: p.parp ? +p.parp : null, actif: p.actif !== false }; d.prCode = code; d.prMaj = maj; d.prNotice = 'cree'; d.prOnglet = 'usages'; d.prEnvoi = false; d.prf = null; d.prErr = null; d.prRefus = null; }),
      'prl-detail': b('bo_promo_detail', 'Détail et usages', 'Résumé du code et usages : code, passager au numéro masqué, course, réduction, état.', function (d) { if (!d.prCode) d.prCode = 'BIENVENUE'; d.prOnglet = 'usages'; d.prUsages = null; d.prNotice = null; d.prf = null; d.prErr = null; d.prRefus = null; d.prEnvoi = false; },
        { variantes: [{ label: 'Code sans usage', go: 'prl-sans-usage' }, { label: 'Usages en échec', go: 'prl-usages-erreur', erreur: true }] }),
      'prl-journal': b('bo_promo_detail', 'Journal des modifications', 'Qui, quand, avant, après. Le contrat 3.29.0 n\'a pas encore de route pour lire ce journal (question à l\'architecte).', function (d) { if (!d.prCode) d.prCode = 'BIENVENUE'; d.prOnglet = 'journal'; d.prNotice = null; d.prf = null; }),
      'prl-modif': b('bo_promo_modif', 'Modifier un code', 'Le code et le type ne se modifient pas (contrat). La réduction est verrouillée après le premier usage.', function (d) { if (!d.prCode) d.prCode = 'BIENVENUE'; if (!d.prf) window.ACTS_EXT.prModifier(null, d); d.prNotice = null; d.prErr = null; d.prRefus = null; d.prEnvoi = false; },
        { variantes: [{ label: 'Code jamais utilisé : réduction modifiable', go: 'prl-modif-neuf' }, { label: 'Refus : utilisé entre-temps', go: 'prl-non-modifiable', erreur: true }, { label: 'Erreur du serveur', go: 'prl-modif-serveur', erreur: true }, { label: 'Réponse non reçue', go: 'prl-modif-incertain', erreur: true }] }),
      'prl-modifie': b('bo_promo_detail', 'Modification enregistrée', 'La modification s\'ajoute au journal.', function (d) { d.prNotice = 'modifie'; d.prOnglet = 'journal'; d.prf = null; d.prErr = null; d.prRefus = null; }),
      'prl-desactiver': b('bo_promo_desactiver', 'Désactiver un code', 'Confirmation : les courses déjà créées gardent leur réduction.', function (d) { if (!d.prCode) d.prCode = 'BIENVENUE'; d.prNotice = null; d.prRefus = null; d.prEnvoi = false; d.prf = null; }),
      'prl-desactive': b('bo_promo_detail', 'Code désactivé', 'Le bouton devient « Activer ».', function (d) { changerEtat(d, d.prCode || 'BIENVENUE', false); d.prNotice = 'desactive'; d.prOnglet = 'usages'; }),

      'prl-vide': b('bo_promo_liste', 'Liste vide', 'Aucun code : la seule suite est d\'en créer un.', bo({ prListe: 'vide' })),
      'prl-chargement': b('bo_promo_liste', 'Chargement', '', bo({ prListe: 'chargement' })),
      'prl-erreur': b('bo_promo_liste', 'Liste en échec', '', bo({ prListe: 'erreur' })),
      'prl-aucun': b('bo_promo_liste', 'Recherche sans résultat', 'La recherche porte sur le code exact (contrat).', bo({ prRech: 'DEMO-ABSENT' })),
      'prl-refus': b('bo_promo_refus', 'Accès refusé', 'Tout autre rôle que l\'administrateur : l\'entrée n\'est pas au menu, et l\'adresse directe reçoit un refus (ADR 0063, décision 6).', bo({})),
      'prl-creation-vide': b('bo_promo_creation', 'Volet vide', '', bo({ prf: { code: '', lib: '', type: 'montant', val: '', debut: '', fin: '', total: '', parp: '', actif: true } })),
      'prl-invalide': b('bo_promo_creation', 'Saisies refusées', 'Contrôles de forme tirés du contrat ; le serveur fait foi.', bo({ prf: { code: 'DEMO FÊTE', lib: '', type: 'pourcent', val: '120', debut: '01/11/2026 00:00', fin: '31/10/2026 00:00', total: '0', parp: '', actif: true }, prErr: { code: 'bo.pr.err.codeForme', val: 'bo.pr.err.pourcent', fin: 'bo.pr.err.ordre', total: 'bo.pr.err.entier' } })),
      'prl-existe': b('bo_promo_creation', 'Code déjà utilisé', '409 PROMO_CODE_ALREADY_EXISTS : la saisie est gardée.', bo({ prf: { code: 'BIENVENUE', lib: '', type: 'montant', val: '100', debut: '01/11/2026 00:00', fin: '', total: '50', parp: '1', actif: true }, prRefus: 'existe' })),
      'prl-pourcent': b('bo_promo_creation', 'Réduction qui couvre le prix', 'Course gratuite : non tranché.', bo({ prf: { code: 'DEMO-GRATUIT', lib: '', type: 'pourcent', val: '100', debut: '01/11/2026 00:00', fin: '', total: '10', parp: '1', actif: true } })),
      'prl-serveur': b('bo_promo_creation', 'Erreur du serveur', '', bo({ prf: SAISIE, prRefus: 'serveur' })),
      'prl-incertain': b('bo_promo_creation', 'Réponse non reçue', 'Renvoi avec la même clé d\'idempotence.', bo({ prf: SAISIE, prRefus: 'incertain' })),
      'prl-sans-usage': b('bo_promo_detail', 'Code sans usage', '', bo({ prCode: 'DEMO-MARCHE' })),
      'prl-usages-erreur': b('bo_promo_detail', 'Usages en échec', '', bo({ prUsages: 'erreur' })),
      'prl-modif-neuf': b('bo_promo_modif', 'Modifier un code jamais utilisé', '', bo({ prCode: 'DEMO-MARCHE', prf: { code: 'DEMO-MARCHE', lib: 'Exemple : partenaire', type: 'pourcent', val: '20', debut: '15/11/2026 00:00', fin: '', total: '', parp: '2' } })),
      'prl-non-modifiable': b('bo_promo_modif', 'Refus : réduction d\'un code déjà utilisé', '409 PROMO_CODE_NOT_EDITABLE.', bo({ prf: MODIF, prRefus: 'nonmodifiable' })),
      'prl-modif-serveur': b('bo_promo_modif', 'Erreur du serveur', '', bo({ prf: MODIF, prRefus: 'serveur' })),
      'prl-modif-incertain': b('bo_promo_modif', 'Réponse non reçue', '', bo({ prf: MODIF, prRefus: 'incertain' }))
    }
  });

  /* ---------- Actions du back-office ---------- */

  window.ACTS_EXT = window.ACTS_EXT || {};
  var A = window.ACTS_EXT;
  A.prNouveau = function (v, d) { d.prf = { code: '', lib: '', type: 'montant', val: '', debut: '', fin: '', total: '', parp: '', actif: true }; d.prErr = null; d.prRefus = null; d.prEnvoi = false; return 'prl-creation'; };
  A.prFiltre = function (v, d) { d.prFiltre = v; d.prRech = ''; return false; };
  A.prChercher = function (v, d) { d.prRech = (document.getElementById('pr-rech').value || '').trim().toUpperCase(); return false; };
  A.prEffacer = function (v, d) { d.prRech = ''; d.prFiltre = 'tous'; return 'prl-liste'; };
  A.prRelire = function (v, d) { d.prListe = null; d.prUsages = null; return false; };
  A.prVoir = function (v, d) { d.prCode = v; return 'prl-detail'; };
  A.prOnglet = function (v, d) { d.prOnglet = v; return false; };
  A.prType = function (v, d) { d.prf.type = v; if (d.prErr) delete d.prErr.val; return false; };
  A.prActif = function (v, d) { d.prf.actif = d.prf.actif === false; return false; };
  A.prModifier = function (v, d) {
    var code = d.prCode || 'BIENVENUE';
    var src = { BIENVENUE: MODIF, 'DEMO-MARCHE': { lib: 'Exemple : partenaire', type: 'pourcent', val: '20', debut: '15/11/2026 00:00', fin: '', total: '', parp: '2' }, 'DEMO-RENTREE': { lib: 'Exemple : campagne passée', type: 'montant', val: '50', debut: '01/09/2026 00:00', fin: '01/10/2026 00:00', total: '30', parp: '1' }, 'DEMO-ESSAI': { lib: '', type: 'montant', val: '100', debut: '01/10/2026 00:00', fin: '', total: '10', parp: '1' } }[code] || d.prf || SAISIE;
    var p = copie(src), m = (d.prMaj || {})[code] || {}, k;
    for (k in m) if (k !== 'actif') p[k] = m[k] == null ? '' : String(m[k]);
    p.code = code; d.prf = p; d.prErr = null; d.prRefus = null;
    return 'prl-modif';
  };

  /* Contrôles de forme tirés du contrat (PromoCodeCreate) ; le serveur fait foi. Aucune règle ajoutée. */
  function controler(d, creation) {
    var p = d.prf, err = {}, cle = window.PR_CLE;
    if (creation) {
      if (!p.code.trim()) err.code = 'bo.pr.err.codeVide';
      else if (!/^[A-Za-z0-9-]{1,30}$/.test(p.code.trim())) err.code = 'bo.pr.err.codeForme';
    }
    if (!/^\d+$/.test(p.val) || +p.val < 1 || (p.type === 'pourcent' && +p.val > 100)) err.val = p.type === 'pourcent' ? 'bo.pr.err.pourcent' : 'bo.pr.err.montant';
    if (!cle(p.debut)) err.debut = 'bo.pr.err.date';
    if (p.fin && !cle(p.fin)) err.fin = 'bo.pr.err.date';
    else if (p.fin && cle(p.debut) && cle(p.fin) <= cle(p.debut)) err.fin = 'bo.pr.err.ordre';
    ['total', 'parp'].forEach(function (k) { if (p[k] !== '' && !/^[1-9]\d*$/.test(p[k])) err[k] = 'bo.pr.err.entier'; });
    d.prErr = Object.keys(err).length ? err : null;
    d.prRefus = null;
    return !d.prErr;
  }
  A.prCreer = function (v, d) {
    if (!controler(d, true)) return false;
    d.prf.code = d.prf.code.trim().toUpperCase();
    if (window.PR_EXISTE(d.prf.code) || (d.prMaj || {})[d.prf.code]) { d.prRefus = 'existe'; return false; }
    return 'prl-envoi';
  };
  A.prEnregistrer = function (v, d) {
    if (!controler(d, false)) return false;
    var code = d.prCode || 'BIENVENUE', p = d.prf, maj = d.prMaj || {}, deja = maj[code] || {};
    var avant = window.PR_LE_CODE(d), pourcent = avant.type === 'pourcent';
    var nouveau = { lib: p.lib || null, val: +p.val, debut: p.debut, fin: p.fin || null, total: p.total ? +p.total : null, parp: p.parp ? +p.parp : null };
    /* Journal : une ligne par champ réellement changé, comparé à l'état effectif avant cet enregistrement. Rien sans changement */
    var lignes = [['lib', 'libelle'], ['val', pourcent ? 'pourcent' : 'montant'], ['debut', 'debut'], ['fin', 'fin'], ['total', 'total'], ['parp', 'parp']]
      .filter(function (c) { return nouveau[c[0]] !== avant[c[0]]; })
      .map(function (c) {
        function lu(v) { return v == null ? null : (c[0] === 'val' ? (pourcent ? v + ' %' : ui.fcfa(v)) : String(v)); }
        return { code: code, le: '23/10/2026 · 10:24', qui: 'Administrateur démo', champ: 'bo.pr.champ.' + c[1], avant: lu(avant[c[0]]), apres: lu(nouveau[c[0]]) };
      });
    /* Aucun champ changé : retour au détail, sans annonce d'écriture au journal */
    if (!lignes.length) return 'prl-detail';
    /* Le type ne se modifie pas : celui d'un code créé dans le prototype est gardé, comme son état */
    if ('type' in deja) nouveau.type = deja.type;
    if ('actif' in deja) nouveau.actif = deja.actif;
    maj[code] = nouveau; d.prMaj = maj;
    d.prJournal = lignes.concat(d.prJournal || []);
    return 'prl-modifie';
  };
  A.prBasculer = function (v, d) {
    var code = d.prCode || 'BIENVENUE';
    var actif = { 'DEMO-ESSAI': false }[code] !== false;
    var m = (d.prMaj || {})[code];
    if (m && 'actif' in m) actif = m.actif;
    if (actif) return 'prl-desactiver';
    changerEtat(d, code, true); d.prNotice = 'active';
    return false;
  };
  A.prDesactiver = function () { return 'prl-desactive'; };

  /* Saisie : gardée dans l'état sans refaire le rendu (le champ garde le focus) */
  document.addEventListener('input', function (ev) {
    var el = ev.target;
    /* Code saisi par le passager : gardé même sans appui sur « Appliquer » (« Commander » ouvre aussi la connexion) */
    if (el && el.id === 'code-promo') { window.FIDJU.etat.d.promoValeur = el.value; return; }
    if (!el || !el.hasAttribute || !el.hasAttribute('data-pr')) return;
    var d = window.FIDJU.etat.d;
    d.prf = d.prf || {}; d.prf[el.getAttribute('data-pr')] = el.value;
  });
})();
