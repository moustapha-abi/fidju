/* FIDJU — prototype : remboursement d'une course (L1-PAY-03, issue #813, maquette) et ligne du reçu (L1-PAY-04).
   Back-office 1280 × 800 : volet de détail de la course (sections « Paiements » et « Remboursements »), saisie,
   confirmation et réponses du serveur. App passager : reçu d'une course remboursée.
   Textes dans i18n.js (clés bo.rb.* et p.rb.*) ; restent écrites ici les données fictives.
   Contrat : createRefund, listRefunds, getRideReceipt. Aucune règle métier ajoutée (proposition 73 du README de design). */
(function () {
  var E = window.ECRANS = window.ECRANS || {};
  var T;
  var esc = function (s) { return ui.esc(s); };
  var t = function (cle, vars) { return esc(T(cle, vars)); };
  var f = function (n) { return ui.fcfa(n); };
  var ecran = function (fn) { return function (c, d) { T = c.t; return fn(c, d); }; };

  /* Course fictive : 500 FCFA, Boucotte → Marché Saint-Maur */
  var COURSE = { le: '23/10/2026 · 10:24', client: 'Awa DÉMO', trajet: 'Boucotte → Marché Saint-Maur', du: 500 };
  var AGENT = { support: 'Support démo', admin: 'Administrateur démo' };

  /* Paiements réussis de la course selon le cas joué. « mixte » : deux paiements, chacun avec son remboursement (ADR 0081). */
  var PAIEMENTS = {
    wave: [{ id: 'w', mode: 'wave', montant: 500, ref: 'TEST-WAVE-000123', le: '23/10/2026 · 10:42' }],
    especes: [{ id: 'e', mode: 'especes', montant: 500, le: '23/10/2026 · 10:42' }],
    qr: [{ id: 'q', mode: 'waveQr', montant: 500, le: '23/10/2026 · 10:42' }],
    mixte: [{ id: 'q', mode: 'waveQr', montant: 200, le: '23/10/2026 · 10:41' }, { id: 'e', mode: 'especes', montant: 300, le: '23/10/2026 · 10:42' }]
  };
  function paiements(d) { return PAIEMENTS[d.rbCas || 'wave']; }
  function cible(d) { return paiements(d).filter(function (p) { return p.id === d.rbCible; })[0] || paiements(d)[0]; }
  function nomMode(p) { return t('bo.rb.' + p.mode); }
  /* Seul un paiement Wave en ligne peut être demandé à Wave : espèces et QR du marchand se tracent à la main (contrat) */
  function choixOuvert(p) { return p.mode === 'wave'; }
  function manuel(d) { return !choixOuvert(cible(d)) || d.rbComment === 'manuel'; }
  function montant(d) { return d.rbPartiel ? parseInt(d.rbMontant || '0', 10) : cible(d).montant; }
  /* Le parcours choisit la réponse simulée du serveur selon le mode de la saisie en cours */
  window.RB_MANUEL = manuel;

  /* ---------- Coque et page « Courses » derrière le volet ---------- */
  var N = function (l) { return l.map(function (k) { return [k, k === 'support' ? 'bo.rb.navSupport' : (k === 'attribution' ? 'bo.fs.nav.attribution' : 'bo.fs.nav.' + k)]; }); };
  /* Menus repris de backoffice/src/app/layout/navigation.ts */
  var ROLES = {
    support: { nom: AGENT.support, ini: 'SD', role: 'bo.rb.roleSupport', nav: N(['flotte', 'courses', 'vehicules', 'tarifs', 'paiement', 'support']) },
    admin: { nom: AGENT.admin, ini: 'AD', role: 'bo.fs.roleAdmin', nav: N(['flotte', 'chauffeurs', 'caisse', 'vehicules', 'tarifs', 'attribution', 'paiement', 'escalade', 'suivi', 'support', 'comptes']) },
    operateur: { nom: 'Opérateur démo', ini: 'OD', role: 'bo.ag.roleOperateur', nav: N(['flotte', 'courses', 'chauffeurs', 'vehicules', 'tarifs', 'attribution', 'paiement', 'escalade']) }
  };
  var peutRembourser = function (d) { return d.rbRole === 'support' || d.rbRole === 'admin'; };

  function pageCourses(c, d) {
    /* L'administrateur n'a pas la page « Courses » (navigation livrée) : son accès à la course reste à définir */
    if (d.rbRole === 'admin') return '<header class="fsb-entete"><h1>' + t('bo.rb.navSupport') + '</h1></header><section class="fsb-bloc"><p class="fsb-mute">' + t('bo.rb.adminAcces') + '</p></section>';
    var l = [
      [COURSE.le, COURSE.trajet, COURSE.client, true],
      ['23/10/2026 · 08:47', 'Escale → Gare routière', 'Client DÉMO'],
      ['23/10/2026 · 07:31', 'Lyndiane → Port', '—']
    ];
    return '<header class="fsb-entete"><h1>' + t('bo.fs.nav.courses') + '</h1><p>' + t('bo.rb.introCourses') + '</p></header>' +
      '<section class="fsb-bloc"><div class="fsb-tableau"><table class="fsb-table"><thead><tr><th scope="col">' + t('bo.courses.col.creeeLe') + '</th><th scope="col">' + t('bo.courses.col.statutCol') + '</th><th scope="col">' + t('bo.courses.col.trajet') + '</th><th scope="col">' + t('bo.courses.col.client') + '</th></tr></thead><tbody>' +
      l.map(function (r) { return '<tr' + (r[3] ? ' class="fsb-mis"' : '') + '><th scope="row" class="fsb-fort">' + r[0] + '</th><td><span class="fsb-badge rb-b-ok">' + t('bo.rb.payee') + '</span></td><td>' + r[1] + '</td><td>' + r[2] + '</td></tr>'; }).join('') +
      '</tbody></table></div></section>';
  }
  function coque(c, d, voletHtml) {
    return window.FSB(c, { r: ROLES[d.rbRole || 'support'], actif: d.rbRole === 'admin' ? 'support' : 'courses', contenu: pageCourses(c, d), volet: voletHtml });
  }
  function volet(titre, sous, corps, o) {
    o = o || {};
    return '<section class="fsb-volet" role="dialog" aria-modal="true" aria-labelledby="rb-vt"' + (o.busy ? ' aria-busy="true"' : '') + '>' +
      '<header class="fsb-vtete"><div><h2 id="rb-vt">' + titre + '</h2>' + (sous ? '<p>' + sous + '</p>' : '') + '</div>' +
      '<button type="button" class="fsb-b fsb-b-s fsb-b-petit" data-go="' + (o.go || 'rb-retour') + '"' + (o.busy ? ' disabled' : '') + '>' + t(o.libelle || 'bo.rb.fermer') + '</button></header>' +
      '<div class="fsb-vcorps"' + (o.defile ? ' data-rb-defile="' + o.defile + '"' : '') + '>' + corps + '</div></section>';
  }
  /* Le titre du détail porte déjà la date : « avecDate » la rappelle dans les volets de saisie */
  function sousCourse(avecDate) { return t(avecDate ? 'bo.rb.sousDate' : 'bo.rb.sous', { client: COURSE.client, trajet: COURSE.trajet, le: COURSE.le }); }
  function recap(l, classe) {
    return '<dl class="fsb-recap' + (classe ? ' ' + classe : '') + '">' + l.map(function (x) { return '<div><dt>' + x[0] + '</dt><dd>' + x[1] + '</dd></div>'; }).join('') + '</dl>';
  }
  function msg(type, titre, texte, extra) {
    var ico = type === 'ok' ? 'valide' : (type === 'in' ? 'info' : 'alerte');
    return '<div class="fsb-msg fsb-msg-' + type + '" role="' + (type === 'er' ? 'alert' : 'status') + '">' + ic(ico, 22) + '<div><b>' + titre + '</b>' + (texte ? (type === 'ok' ? ' ' + texte : '<p>' + texte + '</p>') : '') + (extra || '') + '</div></div>';
  }
  function actions(l) { return '<div class="fsb-actions">' + l.join('') + '</div>'; }
  function btn(classe, txt, o) {
    o = o || {};
    return '<button type="button" class="fsb-b ' + classe + '"' + (o.go ? ' data-go="' + o.go + '"' : '') + (o.act ? ' data-act="' + o.act + '"' : '') + (o.v ? ' data-v="' + o.v + '"' : '') + (o.aria ? ' aria-label="' + o.aria + '"' : '') + (o.dis ? ' disabled' : '') + '>' + txt + '</button>';
  }

  /* ---------- Historique ---------- */
  /* Les remboursements de la course sont gardés un à un (d.rbRembs, le plus ancien en tête), chacun rattaché à son paiement.
     L'historique, les cartes des paiements et le reçu en sont les agrégats : une part déjà remboursée ne se rembourse plus.
     Une saisie a un numéro (d.rbOp) : rejouer son résultat met à jour la même entrée, sans doublon. */
  function heure(min) { return '23/10/2026 · 11:' + (min < 10 ? '0' : '') + min; }
  function enCours(d) { return (d.rbRembs || []).filter(function (r) { return r.op === (d.rbOp || 0); })[0]; }
  /* Écrit la réponse simulée du serveur (d.rbHist) pour la saisie en cours */
  function poser(d) {
    d.rbRembs = (d.rbRembs || []).slice();
    var apres = d.rbHist === 'echec-ok';
    if (apres) {
      /* Étape ouverte sans la saisie : l'échec d'abord, puis la nouvelle tentative */
      if (!d.rbRembs.length) { d.rbHist = 'echec'; poser(d); d.rbHist = 'echec-ok'; }
      if (enCours(d) && enCours(d).st === 'FAILED') d.rbOp = (d.rbOp || 0) + 1;
    }
    var p = cible(d), r = enCours(d);
    var man = !apres && d.rbHist !== 'echec' && manuel(d);
    if (!r) {
      var rang = d.rbRembs.length;
      r = { op: d.rbOp || 0, pid: p.id, p: p, apresEchec: d.rbRembs.some(function (x) { return x.pid === p.id && x.st === 'FAILED'; }), min: (man ? 5 : 2) + 10 * rang };
      d.rbRembs.push(r);
    }
    r.montant = montant(d) || p.montant;
    r.mode = man ? 'MANUAL' : 'PROVIDER';
    r.par = AGENT[d.rbRole] || AGENT.support;
    r.motif = d.rbMotif;
    r.detail = man ? d.rbDetail : null;
    r.demande = heure(r.min);
    r.st = d.rbHist === 'attente' ? 'PENDING' : (d.rbHist === 'echec' ? 'FAILED' : 'SUCCEEDED');
    r.fin = r.st === 'PENDING' ? null : heure(r.min + (man ? 0 : (r.st === 'FAILED' || r.apresEchec ? 1 : 3)));
    r.ref = r.st === 'SUCCEEDED' && !man ? (r.apresEchec ? 'TEST-WAVE-R-000046' : 'TEST-WAVE-R-000045') : null;
    r.sansReponse = r.st === 'FAILED' && !!d.rbSansReponse;
    r.cause = r.st !== 'FAILED' ? null : (r.sansReponse ? 'Pas de réponse de Wave (exemple)' : 'Refusé par Wave : solde insuffisant (exemple)');
  }
  window.RB_POSER = poser;
  /* Lignes de l'historique (listRefunds?rideId), la plus récente en tête */
  function remboursements(d) { return (d.rbRembs || []).slice().reverse(); }
  function somme(d, p, st) {
    return remboursements(d).filter(function (r) { return r.pid === p.id && r.st === st; }).reduce(function (s, r) { return s + r.montant; }, 0);
  }
  /* Montant encore remboursable (contrat createRefund) : payé, moins réussis, moins en attente */
  function reste(d, p) { return p.montant - somme(d, p, 'SUCCEEDED') - somme(d, p, 'PENDING'); }
  window.RB_RESTE = function (d) { return reste(d, cible(d)); };

  function cartePaiement(d, p) {
    var rendu = somme(d, p, 'SUCCEEDED'), attente = somme(d, p, 'PENDING');
    var l = [[t('bo.rb.montant'), f(p.montant)]];
    if (p.ref) l.push([t('bo.rb.reference'), p.ref]);
    l.push([t('bo.rb.termineLe'), p.le]);
    if (rendu) l.push([t('bo.rb.rembourse'), f(rendu)]);
    if (attente) l.push([t('bo.rb.enAttenteMontant'), f(attente)]);
    var pied = '';
    if (peutRembourser(d)) {
      if (attente) pied = '<p>' + t('bo.rb.bloqueAttente') + '</p>';
      else if (rendu >= p.montant) pied = '<p>' + t('bo.rb.entierement') + '</p>';
      else pied = btn('fsb-b-s', t('bo.rb.rembourser'), { act: 'rbOuvrir', v: p.id, aria: t('bo.rb.rembourserAria', { mode: T('bo.rb.' + p.mode), montant: f(p.montant) }) });
    }
    return '<div class="rb-carte"><div class="rb-carte-tete"><span>' + nomMode(p) + '</span><span class="fsb-badge rb-b-ok">' + t('bo.rb.reussi') + '</span></div>' + recap(l) + pied + '</div>';
  }

  var BADGE = { PENDING: 'rb-b-attente', SUCCEEDED: 'rb-b-ok', FAILED: 'rb-b-echec' };
  function carteRemboursement(d, r, dernier) {
    var l = [[t('bo.rb.h.paiement'), nomMode(r.p) + ' · ' + t('bo.rb.md.' + r.mode)], [t('bo.rb.h.demande'), r.demande]];
    if (r.fin) l.push([t(r.st === 'FAILED' ? 'bo.rb.h.echec' : 'bo.rb.h.effectue'), r.fin]);
    if (r.ref) l.push([t('bo.rb.reference'), r.ref]);
    if (r.cause) l.push([t('bo.rb.h.cause'), esc(r.cause)]);
    l.push([t('bo.rb.h.par'), r.par]);
    l.push([t('bo.rb.h.motif'), esc(r.motif)]);
    if (r.detail) l.push([t('bo.rb.h.detail'), esc(r.detail)]);
    var pied = '';
    /* Nouvelle tentative seulement si l'échec est la dernière demande sur ce paiement */
    if (r.st === 'FAILED' && dernier) pied = (r.sansReponse ? msg('av', t('bo.rb.verifierWave')) : '') + btn('fsb-b-p', t('bo.rb.nouvelle'), { act: 'rbOuvrir', v: r.pid });
    if (r.st === 'PENDING') pied = btn('fsb-b-s', t('bo.rb.actualiser'), { act: 'rbActualiser' });
    return '<div class="rb-carte"><div class="rb-carte-tete"><span>' + f(r.montant) + '</span><span class="fsb-badge ' + BADGE[r.st] + '">' + t('bo.rb.st.' + r.st) + '</span></div>' + recap(l, 'rb-long') + pied + '</div>';
  }

  function historique(d) {
    if (!peutRembourser(d)) return '';
    var h = '<h3 class="rb-h3" id="rb-hist">' + t('bo.rb.historique') + '</h3>';
    if (d.rbLecture === 'chargement') return h + '<p class="fsb-attente" role="status"><span class="fsb-spin" aria-hidden="true"></span>' + t('bo.rb.histChargement') + '</p>';
    if (d.rbLecture === 'erreur') return h + msg('av', t('bo.rb.histErreur')) + '<div>' + btn('fsb-b-s', t('bo.rb.reessayer'), { act: 'rbActualiser' }) + '</div>';
    var l = remboursements(d);
    if (!l.length) return h + '<div class="rb-carte"><p>' + t('bo.rb.histVide') + '</p></div>';
    return h + l.map(function (r, i) { return carteRemboursement(d, r, l.map(function (x) { return x.pid; }).indexOf(r.pid) === i); }).join('');
  }

  function detail(c, d) {
    var message = '';
    if (d.rbSansMessage) message = '';
    else if (d.rbHist === 'ok' || d.rbHist === 'echec-ok') { var r = enCours(d) || remboursements(d)[0]; message = msg('ok', t('bo.rb.okTitre'), t('bo.rb.okTexte', { montant: f(r.montant), mode: T('bo.rb.' + r.p.mode) })); }
    else if (d.rbHist === 'attente') message = msg('av', t('bo.rb.attenteTitre'), t('bo.rb.attenteTexte'));
    else if (d.rbHist === 'echec') message = msg('av', t('bo.rb.echecTitre'), t('bo.rb.echecTexte'));
    var corps = message +
      recap([[t('bo.rb.recapStatut'), '<span class="fsb-badge rb-b-ok">' + t('bo.rb.payee') + '</span>'], [t('bo.rb.recapDu'), f(COURSE.du)]]) +
      '<h3 class="rb-h3" id="rb-pay">' + t('bo.rb.paiements') + '</h3>' + paiements(d).map(function (p) { return cartePaiement(d, p); }).join('') +
      historique(d);
    return coque(c, d, volet(t('bo.rb.voletTitre', { le: COURSE.le }), sousCourse(), corps, { defile: d.rbDefile }));
  }
  E.rb_detail = ecran(detail);

  /* ---------- Saisie ---------- */
  function zone(id, cle, aide, valeur, err) {
    return '<div class="fsb-champ"><label for="' + id + '">' + t(cle) + '</label>' +
      '<div class="fsb-saisie rb-texte' + (err ? ' fsb-inv' : '') + '"><textarea id="' + id + '" data-rb="' + id + '" rows="2" maxlength="1000" aria-required="true" aria-describedby="' + id + '-aide"' + (err ? ' aria-invalid="true"' : '') + '>' + esc(valeur || '') + '</textarea></div>' +
      (err ? '<p class="fsb-fe" role="alert">' + ic('info', 18) + '<span>' + err + '</span></p>' : '') +
      '<p class="fsb-aide" id="' + id + '-aide">' + t(aide) + '</p></div>';
  }
  function option(d, v, titre, aide) {
    var on = d.rbComment === v;
    return '<button type="button" role="radio" aria-checked="' + on + '" class="rb-option' + (on ? ' on' : '') + '" data-act="rbComment" data-v="' + v + '"><span class="rb-rond" aria-hidden="true"></span><span><b>' + t(titre) + '</b><small>' + t(aide) + '</small></span></button>';
  }
  E.rb_form = ecran(function (c, d) {
    var p = cible(d), e = d.rbErr || {};
    var hors = !c.online;
    var corps = recap([[t('bo.rb.f.paiement'), nomMode(p)], [t('bo.rb.f.paye'), f(p.montant)]]) +
      (d.rbPartiel
        ? '<div class="fsb-champ"><label for="rb-montant">' + t('bo.rb.f.montant') + '</label><div class="fsb-saisie' + (e.montant ? ' fsb-inv' : '') + '"><input id="rb-montant" data-rb="rb-montant" type="text" inputmode="numeric" autocomplete="off" value="' + esc(d.rbMontant || '') + '"><span class="fsb-unite">FCFA</span></div>' +
          (e.montant ? '<p class="fsb-fe" role="alert">' + ic('info', 18) + '<span>' + t('bo.rb.f.errMontant', { max: f(reste(d, p)) }) + '</span></p>' : '') + '<p class="fsb-aide">' + t('bo.rb.f.partielAide', { max: f(reste(d, p)) }) + '</p></div>'
        : '<div class="fsb-champ"><span class="fsb-mute">' + t('bo.rb.f.montant') + '</span><span class="rb-montant">' + f(p.montant) + '</span><p class="fsb-aide">' + t('bo.rb.f.total') + '</p></div>') +
      (choixOuvert(p)
        ? '<fieldset class="rb-choix" role="radiogroup"><legend>' + t('bo.rb.f.comment') + '</legend>' + option(d, 'wave', 'bo.rb.f.parWave', 'bo.rb.f.parWaveAide') + option(d, 'manuel', 'bo.rb.f.manuel', 'bo.rb.f.manuelAide') +
          (e.mode ? '<p class="fsb-fe" role="alert">' + ic('info', 18) + '<span>' + t('bo.rb.f.errMode') + '</span></p>' : '') + '</fieldset>'
        : msg('in', t(p.mode === 'especes' ? 'bo.rb.especes' : 'bo.rb.waveQr'), t(p.mode === 'especes' ? 'bo.rb.f.especesInfo' : 'bo.rb.f.qrInfo'))) +
      zone('rb-motif', 'bo.rb.f.motif', 'bo.rb.f.motifAide', d.rbMotif, e.motif ? t('bo.rb.f.errMotif') : '') +
      (manuel(d) ? zone('rb-detail', 'bo.rb.f.detail', 'bo.rb.f.detailAide', d.rbDetail, e.detail ? t('bo.rb.f.errDetail') : '') : '') +
      (hors ? msg('av', t('commun.sansReseau'), t('bo.rb.f.hl')) : '') +
      actions([btn('fsb-b-s', t('bo.rb.f.annuler'), { go: 'rb-retour' }), btn('fsb-b-p', t('bo.rb.f.verifier'), { act: 'rbVerifier', dis: hors })]);
    return coque(c, d, volet(t('bo.rb.formTitre'), sousCourse(true), corps, { libelle: 'bo.rb.retour', defile: d.rbDefile }));
  });

  /* ---------- Confirmation et envoi ---------- */
  function confirmation(c, d, busy) {
    var p = cible(d), man = manuel(d), m = montant(d) || p.montant;
    var l = [[t('bo.rb.f.paiement'), nomMode(p)], [t('bo.rb.c.mode'), t(man ? 'bo.rb.md.MANUAL' : 'bo.rb.md.PROVIDER')], [t('bo.rb.h.motif'), esc(d.rbMotif)]];
    if (man) l.push([t('bo.rb.h.detail'), esc(d.rbDetail)]);
    var effets = [t(man ? 'bo.rb.c.effetManuel' : 'bo.rb.c.effetWave'), t('bo.rb.c.effetCourse'), t('bo.rb.c.effetRecu')];
    if (p.mode === 'especes') effets.push(t('bo.rb.c.effetCaisse'));
    effets.splice(effets.length - (p.mode === 'especes' ? 1 : 0), 0, t('bo.rb.c.effetSms'));
    effets.push(t('bo.rb.c.effetDefinitif'));
    var corps = '<p class="fsb-confirm">' + t(man ? 'bo.rb.c.titreManuel' : 'bo.rb.c.titreWave', { montant: f(m) }) + '</p>' +
      recap(l, 'rb-long') + '<ul class="fsb-effets">' + effets.map(function (x) { return '<li>' + x + '</li>'; }).join('') + '</ul>' +
      (busy ? '<p class="fsb-attente" role="status"><span class="fsb-spin" aria-hidden="true"></span>' + t('bo.rb.c.envoi') + '</p>' : '') +
      (!c.online && !busy ? msg('av', t('commun.sansReseau'), t('bo.rb.f.hl')) : '') +
      actions([btn('fsb-b-s', t('bo.rb.c.modifier'), { go: 'rb-form', dis: busy }),
        busy ? btn('fsb-b-p', t('bo.rb.c.envoi'), { dis: true }) : btn('fsb-b-p', t(man ? 'bo.rb.c.enregistrer' : 'bo.rb.c.demander'), { act: 'rbEnvoyer', dis: !c.online })]);
    return coque(c, d, volet(t('bo.rb.formTitre'), sousCourse(true), corps, { libelle: 'bo.rb.retour', busy: busy }));
  }
  E.rb_confirme = ecran(function (c, d) { return confirmation(c, d, false); });
  E.rb_envoi = ecran(function (c, d) { return confirmation(c, d, true); });

  /* ---------- Refus et incertitudes ---------- */
  function refus(c, d, titre, texte, suite, boutons) {
    var p = cible(d);
    var corps = msg('av', t(titre), t(texte)) + (suite ? '<p class="fsb-texte">' + t(suite) + '</p>' : '') +
      recap([[t('bo.rb.f.paiement'), nomMode(p)], [t('bo.rb.f.montant'), f(montant(d) || p.montant)], [t('bo.rb.h.motif'), esc(d.rbMotif)]], 'rb-long') + actions(boutons);
    return coque(c, d, volet(t('bo.rb.formTitre'), sousCourse(true), corps, { libelle: 'bo.rb.retour' }));
  }
  function relire() { return btn('fsb-b-p', t('bo.rb.r.relire'), { go: 'rb-retour' }); }
  function renvoyer() { return btn('fsb-b-p', t('bo.rb.r.renvoyer'), { go: 'rb-envoi' }); }
  function revenir() { return btn('fsb-b-s', t('bo.rb.retour'), { go: 'rb-retour' }); }
  E.rb_r_pending = ecran(function (c, d) { return refus(c, d, 'bo.rb.r.pendingTitre', 'bo.rb.r.pendingTexte', 'bo.rb.r.pendingSuite', [relire()]); });
  E.rb_r_deja = ecran(function (c, d) { return refus(c, d, 'bo.rb.r.dejaTitre', 'bo.rb.r.dejaTexte', null, [relire()]); });
  E.rb_r_paiement = ecran(function (c, d) { return refus(c, d, 'bo.rb.r.paiementTitre', 'bo.rb.r.paiementTexte', null, [relire()]); });
  E.rb_r_fournisseur = ecran(function (c, d) { return refus(c, d, 'bo.rb.r.fournisseurTitre', 'bo.rb.r.fournisseurTexte', 'bo.rb.r.fournisseurSuite', [revenir(), btn('fsb-b-p', t('bo.rb.r.manuel'), { act: 'rbManuel' })]); });
  E.rb_r_502 = ecran(function (c, d) { return refus(c, d, 'bo.rb.r.wave502Titre', 'bo.rb.r.wave502Texte', null, [relire()]); });
  E.rb_r_incertain = ecran(function (c, d) { return refus(c, d, 'bo.rb.r.incertainTitre', 'bo.rb.r.incertainTexte', 'bo.rb.r.incertainConseil', [revenir(), renvoyer()]); });
  E.rb_r_serveur = ecran(function (c, d) { return refus(c, d, 'bo.rb.r.serveurTitre', 'bo.rb.r.serveurTexte', null, [revenir(), renvoyer()]); });
  E.rb_r_403 = ecran(function (c, d) { return refus(c, d, 'bo.rb.r.accesTitre', 'bo.rb.r.accesTexte', null, [revenir(), btn('fsb-b-p', t('bo.rb.r.accueil'), { act: 'rbAccueil' })]); });

  /* ---------- SMS au passager quand le remboursement est effectué (R3 B) : date et montant seuls, texte sans accent
     (ADR 0062), expéditeur « Fidju ». Écran de l'application SMS du téléphone, pas un écran FIDJU. ---------- */
  E.p_sms_rembourse = ecran(function (c, d) {
    var fait = (d.rbRembs || []).filter(function (r) { return r.st === 'SUCCEEDED'; }).slice(-1)[0];
    var quand = (fait ? fait.fin : '23/10/2026 · 11:05').split(' · ');
    var texte = T('p.rb.sms.texte', { montant: (fait ? fait.montant : montant(d) || cible(d).montant) + ' FCFA', date: quand[0] });
    return ui.barreTel(c) + '<div class="p-plein recu-page"><div class="rb-entete"><button type="button" class="rb-retour" data-toast="' + t('proto.nonPrototype') + '" aria-label="' + t('commun.retour') + '">' + ic('retour', 24) + '</button><h1>' + t('p.rb.sms.expediteur') + '</h1></div>' +
      '<div class="rb-sms"><small>' + t('p.rb.sms.recu', { heure: quand[1] }) + '</small><p>' + esc(texte) + '</p></div></div>';
  });

  /* ---------- App passager : reçu d'une course remboursée (getRideReceipt, champ refunds : date et montant seuls) ---------- */
  function teteRecu() {
    return '<div class="rb-entete"><button type="button" class="rb-retour" data-toast="' + t('proto.nonPrototype') + '" aria-label="' + t('commun.retour') + '">' + ic('retour', 24) + '</button><h1>' + t('p.rb.titre') + '</h1>' +
      '<img src="../logo/vectoriel/logo-fidju-sans-slogan.svg" alt="FIDJU" height="30"></div>';
  }
  E.p_recu_rembourse = ecran(function (c, d) {
    var cas = d.rbCas || 'wave';
    var especes = cas === 'especes';
    /* Remboursements réussis de tous les paiements, par date croissante (Receipt.refunds) : une demande en attente ou en
       échec n'y figure pas. Reçu ouvert sans saisie jouée : exemple d'un remboursement, ou de deux partiels (variante B). */
    var rembs = (d.rbRembs || []).filter(function (r) { return r.st === 'SUCCEEDED'; }).map(function (r) { return [r.fin, r.montant]; });
    if (!(d.rbRembs || []).length) rembs = d.rbPartiel ? [['23/10/2026 · 11:05', 100], ['24/10/2026 · 09:30', 200]] : [['23/10/2026 · 11:05', montant(d) || cible(d).montant]];
    var corps;
    if (d.rbRecu === 'chargement') corps = '<div class="rb-centre" role="status">' + ui.spinner(48) + '<p>' + t('p.rb.chargement') + '</p></div>';
    else if (d.rbRecu === 'erreur') corps = '<div class="rb-centre"><div class="icone-ronde jaune">' + ic('erreur', 30) + '</div><h2>' + t('p.rb.erreurTitre') + '</h2><p>' + t('p.rb.erreurTexte') + '</p><button type="button" class="btn btn-p" data-go="rb-recu">' + t('p.rb.reessayer') + '</button></div>';
    else {
      /* Paiement en deux parts (R6 B) : une ligne par part, sans ligne « Paiement » commune */
      var modes = cas === 'mixte'
        ? PAIEMENTS.mixte.map(function (p) { return [t('p.rb.part.' + p.mode), f(p.montant)]; })
        : [[t('p.recu.mode'), especes ? t('p.pay.especes') : 'Wave']];
      var lignes = [
        [t('p.recu.date'), '23/10/2026 · 10:42'],
        [t('p.depart'), 'Boucotte'],
        [t('p.arrivee'), 'Marché Saint-Maur'],
        [t('p.recu.prix'), f(500)],
        [t('p.recu.paye'), '<b class="recu-paye">' + f(500) + '</b>']
      ].concat(modes);
      if (cas === 'wave') lignes.push([t('p.recu.ref'), 'TEST-WAVE-000123']);
      var dl = function (l) { return '<dl>' + l.map(function (x) { return '<div><dt>' + x[0] + '</dt><dd>' + x[1] + '</dd></div>'; }).join('') + '</dl>'; };
      var bloc = rembs.map(function (r) { return [t('p.rb.ligne', { le: r[0] }), f(r[1])]; });
      if (rembs.length > 1) bloc.push([t('p.rb.total'), f(rembs.reduce(function (s, r) { return s + r[1]; }, 0))]);
      corps = '<div class="recu"><div class="recu-tete"><span>' + t('p.recu.recu') + ' · C-DEMO-1024</span><b>' + f(500) + '</b></div>' + dl(lignes) +
        (bloc.length ? '<section class="rb-recu"><h2>' + t('p.rb.section') + '</h2>' + dl(bloc) + '</section>' : '') +
        '<button type="button" class="lien-ligne" data-toast="' + esc(c.online ? T('p.recu.smsToast') : T('p.recu.smsFile')) + '">' + ic('sms', 20) + '<span>' + t('p.recu.sms') + '</span>' + ic('suivant', 20) + '</button></div>';
    }
    return ui.barreTel(c) + '<div class="p-plein recu-page">' + teteRecu() +
      (c.online ? '' : ui.horsLigne(c, 'p.rb.hl', { le: '23/10/2026 à 11:20' })) + corps + '</div>';
  });
})();
