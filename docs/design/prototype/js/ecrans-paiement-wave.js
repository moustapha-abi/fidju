/* FIDJU — prototype : paiement Wave en ligne après la course, app passager (L1-PAY-02, issue #268, proposition 77).
   Textes dans i18n.js (français seul, ADR 0057). Aucun écran de Wave n'est dessiné : Wave est hors de FIDJU.
   Aucune durée n'est affichée : le délai d'attente est un paramètre d'administration, non fixé. */
(function () {
  var E = window.ECRANS;

  /* États du paiement, un par situation du contrat (openapi.yaml, tag payment).
     icone/ton : pastille ; montant : encart « Montant dû » ; msg : ligne sous le montant ; btns : [type, clé, étape, action] */
  var ETATS = {
    ouverture:   { sp: true, titre: 'p.wv.ouvTitre', texte: 'p.wv.ouvTexte', montant: true, btns: [['p', 'p.wv.ouvBouton', null, 'inactif']] },
    attente:     { sp: true, titre: 'p.wv.attTitre', texte: 'p.wv.attTexte', montant: true, btns: [['s', 'p.wv.rouvrir', 'wave-ouverture', 'reseau'], ['l', 'p.wv.especes', 'wave-confirmer']] },
    enCours:     { sp: true, titre: 'p.wv.attTitre', texte: 'p.wv.enCoursTexte', montant: true, btns: [['p', 'p.wv.rouvrir', 'wave-ouverture', 'reseau'], ['l', 'p.wv.especes', 'wave-confirmer']] },
    attenteHl:   { icone: 'horsreseau', ton: 'jaune', titre: 'p.wv.attHlTitre', texte: 'p.wv.attHlTexte', montant: true, btns: [['s', 'p.wv.rouvrir', null, 'inactif'], ['l', 'p.wv.especes', 'wave-confirmer']], raison: 'p.wv.attHlRaison' },
    lecture:     { sp: true, titre: 'p.wv.lecTitre', texte: 'p.wv.lecTexte', btns: [] },
    lectureErr:  { icone: 'erreur', ton: 'jaune', titre: 'p.wv.lecErrTitre', texte: 'p.wv.lecErrTexte', montant: true, btns: [['p', 'p.wv.renvoyer', 'wave-lecture', 'reseau'], ['l', 'p.wv.especes', 'wave-confirmer']] },
    pasOuvert:   { icone: 'mobile', ton: 'jaune', titre: 'p.wv.pasOuvTitre', texte: 'p.wv.pasOuvTexte', montant: true, btns: [['p', 'p.wv.rouvrir', 'wave-ouverture', 'reseau'], ['s', 'p.wv.especes', 'especes-attente']] },
    incertain:   { icone: 'erreur', ton: 'jaune', titre: 'p.wv.incTitre', texte: 'p.wv.incTexte', montant: true, btns: [['p', 'p.wv.renvoyer', 'wave-ouverture', 'reseau'], ['s', 'p.wv.especes', 'especes-attente']] },
    fournisseur: { icone: 'erreur', ton: 'jaune', titre: 'p.wv.fouTitre', texte: 'p.wv.fouTexte', montant: true, btns: [['p', 'p.wv.renvoyer', 'wave-ouverture', 'reseau'], ['s', 'p.wv.especes', 'especes-attente']] },
    ferme:       { icone: 'info', ton: 'jaune', titre: 'p.wv.ferTitre', texte: 'p.wv.ferTexte', montant: true, btns: [['p', 'p.wv.especes', 'especes-attente']] },
    pasPayable:  { icone: 'info', ton: 'jaune', titre: 'p.wv.nonTitre', texte: 'p.wv.nonTexte', btns: [['p', 'p.wv.actualiser', 'wave-lecture', 'reseau'], ['l', 'p.retourAccueil', 'accueil-a-payer']] },
    refuse:      { icone: 'fermer', ton: 'rouge', titre: 'p.wv.refTitre', texte: 'p.wv.echecTexte', montant: true, btns: [['p', 'p.wv.reessayer', 'wave-ouverture', 'reseau'], ['s', 'p.wv.especes', 'especes-attente']] },
    abandon:     { icone: 'fermer', ton: 'rouge', titre: 'p.wv.abaTitre', texte: 'p.wv.echecTexte', montant: true, btns: [['p', 'p.wv.reessayer', 'wave-ouverture', 'reseau'], ['s', 'p.wv.especes', 'especes-attente']] },
    delai:       { icone: 'horloge', ton: 'jaune', titre: 'p.wv.delTitre', texte: 'p.wv.delTexte', montant: true, btns: [['p', 'p.wv.especes', 'wave-confirmer'], ['s', 'p.wv.rouvrir', 'wave-ouverture', 'reseau']] },
    delaiSans:   { icone: 'horloge', ton: 'jaune', titre: 'p.wv.delTitre', texte: 'p.wv.delSansTexte', montant: true, btns: [['p', 'p.wv.especes', 'especes-attente'], ['s', 'p.wv.payer', 'wave-ouverture', 'reseau']] }
  };

  var CLASSES = { p: 'btn btn-p', s: 'btn btn-s', l: 'lien centre-bloc' };

  E.p_wave_etat = function (c, d) {
    var id = d.wv;
    if (!c.online && (id === 'attente' || id === 'enCours')) id = 'attenteHl';
    var e = ETATS[id] || ETATS.attente;
    var m = ui.fcfa(ui.du(d));
    var horsLigne = false;
    var btns = e.btns.map(function (b) {
      var inactif = b[3] === 'inactif' || (b[3] === 'reseau' && !c.online);
      if (b[3] === 'reseau' && !c.online) horsLigne = true;
      return '<button type="button" class="' + CLASSES[b[0]] + '"' + (inactif ? ' disabled' : ' data-go="' + b[2] + '"') + '>' + c.t(b[1], { m: m }) + '</button>';
    }).join('');
    var raison = e.raison || (horsLigne ? 'p.wv.sansReseau' : null);
    return ui.barreTel(c) + '<div class="p-plein centre p-wave">' +
      ui.horsLigne(c, 'p.wv.hlBandeau') +
      (e.sp ? '<div class="attente-grand">' + ui.spinner(64) + '</div>' : '<div class="icone-ronde ' + e.ton + '">' + ic(e.icone, 30) + '</div>') +
      '<h1 class="titre-page" role="status">' + c.t(e.titre) + '</h1>' +
      '<p class="texte">' + c.t(e.texte, { m: m }) + '</p>' +
      (e.montant ? '<div class="montant-du compact"><span>' + c.t('p.arr.du') + '</span><b>' + m + '</b></div>' : '') +
      (raison ? '<p class="msg msg-info">' + ic('info', 20) + '<span>' + c.t(raison) + '</span></p>' : '') +
      btns +
      /* La course reste ouverte : l'accueil la rappelle (choix 8 de la proposition 77). Pas de sortie pendant les deux chargements. */
      (e.btns.length && id !== 'ouverture' && id !== 'pasPayable' ? '<button type="button" class="lien centre-bloc" data-go="accueil-a-payer">' + c.t('p.retourAccueil') + '</button>' : '') +
      '</div>';
  };

  /* Payer en espèces alors qu'une demande Wave est en cours : confirmation (risque de payer deux fois) */
  E.p_wave_confirmer = function (c, d) {
    var copie = { wv: c.online ? 'attente' : 'attenteHl' };
    for (var k in d) if (k !== 'wv') copie[k] = d[k];
    return E.p_wave_etat(c, copie) +
      '<div class="voile"></div><div class="dialogue" role="alertdialog" aria-labelledby="wv-dlg">' +
      '<div class="icone-ronde jaune">' + ic('especes', 30) + '</div>' +
      '<h2 id="wv-dlg">' + c.t('p.wv.confTitre') + '</h2><p>' + c.t('p.wv.confTexte') + '</p>' +
      '<button type="button" class="btn btn-p" data-go="wave-attente">' + c.t('p.wv.confAttendre') + '</button>' +
      '<button type="button" class="btn btn-s" data-go="especes-attente">' + c.t('p.wv.confOui') + '</button></div>';
  };

  /* Page web où Wave renvoie le passager (success_url et error_url), proposition 77, choix 1 : option A.
     Elle n'annonce aucun résultat : seul le cœur dit si le paiement est arrivé. */
  E.p_wave_retour = function (c) {
    return ui.barreTel(c) + '<div class="p-plein centre p-wave">' +
      '<img src="../logo/vectoriel/logo-fidju-sans-slogan.svg" alt="FIDJU" height="48">' +
      '<h1 class="titre-page">' + c.t('p.wv.retTitre') + '</h1>' +
      '<p class="texte">' + c.t('p.wv.retTexte') + '</p></div>';
  };

  /* Accueil avec une course terminée et non payée : une nouvelle commande est refusée (ADR 0071, décision 1) */
  E.p_wave_accueil = function (c, d) {
    var m = ui.fcfa(ui.du(d));
    var W = window.carte.W;
    return carte({ w: 390, h: 844, vue: window.carte.centre(470, 487, 0.66, 390, 844, 175, 265), moi: {}, reperes: ['marche<'] }) +
      ui.barreTel(c, 'carte') +
      '<div class="p-entete"><span class="marque marque-logo"><img src="../logo/vectoriel/logo-fidju-sans-slogan.svg" alt="FIDJU" height="32"></span></div>' +
      ui.horsLigne(c, 'p.wv.hlBandeau') +
      '<section class="volet volet-arrivee volet-a-payer">' +
      '<h1 class="titre-volet">' + c.t('p.wv.accTitre') + '</h1>' +
      '<p class="texte">' + c.t('p.wv.accTexte') + '</p>' +
      '<div class="montant-du"><span>' + c.t('p.arr.du') + '</span><b>' + m + '</b><small>' + E.destNom(c, d) + '</small></div>' +
      '<button type="button" class="btn btn-p" data-go="arrivee">' + c.t('p.wv.accBouton') + '</button>' +
      '</section>' + ui.nav(c, 'accueil');
  };
})();
