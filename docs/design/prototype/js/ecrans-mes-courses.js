/* FIDJU — prototype : écran « Mes courses » de l'app passager, ouvert par un bouton de l'accueil, et accès au reçu
   (L1-PAY-04, issue #814, proposition 79 ; choix du titulaire du 29 décembre 2026).
   Liste : listRides (rôle PASSENGER, tri par date de création décroissante). Reçu : getRideReceipt, course PAYEE seulement.
   Données toutes fictives. */
(function () {
  var E = window.ECRANS = window.ECRANS || {};
  var LOGO = '<img class="mc-logo" src="../logo/vectoriel/logo-fidju-sans-slogan.svg" alt="FIDJU">';

  function btn(c, cle, icone, classe, attr) {
    return '<button type="button" class="btn ' + classe + '" ' + (attr || '') + '>' + (icone ? ic(icone, 22) : '') + c.t(cle) + '</button>';
  }

  /* Une course : la carte entière est le bouton quand une action existe, sinon elle n'est pas touchable */
  function carteCourse(c, r) {
    var ST = {
      recherche: ['noir', 'p.mc.st.recherche'], acceptee: ['noir', 'p.mc.st.acceptee'], surplace: ['noir', 'p.mc.st.surplace'],
      encourse: ['noir', 'p.mc.st.encourse'], terminee: ['jaune', 'p.mc.st.terminee'], payee: ['vert', 'p.mc.st.payee'], remboursee: ['gris', 'p.mc.st.remboursee'], annulee: ['gris', 'p.mc.st.annulee']
    }[r.st];
    /* Une course remboursée reste une course payée : son montant et son reçu restent */
    var payee = r.st === 'payee' || r.st === 'remboursee';
    var action = payee ? { cle: 'p.mc.recu', go: r.go || 'mc-recu', recu: r.recu }
      : r.st === 'annulee' ? null
      : r.st === 'terminee' ? { cle: 'p.mc.payer', toast: 'proto.mcEcranExistant' }
      : { cle: 'p.mc.voir', toast: 'proto.mcEcranExistant' };
    var lieux = r.efface
      ? '<span class="mc-efface">' + ic('info', 18) + '<span>' + c.t('p.mc.efface') + '</span></span>'
      : '<span class="mc-lieu"><i class="mc-pt" aria-hidden="true"></i><span><span class="mc-sr">' + c.t('p.mc.depart') + ' : </span>' + r.de + '</span></span>' +
        '<span class="mc-lieu"><i class="mc-pt fin" aria-hidden="true"></i><span><span class="mc-sr">' + c.t('p.mc.arrivee') + ' : </span>' + r.a + '</span></span>';
    var note = r.par ? '<span class="mc-note">' + c.t('p.mc.ann.' + r.par) + '</span>' : '';
    var dedans = '<span class="mc-tete"><span class="mc-date">' + r.date + '</span><span class="badge ' + ST[0] + '">' + c.t(ST[1]) + '</span></span>' +
      lieux + note +
      (action ? '<span class="mc-pied"><b class="mc-prix">' + (payee ? ui.fcfa(r.prix) : '') + '</b><span class="mc-action">' + c.t(action.cle) + ic('suivant', 18) + '</span></span>' : '');
    if (!action) return '<li><div class="mc-carte">' + dedans + '</div></li>';
    return '<li><button type="button" class="mc-carte" ' + (action.go ? (action.recu ? 'data-act="mcRecu" data-v="' + action.recu + '" ' : '') + 'data-go="' + action.go + '"' : 'data-toast="' + ui.esc(c.t(action.toast)) + '"') + '>' + dedans + '</button></li>';
  }

  var HISTORIQUE = [
    { st: 'payee', date: '23/10/2026 · 10:32', de: 'Boucotte, près de la pharmacie', a: 'Marché Saint-Maur', prix: 400, recu: 'r23' },
    { st: 'remboursee', date: '22/10/2026 · 09:40', de: 'Gare routière', a: 'Boucotte, près de la pharmacie', prix: 500, recu: 'r22' },
    { st: 'annulee', date: '21/10/2026 · 18:05', de: 'Gare routière', a: 'Hôpital régional', par: 'chauffeur' },
    { st: 'payee', date: '19/10/2026 · 08:14', de: 'Marché Saint-Maur', a: 'Gare routière', prix: 500, recu: 'r19' },
    { st: 'annulee', date: '14/10/2026 · 12:47', de: 'Hôpital régional', a: 'Boucotte, près de la pharmacie', par: 'passager' },
    { st: 'payee', date: '12/08/2025 · 17:20', efface: true, prix: 500, go: 'mc-recu-ancien' }
  ];
  var OUVERTES = {
    encours: { st: 'acceptee', date: '23/10/2026 · 11:02', de: 'Boucotte, près de la pharmacie', a: 'Gare routière' },
    impayee: { st: 'terminee', date: '23/10/2026 · 10:32', de: 'Boucotte, près de la pharmacie', a: 'Marché Saint-Maur' }
  };

  /* Un reçu par course payée : la carte touchée pose d.rcCourse, gardé par les étapes du reçu (chargement, erreur, réessai) */
  var RECUS = {
    r23: { num: 'R-DEMO-0042', date: '23/10/2026 · 10:42', de: 'Boucotte, près de la pharmacie', a: 'Marché Saint-Maur', prix: 500, reduc: 100, mode: 'Wave', ref: 'TEST-WAVE-000123' },
    r22: { num: 'R-DEMO-0038', date: '22/10/2026 · 09:52', de: 'Gare routière', a: 'Boucotte, près de la pharmacie', prix: 500, mode: 'Wave', ref: 'TEST-WAVE-000117', remb: '22/10/2026' },
    r19: { num: 'R-DEMO-0031', date: '19/10/2026 · 08:25', de: 'Marché Saint-Maur', a: 'Gare routière', prix: 500 },
    ancien: { num: 'R-DEMO-0007', date: '12/08/2025 · 17:31', prix: 500 }
  };

  function liste(c, d) {
    var courses = HISTORIQUE;
    if (d.mcOuverte === 'encours') courses = [OUVERTES.encours].concat(HISTORIQUE);
    if (d.mcOuverte === 'impayee') courses = [OUVERTES.impayee].concat(HISTORIQUE.slice(1));
    var suite = '';
    if (!c.online) suite = btn(c, 'p.mc.plus', null, 'btn-s', 'disabled') + '<p class="mc-raison">' + ic('horsreseau', 20) + '<span>' + c.t('p.mc.plusHl') + '</span></p>';
    else if (d.mcSuite === 'chargement') suite = '<p class="mc-raison centre" role="status">' + ui.spinner(24) + '<span>' + c.t('p.mc.plusEnCours') + '</span></p>';
    else if (d.mcSuite === 'erreur') suite = '<p class="msg msg-err" role="alert">' + ic('erreur', 20) + '<span>' + c.t('p.mc.plusErreur') + '</span></p>' + btn(c, 'p.mc.reessayer', 'actualiser', 'btn-s', 'data-go="mc-liste"');
    else if (d.mcSuite !== 'fin') suite = btn(c, 'p.mc.plus', null, 'btn-s', 'data-go="mc-suite"');
    return '<ul class="mc-liste">' + courses.map(function (r) { return carteCourse(c, r); }).join('') + '</ul>' + suite;
  }

  function vide(c, icone, couleur, titre, texte, bouton) {
    return '<div class="mc-etat"><div class="icone-ronde ' + couleur + '">' + ic(icone, 30) + '</div>' +
      (titre ? '<h2 class="sous-titre">' + c.t(titre) + '</h2>' : '') + '<p class="texte">' + c.t(texte) + '</p>' + (bouton || '') + '</div>';
  }

  /* ---------- Accueil provisoire de l'app livrée (home_screen.dart), avec le bouton « Mes courses » (choix 1 C) ----------
     « Mes courses » est montré avec ou sans compte (l'écran propose alors de se connecter) ; « Compte » seulement connecté. */
  function entrees(c, d) {
    return btn(c, 'p.mc.titre', 'courses', 'btn-s', 'data-go="' + (d.mcCible || 'mc-liste') + '"') +
      (d.mcSansCompte ? '' : btn(c, 'p.nav.compte', 'compte', 'btn-s', 'data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '"'));
  }

  E.p_mc_accueil = function (c, d) {
    if (d.mcAPayer) {
      return ui.barreTel(c) + '<div class="p-plein p-mc-acc a-payer"><img class="mc-logo" src="../logo/vectoriel/logo-fidju-sans-slogan.svg" alt="FIDJU">' +
        '<div class="mc-acc-bas"><h1 class="titre-page">' + c.t('p.wv.accTitre') + '</h1><p class="texte">' + c.t('p.wv.accTexte') + '</p>' +
        '<div class="montant-du"><span>' + c.t('p.arr.du') + '</span><b>' + ui.fcfa(500) + '</b><small>Marché Saint-Maur</small></div>' +
        btn(c, 'p.wv.accBouton', null, 'btn-p', 'data-toast="' + ui.esc(c.t('proto.mcEcranExistant')) + '"') + entrees(c, d) + '</div></div>';
    }
    return ui.barreTel(c) + '<div class="p-plein p-mc-acc"><div class="mc-acc-centre">' +
      '<h1 class="mc-plaque"><img src="../logo/vectoriel/logo-fidju-complet.svg" alt="' + ui.esc(c.t('p.mc.acc.logo')) + '"></h1>' +
      '<p class="mc-accroche">' + c.t('p.mc.acc.accroche') + '</p><p class="mc-statut">' + c.t('p.mc.acc.statut') + '</p>' +
      entrees(c, d) + '<p class="mc-langue">' + c.t('p.mc.acc.langue') + '</p></div></div>';
  };

  E.p_mc_liste = function (c, d) {
    var etat = d.mcEtat || null, corps = '';
    /* Sans réseau et sans liste gardée, le réessai ne montre aucune course : après une erreur il mène à l'état sans cache, sinon il y reste */
    var reessayer = btn(c, 'p.mc.reessayer', 'actualiser', 'btn-p', c.online ? 'data-go="mc-liste"'
      : etat === 'erreur' ? 'data-go="mc-hl"' : 'data-toast="' + ui.esc(c.t('p.mc.hl')) + '"');
    if (etat === 'chargement') corps = '<div class="mc-etat" role="status">' + ui.spinner(44) + '<p class="texte">' + c.t('p.mc.chargement') + '</p></div>';
    else if (etat === 'vide') corps = vide(c, 'courses', 'jaune', 'p.mc.vide', 'p.mc.videTexte', btn(c, 'p.mc.commander', 'tricycle', 'btn-p', 'data-toast="' + ui.esc(c.t('proto.mcCommande')) + '"'));
    else if (etat === 'visiteur' || etat === 'session') corps = vide(c, 'compte', 'jaune', null, etat === 'session' ? 'p.mc.session' : 'p.mc.visiteur', btn(c, 'p.mc.connexion', 'sms', 'btn-p', 'data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '"'));
    else if (etat === 'refus') corps = '<p class="msg msg-err" role="alert">' + ic('erreur', 22) + '<span>' + c.t('p.mc.refus') + '</span></p>';
    else if (etat === 'erreur') corps = '<p class="msg msg-err" role="alert">' + ic('erreur', 22) + '<span>' + c.t('p.mc.erreur') + '</span></p>' + reessayer;
    else if (!c.online && etat === 'sansCache') corps = '<p class="msg msg-hl" role="status">' + ic('horsreseau', 22) + '<span>' + c.t('p.mc.hl') + '</span></p>' + reessayer;
    else {
      if (!c.online) corps = '<p class="msg msg-hl" role="status">' + ic('horsreseau', 22) + '<span>' + c.t('p.mc.hlGarde') + '</span></p>' + btn(c, 'p.mc.reessayer', 'actualiser', 'btn-s', 'data-toast="' + ui.esc(c.t('p.mc.hlGarde')) + '"');
      else if (etat === 'perime') corps = '<p class="msg mc-avert" role="status">' + ic('alerte', 22) + '<span>' + c.t('p.mc.perime') + '</span></p>' + btn(c, 'p.mc.reessayer', 'actualiser', 'btn-s', 'data-go="mc-liste"');
      corps += liste(c, d);
    }
    /* Pas de barre basse : on arrive de l'accueil par un bouton, on y revient par « Retour » */
    return ui.barreTel(c) + '<div class="p-plein p-mc"><div class="mc-entete"><button type="button" class="pastille mc-retour" data-go="' + (d.mcRetour || 'mc-accueil') + '">' + ic('retour', 22) + '<span>' + c.t('p.mc.retour') + '</span></button>' + LOGO + '</div>' +
      '<h1 class="titre-page">' + c.t('p.mc.titre') + '</h1>' + corps + '</div>';
  };

  /* ---------- Reçu : écran de l'app livrée (receipt_screen.dart et envoi par SMS de la PR #889), ouvert depuis la liste ---------- */
  E.p_mc_recu = function (c, d) {
    var etat = d.rcEtat || null, r = RECUS[d.rcCourse] || RECUS.r23, corps, reessayer = false;
    if (etat === 'chargement') corps = '<div class="mc-etat" role="status">' + ui.spinner(44) + '<p class="texte">' + c.t('p.mc.r.chargement') + '</p></div>';
    else if (etat === 'erreur') { reessayer = true; corps = '<p class="msg msg-err" role="alert">' + ic('erreur', 22) + '<span>' + c.t('p.mc.r.erreur') + '</span></p>'; }
    else if (!c.online && etat === 'nonCharge') { reessayer = true; corps = '<p class="msg msg-hl" role="status">' + ic('horsreseau', 22) + '<span>' + c.t('p.mc.r.hl') + '</span></p>'; }
    else {
      reessayer = !c.online;
      var lignes = [[c.t('p.recu.date'), r.date]];
      if (r.de) lignes.push([c.t('p.depart'), r.de], [c.t('p.arrivee'), r.a]);
      lignes.push([c.t('p.recu.prix'), ui.fcfa(r.prix)]);
      if (r.reduc) lignes.push([c.t('p.recu.reduc', { code: 'BIENVENUE' }), '−' + ui.fcfa(r.reduc)]);
      var paye = ui.fcfa(r.prix - (r.reduc || 0));
      lignes.push([c.t('p.recu.paye'), '<b class="recu-paye">' + paye + '</b>'], [c.t('p.recu.mode'), r.mode || c.t('p.pay.especes')]);
      if (r.ref) lignes.push([c.t('p.recu.ref'), r.ref]);
      if (r.remb) lignes.push([c.t('p.rb.ligne', { le: r.remb }), paye]);
      corps = (c.online
        ? '<div class="succes-bandeau">' + ic('valide', 26) + '<div><b>' + c.t('p.mc.r.paye') + '</b></div></div>'
        : '<p class="msg msg-hl" role="status">' + ic('horsreseau', 22) + '<span>' + c.t('p.mc.r.hlGarde') + '</span></p>') +
        '<div class="recu"><div class="recu-tete"><span>' + c.t('p.mc.r.num', { n: r.num }) + '</span><b>' + paye + '</b></div>' +
        '<dl>' + lignes.map(function (l) { return '<div><dt>' + l[0] + '</dt><dd>' + l[1] + '</dd></div>'; }).join('') + '</dl></div>' +
        '<button type="button" class="lien-ligne" data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '">' + ic('sms', 20) + '<span>' + c.t('p.recu.sms') + '</span>' + ic('suivant', 20) + '</button>';
    }
    /* Sans réseau, un reçu jamais chargé le reste : « Réessayer » n'efface pas cet état */
    var essai = c.online || !etat ? 'data-go="mc-recu"'
      : etat === 'erreur' ? 'data-go="mc-recu-hl"' : 'data-toast="' + ui.esc(c.t('p.mc.r.hl')) + '"';
    return ui.barreTel(c) + '<div class="p-plein p-mc-recu"><div class="mc-recu-zone">' + LOGO + '<h1 class="titre-page">' + c.t('p.mc.r.titre') + '</h1>' + corps + '</div>' +
      '<div class="mc-recu-pied">' + (reessayer ? btn(c, 'p.mc.reessayer', 'actualiser', 'btn-p', essai) : '') +
      btn(c, 'p.mc.retour', 'retour', reessayer ? 'btn-s' : 'btn-p', 'data-go="mc-liste"') + '</div></div>';
  };
})();
