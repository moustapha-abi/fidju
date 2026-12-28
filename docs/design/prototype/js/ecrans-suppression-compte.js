/* FIDJU — prototype : suppression du compte passager (L1-ACC-03, issue #808, proposition 72).
   App passager : « Compte », confirmation, résultat. Back-office : demandes reçues hors de l'app. Textes dans i18n.js ; données fictives.
   Les durées, délais et la procédure de vérification ne sont pas décidés : ils s'affichent en emplacements repérables. */
(function () {
  var E = window.ECRANS = window.ECRANS || {};

  function aFixer(c, cle) { return '<mark class="a-fixer">' + c.t(cle) + '</mark>'; }
  function delai(c) { return aFixer(c, 'p.sup.aFixerDelai'); }

  /* ---------- App passager ---------- */

  E.p_sup_compte = function (c) {
    return ui.barreTel(c) + '<div class="p-plein p-compte">' +
      ui.horsLigne(c, 'commun.sansReseau') +
      '<h1 class="titre-page">' + c.t('p.sup.compte.titre') + '</h1>' +
      '<div class="compte-fiche">' + ic('telephone', 22) + '<div><small>' + c.t('p.sup.compte.numero') + '</small><b>+221 77\u00a0000\u00a000\u00a012</b></div></div>' +
      '<button type="button" class="compte-ligne" data-act="supOuvrir" data-go="sc-confirmer">' + ic('corbeille', 24) + '<span>' + c.t('p.sup.compte.supprimer') + '</span>' + ic('suivant', 20) + '</button>' +
      '</div>' + ui.nav(c, 'compte', { accueil: 'sc-accueil', compte: 'sc-compte' });
  };

  function ligne(icone, texte) { return '<li>' + ic(icone, 22) + '<span>' + texte + '</span></li>'; }

  /* Confirmation et ses états : envoi, sans réseau, erreur du serveur, réponse non reçue (décision 111 A : en ligne seulement).
     Tant qu'un envoi reste sans réponse (supDoute), l'écran n'affirme pas que le compte est actif. */
  function confirmation(c, d) {
    var etat = d.supEtat || null;
    var envoi = etat === 'envoi';
    var doute = !!d.supDoute || etat === 'incertain';
    var inactif = envoi || !c.online;
    var msg = '';
    if (envoi) msg = '<p class="msg msg-info grand" role="status"><span class="disque-noir">' + ui.spinner(20, true) + '</span><span>' + c.t('p.sup.envoi') + '</span></p>';
    else if (!c.online) msg = '<p class="msg msg-hl" role="status">' + ic('horsreseau', 22) + '<span>' + c.t(doute ? 'p.sup.incertainHl' : 'p.sup.horsLigne') + '</span></p>';
    else if (etat === 'erreur') msg = '<p class="msg msg-err" role="alert">' + ic('erreur', 22) + '<span>' + c.t(doute ? 'p.sup.erreurDoute' : 'p.sup.erreur') + '</span></p>';
    else if (doute) msg = '<p class="msg msg-err" role="alert">' + ic('erreur', 22) + '<span>' + c.t('p.sup.incertain') + '</span></p>';
    var libelle = etat === 'erreur' || doute ? 'p.sup.reessayer' : 'p.sup.confirmer';
    var contenu = '<h1 class="titre-page">' + c.t('p.sup.titre') + '</h1>' +
      '<h2 class="sous-titre">' + c.t('p.sup.supprime') + '</h2><ul class="sup-liste">' +
      ligne('telephone', c.t('p.sup.supprimeNumero')) + ligne('compte', c.t('p.sup.supprimeNom')) + ligne('courses', c.t('p.sup.supprimeCourses')) + '</ul>' +
      '<h2 class="sous-titre">' + c.t('p.sup.garde') + '</h2><ul class="sup-liste">' +
      ligne('portefeuille', c.t('p.sup.gardeRecus', { duree: aFixer(c, 'p.sup.aFixerDuree') })) + '</ul>' +
      '<ul class="sup-liste sup-suite">' + ligne('horloge', c.t('p.sup.delai', { delai: delai(c) })) + ligne('alerte', '<b>' + c.t('p.sup.definitif') + '</b>') + '</ul>';
    return ui.barreTel(c) + '<div class="p-plein p-sup">' +
      '<div class="sup-defwrap"><div class="sup-defile" data-defile>' + contenu + '</div><div class="indice-defile" aria-hidden="true" hidden>' + ic('bas', 24) + '</div></div>' +
      '<div class="sup-fixe">' + msg +
      '<button type="button" class="btn btn-n sup-oui" data-act="supConfirmer"' + (inactif ? ' disabled aria-disabled="true"' : '') + '>' + (libelle === 'p.sup.confirmer' ? ic('corbeille', 22) : ic('actualiser', 22)) + c.t(libelle) + '</button>' +
      '<button type="button" class="btn btn-s" data-act="supAnnuler" data-go="sc-compte"' + (envoi ? ' disabled aria-disabled="true"' : '') + '>' + c.t(doute ? 'p.sup.retourCompte' : 'p.sup.annuler') + '</button>' +
      '</div></div>';
  }
  E.p_sup_confirmer = confirmation;

  /* Refus (décision 110 C du 28 décembre 2026) : course active ; course non payée seulement tant qu'elle est dans
     « Courses non payées » et que le blocage n'a pas été levé (le passager n'est pas informé de la levée, ADR 0075) */
  function refus(c, cle) {
    return ui.barreTel(c) + '<div class="p-plein centre p-sup-refus">' +
      ui.horsLigne(c, 'commun.sansReseau') +
      '<div class="icone-ronde jaune">' + ic(cle === 'course' ? 'tricycle' : 'portefeuille', 30) + '</div>' +
      '<h1 class="titre-page">' + c.t('p.sup.' + cle + '.titre') + '</h1>' +
      '<p class="texte">' + c.t('p.sup.' + cle + '.texte') + '</p><p class="texte">' + c.t('p.sup.reste') + '</p>' +
      '<button type="button" class="btn btn-p" data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '">' + c.t('p.sup.' + cle + '.voir') + '</button>' +
      '<button type="button" class="btn btn-s" data-go="sc-compte">' + c.t('p.sup.retourCompte') + '</button></div>';
  }
  E.p_sup_course = function (c) { return refus(c, 'course'); };
  E.p_sup_impaye = function (c) { return refus(c, 'impaye'); };

  E.p_sup_fait = function (c) {
    return ui.barreTel(c) + '<div class="p-plein centre p-sup-fait">' +
      '<div class="icone-ronde vert">' + ic('valide', 30) + '</div>' +
      '<h1 class="titre-page">' + c.t('p.sup.fait.titre') + '</h1>' +
      '<p class="texte">' + c.t('p.sup.fait.texte', { delai: delai(c) }) + '</p>' +
      '<p class="texte">' + c.t('p.sup.fait.garde') + '</p>' +
      '<button type="button" class="btn btn-p" data-go="sc-connexion">' + c.t('p.sup.fait.connexion') + '</button></div>';
  };

  /* Retour à la connexion : écran de saisie du numéro de l'app livrée (L1-ACC-01), repris pour montrer l'arrivée, champ vide */
  E.p_sup_connexion = function (c) {
    return ui.barreTel(c) + '<div class="p-plein p-sup-connexion">' +
      '<img class="sup-logo" src="../logo/vectoriel/logo-fidju-sans-slogan.svg" alt="FIDJU" height="32">' +
      '<h1 class="titre-page">' + c.t('p.sup.cnx.titre') + '</h1><p class="texte">' + c.t('p.sup.cnx.texte') + '</p>' +
      '<label class="lbl" for="sup-num">' + c.t('p.sup.cnx.numero') + '</label>' +
      '<label class="champ">' + ic('telephone', 22) + '<span>+221</span><input id="sup-num" inputmode="numeric" placeholder="77 000 00 00"></label>' +
      '<button type="button" class="btn btn-p" data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '">' + ic('sms', 22) + c.t('p.sup.cnx.code') + '</button></div>';
  };

  /* ---------- Back-office ---------- */

  var NUMERO = '+221\u00a077\u00a0000\u00a000\u00a012';
  function masque(fin) { return '+221\u00a077\u00a0•••\u00a0••\u00a0' + fin; }
  var BADGES = { recue: 'jaune', desactive: 'noir', efface: 'vert', echec: 'rouge' };

  function lignes(c, d) {
    var l = [
      { le: '21/10/2026 · 09:12', canal: 'courriel', ref: 'DEMO-SUP-0003', num: masque('31'), etat: 'echec', des: '21/10/2026 · 09:12', eff: null, note: c.t('bo.sup.retard') + ' · ' + c.t('bo.sup.repris') },
      { le: '20/10/2026 · 16:40', canal: 'app', ref: null, num: masque('47'), etat: 'echec', des: '20/10/2026 · 16:40', eff: null, note: c.t('bo.sup.repris') },
      { le: '19/10/2026 · 11:05', canal: 'courriel', ref: 'DEMO-SUP-0002', num: masque('08'), etat: 'desactive', des: '19/10/2026 · 11:05', eff: null },
      { le: '02/10/2026 · 14:30', canal: 'courriel', ref: 'DEMO-SUP-0001', num: null, etat: 'efface', des: '02/10/2026 · 14:30', eff: '09/10/2026 · 02:00' }
    ];
    if (d.supRef && !d.boRecue) l.unshift({ le: '23/10/2026 · 10:24', canal: 'courriel', ref: d.supRef, num: masque('12'), etat: 'desactive', des: '23/10/2026 · 10:24', eff: null, neuf: true });
    else if (d.boRecue) l.unshift({ le: '23/10/2026 · 10:24', canal: 'courriel', ref: 'DEMO-SUP-0004', num: NUMERO, etat: 'recue', des: null, eff: null, neuf: true });
    return l;
  }

  function tableau(c, d) {
    var tete = '<div class="bloc-tete"><h2>' + c.t('bo.sup.liste') + '</h2></div><p class="sup-aide">' + c.t('bo.sup.listeAide') + '</p>';
    var corps;
    if (d.boListe === 'vide') corps = '<p class="vide">' + ic('valide', 20) + c.t('bo.sup.vide') + '</p>';
    else if (d.boListe === 'erreur') corps = '<p class="msg msg-err" role="alert">' + ic('erreur', 20) + '<span>' + c.t('bo.sup.listeErreur') + '</span></p><button type="button" class="btn btn-s bo-btn sup-relire" data-act="boRelire">' + ic('actualiser', 20) + c.t('bo.sup.reessayer') + '</button>';
    else {
      var cols = ['recue', 'canal', 'reference', 'numero', 'etat', 'desactive', 'efface'];
      corps = '<table class="bo-table sup-table"><thead><tr>' + cols.map(function (k) { return '<th scope="col">' + c.t('bo.sup.col.' + k) + '</th>'; }).join('') + '</tr></thead><tbody>' +
        lignes(c, d).map(function (l) {
          return '<tr class="' + (l.neuf ? 'nouv' : '') + '"><td>' + l.le + '</td><td>' + c.t('bo.sup.canal.' + l.canal) + '</td><td>' + (l.ref ? '<span class="sup-ref">' + ui.esc(l.ref) + '</span>' : '—') + '</td>' +
            '<td>' + (l.num || c.t('bo.sup.numeroEfface')) + '</td><td><span class="badge ' + BADGES[l.etat] + '">' + c.t('bo.sup.etat.' + l.etat) + '</span>' + (l.note ? '<small>' + l.note + '</small>' : '') + '</td>' +
            '<td>' + (l.des || '—') + '</td><td>' + (l.eff || '—') + '</td></tr>';
        }).join('') + '</tbody></table>';
    }
    return '<section class="bo-carte-bloc">' + tete + corps + '</section>';
  }

  function recherche(c, d) {
    var r = d.boRecherche || null;
    var res = '';
    if (r === 'invalide') res = '<p class="msg msg-err" role="alert">' + ic('erreur', 20) + '<span>' + c.t('bo.sup.numeroInvalide') + '</span></p>';
    if (r === 'aucun') res = '<p class="msg msg-info" role="status">' + ic('info', 20) + '<span>' + c.t('bo.sup.aucun') + '</span></p>';
    if (r === 'trouve') res = '<div class="sup-trouve" role="status">' + ic('compte', 24) + '<div><b>' + c.t('bo.sup.trouve') + '</b><span>' + NUMERO + ' · ' + c.t('bo.sup.creeLe', { date: '03/10/2026' }) + '</span></div>' +
      (d.supRef ? '<span>' + c.t('bo.sup.dejaLancee') + '</span></div>'
        : '<button type="button" class="btn btn-s bo-btn" data-act="boOuvrir">' + ic('corbeille', 20) + c.t('bo.sup.ouvrir') + '</button></div>');
    var valeur = r === 'invalide' ? '77 000' : (r === 'aucun' ? '77 000 00 99' : '77 000 00 12');
    return '<section class="bo-carte-bloc"><div class="bloc-tete"><h2>' + c.t('bo.sup.nouvelle') + '</h2></div>' +
      '<p class="sup-aide">' + c.t('bo.sup.consigne', { procedure: aFixer(c, 'bo.sup.aFixerProcedure'), delai: delai(c) }) + '</p>' +
      '<label class="lbl" for="sup-rech">' + c.t('bo.sup.numero') + '</label>' +
      '<div class="sup-rech"><label class="champ champ-bo">' + ic('telephone', 20) + '<input id="sup-rech" inputmode="numeric" value="' + (r ? valeur : '') + '"></label>' +
      '<button type="button" class="btn btn-p bo-btn" data-act="boRechercher">' + ic('recherche', 20) + c.t('bo.sup.rechercher') + '</button></div>' + res + '</section>';
  }

  function volet(c, d) {
    var etat = d.boEtat || null;
    var envoi = etat === 'envoi';
    var pret = !!d.boRef && !!d.boCoche && !envoi;
    var msg = '';
    if (etat === 'course' || etat === 'impaye') msg = '<p class="msg msg-err" role="alert">' + ic('erreur', 20) + '<span>' + c.t(etat === 'course' ? 'bo.sup.courseActive' : 'bo.sup.courseImpayee') + '</span></p>';
    else if (etat === 'erreur') msg = '<p class="msg msg-err" role="alert">' + ic('erreur', 20) + '<span>' + c.t('bo.sup.erreur') + '</span></p>';
    else if (etat === 'incertain') msg = '<p class="msg msg-err" role="alert">' + ic('erreur', 20) + '<span>' + c.t('bo.sup.incertain') + '</span></p>';
    else if (envoi) msg = '<p class="msg msg-info" role="status"><span class="disque-noir">' + ui.spinner(16, true) + '</span><span>' + c.t('p.sup.envoi') + '</span></p>';
    else if (!pret) msg = '<p class="msg msg-info" role="status">' + ic('info', 20) + '<span>' + c.t('bo.sup.pret') + '</span></p>';
    return '<div class="tiroir-tete"><div><h2>' + c.t('bo.sup.volet.titre') + '</h2><small>' + NUMERO + '</small></div></div>' +
      '<div class="tiroir-corps"><p class="msg msg-info">' + ic('alerte', 20) + '<span>' + c.t('bo.sup.volet.effet', { delai: delai(c) }) + '</span></p>' +
      '<dl class="bo-dl"><div><dt>' + c.t('bo.sup.canal') + '</dt><dd>' + c.t('bo.sup.canal.courriel') + '</dd></div></dl>' +
      '<label class="lbl" for="sup-ref">' + c.t('bo.sup.reference') + '</label><label class="champ champ-bo' + (envoi ? ' bloque' : '') + '"><input id="sup-ref" data-sup-ref maxlength="60" value="' + ui.esc(d.boRef || '') + '"' + (envoi ? ' readonly aria-readonly="true"' : '') + '></label>' +
      '<p class="sup-aide">' + c.t('bo.sup.referenceAide') + '</p>' +
      '<button type="button" class="sup-case" role="checkbox" aria-checked="' + !!d.boCoche + '" data-act="boCocher"' + (envoi ? ' disabled aria-disabled="true"' : '') + '><span class="boite" aria-hidden="true">' + (d.boCoche ? ic('valide', 18) : '') + '</span><span>' + c.t('bo.sup.titulaire') + '</span></button>' +
      msg + '</div>' +
      '<div class="tiroir-pied sup-pied"><button type="button" class="btn btn-s bo-btn" data-act="boFermer"' + (envoi ? ' disabled' : '') + '>' + c.t('bo.sup.annuler') + '</button>' +
      '<button type="button" class="btn btn-n bo-btn" data-sup-ok data-act="boLancer"' + (pret ? '' : ' disabled aria-disabled="true"') + '>' + ic('corbeille', 20) + c.t('bo.sup.confirmer') + '</button></div>';
  }

  E.bo_sup = function (c, d) {
    var role = d.boRole === 'admin' ? ['AD', 'Administrateur démo', 'Administrateur'] : ['SD', 'Support démo', 'Support client'];
    var refus = d.boRole === 'operateur';
    if (refus) role = ['OD', 'Opérateur démo', 'Opérateur d\'exploitation'];
    var contenu = refus
      ? '<section class="bo-carte-bloc"><div class="bloc-tete"><h2>' + c.t('bo.fs.accesTitre') + '</h2></div><p class="msg msg-info">' + ic('cadenas', 20) + '<span>' + c.t('bo.sup.refus') + '</span></p></section>'
      : (d.supAvis ? '<p class="bo-notice ok" role="status">' + c.t('bo.sup.lancee', { delai: delai(c) }) + '</p>' : '') + recherche(c, d) + tableau(c, d);
    return window.BO_CADRE(c, { titre: c.t('bo.sup.page'), sousTitre: c.t('bo.sup.sousTitre'), actif: 'support', enDirect: false, boutonCreer: false,
      role: role[2], nom: role[1], initiales: role[0], contenu: '<div class="sup-bo">' + contenu + '</div>', tiroir: d.boVolet && !refus ? volet(c, d) : null });
  };
})();
