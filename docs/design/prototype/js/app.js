/* FIDJU — prototype L0-05 : moteur du prototype (accueil, lecture des parcours, panneau de pilotage).
   JavaScript classique, sans module ni dépendance : fonctionne ouvert en local (file://). */
(function () {
  var APP = {
    tel: { nom: 'App passager · téléphone', w: 390, h: 844 },
    chf: { nom: 'App chauffeur · téléphone portrait', w: 360, h: 800 },
    bo: { nom: 'Back-office · navigateur', w: 1280, h: 800 },
    /* Partage du trajet (proposition 75) : app passager au format 360 × 800, page web du proche en deux largeurs */
    pas: { nom: 'App passager · téléphone', w: 360, h: 800, cls: 'tel' },
    web: { nom: 'Page du proche · navigateur du téléphone', w: 360, h: 800 },
    webl: { nom: 'Page du proche · grand écran', w: 1280, h: 800, cls: 'web' }
  };
  var STATUTS = ['DEMANDEE', 'RECHERCHE', 'DISPATCH_OPERATEUR', 'ACCEPTEE', 'SUR_PLACE', 'EN_COURSE', 'TERMINEE', 'PAYEE', 'ANNULEE'];
  var S = { pid: null, step: null, hist: [], online: true, d: {}, zoom: 'auto', dernier: null };
  var racine = document.getElementById('racine');

  function trouve(pid) { return window.PARCOURS.filter(function (p) { return p.id === pid; })[0]; }
  function esc(s) { return ui.esc(s); }

  /* Textes d'interface : fichier i18n.js, français seul pour toutes les apps (ADR 0057), aucune bascule de langue. */
  function t(cle, vars) {
    var s = window.I18N.fr[cle];
    if (s == null) { console.error('Texte manquant : ' + cle); s = cle; }
    if (vars) s = s.replace(/\{(\w+)\}/g, function (m, k) { return vars[k] != null ? vars[k] : m; });
    return s;
  }
  /* Statut et heure d'une étape : valeur fixe, ou fonction de l'état (alerte ouverte depuis plusieurs étapes) */
  function valeurEtape(v) { return typeof v === 'function' ? v(S.d) : v; }
  function appDe(etape) { return etape.app === 'web' && S.d.webLarge ? 'webl' : etape.app; }
  function ctx(etape) { var a = etape && APP[appDe(etape)]; return { t: t, online: S.online, heure: etape && valeurEtape(etape.heure), w: a && a.w, h: a && a.h }; }
  /* Effet d'une étape, d'un événement ou d'une variante : valeurs à poser, ou fonction qui modifie l'état */
  function assigne(cible, src) {
    if (typeof src === 'function') return src(cible);
    if (src) for (var k in src) cible[k] = src[k];
  }
  /* Événement système de l'étape, éventuellement soumis à une condition sur l'état (si) */
  function evtDe(e) { return e && e.evt && (!e.evt.si || e.evt.si(S.d)) ? e.evt : null; }

  /* ---------- Navigation ---------- */
  function demarre(pid) {
    var p = trouve(pid); if (!p) return accueil();
    S.pid = pid; S.d = p.init(); S.hist = []; S.online = true; S.step = null; S.dernier = null;
    va(p.chemin[0], true);
  }
  function va(id, sansHist) {
    var p = trouve(S.pid);
    if (id === 'fin') { if (S.step && S.step !== 'fin') S.hist.push(S.step); S.step = 'fin'; majHash(); return rendu(); }
    var e = p.etapes[id];
    if (!e) { toast(t('proto.autreParcours')); return; }
    if (S.step && !sansHist && S.step !== 'fin') S.hist.push(S.step);
    S.step = id; S.dernier = id;
    assigne(S.d, e.set);
    majHash(); rendu();
  }
  function precedent() {
    if (!S.hist.length) return;
    S.step = S.hist.pop(); if (S.step !== 'fin') S.dernier = S.step;
    majHash(); rendu();
  }
  function accueil() { S.pid = null; S.step = null; majHash(); rendu(); }

  var hashInterne = false;
  function majHash() {
    var h = S.pid ? '#' + S.pid + '/' + S.step : '#accueil';
    if (location.hash !== h) { hashInterne = true; location.hash = h; }
  }
  window.addEventListener('hashchange', function () {
    if (hashInterne) { hashInterne = false; return; }
    lireHash();
  });
  function lireHash() {
    var m = /^#(p[1-9]\d?)(?:\/([\w-]+))?$/.exec(location.hash);
    if (!m) { S.pid = null; return rendu(); }
    if (S.pid !== m[1]) { S.pid = m[1]; var p = trouve(m[1]); S.d = p.init(); S.hist = []; S.online = true; }
    var p2 = trouve(m[1]);
    var id = m[2] && (p2.etapes[m[2]] || m[2] === 'fin') ? m[2] : p2.chemin[0];
    S.step = id; if (id !== 'fin') { S.dernier = id; assigne(S.d, p2.etapes[id].set); } else if (!S.dernier) S.dernier = p2.chemin[p2.chemin.length - 1];
    rendu();
  }

  /* ---------- Actions déclenchées depuis les écrans (data-act) ---------- */
  function val(id) { var el = document.getElementById(id); return el ? el.value : ''; }
  /* Montant remis : FCFA entiers positifs ou nuls, espaces de séparation admis */
  function lireRemis() {
    var s = val('remis').replace(/[\s\u00a0\u202f]/g, '');
    /* Message affiché après le rendu qui suit l'action, sinon il serait effacé */
    if (!/^\d+$/.test(s)) { setTimeout(function () { toast('Saisissez un montant en FCFA entiers'); }, 0); return null; }
    return parseInt(s, 10);
  }
  function duCourse(d) { return d.origine === 'app' ? ui.du(d) : 500; }
  /* Au-delà de cet écart avec le dernier relevé, l'écran avertit avant d'enregistrer (sans refuser) */
  var KM_ECART = 300;
  /* Actions ajoutées par un fichier à part (window.ACTS_EXT) : parcours 8, fermeture d'un service par le gestionnaire */
  function acte(nom) { return ACTS[nom] || (window.ACTS_EXT || {})[nom]; }
  var ACTS = {
    dest: function (v, d) { d.dest = v; d.promo = null; d.promoSaisie = false; d.promoErreur = null; d.promoAvis = null; d.promoRefusCmd = false; },
    'promo-ouvrir': function (v, d) { d.promoSaisie = true; d.promoErreur = null; d.promoAvis = null; },
    /* Code promotionnel (L1-PRC-02, proposition 74). Sans réseau, rien n'est vérifié. Sans compte, rien n'est envoyé au cœur
       (ADR 0063, décision 9). La vérification simulée est dans parcours-codes-promo.js (PROMO_VERIFIER). */
    'promo-appliquer': function (v, d) {
      var code = val('code-promo').trim().toUpperCase();
      d.promoValeur = code; d.promoErreur = null; d.promoAvis = null; d.promoRefusCmd = false;
      if (!code) d.promoErreur = 'p.prix.promoVide';
      else if (!S.online) d.promoErreur = 'p.prix.promoHl';
      else if (d.visiteur) d.promoAvis = 'visiteur';
      else window.PROMO_VERIFIER(d, code);
      return false;
    },
    'promo-retirer': function (v, d) { d.promo = null; d.promoSaisie = false; d.promoPrixMaj = false; },
    paiement: function (v, d) { d.paiement = v; },
    note: function (v, d) { d.note = +v; },
    connexion: function (v, d) { d.msPerdue = false; d.loginErreur = false; d.loginTrop = false; d.deconnecte = false; },
    check: function (v, d) { d.checks = d.checks || {}; d.checks[v] = !d.checks[v]; },
    km: function (v, d) {
      var cle = S.step === 'km-fin' ? 'kmFin' : 'km';
      var s = d[cle] || '';
      if (v === 'eff') s = s.slice(0, -1); else if (s.length < 7) s = (s === '0' ? '' : s) + v;
      d[cle] = s; d.kmErreur = false; d.kmAvert = false;
    },
    kmValider: function (v, d) {
      var n = parseInt(d.km || '0', 10);
      if (!n) { d.kmErreur = 'vide'; return false; }
      if (n < 12480) { d.kmErreur = 'bas'; return false; }
      d.kmErreur = false;
      if (n - 12480 > KM_ECART && !d.kmAvert) { d.kmAvert = true; return false; }
      d.kmAvert = false; d.serviceOuvert = true;
      return d.horsPlanning ? 'hors-planning' : (d.kmSuite || 'dispo');
    },
    kmFinValider: function (v, d) {
      var n = parseInt(d.kmFin || '0', 10);
      if (!n) { d.kmErreur = 'vide'; return false; }
      if (n < 12486) { d.kmErreur = 'bas'; return false; }
      d.kmErreur = false;
      if (n - 12486 > KM_ECART && !d.kmAvert) { d.kmAvert = true; return false; }
      d.kmAvert = false;
      /* Fermeture acceptée : récapitulatif. Sans réseau, elle est seulement mise en file (service fermé, variante sans réseau). */
      if (!S.online) { d.file = (d.file || 0) + 1; return 'ferme'; }
      return 'recap';
    },
    /* Avertissement « relevé élevé » : corriger revient à la saisie, confirmer enregistre (ADR 0060) */
    kmCorriger: function (v, d) { d.kmAvert = false; return false; },
    kmConfirmer: function (v, d) { d.kmAvert = true; return ACTS[S.step === 'km-fin' ? 'kmFinValider' : 'kmValider'](v, d); },
    helee: function (v, d) { d.heleeDest = null; d.heleeRequise = false; },
    /* Nouvelle lecture de la position du téléphone : le prototype la réussit */
    gpsOk: function (v, d) { d.gps = null; d.gpsAvis = null; d.gpsEchec = null; d.refusVers = null; d.accepteVers = null; },
    /* Écran de position : « Actualiser » relit la course proposée (le prototype réussit la lecture) ; un refus pendant un
       problème de position revient à cet écran avec le message de fin de proposition */
    gpsActualiser: function (v, d) {
      if (d.gpsEchec === 'attente') return false;
      /* Sans réseau, la lecture ne peut pas reprendre : l'échec reste affiché, avec son bouton, pour le retour du réseau */
      if (!S.online) return false;
      d.gpsEchec = null;
      /* Lecture réussie avec réseau : la course proposée passe devant l'écran de position (étape « gps-offre », qui fixe refusVers et accepteVers) */
      if (S.online) { d.gpsAvis = null; return 'gps-offre'; }
    },
    gpsRefus: function (v, d) { d.expiree = false; d.gpsAvis = 'refusee'; d.refusVers = null; d.accepteVers = null; },
    /* Refus d'une proposition : le délai écoulé n'est pas un refus */
    refuser: function (v, d) { d.expiree = false; },
    heleeDest: function (v, d) { d.heleeDest = v; d.heleeRequise = false; },
    /* « Terminer la course » d'une course hélée : sans destination, le cœur refuse (422 DROPOFF_REQUIRED) et l'écran
       l'affiche. Le refus vient du serveur : sans réseau, la fin est mise en file et le prototype ne simule pas le refus
       au renvoi (question ouverte). */
    terminerHelee: function (v, d) { if (!d.heleeDest && S.online) { d.heleeRequise = true; return false; } d.heleeRequise = false; },
    terminer: function () {},
    /* Encaissement en espèces : la course du service passe à PAYEE, mode espèces, avec le montant
       déclaré ; les compteurs, le récapitulatif et la remise se recalculent à partir du service. */
    /* Paiement Wave confirmé (notification du serveur de Wave) : la course du service passe à PAYEE,
       mode Wave, à son montant dû ; elle compte dans les courses du jour, pas dans la remise. */
    payerWave: function (v, d) {
      var du = duCourse(d);
      d.montantPaye = null; d.modeFinal = 'wave';
      d.service = d.service || [];
      var r = ui.course(d, d.courseId);
      if (!r) { r = { id: d.courseId, h: S.step && trouve(S.pid).etapes[S.step].heure, origine: d.origine, du: du }; d.service.push(r); }
      r.du = du; r.recu = du; r.mode = 'wave'; r.statut = 'PAYEE'; r.motif = null;
    },
    /* Mode de paiement choisi à la fin d'une course : aucune part Wave en cours (ADR 0081) */
    modeEsp: function (v, d) { d.partWave = null; d.partSaisie = ''; d.partErreur = false; },
    /* Part Wave : saisie sur le pavé, puis validation (bornes proposées : strictement positive, strictement inférieure au montant dû) */
    partInit: function (v, d) { d.partWave = null; d.partSaisie = ''; d.partErreur = false; },
    part: function (v, d) {
      var s = d.partSaisie || '';
      if (v === 'eff') s = s.slice(0, -1); else if (s.length < 5) s = (s === '0' ? '' : s) + v;
      d.partSaisie = s; d.partErreur = false; return false;
    },
    partValider: function (v, d) {
      var n = parseInt(d.partSaisie || '0', 10), du = duCourse(d);
      if (!n) { d.partErreur = 'vide'; return false; }
      if (n >= du) { d.partErreur = 'haut'; return false; }
      d.partErreur = false; d.partWave = n; return 'part-wave-qr';
    },
    /* Déclaration « Le passager a payé par Wave » (QR fixe du marchand) : la course passe à PAYEE sur la déclaration du
       chauffeur, sans notification de Wave (ADR 0081, décision 1). Sans réseau, la déclaration est mise en file. */
    declarerWave: function (v, d) {
      var du = duCourse(d);
      d.montantPaye = null; d.modeFinal = 'waveqr'; d.partWave = null;
      d.service = d.service || [];
      var r = ui.course(d, d.courseId);
      if (!r) { r = { id: d.courseId, h: S.step && trouve(S.pid).etapes[S.step].heure, origine: d.origine, du: du }; d.service.push(r); }
      r.du = du; r.recu = du; r.mode = 'waveqr'; r.partWave = null; r.statut = 'PAYEE'; r.motif = null;
      if (!S.online || d.panneCnx) d.file = (d.file || 0) + 1;
    },
    /* Déclaration de la part Wave d'un paiement en deux parts : le solde reste à encaisser en espèces */
    declarerPart: function (v, d) { d.partDeclaree = true; if (!S.online || d.panneCnx) d.file = (d.file || 0) + 1; },
    /* « Réessayer l'envoi » avec du réseau et le service de connexion en panne : les actions n'ont pas pu partir (README 63) */
    fileEssai: function (v, d) { d.fileEssai = true; return false; },
    encaisser: function (v, d) {
      var du = duCourse(d), pw = d.partWave || 0, m = du - pw - (d.ecart ? ui.ecartExemple(du - pw) : 0);
      d.montantPaye = m; d.modeFinal = pw ? 'mixte' : 'especes';
      d.service = d.service || [];
      var r = ui.course(d, d.courseId);
      if (!r) { r = { id: d.courseId, h: S.step && trouve(S.pid).etapes[S.step].heure, origine: d.origine, du: du }; d.service.push(r); }
      r.du = du; r.recu = m; r.mode = pw ? 'mixte' : 'especes'; r.partWave = pw || null; r.statut = 'PAYEE'; r.motif = d.ecart ? d.motif : null;
      if (!S.online || d.panneCnx) d.file = (d.file || 0) + 1;
      d.ecart = false; d.motif = null;
    },
    ecart: function (v, d) { d.ecart = true; d.motif = null; return false; },
    motif: function (v, d) { d.motif = +v; return false; },
    deconnecter: function () {},
    viaDispatch: function (v, d) { d.viaDispatch = true; },
    /* Bandeau compact des alertes de sécurité (parcours 6, issue #771) : une seule alerte dépliée à la fois */
    saDetail: function (v, d) { d.saOuvert = d.saOuvert === v ? null : v; return false; },
    saLocaliser: function (v, d) { d.saSel = d.saSel === v ? null : v; return false; },
    saAccuser: function (v, d) { d.saVolet = v; return false; },
    saFermer: function (v, d) { d.saVolet = null; return false; },
    saEnvoyer: function (v, d) {
      d.saVolet = null;
      /* Alerte gardée (proposition 69) : prise en charge si elle est en cours ; l'accusé d'une alerte perdue la retire */
      if (v.charAt(0) === 'g') { d.sgAck = d.sgAck || {}; d.sgAck[v] = d.sgHeure || '10:34'; return false; }
      if (v === 'a1') { d.alerteAck = true; return 'bo-alerte-ack'; }
      d.saAcc = d.saAcc || {}; d.saAcc[v] = true; return false;
    },
    /* Étape du suivi d'où part l'alerte du passager : l'annulation et le retour y ramènent */
    alerteDepuis: function (v, d) { d.alerteDepuis = v; },
    remis: function (v, d) {
      var n = lireRemis();
      if (n == null) return false;
      d.montantRemis = n; d.commErreur = false; d.commentaire = val('comm');
      return false;
    },
    /* La validation relit le champ « Montant remis » : un calcul d'écart antérieur ne fait pas foi */
    validerRemise: function (v, d) {
      var n = lireRemis();
      if (n == null) return false;
      var comm = val('comm');
      d.montantRemis = n; d.commentaire = comm;
      if (n !== ui.totaux(d).attendu && !comm.trim()) { d.commErreur = true; return false; }
      d.commErreur = false; d.remiseValidee = true; return 'bo-remise-validee';
    },
    /* Annulation par le chauffeur (cancelRide) : sans réseau ou sans motif, rien ne part ; le refus 409 est simulé par le parcours */
    annulerCourse: function (v, d) {
      if (!S.online || !(d.annMotif || '').trim()) return false;
      var k = d.annDepuis === 'c-surplace' ? 'c-annuler-sp' : 'c-annuler';
      /* Renvoi depuis l'état « non confirmée » : même motif, la demande aboutit */
      if (d.annIncertain) { d.annIncertain = null; d.annMotif = ''; return 'c-annulee'; }
      if (d.annSimule409) return 'c-annuler-refus';
      /* Réponse qui n'arrive pas : réseau perdu pendant l'envoi (le téléphone passe hors réseau) ou serveur occupé */
      if (d.annSimuleIncertain) {
        var q = d.annSimuleIncertain; d.annSimuleIncertain = null;
        if (q === 'reseau') S.online = false;
        return k + '-incertain';
      }
      d.annMotif = '';
      return 'c-annulee';
    },
    /* Signalement d'un passager (L1-SAF-02, issue #635) : la porte d'entrée pose l'écran d'origine ; sans réseau ou sans texte, rien ne part ;
       l'envoi passe par l'état « envoi en cours », dont la réponse (enregistré, 409, 403, 404) est jouée par le parcours */
    sigOuvrir: function (v, d) { d.sigDepuis = v; d.sigTexte = ''; d.sigFait = false; d.sigReprise = false; return v === 'c-annulee' ? 'c-signaler-an' : 'c-signaler'; },
    sigEnvoyer: function (v, d) {
      if (!S.online || !(d.sigTexte || '').trim()) return false;
      if (d.sigReprise) return 'sig-reprise-envoi';
      return d.sigDepuis === 'c-annulee' ? 'c-signaler-an-envoi' : 'c-signaler-envoi';
    },
    /* Avis « signalement non envoyé » (proposition 66) : refaire rouvre la saisie, vide ; l'abandon retire l'avis */
    sigRefaire: function (v, d) { d.sigDepuis = d.sigPerdu.depuis; d.sigTexte = ''; d.sigFait = false; d.sigReprise = true; },
    sigAbandon: function (v, d) { d.sigPerdu = null; d.sigReprise = false; d.sigPerduPaye = false; d.sigTexte = ''; },
    sigRetour: function (v, d) { d.sigTexte = ''; d.sigFait = false; },
    /* Annulation par le passager (L1-RID-04, issue #652, proposition 59) : la porte d'entrée pose l'étape d'origine (recherche, attente de
       l'opérateur, ACCEPTEE ou SUR_PLACE), efface les états d'une annulation précédente et ouvre la confirmation. Sans réseau ou sans
       motif, rien ne part ; l'envoi passe par « annulation en cours », dont la réponse (annulée, refus, non confirmée) est jouée par le parcours. */
    annulerOuvrir: function (v, d) {
      d.paDepuis = v; d.paRefus = null;
      /* Doute gardé : une annulation restée non confirmée n'est effacée que par une relecture réussie de la course. Rouvrir l'écran avant
         cela montre de nouveau « Annulation non confirmée », avec la même raison et la même clé d'idempotence, jamais « votre course n'est pas annulée ». */
      if (d.paIncertain || d.paDoute) { d.paIncertain = d.paIncertain || d.paDoute; return 'annuler-incertain'; }
      d.paMotif = ''; d.paRenvoi = false; return 'annuler';
    },
    annulerConfirmer: function (v, d) {
      if (!S.online || (!d.paMotif && !d.paIncertain)) return false;
      /* Renvoi après une annulation non confirmée : un refus reçu ensuite ne peut pas dire que le premier envoi n'est pas parti */
      var renvoi = !!d.paIncertain;
      /* Le doute survit au renvoi : un refus reçu ensuite (401, 403, 404, 400, 409) ne le lève pas, seule une relecture réussie le fait */
      if (renvoi) d.paDoute = d.paIncertain;
      d.paIncertain = null;
      return renvoi ? 'annuler-renvoi' : 'annuler-envoi';
    },
    /* « Retour au suivi » relit la course. Relecture réussie (réseau présent) : l'état de la course fait foi, le doute est levé. Sans réseau,
       la relecture échoue : le doute est gardé (non confirmée, même raison, même clé). */
    annulerRetour: function (v, d) {
      d.paRefus = null;
      if ((d.paIncertain || d.paDoute) && !S.online) return;
      d.paMotif = ''; d.paIncertain = null; d.paDoute = null; d.paRenvoi = false;
    },
    /* Note de la course (L1-SAF-02, issue #704, proposition 62) : sans réseau ou sans étoile, rien ne part (« Envoyer et terminer » inactif) ; l'envoi passe par
       « Envoi de la note… », dont la réponse (enregistrée, refus, non confirmée) est jouée par le parcours. « Réessayer l'envoi » reprend la même clé d'idempotence. */
    noterEnvoyer: function (v, d) {
      if (!S.online || (!d.note && !d.noIncertain)) return false;
      var renvoi = !!d.noIncertain;
      d.noIncertain = null;
      return renvoi ? 'payee-renvoi' : 'payee-envoi';
    },
    annRetour: function (v, d) { d.annSimule409 = false; d.annSimuleIncertain = null; d.annIncertain = null; d.annMotif = ''; },
    /* Mise en service du téléphone de test (recette, ADR 0087, proposition 61). « Coller » : le prototype ne lit pas le presse-papiers, il colle
       un identifiant fictif. « Valider » : l'identifiant doit avoir la forme fidju-tablette-<UUID en minuscules> ; sinon rien n'est enregistré. */
    msColler: function (v, d) { d.msId = window.MS_ID; d.msErr = false; return false; },
    msValider: function (v, d) {
      var id = (d.msId || '').trim();
      if (!id) return false;
      if (!/^fidju-tablette-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(id)) { d.msErr = true; return false; }
      d.msErr = false; d.msId = id; return 'ms-prepare';
    },
    noop: function () { return false; }
  };

  /* Saisie du motif d'annulation : mise à jour du bouton et du compteur sans refaire le rendu (le champ garde le focus) */
  document.addEventListener('input', function (ev) {
    var el = ev.target;
    if (!el || !el.hasAttribute || !el.hasAttribute('data-motif')) return;
    S.d.annMotif = el.value;
    var vide = !el.value.trim();
    var btn = document.querySelector('[data-ann-ok]');
    if (btn) { btn.disabled = vide || !S.online; btn.setAttribute('aria-disabled', String(vide || !S.online)); }
    var cpt = document.getElementById('ann-compte');
    if (cpt) cpt.textContent = t('d.ann.compte', { n: el.value.length });
    var rs = document.getElementById('ann-raison');
    if (rs && S.online) rs.innerHTML = ic(vide ? 'info' : 'valide', 22) + '<span>' + t(vide ? 'd.ann.vide' : 'd.ann.pret') + '</span>';
  });

  /* Choix du motif de l'annulation du passager : mise à jour du choix, du bouton et de la raison sans refaire le rendu (la zone garde son défilement) */
  document.addEventListener('click', function (ev) {
    var el = ev.target.closest && ev.target.closest('[data-motif-choix]');
    if (!el || el.disabled) return;
    S.d.paMotif = el.getAttribute('data-motif-choix');
    document.querySelectorAll('[data-motif-choix]').forEach(function (b) { var on = b === el; b.classList.toggle('on', on); b.setAttribute('aria-checked', String(on)); });
    var btn = document.querySelector('[data-ann-ok]');
    if (btn) { btn.disabled = !S.online; btn.setAttribute('aria-disabled', String(!S.online)); }
    var rs = document.getElementById('ann-raison'), pg = document.querySelector('.p-annuler');
    if (rs && S.online) rs.innerHTML = ic('valide', 22) + '<span>' + t(pg && pg.getAttribute('data-attribuee') === 'true' ? 'p.ann.preteCourse' : 'p.ann.preteDemande') + '</span>';
  });

  /* Saisie du commentaire de la note : le compteur se met à jour sans refaire le rendu (le champ garde le focus) ; le commentaire reste facultatif */
  document.addEventListener('input', function (ev) {
    var el = ev.target;
    if (!el || !el.hasAttribute || !el.hasAttribute('data-note-comm')) return;
    S.d.noComm = el.value;
    var cpt = document.getElementById('note-compte');
    if (cpt) cpt.textContent = t('p.note.compte', { n: el.value.length });
  });

  /* Saisie de l'identifiant de la mise en service : le bouton, la raison et le refus se mettent à jour sans refaire le rendu (le champ garde le focus) */
  document.addEventListener('input', function (ev) {
    var el = ev.target;
    if (!el || !el.hasAttribute || !el.hasAttribute('data-ms')) return;
    S.d.msId = el.value; S.d.msErr = false;
    var vide = !el.value.trim();
    var btn = document.querySelector('[data-ms-ok]');
    if (btn) { btn.disabled = vide; btn.setAttribute('aria-disabled', String(vide)); }
    var rs = document.getElementById('ms-raison');
    if (rs) rs.innerHTML = ic(vide ? 'info' : 'cadenas', 22) + '<span>' + t(vide ? 'd.ms.vide' : 'd.ms.pret') + '</span>';
    var champ = el.closest('.champ'); if (champ) champ.classList.remove('ms-err');
    var refus = document.querySelector('.ms-refus'); if (refus) refus.remove();
  });

  /* Saisie du signalement : mise à jour du bouton et du compteur sans refaire le rendu (le champ garde le focus) */
  document.addEventListener('input', function (ev) {
    var el = ev.target;
    if (!el || !el.hasAttribute || !el.hasAttribute('data-sig')) return;
    S.d.sigTexte = el.value;
    var vide = !el.value.trim();
    var btn = document.querySelector('[data-sig-ok]');
    if (btn) { btn.disabled = vide || !S.online; btn.setAttribute('aria-disabled', String(vide || !S.online)); }
    var cpt = document.getElementById('sig-compte');
    if (cpt) cpt.textContent = t('d.sig.compte', { n: el.value.length });
    var rs = document.getElementById('sig-raison');
    if (rs && S.online) rs.innerHTML = ic(vide ? 'info' : 'valide', 22) + '<span>' + t(vide ? 'd.sig.vide' : 'd.sig.pret') + '</span>';
  });

  document.addEventListener('click', function (ev) {
    var el = ev.target.closest('button, [data-go], [data-act], [data-toast], [data-net]');
    if (!el || el.disabled) return;
    if (el.hasAttribute('data-net')) { S.online = !S.online; return rendu(); }
    if (el.hasAttribute('data-demarre')) { return demarre(el.getAttribute('data-demarre')); }
    if (el.hasAttribute('data-accueil')) { return accueil(); }
    if (el.hasAttribute('data-precedent')) { return precedent(); }
    if (el.hasAttribute('data-zoom')) { S.zoom = S.zoom === 'auto' ? '100' : 'auto'; return rendu(); }
    if (el.hasAttribute('data-variante')) {
      var e = trouve(S.pid).etapes[S.step];
      var vr = e.variantes[+el.getAttribute('data-variante')];
      assigne(S.d, vr.set);
      if (vr.act) acte(vr.act)(vr.v, S.d);
      if (vr.net === false) S.online = false; else if (vr.net === true) S.online = true;
      return va(vr.go);
    }
    if (el.hasAttribute('data-evt')) {
      var ev = evtDe(trouve(S.pid).etapes[S.step]);
      if (!ev) return;
      assigne(S.d, ev.set);
      if (ev.net === true) S.online = true; else if (ev.net === false) S.online = false;
      return va(ev.go);
    }
    if (el.hasAttribute('data-toast')) { toast(el.getAttribute('data-toast')); return; }
    var suite = el.getAttribute('data-go');
    if (el.hasAttribute('data-act')) {
      var f = acte(el.getAttribute('data-act'));
      if (!f) { console.error('Action inconnue : ' + el.getAttribute('data-act')); return; }
      var r = f(el.getAttribute('data-v'), S.d);
      if (r === false) return rendu();
      if (typeof r === 'string') suite = r;
    }
    if (suite) va(suite); else if (el.hasAttribute('data-act')) rendu();
  });

  function toast(msg) {
    var z = document.querySelector('.appareil .toast') || document.querySelector('.toast-page');
    if (!z) return;
    z.textContent = msg; z.classList.add('vu');
    clearTimeout(toast.h); toast.h = setTimeout(function () { z.classList.remove('vu'); }, 2600);
  }

  /* ---------- Rendu ---------- */
  function rendu() {
    if (!S.pid) { racine.innerHTML = pageAccueil(); document.title = 'FIDJU — prototype des parcours'; window.scrollTo(0, 0); return; }
    racine.innerHTML = pageLecteur();
    ui.indices(racine);
    var p = trouve(S.pid);
    document.title = 'FIDJU — Parcours ' + p.num + ' · ' + p.titre;
    echelle();
  }

  function couverture(p) {
    var refs = {};
    Object.keys(p.etapes).forEach(function (k) { var r = p.etapes[k].ref; if (r && !p.etapes[k].emprunt) refs[r] = true; });
    return refs;
  }

  function pageAccueil() {
    var P = window.PARCOURS;
    var cartesDe = function (liste) { return liste.map(function (p) {
      var apps = p.appareils.map(function (a) { return '<span class="puce-app">' + ic(a === 'bo' ? 'carte' : 'mobile', 16) + { tel: 'Passager', chf: 'Chauffeur', bo: 'Back-office' }[a] + '</span>'; }).join('');
      return '<article class="carte-parcours"><div class="cp-tete"><span class="cp-num">' + p.num + '</span><div><h3>' + p.titre + '</h3><small>' + p.acteur + '</small></div></div>' +
        '<p>' + p.resume + '</p><div class="cp-apps">' + apps + '</div>' +
        '<div class="cp-err"><b>Cas à tester</b><ul>' + p.erreurs.map(function (e) { return '<li>' + e + '</li>'; }).join('') + '</ul></div>' +
        '<button type="button" class="btn btn-p cp-btn" data-demarre="' + p.id + '">Jouer le parcours ' + p.num + ic('suivant', 20) + '</button></article>';
    }).join(''); };
    /* Les sept parcours clés, puis les écrans complémentaires (parcours 8 et suivants), hors de la matrice des cinq écrans de référence */
    var cartes = cartesDe(P.filter(function (p) { return p.num <= 7; }));
    var complementaires = cartesDe(P.filter(function (p) { return p.num > 7; }).sort(function (a, b) { return a.num - b.num; }));
    var refs = window.PARCOURS_REF;
    var matrice = '<table class="matrice"><thead><tr><th>Parcours</th>' + [1, 2, 3, 4, 5].map(function (i) { return '<th>' + i + '. ' + refs[i] + '</th>'; }).join('') + '<th>Écrans complémentaires</th></tr></thead><tbody>' +
      P.filter(function (p) { return p.num <= 7; }).map(function (p) {
        var c = couverture(p);
        var compl = Object.keys(p.etapes).filter(function (k) { return !p.etapes[k].ref && !p.etapes[k].emprunt; }).length;
        return '<tr><th>' + p.num + '. ' + p.titre + '</th>' + [1, 2, 3, 4, 5].map(function (i) { return '<td>' + (c[i] ? '<span class="oui" aria-label="oui">' + ic('valide', 18) + '</span>' : '<span class="non" aria-label="non">—</span>') + '</td>'; }).join('') + '<td>' + (compl || '—') + '</td></tr>';
      }).join('') + '</tbody></table>';
    return '<div class="page-accueil">' +
      '<header class="pa-tete"><div class="pa-titre"><span class="marque">FIDJU</span><div><h1>Prototype cliquable des parcours</h1><p>Lot 0 · story L0-05 · Africa Blue Interaction · version du 23 octobre 2026</p></div></div>' +
      '<span class="pa-etat">' + ic('info', 18) + 'À valider par écrit par le product owner</span></header>' +
      '<section class="pa-intro"><p>Les cinq écrans de référence de <code>docs/conception/maquettes.md</code> sont déclinés pour les sept parcours clés de la section 2 du dossier de conception, cas d\'erreur compris. Chaque parcours se joue au clic, dans des cadres aux dimensions réelles : téléphone du passager 390 × 844, téléphone du chauffeur en portrait 360 × 800 (ADR 0056), back-office 1280 × 800. Le panneau de droite donne le statut de course, les événements système à déclencher, les cas d\'erreur et la bascule réseau.</p>' +
      '<ul class="pa-reperes"><li>' + ic('langue', 18) + 'Textes en français seul (ADR 0057)</li><li>' + ic('carte', 18) + 'Plan schématique de Ziguinchor, non à l\'échelle</li><li>' + ic('cadenas', 18) + 'Données fictives uniquement (noms « DÉMO », numéros 77 000 00 xx, plaques DEMO-ZG-xx)</li></ul></section>' +
      '<h2 class="pa-h2">Les sept parcours clés</h2><div class="grille-parcours">' + cartes + '</div>' +
      (complementaires ? '<h2 class="pa-h2">Écrans complémentaires, hors des sept parcours</h2><div class="grille-parcours">' + complementaires + '</div>' : '') +
      '<h2 class="pa-h2">Couverture des cinq écrans de référence</h2>' + matrice +
      '<p class="pa-pied">Les décisions appliquées sont celles de <code>docs/decisions/</code> (0007 tarif unique, 0009 paiement après la course, 0010 connexion du chauffeur, 0011 positions hors service, 0012 remise de caisse automatique, 0013 fonctions ajoutées au lot 1). Les points ouverts sont listés dans <code>docs/design/README.md</code>.</p>' +
      '<div class="toast-page" role="status"></div></div>';
  }

  function pageLecteur() {
    var p = trouve(S.pid);
    var fin = S.step === 'fin';
    var id = fin ? S.dernier : S.step;
    var e = p.etapes[id];
    var app = APP[appDe(e)];
    var cls = app.cls || e.app;
    var c = ctx(e);
    var ecran = window.ECRANS[e.ecran];
    var html = ecran ? ecran(c, S.d) : '<p>Écran manquant : ' + e.ecran + '</p>';
    if (!ecran) console.error('Écran manquant : ' + e.ecran);
    var idx = p.chemin.indexOf(id);

    var appareil = '<div class="echelle" id="echelle" data-w="' + app.w + '" data-h="' + app.h + '">' +
      (e.app === 'bo' ? '<div class="navigateur"><span class="nav-pts"><i></i><i></i><i></i></span><span class="nav-url">' + ic('cadenas', 14) + 'backoffice.fidju · prototype</span></div>' : '') +
      '<div class="appareil app-' + cls + '" lang="fr" style="width:' + app.w + 'px;height:' + app.h + 'px">' + html +
      '<div class="toast" role="status" aria-live="polite"></div></div></div>';

    var finCarte = fin ? '<div class="fin-voile"><div class="fin-carte">' + '<span class="icone-ronde vert">' + ic('valide', 30) + '</span><h2>Parcours ' + p.num + ' terminé</h2><p>' + p.titre + ' : joué de bout en bout.</p>' +
      '<div class="fin-btns"><button type="button" class="btn btn-s" data-demarre="' + p.id + '">' + ic('actualiser', 20) + 'Rejouer</button>' +
      (p.num < 7 ? '<button type="button" class="btn btn-p" data-demarre="p' + (p.num + 1) + '">Parcours ' + (p.num + 1) + ic('suivant', 20) + '</button>' : '') +
      '<button type="button" class="btn btn-n" data-accueil>' + ic('accueil', 20) + 'Accueil du prototype</button></div></div></div>' : '';

    var st = valeurEtape(e.statut);
    var statut = st && st !== '—' ? st : null;
    var cheminHtml = '<ol class="chemin">' + p.chemin.map(function (k, i) {
      var cl = k === id ? 'on' : (idx > -1 && i < idx ? 'fait' : '');
      return '<li class="' + cl + '"><button type="button" data-go="' + k + '"><span>' + (i + 1) + '</span>' + p.etapes[k].titre + '</button></li>';
    }).join('') + '</ol>';
    var variantes = (e.variantes || []).map(function (v, i) {
      return '<button type="button" class="var' + (v.erreur ? ' err' : '') + '" data-variante="' + i + '">' + ic(v.erreur ? 'alerte' : 'suivant', 18) + '<span>' + v.label + (v.aide ? '<small>' + v.aide + '</small>' : '') + '</span></button>';
    }).join('');
    var estDernier = idx === p.chemin.length - 1;
    var evt = evtDe(e);

    var panneau = '<aside class="panneau">' +
      '<div class="pn-bloc pn-etape"><small>' + (idx > -1 ? 'Étape ' + (idx + 1) + ' sur ' + p.chemin.length : 'Variante du parcours') + ' · ' + app.nom + '</small>' +
      '<h2>' + e.titre + '</h2>' +
      '<div class="pn-tags">' + (statut ? '<span class="tag-statut">' + statut + '</span>' : '<span class="tag-statut vide">Pas de course</span>') +
      '<span class="tag-ref">' + (e.ref ? 'Écran de référence ' + e.ref + ' · ' + window.PARCOURS_REF[e.ref] : 'Écran complémentaire') + '</span></div>' +
      '<p>' + e.note + '</p>' +
      (!S.online && e.hl ? '<p class="pn-hl">' + ic('horsreseau', 18) + '<span>' + e.hl + '</span></p>' : '') +
      (S.d.panneCnx && e.panne ? '<p class="pn-hl">' + ic('info', 18) + '<span>' + e.panne + '</span></p>' : '') +
      (fin ? '' : (evt ? '<button type="button" class="btn btn-n pn-evt" data-evt>' + ic('actualiser', 20) + '<span>' + evt.label + '</span></button>' : '') +
        (estDernier ? '<button type="button" class="btn btn-p pn-evt" data-go="fin">' + ic('valide', 20) + 'Terminer le parcours</button>' : '') +
        (!evt && !estDernier ? '<p class="pn-aide">' + ic('info', 16) + 'Continuez en touchant l\'écran.</p>' : '')) +
      '</div>' +
      (variantes ? '<div class="pn-bloc"><h3>Cas à tester ici</h3>' + variantes + '</div>' : '') +
      '<div class="pn-bloc pn-reglages"><h3>Simulation</h3>' +
      '<button type="button" class="interrupteur' + (S.online ? ' on' : '') + '" data-net role="switch" aria-checked="' + S.online + '">' + ic(S.online ? 'reseau' : 'horsreseau', 18) + '<span>Réseau mobile : <b>' + (S.online ? 'connecté' : 'coupé') + '</b></span><i></i></button>' +
      (e.app === 'chf' ? '<p class="pn-aide">Français seul (ADR 0057).</p>' : e.app !== 'bo' ? '<p class="pn-aide">Français seul (ADR 0057).</p>' : '<p class="pn-aide">Back-office en français uniquement.</p>') +
      '</div>' +
      '<div class="pn-bloc"><h3>Chemin principal</h3>' + cheminHtml + '</div>' +
      '</aside>';

    return '<div class="lecteur">' +
      '<header class="lect-tete"><button type="button" class="btn-lien" data-accueil>' + ic('retour', 20) + 'Accueil du prototype</button>' +
      '<div class="lect-titre"><span class="cp-num petit">' + p.num + '</span><b>' + p.titre + '</b><span class="lect-dim">' + app.nom + ' · ' + app.w + ' × ' + app.h + '</span></div>' +
      '<div class="lect-act"><button type="button" class="btn-lien" data-precedent ' + (S.hist.length ? '' : 'disabled') + '>' + ic('retour', 18) + 'Étape précédente</button>' +
      '<button type="button" class="btn-lien" data-demarre="' + p.id + '">' + ic('actualiser', 18) + 'Recommencer</button>' +
      '<button type="button" class="btn-lien" data-zoom>' + ic('cible', 18) + (S.zoom === 'auto' ? 'Taille réelle' : 'Ajuster à la fenêtre') + '</button></div></header>' +
      '<div class="lect-corps"><div class="scene" id="scene">' + appareil + finCarte + '</div>' + panneau + '</div></div>';
  }

  function echelle() {
    var sc = document.getElementById('scene'), ech = document.getElementById('echelle');
    if (!sc || !ech) return;
    var w = +ech.getAttribute('data-w'), h = +ech.getAttribute('data-h') + (ech.querySelector('.navigateur') ? 34 : 0);
    var bord = 48;
    var k = S.zoom === '100' ? 1 : Math.min(1, (sc.clientWidth - bord) / (w + 32), (sc.clientHeight - bord) / (h + 32));
    ech.style.transform = 'scale(' + k + ')';
    ech.style.width = w + 'px';
    ech.style.marginBottom = (h * (k - 1)) + 'px';
    ech.style.marginRight = (w * (k - 1)) + 'px';
    sc.classList.toggle('reel', S.zoom === '100');
  }
  window.addEventListener('resize', echelle);

  window.FIDJU = { etat: S, t: t, STATUTS: STATUTS };
  lireHash();
})();
