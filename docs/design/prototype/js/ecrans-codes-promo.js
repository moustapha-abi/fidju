/* FIDJU — prototype : codes promotionnels (L1-PRC-02, issue #818, proposition 74).
   App passager : bloc « code promo » de l'écran « Prix et paiement ». Back-office : rubrique réservée à l'administrateur.
   Textes d'interface dans i18n.js (clés p.pr.* et bo.pr.*) ; restent écrites ici les données fictives et les formats.
   Contrat : createPriceEstimate, createPassengerRide, listPromoCodes, createPromoCode, getPromoCode, updatePromoCode,
   listPromoCodeRedemptions. Aucune règle métier ajoutée : ce qui n'est pas décidé est marqué entre crochets. */
(function () {
  var E = window.ECRANS = window.ECRANS || {};
  var esc = function (s) { return ui.esc(s); };
  var f = function (n) { return ui.fcfa(n); };
  var T;
  var t = function (cle, vars) { return esc(T(cle, vars)); };
  function aFixer(cle) { return '<mark class="pr-afixer">' + t(cle) + '</mark>'; }

  /* ---------- App passager : bloc du code sur l'écran prix ---------- */

  var AVIS = {
    invalide: 'p.pr.invalide', inconnu: 'p.pr.inconnu', expire: 'p.pr.expire', pasencore: 'p.pr.pasEncore',
    epuise: 'p.pr.epuise', deja: 'p.pr.dejaUtilise', injoignable: 'p.pr.nonVerifie'
  };

  function ligneAjout(c, act, go) {
    return '<button type="button" class="lien-ligne" ' + (act ? 'data-act="' + act + '"' : 'data-go="' + go + '"') + '>' + ic('tarif', 20) + '<span>' + c.t('p.prix.promoAjout') + '</span>' + ic('plus', 20) + '</button>';
  }
  function avis(icone, texte, extra, role) {
    return '<div class="pr-avis" role="' + (role || 'alert') + '">' + ic(icone, 22) + '<div><p>' + texte + '</p>' + (extra || '') + '</div></div>';
  }
  function boutonConnexion(c) {
    return '<button type="button" class="btn btn-s btn-court pr-cnx" data-go="promo-apres-connexion">' + c.t('p.pr.seConnecter') + '</button>';
  }

  window.PROMO_BLOC = function (c, d) {
    /* Le bloc touché est amené dans la zone visible (le volet défile sous un petit écran) */
    setTimeout(function () {
      var z = document.querySelector('.volet-defile'), b = z && z.querySelector('[data-pr-voir]');
      if (!b) return;
      var bas = b.getBoundingClientRect().bottom, zb = z.getBoundingClientRect().bottom;
      var k = z.getBoundingClientRect().height / z.offsetHeight || 1;
      if (bas > zb) z.scrollTop += (bas - zb) / k + 8;
    }, 0);
    if (d.promo) {
      return '<div class="pr-bloc" data-pr-voir>' +
        (d.promoPrixMaj ? '<p class="msg msg-info" role="status">' + ic('info', 20) + '<span>' + c.t('p.pr.connecte') + '</span></p>' : '') +
        '<div class="promo-ok" role="status">' + ic('tarif', 20) + '<span>' + c.t('p.prix.promoOk', { code: d.promo }) + '</span><b>−' + ui.fcfa(ui.reduction(d)) + '</b>' +
        '<button type="button" class="lien" data-act="promo-retirer">' + c.t('commun.retirer') + '</button></div></div>';
    }
    /* Visiteur : variantes de placement. C : aucune ligne avant la connexion. B : invitation sans champ */
    if (d.visiteur && d.promoPlace === 'C') return '';
    if (d.visiteur && d.promoPlace === 'B') {
      if (!d.promoSaisie) return ligneAjout(c, 'promo-ouvrir');
      return '<div class="pr-bloc" data-pr-voir>' + avis('cadenas', c.t('p.pr.visiteurSansChamp'), boutonConnexion(c), 'status') + '</div>';
    }
    if (!d.promoSaisie) return ligneAjout(c, 'promo-ouvrir');
    var verif = !!d.promoVerif;
    var h = '<div class="pr-bloc" data-pr-voir><div class="promo-saisie"><label class="champ petit">' + ic('tarif', 20) + '<input id="code-promo" type="text" autocapitalize="characters" autocomplete="off" maxlength="30" value="' + ui.esc(d.promoValeur != null ? d.promoValeur : 'BIENVENUE') + '" aria-label="' + c.t('p.prix.promoAjout') + '"' + (verif ? ' readonly' : '') + '></label>' +
      '<button type="button" class="btn btn-n btn-court" data-act="promo-appliquer"' + (verif ? ' disabled aria-disabled="true"' : '') + '>' + c.t('commun.appliquer') + '</button></div>';
    if (verif) h += '<p class="msg msg-info" role="status"><span class="disque-noir">' + ui.spinner(18, true) + '</span><span>' + c.t('p.pr.verification') + '</span></p>';
    else if (d.promoAvis === 'visiteur') h += avis('cadenas', c.t('p.pr.visiteur'), boutonConnexion(c), 'status');
    else if (d.promoErreur === 'p.prix.promoHl') h += avis('horsreseau', c.t('p.prix.promoHl'));
    else if (d.promoErreur) h += avis('info', c.t(d.promoErreur));
    else if (d.promoAvis && AVIS[d.promoAvis]) h += avis('info', c.t(AVIS[d.promoAvis], { m: ui.fcfa(ui.prix(d)) }));
    return h + '</div>';
  };

  /* Pied du volet : rappel du montant dû à côté du bouton, refus reçu à la commande, commande pendant la vérification */
  window.PROMO_PIED = function (c, d) {
    var h = '';
    if (d.promoRefusCmd) h += avis('info', c.t('p.pr.refusCommande', { m: ui.fcfa(ui.prix(d)) }));
    else if (d.promo) h += '<p class="pr-du" role="status"><span>' + c.t('p.pr.reduction', { r: ui.fcfa(ui.reduction(d)) }) + '</span><b>' + c.t('p.pr.aPayer', { m: ui.fcfa(ui.du(d)) }) + '</b></p>';
    return h;
  };
  window.PROMO_BOUTON = function (c, d) {
    if (d.promoVerif) return '<button type="button" class="btn btn-p" disabled aria-disabled="true">' + c.t('p.prix.commander') + '</button>';
    if (d.promoRefusCmd) return '<button type="button" class="btn btn-p" data-go="recherche">' + c.t('p.pr.commanderA', { m: ui.fcfa(ui.prix(d)) }) + '</button>';
    /* Visiteur qui a saisi un code : « Commander » ouvre la connexion, puis revient au prix vérifié (rien n'est commandé d'office) */
    if (d.visiteur && d.promoSaisie && d.promoPlace !== 'B') return '<button type="button" class="btn btn-p" data-go="promo-apres-connexion">' + c.t('p.prix.commander') + '</button>';
    return null;
  };

  /* Choix ouvert : réduction égale au prix, si elle est autorisée. Rien à payer, aucun mode de paiement à choisir */
  E.p_promo_gratuit = function (c, d) {
    T = c.t;
    var W = window.carte.W, tr = window.carte.trajets.moiMarche;
    return carte({ w: 390, h: 844, vue: window.carte.centre(470, 440, 1.1, 390, 844, 195, 172), trajets: [{ p: tr }], moi: {}, arrivee: { p: W.marche } }) +
      ui.barreTel(c, 'carte') +
      '<div class="p-entete"><button type="button" class="pastille" data-go="accueil">' + ic('retour', 22) + '<span>' + c.t('commun.retour') + '</span></button></div>' +
      '<section class="volet volet-prix"><div class="volet-defile">' +
      '<div class="offre"><span class="offre-ic">' + ic('tricycle', 30) + '</span><div><b>' + c.t('p.prix.offre') + '</b><span>' + c.t('p.prix.places') + '</span><small>' + c.t('p.prix.fixe') + '</small></div>' +
      '<div class="offre-prix"><s>' + ui.fcfa(500) + '</s><b>' + ui.fcfa(0) + '</b><small>' + c.t('p.prix.du') + '</small></div></div>' +
      '<div class="promo-ok" role="status">' + ic('tarif', 20) + '<span>' + c.t('p.prix.promoOk', { code: 'DEMO-GRATUIT' }) + '</span><b>−' + ui.fcfa(500) + '</b></div>' +
      '<p class="msg msg-info">' + ic('info', 20) + '<span>' + c.t('p.pr.rienAPayer') + '</span></p>' +
      '<p>' + aFixer('p.pr.aTrancherGratuit') + '</p>' +
      '</div><div class="volet-pied"><button type="button" class="btn btn-p" data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '">' + c.t('p.prix.commander') + '</button></div></section>';
  };

  /* ---------- Back-office ---------- */

  var NAV = [['flotte', 'bo.fs.nav.flotte'], ['chauffeurs', 'bo.fs.nav.chauffeurs'], ['caisse', 'bo.fs.nav.caisse'], ['vehicules', 'bo.fs.nav.vehicules'], ['tarifs', 'bo.fs.nav.tarifs'], ['promos', 'bo.pr.nav'], ['attribution', 'bo.fs.nav.attribution'], ['paiement', 'bo.fs.nav.paiement'], ['escalade', 'bo.fs.nav.escalade'], ['suivi', 'bo.fs.nav.suivi'], ['comptes', 'bo.fs.nav.comptes']];

  function coque(c, o) {
    var role = o.role || 'admin';
    return window.FSB(c, { role: role, actif: 'promos', nav: role === 'admin' ? NAV : null, liens: { promos: 'prl-liste' }, contenu: o.contenu, volet: o.volet });
  }

  /* Exemples fictifs : les codes du lancement, leurs valeurs, périodes et nombres d'usages sont à fournir par le client */
  var CODES = [
    { code: 'BIENVENUE', lib: 'Exemple : lancement', type: 'montant', val: 100, debut: '01/10/2026 00:00', fin: '31/12/2026 00:00', total: 50, parp: 1, usages: 4, actif: true, par: 'Administrateur démo', le: '28/09/2026 · 16:12' },
    { code: 'DEMO-MARCHE', lib: 'Exemple : partenaire', type: 'pourcent', val: 20, debut: '15/11/2026 00:00', fin: null, total: null, parp: 2, usages: 0, actif: true, par: 'Administrateur démo', le: '20/09/2026 · 09:40' },
    { code: 'DEMO-RENTREE', lib: 'Exemple : campagne passée', type: 'montant', val: 50, debut: '01/09/2026 00:00', fin: '01/10/2026 00:00', total: 30, parp: 1, usages: 30, actif: true, par: 'Administrateur démo', le: '30/08/2026 · 11:05' },
    { code: 'DEMO-ESSAI', lib: null, type: 'montant', val: 100, debut: '01/10/2026 00:00', fin: null, total: 10, parp: 1, usages: 2, actif: false, par: 'Administrateur démo', le: '29/08/2026 · 17:30' }
  ];
  var MAINTENANT = '23/10/2026 10:24';
  function cle(s) { var m = /^(\d\d)\/(\d\d)\/(\d{4}) (\d\d):(\d\d)$/.exec(s || ''); return m ? m[3] + m[2] + m[1] + m[4] + m[5] : null; }
  window.PR_CLE = cle;
  window.PR_EXISTE = function (code) { return CODES.some(function (x) { return x.code === code; }); };

  /* Code montré par la page de détail : celui de la liste, avec les changements faits dans le prototype */
  function leCode(d) {
    var code = d.prCode || 'BIENVENUE', base = CODES.filter(function (x) { return x.code === code; })[0], x = {}, k;
    if (base) for (k in base) x[k] = base[k];
    else x = { code: code, lib: null, type: 'montant', val: 100, debut: '01/11/2026 00:00', fin: null, total: null, parp: null, usages: 0, actif: true, par: 'Administrateur démo', le: '23/10/2026 · 10:24', neuf: true };
    var m = (d.prMaj || {})[code];
    if (m) for (k in m) x[k] = m[k];
    return x;
  }
  window.PR_LE_CODE = leCode;

  function reduc(x) { return x.type === 'pourcent' ? x.val + ' %' : f(x.val); }
  function periode(x) { return t('bo.pr.du', { d: x.debut }) + '<span class="fsb-sub pr-sub">' + (x.fin ? t('bo.pr.jusquau', { d: x.fin }) : t('bo.pr.sansFin')) + '</span>'; }
  function usages(x) { return x.total ? t('bo.pr.usagesSur', { n: x.usages, total: x.total }) : x.usages + '<span class="fsb-sub pr-sub">' + t('bo.pr.sansLimite') + '</span>'; }
  function statut(x) {
    var badge = x.actif ? '<span class="fsb-badge fsb-b-ouvert">' + t('bo.pr.actif') + '</span>' : '<span class="fsb-badge fsb-b-ferme">' + t('bo.pr.inactif') + '</span>';
    var note = x.fin && cle(x.fin) <= cle(MAINTENANT) ? 'bo.pr.terminee' : (cle(x.debut) > cle(MAINTENANT) ? 'bo.pr.aVenir' : (x.total && x.usages >= x.total ? 'bo.pr.epuise' : null));
    return badge + (note ? '<span class="fsb-sub pr-sub">' + t(note) + '</span>' : '');
  }

  function bouton(txt, o) {
    o = o || {};
    return '<button type="button" class="fsb-b ' + (o.p ? 'fsb-b-p' : 'fsb-b-s') + (o.cl ? ' ' + o.cl : '') + '"' + (o.go ? ' data-go="' + o.go + '"' : '') + (o.act ? ' data-act="' + o.act + '"' : '') + (o.v ? ' data-v="' + o.v + '"' : '') + (o.dis ? ' disabled aria-disabled="true"' : '') + (o.aria ? ' aria-label="' + o.aria + '"' : '') + '>' + (o.ic ? ic(o.ic, 20) : '') + txt + '</button>';
  }
  function msg(genre, titre, texte, extra) {
    var classe = { av: 'fsb-msg-av', er: 'fsb-msg-er', ok: 'fsb-msg-ok', in: 'fsb-msg-in' }[genre];
    var icone = { av: 'alerte', er: 'alerte', ok: 'valide', in: 'info' }[genre];
    return '<div class="fsb-msg ' + classe + '" role="' + (genre === 'er' ? 'alert' : 'status') + '">' + ic(icone, 22) + '<div>' + (titre ? '<b>' + titre + '</b>' : '') + (texte ? (genre === 'ok' ? ' ' + texte : '<p>' + texte + '</p>') : '') + (extra || '') + '</div></div>';
  }

  /* Liste */
  function pageListe(d) {
    var etat = d.prListe || null;
    var tete = '<header class="fsb-entete pr-entete"><div><h1>' + t('bo.pr.titre') + '</h1><p>' + t('bo.pr.intro') + '</p></div>' + bouton(t('bo.pr.creer'), { p: true, ic: 'plus', act: 'prNouveau' }) + '</header>';
    if (d.prNotice) tete += '';
    var filtres = '<div class="pr-filtres"><div class="pr-segments" role="radiogroup" aria-label="' + t('bo.pr.filtre') + '">' +
      ['tous', 'actifs', 'inactifs'].map(function (k) {
        var on = (d.prFiltre || 'tous') === k;
        return '<button type="button" role="radio" aria-checked="' + on + '" class="pr-seg' + (on ? ' on' : '') + '" data-act="prFiltre" data-v="' + k + '">' + t('bo.pr.filtre.' + k) + '</button>';
      }).join('') + '</div>' +
      '<div class="fsb-saisie pr-rech"><input id="pr-rech" type="text" maxlength="30" aria-label="' + t('bo.pr.rechercher') + '" placeholder="' + t('bo.pr.rechercher') + '" value="' + esc(d.prRech || '') + '"></div>' +
      bouton(t('bo.pr.chercher'), { act: 'prChercher', ic: 'recherche' }) + '</div>';
    var corps;
    if (etat === 'chargement') corps = '<p class="fsb-attente" role="status"><span class="fsb-spin" aria-hidden="true"></span>' + t('bo.pr.chargement') + '</p>';
    else if (etat === 'erreur') corps = msg('av', t('bo.pr.erreurTitre'), t('bo.pr.erreurTexte')) + '<div class="pr-apres">' + bouton(t('bo.pr.reessayer'), { act: 'prRelire', ic: 'actualiser' }) + '</div>';
    else if (etat === 'vide') corps = '<div class="pr-vide">' + ic('tarif', 32) + '<b>' + t('bo.pr.videTitre') + '</b><p>' + t('bo.pr.videTexte') + '</p>' + bouton(t('bo.pr.creer'), { p: true, ic: 'plus', act: 'prNouveau' }) + '</div>';
    else {
      /* Codes d'exemple, puis ceux créés dans le prototype */
      var crees = Object.keys(d.prMaj || {}).filter(function (code) { return !window.PR_EXISTE(code); });
      var l = CODES.map(function (x) { return x.code; }).concat(crees).map(function (code) { return leCode({ prCode: code, prMaj: d.prMaj }); }).filter(function (x) {
        if (d.prRech) return x.code === d.prRech.toUpperCase();
        return d.prFiltre === 'actifs' ? x.actif : (d.prFiltre === 'inactifs' ? !x.actif : true);
      });
      corps = !l.length ? '<div class="pr-vide">' + ic('recherche', 32) + '<b>' + t('bo.pr.aucun', { code: d.prRech || '' }) + '</b><p>' + t('bo.pr.aucunTexte') + '</p>' + bouton(t('bo.pr.effacer'), { act: 'prEffacer' }) + '</div>'
        : '<table class="fsb-table"><caption class="fsb-cache">' + t('bo.pr.titre') + '</caption><thead><tr>' +
          ['code', 'reduction', 'periode', 'usages', 'statut'].map(function (k) { return '<th scope="col">' + t('bo.pr.col.' + k) + '</th>'; }).join('') + '<th scope="col"><span class="fsb-cache">' + t('bo.pr.col.action') + '</span></th></tr></thead><tbody>' +
          l.map(function (x) {
            return '<tr><th scope="row" class="pr-code">' + esc(x.code) + (x.lib ? '<span class="fsb-sub">' + esc(x.lib) + '</span>' : '') + '</th><td class="fsb-fort">' + reduc(x) + '</td><td>' + periode(x) + '</td><td>' + usages(x) + '</td><td>' + statut(x) + '</td>' +
              '<td><button type="button" class="fsb-lienact pr-voir" data-act="prVoir" data-v="' + x.code + '" aria-label="' + t('bo.pr.voirAria', { code: x.code }) + '">' + t('bo.pr.voir') + '</button></td></tr>';
          }).join('') + '</tbody></table>';
    }
    return tete + '<p class="pr-exemples">' + aFixer('bo.pr.exemples') + '</p><section class="fsb-bloc">' + (etat === 'vide' ? '' : filtres) + corps + '</section>';
  }

  E.bo_promo_liste = function (c, d) { T = c.t; return coque(c, { contenu: pageListe(d) }); };

  E.bo_promo_refus = function (c, d) {
    T = c.t;
    return coque(c, { role: 'operateur', contenu: '<header class="fsb-entete"><h1>' + t('bo.pr.titre') + '</h1></header><section class="fsb-bloc">' +
      msg('in', t('bo.fs.accesTitre'), t('bo.pr.refus')) + '<div class="pr-apres"><button type="button" class="fsb-b fsb-b-p" data-toast="' + t('proto.nonPrototype') + '">' + t('bo.fs.accueil') + '</button></div></section>' });
  };

  /* Détail : résumé, puis deux onglets (usages, journal des modifications) */
  var USAGES = [
    { le: '23/10/2026 · 09:58', tel: '12', course: 'C-DEMO-1018', saisi: 'passager', red: 100, libere: false },
    { le: '22/10/2026 · 18:20', tel: '47', course: 'C-DEMO-0991', saisi: 'operateur', red: 100, libere: false },
    { le: '21/10/2026 · 12:03', tel: '08', course: 'C-DEMO-0954', saisi: 'passager', red: 100, libere: true, libLe: '21/10/2026 · 12:09' },
    { le: '19/10/2026 · 07:45', tel: '31', course: 'C-DEMO-0902', saisi: 'passager', red: 100, libere: false },
    { le: '12/10/2026 · 17:15', tel: '55', course: 'C-DEMO-0764', saisi: 'passager', red: 100, libere: false }
  ];
  function masque(fin) { return '+221\u00a077\u00a0•••\u00a0••\u00a0' + fin; }

  function journal(x, d) {
    var admin = 'Administrateur démo';
    var l = [];
    (d.prJournal || []).filter(function (j) { return j.code === x.code; }).forEach(function (j) { l.push(j); });
    if (x.code === 'BIENVENUE') {
      l.push({ le: '05/10/2026 · 08:50', qui: admin, champ: 'bo.pr.champ.total', avant: '30', apres: '50' });
      l.push({ le: '28/09/2026 · 16:20', qui: admin, champ: 'bo.pr.champ.fin', avant: '30/11/2026 00:00', apres: '31/12/2026 00:00' });
    }
    l.push({ le: x.le, qui: x.par, champ: 'bo.pr.champ.creation', avant: null, apres: null });
    return l;
  }

  function onglets(d) {
    var o = d.prOnglet || 'usages';
    return '<div class="pr-onglets" role="tablist">' + ['usages', 'journal'].map(function (k) {
      return '<button type="button" role="tab" aria-selected="' + (o === k) + '" class="pr-onglet' + (o === k ? ' on' : '') + '" data-act="prOnglet" data-v="' + k + '">' + t('bo.pr.onglet.' + k) + '</button>';
    }).join('') + '</div>';
  }

  function contenuUsages(x, d) {
    if (d.prUsages === 'erreur') return msg('av', t('bo.pr.usagesErreurTitre'), t('bo.pr.erreurTexte')) + '<div class="pr-apres">' + bouton(t('bo.pr.reessayer'), { act: 'prRelire', ic: 'actualiser' }) + '</div>';
    if (x.code !== 'BIENVENUE') {
      /* Seul le code BIENVENUE porte des usages d'exemple détaillés */
      if (!x.usages) return '<div class="pr-vide">' + ic('file', 32) + '<b>' + t('bo.pr.usagesVide') + '</b><p>' + t('bo.pr.usagesVideTexte') + '</p></div>';
      return '<p class="fsb-mute">' + t('bo.pr.usagesAutres') + '</p>';
    }
    return '<p class="fsb-intro pr-intro">' + t('bo.pr.usagesAide') + '</p><table class="fsb-table"><caption class="fsb-cache">' + t('bo.pr.onglet.usages') + '</caption><thead><tr>' +
      ['date', 'code', 'passager', 'course', 'saisi', 'reduction', 'etat'].map(function (k) { return '<th scope="col"' + (k === 'reduction' ? ' class="fsb-num"' : '') + '>' + t('bo.pr.u.' + k) + '</th>'; }).join('') + '</tr></thead><tbody>' +
      USAGES.map(function (u) {
        return '<tr><td>' + u.le + '</td><td class="fsb-fort">' + esc(x.code) + '</td><td>' + masque(u.tel) + '</td><td>' + u.course + '</td><td>' + t('bo.pr.saisi.' + u.saisi) + '</td><td class="fsb-num">' + f(u.red) + '</td>' +
          '<td>' + (u.libere ? '<span class="fsb-badge fsb-b-ferme">' + t('bo.pr.libere') + '</span><span class="fsb-sub">' + u.libLe + '</span>' : '<span class="fsb-badge fsb-b-ouvert">' + t('bo.pr.applique') + '</span>') + '</td></tr>';
      }).join('') + '</tbody></table>';
  }

  function contenuJournal(x, d) {
    var vide = '<span class="fsb-mute">—</span>';
    return '<p class="pr-exemples">' + aFixer('bo.pr.journalContrat') + '</p><table class="fsb-table pr-journal"><caption class="fsb-cache">' + t('bo.pr.onglet.journal') + '</caption><thead><tr>' +
      ['quand', 'qui', 'champ', 'avant', 'apres'].map(function (k) { return '<th scope="col">' + t('bo.pr.j.' + k) + '</th>'; }).join('') + '</tr></thead><tbody>' +
      journal(x, d).map(function (j) {
        /* L'état (actif, inactif) est gardé par sa clé de texte ; les autres valeurs sont des données */
        var val = function (v) { return v == null ? vide : (j.traduire ? t(v) : esc(v)); };
        return '<tr><td>' + j.le + '</td><td>' + esc(j.qui) + '</td><td class="fsb-fort">' + t(j.champ) + '</td><td>' + val(j.avant) + '</td><td>' + val(j.apres) + '</td></tr>';
      }).join('') + '</tbody></table>';
  }

  function pageDetail(d) {
    var x = leCode(d);
    var notice = d.prNotice ? msg('ok', t('bo.pr.ok.' + d.prNotice + 'Titre', { code: x.code }), t('bo.pr.ok.' + d.prNotice + 'Texte')) : '';
    var fiche = [
      [t('bo.pr.col.reduction'), reduc(x)],
      [t('bo.pr.col.periode'), t('bo.pr.du', { d: x.debut }) + '<small>' + (x.fin ? t('bo.pr.jusquau', { d: x.fin }) : t('bo.pr.sansFin')) + '</small>'],
      [t('bo.pr.col.usages'), x.total ? t('bo.pr.usagesSur', { n: x.usages, total: x.total }) : x.usages + '<small>' + t('bo.pr.sansLimite') + '</small>'],
      [t('bo.pr.parPassager'), x.parp ? String(x.parp) : t('bo.pr.sansLimite')],
      [t('bo.pr.cree'), x.le + '<small>' + esc(x.par) + '</small>']
    ];
    return '<div class="pr-retour"><button type="button" class="fsb-lienact" data-go="prl-liste">' + ic('retour', 18) + ' ' + t('bo.pr.retour') + '</button></div>' + notice +
      '<header class="fsb-entete pr-entete"><div><h1>' + esc(x.code) + ' ' + statut(x).replace('fsb-sub pr-sub', 'pr-note') + '</h1>' + (x.lib ? '<p>' + esc(x.lib) + '</p>' : '') + '</div><div class="pr-actions">' +
      bouton(t('bo.pr.modifier'), { p: true, act: 'prModifier' }) + bouton(t(x.actif ? 'bo.pr.desactiver' : 'bo.pr.activer'), { act: 'prBasculer' }) + '</div></header>' +
      '<section class="fsb-bloc"><dl class="pr-fiche">' + fiche.map(function (l) { return '<div><dt>' + l[0] + '</dt><dd>' + l[1] + '</dd></div>'; }).join('') + '</dl></section>' +
      '<section class="fsb-bloc">' + onglets(d) + '<div role="tabpanel">' + (d.prOnglet === 'journal' ? contenuJournal(x, d) : contenuUsages(x, d)) + '</div></section>';
  }

  E.bo_promo_detail = function (c, d) { T = c.t; return coque(c, { contenu: pageDetail(d) }); };

  /* ---------- Volet de création et de modification ---------- */

  function volet(titre, sous, corps, busy, retour) {
    return '<section class="fsb-volet" role="dialog" aria-modal="true" aria-labelledby="pr-vt"' + (busy ? ' aria-busy="true"' : '') + '>' +
      '<header class="fsb-vtete"><div><h2 id="pr-vt">' + titre + '</h2>' + (sous ? '<p>' + sous + '</p>' : '') + '</div>' +
      bouton(t('commun.fermer'), { go: retour, dis: busy, cl: 'fsb-b-petit' }) + '</header>' +
      '<div class="fsb-vcorps">' + corps + '</div></section>';
  }

  function champ(d, id, libelle, o) {
    o = o || {};
    var err = (d.prErr || {})[id], v = (d.prf || {})[id] || '';
    var aides = (o.aide ? '<p class="fsb-aide" id="pr-' + id + '-aide">' + o.aide + '</p>' : '');
    return '<div class="fsb-champ"><label for="pr-' + id + '">' + libelle + '</label>' +
      '<div class="fsb-saisie' + (err ? ' fsb-inv' : '') + (o.verrou ? ' pr-verrou' : '') + '"><input id="pr-' + id + '" data-pr="' + id + '" type="text" autocomplete="off"' + (o.num ? ' inputmode="numeric"' : '') + (o.max ? ' maxlength="' + o.max + '"' : '') + ' value="' + esc(v) + '"' + (o.ph ? ' placeholder="' + o.ph + '"' : '') + (o.verrou ? ' readonly aria-readonly="true"' : '') + (err ? ' aria-invalid="true"' : '') + ' aria-describedby="pr-' + id + '-aide' + (err ? ' pr-' + id + '-err' : '') + '">' +
      (o.unite ? '<span class="fsb-unite" aria-hidden="true">' + o.unite + '</span>' : '') + (o.verrou ? '<span class="fsb-unite">' + ic('cadenas', 18) + '</span>' : '') + '</div>' +
      (err ? '<p class="fsb-fe" id="pr-' + id + '-err" role="alert">' + ic('info', 18) + '<span>' + t(err) + '</span></p>' : '') + aides + '</div>';
  }

  function formulaire(d, mode) {
    var p = d.prf || {}, x = mode === 'modif' ? leCode(d) : null;
    var pourcent = p.type === 'pourcent';
    var utilise = x && x.usages > 0;
    var busy = d.prEnvoi === true;
    var h = '';
    var nbErr = Object.keys(d.prErr || {}).length;
    if (nbErr) h += msg('er', t(nbErr > 1 ? 'bo.pr.errTitrePlusieurs' : 'bo.pr.errTitreUne', { n: nbErr }), t('bo.pr.errTexte'));
    if (d.prRefus === 'existe') h += msg('av', t('bo.pr.existeTitre'), t('bo.pr.existeTexte', { code: p.code }));
    if (d.prRefus === 'nonmodifiable') h += msg('av', t('bo.pr.nonModifTitre'), t('bo.pr.nonModifTexte'));
    if (d.prRefus === 'serveur') h += msg('av', t('bo.pr.serveurTitre'), t('bo.pr.serveurTexte'));
    if (d.prRefus === 'incertain') h += msg('av', t('bo.pr.incertainTitre'), t(mode === 'modif' ? 'bo.pr.incertainModif' : 'bo.pr.incertainCreation'));

    if (mode === 'creation') {
      h += champ(d, 'code', t('bo.pr.champ.code'), { max: 30, aide: t('bo.pr.codeAide') + ' ' + aFixer('bo.pr.formatAFixer') });
      if (d.prRefus === 'existe') h = h.replace('class="fsb-saisie"><input id="pr-code"', 'class="fsb-saisie fsb-inv"><input aria-invalid="true" id="pr-code"');
    }
    h += champ(d, 'lib', t('bo.pr.champ.libelle') + ' <span class="fsb-mute">' + t('bo.pr.facultatif') + '</span>', { max: 200 });

    if (mode === 'creation') {
      h += '<fieldset class="pr-type"><legend>' + t('bo.pr.champ.type') + '</legend><div class="pr-segments" role="radiogroup">' + ['montant', 'pourcent'].map(function (k) {
        var on = (p.type || 'montant') === k;
        return '<button type="button" role="radio" aria-checked="' + on + '" class="pr-seg' + (on ? ' on' : '') + '" data-act="prType" data-v="' + k + '">' + t('bo.pr.type.' + k) + '</button>';
      }).join('') + '</div></fieldset>';
    }
    var couvre = /^\d+$/.test(p.val || '') && +p.val >= (pourcent ? 100 : 500);
    h += champ(d, 'val', t(pourcent ? 'bo.pr.champ.pourcent' : 'bo.pr.champ.montant'), {
      num: true, unite: pourcent ? '%' : 'FCFA', verrou: utilise,
      aide: utilise ? t('bo.pr.verrou') : (pourcent ? t('bo.pr.arrondiAide') + ' ' + aFixer('bo.pr.arrondiAFixer') : t('bo.pr.montantAide'))
    });
    if (couvre && !utilise) h += '<p>' + aFixer('bo.pr.gratuitAFixer') + '</p>';

    h += '<div class="pr-duo">' + champ(d, 'debut', t('bo.pr.champ.debut'), { ph: t('bo.pr.formatDate') }) + champ(d, 'fin', t('bo.pr.champ.fin') + ' <span class="fsb-mute">' + t('bo.pr.facultatif') + '</span>', { ph: t('bo.pr.formatDate') }) + '</div>' +
      '<p class="fsb-aide pr-serre">' + t('bo.pr.dateAide') + '</p>' +
      '<div class="pr-duo">' + champ(d, 'total', t('bo.pr.champ.total'), { num: true }) + champ(d, 'parp', t('bo.pr.champ.parp'), { num: true }) + '</div>' +
      '<p class="fsb-aide pr-serre">' + t('bo.pr.limiteAide') + ' ' + aFixer('bo.pr.limiteAFixer') + '</p>';

    if (mode === 'creation') {
      var actif = p.actif !== false;
      h += '<button type="button" class="pr-case" role="checkbox" aria-checked="' + actif + '" data-act="prActif"><span class="boite" aria-hidden="true">' + (actif ? ic('valide', 18) : '') + '</span><span>' + t('bo.pr.actifDes') + '</span></button>';
    } else h += '<p class="fsb-aide">' + t('bo.pr.modifAide') + '</p>';

    if (busy) h += '<p class="fsb-attente" role="status"><span class="fsb-spin" aria-hidden="true"></span>' + t('bo.pr.envoi') + '</p>';
    var renvoi = d.prRefus === 'incertain' || d.prRefus === 'serveur';
    h += '<div class="fsb-actions">' + bouton(t('commun.annuler'), { go: mode === 'creation' ? 'prl-liste' : 'prl-detail', dis: busy }) +
      bouton(t(busy ? 'bo.pr.envoi' : (renvoi ? 'bo.pr.reessayer' : (mode === 'creation' ? 'bo.pr.creerCode' : 'bo.pr.enregistrer'))), { p: true, act: mode === 'creation' ? 'prCreer' : 'prEnregistrer', dis: busy }) + '</div>';
    return volet(t(mode === 'creation' ? 'bo.pr.creer' : 'bo.pr.modifierTitre'), x ? t('bo.pr.modifSous', { code: x.code }) : '', h, busy, mode === 'creation' ? 'prl-liste' : 'prl-detail');
  }

  E.bo_promo_creation = function (c, d) { T = c.t; return coque(c, { contenu: pageListe(d), volet: formulaire(d, 'creation') }); };
  E.bo_promo_modif = function (c, d) { T = c.t; return coque(c, { contenu: pageDetail(d), volet: formulaire(d, 'modif') }); };

  E.bo_promo_desactiver = function (c, d) {
    T = c.t;
    var x = leCode(d), busy = d.prEnvoi === true;
    var h = (d.prRefus === 'serveur' ? msg('av', t('bo.pr.serveurTitre'), t('bo.pr.serveurTexte')) : '') +
      '<p class="fsb-confirm">' + t('bo.pr.desConfirme', { code: x.code }) + '</p>' +
      '<ul class="fsb-effets"><li>' + t('bo.pr.desEffet1') + '</li><li>' + t('bo.pr.desEffet2') + '</li><li>' + t('bo.pr.desEffet3') + '</li></ul>' +
      (busy ? '<p class="fsb-attente" role="status"><span class="fsb-spin" aria-hidden="true"></span>' + t('bo.pr.envoi') + '</p>' : '') +
      '<div class="fsb-actions">' + bouton(t('commun.annuler'), { go: 'prl-detail', dis: busy }) + bouton(t(d.prRefus === 'serveur' ? 'bo.pr.reessayer' : 'bo.pr.desactiver'), { p: true, act: 'prDesactiver', dis: busy }) + '</div>';
    return coque(c, { contenu: pageDetail(d), volet: volet(t('bo.pr.desTitre'), '', h, busy, 'prl-detail') });
  };
})();
