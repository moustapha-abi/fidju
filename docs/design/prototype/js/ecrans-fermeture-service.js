/* FIDJU — prototype : fermeture d'un service oublié par le gestionnaire de flotte (issue #735, L1-DRV-01 et L1-TRK-01, partie 3, maquette).
   Écran « Chauffeurs et services » du back-office réel (1280 × 800), son volet de fermeture, ses états et la ligne après fermeture.
   Textes d'interface dans i18n.js (clés bo.fs.*), lus par c.t(), en français seul (ADR 0057), comme les textes des apps ;
   restent écrits ici les données fictives et les formats (noms, plaques, dates, chiffres).
   Contrat : closeShiftByManager (ADR 0021), ShiftManagerClose, ShiftSummary, ShiftCloseProblem. Aucune règle métier ajoutée :
   ni durée, ni seuil, ni délai (proposition 64 du README de design). */
(function () {
  var E = window.ECRANS = window.ECRANS || {};
  var esc = function (s) { return ui.esc(s); };
  var f = function (n) { return ui.fcfa(n); };
  /* Traduction du rendu en cours : posée par ecran() avec c.t ; le résultat est échappé (les textes ne portent aucune balise) */
  var T;
  var t = function (cle, vars) { return esc(T(cle, vars)); };
  var ecran = function (fn) { return function (c, d) { T = c.t; return fn(c, d); }; };
  var jh = function (s) { var p = s.split(' \u00b7 '); return { jour: p[0], heure: p[1] }; };
  var km = function (n) { return n.toLocaleString('fr-FR').replace(/[\s\u202f\u00a0]/g, '\u00a0') + '\u00a0km'; };

  var LOGO = '../logo/vectoriel/logo-fidju-sans-slogan.svg';

  /* Données fictives. Le service de Pape DÉMO est le service oublié ; ses chiffres viennent de la liste des véhicules
     (Vehicle.odometerKm, lu à l'ouverture de la page) et de la liste des chauffeurs (Driver.phoneNumber). */
  var PAPE = { nom: 'Pape DÉMO', tel: '77 000 00 03', plaque: 'DEMO-ZG-03', parc: '03', ouvert: '18/12/2026 · 07:04', kmDebut: 12480, dernier: 12486 };
  /* Course du service fermé : 6 courses, 4 payées en espèces (4 × 500 = 2 000 FCFA), 2 payées par Wave (1 000 FCFA) */
  var RESUME = { courses: 6, especes: 2000, mobile: 1000, nonPayees: 0, fermeA: '18:43' };

  /* Menu du back-office réel (backoffice/src/app/layout/navigation.ts), selon le rôle */
  var NAV = {
    gestionnaire: [['flotte', 'bo.fs.nav.flotte'], ['courses', 'bo.fs.nav.courses'], ['chauffeurs', 'bo.fs.nav.chauffeurs'], ['caisse', 'bo.fs.nav.caisse'], ['vehicules', 'bo.fs.nav.vehicules'], ['tarifs', 'bo.fs.nav.tarifs'], ['paiement', 'bo.fs.nav.paiement'], ['suivi', 'bo.fs.nav.suivi']],
    operateur: [['flotte', 'bo.fs.nav.flotte'], ['demandes', 'bo.ag.navDemandes'], ['courses', 'bo.fs.nav.courses'], ['chauffeurs', 'bo.fs.nav.chauffeurs'], ['vehicules', 'bo.fs.nav.vehicules'], ['tarifs', 'bo.fs.nav.tarifs'], ['attribution', 'bo.fs.nav.attribution'], ['paiement', 'bo.fs.nav.paiement'], ['escalade', 'bo.fs.nav.escalade']],
    admin: [['flotte', 'bo.fs.nav.flotte'], ['chauffeurs', 'bo.fs.nav.chauffeurs'], ['caisse', 'bo.fs.nav.caisse'], ['vehicules', 'bo.fs.nav.vehicules'], ['tarifs', 'bo.fs.nav.tarifs'], ['attribution', 'bo.fs.nav.attribution'], ['paiement', 'bo.fs.nav.paiement'], ['escalade', 'bo.fs.nav.escalade'], ['suivi', 'bo.fs.nav.suivi'], ['comptes', 'bo.fs.nav.comptes']]
  };
  var ROLES = {
    gestionnaire: { nom: 'Gestionnaire démo', ini: 'GD', role: 'bo.fs.roleGestionnaire', nav: NAV.gestionnaire },
    operateur: { nom: 'Opérateur démo', ini: 'OD', role: 'bo.ag.roleOperateur', nav: NAV.operateur },
    admin: { nom: 'Administrateur démo', ini: 'AD', role: 'bo.fs.roleAdmin', nav: NAV.admin }
  };

  /* Coque du back-office réel : menu noir de 264 px avec le logo sur plaque blanche, bandeau du haut, page, volet de 460 px */
  function coque(o) {
    /* o.r : rôle décrit par l'écran appelant (parcours 12, menus du support et de l'administrateur avec « Support ») ; o.nav : menu propre à l'écran */
    var r = o.r || ROLES[o.role || 'gestionnaire'];
    var nav = (o.nav || r.nav).map(function (it) {
      var lien = o.liens && o.liens[it[0]];
      return '<li><button type="button" class="fsb-lien' + (it[0] === o.actif ? ' on' : '') + '"' + (it[0] === o.actif ? ' aria-current="page"' : '') +
        (lien ? ' data-go="' + lien + '"' : ' data-toast="' + t('proto.nonPrototype') + '"') + '>' + t(it[1]) + '</button></li>';
    }).join('');
    return '<div class="fsb">' +
      '<aside class="fsb-side"><div class="fsb-brand"><span class="fsb-plaque"><img src="' + LOGO + '" alt="FIDJU" width="166" height="40"></span><span class="fsb-zone">' + t('bo.fs.zone') + '</span></div>' +
      '<nav aria-label="' + t('bo.fs.menuAria') + '"><ul class="fsb-nav">' + nav + '</ul></nav><p class="fsb-ctx">' + t('bo.fs.pilote') + '</p></aside>' +
      '<div class="fsb-col"><header class="fsb-top"><div class="fsb-user"><span class="fsb-av" aria-hidden="true">' + r.ini + '</span><div><b>' + r.nom + '</b><span>' + t(r.role) + '</span></div></div>' +
      '<button type="button" class="fsb-b fsb-b-s" data-toast="' + t('bo.fs.toastDeconnexion') + '">' + t('bo.fs.deconnexion') + '</button></header>' +
      '<main class="fsb-contenu" id="fsb-contenu">' + (o.bandeau || '') + o.contenu + '</main></div>' +
      (o.volet ? '<div class="fsb-voile"></div>' + o.volet : '') + '</div>';
  }

  /* Coque reprise par les autres écrans du back-office réel (parcours 9) : mêmes menu, bandeau et volet */
  window.FSB = function (c, o) { T = c.t; return coque(o); };

  /* ---------- Page « Chauffeurs et services » ---------- */

  function ligne(l, o) {
    /* Statut : « Ouvert » avec l'action, ou « Fermé » avec, pour un service fermé par un gestionnaire, la mention du rôle (closedByRole) */
    var statut;
    if (l.ferme) {
      statut = '<span class="fsb-badge fsb-b-ferme">' + t('bo.fs.ferme') + '</span>' + (l.par === 'FLEET_MANAGER' ? '<span class="fsb-sub">' + t('bo.fs.parGestionnaire') + '</span>' : '');
    } else {
      statut = '<span class="fsb-badge fsb-b-ouvert">' + t('bo.fs.ouvert') + '</span>' + (o.action ? '<button type="button" class="fsb-lienact" ' + (l.joue ? 'data-go="fs-volet"' : 'data-toast="' + t('bo.fs.toastAutreService', { nom: PAPE.nom }) + '"') + ' aria-label="' + t('bo.fs.fermerAria', { nom: l.chauffeur, jour: jh(l.ouvert).jour, heure: jh(l.ouvert).heure }) + '">' + t('bo.fs.fermerService') + '</button>' : '');
    }
    var fin = l.ferme ? l.fin + (l.par === 'FLEET_MANAGER' ? '<span class="fsb-sub">' + t('bo.fs.heureFermeture') + '</span>' : '') : '<span class="fsb-mute">' + t('bo.fs.enCours') + '</span>';
    var duree = l.ferme ? l.duree + (l.par === 'FLEET_MANAGER' ? '<span class="fsb-sub">' + t('bo.fs.jusquaFermeture') + '</span>' : '') : '<span class="fsb-mute">—</span>';
    return '<tr' + (l.mis ? ' class="fsb-mis"' : '') + '><th scope="row" class="fsb-fort">' + l.ouvert + '</th><td class="fsb-fort">' + l.chauffeur + '</td>' +
      '<td><span class="fsb-fort">' + l.plaque + '</span><span class="fsb-sub">' + t('bo.fs.numParc', { n: l.parc }) + '</span></td><td>' + statut + '</td><td>' + fin + '</td><td class="fsb-num">' + duree + '</td>' +
      '<td class="fsb-num">' + km(l.kmDebut) + '</td><td class="fsb-num">' + (l.kmFin != null ? km(l.kmFin) : '<span class="fsb-mute">—</span>') + '</td></tr>';
  }

  function pageServices(o) {
    o = o || {};
    var pape = { ouvert: PAPE.ouvert, chauffeur: PAPE.nom, plaque: PAPE.plaque, parc: PAPE.parc, kmDebut: PAPE.kmDebut, mis: !!o.mis, joue: true };
    if (o.papeFerme) {
      pape.ferme = true; pape.par = o.papeFerme; pape.kmFin = o.papeFerme === 'FLEET_MANAGER' ? parseInt(o.kmFin || '12540', 10) : 12538;
      pape.fin = o.papeFerme === 'FLEET_MANAGER' ? '18/12/2026 · 18:43' : '18/12/2026 · 18:31';
      pape.duree = o.papeFerme === 'FLEET_MANAGER' ? '11 h 39' : '11 h 27';
    }
    var lignes = [
      { ouvert: '18/12/2026 · 15:10', chauffeur: 'Modou DÉMO', plaque: 'DEMO-ZG-02', parc: '02', kmDebut: 9120 },
      pape,
      { ouvert: '18/12/2026 · 07:02', chauffeur: 'Lamine DÉMO', plaque: 'DEMO-ZG-01', parc: '01', kmDebut: 12301, ferme: true, par: 'DRIVER', fin: '18/12/2026 · 15:06', duree: '8 h 04', kmFin: 12358 },
      { ouvert: '17/12/2026 · 15:09', chauffeur: 'Pape DÉMO', plaque: 'DEMO-ZG-03', parc: '03', kmDebut: 12414, ferme: true, par: 'DRIVER', fin: '17/12/2026 · 21:01', duree: '5 h 52', kmFin: 12480 },
      { ouvert: '17/12/2026 · 07:03', chauffeur: 'Lamine DÉMO', plaque: 'DEMO-ZG-01', parc: '01', kmDebut: 12244, ferme: true, par: 'DRIVER', fin: '17/12/2026 · 15:04', duree: '8 h 01', kmFin: 12301 }
    ];
    var action = !o.sansAction;
    var corps = '<header class="fsb-entete"><h1>' + t('bo.fs.titreServices') + '</h1><p>' + t('bo.fs.introPage') + '</p></header>' +
      '<section class="fsb-bloc fsb-planning" aria-labelledby="fs-pl"><h2 id="fs-pl">' + t('bo.fs.planning') + '</h2><p class="fsb-mute">' + t('bo.fs.blocInchange') + '</p></section>' +
      '<section class="fsb-bloc" id="fs-services" aria-labelledby="fs-sv"><h2 id="fs-sv">' + t('bo.fs.services') + '</h2>' + (o.papeFerme === 'FLEET_MANAGER' ? bandeauOk() : '') + '<p class="fsb-intro">' + t('bo.fs.introServices') + '</p>' +
      '<div class="fsb-filtres" aria-hidden="true"><span>' + t('bo.fs.filtreStatut') + '</span><span>' + t('bo.fs.filtreVehicule') + '</span><span>' + t('bo.fs.filtreDates') + '</span></div>' +
      '<div class="fsb-tableau" role="region" aria-label="' + t('bo.fs.services') + '" tabindex="0"><table class="fsb-table"><caption class="fsb-cache">' + t('bo.fs.captionServices') + '</caption><thead><tr>' +
      '<th scope="col">' + t('bo.fs.col.ouverture') + '</th><th scope="col">' + t('bo.fs.col.chauffeur') + '</th><th scope="col">' + t('bo.fs.col.vehicule') + '</th><th scope="col">' + t('bo.fs.col.statut') + '</th><th scope="col">' + t('bo.fs.col.fin') + '</th><th scope="col" class="fsb-num">' + t('bo.fs.col.duree') + '</th><th scope="col" class="fsb-num">' + t('bo.fs.col.kmDebut') + '</th><th scope="col" class="fsb-num">' + t('bo.fs.col.kmFin') + '</th></tr></thead><tbody>' +
      lignes.map(function (l) { return ligne(l, { action: action }); }).join('') + '</tbody></table></div></section>' +
      '<section class="fsb-bloc fsb-planning" aria-labelledby="fs-ch"><h2 id="fs-ch">' + t('bo.fs.chauffeurs') + '</h2><p class="fsb-mute">' + t('bo.fs.blocInchange') + '</p></section>';
    /* La page s'ouvre sur le bloc « Services » : le planning, au-dessus, défile hors de l'écran */
    setTimeout(function () {
      var c = document.getElementById('fsb-contenu'), s = document.getElementById('fs-services');
      if (c && s && !c.getAttribute('data-defile-fait')) { c.setAttribute('data-defile-fait', '1'); c.scrollTop = s.offsetTop - 16; }
    }, 0);
    return corps;
  }

  /* Bandeau de page après fermeture (zone de message de la page, annoncée aux lecteurs d'écran) */
  function bandeauOk() {
    return '<div class="fsb-msg fsb-msg-ok" role="status">' + ic('valide', 22) + '<div><b>' + t('bo.fs.okPageTitre', { nom: PAPE.nom, plaque: PAPE.plaque }) + '</b> ' + t('bo.fs.okPageTexte') + '</div></div>';
  }

  E.fs_liste = ecran(function (c, d) {
    return coque({ role: 'gestionnaire', actif: 'chauffeurs', liens: { caisse: 'fs-caisse', chauffeurs: 'fs-liste' }, contenu: pageServices({ mis: true }) });
  });
  E.fs_liste_admin = ecran(function (c, d) {
    return coque({ role: 'admin', actif: 'chauffeurs', contenu: pageServices({ sansAction: true, mis: true }) });
  });
  E.fs_liste_apres = ecran(function (c, d) {
    return coque({ role: 'gestionnaire', actif: 'chauffeurs', liens: { caisse: 'fs-caisse' }, contenu: pageServices({ papeFerme: 'FLEET_MANAGER', kmFin: d.fsKm, mis: true }) });
  });
  E.fs_liste_deja = ecran(function (c, d) {
    return coque({ role: 'gestionnaire', actif: 'chauffeurs', liens: { caisse: 'fs-caisse' }, contenu: pageServices({ papeFerme: 'DRIVER', mis: true }) });
  });

  /* ---------- Volet ---------- */

  function volet(o) {
    return '<section class="fsb-volet" role="dialog" aria-modal="true" aria-labelledby="fs-vt"' + (o.busy ? ' aria-busy="true"' : '') + '>' +
      '<header class="fsb-vtete"><div><h2 id="fs-vt">' + o.titre + '</h2>' + (o.sous ? '<p>' + o.sous + '</p>' : '') + '</div>' +
      '<button type="button" class="fsb-b fsb-b-s fsb-b-petit" data-go="' + (o.ferme || 'fs-liste') + '"' + (o.busy ? ' disabled' : '') + '>' + t('bo.fs.revenirListe') + '</button></header>' +
      '<div class="fsb-vcorps">' + o.corps + '</div></section>';
  }
  function sousTitre() { return t('bo.fs.sousTitre', { nom: PAPE.nom, plaque: PAPE.plaque, jour: jh(PAPE.ouvert).jour, heure: jh(PAPE.ouvert).heure }); }

  function recap(lignes) {
    return '<dl class="fsb-recap">' + lignes.map(function (l) {
      return '<div><dt>' + l[0] + '</dt><dd>' + l[1] + (l[2] ? '<small>' + l[2] + '</small>' : '') + '</dd></div>';
    }).join('') + '</dl>';
  }
  /* Message d'avertissement de la charte (jaune clair), pour les refus du serveur autres que la saisie */
  function avert(titre, texte, extra) {
    return '<div class="fsb-msg fsb-msg-av" tabindex="-1" role="group">' + ic('alerte', 22) + '<div><b>' + titre + '</b>' + (texte ? '<p>' + texte + '</p>' : '') + (extra || '') + '</div></div>';
  }
  /* Erreur de saisie (charte : rouge clair, texte rouge, contour du champ rouge) */
  function erreur(titre, texte, extra) {
    return '<div class="fsb-msg fsb-msg-er" tabindex="-1" role="alert">' + ic('alerte', 22) + '<div><b>' + titre + '</b>' + (texte ? '<p>' + texte + '</p>' : '') + (extra || '') + '</div></div>';
  }
  function actions(l) { return '<div class="fsb-actions">' + l.join('') + '</div>'; }
  function bs(txt, go, o) { o = o || {}; return '<button type="button" class="fsb-b fsb-b-s"' + (go ? ' data-go="' + go + '"' : '') + (o.act ? ' data-act="' + o.act + '"' : '') + (o.dis ? ' disabled' : '') + '>' + txt + '</button>'; }
  function bp(txt, go, o) { o = o || {}; return '<button type="button" class="fsb-b fsb-b-p"' + (go ? ' data-go="' + go + '"' : '') + (o.act ? ' data-act="' + o.act + '"' : '') + (o.dis ? ' disabled' : '') + '>' + txt + '</button>'; }

  function recapService(d, avecKm) {
    var tp = t('bo.fs.tricyclePlaque', { plaque: PAPE.plaque, parc: PAPE.parc });
    var l = [[t('bo.fs.rc.chauffeur'), PAPE.nom], [t('bo.fs.rc.tel'), PAPE.tel], [t('bo.fs.rc.tricycle'), tp], [t('bo.fs.rc.kmDebut'), km(PAPE.kmDebut)]];
    if (d.fsLu === false) l.push([t('bo.fs.rc.dernier'), t('bo.fs.rc.nonLu'), t('bo.fs.rc.nonLuNote')]);
    else l.push([t('bo.fs.rc.dernier'), km(PAPE.dernier), t('bo.fs.rc.luNote')]);
    return recap(l);
  }

  /* Étape 1 : saisie du kilométrage de fin */
  function etapeSaisie(c, d) {
    var err = d.fsErr, km422 = err === '422';
    var valeur = d.fsKm != null ? d.fsKm : '';
    var aide = d.fsLu === false ? t('bo.fs.aideNonLu') : t('bo.fs.aideLu', { km: km(PAPE.dernier) });
    var msgChamp = err === 'vide' ? t('bo.fs.errVide') : (err === 'format' ? t('bo.fs.errFormat') : '');
    var corps = recapService(d) +
      (km422 ? '' : '<div class="fsb-msg fsb-msg-av"><span class="fsb-ico">' + ic('telephone', 22) + '</span><div><b>' + t('bo.fs.joindreTitre') + '</b>' +
      '<p>' + t('bo.fs.joindreTexte', { nom: PAPE.nom }) + '</p></div></div>') +
      (km422 ? erreur(t('bo.fs.refus422Titre'), t('bo.fs.refus422Texte'), '<p class="fsb-dr">' + t('bo.fs.refus422Releve', { dernier: km(PAPE.dernier), debut: km(PAPE.kmDebut) }) + '</p>') : '') +
      '<div class="fsb-champ"><label for="fs-km">' + t('bo.fs.champKm') + ' <span class="fsb-mute">' + t('bo.fs.champKmPrecision') + '</span></label>' +
      '<div class="fsb-saisie' + (err ? ' fsb-inv' : '') + '"><input id="fs-km" data-fs-km type="text" inputmode="numeric" autocomplete="off" value="' + esc(valeur) + '" aria-required="true" aria-describedby="fs-km-aide' + (msgChamp ? ' fs-km-err' : '') + '"' + (err ? ' aria-invalid="true"' : '') + '><span class="fsb-unite" aria-hidden="true">' + t('bo.fs.uniteKm') + '</span></div>' +
      (msgChamp ? '<p class="fsb-fe" id="fs-km-err" role="alert">' + ic('info', 18) + '<span>' + msgChamp + '</span></p>' : '') +
      '<p class="fsb-aide" id="fs-km-aide">' + aide + '</p></div>' +
      actions([bs(t('commun.annuler'), 'fs-liste'), bp(t('bo.fs.verifier'), null, { act: 'fsControler' })]);
    return volet({ titre: t('bo.fs.fermerService'), sous: sousTitre(), corps: corps });
  }

  /* Étape 2 : confirmation, ce que produit la fermeture */
  function etapeConfirme(c, d, busy) {
    var n = parseInt(d.fsKm || '0', 10);
    var corps = '<p class="fsb-confirm">' + t('bo.fs.confirmeTitre') + '</p>' +
      recap([[t('bo.fs.rc.chauffeur'), PAPE.nom], [t('bo.fs.rc.tricycle'), t('bo.fs.tricyclePlaque', { plaque: PAPE.plaque, parc: PAPE.parc })], [t('bo.fs.kmFin'), km(n), (n >= PAPE.kmDebut ? t('bo.fs.depuisPrise', { km: km(n - PAPE.kmDebut) }) : '')]]) +
      '<h4 class="fsb-h4">' + t('bo.fs.effetsTitre') + '</h4>' +
      '<ul class="fsb-effets">' +
      '<li>' + t('bo.fs.effet1', { nom: PAPE.nom }) + '</li>' +
      '<li>' + t('bo.fs.effet2') + '</li>' +
      '<li>' + t('bo.fs.effet3') + '</li>' +
      '<li>' + t('bo.fs.effet4') + '</li></ul>' +
      '<div class="fsb-msg fsb-msg-in"><span class="fsb-ico">' + ic('tablette', 22) + '</span><div><b>' + t('bo.fs.telTitre') + '</b>' +
      '<p>' + t('bo.fs.telTexte') + '</p></div></div>' +
      (busy ? '<p class="fsb-attente" role="status"><span class="fsb-spin" aria-hidden="true"></span>' + t('bo.fs.enCoursFermeture') + '</p>' : '') +
      actions([bs(t('bo.fs.modifierSaisie'), 'fs-volet', { dis: busy }), busy ? '<button type="button" class="fsb-b fsb-b-p" aria-disabled="true" disabled>' + t('bo.fs.enCoursFermeture') + '</button>' : bp(t('bo.fs.fermerService'), null, { act: 'fsConfirmer' })]);
    return volet({ titre: t('bo.fs.fermerService'), sous: sousTitre(), corps: corps, busy: busy });
  }

  E.fs_volet = ecran(function (c, d) { return coque({ role: 'gestionnaire', actif: 'chauffeurs', contenu: pageServices({ mis: true }), volet: etapeSaisie(c, d) }); });
  E.fs_confirme = ecran(function (c, d) { return coque({ role: 'gestionnaire', actif: 'chauffeurs', contenu: pageServices({ mis: true }), volet: etapeConfirme(c, d, false) }); });
  E.fs_envoi = ecran(function (c, d) { return coque({ role: 'gestionnaire', actif: 'chauffeurs', contenu: pageServices({ mis: true }), volet: etapeConfirme(c, d, true) }); });

  /* Réussite : récapitulatif du service (ShiftSummary) et accès à la remise créée (cashHandoverId) */
  E.fs_ok = ecran(function (c, d) {
    var n = parseInt(d.fsKm || '12540', 10);
    var corps = '<div class="fsb-msg fsb-msg-ok" role="status">' + ic('valide', 22) + '<div><b>' + t('bo.fs.okTitre', { heure: RESUME.fermeA }) + '</b> ' + t('bo.fs.okTexte', { nom: PAPE.nom }) + '</div></div>' +
      recap([[t('bo.fs.ok.tricycle'), t('bo.fs.tricyclePlaque', { plaque: PAPE.plaque, parc: PAPE.parc }), t('bo.fs.ok.libre')], [t('bo.fs.kmFin'), km(n)], [t('bo.fs.ok.courses'), String(RESUME.courses)], [t('bo.fs.ok.especes'), f(RESUME.especes)], [t('bo.fs.ok.mobiles'), f(RESUME.mobile), t('bo.fs.ok.mobilesNote')], [t('bo.fs.ok.nonPayees'), String(RESUME.nonPayees)]]) +
      '<p class="fsb-note"><b>' + t('bo.fs.ok.noteMontant') + '</b></p>' +
      '<div class="fsb-remise"><div><b>' + t('bo.fs.ok.remiseTitre') + '</b><span>' + t('bo.fs.ok.remiseTexte') + '</span></div><span class="fsb-badge fsb-b-valider">' + t('bo.fs.aValider') + '</span></div>' +
      '<p class="fsb-note">' + t('bo.fs.ok.noteTel', { nom: PAPE.nom }) + '</p>' +
      actions([bs(t('bo.fs.revenirListe'), 'fs-liste-apres'), bp(t('bo.fs.voirRemise'), 'fs-caisse')]);
    return coque({ role: 'gestionnaire', actif: 'chauffeurs', contenu: pageServices({ mis: true }), volet: volet({ titre: t('bo.fs.okVoletTitre'), sous: t('bo.fs.okVoletSous', { nom: PAPE.nom, plaque: PAPE.plaque }), corps: corps, ferme: 'fs-liste-apres' }) });
  });

  /* États de refus et d'incertitude, tous dans le volet : le service reste ouvert, rien n'est écrit sauf la réussite */
  function voletRefus(titre, corps) {
    return coque({ role: 'gestionnaire', actif: 'chauffeurs', contenu: pageServices({ mis: true }), volet: volet({ titre: titre, sous: sousTitre(), corps: corps }) });
  }

  /* 422 ODOMETER_INVALID : retour à la saisie, valeur gardée, champ marqué */
  E.fs_km_refuse = ecran(function (c, d) {
    return coque({ role: 'gestionnaire', actif: 'chauffeurs', contenu: pageServices({ mis: true }), volet: etapeSaisie(c, { fsErr: '422', fsKm: d.fsKm, fsLu: d.fsLu }) });
  });

  /* 409 NO_OPEN_SHIFT */
  E.fs_deja = ecran(function (c, d) {
    return voletRefus(t('bo.fs.fermerService'),
      avert(t('bo.fs.dejaTitre'), t('bo.fs.dejaTexte')) +
      '<p class="fsb-texte">' + t('bo.fs.dejaActualiser') + '</p>' +
      actions([bs(t('bo.fs.revenirListe'), 'fs-liste'), bp(t('bo.fs.actualiserListe'), 'fs-liste-deja')]));
  });

  /* 409 RIDE_IN_PROGRESS : le refus ne dit pas l'état de la course ; les deux cas sont écrits */
  E.fs_course = ecran(function (c, d) {
    return voletRefus(t('bo.fs.fermerService'),
      avert(t('bo.fs.courseTitre'), t('bo.fs.courseTexte')) +
      '<h4 class="fsb-h4">' + t('bo.fs.queFaire') + '</h4><p class="fsb-texte">' + t('bo.fs.courseEtat', { nom: PAPE.nom }) + '</p>' +
      '<div class="fsb-cas"><b>' + t('bo.fs.casAvantTitre') + '</b><span>' + t('bo.fs.casAvantEtat') + '</span>' +
      '<p>' + t('bo.fs.casAvantTexte') + '</p></div>' +
      '<div class="fsb-cas"><b>' + t('bo.fs.casBordTitre') + '</b><span>' + t('bo.fs.casBordEtat') + '</span>' +
      '<p>' + t('bo.fs.casBordTexte') + '</p></div>' +
      actions([bs(t('bo.fs.ouvrirCourses'), null, { act: 'fsCourses' }), bp(t('bo.fs.reessayer'), 'fs-confirme')]));
  });

  /* 409 WAVE_PAYMENT_PENDING : courses en attente, sans donnée du passager (ADR 0069) */
  E.fs_wave = ecran(function (c, d) {
    var courses = [['7f3a91c2', 500, '18:50'], ['b04e5d18', 500, '18:58']];
    return voletRefus(t('bo.fs.fermerService'),
      avert(t('bo.fs.waveTitre'), t('bo.fs.waveTexte')) +
      '<table class="fsb-mini"><caption class="fsb-h4">' + t('bo.fs.waveCaption') + '</caption><thead><tr><th scope="col">' + t('bo.fs.waveCourse') + '</th><th scope="col" class="fsb-num">' + t('bo.fs.waveMontant') + '</th><th scope="col">' + t('bo.fs.waveEcheance') + '</th></tr></thead><tbody>' +
      courses.map(function (r) { return '<tr><td>' + t('bo.fs.waveTerminee') + '<span class="fsb-sub">' + t('bo.fs.waveRef', { ref: r[0] }) + '</span></td><td class="fsb-num fsb-fort">' + f(r[1]) + '</td><td>' + r[2] + '</td></tr>'; }).join('') + '</tbody></table>' +
      '<h4 class="fsb-h4">' + t('bo.fs.queFaire') + '</h4>' +
      '<ul class="fsb-effets"><li>' + t('bo.fs.waveEffet1') + '</li>' +
      '<li>' + t('bo.fs.waveEffet2', { heure: courses[courses.length - 1][2] }) + '</li>' +
      '<li>' + t('bo.fs.waveEffet3') + '</li></ul>' +
      actions([bs(t('bo.fs.revenirListe'), 'fs-liste'), bp(t('bo.fs.reessayer'), 'fs-confirme')]));
  });

  /* Réponse non reçue : même demande, même clé d'idempotence, donc jamais deux fermetures */
  E.fs_reseau = ecran(function (c, d) {
    return voletRefus(t('bo.fs.fermerService'),
      avert(t('bo.fs.reseauTitre'), t('bo.fs.reseauTexte')) +
      '<p class="fsb-texte"><b>' + t('bo.fs.reseauConseilTitre') + '</b> ' + t('bo.fs.reseauConseil') + '</p>' +
      actions([bs(t('bo.fs.actualiserListe'), 'fs-liste'), bp(t('bo.fs.reessayer'), 'fs-envoi')]));
  });

  /* 403 FORBIDDEN : le rôle ne permet pas la fermeture (messages communs du back-office) */
  E.fs_403 = ecran(function (c, d) {
    return voletRefus(t('bo.fs.fermerService'),
      avert(t('bo.fs.accesTitre'), t('bo.fs.accesTexte')) +
      actions([bs(t('bo.fs.revenirListe'), 'fs-liste'), bp(t('bo.fs.accueil'), null, { act: 'fsAccueil' })]));
  });

  /* Caisse : la remise créée à la fermeture, en tête de la liste */
  E.fs_caisse = ecran(function (c, d) {
    var lignes = [
      ['18/12 · 07:04 – ' + RESUME.fermeA, PAPE.nom, PAPE.parc, 4, RESUME.especes, true],
      ['17/12 · 15:09 – 21:01', 'Pape DÉMO', '03', 3, 1500, false]
    ];
    var corps = '<header class="fsb-entete"><h1>' + t('bo.fs.caisseTitre') + '</h1><p>' + t('bo.fs.caisseIntro') + '</p></header>' +
      '<section class="fsb-bloc" aria-labelledby="fs-rm"><h2 id="fs-rm">' + t('bo.fs.caisseBloc') + '</h2><div class="fsb-tableau"><table class="fsb-table"><caption class="fsb-cache">' + t('bo.fs.caisseBloc') + '</caption><thead><tr><th scope="col">' + t('bo.fs.caisse.service') + '</th><th scope="col">' + t('bo.fs.col.chauffeur') + '</th><th scope="col">' + t('bo.fs.caisse.tricycle') + '</th><th scope="col" class="fsb-num">' + t('bo.fs.caisse.especes') + '</th><th scope="col" class="fsb-num">' + t('bo.fs.caisse.attendu') + '</th><th scope="col">' + t('bo.fs.col.statut') + '</th></tr></thead><tbody>' +
      lignes.map(function (l) {
        return '<tr' + (l[5] ? ' class="fsb-mis"' : '') + '><th scope="row" class="fsb-fort">' + l[0] + '</th><td class="fsb-fort">' + l[1] + '</td><td>' + l[2] + '</td><td class="fsb-num">' + l[3] + '</td><td class="fsb-num fsb-fort">' + f(l[4]) + '</td>' +
          '<td>' + (l[5] ? '<span class="fsb-badge fsb-b-valider">' + t('bo.fs.aValider') + '</span><span class="fsb-sub">' + t('bo.fs.caisse.creee') + '</span>' : '<span class="fsb-badge fsb-b-ferme">' + t('bo.fs.caisse.validee') + '</span>') + '</td></tr>';
      }).join('') + '</tbody></table></div></section>' +
      '<div class="fsb-fin"><button type="button" class="fsb-b fsb-b-s" data-go="fs-liste-apres">' + t('bo.fs.retourServices') + '</button></div>';
    return coque({ role: 'gestionnaire', actif: 'caisse', liens: { chauffeurs: 'fs-liste-apres' }, contenu: corps });
  });
})();
