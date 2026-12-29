/* FIDJU — prototype : issue d'un remboursement Wave resté « à vérifier », notée par le support (L1-PAY-03, issue #813, maquette).
   Back-office 1280 × 800 : bandeau du support sur « Courses », volet de détail de la course, saisie, confirmation, réponses.
   Contrat 3.38.0 : recordRefundOutcome (SUPPORT seul, choix 146 A ; une seule saisie, sans délai, choix 147 A), Refund,
   alerte REFUND_UNCONFIRMED. Aucune règle métier ajoutée (proposition 80 du README de design).
   Textes dans i18n-remboursement-issue.js (bo.ri.*) et i18n.js (bo.rb.*) ; restent écrites ici les données fictives. */
(function () {
  var E = window.ECRANS = window.ECRANS || {};
  var T;
  var esc = function (s) { return ui.esc(s); };
  var t = function (cle, vars) { return esc(T(cle, vars)); };
  var f = function (n) { return ui.fcfa(n); };
  var ecran = function (fn) { return function (c, d) { T = c.t; return fn(c, d); }; };

  var COURSE = { le: '23/10/2026 · 10:24', client: 'Awa DÉMO', trajet: 'Boucotte → Marché Saint-Maur', du: 500 };
  var AUTRE = { le: '23/10/2026 · 08:47', trajet: 'Escale → Gare routière' };
  /* Heures fictives ; les délais des renvois sont ceux de la configuration du cœur, jamais affichés */
  var DEMANDE = '23/10/2026 · 11:02', DERNIER = '23/10/2026 · 11:37', NOTE = '23/10/2026 · 14:10';
  var AGENT = { support: 'Support démo', admin: 'Administrateur démo' };

  var N = function (l) { return l.map(function (k) { return [k, k === 'support' ? 'bo.rb.navSupport' : 'bo.fs.nav.' + k]; }); };
  var ROLES = {
    support: { nom: AGENT.support, ini: 'SD', role: 'bo.rb.roleSupport', nav: N(['flotte', 'courses', 'vehicules', 'tarifs', 'paiement', 'support']) },
    admin: { nom: AGENT.admin, ini: 'AD', role: 'bo.fs.roleAdmin', nav: N(['flotte', 'chauffeurs', 'caisse', 'vehicules', 'tarifs', 'attribution', 'paiement', 'escalade', 'suivi', 'support', 'comptes']) }
  };

  function msg(type, titre, texte, extra) {
    var ico = type === 'ok' ? 'valide' : (type === 'in' ? 'info' : 'alerte');
    return '<div class="fsb-msg fsb-msg-' + type + '" role="' + (type === 'er' ? 'alert' : 'status') + '">' + ic(ico, 22) + '<div><b>' + titre + '</b>' + (texte ? (type === 'ok' ? ' ' + texte : '<p>' + texte + '</p>') : '') + (extra || '') + '</div></div>';
  }
  function btn(classe, txt, o) {
    o = o || {};
    return '<button type="button" class="fsb-b ' + classe + '"' + (o.go ? ' data-go="' + o.go + '"' : '') + (o.act ? ' data-act="' + o.act + '"' : '') + (o.toast ? ' data-toast="' + o.toast + '"' : '') + (o.aria ? ' aria-label="' + o.aria + '"' : '') + (o.dis ? ' disabled' : '') + '>' + txt + '</button>';
  }
  function actions(l) { return '<div class="fsb-actions">' + l.join('') + '</div>'; }
  function recap(l, classe) {
    return '<dl class="fsb-recap' + (classe ? ' ' + classe : '') + '">' + l.map(function (x) { return '<div><dt>' + x[0] + '</dt><dd>' + x[1] + '</dd></div>'; }).join('') + '</dl>';
  }

  /* ---------- Page « Courses » et bandeau du support (websocket.md 3.9 : « bandeau d'alertes du support ») ---------- */
  function bandeau(d) {
    if ((d.riRole || 'support') !== 'support') return '';
    if (d.riAlerte === 'erreur') return '<section class="fsb-bloc ri-alerte">' + msg('av', t('bo.ri.al.erreur'), '') + '<div>' + btn('fsb-b-s', t('bo.ri.al.reessayer'), { act: 'riRelire' }) + '</div></section>';
    /* L'alerte se ferme dès que le remboursement sort de « à vérifier » ; aucun accusé de réception */
    var l = [];
    if (d.riEtat === 'support') l.push([COURSE.le, DERNIER, 'ri-course']);
    if (d.riAlerte === 'deux') l.push([AUTRE.le, '23/10/2026 · 09:52', null]);
    if (!l.length) return '';
    return '<section class="ri-alerte fsb-msg fsb-msg-av" role="status" aria-labelledby="ri-al-t">' + ic('alerte', 24) + '<div><h2 id="ri-al-t">' + t(l.length > 1 ? 'bo.ri.al.plusieurs' : 'bo.ri.al.un', { n: l.length }) + '</h2><p>' + t('bo.ri.al.texte') + '</p><ul>' +
      l.map(function (x) {
        return '<li><span>' + t('bo.ri.al.ligne', { le: x[0], alerte: x[1] }) + '</span>' + btn('fsb-b-s', t('bo.ri.al.ouvrir'), { go: x[2], toast: x[2] ? null : t('proto.nonPrototype'), aria: t('bo.ri.al.ouvrirAria', { le: x[0] }) }) + '</li>';
      }).join('') + '</ul></div></section>';
  }
  function pageCourses(d) {
    if (d.riRole === 'admin') return '<header class="fsb-entete"><h1>' + t('bo.rb.navSupport') + '</h1></header>';
    var l = [[COURSE.le, COURSE.trajet, COURSE.client, true], [AUTRE.le, AUTRE.trajet, 'Client DÉMO'], ['23/10/2026 · 07:31', 'Lyndiane → Port', '—']];
    return '<header class="fsb-entete"><h1>' + t('bo.fs.nav.courses') + '</h1><p>' + t('bo.rb.introCourses') + '</p></header>' + bandeau(d) +
      '<section class="fsb-bloc"><div class="fsb-tableau"><table class="fsb-table"><thead><tr><th scope="col">' + t('bo.courses.col.creeeLe') + '</th><th scope="col">' + t('bo.courses.col.statutCol') + '</th><th scope="col">' + t('bo.courses.col.trajet') + '</th><th scope="col">' + t('bo.courses.col.client') + '</th></tr></thead><tbody>' +
      l.map(function (r) { return '<tr' + (r[3] ? ' class="fsb-mis"' : '') + '><th scope="row" class="fsb-fort">' + r[0] + '</th><td><span class="fsb-badge rb-b-ok">' + t('bo.rb.payee') + '</span></td><td>' + r[1] + '</td><td>' + r[2] + '</td></tr>'; }).join('') +
      '</tbody></table></div></section>';
  }
  function coque(c, d, volet) {
    return window.FSB(c, { r: ROLES[d.riRole || 'support'], actif: d.riRole === 'admin' ? 'support' : 'courses', liens: { courses: 'ri-alerte' }, contenu: pageCourses(d), volet: volet });
  }
  function volet(titre, sous, corps, o) {
    o = o || {};
    return '<section class="fsb-volet ri-volet" role="dialog" aria-modal="true" aria-labelledby="ri-vt"' + (o.busy ? ' aria-busy="true"' : '') + '>' +
      '<header class="fsb-vtete"><div><h2 id="ri-vt">' + titre + '</h2><p>' + sous + '</p></div>' +
      '<button type="button" class="fsb-b fsb-b-s fsb-b-petit" data-go="' + (o.go || 'ri-alerte') + '"' + (o.busy ? ' disabled' : '') + '>' + t(o.libelle || 'bo.rb.fermer') + '</button></header>' +
      '<div class="fsb-vcorps"' + (o.defile ? ' data-ri-defile="' + o.defile + '"' : '') + '>' + corps + '</div></section>';
  }
  function sous(avecDate) { return t(avecDate ? 'bo.rb.sousDate' : 'bo.rb.sous', { client: COURSE.client, trajet: COURSE.trajet, le: COURSE.le }); }

  /* ---------- Détail de la course ---------- */
  var BADGE = { renvois: ['rb-b-attente', 'bo.ri.st.UNCONFIRMED'], support: ['rb-b-attente', 'bo.ri.st.UNCONFIRMED'], effectue: ['rb-b-ok', 'bo.rb.st.SUCCEEDED'], wave: ['rb-b-ok', 'bo.rb.st.SUCCEEDED'], echec: ['rb-b-echec', 'bo.rb.st.FAILED'] };

  function cartePaiement(d) {
    var e = d.riEtat;
    var l = [[t('bo.rb.montant'), f(500)], [t('bo.rb.reference'), 'TEST-WAVE-000123'], [t('bo.rb.termineLe'), '23/10/2026 · 10:42']];
    var pied = '';
    if (e === 'effectue' || e === 'wave') { l.push([t('bo.rb.rembourse'), f(500)]); pied = '<p>' + t('bo.rb.entierement') + '</p>'; }
    else if (e === 'renvois' || e === 'support') { l.push([t('bo.rb.enAttenteMontant'), f(500)]); pied = '<p>' + t('bo.ri.bloque') + '</p>'; }
    else pied = btn('fsb-b-s', t('bo.rb.rembourser'), { toast: t('bo.ri.suite12'), aria: t('bo.rb.rembourserAria', { mode: 'Wave', montant: f(500) }) });
    return '<div class="rb-carte"><div class="rb-carte-tete"><span>' + t('bo.rb.wave') + '</span><span class="fsb-badge rb-b-ok">' + t('bo.rb.reussi') + '</span></div>' + recap(l) + pied + '</div>';
  }

  function carteRemboursement(d) {
    var e = d.riEtat, ouvert = e === 'renvois' || e === 'support';
    var support = (d.riRole || 'support') === 'support';
    var tete = '<div class="rb-carte-tete"><span>' + f(500) + '</span><span class="fsb-badge ' + BADGE[e][0] + '">' + t(BADGE[e][1]) + '</span></div>';
    var alerte = '';
    if (ouvert) {
      var boutons = e === 'support' && support ? btn('fsb-b-p', t('bo.ri.noter'), { act: 'riOuvrir' }) : '';
      alerte = '<div class="ri-verif"><p class="ri-verif-titre">' + t('bo.ri.cause.PROVIDER_TIMEOUT') + '</p><p>' + t(e === 'renvois' ? 'bo.ri.aideRenvois' : (support ? 'bo.ri.aideSupport' : 'bo.ri.aideAutre')) + '</p>' +
        (e === 'support' && !support ? '<p class="ri-seul">' + ic('cadenas', 18) + '<span>' + t('bo.ri.seulSupport') + '</span></p>' : '') +
        '<div class="ri-boutons">' + boutons + btn('fsb-b-s', t('bo.rb.actualiser'), { act: 'riRelire' }) + '</div></div>';
    }
    var l = [[t('bo.rb.h.paiement'), t('bo.rb.wave')], [t('bo.rb.c.mode'), t('bo.rb.md.PROVIDER')], [t('bo.rb.h.demande'), DEMANDE]];
    if (e === 'support') l.push([t('bo.ri.renvoisFinis'), DERNIER]);
    if (e === 'effectue') l.push([t('bo.rb.h.effectue'), NOTE], [t('bo.rb.reference'), esc(d.riRef)]);
    if (e === 'wave') l.push([t('bo.rb.h.effectue'), '23/10/2026 · 14:08'], [t('bo.rb.reference'), 'TEST-WAVE-R-000045']);
    if (e === 'echec') l.push([t('bo.rb.h.echec'), NOTE], [t('bo.rb.h.cause'), t('bo.ri.causeSupport')]);
    l.push([t('bo.rb.h.par'), AGENT.support]);
    var note = e === 'effectue' || e === 'echec';
    if (note) l.push([t('bo.ri.issuePar'), AGENT.support]);
    var blocs = (note ? '<div class="ri-texte"><p>' + t('bo.ri.verification') + '</p><p>' + esc(d.riCom) + '</p></div>' : '') +
      '<div class="ri-texte"><p>' + t('bo.rb.h.motif') + '</p><p>' + esc('Réclamation du passager (exemple fictif)') + '</p></div>';
    var pied = e === 'echec' ? btn('fsb-b-p', t('bo.ri.nouvelle'), { toast: t('bo.ri.suite12') }) : '';
    return '<div class="rb-carte">' + tete + alerte + recap(l, 'rb-long') + blocs + pied + '</div>';
  }

  E.ri_detail = ecran(function (c, d) {
    var message = '';
    if (d.riMessage && d.riEtat === 'effectue') message = msg('ok', t('bo.ri.ok.ouiTitre'), t('bo.ri.ok.oui'));
    if (d.riMessage && d.riEtat === 'echec') message = msg('av', t('bo.ri.ok.nonTitre'), t('bo.ri.ok.non'));
    var corps = message +
      recap([[t('bo.rb.recapStatut'), '<span class="fsb-badge rb-b-ok">' + t('bo.rb.payee') + '</span>'], [t('bo.rb.recapDu'), f(COURSE.du)]]) +
      '<h3 class="rb-h3" id="ri-pay">' + t('bo.rb.paiements') + '</h3>' + cartePaiement(d) +
      '<h3 class="rb-h3" id="ri-hist">' + t('bo.rb.historique') + '</h3>' + carteRemboursement(d);
    return coque(c, d, volet(t('bo.rb.voletTitre', { le: COURSE.le }), sous(), corps, { defile: d.riDefile }));
  });

  E.ri_alerte = ecran(function (c, d) { return coque(c, d, null); });

  /* ---------- Saisie ---------- */
  function erreur(texte, id) { return '<p class="fsb-fe"' + (id ? ' id="' + id + '"' : '') + ' role="alert">' + ic('info', 18) + '<span>' + texte + '</span></p>'; }
  function champ(id, cle, aide, valeur, err, long) {
    var commun = ' id="' + id + '" data-ri="' + id + '" aria-required="true" aria-describedby="' + id + '-aide"' + (err ? ' aria-invalid="true"' : '');
    return '<div class="fsb-champ"><label for="' + id + '">' + t(cle) + '</label>' +
      '<div class="fsb-saisie' + (long ? ' rb-texte' : '') + (err ? ' fsb-inv' : '') + '">' +
      (long ? '<textarea' + commun + ' rows="3" maxlength="1000">' + esc(valeur || '') + '</textarea>'
            : '<input type="text" autocomplete="off" maxlength="100"' + commun + ' value="' + esc(valeur || '') + '">') + '</div>' +
      (err ? erreur(err) : '') + '<p class="fsb-aide" id="' + id + '-aide">' + t(aide) + '</p></div>';
  }
  function option(d, v, titre, aide) {
    var on = d.riIssue === v;
    return '<button type="button" role="radio" aria-checked="' + on + '" class="rb-option' + (on ? ' on' : '') + '" data-act="riIssue" data-v="' + v + '"><span class="rb-rond" aria-hidden="true"></span><span><b>' + t(titre) + '</b><small>' + t(aide) + '</small></span></button>';
  }
  function demandeRecap() {
    return recap([[t('bo.rb.f.paiement'), t('bo.rb.wave')], [t('bo.ri.f.montant'), f(500)], [t('bo.ri.f.demande'), DEMANDE]]);
  }

  E.ri_saisie = ecran(function (c, d) {
    var e = d.riErr || {}, hors = !c.online;
    var corps = demandeRecap() + '<p class="fsb-texte">' + t('bo.ri.f.intro') + '</p>' +
      '<fieldset class="rb-choix" role="radiogroup"><legend>' + t('bo.ri.f.issue') + '</legend>' + option(d, 'SUCCEEDED', 'bo.ri.f.oui', 'bo.ri.f.ouiAide') + option(d, 'FAILED', 'bo.ri.f.non', 'bo.ri.f.nonAide') +
      (e.issue ? erreur(t('bo.ri.f.errIssue')) : '') + '</fieldset>' +
      (d.riIssue === 'SUCCEEDED' ? champ('ri-ref', 'bo.ri.f.ref', 'bo.ri.f.refAide', d.riRef, e.ref ? t('bo.ri.f.errRef') : '') : '') +
      champ('ri-com', 'bo.ri.f.com', 'bo.ri.f.comAide', d.riCom, e.com ? t(e.com === 'serveur' ? 'bo.ri.f.refuse' : 'bo.ri.f.errCom') : '', true) +
      (hors ? msg('av', t('commun.sansReseau'), t('bo.rb.f.hl')) : '') +
      actions([btn('fsb-b-s', t('bo.rb.f.annuler'), { go: 'ri-course' }), btn('fsb-b-p', t('bo.rb.f.verifier'), { act: 'riVerifier', dis: hors })]);
    return coque(c, d, volet(t('bo.ri.f.titre'), sous(true), corps, { libelle: 'bo.rb.retour', go: 'ri-course', defile: d.riDefile }));
  });

  /* ---------- Confirmation et envoi ---------- */
  function confirmation(c, d, busy) {
    var oui = d.riIssue === 'SUCCEEDED';
    var l = [[t('bo.rb.f.paiement'), t('bo.rb.wave')], [t('bo.ri.f.issue'), t(oui ? 'bo.ri.f.oui' : 'bo.ri.f.non')]];
    if (oui) l.push([t('bo.rb.reference'), esc(d.riRef)]);
    l.push([t('bo.ri.verification'), esc(d.riCom)]);
    var effets = (oui ? ['bo.ri.c.ouiStatut', 'bo.ri.c.ouiSms'] : ['bo.ri.c.nonStatut', 'bo.ri.c.nonLibere', 'bo.ri.c.nonSms']).concat(['bo.ri.c.rienWave', 'bo.ri.c.definitif']);
    var libelle = t(oui ? 'bo.ri.c.oui' : 'bo.ri.c.non');
    var corps = '<p class="fsb-confirm">' + t(oui ? 'bo.ri.c.titreOui' : 'bo.ri.c.titreNon', { montant: f(500) }) + '</p>' +
      (oui ? '' : msg('av', t('bo.ri.c.attention'), t('bo.ri.c.attentionTexte'))) +
      recap(l, 'rb-long') + '<ul class="fsb-effets">' + effets.map(function (x) { return '<li>' + t(x) + '</li>'; }).join('') + '</ul>' +
      (busy ? '<p class="fsb-attente" role="status"><span class="fsb-spin" aria-hidden="true"></span>' + t('bo.rb.c.envoi') + '</p>' : '') +
      (!c.online && !busy ? msg('av', t('commun.sansReseau'), t('bo.rb.f.hl')) : '') +
      actions([btn('fsb-b-s', t('bo.rb.c.modifier'), { go: 'ri-saisie', dis: busy }), btn('fsb-b-p', busy ? t('bo.rb.c.envoi') : libelle, busy ? { dis: true } : { act: 'riEnvoyer', dis: !c.online })]);
    return coque(c, d, volet(t('bo.ri.f.titre'), sous(true), corps, { libelle: 'bo.rb.retour', go: 'ri-course', busy: busy }));
  }
  E.ri_confirme = ecran(function (c, d) { return confirmation(c, d, false); });
  E.ri_envoi = ecran(function (c, d) { return confirmation(c, d, true); });

  /* ---------- Refus et incertitudes : la saisie reste lisible ---------- */
  function refus(c, d, titre, texte, suite, boutons) {
    var l = [[t('bo.ri.f.issue'), t(d.riIssue === 'SUCCEEDED' ? 'bo.ri.f.oui' : 'bo.ri.f.non')]];
    if (d.riIssue === 'SUCCEEDED') l.push([t('bo.rb.reference'), esc(d.riRef)]);
    l.push([t('bo.ri.verification'), esc(d.riCom)]);
    var corps = msg('av', t(titre), t(texte)) + (suite ? '<p class="fsb-texte">' + t(suite) + '</p>' : '') + recap(l, 'rb-long') + actions(boutons);
    return coque(c, d, volet(t('bo.ri.f.titre'), sous(true), corps, { libelle: 'bo.rb.retour', go: 'ri-course' }));
  }
  function relire() { return btn('fsb-b-p', t('bo.rb.r.relire'), { act: 'riRelireCourse' }); }
  function revenir() { return btn('fsb-b-s', t('bo.rb.retour'), { go: 'ri-course' }); }
  function renvoyer(c) { return btn('fsb-b-p', t('bo.ri.r.renvoyer'), { go: 'ri-envoi', dis: !c.online }); }
  E.ri_r_plus = ecran(function (c, d) { return refus(c, d, 'bo.ri.r.plusTitre', 'bo.ri.r.plus', 'bo.ri.r.plusSuite', [relire()]); });
  E.ri_r_404 = ecran(function (c, d) { return refus(c, d, 'bo.ri.r.introuvableTitre', 'bo.ri.r.introuvable', null, [relire()]); });
  E.ri_r_403 = ecran(function (c, d) { return refus(c, d, 'bo.ri.r.accesTitre', 'bo.ri.r.acces', null, [revenir(), btn('fsb-b-p', t('bo.rb.r.accueil'), { toast: t('proto.nonPrototype') })]); });
  E.ri_r_perdue = ecran(function (c, d) { return refus(c, d, 'bo.ri.r.perdueTitre', 'bo.ri.r.perdue', 'bo.ri.r.renvoyerAide', [revenir(), renvoyer(c)]); });
  E.ri_r_500 = ecran(function (c, d) { return refus(c, d, 'bo.ri.r.serveurTitre', 'bo.ri.r.serveur', 'bo.ri.r.renvoyerAide', [revenir(), renvoyer(c)]); });
})();
