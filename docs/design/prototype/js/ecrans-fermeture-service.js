/* FIDJU — prototype : fermeture d'un service oublié par le gestionnaire de flotte (issue #735, L1-DRV-01 et L1-TRK-01, partie 3, maquette).
   Écran «&nbsp;Chauffeurs et services&nbsp;» du back-office réel (1280 × 800), son volet de fermeture, ses états et la ligne après fermeture.
   Textes écrits ici, en français seul (ADR 0057) ; dans le back-office Angular ils passeront par les fichiers de traduction.
   Contrat : closeShiftByManager (ADR 0021), ShiftManagerClose, ShiftSummary, ShiftCloseProblem. Aucune règle métier ajoutée :
   ni durée, ni seuil, ni délai (proposition 64 du README de design). */
(function () {
  var E = window.ECRANS = window.ECRANS || {};
  var esc = function (s) { return ui.esc(s); };
  var f = function (n) { return ui.fcfa(n); };
  var km = function (n) { return n.toLocaleString('fr-FR').replace(/[\s\u202f\u00a0]/g, '\u00a0') + '\u00a0km'; };

  var LOGO = '../logo/vectoriel/logo-fidju-sans-slogan.svg';

  /* Données fictives. Le service de Pape DÉMO est le service oublié ; ses chiffres viennent de la liste des véhicules
     (Vehicle.odometerKm, lu à l'ouverture de la page) et de la liste des chauffeurs (Driver.phoneNumber). */
  var PAPE = { nom: 'Pape DÉMO', tel: '77 000 00 03', plaque: 'DEMO-ZG-03', parc: '03', ouvert: '18/12/2026 · 07:04', kmDebut: 12480, dernier: 12486 };
  /* Course du service fermé : 6 courses, 4 payées en espèces (4 × 500 = 2 000 FCFA), 2 payées par Wave (1 000 FCFA) */
  var RESUME = { courses: 6, especes: 2000, mobile: 1000, nonPayees: 0, fermeA: '18:43' };

  /* Menu du back-office réel (backoffice/src/app/layout/navigation.ts), selon le rôle */
  var NAV = {
    gestionnaire: [['flotte', 'Flotte en direct'], ['courses', 'Courses'], ['chauffeurs', 'Chauffeurs et services'], ['caisse', 'Caisse'], ['vehicules', 'Véhicules et tablettes'], ['tarifs', 'Tarifs et zones'], ['paiement', 'Paramètres de paiement'], ['suivi', 'Paramètres de suivi']],
    admin: [['flotte', 'Flotte en direct'], ['chauffeurs', 'Chauffeurs et services'], ['caisse', 'Caisse'], ['vehicules', 'Véhicules et tablettes'], ['tarifs', 'Tarifs et zones'], ['attribution', 'Réglages d\u2019attribution'], ['paiement', 'Paramètres de paiement'], ['escalade', 'Paramètres d\u2019escalade des alertes'], ['suivi', 'Paramètres de suivi'], ['comptes', 'Comptes']]
  };
  var ROLES = {
    gestionnaire: { nom: 'Gestionnaire démo', ini: 'GD', role: 'Gestionnaire de flotte', nav: NAV.gestionnaire },
    admin: { nom: 'Administrateur démo', ini: 'AD', role: 'Administrateur', nav: NAV.admin }
  };

  /* Coque du back-office réel : menu noir de 264 px avec le logo sur plaque blanche, bandeau du haut, page, volet de 460 px */
  function coque(o) {
    var r = ROLES[o.role || 'gestionnaire'];
    var nav = r.nav.map(function (it) {
      var lien = o.liens && o.liens[it[0]];
      return '<li><button type="button" class="fsb-lien' + (it[0] === o.actif ? ' on' : '') + '"' + (it[0] === o.actif ? ' aria-current="page"' : '') +
        (lien ? ' data-go="' + lien + '"' : ' data-toast="Écran non prototypé à ce stade"') + '>' + it[1] + '</button></li>';
    }).join('');
    return '<div class="fsb">' +
      '<aside class="fsb-side"><div class="fsb-brand"><span class="fsb-plaque"><img src="' + LOGO + '" alt="FIDJU" width="166" height="40"></span><span class="fsb-zone">Back-office</span></div>' +
      '<nav aria-label="Menu principal"><ul class="fsb-nav">' + nav + '</ul></nav><p class="fsb-ctx">Pilote Ziguinchor</p></aside>' +
      '<div class="fsb-col"><header class="fsb-top"><div class="fsb-user"><span class="fsb-av" aria-hidden="true">' + r.ini + '</span><div><b>' + r.nom + '</b><span>' + r.role + '</span></div></div>' +
      '<button type="button" class="fsb-b fsb-b-s" data-toast="Déconnexion non prototypée">Se déconnecter</button></header>' +
      '<main class="fsb-contenu" id="fsb-contenu">' + (o.bandeau || '') + o.contenu + '</main></div>' +
      (o.volet ? '<div class="fsb-voile"></div>' + o.volet : '') + '</div>';
  }

  /* ---------- Page «&nbsp;Chauffeurs et services&nbsp;» ---------- */

  function ligne(l, o) {
    /* Statut : «&nbsp;Ouvert&nbsp;» avec l'action, ou «&nbsp;Fermé&nbsp;» avec, pour un service fermé par un gestionnaire, la mention du rôle (closedByRole) */
    var statut;
    if (l.ferme) {
      statut = '<span class="fsb-badge fsb-b-ferme">Fermé</span>' + (l.par === 'FLEET_MANAGER' ? '<span class="fsb-sub">par un gestionnaire de flotte</span>' : '');
    } else {
      statut = '<span class="fsb-badge fsb-b-ouvert">Ouvert</span>' + (o.action ? '<button type="button" class="fsb-lienact" data-go="fs-volet" aria-label="Fermer le service de ' + l.chauffeur + ', ouvert le ' + l.ouvert.replace(' · ', ' à ') + '">Fermer le service</button>' : '');
    }
    var fin = l.ferme ? l.fin + (l.par === 'FLEET_MANAGER' ? '<span class="fsb-sub">heure de la fermeture</span>' : '') : '<span class="fsb-mute">En cours</span>';
    var duree = l.ferme ? l.duree + (l.par === 'FLEET_MANAGER' ? '<span class="fsb-sub">jusqu\u2019à la fermeture</span>' : '') : '<span class="fsb-mute">—</span>';
    return '<tr' + (l.mis ? ' class="fsb-mis"' : '') + '><th scope="row" class="fsb-fort">' + l.ouvert + '</th><td class="fsb-fort">' + l.chauffeur + '</td>' +
      '<td><span class="fsb-fort">' + l.plaque + '</span><span class="fsb-sub">N° ' + l.parc + '</span></td><td>' + statut + '</td><td>' + fin + '</td><td class="fsb-num">' + duree + '</td>' +
      '<td class="fsb-num">' + km(l.kmDebut) + '</td><td class="fsb-num">' + (l.kmFin != null ? km(l.kmFin) : '<span class="fsb-mute">—</span>') + '</td></tr>';
  }

  function pageServices(o) {
    o = o || {};
    var pape = { ouvert: PAPE.ouvert, chauffeur: PAPE.nom, plaque: PAPE.plaque, parc: PAPE.parc, kmDebut: PAPE.kmDebut, mis: !!o.mis };
    if (o.papeFerme) {
      pape.ferme = true; pape.par = o.papeFerme; pape.kmFin = o.papeFerme === 'FLEET_MANAGER' ? 12540 : 12538;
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
    var corps = '<header class="fsb-entete"><h1>Chauffeurs et services</h1><p>Le planning des services prévus, puis les services ouverts par les chauffeurs et fermés par eux ou par un gestionnaire de flotte. Les heures sont celles de Dakar.</p></header>' +
      '<section class="fsb-bloc fsb-planning" aria-labelledby="fs-pl"><h2 id="fs-pl">Planning des services</h2><p class="fsb-mute">Bloc inchangé, non redessiné dans cette maquette.</p></section>' +
      '<section class="fsb-bloc" id="fs-services" aria-labelledby="fs-sv"><h2 id="fs-sv">Services</h2>' + (o.papeFerme === 'FLEET_MANAGER' ? bandeauOk() : '') + '<p class="fsb-intro">Services ouverts par les chauffeurs, fermés par eux ou par un gestionnaire de flotte, du plus récent au plus ancien.</p>' +
      '<div class="fsb-filtres" aria-hidden="true"><span>Statut : Tous les statuts</span><span>Véhicule : Tous les véhicules</span><span>Du … au …</span></div>' +
      '<div class="fsb-tableau" role="region" aria-label="Services" tabindex="0"><table class="fsb-table"><caption class="fsb-cache">Services des chauffeurs, du plus récemment ouvert au plus ancien</caption><thead><tr>' +
      '<th scope="col">Ouverture</th><th scope="col">Chauffeur</th><th scope="col">Véhicule</th><th scope="col">Statut</th><th scope="col">Fin</th><th scope="col" class="fsb-num">Durée</th><th scope="col" class="fsb-num">Km au début</th><th scope="col" class="fsb-num">Km à la fin</th></tr></thead><tbody>' +
      lignes.map(function (l) { return ligne(l, { action: action }); }).join('') + '</tbody></table></div></section>' +
      '<section class="fsb-bloc fsb-planning" aria-labelledby="fs-ch"><h2 id="fs-ch">Chauffeurs</h2><p class="fsb-mute">Bloc inchangé, non redessiné dans cette maquette.</p></section>';
    /* La page s'ouvre sur le bloc «&nbsp;Services&nbsp;» : le planning, au-dessus, défile hors de l'écran */
    setTimeout(function () {
      var c = document.getElementById('fsb-contenu'), s = document.getElementById('fs-services');
      if (c && s && !c.getAttribute('data-defile-fait')) { c.setAttribute('data-defile-fait', '1'); c.scrollTop = s.offsetTop - 16; }
    }, 0);
    return corps;
  }

  /* Bandeau de page après fermeture (zone de message de la page, annoncée aux lecteurs d'écran) */
  function bandeauOk() {
    return '<div class="fsb-msg fsb-msg-ok" role="status">' + ic('valide', 22) + '<div><b>Service fermé : ' + PAPE.nom + ', ' + PAPE.plaque + '.</b> La remise de caisse est créée, à valider dans «&nbsp;Caisse&nbsp;».</div></div>';
  }

  E.fs_liste = function (c, d) {
    return coque({ role: 'gestionnaire', actif: 'chauffeurs', liens: { caisse: 'fs-caisse', chauffeurs: 'fs-liste' }, contenu: pageServices({ mis: true }) });
  };
  E.fs_liste_admin = function (c, d) {
    return coque({ role: 'admin', actif: 'chauffeurs', contenu: pageServices({ sansAction: true, mis: true }) });
  };
  E.fs_liste_apres = function (c, d) {
    return coque({ role: 'gestionnaire', actif: 'chauffeurs', liens: { caisse: 'fs-caisse' }, contenu: pageServices({ papeFerme: 'FLEET_MANAGER', mis: true }) });
  };
  E.fs_liste_deja = function (c, d) {
    return coque({ role: 'gestionnaire', actif: 'chauffeurs', liens: { caisse: 'fs-caisse' }, contenu: pageServices({ papeFerme: 'DRIVER', mis: true }) });
  };

  /* ---------- Volet ---------- */

  function volet(o) {
    return '<section class="fsb-volet" role="dialog" aria-modal="true" aria-labelledby="fs-vt"' + (o.busy ? ' aria-busy="true"' : '') + '>' +
      '<header class="fsb-vtete"><div><h2 id="fs-vt">' + o.titre + '</h2>' + (o.sous ? '<p>' + o.sous + '</p>' : '') + '</div>' +
      '<button type="button" class="fsb-b fsb-b-s fsb-b-petit" data-go="' + (o.ferme || 'fs-liste') + '"' + (o.busy ? ' disabled' : '') + '>Revenir à la liste</button></header>' +
      '<div class="fsb-vcorps">' + o.corps + '</div></section>';
  }
  function sousTitre() { return PAPE.nom + ' · tricycle ' + PAPE.plaque + ' · service ouvert le ' + PAPE.ouvert.replace(' · ', ' à ') + (' (heure de Dakar)'); }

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
    var l = [['Chauffeur', PAPE.nom], ['Téléphone du chauffeur', PAPE.tel], ['Tricycle', PAPE.plaque + ' · N° ' + PAPE.parc], ['Km au début du service', km(PAPE.kmDebut)]];
    if (d.fsLu === false) l.push(['Dernier relevé du tricycle', 'non lu', 'La liste des véhicules n\u2019a pas pu être lue.']);
    else l.push(['Dernier relevé du tricycle', km(PAPE.dernier), 'lu à l\u2019ouverture de la page']);
    return recap(l);
  }

  /* Étape 1 : saisie du kilométrage de fin */
  function etapeSaisie(c, d) {
    var err = d.fsErr, km422 = err === '422';
    var valeur = d.fsKm != null ? d.fsKm : '';
    var aide = d.fsLu === false
      ? 'Entier, sans espace. Le serveur refuse un kilométrage inférieur au dernier relevé du tricycle ou au début du service.'
      : 'Entier, sans espace. Au moins ' + km(PAPE.dernier) + ', le dernier relevé lu : une valeur égale est acceptée. Une erreur se corrige ensuite dans «&nbsp;Relevés de kilométrage&nbsp;».';
    var msgChamp = err === 'vide' ? 'Saisissez le kilométrage de fin pour continuer.' : (err === 'format' ? 'Le kilométrage est un nombre entier, sans espace ni lettre.' : '');
    var corps = recapService(d) +
      (km422 ? '' : '<div class="fsb-msg fsb-msg-av"><span class="fsb-ico">' + ic('telephone', 22) + '</span><div><b>Joignez d\u2019abord le chauffeur</b>' +
      '<p>Appelez ' + PAPE.nom + ' avant de fermer son service. Il peut lire le compteur du tricycle, et dire s\u2019il a une course hélée commencée sans réseau : après la fermeture, cette course serait refusée et ses espèces ne seraient pas comptées dans le montant attendu de sa remise de caisse.</p></div></div>') +
      (km422 ? erreur('Kilométrage refusé : rien n\u2019a été enregistré', 'Il est inférieur au dernier relevé du tricycle ou au kilométrage de début du service. Vérifiez le compteur, puis corrigez la saisie.', '<p class="fsb-dr">Dernier relevé lu : ' + km(PAPE.dernier) + ' · début du service : ' + km(PAPE.kmDebut) + '.</p>') : '') +
      '<div class="fsb-champ"><label for="fs-km">Kilométrage de fin <span class="fsb-mute">(compteur du tricycle)</span></label>' +
      '<div class="fsb-saisie' + (err ? ' fsb-inv' : '') + '"><input id="fs-km" data-fs-km type="text" inputmode="numeric" autocomplete="off" value="' + esc(valeur) + '" aria-required="true" aria-describedby="fs-km-aide' + (msgChamp ? ' fs-km-err' : '') + '"' + (err ? ' aria-invalid="true"' : '') + '><span class="fsb-unite" aria-hidden="true">km</span></div>' +
      (msgChamp ? '<p class="fsb-fe" id="fs-km-err" role="alert">' + ic('info', 18) + '<span>' + msgChamp + '</span></p>' : '') +
      '<p class="fsb-aide" id="fs-km-aide">' + aide + '</p></div>' +
      actions([bs('Annuler', 'fs-liste'), bp('Vérifier la fermeture', null, { act: 'fsControler' })]);
    return volet({ titre: 'Fermer le service', sous: sousTitre(), corps: corps });
  }

  /* Étape 2 : confirmation, ce que produit la fermeture */
  function etapeConfirme(c, d, busy) {
    var n = parseInt(d.fsKm || '0', 10);
    var corps = '<p class="fsb-confirm">Un service fermé ne se rouvre pas.</p>' +
      recap([['Chauffeur', PAPE.nom], ['Tricycle', PAPE.plaque + ' · N° ' + PAPE.parc], ['Kilométrage de fin', km(n), (n >= PAPE.kmDebut ? km(n - PAPE.kmDebut) + ' depuis la prise de service' : '')]]) +
      '<h4 class="fsb-h4">Ce que fait la fermeture</h4>' +
      '<ul class="fsb-effets">' +
      '<li>' + PAPE.nom + ' n\u2019est plus en service ; le tricycle est libre.</li>' +
      '<li>L\u2019heure enregistrée est celle de la fermeture, pas celle de la fin du travail du chauffeur. Elle ne se saisit pas.</li>' +
      '<li>Le kilométrage devient le relevé de fin, et la fermeture est journalisée, avec votre compte comme auteur.</li>' +
      '<li>Une remise de caisse est créée, à valider dans «\u00a0Caisse\u00a0», même sans espèces.</li></ul>' +
      '<div class="fsb-msg fsb-msg-in"><span class="fsb-ico">' + ic('tablette', 22) + '</span><div><b>Sur le téléphone du chauffeur</b>' +
      '<p>Il l\u2019apprend à sa prochaine lecture du service ou au retour du réseau. Les points mesurés d\u2019ici là sont refusés.</p></div></div>' +
      (busy ? '<p class="fsb-attente" role="status"><span class="fsb-spin" aria-hidden="true"></span>Fermeture en cours…</p>' : '') +
      actions([bs('Modifier la saisie', 'fs-volet', { dis: busy }), busy ? '<button type="button" class="fsb-b fsb-b-p" aria-disabled="true" disabled>Fermeture en cours…</button>' : bp('Fermer le service', null, { act: 'fsConfirmer' })]);
    return volet({ titre: 'Fermer le service', sous: sousTitre(), corps: corps, busy: busy });
  }

  E.fs_volet = function (c, d) { return coque({ role: 'gestionnaire', actif: 'chauffeurs', contenu: pageServices({ mis: true }), volet: etapeSaisie(c, d) }); };
  E.fs_confirme = function (c, d) { return coque({ role: 'gestionnaire', actif: 'chauffeurs', contenu: pageServices({ mis: true }), volet: etapeConfirme(c, d, false) }); };
  E.fs_envoi = function (c, d) { return coque({ role: 'gestionnaire', actif: 'chauffeurs', contenu: pageServices({ mis: true }), volet: etapeConfirme(c, d, true) }); };

  /* Réussite : récapitulatif du service (ShiftSummary) et accès à la remise créée (cashHandoverId) */
  E.fs_ok = function (c, d) {
    var n = parseInt(d.fsKm || '12540', 10);
    var corps = '<div class="fsb-msg fsb-msg-ok" role="status">' + ic('valide', 22) + '<div><b>Service fermé à ' + RESUME.fermeA + '.</b> ' + PAPE.nom + ' n\u2019est plus en service.</div></div>' +
      recap([['Tricycle', PAPE.plaque + ' · N° ' + PAPE.parc, 'de nouveau libre'], ['Kilométrage de fin', km(n)], ['Courses du service', String(RESUME.courses)], ['Espèces à remettre', f(RESUME.especes)], ['Paiements mobiles', f(RESUME.mobile), 'à titre d\u2019information, rien à remettre'], ['Courses non payées', String(RESUME.nonPayees)]]) +
      '<p class="fsb-note"><b>Le montant des espèces à remettre peut encore changer si le téléphone a des encaissements à envoyer. Vérifiez avec le chauffeur avant de valider la remise.</b></p>' +
      '<div class="fsb-remise"><div><b>Remise de caisse créée</b><span>Elle attend sa validation dans «&nbsp;Caisse&nbsp;».</span></div><span class="fsb-badge fsb-b-valider">À valider</span></div>' +
      '<p class="fsb-note">Le téléphone de ' + PAPE.nom + ' l\u2019apprendra à sa prochaine lecture du service, ou à son retour au réseau.</p>' +
      actions([bs('Revenir à la liste', 'fs-liste-apres'), bp('Voir la remise de caisse', 'fs-caisse')]);
    return coque({ role: 'gestionnaire', actif: 'chauffeurs', contenu: pageServices({ mis: true }), volet: volet({ titre: 'Service fermé', sous: PAPE.nom + ' · ' + PAPE.plaque, corps: corps, ferme: 'fs-liste-apres' }) });
  };

  /* États de refus et d'incertitude, tous dans le volet : le service reste ouvert, rien n'est écrit sauf la réussite */
  function voletRefus(titre, corps) {
    return coque({ role: 'gestionnaire', actif: 'chauffeurs', contenu: pageServices({ mis: true }), volet: volet({ titre: titre, sous: sousTitre(), corps: corps }) });
  }

  /* 422 ODOMETER_INVALID : retour à la saisie, valeur gardée, champ marqué */
  E.fs_km_refuse = function (c, d) {
    return coque({ role: 'gestionnaire', actif: 'chauffeurs', contenu: pageServices({ mis: true }), volet: etapeSaisie(c, { fsErr: '422', fsKm: d.fsKm, fsLu: d.fsLu }) });
  };

  /* 409 NO_OPEN_SHIFT */
  E.fs_deja = function (c, d) {
    return voletRefus('Fermer le service',
      avert('Ce service est déjà fermé', 'Ce service a déjà été fermé, par le chauffeur, par un gestionnaire ou par une de vos demandes précédentes. Cette demande n\u2019a rien enregistré.') +
      '<p class="fsb-texte">Actualisez la liste pour voir le service fermé.</p>' +
      actions([bs('Revenir à la liste', 'fs-liste'), bp('Actualiser la liste', 'fs-liste-deja')]));
  };

  /* 409 RIDE_IN_PROGRESS : le refus ne dit pas l'état de la course ; les deux cas sont écrits */
  E.fs_course = function (c, d) {
    return voletRefus('Fermer le service',
      avert('Fermeture refusée : une course est en cours', 'Un service ne se ferme pas pendant une course. Le service reste ouvert, rien n\u2019a été enregistré.') +
      '<h4 class="fsb-h4">Que faire ?</h4><p class="fsb-texte">«&nbsp;Courses&nbsp;» donne l\u2019état de la course de ' + PAPE.nom + '.</p>' +
      '<div class="fsb-cas"><b>Le passager n\u2019est pas encore monté</b><span>Course acceptée, ou chauffeur sur place</span>' +
      '<p>Demandez à l\u2019opérateur d\u2019exploitation d\u2019annuler la course dans «&nbsp;Courses&nbsp;» : le gestionnaire de flotte ne peut pas l\u2019annuler. Puis refaites la fermeture.</p></div>' +
      '<div class="fsb-cas"><b>Le passager est à bord</b><span>Course en cours</span>' +
      '<p>Seul le chauffeur peut terminer la course, depuis le téléphone du tricycle : joignez-le. Si vous ne pouvez pas le joindre, le back-office n\u2019a pas encore de geste pour ce cas.</p></div>' +
      actions([bs('Ouvrir «&nbsp;Courses&nbsp;»', null, { act: 'fsCourses' }), bp('Réessayer la fermeture', 'fs-confirme')]));
  };

  /* 409 WAVE_PAYMENT_PENDING : courses en attente, sans donnée du passager (ADR 0069) */
  E.fs_wave = function (c, d) {
    var courses = [['7f3a91c2', 500, '18:50'], ['b04e5d18', 500, '18:58']];
    return voletRefus('Fermer le service',
      avert('Fermeture refusée : des paiements Wave sont en attente', 'Des courses du service attendent encore leur paiement Wave. Le service reste ouvert, rien n\u2019a été enregistré.') +
      '<table class="fsb-mini"><caption class="fsb-h4">Courses en attente de paiement</caption><thead><tr><th scope="col">Course</th><th scope="col" class="fsb-num">Montant dû</th><th scope="col">Attente jusqu\u2019à</th></tr></thead><tbody>' +
      courses.map(function (r) { return '<tr><td>Terminée<span class="fsb-sub">réf. ' + r[0] + '</span></td><td class="fsb-num fsb-fort">' + f(r[1]) + '</td><td>' + r[2] + '</td></tr>'; }).join('') + '</tbody></table>' +
      '<h4 class="fsb-h4">Que faire ?</h4>' +
      '<ul class="fsb-effets"><li>Le chauffeur peut encaisser ces courses en espèces depuis son téléphone. Le refus est levé quand plus aucune course de la liste n\u2019attend son paiement.</li>' +
      '<li>Sinon, le refus cesse au plus tard à l\u2019échéance de chaque course, ici 18:58.</li>' +
      '<li>Vous ne pouvez pas déclarer un encaissement à la place du chauffeur.</li></ul>' +
      actions([bs('Revenir à la liste', 'fs-liste'), bp('Réessayer la fermeture', 'fs-confirme')]));
  };

  /* Réponse non reçue : même demande, même clé d'idempotence, donc jamais deux fermetures */
  E.fs_reseau = function (c, d) {
    return voletRefus('Fermer le service',
      avert('Fermeture non confirmée', 'La réponse du serveur n\u2019est pas arrivée (réseau coupé ou serveur occupé). Le service est peut-être déjà fermé : ne le considérez ni fermé, ni resté ouvert.') +
      '<p class="fsb-texte"><b>Réessayez la fermeture :</b> la même demande ne ferme jamais le service deux fois. Si elle avait abouti, le résultat s\u2019affichera. Vous pouvez aussi actualiser la liste pour voir l\u2019état du service.</p>' +
      actions([bs('Actualiser la liste', 'fs-liste'), bp('Réessayer la fermeture', 'fs-envoi')]));
  };

  /* 403 FORBIDDEN : le rôle ne permet pas la fermeture (messages communs du back-office) */
  E.fs_403 = function (c, d) {
    return voletRefus('Fermer le service',
      avert('Accès refusé', 'Votre compte n\u2019a pas le droit d\u2019effectuer cette action ou de voir ces données. Seul le gestionnaire de flotte ferme le service d\u2019un chauffeur. Rien n\u2019a été enregistré.') +
      actions([bs('Revenir à la liste', 'fs-liste'), bp('Retour à l\u2019accueil', null, { act: 'fsAccueil' })]));
  };

  /* Caisse : la remise créée à la fermeture, en tête de la liste */
  E.fs_caisse = function (c, d) {
    var lignes = [
      ['18/12 · 07:04 – ' + RESUME.fermeA, PAPE.nom, PAPE.parc, 4, RESUME.especes, true],
      ['17/12 · 15:09 – 21:01', 'Pape DÉMO', '03', 3, 1500, false]
    ];
    var corps = '<header class="fsb-entete"><h1>Caisse</h1><p>Les remises de caisse des services fermés, créées par le système à la fermeture de chaque service. Le gestionnaire de flotte valide chaque remise.</p></header>' +
      '<section class="fsb-bloc" aria-labelledby="fs-rm"><h2 id="fs-rm">Remises de caisse</h2><div class="fsb-tableau"><table class="fsb-table"><caption class="fsb-cache">Remises de caisse</caption><thead><tr><th scope="col">Service</th><th scope="col">Chauffeur</th><th scope="col">Tricycle</th><th scope="col" class="fsb-num">Courses en espèces</th><th scope="col" class="fsb-num">Montant attendu</th><th scope="col">Statut</th></tr></thead><tbody>' +
      lignes.map(function (l) {
        return '<tr' + (l[5] ? ' class="fsb-mis"' : '') + '><th scope="row" class="fsb-fort">' + l[0] + '</th><td class="fsb-fort">' + l[1] + '</td><td>' + l[2] + '</td><td class="fsb-num">' + l[3] + '</td><td class="fsb-num fsb-fort">' + f(l[4]) + '</td>' +
          '<td>' + (l[5] ? '<span class="fsb-badge fsb-b-valider">À valider</span><span class="fsb-sub">créée à la fermeture du service</span>' : '<span class="fsb-badge fsb-b-ferme">Validée</span>') + '</td></tr>';
      }).join('') + '</tbody></table></div></section>' +
      '<div class="fsb-fin"><button type="button" class="fsb-b fsb-b-s" data-go="fs-liste-apres">Retour à «&nbsp;Chauffeurs et services&nbsp;»</button></div>';
    return coque({ role: 'gestionnaire', actif: 'caisse', liens: { chauffeurs: 'fs-liste-apres' }, contenu: corps });
  };
})();
