/* FIDJU — prototype L0-05 : écrans de l'app chauffeur. Tous les écrans sont en téléphone portrait 360 × 800 dp (ADR 0056) :
   connexion, prise de service et disponibilité (planning, contrôle, kilométrage, hors planning, disponible, service fermé), course
   (proposée, refusée, vers le passager, sur place, en course, hélée), encaissement (paiement, encaissement, course payée,
   récapitulatif, fermetures refusées), alerte du chauffeur et états d'exception (position indisponible, session expirée,
   téléphone désactivé, actions en attente d'envoi). Français seul (ADR 0057), « téléphone » dans les textes du chauffeur (ADR 0058).
   Actions principales d'au moins 72 dp de haut, lisibles en plein soleil. Plus aucun écran en tablette paysage (issue #301). */
(function () {
  var E = window.ECRANS = window.ECRANS || {};
  var W = window.carte.W;

  function hl(c, d, sansPromesse) {
    if (c.online) return '';
    var n = d.file || 0;
    /* sansPromesse : écran dont le geste n'envoie rien (« Course annulée » du chauffeur) : le bandeau ne dit pas « les actions seront envoyées » */
    return '<div class="tab-hl" role="status">' + ic('horsreseau', 26) + '<span><b>' + c.t('d.hl.titre') + '</b>' +
      (n ? c.t('d.hl.file', { n: n }) : (sansPromesse ? '' : c.t('d.hl.rien'))) + '</span></div>';
  }

  /* Compteurs du jour, calculés à partir des courses du service : espèces encaissées (montants déclarés) */
  function compteurs(c, d) {
    var t = ui.totaux(d);
    return '<div class="compteurs">' +
      '<div><small>' + c.t('d.cpt.courses') + '</small><b>' + t.courses + '</b></div>' +
      '<div><small>' + c.t('d.cpt.especes') + '</small><b>' + ui.fcfa(t.declare) + '</b></div></div>';
  }
  function statut(c, cle, ton) {
    return '<span class="statut-pill ' + ton + '"><span class="statut-pt"></span>' + c.t(cle) + '</span>';
  }

  /* Connexion chauffeur par identifiant (matricule) et mot de passe — ADR 0010.
     Téléphone en portrait, 360 × 800, une colonne (ADR 0056). Selon l'ADR 0055 (décision 3), la zone
     des champs est la page de connexion de Keycloak, intégrée dans une vue web ; le reste est natif :
     logo, heure, tricycle, rappels, message « sans réseau » (la page n'est alors pas chargée). */
  E.c_connexion = function (c, d) {
    var lien = '../logo/vectoriel/logo-fidju-sans-slogan.svg';
    var nat = '<div class="chf-nat">' +
      '<div class="chf-haut"><span class="chf-logo"><img src="' + lien + '" alt="FIDJU" height="32"></span>' +
      '<div class="chf-horloge"><b>' + (c.heure || '07:02') + '</b><span>' + c.t('d.cnx.date') + '</span></div></div>' +
      (d.recette ? '<p class="chf-rec-bande">' + c.t('d.ms.bande') + '</p>' : '') +
      '<div class="chf-vehicule">' + ic('tricycle', 28) + '<div><b>' + c.t('d.cnx.tricycle', { n: d.tri || '02' }) + '</b><span>DEMO-ZG-' + (d.tri || '02') + ' · ' + c.t('d.cnx.tablette') + ' DEMO-TAB-' + (d.tri || '02') + '</span></div></div>' +
      '<div class="chf-rappels">' +
      (d.deconnecte ? '<p class="chf-ok" role="status">' + ic('valide', 22) + '<span>' + c.t('d.cnx.deconnecte') + '</span></p>' : '<p>' + ic('horloge', 22) + '<span>' + c.t('d.cnx.sous') + '</span></p>') +
      '<p>' + ic('info', 22) + '<span>' + c.t('d.cnx.horsService') + '</span></p></div></div>';

    var zone;
    if (!c.online) {
      /* Sans réseau : la page Keycloak n'est pas chargée, l'app affiche son propre message */
      zone = '<div class="chf-sans-reseau"><span class="icone-ronde jaune">' + ic('horsreseau', 34) + '</span>' +
        '<p class="chf-hl-txt" role="status">' + c.t('d.cnx.hl') + '</p>' +
        '<button type="button" class="btn btn-p tab-btn" data-toast="' + ui.esc(c.t('d.cnx.toujours')) + '">' + ic('actualiser', 26) + c.t('d.cnx.reessayer') + '</button></div>';
    } else {
      var trop = !!d.loginTrop, err = !trop && d.loginErreur;
      var msg = trop ? '<p class="msg msg-err grand" role="alert">' + ic('info', 24) + '<span>' + c.t('d.cnx.trop') + '</span></p>'
        : (err ? '<p class="msg msg-err grand" role="alert">' + ic('info', 24) + '<span>' + c.t('d.cnx.erreur') + '</span></p>' : '');
      var off = trop ? ' disabled' : '';
      zone = '<div class="chf-kc' + (d.zoneKc ? ' zone-kc' : '') + '">' +
        (d.zoneKc ? '<span class="chf-kc-tag" lang="fr">Page Keycloak intégrée</span>' : '') +
        '<h1>' + c.t('d.cnx.titre') + '</h1>' +
        '<label class="lbl" for="ident">' + c.t('d.cnx.ident') + '</label><label class="champ tab' + (err ? ' err' : '') + (trop ? ' off' : '') + '">' + ic('compte', 24) + '<input id="ident" type="text" value="DEMO-002" autocomplete="off"' + off + '></label>' +
        '<label class="lbl" for="mdp">' + c.t('d.cnx.mdp') + '</label><label class="champ tab' + (err ? ' err' : '') + (trop ? ' off' : '') + '">' + ic('cadenas', 24) + '<input id="mdp" type="password" value="exemple-fictif"' + off + '><button type="button" class="lien" data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '"' + off + '>' + c.t('d.cnx.afficher') + '</button></label>' +
        msg +
        '<button type="button" class="btn btn-p tab-btn" ' + (trop ? 'disabled' : 'data-act="connexion" data-go="planning"') + '>' + c.t('d.cnx.btn') + '</button>' +
        '<p class="aide">' + c.t('d.cnx.oubli') + '</p>' +
        '</div>';
    }
    /* Porte « Identifiant et clé » (recette seulement) : native, hors de la page Keycloak, visible quel que soit l'état de la page et du réseau */
    var porte = d.recette ? '<button type="button" class="ms-porte" data-go="ms-verrouille">' + ic('cadenas', 22) + c.t('d.ms.porte') + '</button>' : '';
    return ui.barreChf(c) + '<div class="chf-cnx">' + nat + '<div class="chf-bas">' + zone + porte + '</div></div>';
  };

  /* ------------------------------------------------------------------------------------------------
     Écrans de service en téléphone portrait, 360 × 800 dp (ADR 0056) : planning, contrôle avant
     service, kilométrage de début et de fin, prise de service hors planning, service fermé, et
     l'écran « Disponible ». Un geste principal par écran, actions principales visibles sans défiler.
     Français seul (ADR 0057), « téléphone » dans les textes du chauffeur (ADR 0058).
     Deux gabarits :
       - formulaire (planning, contrôle, kilométrage, hors planning, fermeture) : partie haute noire
         (logo, chauffeur, tricycle, bandeau hors réseau) puis feuille blanche, même gabarit que la connexion ;
       - course (Disponible) : carte en haut, panneau noir en bas avec l'état, les compteurs et les gestes.
     ------------------------------------------------------------------------------------------------ */
  var LOGO = '../logo/vectoriel/logo-fidju-sans-slogan.svg';

  /* Partie haute des écrans formulaire : logo, nom du chauffeur et tricycle, bandeau hors réseau */
  function enteteChf(c, d, sansNom) {
    var file = d.file || 0;
    /* Sans chauffeur connecté (session expirée, téléphone désactivé) : le tricycle, pas le nom */
    var qui = sansNom ? '<b>' + c.t('d.cnx.tricycle', { n: d.tri || '02' }) + '</b><span>DEMO-ZG-' + (d.tri || '02') + '</span>'
      : '<b>Modou DÉMO</b><span>' + c.t('d.cnx.tricycle', { n: '02' }) + '</span>';
    /* Service pas encore lu (démarrage sans réseau) : le véhicule est inconnu, le côté droit de l'en-tête reste vide (comme l'app) */
    if (d.vehiculeInconnu) qui = '';
    return '<div class="chf-nat">' +
      '<div class="chf-haut"><span class="chf-logo"><img src="' + LOGO + '" alt="FIDJU" height="32"></span>' +
      '<div class="chf-qui">' + qui + '</div></div>' +
      (c.online ? '' : '<p class="chf-hl" role="status">' + ic('horsreseau', 22) + '<span><b>' + c.t('d.hl.titre') + '</b>' +
        (d.hlCourt ? '' : file ? c.t('d.hl.file', { n: file }) : c.t('d.hl.rien')) + '</span></p>') + '</div>';
  }

  /* Écran formulaire : corps en haut de la feuille, actions collées en bas */
  function ecranChf(c, d, corps, actions, sansNom) {
    return ui.barreChf(c) + '<div class="chf-cnx chf-serv">' + enteteChf(c, d, sansNom) +
      '<div class="chf-bas"><div class="chf-corps">' + corps + '</div><div class="chf-actions">' + actions + '</div></div></div>';
  }

  /* Gabarit « formulaire » dont le corps défile avec l'indice de défilement, comme ServiceScaffold de l'app (texte agrandi : le corps
     défile, les actions restent visibles et prennent 55 % du panneau au plus). Même mécanique que l'écran de mise en service. */
  function ecranChfDefile(c, d, corps, actions, sansNom) {
    return ui.barreChf(c) + '<div class="chf-cnx chf-serv chf-def">' + enteteChf(c, d, sansNom) +
      '<div class="chf-bas"><div class="chf-corps"><div class="chf-defwrap"><div class="chf-defile" data-defile>' + corps + '</div>' +
      '<div class="indice-defile" aria-hidden="true" hidden>' + ic('bas', 24) + '</div></div></div><div class="chf-actions">' + actions + '</div></div></div>';
  }

  /* Liste du planning — L1-DRV-04, reprise sur l'accueil « Hors service » */
  function planning(c, d) {
    var lignes = [
      ['d.pl.auj', '07:00 – 15:00', 'd.pl.ceTricycle', true],
      ['d.pl.dem', '07:00 – 15:00', 'd.pl.ceTricycle', false],
      ['d.pl.sam', '', 'd.pl.repos', false]
    ];
    return '<h2 class="chf-h2 chf-pl-titre">' + c.t('d.pl.titre') + '</h2>' +
      (c.online ? '' : '<p class="chf-sous">' + c.t('d.pl.hl') + '</p>') +
      '<ul class="chf-pl">' + lignes.map(function (l) {
        return '<li class="' + (l[3] ? 'on' : '') + (l[1] ? '' : ' repos') + '"><div><small>' + c.t(l[0]) + '</small><b>' + (l[1] || c.t(l[2])) + '</b></div>' + (l[1] ? '<span>' + c.t(l[2], { n: '02' }) + '</span>' : '') + '</li>';
      }).join('') + '</ul>';
  }

  /* Chauffeur dont la session est ouverte (issue #837). Trois options à trancher : A prénom, B prénom et initiale du nom (recommandée),
     C matricule. d.idInconnu : le téléphone n'a encore rien lu, aucune ligne et aucun texte de remplacement. */
  function connecte(c, d) {
    if (d.idInconnu) return '';
    var aff = d.idAff || 'B';
    var prenom = d.idLong ? 'Mamadou Lamine' : 'Modou';
    var texte = aff === 'C' ? c.t('d.hs.connecteMatricule', { nom: '<b>DEMO-002</b>' })
      : c.t('d.hs.connecte', { nom: '<b>' + prenom + (aff === 'B' ? '\u00a0D.' : '') + '</b>' });
    return '<p class="chf-connecte">' + ic('compte', 24) + '<span>' + texte + '</span></p>';
  }

  /* Le « planning » du parcours 4 est l'accueil « Hors service » de l'app, qui porte le planning */
  E.c_planning = function (c, d) { return E.c_hors_service(c, d); };

  /* Contrôle rapide du véhicule avant service (parcours 4) */
  E.c_controle = function (c, d) {
    var items = ['d.ctl.pneus', 'd.ctl.feux', 'd.ctl.proprete', 'd.ctl.tablette'];
    d.checks = d.checks || {};
    var n = items.filter(function (k, i) { return d.checks[i]; }).length, tout = n === items.length;
    var corps = '<h1 class="chf-h1">' + c.t('d.ctl.titre') + '</h1><p class="chf-sous">' + c.t('d.ctl.sous') + '</p>' +
      '<ul class="controles">' + items.map(function (k, i) {
        var on = !!d.checks[i];
        return '<li><button type="button" class="ctl' + (on ? ' on' : '') + '" role="checkbox" aria-checked="' + on + '" data-act="check" data-v="' + i + '"><span class="ctl-case">' + (on ? ic('valide', 22) : '') + '</span>' + c.t(k) + '</button></li>';
      }).join('') + '</ul>';
    /* Le bouton reste inactif tant que les quatre points ne sont pas touchés ; la raison est écrite juste au-dessus */
    var actions = '<p class="chf-raison' + (tout ? ' ok' : '') + '" role="status">' + ic(tout ? 'valide' : 'info', 22) + '<span>' + c.t(tout ? 'd.ctl.complet' : 'd.ctl.raison', { n: n }) + '</span></p>' +
      '<button type="button" class="btn btn-p tab-btn" ' + (tout ? 'data-go="km-debut"' : 'disabled aria-disabled="true"') + '>' + c.t('d.ctl.ok') + '</button>' +
      '<button type="button" class="btn btn-s tab-btn2" data-toast="' + ui.esc(c.t('d.ctl.signalToast')) + '">' + c.t('d.ctl.signaler') + '</button>';
    return ecranChf(c, d, corps, actions);
  };

  /* Relevé du kilométrage (prise et fin de service) — L1-FLT-02. Pavé numérique à grosses touches (64 dp). */
  function clavier(c, act) {
    act = act || 'km';
    var t = ['1', '2', '3', '4', '5', '6', '7', '8', '9', '', '0', 'eff'];
    return '<div class="chf-clavier">' + t.map(function (k) {
      if (k === '') return '<span aria-hidden="true"></span>';
      if (k === 'eff') return '<button type="button" class="eff" data-act="' + act + '" data-v="eff">' + ic('retour', 24) + '<span>' + c.t('d.km.effacer') + '</span></button>';
      return '<button type="button" data-act="' + act + '" data-v="' + k + '">' + k + '</button>';
    }).join('') + '</div>';
  }
  function ecranKm(c, d, fin) {
    var val = fin ? (d.kmFin || '') : (d.km || '');
    var nb = function (n) { return Number(n).toLocaleString('fr-FR').replace(/[\s\u202f]/g, '\u00a0'); };
    var ref = fin ? 12486 : 12480, dernier = nb(ref);
    var actionKm = fin ? 'kmFinValider' : 'kmValider';
    /* Relevé élevé : avertissement avant d'enregistrer, sans refus. « Corriger » est l'action principale :
       une faute de frappe est le cas le plus probable, et un relevé enregistré à tort ne se corrige qu'au back-office. */
    if (d.kmAvert && val) {
      var corpsA = '<div class="chf-centre"><span class="icone-ronde jaune">' + ic('info', 36) + '</span>' +
        '<h1 class="chf-h1">' + c.t('d.km.avertTitre') + '</h1></div>' +
        '<dl class="chf-ecart"><div><dt>' + c.t('d.km.avertDernier') + '</dt><dd>' + dernier + '\u00a0km</dd></div>' +
        '<div><dt>' + c.t('d.km.avertSaisi') + '</dt><dd>' + nb(val) + '\u00a0km</dd></div>' +
        '<div class="ec"><dt>' + c.t('d.km.avertEcart') + '</dt><dd>+\u00a0' + nb(parseInt(val, 10) - ref) + '\u00a0km</dd></div></dl>' +
        '<p class="chf-texte">' + c.t('d.km.avertTexte') + '</p>';
      var actionsA = '<button type="button" class="btn btn-p tab-btn" data-act="kmCorriger">' + c.t('d.km.corriger') + '</button>' +
        '<button type="button" class="btn btn-s tab-btn2" data-act="kmConfirmer">' + c.t('d.km.confirmer') + '</button>';
      return ecranChf(c, d, corpsA, actionsA);
    }
    var err = d.kmErreur ? '<p class="msg msg-err" role="alert">' + ic('info', 22) + '<span>' + c.t(d.kmErreur === 'vide' ? 'd.km.vide' : 'd.km.erreur', { km: dernier }) + '</span></p>' : '';
    var aff = val ? nb(val) : '';
    var corps = '<h1 class="chf-h1">' + c.t(fin ? 'd.km.titreFin' : 'd.km.titre') + '</h1>' +
      '<p class="chf-sous">' + c.t('d.km.dernier', { km: dernier }) + '</p>' +
      (fin ? rappelEnc(c, d, true) : '') +
      '<div class="chf-km' + (d.kmErreur ? ' err' : '') + '" role="status" aria-label="' + c.t(fin ? 'd.km.titreFin' : 'd.km.titre') + '">' + (aff ? '<b>' + aff + '</b><span>km</span>' : '<span class="ph">' + c.t('d.km.ph') + '</span>') + '</div>' +
      err + clavier(c);
    var actions = '<button type="button" class="btn btn-p tab-btn" data-act="' + actionKm + '">' + c.t('d.km.valider') + '</button>';
    return ecranChf(c, d, corps, actions);
  }
  E.c_km_debut = function (c, d) { return ecranKm(c, d, false); };
  E.c_km_fin = function (c, d) { return ecranKm(c, d, true); };

  /* Prise de service hors planning — signalée au gestionnaire */
  E.c_hors_planning = function (c, d) {
    var corps = '<div class="chf-centre"><span class="icone-ronde jaune">' + ic('calendrier', 36) + '</span>' +
      '<h1 class="chf-h1">' + c.t('d.hp.titre') + '</h1><p class="chf-texte">' + c.t('d.hp.texte') + '</p></div>';
    var actions = '<button type="button" class="btn btn-p tab-btn" data-go="dispo">' + c.t('d.hp.ouvrir') + '</button>' +
      '<button type="button" class="btn btn-s tab-btn2" data-go="planning">' + c.t('commun.annuler') + '</button>';
    return ecranChf(c, d, corps, actions);
  };

  /* Service fermé. En ligne : le serveur a accepté la fermeture, créé la remise (ADR 0012) et déconnecte le
     chauffeur (ADR 0014, point 4). Sans réseau, le téléphone ne peut rien affirmer de cela : la fermeture est
     seulement enregistrée sur le téléphone, mise en file, et le service reste ouvert tant que l'envoi n'est pas fait. */
  E.c_ferme = function (c, d) {
    var t = ui.totaux(d), corps, actions;
    if (c.online) {
      corps = '<div class="chf-centre"><span class="icone-ronde vert">' + ic('valide', 36) + '</span>' +
        '<h1 class="chf-h1">' + c.t('d.ferme.titre', { h: '15:02' }) + '</h1>' +
        '<p class="chf-texte">' + c.t('d.ferme.remise', { id: 'REM-DEMO-0042' }) + '</p></div>' +
        '<div class="chf-remise"><small>' + c.t('d.cpt.especes') + '</small><b>' + ui.fcfa(t.attendu) + '</b>' +
        (t.declare !== t.attendu ? '<span>' + c.t('d.rec.declare', { m: ui.fcfa(t.declare) }) + '</span>' : '') +
        '<p>' + c.t('d.ferme.remettre') + '</p></div>' +
        '<div class="chf-deco">' + ui.spinner(28) + '<span>' + c.t('d.ferme.deconnexion') + '</span></div>';
      actions = '<button type="button" class="btn btn-p tab-btn" data-act="deconnecter" data-go="connexion">' + c.t('d.ferme.ok') + '</button>';
    } else {
      corps = '<div class="chf-centre"><span class="icone-ronde jaune">' + ic('attente', 36) + '</span>' +
        '<h1 class="chf-h1">' + c.t('d.ferme.hlTitre') + '</h1>' +
        '<p class="chf-texte">' + c.t('d.ferme.hlTexte') + '</p></div>' +
        '<div class="chf-remise indicatif"><small>' + c.t('d.ferme.hlMontant') + '</small><b>' + ui.fcfa(t.attendu) + '</b>' +
        '<p>' + c.t('d.ferme.hlConfirme') + '</p></div>' +
        '<p class="chf-consigne">' + ic('info', 22) + '<span>' + c.t('d.ferme.hlConsigne') + '</span></p>';
      actions = '<button type="button" class="btn btn-p tab-btn" data-toast="' + ui.esc(c.t('d.cnx.toujours')) + '">' + ic('actualiser', 26) + c.t('d.ferme.hlEnvoyer') + '</button>';
    }
    return ecranChf(c, d, corps, actions);
  };

  /* Rappel d'un encaissement en espèces resté en file ou refusé au renvoi (L1-PAY-01, issue #199, proposition 52).
     Affiché sur « Disponible » et à l'étape de fermeture du service (kilométrage de fin), tant que l'encaissement n'est pas
     reçu par FIDJU. Toute la carte est un bouton (au moins 64 dp) qui ouvre la course concernée (étape « enc-suivi »).
     Deux états, sans rouge (réservé à l'alerte) : « en file » = carte sombre à filet jaune, ton calme ; « refusé » = carte
     claire, plus visible, avec la consigne « Prévenez le gestionnaire de flotte. ». Aucun blocage : le rappel ne désactive
     aucun bouton, le cœur seul décide de la fermeture. d.rappelEnc : 'file' | 'refus' ; d.rappelCourse : référence de la course. */
  function rappelEnc(c, d, court) {
    var etat = d.rappelEnc;
    if (etat !== 'file' && etat !== 'refus') return '';
    var refus = etat === 'refus';
    var r = ui.course(d, d.rappelCourse) || { id: d.rappelCourse || 'C-DEMO-1018', du: 500 };
    var titre = c.t(refus ? 'd.rap.refusTitre' : 'd.rap.fileTitre');
    var texte = c.t(refus ? 'd.rap.refusTexte' : 'd.rap.fileTexte');
    var ligne = c.t('d.rap.ligne', { id: r.id, m: ui.fcfa(r.du) });
    return '<button type="button" class="chf-rappel ' + (refus ? 'refus' : 'file') + (court ? ' court' : '') + '" data-go="enc-suivi" aria-label="' + ui.esc(titre + '. ' + texte + ' ' + ligne + '. ' + c.t('d.rap.voir')) + '">' +
      '<span class="chf-rappel-ic">' + ic(refus ? 'info' : 'attente', 26) + '</span>' +
      '<span class="chf-rappel-t"><b>' + titre + '</b><span>' + texte + '</span><small>' + ligne + '</small></span>' +
      '<span class="chf-rappel-voir"><span>' + c.t('d.rap.voir') + '</span>' + ic('suivant', 22) + '</span></button>';
  }

  /* Signalement resté sans suite parce qu'une course est passée devant l'écran de saisie (issue #635, suite 1, proposition 66) :
     avis sur « Disponible » au retour, sans texte du signalement ni identité du passager, seulement la course (statut et prise en
     charge). d.sigPerdu.cas : 'non' (pas parti), 'doute' (réponse jamais reçue), 'refus' (refusé par le cœur) ;
     d.sigPerdu.sansReprise : option B (l'avis seul). Aucun délai : l'avis reste jusqu'à un des boutons (option A). Pas de rouge. */
  function avisPerdu(c, d) {
    var p = d.sigPerdu, k = p.cas === 'doute' ? 'Doute' : p.cas === 'refus' ? 'Refus' : '';
    var lieu = d.origine === 'operateur' ? c.t('d.lieu.gare') : c.t('p.departLieu');
    var reprise = p.cas !== 'refus' && !p.sansReprise;
    return '<div class="chf-retour" role="status"><div class="chf-retour-t">' + ic('info', 26) + '<div><b>' + c.t('d.sigp.titre' + k) + '</b>' +
      '<span>' + c.t('d.sigp.texte' + k) + '</span><small>' + c.t(p.depuis === 'paye' ? 'd.sigp.coursePayee' : 'd.sigp.courseAnnulee', { l: lieu }) + '</small></div></div>' +
      (reprise
        ? '<button type="button" class="btn btn-contour-noir tab-btn2" data-act="sigRefaire" data-go="sig-reprise">' + c.t('d.sigp.refaire') + '</button>' +
          '<button type="button" class="btn btn-contour-noir tab-btn2" data-act="sigAbandon" data-go="sig-abandon">' + c.t('d.sigp.non') + '</button>'
        : '<button type="button" class="btn btn-contour-noir tab-btn2" data-act="sigAbandon" data-go="sig-abandon">' + c.t('d.sigp.compris') + '</button>') +
      '</div>';
  }

  /* Écran 4 (repos) — Disponible, en attente d'une course. Écran le plus vu : carte en haut, état en gros,
     geste clé « Course hélée » en 96 dp, fermeture du service en action secondaire. */
  function dispo(c, d, msg) {
    var rap = rappelEnc(c, d, false);
    /* Un message à la fois : l'avis du signalement attend que le message passager (8 s) soit parti */
    var perdu = d.sigPerdu && !msg ? avisPerdu(c, d) : '';
    var h = perdu ? 150 : rap ? (msg ? 120 : 190) : msg ? 250 : 340;
    var vue = msg || rap || perdu ? window.carte.centre(580, 440, 1.0, 360, h, 180, h / 2) : window.carte.centre(560, 470, 1.15, 360, h, 180, 150);
    var etat = c.online
      ? '<div class="chf-etat" role="status"><span class="chf-etat-pt">' + '</span><div><b>' + c.t('d.st.dispo') + '</b><span>' + c.t('d.dispo.attente') + '</span><span>' + c.t('d.dispo.sous') + '</span></div></div>'
      : '<div class="chf-etat hl" role="status"><span class="chf-etat-ic">' + ic('horsreseau', 30) + '</span><div><b>' + c.t('d.st.dispo') + '</b><span>' + c.t('d.dispo.horsReseau') + '</span></div></div>';
    return ui.barreChf(c) + '<div class="chf-dispo' + (perdu ? ' avec-retour' : '') + '"><div class="chf-carte">' +
      carte({ w: 360, h: h, vue: vue, tricycles: [{ x: 560, y: 470, n: '02', grand: true }], reperes: ['marche<'] }) + hl(c, d, !!perdu) + '</div>' +
      '<div class="chf-pan">' +
      '<div class="chf-ident"><span class="avatar">MD</span><div><b>Modou DÉMO</b><span>' + c.t('d.tete.service', { n: '02', h: d.debut || '07:04' }) + '</span></div></div>' +
      (msg ? '<div class="msg-bloc"><p class="msg msg-info sombre" role="status">' + ic(msg.cle === 'd.sig.fait' ? 'valide' : 'info', 22) + '<span>' + c.t(msg.cle) + '</span></p>' +
        (msg.signaler ? '<button type="button" class="btn btn-contour-blanc chf-sig-lien" data-act="sigOuvrir" data-v="c-annulee">' + c.t('d.sig.entree') + '</button>' : '') + '</div>' : '') +
      perdu + rap + etat + compteurs(c, d) +
      '<button type="button" class="btn btn-p tres-grand" data-act="helee" data-go="helee">' + ic('tricycle', 36) + '<span class="chf-helee"><b>' + c.t('d.dispo.helee') + '</b><span>' + c.t('d.dispo.heleeSous') + '</span></span></button>' +
      '<button type="button" class="btn btn-contour-blanc tab-btn2" data-go="km-fin">' + ic('deconnexion', 24) + c.t('d.fermerService') + '</button>' +
      '</div></div>';
  }
  E.c_dispo = function (c, d) { return dispo(c, d, null); };

  /* ------------------------------------------------------------------------------------------------
     Écrans de la course en téléphone portrait, 360 × 800 dp (ADR 0056) : course proposée, course
     refusée, vers le passager, sur place, en course, course hélée et sa destination. Gabarit « course »
     de l'écran Disponible : carte en haut, panneau noir en bas. Un geste principal par écran, jaune,
     en tête des actions ; les autres actions sont des boutons à contour blanc de 64 dp. Français seul
     (ADR 0057), « téléphone » dans les textes du chauffeur (ADR 0058).
     ------------------------------------------------------------------------------------------------ */
  function carteChf(o, h) { o.w = 360; o.h = h; return carte(o); }
  /* Cadrage de la carte autour d'un point, zoom s, pour une carte de 360 dp de large et h dp de haut */
  function vueChf(x, y, s, h) { return window.carte.centre(x, y, s, 360, h, 180, h / 2); }

  /* Gabarit « course » : carte (bandeau hors réseau et repère de distance posés dessus), puis panneau noir */
  function ecranCourse(c, d, o) {
    return ui.barreChf(c) + '<div class="chf-dispo"><div class="chf-carte' + (o.clsCarte ? ' ' + o.clsCarte : '') + '">' + o.carte + (o.sansHl ? '' : hl(c, d, o.hlSansPromesse)) + '</div>' +
      '<div class="chf-pan chf-course' + (o.cls ? ' ' + o.cls : '') + '">' + o.corps + '</div></div>';
  }
  /* Distance et temps restants, en dernière ligne du bloc du lieu (valeurs d'exemple ; l'app les lit dans la course).
     Sans réseau, le temps d'arrivée (calculé par le serveur) n'est plus à jour : l'indication disparaît. */
  function resteChf(c, km, min) {
    if (!c.online) return '';
    return '<span class="chf-reste" aria-label="' + ui.esc(c.t('d.nav.reste', { km: km, min: min })) + '">' + ic('navigation', 22) + '<b>' + c.t('d.nav.reste', { km: km, min: min }) + '</b></span>';
  }
  function ligneStatut(c, cle, ton) { return '<div class="chf-st">' + statut(c, cle, ton) + '</div>'; }
  /* Lieu et libellé, sur une carte sombre du panneau */
  function lieuChf(libelle, nom, sous, reste) {
    return '<div class="bloc-course">' + (libelle ? '<small>' + libelle + '</small>' : '') + '<b class="gros">' + nom + '</b>' + (sous ? '<span>' + sous + '</span>' : '') + (reste || '') + '</div>';
  }
  /* Montant dû et mode de paiement (ADR 0009 : le paiement se fait après la course) */
  function prixChf(c, d, operateur) {
    var mode = operateur || d.paiement === 'especes' ? c.t('p.pay.especes') : 'Wave';
    var promo = d.promo && !operateur;
    return '<div class="chf-prix"><div><small>' + c.t('d.offre.prix') + '</small><b>' + ui.fcfa(operateur ? 500 : ui.du(d)) + '</b>' + (promo ? '<span>' + c.t('d.offre.promo') + '</span>' : '') + '</div>' +
      '<div><small>' + c.t('d.offre.paiement') + '</small><b>' + mode + '</b><span>' + c.t('d.offre.apres') + '</span></div></div>';
  }
  function arriveeChf(c, d, operateur) {
    return operateur ? c.t('p.rep.hopital') : (E.destNom ? E.destNom(c, d) : 'Marché Saint-Maur');
  }
  /* Vue de la carte pendant l'approche du chauffeur vers le point de prise en charge */
  function carteApproche(operateur, h, extra) {
    var o = { vue: operateur ? vueChf(745, 575, 0.8, h) : vueChf(585, 470, 1.1, h), trajets: [{ p: operateur ? 'approcheGare' : 'approche' }],
      depart: { p: operateur ? W.gare : W.moi }, tricycles: [{ x: 700, y: 455, n: '02', grand: true }] };
    for (var k in extra) o[k] = extra[k];
    return carteChf(o, h);
  }

  /* Course proposée (maquette « Course proposée » de docs/conception/maquettes.md), statut RECHERCHE.
     Le délai de réponse est un paramètre d'administration (L1-DSP-01) : l'écran montre la barre de temps
     restant, sans chiffre. Sans réseau, la réponse ne peut pas partir (acceptDispatchOffer, declineDispatchOffer) :
     les deux boutons sont inactifs et l'écran dit pourquoi, à la place du bandeau « actions envoyées au retour du réseau ». */
  E.c_offre = function (c, d) {
    var operateur = d.origine === 'operateur';
    var depart = operateur ? c.t('d.lieu.gare') : c.t('p.departLieu');
    var off = c.online ? '' : ' disabled aria-disabled="true"';
    var corps = '<div class="chf-offre-tete"><h1>' + c.t('d.offre.titre') + '</h1><span class="chf-origine">' + c.t(operateur ? 'd.origine.op' : 'd.origine.app') + '</span></div>' +
      '<div class="chf-minuteur" role="timer" aria-label="' + ui.esc(c.t('d.offre.temps')) + '"><div class="minuteur"><span class="minuteur-barre"></span></div>' +
      '<p class="minuteur-txt">' + ic('horloge', 18) + c.t('d.offre.temps') + '</p></div>' +
      '<div class="bloc-course chf-trj"><div class="chf-trj-l"><span class="chf-pt dep"></span><div><small>' + c.t('d.vers.prise') + '</small><b>' + depart + '</b>' +
      '<span>' + c.t('d.offre.dist', { km: operateur ? '1,9' : '1,2', min: operateur ? 6 : 4 }) + '</span></div></div>' +
      '<div class="chf-trj-l"><span class="chf-pt arr"></span><div><small>' + c.t('p.arrivee') + '</small><b>' + arriveeChf(c, d, operateur) + '</b></div></div></div>' +
      prixChf(c, d, operateur) +
      (c.online ? '' : '<p class="chf-raison" role="status">' + ic('horsreseau', 22) + '<span>' + c.t('d.offre.hl') + '</span></p>') +
      '<button type="button" class="btn btn-p tab-btn" data-go="' + (d.accepteVers || 'c-vers') + '"' + off + '>' + c.t('d.offre.accepter') + '</button>' +
      '<button type="button" class="btn btn-contour-blanc tab-btn2" data-act="' + (d.refusVers === 'gps' ? 'gpsRefus' : 'refuser') + '" data-go="' + (d.refusVers || 'offre-refusee') + '"' + off + '>' + c.t('d.offre.refuser') + '</button>';
    return ecranCourse(c, d, { carte: carteApproche(operateur, 236), corps: corps, sansHl: true });
  };

  /* Après un refus, ou quand le délai est écoulé : le chauffeur reste disponible. La course est proposée au
     candidat suivant, ou passe en DISPATCH_OPERATEUR (declineDispatchOffer) ; le chauffeur qui refuse n'est pas
     reproposé pour cette course : il n'y a donc pas de « revoir la proposition ». */
  E.c_offre_refusee = function (c, d) {
    return dispo(c, d, { cle: d.expiree ? 'd.offre.expiree' : 'd.offre.refusee' });
  };

  /* ACCEPTEE — vers le point de prise en charge */
  E.c_vers = function (c, d) {
    var operateur = d.origine === 'operateur';
    var corps = ligneStatut(c, 'd.st.vers', 'jaune') +
      lieuChf(c.t('d.vers.prise'), operateur ? c.t('d.lieu.gare') : c.t('p.departLieu'), c.t('d.vers.passager', { p: operateur ? 'Client démo' : 'Awa' }), resteChf(c, operateur ? '1,9' : '1,2', operateur ? 6 : 4)) +
      '<button type="button" class="btn btn-p tab-btn" ' + (d.accepteVers ? 'data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '"' : 'data-go="c-surplace"') + '>' + c.t('d.vers.arrive') + '</button>' +
      '<button type="button" class="btn btn-contour-blanc tab-btn2" data-toast="' + ui.esc(c.t('d.vers.appelToast')) + '">' + ic('telephone', 26) + c.t('d.vers.appeler') + '</button>' +
      '<button type="button" class="btn btn-contour-blanc tab-btn2" ' + (d.accepteVers ? 'data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '"' : 'data-go="c-annuler"') + '>' + c.t('d.vers.annuler') + '</button>';
    /* Carte réelle (charte, gabarit « course ») : indisponible, un message neutre ; course sans point, pas de carte
       du tout (la place reste noire, sans repère). Le bandeau « Hors réseau » reste au même endroit. */
    if (d.carteEtat === 'indisponible') {
      var indispo = '<div class="chf-indispo" role="status">' + ic('carte', 32) + '<span>' + c.t('d.carte.indisponible') + '</span></div>';
      return ecranCourse(c, d, { carte: indispo, corps: corps, clsCarte: 'indispo' });
    }
    if (d.carteEtat === 'sanspoint') return ecranCourse(c, d, { carte: '', corps: corps, clsCarte: 'sans-point' });
    return ecranCourse(c, d, { carte: carteApproche(operateur, 340), corps: corps });
  };

  /* SUR_PLACE */
  E.c_surplace = function (c, d) {
    var operateur = d.origine === 'operateur';
    var p = operateur ? W.gare : W.moi;
    var corps = ligneStatut(c, 'd.st.surplace', 'jaune') +
      lieuChf(null, c.t('d.sp.monte'), c.t('d.sp.sous')) +
      '<button type="button" class="btn btn-p tab-btn" data-go="c-encourse">' + ic('navigation', 26) + c.t('d.sp.demarrer') + '</button>' +
      '<button type="button" class="btn btn-contour-blanc tab-btn2" data-go="c-annuler-sp">' + c.t('d.sp.absent') + '</button>';
    return ecranCourse(c, d, { carte: carteChf({ vue: vueChf(p[0], p[1], 1.6, 340), depart: { p: p }, tricycles: [{ x: p[0] + 26, y: p[1] + 6, n: '02', grand: true }] }, 340), corps: corps });
  };

  /* EN_COURSE (course de l'app ou de l'opérateur) : geste clé « Terminer la course » en 96 dp */
  E.c_encourse = function (c, d) {
    var operateur = d.origine === 'operateur';
    var corps = ligneStatut(c, 'd.st.encourse', 'jaune') +
      lieuChf(c.t('p.arrivee'), arriveeChf(c, d, operateur), null, resteChf(c, operateur ? '2,6' : '0,9', operateur ? 8 : 3)) + prixChf(c, d, operateur) +
      '<button type="button" class="btn btn-p tab-btn tres-grand" data-act="terminer" data-go="paiement">' + ic('drapeau', 30) + c.t('d.ec.terminer') + '</button>' +
      '<button type="button" class="btn btn-d tab-btn2" data-go="c-alerte">' + ic('alerte', 26) + c.t('d.ec.alerte') + '</button>';
    var carteEc = operateur
      ? carteChf({ vue: vueChf(610, 455, 0.5, 335), trajets: [{ p: 'gareHopital' }], arrivee: { p: W.hopital }, tricycles: [{ x: 700, y: 660, n: '02', grand: true }] }, 335)
      : carteChf({ vue: vueChf(545, 400, 1.4, 335), trajets: [{ p: 'moiMarche' }], arrivee: { p: W.marche }, tricycles: [{ x: 545, y: 468, n: '02', grand: true }] }, 335);
    return ecranCourse(c, d, { carte: carteEc, corps: corps });
  };

  /* Course annulée par le passager ou par l'opérateur (L1-RID-04, issue #654, proposition 60). Gabarit « course » comme « Course payée » :
     carte centrée sur le tricycle (sans l'épingle de prise en charge), panneau noir, pastille « Annulée » (grise), carte blanche qui dit l'annulation en grand, puis le
     geste unique « Je suis disponible » (jaune, 72 dp). Le geste est local : il ne demande pas de réseau (l'app relit ensuite la
     proposition en cours). Aucun motif affiché (le contrat le sert, l'app ne le lit pas ; point non décidé), aucun frais, délai ni
     compteur, aucune porte « Signaler le passager » (suite possible, README 60). d.annAuteur : 'passager', 'operateur' ou autre (auteur
     inconnu de l'écran : texte de l'app, sans auteur). */
  E.c_annulee_autre = function (c, d) {
    var operateur = d.origine === 'operateur';
    var cle = { passager: 'd.annAutre.passager', operateur: 'd.annAutre.operateur' }[d.annAuteur] || 'd.annAutre.sans';
    var lieu = operateur ? c.t('d.lieu.gare') : c.t('p.departLieu');
    var corps = ligneStatut(c, 'd.st.annulee', 'gris') +
      '<div class="paie-carte annulee" role="status"><div class="paie-tete"><span class="icone-noire">' + ic('fermer', 28) + '</span><b>' + c.t('d.annAutre.titre') + '</b></div>' +
      '<p class="annulee-qui">' + c.t(cle) + '</p>' +
      '<p class="annulee-lieu">' + c.t('d.vers.prise') + '\u00a0: ' + lieu + '</p></div>' +
      '<button type="button" class="btn btn-p tab-btn" data-go="' + (d.annAutreSuite || 'c-dispo-apres') + '">' + c.t('d.paye.retour') + '</button>';
    var p = operateur ? W.gare : W.moi;
    /* Carte centrée sur le tricycle, sans l'épingle de prise en charge : la position du passager ne reste pas affichée après l'annulation */
    return ecranCourse(c, d, { carte: carteChf({ vue: vueChf(p[0] + 26, p[1] + 6, 1.6, 340), tricycles: [{ x: p[0] + 26, y: p[1] + 6, n: '02', grand: true }] }, 340), corps: corps, hlSansPromesse: true });
  };

  /* Course hélée : démarrée en un geste au statut EN_COURSE, départ à la position actuelle, prix du tarif unique
     (ADR 0007, L1-RID-03). La destination est requise avant « Terminer la course » (option A, décision du product owner
     titulaire du 6 décembre 2026, PR #541) : sans destination, le cœur refuse la fin (422 DROPOFF_REQUIRED), l'écran
     l'affiche et propose « Ajouter la destination ». La destination reste sans effet sur le prix. */
  function carteHelee() {
    return carteChf({ vue: vueChf(560, 688, 1.0, 307), trajets: [{ p: 'helee', ep: 6 }], depart: { p: [560, 640] }, tricycles: [{ x: 560, y: 760, n: '02', grand: true }] }, 307);
  }
  E.c_helee = function (c, d) {
    var destTxt = d.heleeDest ? c.t('p.rep.' + d.heleeDest) : null;
    var bloc = '<div class="bloc-course"><small>' + c.t('p.depart') + '</small><b>' + c.t('d.helee.depart') + '</b>' +
      (destTxt ? '<small class="esp">' + c.t('p.arrivee') + '</small><b>' + destTxt + '</b>' : '') +
      '<span>' + c.t('d.helee.prixFixe', { m: ui.fcfa(500) }) + '</span></div>';
    /* Refus du cœur : le message remplace la ligne « démarrée » pour que le geste reste visible sans défiler */
    var refus = d.heleeRequise && !destTxt;
    var msg = refus
      ? '<p class="msg msg-hl sombre">' + ic('info', 22) + '<span>' + c.t('d.helee.requise') + '</span></p>'
      : '<p class="msg msg-ok sombre">' + ic('valide', 22) + '<span>' + c.t(c.online ? 'd.helee.demarree' : 'd.helee.demarreeHl', { h: '10:12' }) + '</span></p>';
    var corps = ligneStatut(c, 'd.st.encourseHelee', 'jaune') + msg + bloc +
      '<button type="button" class="btn btn-p tab-btn tres-grand" data-act="terminerHelee" data-go="paiement">' + ic('drapeau', 30) + c.t('d.ec.terminer') + '</button>' +
      (destTxt ? '' : '<button type="button" class="btn btn-contour-blanc tab-btn2" data-go="helee-dest">' + ic('plus', 24) + c.t('d.helee.ajouterDest') + '</button>') +
      '<button type="button" class="btn btn-d tab-btn2" data-go="c-alerte">' + ic('alerte', 26) + c.t('d.ec.alerte') + '</button>';
    return ecranCourse(c, d, { carte: carteHelee(), corps: corps });
  };

  E.c_helee_dest = function (c, d) {
    var choix = ['marche', 'gare', 'hopital'].map(function (k) {
      return '<li><button type="button" class="ctl" data-act="heleeDest" data-v="' + k + '" data-go="helee-fin">' + ic(k, 24) + c.t('p.rep.' + k) + '</button></li>';
    }).join('');
    var corps = ligneStatut(c, 'd.st.encourseHelee', 'jaune') +
      '<div class="chf-dest-tete"><h1>' + c.t('d.helee.destTitre') + '</h1><p>' + c.t('d.helee.destSous') + '</p></div>' +
      '<ul class="controles">' + choix + '</ul>' +
      '<button type="button" class="btn btn-contour-blanc tab-btn2" data-go="helee">' + c.t('d.helee.plusTard') + '</button>';
    return ecranCourse(c, d, { carte: carteHelee(), corps: corps });
  };

  /* ------------------------------------------------------------------------------------------------
     Encaissement, course payée, récapitulatif de fin de service et fermetures refusées, en téléphone
     portrait 360 × 800 dp (ADR 0056), français seul (ADR 0057), « téléphone » (ADR 0058).
       - paiement, encaissement et course payée : gabarit « course » (carte en haut, panneau noir), « Encaisser » en 96 dp ;
       - saisie de l'écart, récapitulatif, fermetures refusées : gabarit « formulaire » (partie haute noire, feuille blanche).
     Paiement après la course (ADR 0009), tarif unique de 500 FCFA (ADR 0007), remise de caisse créée par le système
     à la fermeture (ADR 0012). Le délai d'attente du paiement Wave est un paramètre d'administration (L1-PAY-02) :
     l'écran le nomme sans le chiffrer.
     ------------------------------------------------------------------------------------------------ */
  function duChf(d) { return d.origine === 'app' ? ui.du(d) : 500; }

  /* Carte de l'arrivée de la course (point d'arrivée, tricycle à proximité) */
  function carteArrivee(d, h) {
    var p = d.origine === 'operateur' ? W.hopital : (d.origine === 'helee' ? [420, 745] : W.marche);
    return carteChf({ vue: vueChf(p[0], p[1], 1.3, h), arrivee: { p: p }, tricycles: [{ x: p[0] - 18, y: p[1] + 8, n: '02', grand: true }] }, h);
  }

  /* Montant dû, en grand sur le panneau noir, avec le rappel du code promotionnel (ADR 0013) */
  function duGrand(c, d, du, libelle, appoint) {
    var promo = d.promo && d.origine === 'app';
    return '<div class="chf-du"><small>' + libelle + '</small><b>' + ui.fcfa(du) + '</b>' + (appoint ? '<span>' + appoint + '</span>' : (promo ? '<span>' + c.t('d.offre.promo') + '</span>' : '')) + '</div>';
  }

  /* TERMINEE — paiement après la course (ADR 0009). Trois états : paiement Wave en attente (« Encaisser en espèces »
     reste possible à tout moment, ADR 0061 point 6), paiement Wave refusé, abandonné ou délai écoulé (repli en espèces),
     et paiement en espèces choisi (ou course hélée). Sans réseau, l'écran garde son état et l'encaissement est mis en file. */
  E.c_paiement = function (c, d) {
    var du = duChf(d), corps, h;
    var st = ligneStatut(c, 'd.st.terminee', 'blanc');
    if (d.origine === 'app' && d.paiement !== 'especes' && !d.waveRefuse) {
      corps = st + '<div class="paie-carte attente"><div class="paie-tete">' + ui.spinner(34, true) + '<b>' + c.t('d.pay.waveAttente') + '</b></div>' +
        '<div class="paie-montant"><small>' + c.t('d.pay.du') + '</small><b>' + ui.fcfa(du) + '</b></div>' +
        '<p>' + c.t('d.pay.waveTexte') + '</p>' +
        (c.online ? '' : '<p class="chf-hlcarte">' + ic('horsreseau', 20) + '<span>' + c.t('d.pay.waveHl') + '</span></p>') +
        '<p class="petit">' + ic('horloge', 18) + c.t('d.pay.delai') + '</p></div>' +
        '<button type="button" class="btn btn-blanc tab-btn tres-grand" data-go="encaisser">' + ic('especes', 28) + c.t('d.pay.encaisserEsp') + '</button>';
      h = 330;
    } else if (d.waveRefuse) {
      corps = st + '<div class="paie-carte refus"><div class="paie-tete">' + ic('fermer', 30) + '<b>' + c.t('d.pay.waveRefuse') + '</b></div>' +
        '<div class="paie-montant"><small>' + c.t('d.pay.du') + '</small><b>' + ui.fcfa(du) + '</b></div><p>' + c.t('d.pay.refusTexte') + '</p></div>' +
        '<button type="button" class="btn btn-p tab-btn tres-grand" data-go="encaisser">' + ic('especes', 30) + c.t('d.pay.encaisserMontant', { m: ui.fcfa(du) }) + '</button>';
      h = 360;
    } else if (d.origine === 'helee') {
      /* Course hélée terminée : choix du mode (ADR 0081, décisions 1 et 2). Espèces en jaune (cas courant, marche sans
         réseau), Wave par le QR fixe du marchand, puis la part Wave. Proposition 39 du README. */
      corps = st + '<h1 class="chf-h2">' + c.t('d.mode.titre') + '</h1>' + duGrand(c, d, du, c.t('d.pay.du')) +
        '<button type="button" class="btn btn-p tab-btn tres-grand" data-act="modeEsp" data-go="encaisser">' + ic('especes', 30) + c.t('d.pay.encaisserMontant', { m: ui.fcfa(du) }) + '</button>' +
        '<button type="button" class="btn btn-blanc tab-btn" data-act="modeEsp" data-go="wave-qr">' + ic('qr', 28) + c.t('d.mode.wave') + '</button>' +
        '<button type="button" class="btn btn-contour-blanc tab-btn2" data-act="partInit" data-go="part-wave">' + c.t('d.mode.mixte') + '</button>';
      h = 250;
    } else {
      corps = st + '<div class="paie-carte"><div class="paie-tete">' + ic('especes', 30) + '<b>' + c.t('d.pay.especesTitre') + '</b></div>' +
        '<div class="paie-montant"><small>' + c.t('d.pay.du') + '</small><b>' + ui.fcfa(du) + '</b></div></div>' +
        '<button type="button" class="btn btn-p tab-btn tres-grand" data-act="modeEsp" data-go="encaisser">' + ic('especes', 30) + c.t('d.pay.encaisserMontant', { m: ui.fcfa(du) }) + '</button>' +
        (d.origine === 'operateur' ? '<button type="button" class="btn btn-contour-blanc tab-btn2" data-act="partInit" data-go="part-wave">' + c.t('d.mode.mixte') + '</button>' : '');
      h = 400;
    }
    return ecranCourse(c, d, { carte: carteArrivee(d, h), corps: corps });
  };

  /* Encaissement en espèces (L1-PAY-01) : le montant dû est proposé ; confirmer l'encaisse au montant dû ; un montant
     reçu différent ouvre la saisie de l'écart, avec un motif obligatoire. L'écart de l'exemple (−100 FCFA, jamais au-delà du montant à encaisser) est fixe :
     la saisie du montant reçu et le trop-perçu restent à trancher (question ouverte de L1-PAY-01). */
  E.c_encaisser = function (c, d) {
    var duTotal = duChf(d), pw = d.partWave || 0, du = duTotal - pw;
    var libDu = pw ? c.t('d.enc.solde') : c.t('d.pay.du');
    if (!d.ecart) {
      var corps = ligneStatut(c, 'd.st.terminee', 'blanc') + '<h1 class="chf-h2">' + c.t('d.enc.titre') + '</h1>' +
        duGrand(c, d, du, pw ? c.t('d.enc.solde') : c.t('d.enc.propose'), pw ? c.t('d.enc.dejaWave', { m: ui.fcfa(pw) }) : null) +
        '<button type="button" class="btn btn-p tab-btn tres-grand" data-act="encaisser" data-go="paye">' + ic('valide', 30) + c.t('d.enc.confirmer', { m: ui.fcfa(du) }) + '</button>' +
        '<button type="button" class="btn btn-contour-blanc tab-btn2" data-act="ecart">' + c.t('d.enc.different') + '</button>';
      return ecranCourse(c, d, { carte: carteArrivee(d, 330), corps: corps });
    }
    var ec = ui.ecartExemple(du), recu = du - ec;
    var motifs = ['d.enc.m1', 'd.enc.m2', 'd.enc.m3'];
    var corpsE = '<h1 class="chf-h1">' + c.t('d.enc.titre') + '</h1>' +
      '<dl class="chf-ecart"><div><dt>' + libDu + '</dt><dd>' + ui.fcfa(du) + '</dd></div>' +
      '<div><dt>' + c.t('d.enc.recu') + '</dt><dd>' + ui.fcfa(recu) + '</dd></div>' +
      '<div class="neg"><dt>' + c.t('d.enc.ecart') + '</dt><dd>−' + ui.fcfa(ec) + '</dd></div></dl>' +
      '<p class="chf-texte petit-t" id="motif-lbl">' + c.t('d.enc.motifObl') + '</p>' +
      '<div class="motifs" role="radiogroup" aria-labelledby="motif-lbl">' + motifs.map(function (m, i) {
        return '<button type="button" class="ctl' + (d.motif === i ? ' on' : '') + '" role="radio" aria-checked="' + (d.motif === i) + '" data-act="motif" data-v="' + i + '"><span class="ctl-case rond">' + (d.motif === i ? ic('valide', 20) : '') + '</span>' + c.t(m) + '</button>';
      }).join('') + '</div>';
    var actionsE = '<button type="button" class="btn btn-p tab-btn" ' + (d.motif != null ? 'data-act="encaisser" data-go="paye"' : 'disabled') + '>' + c.t('d.enc.confirmer', { m: ui.fcfa(recu) }) + '</button>';
    return ecranChf(c, d, corpsE, actionsE);
  };

  /* Paiement par Wave avec le QR fixe du marchand (ADR 0081, décision 1), pour une course hélée ou pour la part Wave d'un
     paiement en deux parts (décision 2). Le chauffeur montre l'autocollant du tricycle, le passager scanne et saisit le
     montant, le chauffeur regarde l'écran du passager puis déclare « Le passager a payé par Wave » : un seul geste
     principal, en 96 dp (geste clé d'encaissement). Wave ne confirme rien au cœur : l'écran ne dit jamais « confirmé ».
     Ce que le chauffeur vérifie (montant, nom du marchand, paiement réussi à l'instant) est une proposition (README 40,
     question 2) ; le nom du marchand et le QR sont à fournir à l'ouverture du compte (question 12) : pictogramme neutre,
     nom entre crochets. Sans réseau, la déclaration est gardée sur le téléphone (proposition 46). */
  E.c_wave_qr = function (c, d) {
    var du = duChf(d), part = d.partWave != null && d.partWave !== false;
    var m = part ? d.partWave : du;
    var v = ['d.wqr.v1', 'd.wqr.v2', 'd.wqr.v3'];
    var corps = ligneStatut(c, 'd.st.terminee', 'blanc') +
      '<div class="paie-carte wqr"><div class="paie-tete">' + ic('qr', 30) + '<b>' + c.t('d.wqr.titre') + '</b></div>' +
      '<div class="paie-montant"><small>' + c.t(part ? 'd.wqr.apayerPart' : 'd.wqr.apayer') + '</small><b>' + ui.fcfa(m) + '</b></div>' +
      '<div class="wqr-montre"><span class="wqr-qr" role="img" aria-label="' + ui.esc(c.t('d.wqr.qr')) + '">' + ic('qr', 48) + '</span><p>' + c.t('d.wqr.montrez') + '</p></div>' +
      '<div class="wqr-verif"><b>' + c.t('d.wqr.verif') + '</b><ul>' + v.map(function (k) {
        return '<li>' + ic('valide', 18) + '<span>' + c.t(k, { m: ui.fcfa(m) }) + '</span></li>';
      }).join('') + '</ul></div>' +
      (c.online ? '' : '<p class="chf-hlcarte">' + ic('horsreseau', 20) + '<span>' + c.t('d.wqr.hl') + '</span></p>') + '</div>' +
      '<button type="button" class="btn btn-p tab-btn tres-grand" data-act="' + (part ? 'declarerPart' : 'declarerWave') + '" data-go="' + (part ? 'encaisser' : 'paye') + '">' + ic('valide', 30) +
      c.t(part ? 'd.wqr.payePart' : 'd.wqr.paye', { m: ui.fcfa(m) }) + '</button>' +
      (part ? '<button type="button" class="btn btn-contour-blanc tab-btn2" data-go="part-wave">' + c.t('d.wqr.modifier') + '</button>' +
        '<button type="button" class="btn btn-contour-blanc tab-btn2" data-act="modeEsp" data-go="encaisser">' + c.t('d.wqr.toutEsp') + '</button>'
        : '<button type="button" class="btn btn-contour-blanc tab-btn2" data-act="modeEsp" data-go="encaisser">' + c.t('d.wqr.especes') + '</button>');
    return ecranCourse(c, d, { carte: carteArrivee(d, 200), corps: corps });
  };

  /* Course concernée par le rappel (L1-PAY-01, issue #199, proposition 52) : reprend les deux écrans de l'app livrée pour un
     encaissement en espèces en file (pastille « Payée · en file », carte « Encaissement en file, pas encore reçu par FIDJU »)
     ou refusé (« Encaissement refusé » et sa cause), avec « Je suis disponible » en geste principal et « Actualiser » en
     secondaire, inactif sans réseau. « Je suis disponible » ramène à l'étape d'origine (d.rappelRetour). */
  E.c_enc_suivi = function (c, d) {
    var refus = d.rappelEnc === 'refus';
    var r = ui.course(d, d.rappelCourse) || { id: d.rappelCourse || 'C-DEMO-1018', du: 500 };
    var corps;
    if (refus) {
      corps = ligneStatut(c, 'd.st.terminee', 'blanc') +
        '<div class="suivi-refus"><span class="icone-ronde jaune">' + ic('info', 32) + '</span>' +
        '<h1 class="chf-h2">' + c.t('d.rap.refusTitre') + '</h1><p>' + c.t('d.rap.refusCause') + '</p>' +
        '<small>' + c.t('d.rap.ligne', { id: r.id, m: ui.fcfa(r.du) }) + '</small></div>';
    } else {
      corps = ligneStatut(c, 'd.st.payeeFile', 'vert') +
        '<div class="paie-carte ok"><div class="paie-tete">' + ic('valide', 32) + '<b>' + c.t('d.rap.fileTitre') + '</b></div>' +
        '<div class="paie-montant"><small>' + c.t('p.pay.especes') + ' · ' + r.id + '</small><b>' + ui.fcfa(r.du) + '</b></div>' +
        '<p>' + c.t('d.paye.fileTexteEsp') + '</p></div>';
    }
    corps += '<button type="button" class="btn btn-p tab-btn" data-go="' + (d.rappelRetour || 'dispo') + '">' + c.t('d.paye.retour') + '</button>' +
      '<button type="button" class="btn btn-contour-blanc tab-btn2"' + (c.online ? ' data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '"' : ' disabled aria-disabled="true"') + '>' + ic('actualiser', 24) + c.t('d.offre.actualiser') + '</button>';
    return ecranCourse(c, d, { carte: carteArrivee(d, refus ? 160 : 190), corps: corps, cls: 'chf-suivi' });
  };

  /* Saisie de la part payée par Wave (ADR 0081, décision 2), pour toute course : pavé numérique du relevé du kilométrage,
     montant en FCFA entiers, solde en espèces calculé et affiché pendant la saisie. Bornes proposées (README 42, question
     15) : strictement positive et strictement inférieure au montant dû ; sinon message sous la saisie. Moment de la
     saisie : après la fin de la course, au choix du mode (README 41, question 1). */
  E.c_part_wave = function (c, d) {
    var du = duChf(d), val = d.partSaisie || '', n = val ? parseInt(val, 10) : 0;
    var nb = function (x) { return Number(x).toLocaleString('fr-FR').replace(/[\s\u202f]/g, '\u00a0'); };
    var err = d.partErreur ? '<p class="msg msg-err" role="alert">' + ic('info', 22) + '<span>' + c.t(d.partErreur === 'vide' ? 'd.part.vide' : 'd.part.haut', { m: ui.fcfa(du) }) + '</span></p>' : '';
    var solde = n > 0 && n < du;
    var corps = '<h1 class="chf-h1">' + c.t('d.part.titre') + '</h1>' +
      '<p class="chf-sous">' + c.t('d.part.sous', { m: ui.fcfa(du) }) + '</p>' +
      '<div class="chf-km' + (d.partErreur ? ' err' : '') + '" role="status" aria-label="' + c.t('d.part.titre') + '">' +
        (val ? '<b>' + nb(n) + '</b><span>' + c.t('d.part.unite') + '</span>' : '<span class="ph">' + c.t('d.part.ph') + '</span>') + '</div>' +
      err +
      '<div class="chf-solde' + (solde ? ' ok' : '') + '"><span>' + c.t('d.part.solde') + '</span><b>' + (solde ? ui.fcfa(du - n) : '—') + '</b></div>' +
      clavier(c, 'part');
    var actions = '<button type="button" class="btn btn-p tab-btn" data-act="partValider">' + c.t('d.part.valider') + '</button>';
    return ecranChf(c, d, corps, actions);
  };

  /* PAYEE — le montant affiché est celui que le chauffeur a confirmé ; l'écart avec le montant dû est rappelé.
     Sans réseau, l'encaissement est mis en file (statut « Payée · en file »). Les compteurs du jour sont à jour. */
  E.c_paye = function (c, d) {
    var r = ui.course(d, d.courseId);
    var du = r ? r.du : duChf(d);
    var corps;
    /* En file : sans réseau, ou service de connexion en panne alors que le réseau marche (README 63) : même carte, même texte */
    var file = !c.online || !!d.panneCnx;
    var tete = ligneStatut(c, file ? 'd.st.payeeFile' : 'd.st.payee', 'vert');
    /* En file (sans réseau), choix C du 9 décembre 2026 (issue #562) : la pastille garde « Payée · en file », mais l'écran
       ne dit pas « Course payée » : il dit que l'encaissement ou la déclaration est en file, pas encore reçu par FIDJU.
       Textes de l'app livrée (cashQueuedTitle, waveQrQueuedTitle). Carte verte et coche inchangées, comme dans l'app ;
       une icône d'attente ou une carte neutre attend l'arbitrage du product owner (point 2 de #562). */
    var wave = d.modeFinal === 'waveqr';
    var tit = function () {
      if (!file) return ic('valide', 32) + '<b>' + c.t('d.paye.titre') + '</b>';
      return ic('valide', 32) + '<b>' + c.t(wave ? 'd.paye.fileTitreWave' : 'd.paye.fileTitreEsp') + '</b>';
    };
    var consigne = file ? '<p>' + c.t(wave ? 'd.paye.fileTexteWave' : 'd.paye.fileTexteEsp') + '</p>' : '';
    var classe = 'paie-carte ok';
    if (d.modeFinal === 'mixte' && r && r.partWave) {
      /* Course payée en deux parts : une ligne par part et son mode, puis le total (ADR 0081, décision 5 ; README 49).
         Aucune phrase ne suggère un solde à payer (ADR 0023). En file : texte de l'encaissement (cas non tranché, README 46). */
      var total = r.partWave + r.recu;
      corps = tete + '<div class="' + classe + '"><div class="paie-tete">' + tit() + '</div>' +
        '<dl class="paie-parts"><div><dt>' + c.t('d.paye.wave') + '</dt><dd>' + ui.fcfa(r.partWave) + '</dd></div>' +
        '<div><dt>' + c.t('d.paye.especes') + '</dt><dd>' + ui.fcfa(r.recu) + '</dd></div>' +
        '<div class="tot"><dt>' + c.t('d.paye.total') + '</dt><dd>' + ui.fcfa(total) + '</dd></div></dl>' +
        (total !== du ? '<p class="paie-ecart">' + c.t('d.paye.ecart', { du: ui.fcfa(du), e: ui.fcfa(du - total) }) + '</p>' : '') +
        consigne + '</div>';
    } else if (wave) {
      corps = tete + '<div class="' + classe + '"><div class="paie-tete">' + tit() + '</div>' +
        '<div class="paie-montant"><small>' + c.t('d.paye.waveQr') + '</small><b>' + ui.fcfa(du) + '</b></div>' +
        (file ? consigne : '<p>' + c.t('d.paye.declare') + '</p>') + '</div>';
    } else {
      var mode = d.modeFinal === 'wave' ? 'Wave' : c.t('p.pay.especes');
      var paye = r && r.recu != null ? r.recu : (d.montantPaye != null ? d.montantPaye : du);
      corps = tete +
        '<div class="' + classe + '"><div class="paie-tete">' + tit() + '</div>' +
        '<div class="paie-montant"><small>' + mode + '</small><b>' + ui.fcfa(paye) + '</b>' +
        (paye !== du ? '<span>' + c.t('d.paye.ecart', { du: ui.fcfa(du), e: ui.fcfa(du - paye) }) + '</span>' : '') + '</div>' +
        consigne + '</div>';
    }
    /* Signalement du passager (L1-SAF-02, proposition 58) : porte d'entrée secondaire sous « Je suis disponible », qui reste le geste principal.
       Une fois le signalement enregistré, la porte se change en message. */
    /* Option B de la proposition 66 (d.sigPerduPaye) : avis sur « Course payée » ; il prend la place des compteurs et de la porte
       « Signaler le passager » de la course affichée, pour ne jamais montrer deux boutons de signalement. */
    var perduP = d.sigPerduPaye && d.sigPerdu;
    corps += (perduP ? '' : compteurs(c, d)) +
      '<button type="button" class="btn btn-p tab-btn" data-go="' + (d.apresPaye || 'fin') + '">' + c.t(d.apresPaye === 'recap' ? 'd.paye.retourFin' : 'd.paye.retour') + '</button>' +
      (perduP ? avisPerdu(c, d) : d.sigOffert ? (d.sigFait
        ? '<p class="msg msg-info sombre" role="status">' + ic('valide', 22) + '<span>' + c.t('d.sig.fait') + '</span></p>'
        : '<button type="button" class="btn btn-contour-blanc tab-btn2" data-act="sigOuvrir" data-v="paye">' + c.t('d.sig.entree') + '</button>') : '');
    return ecranCourse(c, d, { carte: carteArrivee(d, 250), corps: corps });
  };

  /* Fin de service — récapitulatif (L1-DRV-01). Affiché une fois la fermeture acceptée par le cœur : le chauffeur est
     déjà déconnecté (décision du product owner du 6 décembre 2026, ADR 0010) et le récapitulatif reste affiché jusqu'à
     « Terminer », qui ramène à l'écran de connexion ; il n'y a plus de « Revenir au service ». La remise de caisse est créée par le système à la fermeture
     (ADR 0012) : le chauffeur ne saisit aucun montant. Le montant attendu ne compte que les espèces réellement
     encaissées ; une course restée non payée (paiement Wave refusé, abandonné ou délai écoulé) n'y entre pas. */
  E.c_recap = function (c, d) {
    var t = ui.totaux(d);
    var nb = function (n) { return Number(n).toLocaleString('fr-FR').replace(/[\s ]/g, ' '); };
    var km = d.kmFin ? nb(d.kmFin) : '12 538';
    var ligne = function (dt, dd, cls) { return '<div' + (cls ? ' class="' + cls + '"' : '') + '><dt>' + dt + '</dt><dd>' + dd + '</dd></div>'; };
    var corps = '<h1 class="chf-h1">' + c.t('d.rec.titre') + '</h1>' +
      '<dl class="chf-recap">' + ligne(c.t('d.rec.horaire'), '07:04 – 15:02') + ligne(c.t('d.rec.km'), '12 480 → ' + km) +
      ligne(c.t('d.rec.courses'), c.t('d.rec.coursesVal', { n: t.courses, h: t.helees })) +
      ligne(c.t('d.rec.especes'), c.t('d.rec.especesVal', { n: t.nbEspeces })) + ligne('Wave', t.wave) +
      ligne(c.t('d.rec.nonPayees'), t.nonPayees, t.nonPayees ? 'att' : '') + '</dl>' +
      '<div class="chf-remise plein"><small>' + c.t('d.rec.attendu') + '</small><b>' + ui.fcfa(t.attendu) + '</b>' +
      (t.declare !== t.attendu ? '<span>' + c.t('d.rec.declare', { m: ui.fcfa(t.declare) }) + '</span>' : '') + '</div>' +
      /* Parts Wave déclarées par le chauffeur (QR fixe du marchand, parts d'un paiement en deux parts) : comptées à part,
         hors de la remise (ADR 0081, décision 4 ; README 47) */
      (t.nbWaveDecl ? '<div class="chf-wd"><div class="chf-wd-l"><span>' + c.t('d.rec.waveDecl') + '</span><b>' + ui.fcfa(t.waveDecl) + '</b></div>' +
        '<small>' + c.t('d.rec.horsRemise') + ' · ' +(t.nbWaveDecl === 1 ? c.t(t.nbMixte ? 'd.rec.waveDeclVal2' : 'd.rec.waveDeclVal1') : c.t(t.nbMixte ? 'd.rec.waveDeclVal' : 'd.rec.waveDeclVal0', { n: t.nbWaveDecl, m: t.nbMixte })) + '</small></div>' : '') +
      '<p class="chf-consigne petit-t">' + ic('info', 20) + '<span>' + c.t(t.nonPayees ? 'd.rec.nonPayeesNote' : 'd.rec.remiseAuto', { n: t.nonPayees }) + '</span></p>' +
      '<p class="chf-consigne">' + ic('valide', 22) + '<span>' + c.t('d.rec.deconnecte') + '</span></p>';
    var actions = '<button type="button" class="btn btn-p tab-btn" data-go="connexion">' + c.t('d.ferme.ok') + '</button>';
    return ecranChf(c, d, corps, actions);
  };

  /* Fermeture refusée : une course est en cours. Le service reste ouvert, le chauffeur reste connecté. */
  E.c_fin_refusee = function (c, d) {
    var corps = '<div class="chf-centre"><span class="icone-ronde jaune">' + ic('info', 36) + '</span>' +
      '<h1 class="chf-h1">' + c.t('d.finr.titre') + '</h1><p class="chf-texte">' + c.t('d.finr.texte') + '</p></div>' +
      '<p class="chf-consigne">' + ic('valide', 22) + '<span>' + c.t('d.fin.ouvert') + '</span></p>';
    var actions = '<button type="button" class="btn btn-p tab-btn" data-go="dispo">' + c.t('d.finr.retour') + '</button>';
    return ecranChf(c, d, corps, actions);
  };

  /* Fermeture refusée : un paiement Wave est en attente (ADR 0061, point 6). Une seule issue pour fermer : encaisser en
     espèces, sans attendre la fin du délai. Il n'y a pas de « Fermer quand même » : le paiement refusé, abandonné ou le
     délai écoulé lèvent le refus d'eux-mêmes. Variante « au renvoi » : la fermeture, enregistrée sans réseau (L1-DRV-01),
     est rejouée au retour du réseau et le serveur la refuse ; le service est resté ouvert, rien n'est simulé. */
  E.c_fin_wave = function (c, d) {
    var r = ui.course(d, d.courseId) || { id: d.courseId, du: ui.du(d) };
    var corps = '<div class="chf-centre"><span class="icone-ronde jaune">' + ic('attente', 36) + '</span>' +
      '<h1 class="chf-h1">' + c.t(d.rejeu ? 'd.finw.titreRejeu' : 'd.finw.titre') + '</h1>' +
      '<p class="chf-texte">' + c.t(d.rejeu ? 'd.finw.texteRejeu' : 'd.finw.texte', { id: '<span class="nb">' + r.id + '</span>', m: ui.fcfa(r.du) }) + '</p></div>' +
      '<p class="chf-consigne">' + ic('horloge', 22) + '<span>' + c.t('d.finw.delai') + '</span></p>' +
      '<p class="chf-consigne">' + ic('valide', 22) + '<span>' + c.t('d.fin.ouvert') + '</span></p>';
    var actions = '<button type="button" class="btn btn-p tab-btn tres-grand" data-go="encaisser-fin">' + ic('especes', 30) + c.t('d.pay.encaisserEsp') + '</button>' +
      '<button type="button" class="btn btn-s tab-btn2" data-go="dispo">' + c.t('d.rec.continuer') + '</button>';
    return ecranChf(c, d, corps, actions);
  };

  /* ------------------------------------------------------------------------------------------------
     Alerte du chauffeur (L1-SAF-01) et états d'exception, en téléphone portrait 360 × 800 dp (ADR 0056),
     français seul (ADR 0057), « téléphone » (ADR 0058). Le chauffeur peut déclencher l'alerte pendant la
     course ; elle demande une confirmation, puis part avec la position et la course.
       - alerte : confirmation en gabarit « formulaire » (un seul geste, rouge, 96 dp), puis « alerte envoyée »
         en gabarit « course » (carte, panneau noir, pastille rouge) ;
       - états d'exception en gabarit « formulaire » : position indisponible, session expirée, téléphone
         désactivé, actions en attente d'envoi (la file locale de l'ADR 0014, point 4).
     La page de changement du mot de passe initial n'est pas dessinée ici : elle est servie par Keycloak, thème
     FIDJU de l'issue #294 (pull request #484).
     ------------------------------------------------------------------------------------------------ */
  /* Étape où ramènent « Annuler » et « Revenir à la course » : fixée par le parcours (alerteRetour), à défaut la course hélée ou en cours */
  function retourAlerte(d) { return d.alerteRetour || (d.origine === 'helee' ? 'helee' : 'c-encourse'); }

  /* Confirmation : obligatoire avant toute alerte (charte, dialogue de confirmation). « Envoyer l'alerte » est un geste de
     sécurité : 96 dp, rouge (bouton Danger, réservé à l'alerte) ; « Annuler » en secondaire, 64 dp. Offert en EN_COURSE seulement
     (décision du product owner titulaire du 6 décembre 2026, PR #545).
     Sans réseau, deux états : la partie livrée de l'app (bouton inactif, raison écrite au-dessus, rien n'est gardé sur le
     téléphone) et la cible de la partie 2 (d.alerteFile : l'alerte est mise en file, le bouton reste actif). */
  E.c_alerte = function (c, d) {
    var lignes = [['position', 'd.al.recoit1'], ['courses', 'd.al.recoit2'], ['personnes', 'd.al.recoit3']];
    var inactif = !c.online && !d.alerteFile;
    var corps = '<div class="chf-centre"><span class="icone-ronde rouge">' + ic('alerte', 36) + '</span>' +
      '<h1 class="chf-h1">' + c.t('d.al.titre') + '</h1><p class="chf-texte">' + c.t('d.al.texte') + '</p></div>' +
      '<ul class="chf-recoit">' + lignes.map(function (l) { return '<li>' + ic(l[0], 24) + '<span>' + c.t(l[1]) + '</span></li>'; }).join('') + '</ul>' +
      (c.online ? '' : '<p class="chf-raison" role="status">' + ic('horsreseau', 22) + '<span>' + c.t(d.alerteFile ? 'd.al.cfHl' : 'd.al.offLivre') + '</span></p>');
    var actions = '<button type="button" class="btn btn-d tab-btn tres-grand"' + (inactif ? ' disabled aria-disabled="true"' : ' data-go="c-alerte-envoyee"') + '>' + ic('alerte', 30) + c.t('d.al.oui') + '</button>' +
      '<button type="button" class="btn btn-s tab-btn2" data-go="' + retourAlerte(d) + '">' + c.t('commun.annuler') + '</button>';
    /* Partie livrée sans réseau : bandeau court « Hors réseau », la raison est écrite au-dessus du bouton (rien n'est gardé) */
    return ecranChf(c, inactif ? Object.assign({}, d, { hlCourt: true }) : d, corps, actions);
  };

  /* Alerte envoyée, ou en attente d'envoi sans réseau. L'état « en attente » et « Appeler l'opérateur » sont la cible de la
     partie 2 : l'app livrée n'a ni l'un ni l'autre. Au retour à la course, le bouton Alerte reste offert (seconde alerte
     possible, décision du 6 décembre 2026). Sans réseau, l'écran ne dit jamais « envoyée » : l'opérateur n'a rien reçu
     et le chauffeur doit pouvoir l'appeler tout de suite ; « Appeler l'opérateur » est l'action principale dans les deux états. */
  E.c_alerte_envoyee = function (c, d) {
    var en = c.online;
    var corps = ligneStatut(c, en ? 'd.st.alerte' : 'd.st.alerteFile', 'rouge') +
      '<div class="paie-carte ' + (en ? 'refus' : 'file') + '"><div class="paie-tete">' + ic(en ? 'bouclier' : 'horsreseau', 30) + '<b>' + c.t(en ? 'd.al.envoyee' : 'd.al.hl') + '</b></div>' +
      '<p>' + c.t(en ? 'd.al.envoyeeTexte' : 'd.al.hlTexte') + '</p></div>' +
      '<button type="button" class="btn btn-p tab-btn" data-toast="' + ui.esc(c.t('p.alerte.appelToast')) + '">' + ic('telephone', 26) + c.t('d.al.appeler') + '</button>' +
      '<button type="button" class="btn btn-contour-blanc tab-btn2" data-go="' + retourAlerte(d) + '">' + c.t('d.al.retour') + '</button>';
    var h = 330;
    return ecranCourse(c, d, { carte: carteChf({ vue: vueChf(500, 535, 1.3, h), tricycles: [{ x: 500, y: 535, n: '02', grand: true, halo: true }] }, h), corps: corps });
  };

  /* Position du téléphone indisponible : trois causes, trois textes, un seul bouton (L1-TRK-01, choix A2, B1 et C1 du product
     owner titulaire, 9 décembre 2026). FIDJU ne voit plus le tricycle (aucune position envoyée). Aucun bouton n'ouvre les
     réglages : le téléphone est en mode kiosque, l'autorisation et la localisation viennent de la gestion de flotte ; pour
     « coupée » et « non autorisée » la consigne est « Prévenez le gestionnaire de flotte. ». Écran plein (C1).
     Hiérarchie : une course proposée ou acceptée passe devant cet écran (étape « gps-offre »). Quand la proposition finit
     (refusée, délai écoulé, plus disponible) ou quand sa lecture échoue, le message s'écrit ici, au-dessus du pictogramme,
     comme sur Disponible (README, propositions 50 et 51). Ce que devient le service, et si une course peut être proposée sans
     position, n'est pas décidé : l'écran ne l'affirme pas (proposition 31). */
  E.c_gps = function (c, d) {
    var cause = d.gps === 'coupe' ? 'coupe' : (d.gps === 'refusee' ? 'refusee' : 'signal');
    var cles = { signal: ['d.gps.titre', 'd.gps.texte', 'd.gps.raison'], coupe: ['d.gps.coupeTitre', 'd.gps.coupeTexte', 'd.gps.gestionnaire'], refusee: ['d.gps.refuseeTitre', 'd.gps.refuseeTexte', 'd.gps.gestionnaire'] }[cause];
    var avis = '';
    if (d.gpsAvis) {
      avis = '<p class="chf-avis" role="status">' + ic('info', 22) + '<span>' + c.t({ refusee: 'd.offre.refusee', expiree: 'd.offre.expiree', indispo: 'd.offre.indispo' }[d.gpsAvis]) + '</span></p>';
    } else if (d.gpsEchec) {
      var attente = d.gpsEchec === 'attente';
      avis = '<div class="chf-avis echec" role="status">' +
        '<p>' + ic(c.online ? 'alerte' : 'horsreseau', 22) + '<span>' + c.t(c.online ? 'd.offre.lecture' : 'd.offre.lectureHl') + (attente ? '<em>' + c.t('d.offre.patienter') + '</em>' : '') + '</span></p>' +
        '<button type="button" class="btn btn-s tab-btn2"' + (attente ? ' disabled aria-disabled="true"' : ' data-act="gpsActualiser"') + '>' + ic('actualiser', 24) + c.t('d.offre.actualiser') + '</button></div>';
    }
    var corps = avis + '<div class="chf-centre"><span class="icone-ronde jaune">' + ic('position', 36) + '</span>' +
      '<h1 class="chf-h1">' + c.t(cles[0]) + '</h1><p class="chf-texte">' + c.t(cles[1]) + '</p></div>' +
      '<p class="chf-consigne">' + ic('info', 22) + '<span>' + c.t(cles[2]) + '</span></p>';
    var actions = '<button type="button" class="btn btn-p tab-btn" data-act="gpsOk" data-go="dispo">' + c.t('d.gps.reessayer') + '</button>';
    return ecranChf(c, d, corps, actions);
  };

  /* Session expirée (ADR 0021) : se reconnecter demande le réseau ; sans réseau, l'écran de connexion donne son propre message.
     Le sort du service et des actions en file n'est pas affirmé : les sources se contredisent (README, questions ouvertes). */
  E.c_session = function (c, d) {
    var corps = '<div class="chf-centre"><span class="icone-ronde jaune">' + ic('horloge', 36) + '</span>' +
      '<h1 class="chf-h1">' + c.t('d.ses.titre') + '</h1><p class="chf-texte">' + c.t('d.ses.texte') + '</p></div>' +
      (c.online ? '' : '<p class="chf-raison" role="status">' + ic('horsreseau', 22) + '<span>' + c.t('d.ses.hl') + '</span></p>');
    var actions = '<button type="button" class="btn btn-p tab-btn" data-go="connexion">' + c.t('d.ses.btn') + '</button>';
    return ecranChf(c, d, corps, actions, true);
  };

  /* Téléphone désactivé : refus du serveur après la révocation du téléphone (ADR 0040, point 9 ; code TABLET_REVOKED du contrat).
     Écran sans action : le téléphone ne réessaie pas en boucle, et la remise en service n'est pas décidée. Il nomme le tricycle et
     le téléphone pour que le gestionnaire sache lequel c'est. */
  E.c_desactive = function (c, d) {
    var n = d.tri || '02';
    var corps = '<div class="chf-centre"><span class="icone-ronde jaune">' + ic('cadenas', 36) + '</span>' +
      '<h1 class="chf-h1">' + c.t('d.des.titre') + '</h1><p class="chf-texte">' + c.t('d.des.texte') + '</p></div>' +
      '<dl class="chf-ecart"><div><dt>' + c.t('d.des.tricycle') + '</dt><dd>' + n + '</dd></div>' +
      '<div><dt>' + c.t('d.des.telephone') + '</dt><dd>DEMO-TAB-' + n + '</dd></div></dl>' +
      '<p class="chf-consigne">' + ic('info', 22) + '<span>' + c.t('d.des.consigne') + '</span></p>';
    return ecranChf(c, d, corps, '', true);
  };

  /* Actions en attente d'envoi : la file locale (ADR 0014, point 4), vue depuis le bandeau « Hors réseau ». Sans réseau, les actions
     sont gardées et partent au retour du réseau ; réseau revenu, l'écran dit que tout est parti. Aucune action ne se supprime ici. */
  E.c_file = function (c, d) {
    /* Réseau présent mais service de connexion en panne (README 63) : les actions restent gardées, rien n'est dit sur le réseau */
    var panne = c.online && !!d.panneCnx;
    var en = c.online && !panne;
    var lignes = [['drapeau', 'd.file.a1', 'C-DEMO-1015 · 10:09'], ['especes', 'd.file.a2', ui.fcfa(500) + ' · 10:12']];
    var dd = {}; for (var k in d) dd[k] = d[k]; dd.file = lignes.length;
    var corps = '<h1 class="chf-h1">' + c.t(en ? 'd.file.titreOk' : 'd.file.titre') + '</h1>' +
      '<p class="chf-sous">' + (en ? c.t('d.file.sousOk') : c.t('d.file.sous', { n: lignes.length })) + '</p>' +
      '<ul class="chf-file">' + lignes.map(function (l) {
        return '<li><span class="chf-file-ic">' + ic(l[0], 24) + '</span><div><b>' + c.t(l[1]) + '</b><small>' + l[2] + '</small></div>' +
          '<span class="chf-file-tag ' + (en ? 'ok' : 'att') + '">' + c.t(en ? 'd.file.envoye' : 'd.file.attente') + '</span></li>';
      }).join('') + '</ul>' +
      (en ? '' : '<p class="chf-consigne">' + ic('info', 22) + '<span>' + c.t('d.ferme.hlConsigne') + '</span></p>');
    /* Retour : l'étape d'origine fixée par le parcours (fileRetour, la course en cours), à défaut le service disponible */
    var retour = d.fileRetour || 'dispo', libRetour = c.t(d.fileRetour ? 'd.al.retour' : 'd.file.retour');
    /* Après « Réessayer l'envoi » avec du réseau, les actions n'ont pas pu partir : texte queueStillWaiting de l'app */
    var essai = panne && d.fileEssai ? '<p class="chf-raison" role="status">' + ic('info', 22) + '<span>' + c.t('d.file.encore') + '</span></p>' : '';
    var actions = en
      ? '<button type="button" class="btn btn-p tab-btn" data-go="' + retour + '">' + libRetour + '</button>'
      : essai + '<button type="button" class="btn btn-p tab-btn" ' + (panne ? 'data-act="fileEssai"' : 'data-toast="' + ui.esc(c.t('d.cnx.toujours')) + '"') + '>' + ic('actualiser', 26) + c.t('d.file.reessayer') + '</button>' +
        '<button type="button" class="btn btn-s tab-btn2" data-go="' + retour + '">' + libRetour + '</button>';
    return ecranChf(c, dd, corps, actions);
  };

  /* Accueil « Hors service » de l'app (serviceOffDuty) : carte grise « Hors service », rappel de position (ADR 0065, point 2), planning,
     chauffeur connecté juste au-dessus des boutons (issue #837, zone fixe : visible sans défiler), « Prendre mon service » en geste
     principal, « Ce n'est pas moi » en secondaire. Démarrage sans réseau (d.hsIncertain, README 63) : le service n'a pas pu être lu,
     donc le véhicule est inconnu (en-tête vide), le titre est neutre et « Actualiser » remplace « Ce n'est pas moi ». */
  E.c_hors_service = function (c, d) {
    var inc = !!d.hsIncertain, neutre = inc && !d.hsA;
    var dd = { hlCourt: true, vehiculeInconnu: inc, tri: d.tri };
    /* Option A de la proposition 63 (d.hsA) : ancien accueil affirmé, gardé comme trace de la comparaison, sans les ajouts */
    var ancien = inc && !neutre;
    var corps = neutre
      ? '<div class="hs-carte">' + ic('info', 32) + '<h1 class="chf-h1">' + c.t('d.hs.titreNeutre') + '</h1></div>' +
        '<p class="chf-texte">' + c.t('d.hs.illisible') + '</p>' + planning(c, d)
      : '<div class="hs-carte">' + ic('arret', 32) + '<h1 class="chf-h1">' + c.t('d.st.horsService') + '</h1></div>' +
        '<p class="chf-raison">' + ic('info', 22) + '<span>' + c.t('d.cnx.horsService') + '</span></p>' +
        (ancien ? '<p class="chf-texte">' + c.t('d.hs.indice') + '</p>' : planning(c, d));
    var actions = (ancien ? '<p class="chf-raison" role="status">' + ic('info', 22) + '<span>' + c.t('d.hs.illisible') + '</span></p>' : connecte(c, d)) +
      '<button type="button" class="btn btn-p tab-btn" data-go="controle">' + c.t('d.hs.prendre') + '</button>' +
      (inc ? '<button type="button" class="btn btn-s tab-btn2" data-go="hs-lecture">' + ic('actualiser', 24) + c.t('d.offre.actualiser') + '</button>'
        : '<button type="button" class="btn btn-s tab-btn2" data-go="pas-moi">' + c.t('d.pl.pasMoi') + '</button>');
    return ecranChfDefile(c, dd, corps, actions, true);
  };

  /* Confirmation de « Ce n'est pas moi » : fenêtre de l'app sur l'accueil, avec le même libellé « Connecté » (issue #837).
     « Annuler » est le geste principal ; les actions pas encore envoyées sont annoncées (issue #587). */
  E.c_pas_moi = function (c, d) {
    return E.c_hors_service(c, d) + '<div class="voile"></div>' +
      '<div class="chf-dlg" role="dialog" aria-modal="true" aria-labelledby="pm-titre"><h2 id="pm-titre">' + c.t('d.pm.titre') + '</h2>' +
      connecte(c, d) + '<p>' + c.t('d.pm.texte') + '</p>' +
      (d.idAttente ? '<p class="chf-raison">' + ic('info', 22) + '<span>' + c.t('d.pm.attente') + '</span></p>' : '') +
      '<button type="button" class="btn btn-p tab-btn" data-go="planning">' + c.t('commun.annuler') + '</button>' +
      '<button type="button" class="btn btn-s tab-btn2" data-go="connexion">' + ic('sortie', 24) + c.t('d.pm.deco') + '</button></div>';
  };

  /* « Lecture de votre service… » (serviceLoading) : écran de l'app pendant la lecture du service ; sans réseau, il revient à l'accueil. */
  E.c_lecture_service = function (c, d) {
    var dd = { hlCourt: true, vehiculeInconnu: !!d.hsIncertain, tri: d.tri };
    var corps = '<div class="chf-centre">' + ui.spinner(64) + '<h1 class="chf-h1">' + c.t('d.hs.lecture') + '</h1></div>';
    return ecranChfDefile(c, dd, corps, '', true);
  };

  /* ------------------------------------------------------------------------------------------------
     Annulation de la course par le chauffeur (L1-RID-04, issue #301), gabarit « course » : carte en haut, panneau noir.
     Offerte en ACCEPTEE (« Annuler la course ») et en SUR_PLACE (« Passager absent : annuler »), jamais en EN_COURSE
     (cancelRide : 409 RIDE_NOT_CANCELLABLE après la prise en charge). Le motif est obligatoire, texte libre de 1 à 500 caractères
     (RideCancellation.reason) : « Confirmer l'annulation » reste inactif tant que le motif est vide. Aucune liste de motifs
     n'est dessinée : elle reste à fixer par le product owner (README, point 19). Aucun remboursement ni pénalité affichés.
     Sans réseau : le bouton est inactif et l'écran dit que l'annulation n'est pas gardée ; elle n'apparaît pas dans « Actions en
     attente d'envoi » et n'est jamais présentée comme envoyée (option prudente, question ouverte du README).
     ------------------------------------------------------------------------------------------------ */
  function ecranAnnuler(c, d, sp) {
    var operateur = d.origine === 'operateur';
    var motif = d.annMotif || '';
    var vide = !motif.trim();
    var inactif = !c.online || vide;
    /* Annulation non confirmée (d.annIncertain) : la demande est partie sans réponse. Le motif reste dans le champ, verrouillé : un renvoi
       porte le même motif. Hors réseau : texte de cancelOfflineUncertain, bouton inactif. Réseau de retour : « serveur occupé » ou
       « en cours de traitement », bouton actif pour renvoyer. Le texte « le passager sera prévenu » n'est jamais montré dans cet état. */
    var inc = d.annIncertain || null;
    var raison;
    if (!c.online) raison = { ic: 'horsreseau', t: inc ? 'd.ann.incertainReseau' : 'd.ann.hl' };
    else if (inc) raison = { ic: 'erreur', t: inc === 'cours' ? 'd.ann.incertainCours' : 'd.ann.incertainOccupe' };
    else raison = vide ? { ic: 'info', t: 'd.ann.vide' } : { ic: 'valide', t: 'd.ann.pret' };
    var lieu = operateur ? c.t('d.lieu.gare') : c.t('p.departLieu');
    var passager = c.t('d.vers.passager', { p: operateur ? 'Client démo' : 'Awa' });
    /* Zone qui défile (statut, lieu, titre, champ, compteur) : un indice (dégradé et flèche) s'affiche sous le champ tant qu'il reste du
       contenu en dessous, comme le composant d'indice de défilement de l'app (_HintedScroll). Raison et boutons restent fixés en bas. */
    var defile = ligneStatut(c, sp ? 'd.st.surplace' : 'd.st.vers', 'jaune') +
      lieuChf(c.t('d.vers.prise'), lieu, passager) +
      '<h1 class="chf-h2">' + c.t('d.ann.titre') + '</h1>' +
      '<label class="ann-lbl" for="ann-motif">' + c.t('d.ann.champ') + '</label>' +
      '<div class="champ ann zone' + (inc ? ' verrou' : '') + '"><textarea id="ann-motif" data-motif maxlength="500" rows="3"' + (inc ? ' disabled' : '') + ' placeholder="' + ui.esc(c.t('d.ann.placeholder')) + '" aria-describedby="ann-raison">' + ui.esc(motif) + '</textarea></div>' +
      '<p class="ann-compte" id="ann-compte">' + c.t('d.ann.compte', { n: motif.length }) + '</p>';
    var fixe = '<p class="chf-raison" id="ann-raison" role="status">' + ic(raison.ic, 22) + '<span>' + c.t(raison.t) + '</span></p>' +
      '<button type="button" class="btn btn-p tab-btn" data-ann-ok data-act="annulerCourse"' + (inactif ? ' disabled aria-disabled="true"' : '') + '>' + c.t('d.ann.confirmer') + '</button>' +
      '<button type="button" class="btn btn-contour-blanc tab-btn2" data-act="annRetour" data-go="' + (d.annDepuis || (sp ? 'c-surplace' : 'c-vers')) + '">' + c.t('d.ann.revenir') + '</button>';
    var corps = '<div class="chf-defwrap"><div class="chf-defile" data-defile>' + defile + '</div>' +
      '<div class="indice-defile" aria-hidden="true" hidden>' + ic('bas', 24) + '</div></div>' +
      '<div class="chf-fixe">' + fixe + '</div>';
    var h = 150;
    var p = operateur ? W.gare : W.moi;
    var carteA = sp
      ? carteChf({ vue: vueChf(p[0], p[1], 1.6, h), depart: { p: p }, tricycles: [{ x: p[0] + 26, y: p[1] + 6, n: '02', grand: true }] }, h)
      : carteApproche(operateur, h);
    /* Hors réseau : bandeau court, sans la phrase « actions envoyées au retour du réseau » qui contredirait l'écran */
    var bandeau = c.online ? '' : '<div class="tab-hl" role="status">' + ic('horsreseau', 22) + '<span><b>' + c.t('d.hl.titre') + '</b></span></div>';
    return ecranCourse(c, d, { carte: carteA + bandeau, corps: corps, sansHl: true, cls: 'chf-ann' });
  }
  E.c_annuler = function (c, d) { return ecranAnnuler(c, d, false); };
  E.c_annuler_sp = function (c, d) { return ecranAnnuler(c, d, true); };
  /* Annulation non confirmée : même écran, depuis « vers le passager » ou « sur place » selon d.annDepuis */
  E.c_annuler_incertain = function (c, d) { return ecranAnnuler(c, d, d.annDepuis === 'c-surplace'); };

  /* Refus 409 RIDE_NOT_CANCELLABLE : la course est déjà prise en charge, terminée ou annulée par un autre acteur.
     Gabarit « formulaire », comme les autres refus. Le bouton ramène à la course, dont l'app relit l'état. */
  E.c_annuler_refus = function (c, d) {
    var corps = '<div class="chf-centre"><span class="icone-ronde jaune">' + ic('info', 36) + '</span>' +
      '<h1 class="chf-h1">' + c.t('d.ann.refusTitre') + '</h1><p class="chf-texte">' + c.t('d.ann.refusTexte') + '</p></div>' +
      '<p class="chf-consigne">' + ic('info', 22) + '<span>' + c.t('d.ann.refusSuite') + '</span></p>';
    var actions = '<button type="button" class="btn btn-p tab-btn" data-act="annRetour" data-go="' + (d.annDepuis || 'c-vers') + '">' + c.t('d.ann.revenir') + '</button>';
    return ecranChf(c, d, corps, actions);
  };

  /* Annulation enregistrée : retour à « Disponible » avec un message court */
  E.c_annulee = function (c, d) { return dispo(c, d, { cle: d.sigFait ? 'd.sig.fait' : 'd.ann.fait', signaler: !!d.sigOffert && !d.sigFait }); };

  /* ------------------------------------------------------------------------------------------------
     Signalement d'un passager par le chauffeur (L1-SAF-02, issue #635, proposition 58), gabarit « course » comme l'annulation :
     carte courte, panneau noir, statut et repère de la course rappelés, champ libre de 1 à 2 000 caractères
     (ReportCreate.description) avec compteur, « Envoyer le signalement » (jaune, 72 dp) inactif tant que le champ est vide,
     « Revenir à la course » qui n'envoie rien. Offert après une course payée (PAYEE) et après une course annulée après attribution
     (ANNULEE) ; le contrat admet aussi TERMINEE, mais l'écran « Course terminée » mène au paiement et ne porte pas la porte d'entrée.
     Aucune identité du passager n'est affichée (ADR 0069, question 4 de l'issue), aucune note de 1 à 5 (question 1), pas de rouge.
     Sans réseau (question 3, à valider) : option prudente, comme l'annulation : bouton inactif, rien gardé sur le téléphone.
     États : saisie, envoi en cours (champ verrouillé), enregistré (retour à l'écran d'origine avec un message), refus 409, 403, 404.
     ------------------------------------------------------------------------------------------------ */
  function ecranSignaler(c, d, envoi) {
    var annulee = d.sigDepuis === 'c-annulee';
    var operateur = d.origine === 'operateur';
    var texte = d.sigTexte || '';
    var vide = !texte.trim();
    var inactif = !c.online || vide || envoi;
    var raison;
    if (envoi) raison = { ic: 'attente', t: 'd.sig.envoiTexte' };
    else if (!c.online) raison = { ic: 'horsreseau', t: 'd.sig.hl' };
    else raison = vide ? { ic: 'info', t: 'd.sig.vide' } : { ic: 'valide', t: 'd.sig.pret' };
    var r = ui.course(d, d.courseId);
    var lieu = operateur ? c.t('d.lieu.gare') : c.t('p.departLieu');
    var defile = ligneStatut(c, annulee ? 'd.st.annulee' : 'd.st.payee', annulee ? 'gris' : 'vert') +
      lieuChf(c.t('d.vers.prise'), lieu, r ? r.id : d.courseId) +
      '<h1 class="chf-h2">' + c.t('d.sig.titre') + '</h1>' +
      '<label class="ann-lbl" for="sig-texte">' + c.t('d.sig.champ') + '</label>' +
      '<p class="sig-aide" id="sig-aide">' + c.t('d.sig.aide') + '</p>' +
      '<div class="champ ann zone' + (envoi ? ' verrou' : '') + '"><textarea id="sig-texte" data-sig maxlength="2000" rows="3"' + (envoi ? ' disabled' : '') + ' placeholder="' + ui.esc(c.t('d.sig.placeholder')) + '" aria-describedby="sig-aide sig-raison">' + ui.esc(texte) + '</textarea></div>' +
      '<p class="ann-compte" id="sig-compte">' + c.t('d.sig.compte', { n: texte.length }) + '</p>';
    var fixe = '<p class="chf-raison" id="sig-raison" role="status">' + ic(raison.ic, 22) + '<span>' + c.t(raison.t) + '</span></p>' +
      '<button type="button" class="btn btn-p tab-btn" data-sig-ok data-act="sigEnvoyer"' + (inactif ? ' disabled aria-disabled="true"' : '') + '>' + c.t(envoi ? 'd.sig.envoi' : 'd.sig.envoyer') + (envoi ? '…' : '') + '</button>' +
      '<button type="button" class="btn btn-contour-blanc tab-btn2" data-act="sigRetour" data-go="' + (d.sigReprise ? 'sig-retour' : d.sigDepuis || 'paye') + '"' + (envoi ? ' disabled aria-disabled="true"' : '') + '>' + c.t(d.sigReprise ? 'd.sigp.retour' : 'd.ann.revenir') + '</button>';
    var corps = '<div class="chf-defwrap"><div class="chf-defile" data-defile>' + defile + '</div>' +
      '<div class="indice-defile" aria-hidden="true" hidden>' + ic('bas', 24) + '</div></div>' +
      '<div class="chf-fixe">' + fixe + '</div>';
    var h = 150;
    var pp = operateur ? W.gare : W.moi;
    var carteS = carteChf({ vue: vueChf(pp[0], pp[1], 1.6, h), depart: { p: pp }, tricycles: [{ x: pp[0] + 26, y: pp[1] + 6, n: '02', grand: true }] }, h);
    var bandeau = c.online ? '' : '<div class="tab-hl" role="status">' + ic('horsreseau', 22) + '<span><b>' + c.t('d.hl.titre') + '</b></span></div>';
    return ecranCourse(c, d, { carte: carteS + bandeau, corps: corps, sansHl: true, cls: 'chf-ann' });
  }
  E.c_signaler = function (c, d) { return ecranSignaler(c, d, false); };
  E.c_signaler_envoi = function (c, d) { return ecranSignaler(c, d, true); };

  /* Refus du contrat : 409 (statut non admis), 403 (course d'un autre chauffeur), 404 (course introuvable). Gabarit « formulaire »,
     comme le refus de l'annulation. « Revenir à la course » rouvre l'écran d'origine, dont l'app relit la course. */
  E.c_signaler_refus = function (c, d) {
    var k = d.sigRefus || '409';
    var corps = '<div class="chf-centre"><span class="icone-ronde jaune">' + ic('info', 36) + '</span>' +
      '<h1 class="chf-h1">' + c.t('d.sig.refus' + k + 'Titre') + '</h1><p class="chf-texte">' + c.t('d.sig.refus' + k + 'Texte') + '</p></div>' +
      '<p class="chf-consigne">' + ic('info', 22) + '<span>' + c.t('d.sig.refusSuite') + '</span></p>';
    var actions = '<button type="button" class="btn btn-p tab-btn" data-act="sigRetour" data-go="' + (d.sigReprise ? 'sig-abandon' : d.sigDepuis || 'paye') + '">' + c.t(d.sigReprise ? 'd.sigp.retour' : 'd.ann.revenir') + '</button>';
    return ecranChf(c, d, corps, actions);
  };
  /* Signalement enregistré : retour à l'écran d'origine (course payée, ou Disponible après l'annulation) avec un message */
  E.c_signaler_fait = function (c, d) { return d.sigDepuis === 'c-annulee' ? E.c_annulee(c, d) : E.c_paye(c, d); };

  /* ------------------------------------------------------------------------------------------------
     Mise en service du téléphone de test, APK de recette seulement (ADR 0087, issue #641, proposition 61).
     Gabarit « formulaire » : partie haute noire avec le logo et la pastille « Recette », feuille blanche, actions collées en bas.
     Écrans : saisie de l'identifiant de la fiche (fidju-tablette-<UUID>), préparation de la clé, échec de création de la clé,
     identifiant verrouillé avec la clé publique et son empreinte (seules données affichées), refus de connexion tant que
     l'enrôlement n'est pas fait. Aucune adresse n'est saisie ni affichée (figées à la compilation). Pas de rouge.
     ------------------------------------------------------------------------------------------------ */
  var MS_ID = 'fidju-tablette-00000000-0000-4000-8000-00000000de01';
  var MS_EMPREINTE = ['de000001', 'de000002', 'de000003', 'de000004', 'de000005', 'de000006', 'de000007', 'de000008'];
  var MS_EMPREINTE_2 = ['de0000f1', 'de0000f2', 'de0000f3', 'de0000f4', 'de0000f5', 'de0000f6', 'de0000f7', 'de0000f8'];
  var MS_CLE_2 = 'MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE' + new Array(22).join('FAKE') + 'FA==';
  var MS_CLE = 'MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE' + new Array(22).join('DEMO') + 'DE==';
  window.MS_ID = MS_ID;

  function ecranRecette(c, d, corps, actions) {
    var haut = '<div class="chf-nat"><div class="chf-haut"><span class="chf-logo"><img src="' + LOGO + '" alt="FIDJU" height="32"></span>' +
      '<span class="pastille-recette">' + c.t('d.ms.recette') + '</span></div></div>';
    return ui.barreChf(c) + '<div class="chf-cnx chf-serv chf-rec">' + haut +
      '<div class="chf-bas"><div class="chf-corps">' + corps + '</div><div class="chf-actions">' + actions + '</div></div></div>';
  }
  /* Zone qui défile avec l'indice de défilement du composant de l'app (_HintedScroll) */
  function zoneDefile(html) {
    return '<div class="chf-defwrap"><div class="chf-defile" data-defile>' + html + '</div><div class="indice-defile" aria-hidden="true" hidden>' + ic('bas', 24) + '</div></div>';
  }
  /* Identifiant de la fiche : le préfixe en gris, la partie que le script demande en gras */
  function idMs(id) {
    var pre = 'fidju-tablette-';
    return id.indexOf(pre) === 0 ? '<span class="ms-pre">' + pre + '</span><b>' + ui.esc(id.slice(pre.length)) + '</b>' : '<b>' + ui.esc(id) + '</b>';
  }

  /* Saisie (coller) de l'identifiant. d.msId : texte du champ ; d.msErr : le dernier « Valider » a été refusé. */
  E.c_ms_saisie = function (c, d) {
    var texte = d.msId || '';
    var vide = !texte.trim();
    var raison = vide ? { ic: 'info', t: 'd.ms.vide' } : { ic: 'cadenas', t: 'd.ms.pret' };
    var refus = !vide && d.msErr;
    var defile = '<h1 class="chf-h1">' + c.t('d.ms.titre') + '</h1><p class="chf-sous">' + c.t('d.ms.sous') + '</p>' +
      '<label class="lbl ms-lbl-champ" for="ms-id">' + c.t('d.ms.champ') + '</label>' +
      '<div class="champ ms-champ zone' + (refus ? ' ms-err' : '') + '"><textarea id="ms-id" data-ms rows="3" maxlength="120" spellcheck="false" autocapitalize="none" autocomplete="off" autocorrect="off" placeholder="' + ui.esc(c.t('d.ms.placeholder')) + '" aria-describedby="ms-forme ms-raison">' + ui.esc(texte) + '</textarea></div>' +
      (refus ? '<p class="msg msg-av ms-refus" role="alert">' + ic('alerte', 24) + '<span><b>' + c.t('d.ms.refuseTitre') + '</b>' + c.t('d.ms.refuseTexte') + '</span></p>' : '') +
      '<p class="ms-forme" id="ms-forme"><span>' + c.t('d.ms.forme') + '</span><code>' + c.t('d.ms.formeVal') + '</code></p>' +
      '<button type="button" class="btn btn-s tab-btn2" data-act="msColler">' + ic('copier', 24) + c.t('d.ms.coller') + '</button>';
    var actions = '<p class="chf-raison" id="ms-raison" role="status">' + ic(raison.ic, 22) + '<span>' + c.t(raison.t) + '</span></p>' +
      '<button type="button" class="btn btn-p tab-btn" data-ms-ok data-act="msValider"' + (vide ? ' disabled aria-disabled="true"' : '') + '>' + c.t('d.ms.valider') + '</button>';
    return ecranRecette(c, d, zoneDefile(defile), actions);
  };

  /* Préparation de la clé : le téléphone crée sa paire dans l'Android Keystore ; l'identifiant n'est pas encore verrouillé. */
  E.c_ms_prepare = function (c, d) {
    var corps = '<div class="chf-centre">' + ui.spinner(64) +
      '<h1 class="chf-h1">' + c.t('d.ms.prepTitre') + '</h1><p class="chf-texte">' + c.t('d.ms.prepTexte') + '</p></div>' +
      '<div class="ms-carte"><span class="ms-lbl">' + ic('info', 20) + c.t('d.ms.prepId') + '</span><span class="ms-id">' + idMs(d.msId || MS_ID) + '</span></div>';
    var actions = '<button type="button" class="btn btn-p tab-btn" disabled aria-disabled="true">' + c.t('d.ms.prepBtn') + '…</button>';
    return ecranRecette(c, d, corps, actions);
  };

  /* Échec de création de la clé : rien n'est verrouillé, l'identifiant reste modifiable. */
  E.c_ms_echec = function (c, d) {
    var corps = '<div class="chf-centre"><span class="icone-ronde jaune">' + ic('alerte', 36) + '</span>' +
      '<h1 class="chf-h1">' + c.t('d.ms.echecTitre') + '</h1><p class="chf-texte">' + c.t('d.ms.echecTexte') + '</p></div>' +
      '<div class="ms-carte"><span class="ms-lbl">' + ic('info', 20) + c.t('d.ms.prepId') + '</span><span class="ms-id">' + idMs(d.msId || MS_ID) + '</span></div>' +
      '<p class="chf-consigne">' + ic('info', 22) + '<span>' + c.t('d.ms.echecSuite') + '</span></p>';
    var actions = '<button type="button" class="btn btn-p tab-btn" data-go="ms-prepare">' + ic('actualiser', 26) + c.t('d.ms.reessayer') + '</button>' +
      '<button type="button" class="btn btn-s tab-btn2" data-go="ms-saisie">' + c.t('d.ms.modifier') + '</button>';
    return ecranRecette(c, d, corps, actions);
  };

  /* Clé publique et empreinte, identifiant verrouillé. « nouvelle » : juste après la création ; sinon redémarrage ou retour par « Voir l'identifiant et la clé ». */
  function ecranCle(c, d, mode) {
    var nouvelle = mode === 'nouvelle', perdue = mode === 'perdue';
    var id = d.msId || MS_ID;
    var E2 = perdue ? MS_EMPREINTE_2 : MS_EMPREINTE, K2 = perdue ? MS_CLE_2 : MS_CLE;
    var emp = '';
    for (var i = 0; i < E2.length; i += 2) emp += '<span>' + E2[i] + ' ' + E2[i + 1] + '</span>';
    var pem = '-----BEGIN PUBLIC KEY-----\n' + K2.slice(0, 64) + '\n' + K2.slice(64) + '\n-----END PUBLIC KEY-----';
    var defile = (nouvelle ? '<h1 class="chf-h1 ms-ok" role="status">' + ic('valide', 28) + c.t('d.ms.cleCreee') + '</h1>' : perdue ? '<h1 class="chf-h1 ms-ok ms-noir" role="alert">' + ic('alerte', 28) + c.t('d.ms.perdueTitre') + '</h1>' : '<h1 class="chf-h1">' + c.t('d.ms.cleTitre') + '</h1>') +
      '<div class="ms-carte"><span class="ms-lbl">' + ic('cadenas', 20) + c.t('d.ms.verrouille') + '</span><span class="ms-id">' + idMs(id) + '</span>' +
      '<span class="ms-leg">' + c.t('d.ms.idLegende') + '</span></div>' +
      '<div class="ms-carte"><span class="ms-lbl">' + ic('bouclier', 20) + c.t('d.ms.empreinte') + '</span><span class="ms-emp" aria-label="' + E2.join(' ') + '">' + emp + '</span>' +
      '<span class="ms-leg">' + c.t('d.ms.empLegende') + '</span></div>' +
      '<div class="ms-carte"><span class="ms-lbl">' + ic('note', 20) + c.t('d.ms.cle') + '</span><pre class="ms-pem">' + pem + '</pre>' +
      '<button type="button" class="btn btn-s tab-btn2" data-toast="' + ui.esc(c.t('d.ms.copiee')) + '">' + ic('copier', 24) + c.t('d.ms.copier') + '</button></div>';
    var actions = '<p class="chf-raison ms-enrol" role="status">' + ic('alerte', 22) + '<span>' + c.t(perdue ? 'd.ms.perdue' : mode === 'relue' ? 'd.ms.enrolSi' : 'd.ms.enrol') + '</span></p>' +
      '<button type="button" class="btn btn-p tab-btn" data-go="ms-connexion">' + c.t('d.ms.aller') + '</button>';
    return ecranRecette(c, d, zoneDefile(defile), actions);
  }
  E.c_ms_cle = function (c, d) { return ecranCle(c, d, 'nouvelle'); };
  E.c_ms_cle_perdue = function (c, d) { return ecranCle(c, d, 'perdue'); };
  /* Après un remplacement de la clé, l'alerte persiste par la porte jusqu'à la première connexion réussie (d.msPerdue) */
  E.c_ms_verrouille = function (c, d) { return ecranCle(c, d, d.msPerdue ? 'perdue' : 'relue'); };

  /* Connexion refusée tant que l'enrôlement n'est pas fait. Le message est celui de l'app (loginServerError) ; la ligne « Recette » est
     ajoutée en recette seulement, avec la porte vers la clé. L'app ne sait pas dire la cause : « si ce téléphone n'est pas encore enrôlé ». */
  E.c_ms_refus = function (c, d) {
    var corps = '<div class="chf-centre"><span class="icone-ronde jaune">' + ic('alerte', 36) + '</span>' +
      '<h1 class="chf-h1">' + c.t('d.ms.refusTitre') + '</h1><p class="chf-texte">' + c.t('d.ms.refusTexte') + '</p></div>' +
      '<p class="msg msg-av grand" role="status">' + ic('alerte', 24) + '<span>' + c.t('d.ms.refusRecette') + '</span></p>';
    var actions = '<button type="button" class="btn btn-p tab-btn" data-go="ms-connexion">' + ic('actualiser', 26) + c.t('d.ms.reessayer') + '</button>' +
      '<button type="button" class="btn btn-s tab-btn2" data-go="ms-verrouille">' + c.t('d.ms.voir') + '</button>';
    return ecranRecette(c, d, corps, actions);
  };

})();
