/* FIDJU — prototype : onglet « Mes courses » de l'app passager et accès au reçu (L1-PAY-04, issue #814, proposition 79).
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
      encourse: ['noir', 'p.mc.st.encourse'], terminee: ['jaune', 'p.mc.st.terminee'], payee: ['vert', 'p.mc.st.payee'], annulee: ['gris', 'p.mc.st.annulee']
    }[r.st];
    var action = r.st === 'payee' ? { cle: 'p.mc.recu', go: r.go || 'mc-recu' }
      : r.st === 'annulee' ? null
      : r.st === 'terminee' ? { cle: 'p.mc.payer', toast: 'proto.mcEcranExistant' }
      : { cle: 'p.mc.voir', toast: 'proto.mcEcranExistant' };
    var lieux = r.efface
      ? '<span class="mc-efface">' + ic('info', 18) + '<span>' + c.t('p.mc.efface') + '</span></span>'
      : '<span class="mc-lieu"><i class="mc-pt" aria-hidden="true"></i><span><span class="mc-sr">' + c.t('p.mc.depart') + ' : </span>' + r.de + '</span></span>' +
        '<span class="mc-lieu"><i class="mc-pt fin" aria-hidden="true"></i><span><span class="mc-sr">' + c.t('p.mc.arrivee') + ' : </span>' + r.a + '</span></span>';
    var note = r.st === 'terminee' ? '<span class="mc-note">' + c.t('p.mc.attente') + '</span>'
      : r.par ? '<span class="mc-note">' + c.t('p.mc.ann.' + r.par) + '</span>' : '';
    var dedans = '<span class="mc-tete"><span class="mc-date">' + r.date + '</span><span class="badge ' + ST[0] + '">' + c.t(ST[1]) + '</span></span>' +
      lieux + note +
      (action ? '<span class="mc-pied"><b class="mc-prix">' + (r.st === 'payee' ? ui.fcfa(r.prix) : '') + '</b><span class="mc-action">' + c.t(action.cle) + ic('suivant', 18) + '</span></span>' : '');
    if (!action) return '<li><div class="mc-carte">' + dedans + '</div></li>';
    return '<li><button type="button" class="mc-carte" ' + (action.go ? 'data-go="' + action.go + '"' : 'data-toast="' + ui.esc(c.t(action.toast)) + '"') + '>' + dedans + '</button></li>';
  }

  var HISTORIQUE = [
    { st: 'payee', date: '23/10/2026 · 10:32', de: 'Boucotte, près de la pharmacie', a: 'Marché Saint-Maur', prix: 400 },
    { st: 'annulee', date: '21/10/2026 · 18:05', de: 'Gare routière', a: 'Hôpital régional', par: 'chauffeur' },
    { st: 'payee', date: '19/10/2026 · 08:14', de: 'Marché Saint-Maur', a: 'Gare routière', prix: 500 },
    { st: 'annulee', date: '14/10/2026 · 12:47', de: 'Hôpital régional', a: 'Boucotte, près de la pharmacie', par: 'passager' },
    { st: 'payee', date: '12/08/2025 · 17:20', efface: true, prix: 500, go: 'mc-recu-ancien' }
  ];
  var OUVERTES = {
    encours: { st: 'acceptee', date: '23/10/2026 · 11:02', de: 'Boucotte, près de la pharmacie', a: 'Gare routière' },
    impayee: { st: 'terminee', date: '23/10/2026 · 10:32', de: 'Boucotte, près de la pharmacie', a: 'Marché Saint-Maur' }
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

  E.p_mc_liste = function (c, d) {
    var etat = d.mcEtat || null, corps = '';
    var reessayer = btn(c, 'p.mc.reessayer', 'actualiser', 'btn-p', 'data-go="mc-liste"');
    if (etat === 'chargement') corps = '<div class="mc-etat" role="status">' + ui.spinner(44) + '<p class="texte">' + c.t('p.mc.chargement') + '</p></div>';
    else if (etat === 'vide') corps = vide(c, 'courses', 'jaune', 'p.mc.vide', 'p.mc.videTexte', btn(c, 'p.mc.commander', 'tricycle', 'btn-p', 'data-go="mc-accueil"'));
    else if (etat === 'visiteur' || etat === 'session') corps = vide(c, 'compte', 'jaune', null, etat === 'session' ? 'p.mc.session' : 'p.mc.visiteur', btn(c, 'p.mc.connexion', 'sms', 'btn-p', 'data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '"'));
    else if (etat === 'refus') corps = '<p class="msg msg-err" role="alert">' + ic('erreur', 22) + '<span>' + c.t('p.mc.refus') + '</span></p>';
    else if (etat === 'erreur') corps = '<p class="msg msg-err" role="alert">' + ic('erreur', 22) + '<span>' + c.t('p.mc.erreur') + '</span></p>' + reessayer;
    else if (!c.online && etat === 'sansCache') corps = '<p class="msg msg-hl" role="status">' + ic('horsreseau', 22) + '<span>' + c.t('p.mc.hl') + '</span></p>' + reessayer;
    else {
      if (!c.online) corps = '<p class="msg msg-hl" role="status">' + ic('horsreseau', 22) + '<span>' + c.t('p.mc.hlGarde') + '</span></p>' + btn(c, 'p.mc.reessayer', 'actualiser', 'btn-s', 'data-toast="' + ui.esc(c.t('p.mc.hlGarde')) + '"');
      else if (etat === 'perime') corps = '<p class="msg mc-avert" role="status">' + ic('alerte', 22) + '<span>' + c.t('p.mc.perime') + '</span></p>' + btn(c, 'p.mc.reessayer', 'actualiser', 'btn-s', 'data-go="mc-liste"');
      corps += liste(c, d);
    }
    return ui.barreTel(c) + '<div class="p-plein p-mc">' + LOGO + '<h1 class="titre-page">' + c.t('p.mc.titre') + '</h1>' + corps + '</div>' +
      ui.nav(c, 'courses', { accueil: 'mc-accueil' });
  };

  /* ---------- Reçu : écran de l'app livrée (receipt_screen.dart et envoi par SMS de la PR #889), ouvert depuis la liste ---------- */
  E.p_mc_recu = function (c, d) {
    var etat = d.rcEtat || null, ancien = !!d.rcAncien, corps, reessayer = false;
    if (etat === 'chargement') corps = '<div class="mc-etat" role="status">' + ui.spinner(44) + '<p class="texte">' + c.t('p.mc.r.chargement') + '</p></div>';
    else if (etat === 'erreur') { reessayer = true; corps = '<p class="msg msg-err" role="alert">' + ic('erreur', 22) + '<span>' + c.t('p.mc.r.erreur') + '</span></p>'; }
    else if (!c.online && etat === 'nonCharge') { reessayer = true; corps = '<p class="msg msg-hl" role="status">' + ic('horsreseau', 22) + '<span>' + c.t('p.mc.r.hl') + '</span></p>'; }
    else {
      reessayer = !c.online;
      var lignes = [[c.t('p.recu.date'), ancien ? '12/08/2025 · 17:31' : '23/10/2026 · 10:42']];
      if (!ancien) lignes.push([c.t('p.depart'), 'Boucotte, près de la pharmacie'], [c.t('p.arrivee'), 'Marché Saint-Maur']);
      lignes.push([c.t('p.recu.prix'), ui.fcfa(500)]);
      if (!ancien) lignes.push([c.t('p.recu.reduc', { code: 'BIENVENUE' }), '−' + ui.fcfa(100)]);
      var paye = ui.fcfa(ancien ? 500 : 400);
      lignes.push([c.t('p.recu.paye'), '<b class="recu-paye">' + paye + '</b>'], [c.t('p.recu.mode'), ancien ? c.t('p.pay.especes') : 'Wave']);
      if (!ancien) lignes.push([c.t('p.recu.ref'), 'TEST-WAVE-000123']);
      corps = (c.online
        ? '<div class="succes-bandeau">' + ic('valide', 26) + '<div><b>' + c.t('p.mc.r.paye') + '</b></div></div>'
        : '<p class="msg msg-hl" role="status">' + ic('horsreseau', 22) + '<span>' + c.t('p.mc.r.hlGarde') + '</span></p>') +
        '<div class="recu"><div class="recu-tete"><span>' + c.t('p.mc.r.num', { n: ancien ? 'R-DEMO-0007' : 'R-DEMO-0042' }) + '</span><b>' + paye + '</b></div>' +
        '<dl>' + lignes.map(function (l) { return '<div><dt>' + l[0] + '</dt><dd>' + l[1] + '</dd></div>'; }).join('') + '</dl></div>' +
        '<button type="button" class="lien-ligne" data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '">' + ic('sms', 20) + '<span>' + c.t('p.recu.sms') + '</span>' + ic('suivant', 20) + '</button>';
    }
    return ui.barreTel(c) + '<div class="p-plein p-mc-recu"><div class="mc-recu-zone">' + LOGO + '<h1 class="titre-page">' + c.t('p.mc.r.titre') + '</h1>' + corps + '</div>' +
      '<div class="mc-recu-pied">' + (reessayer ? btn(c, 'p.mc.reessayer', 'actualiser', 'btn-p', 'data-go="mc-recu"') : '') +
      btn(c, 'p.mc.retour', 'retour', reessayer ? 'btn-s' : 'btn-p', 'data-go="mc-liste"') + '</div></div>';
  };
})();
