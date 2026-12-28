/* FIDJU — prototype : dossier du chauffeur au back-office (L1-DRV-03, issue #823, partie 3, maquette, proposition 76).
   Contrat 3.29.0 : listDriverDocuments, uploadDriverDocument, getDriverDocument, updateDriverDocument, deleteDriverDocument,
   downloadDriverDocumentFile ; schéma DriverDocument. Aucune règle métier ajoutée : taille maximale, délai d'anticipation et durée de
   conservation sont des emplacements « [… à fixer] ». L'alerte d'expiration du permis (partie 2) n'est pas dessinée.
   Coque du back-office reprise de window.FSB (ecrans-fermeture-service.js). Textes dans i18n-dossier-chauffeur.js. Données fictives. */
(function () {
  var E = window.ECRANS = window.ECRANS || {};
  var T;
  var t = function (cle, vars) { return ui.esc(T(cle, vars)); };
  var esc = function (s) { return ui.esc(s); };

  /* « Aujourd'hui » de la maquette : 28/12/2026 (heure de Dakar) */
  var AUJOURDHUI = '2026-12-28';
  var NOM = 'Pape DÉMO', MATRICULE = 'DEMO-CH-03';
  var AUTEUR = 'Gestionnaire démo';
  var ANCIEN = { exp: '09/01/2027', jours: 12 };
  var EXPIRE = { exp: '14/12/2026' };
  var NOUVEAU = { exp: '08/01/2032' };

  /* Pièces en vigueur selon l'état du parcours. d.permis : 'bientot' | 'expire' | 'valide' ; d.ajoute : nouveau permis envoyé ;
     d.envoye : numéro et dates saisis à l'envoi (absent : valeurs d'exemple). */
  function piece(type, d) {
    if (d.vide) return null;
    if (type === 'ID_CARD') return { type: type, num: 'DEMO-CNI-0003', emis: '03/05/2023', exp: '02/05/2033', fmt: 'JPEG', taille: '640 Ko', ajout: '15/12/2026', heure: '10:12' };
    if (type === 'PHOTO') return d.photo === false ? null : { type: type, num: null, emis: null, exp: null, fmt: 'PNG', taille: '380 Ko', ajout: '15/12/2026', heure: '10:15' };
    var p = { type: type, num: d.numero || 'DEMO-PERMIS-0042', emis: '10/01/2022', exp: ANCIEN.exp, fmt: 'PDF', taille: '412 Ko', ajout: '15/12/2026', heure: '10:14' };
    if (d.ajoute) {
      p.emis = '21/12/2026'; p.exp = NOUVEAU.exp; p.ajout = '28/12/2026'; p.heure = '11:02';
      p.num = d.numero || 'DEMO-PERMIS-0107';
      var s = saisi(d);
      if (s) { p.emis = s.emis; p.exp = s.exp; p.num = d.numero || s.num; }
    }
    else if (d.permis === 'expire') p.exp = EXPIRE.exp;
    else if (d.permis === 'valide') p.exp = NOUVEAU.exp;
    return p;
  }
  /* Saisie envoyée, reprise seulement si sa date d'expiration est valide */
  function saisi(d) { var s = d.ajoute && d.envoye; return s && dateValide(s.exp) ? s : null; }
  function etatPermis(d) {
    if (d.ajoute) return saisi(d) && iso(saisi(d).exp) < AUJOURDHUI ? 'expire' : 'valide';
    return d.permis === 'valide' ? 'valide' : (d.permis === 'expire' ? 'expire' : 'bientot');
  }
  function depuis(exp) {
    var n = Math.round((Date.parse(AUJOURDHUI) - Date.parse(iso(exp))) / 86400000);
    return n === 1 ? t('bo.dc.depuisUnJour') : t('bo.dc.depuisJours', { n: n });
  }

  function badge(p, d) {
    if (!p) return '<span class="fsb-badge dcb-b-absente">' + t('bo.dc.etat.absente') + '</span>';
    if (p.remplacee) return '<span class="fsb-badge fsb-b-ferme">' + t('bo.dc.etat.remplacee') + '</span>';
    if (p.type === 'DRIVING_LICENSE') {
      var e = etatPermis(d);
      if (e === 'expire') return '<span class="fsb-badge dcb-b-expire">' + ic('alerte', 14) + t('bo.dc.etat.expire') + '</span>';
      if (e === 'bientot') return '<span class="fsb-badge fsb-b-valider dcb-b-bientot">' + ic('horloge', 14) + t('bo.dc.etat.bientot') + '</span>';
    }
    return '<span class="fsb-badge fsb-b-ouvert">' + t('bo.dc.etat.enVigueur') + '</span>';
  }

  function msg(classe, icone, titre, texte, role) {
    return '<div class="fsb-msg ' + classe + '"' + (role ? ' role="' + role + '"' : '') + '><span class="fsb-ico">' + ic(icone, 22) + '</span><div><b>' + titre + '</b>' + (texte ? '<p>' + texte + '</p>' : '') + '</div></div>';
  }
  function bouton(classe, txt, o) {
    o = o || {};
    return '<button type="button" class="fsb-b ' + classe + '"' + (o.go ? ' data-go="' + o.go + '"' : '') + (o.act ? ' data-act="' + o.act + '"' : '') + (o.v ? ' data-v="' + o.v + '"' : '') +
      (o.toast ? ' data-toast="' + o.toast + '"' : '') + (o.dis ? ' disabled' : '') + (o.aria ? ' aria-label="' + o.aria + '"' : '') + (o.extra || '') + '>' + txt + '</button>';
  }
  var bp = function (txt, o) { return bouton('fsb-b-p', txt, o); };
  var bs = function (txt, o) { return bouton('fsb-b-s', txt, o); };
  function actions(l) { return '<div class="fsb-actions">' + l.join('') + '</div>'; }

  function coque(role, contenu, volet) {
    return window.FSB({ t: T }, { role: role, actif: 'chauffeurs', liens: { chauffeurs: role === 'operateur' ? 'dc-chauffeurs-operateur' : 'dc-chauffeurs' }, contenu: contenu, volet: volet });
  }

  /* ---------- Bloc « Chauffeurs » : la porte d'entrée du dossier ---------- */
  function pageChauffeurs(avecDossier) {
    var lignes = [
      ['Lamine DÉMO', 'DEMO-CH-01', 'horsService', 'fsb-b-ferme', null],
      ['Modou DÉMO', 'DEMO-CH-02', 'enCourse', 'fsb-b-valider', 'DEMO-ZG-02'],
      [NOM, MATRICULE, 'disponible', 'fsb-b-ouvert', 'DEMO-ZG-03']
    ];
    return '<div class="dcb"><header class="fsb-entete"><h1>' + t('bo.dc.liste.titre') + '</h1></header>' +
      '<p class="fsb-mute dcb-autres">' + t('bo.dc.liste.autresBlocs') + '</p>' +
      '<section class="fsb-bloc" aria-labelledby="dc-ch"><h2 id="dc-ch">' + t('bo.dc.liste.bloc') + '</h2><p class="fsb-intro">' + t('bo.dc.liste.intro') + '</p>' +
      '<div class="fsb-tableau"><table class="fsb-table dcb-table"><thead><tr><th scope="col">' + t('bo.dc.liste.colChauffeur') + '</th><th scope="col">' + t('bo.dc.liste.colMatricule') + '</th><th scope="col">' + t('bo.dc.liste.colDispo') + '</th><th scope="col">' + t('bo.dc.liste.colVehicule') + '</th><th scope="col">' + t('bo.dc.liste.colCompte') + '</th>' +
      (avecDossier ? '<th scope="col">' + t('bo.dc.liste.colDossier') + '</th>' : '') + '</tr></thead><tbody>' +
      lignes.map(function (l) {
        var lien = '';
        if (avecDossier) lien = '<td data-th="' + t('bo.dc.liste.colDossier') + '"><button type="button" class="fsb-lienact" ' + (l[0] === NOM ? 'data-go="dc-liste"' : 'data-toast="' + t('bo.dc.liste.autreDossier', { nom: NOM }) + '"') + ' aria-label="' + t('bo.dc.liste.ouvrirAria', { nom: l[0] }) + '">' + t('bo.dc.liste.ouvrir') + '</button></td>';
        return '<tr><th scope="row" class="fsb-fort">' + l[0] + '</th><td data-th="' + t('bo.dc.liste.colMatricule') + '">' + l[1] + '</td><td data-th="' + t('bo.dc.liste.colDispo') + '"><span class="fsb-badge ' + l[3] + '">' + t('bo.dc.liste.' + l[2]) + '</span></td><td data-th="' + t('bo.dc.liste.colVehicule') + '">' + (l[4] || '<span class="fsb-mute">' + t('bo.dc.liste.aucunVehicule') + '</span>') + '</td><td data-th="' + t('bo.dc.liste.colCompte') + '">' + t('bo.dc.liste.actif') + '</td>' + lien + '</tr>';
      }).join('') + '</tbody></table></div></section></div>';
  }
  function ecran(fn) { return function (c, d) { T = c.t; return fn(c, d); }; }
  E.dc_chauffeurs = ecran(function () { return coque('gestionnaire', pageChauffeurs(true)); });
  E.dc_chauffeurs_admin = ecran(function () { return coque('admin', pageChauffeurs(true)); });
  E.dc_chauffeurs_operateur = ecran(function () { return coque('operateur', pageChauffeurs(false)); });

  /* ---------- Page « Dossier » ---------- */
  function entete(acces) {
    return '<button type="button" class="fsb-lienact dcb-retour" data-go="dc-chauffeurs">' + ic('retour', 18) + t('bo.dc.retourChauffeurs') + '</button>' +
      '<header class="fsb-entete"><h1>' + t('bo.dc.titre', { nom: NOM }) + '</h1><p>' + t('bo.dc.sousTitre', { matricule: MATRICULE }) + '</p></header>' +
      (acces === false ? '' : '<div class="fsb-msg fsb-msg-in dcb-journal"><span class="fsb-ico">' + ic('cadenas', 22) + '</span><div><p><strong>' + t('bo.dc.acces') + '</strong> ' + t('bo.dc.journal') + '</p><p>' + t('bo.dc.conservation', { duree: T('bo.dc.dureeAFixer') }) + '</p></div></div>');
  }

  function cellExpiration(p, d) {
    if (!p) return '<span class="fsb-mute">—</span>';
    if (p.type === 'PHOTO') return '<span class="fsb-mute">—</span>';
    if (!p.exp) return '<span class="fsb-mute">' + t('bo.dc.sansDate') + '</span>';
    var sous = '';
    if (p.type === 'DRIVING_LICENSE' && !p.remplacee) {
      if (etatPermis(d) === 'bientot') sous = t('bo.dc.dansJours', { n: ANCIEN.jours });
      if (etatPermis(d) === 'expire') sous = depuis(p.exp);
    }
    return '<span class="fsb-fort">' + p.exp + '</span>' + (sous ? '<span class="fsb-sub">' + sous + '</span>' : '');
  }

  function lienPiece(cle, type, go, remplacee) {
    return '<button type="button" class="fsb-lienact" data-act="dcPiece" data-v="' + go + ':' + type + (remplacee ? ':r' : '') + '" aria-label="' + t('bo.dc.actionAria', { action: T(cle), piece: T('bo.dc.type.' + type) }) + '">' + t(cle) + '</button>';
  }

  function ligne(type, p, d, o) {
    var acts;
    if (!p) acts = '<button type="button" class="fsb-lienact" data-act="dcOuvrirAjout" data-v="' + type + '"' + (o.hl ? ' disabled' : '') + ' aria-label="' + t('bo.dc.actionAria', { action: T('bo.dc.ajouterType'), piece: T('bo.dc.type.' + type) }) + '">' + t('bo.dc.ajouterType') + '</button>';
    else if (p.remplacee) acts = lienPiece('bo.dc.consulter', type, 'dc-voir', true) + lienPiece('bo.dc.supprimer', type, 'dc-supprimer', true);
    else acts = lienPiece('bo.dc.consulter', type, 'dc-voir') + lienPiece('bo.dc.modifier', type, 'dc-modifier') + lienPiece('bo.dc.supprimer', type, 'dc-supprimer');
    return '<tr><th scope="row" class="fsb-fort">' + t('bo.dc.type.' + type) + '</th>' +
      '<td data-th="' + t('bo.dc.colEtat') + '">' + badge(p, d) + '</td>' +
      '<td data-th="' + t('bo.dc.colExpiration') + '">' + cellExpiration(p, d) + '</td>' +
      '<td data-th="' + t('bo.dc.colAjout') + '">' + (p ? p.ajout + '<span class="fsb-sub">' + t('bo.dc.par', { nom: AUTEUR }) + '</span>' : '<span class="fsb-mute">—</span>') + '</td>' +
      '<td data-th="' + t('bo.dc.colActions') + '"><span class="dcb-actions">' + acts + '</span></td></tr>';
  }

  function tableau(lignes, legende) {
    return '<div class="fsb-tableau"><table class="fsb-table dcb-table"><caption class="fsb-cache">' + legende + '</caption><thead><tr><th scope="col">' + t('bo.dc.colPiece') + '</th><th scope="col">' + t('bo.dc.colEtat') + '</th><th scope="col">' + t('bo.dc.colExpiration') + '</th><th scope="col">' + t('bo.dc.colAjout') + '</th><th scope="col">' + t('bo.dc.colActions') + '</th></tr></thead><tbody>' + lignes + '</tbody></table></div>';
  }

  var TYPES = ['ID_CARD', 'DRIVING_LICENSE', 'PHOTO'];

  function pageDossier(c, d, o) {
    o = o || {};
    var hl = !c.online;
    var bandeau = '';
    var p = piece('DRIVING_LICENSE', d);
    if (o.ok) {
      var texte = o.ok === 'ajoutee' && p && etatPermis(d) === 'expire' ? 'bo.dc.ajouteeExpireTexte' : 'bo.dc.' + o.ok + 'Texte';
      bandeau += '<div class="fsb-msg fsb-msg-ok" role="status">' + ic('valide', 22) + '<div><b>' + t('bo.dc.' + o.ok + 'Ok') + '</b> ' + t(texte, { date: p ? p.exp : NOUVEAU.exp }) + '</div></div>';
    }
    if (hl) bandeau += msg('fsb-msg-av', 'horsreseau', t('bo.dc.horsReseauTitre'), t('bo.dc.horsReseauAffiche'), 'status');
    if (p && etatPermis(d) === 'bientot') bandeau += msg('fsb-msg-av', 'horloge', t('bo.dc.bientotTitre', { date: p.exp, n: ANCIEN.jours }), t('bo.dc.bientotTexte', { delai: T('bo.dc.delaiAFixer') }));
    if (p && etatPermis(d) === 'expire') bandeau += msg('dcb-msg-expire', 'alerte', t('bo.dc.expireTitre', { date: p.exp }), t('bo.dc.expireTexte'));

    var corps;
    if (d.vide) {
      corps = '<div class="dcb-vide">' + ic('note', 40) + '<h3>' + t('bo.dc.videTitre') + '</h3><p>' + t('bo.dc.videTexte') + '</p>' + bp(t('bo.dc.ajouter'), { act: 'dcOuvrirAjout', v: 'ID_CARD', dis: hl }) + '</div>';
    } else {
      corps = tableau(TYPES.map(function (ty) { return ligne(ty, piece(ty, d), d, { hl: hl }); }).join(''), t('bo.dc.caption'));
      var anciennes = d.ajoute ? [{ type: 'DRIVING_LICENSE', remplacee: true, exp: ANCIEN.exp, ajout: '15/12/2026' }] : [];
      if (anciennes.length) {
        corps += '<button type="button" class="fsb-lienact dcb-remp" data-act="dcRemplacees" aria-expanded="' + !!d.remplacees + '">' + (d.remplacees ? t('bo.dc.masquerRemplacees') : t('bo.dc.voirRemplacees', { n: anciennes.length })) + '</button>';
        if (d.remplacees) corps += tableau(anciennes.map(function (a) { return ligne(a.type, a, d, {}); }).join(''), t('bo.dc.remplaceesCaption'));
      }
    }
    return '<div class="dcb">' + entete() + bandeau +
      '<section class="fsb-bloc" aria-labelledby="dc-pi"><div class="dcb-tete"><h2 id="dc-pi">' + t('bo.dc.pieces') + '</h2>' + (d.vide ? '' : bp(t('bo.dc.ajouter'), { act: 'dcOuvrirAjout', v: 'DRIVING_LICENSE', dis: hl })) + '</div>' + corps + '</section></div>';
  }

  function page(o) { return ecran(function (c, d) { return coque(o.role || 'gestionnaire', pageDossier(c, d, o)); }); }
  E.dc_liste = page({});
  E.dc_liste_admin = page({ role: 'admin' });
  E.dc_ajoutee = page({ ok: 'ajoutee' });
  E.dc_modifiee = page({ ok: 'modifiee' });
  E.dc_supprimee = page({ ok: 'supprimee' });

  function etatPage(contenu, role) { return coque(role || 'gestionnaire', '<div class="dcb">' + contenu + '</div>'); }
  E.dc_charge = ecran(function () {
    return etatPage(entete() + '<section class="fsb-bloc" aria-busy="true"><p class="fsb-attente" role="status"><span class="fsb-spin" aria-hidden="true"></span>' + t('bo.dc.chargement') + '</p></section>');
  });
  E.dc_hl = ecran(function () {
    return etatPage(entete() + '<section class="fsb-bloc">' + msg('fsb-msg-av', 'horsreseau', t('bo.dc.horsReseauTitre'), t('bo.dc.horsReseauOuverture'), 'alert') + bs(t('bo.dc.reessayer'), { go: 'dc-liste' }) + '</section>');
  });
  E.dc_erreur = ecran(function () {
    return etatPage(entete() + '<section class="fsb-bloc">' + msg('fsb-msg-er', 'alerte', t('bo.dc.erreurTitre'), t('bo.dc.erreurTexte'), 'alert') + bs(t('bo.dc.reessayer'), { go: 'dc-liste' }) + '</section>');
  });
  /* 403 : aucune donnée du chauffeur à l'écran, pas même son nom */
  E.dc_403 = ecran(function () {
    return etatPage('<section class="fsb-bloc">' + msg('fsb-msg-av', 'cadenas', t('bo.dc.refusTitre'), t('bo.dc.refusTexte'), 'alert') + bs(t('bo.dc.accueil'), { toast: t('bo.fs.toastAccueil') }) + '</section>', 'operateur');
  });

  /* ---------- Volets ---------- */
  function volet(o) {
    return '<section class="fsb-volet' + (o.large ? ' dcb-large' : '') + '" role="dialog" aria-modal="true" aria-labelledby="dc-vt"' + (o.busy ? ' aria-busy="true"' : '') + '>' +
      '<header class="fsb-vtete"><div><h2 id="dc-vt">' + o.titre + '</h2><p>' + t('bo.dc.f.sousTitre', { nom: NOM, matricule: MATRICULE }) + '</p></div>' +
      bs(t('bo.dc.f.fermer'), { go: o.retour || 'dc-liste', dis: o.busy, extra: ' data-fermer' }).replace('fsb-b-s', 'fsb-b-s fsb-b-petit') + '</header>' +
      '<div class="fsb-vcorps">' + o.corps + '</div></section>';
  }
  function avecVolet(c, d, o) { return coque('gestionnaire', pageDossier(c, d, {}), volet(o)); }

  function fichierChoisi(d) {
    var f = d.form || {};
    return f.fichier;
  }
  function erreurChamp(id, texte) { return '<p class="fsb-fe" id="' + id + '" role="alert">' + ic('info', 18) + '<span>' + texte + '</span></p>'; }

  function champ(id, cle, precision, valeur, attr, aide, err) {
    return '<div class="fsb-champ"><label for="' + id + '">' + t(cle) + ' <span class="fsb-mute">' + t(precision) + '</span></label>' +
      '<div class="fsb-saisie' + (err ? ' fsb-inv' : '') + '"><input id="' + id + '" ' + attr + ' type="text" autocomplete="off" value="' + esc(valeur || '') + '"' + (aide ? ' placeholder="' + aide + '"' : '') + (err ? ' aria-invalid="true" aria-describedby="' + id + '-err"' : '') + '></div>' +
      (err ? erreurChamp(id + '-err', err) : '') + '</div>';
  }

  function formulaire(c, d, busy) {
    /* Envoi en cours ouvert directement (sans passer par la saisie) : un fichier d'exemple est montré */
    var f = d.form || {}, err = f.err, hl = !c.online;
    if (busy && !f.fichier) f = { type: 'DRIVING_LICENSE', fichier: { nom: 'permis-pape-demo.pdf', taille: '418 Ko' }, num: 'DEMO-PERMIS-0107', emis: '21/12/2026', exp: '08/01/2032' };
    var actuelle = piece(f.type || 'DRIVING_LICENSE', d);
    var type = f.type || 'DRIVING_LICENSE';
    var fichier = fichierChoisi(d);
    var errFichier = err === 'fichier' ? t('bo.dc.f.errFichier') : err === 'format' ? t('bo.dc.f.errFormat') : err === 'taille' ? t('bo.dc.f.errTaille', { taille: T('bo.dc.tailleAFixer') }) : err === 'serveur-fichier' ? t('bo.dc.f.errServeurFichier') : '';
    var errExp = err === 'exp' ? t('bo.dc.f.errExpiration') : err === 'date' ? t('bo.dc.f.errDate') : '';
    var passee = type === 'DRIVING_LICENSE' && dateValide(f.exp) && iso(f.exp) < AUJOURDHUI;
    var corps = (hl && !busy ? msg('fsb-msg-av', 'horsreseau', t('bo.dc.horsReseauTitre'), t('bo.dc.f.horsReseau'), 'status') : '') +
      '<fieldset class="dcb-types"' + (busy ? ' disabled' : '') + '><legend>' + t('bo.dc.f.type') + '</legend>' + TYPES.map(function (ty) {
      return '<button type="button" role="radio" aria-checked="' + (ty === type) + '" class="dcb-type' + (ty === type ? ' on' : '') + '" data-act="dcType" data-v="' + ty + '"><i aria-hidden="true"></i>' + t('bo.dc.type.' + ty) + '</button>';
    }).join('') + '</fieldset>' +
      '<div class="fsb-champ"><span class="dcb-label" id="dc-fl">' + t('bo.dc.f.fichier') + '</span><div class="dcb-fichier' + (errFichier ? ' fsb-inv' : '') + '" role="group" aria-labelledby="dc-fl">' +
      '<div><b>' + (fichier ? esc(fichier.nom) : t('bo.dc.f.aucunFichier')) + '</b><span>' + (fichier && fichier.taille ? fichier.taille + ' · ' : '') + t('bo.dc.f.formats', { taille: T('bo.dc.tailleAFixer') }) + '</span></div>' +
      bs(fichier ? t('bo.dc.f.changer') : t('bo.dc.f.choisir'), { act: 'dcChoisir', dis: busy }) + '</div>' + (errFichier ? erreurChamp('dc-fic-err', errFichier) : '') + '</div>' +
      (type === 'PHOTO' ? '' :
        champ('dc-num', 'bo.dc.f.numero', 'bo.dc.f.facultatif', f.num, 'data-dc="num" maxlength="50"' + (busy ? ' disabled' : ''), '') +
        '<div class="dcb-dates">' + champ('dc-emis', 'bo.dc.f.delivrance', 'bo.dc.f.facultatif', f.emis, 'data-dc="emis" inputmode="numeric"' + (busy ? ' disabled' : ''), t('bo.dc.f.formatDate')) +
        champ('dc-exp', 'bo.dc.f.expiration', type === 'DRIVING_LICENSE' ? 'bo.dc.f.obligatoire' : 'bo.dc.f.facultatif', f.exp, 'data-dc="exp" inputmode="numeric"' + (type === 'DRIVING_LICENSE' ? ' aria-required="true"' : '') + (busy ? ' disabled' : ''), t('bo.dc.f.formatDate'), errExp) + '</div>') +
      (passee ? msg('fsb-msg-av', 'alerte', t('bo.dc.f.dejaExpire'), '') : '') +
      (actuelle && !busy ? '<div class="fsb-msg fsb-msg-in"><span class="fsb-ico">' + ic('info', 22) + '</span><div><p>' + t('bo.dc.f.remplace', { date: actuelle.ajout }) + '</p></div></div>' : '');
    if (busy) {
      corps += '<div class="dcb-envoi" role="status"><p class="fsb-attente"><span class="fsb-spin" aria-hidden="true"></span>' + t('bo.dc.f.envoiEnCours') + '</p><div class="dcb-barre" aria-hidden="true"><i></i></div><p class="fsb-aide">' + t('bo.dc.f.envoiNote') + '</p></div>';
    }
    corps += actions([bs(t('bo.dc.f.annuler'), { go: 'dc-liste', dis: busy }), bp(busy ? t('bo.dc.f.envoiEnCours') : t('bo.dc.f.envoyer'), { act: 'dcEnvoyer', dis: busy || hl })]);
    return { titre: t('bo.dc.f.titreAjout'), corps: corps, busy: busy };
  }
  function iso(s) { var m = /^(\d{2})\/(\d{2})\/(\d{4})$/.exec(s || ''); return m ? m[3] + '-' + m[2] + '-' + m[1] : ''; }
  function dateValide(s) { var v = iso(s); if (!v) return false; var x = new Date(v + 'T00:00:00Z'); return !isNaN(x) && x.toISOString().slice(0, 10) === v; }
  window.DC_DATE = dateValide;

  E.dc_ajout = ecran(function (c, d) { return avecVolet(c, d, formulaire(c, d, false)); });
  E.dc_envoi = ecran(function (c, d) { return avecVolet(c, d, formulaire(c, d, true)); });

  function echec(cleTitre, cleTexte, boutons, classe, icone) {
    return ecran(function (c, d) {
      var f = d.form || {};
      return avecVolet(c, d, {
        titre: t('bo.dc.f.titreAjout'),
        corps: msg(classe || 'fsb-msg-av', icone || 'alerte', t(cleTitre), t(cleTexte), 'alert') +
          '<dl class="fsb-recap"><div><dt>' + t('bo.dc.colPiece') + '</dt><dd>' + t('bo.dc.type.' + (f.type || 'DRIVING_LICENSE')) + '</dd></div><div><dt>' + t('bo.dc.f.fichier') + '</dt><dd>' + esc((f.fichier || {}).nom || 'permis-pape-demo.pdf') + '</dd></div></dl>' +
          actions(boutons(c))
      });
    });
  }
  E.dc_interrompu = echec('bo.dc.f.interrompuTitre', 'bo.dc.f.interrompuTexte', function (c) { return [bs(t('bo.dc.f.annuler'), { go: 'dc-liste' }), bp(t('bo.dc.f.recommencer'), { go: 'dc-envoi', dis: !c.online })]; }, 'fsb-msg-av', 'horsreseau');
  E.dc_nonconfirme = echec('bo.dc.f.nonConfirmeTitre', 'bo.dc.f.nonConfirmeTexte', function (c) { return [bs(t('bo.dc.f.actualiser'), { go: 'dc-liste' }), bp(t('bo.dc.f.reessayerEnvoi'), { go: 'dc-envoi', dis: !c.online })]; });
  E.dc_serveur = echec('bo.dc.f.serveurTitre', 'bo.dc.f.serveurTexte', function (c) { return [bs(t('bo.dc.f.actualiser'), { go: 'dc-liste' }), bp(t('bo.dc.f.reessayerEnvoi'), { go: 'dc-envoi' })]; }, 'fsb-msg-er');
  E.dc_envoi_403 = echec('bo.dc.refusTitre', 'bo.dc.f.refusTexte', function () { return [bs(t('bo.dc.accueil'), { toast: t('bo.fs.toastAccueil') })]; }, 'fsb-msg-av', 'cadenas');

  /* ---------- Consultation ---------- */
  function cible(d) { return piece(d.piece || 'DRIVING_LICENSE', d) || piece('DRIVING_LICENSE', { ajoute: d.ajoute, envoye: d.envoye }); }
  function laPiece(d) {
    var p = cible(d);
    if (d.ancienne) p = { type: 'DRIVING_LICENSE', remplacee: true, num: 'DEMO-PERMIS-0042', emis: '10/01/2022', exp: ANCIEN.exp, fmt: 'PDF', taille: '412 Ko', ajout: '15/12/2026', heure: '10:14' };
    return p;
  }
  function fiche(p, d) {
    var l = [[t('bo.dc.v.etat'), badge(p, d)]];
    if (p.num) l.push([t('bo.dc.v.numero'), esc(p.num)]);
    if (p.emis) l.push([t('bo.dc.v.delivrance'), p.emis]);
    if (p.exp) l.push([t('bo.dc.v.expiration'), p.exp]);
    l.push([t('bo.dc.v.fichier'), p.fmt + ' · ' + p.taille], [t('bo.dc.v.ajout'), p.ajout + ' · ' + p.heure], [t('bo.dc.v.auteur'), AUTEUR]);
    return '<dl class="fsb-recap">' + l.map(function (x) { return '<div><dt>' + x[0] + '</dt><dd>' + x[1] + '</dd></div>'; }).join('') + '</dl>';
  }
  function telecharge() { return msg('dcb-msg-tele', 'valide', t('bo.dc.v.telecharge'), t('bo.dc.v.copie'), 'status'); }

  E.dc_voir = ecran(function (c, d) {
    var p = laPiece(d), hl = !c.online;
    return avecVolet(c, d, {
      titre: t('bo.dc.type.' + p.type),
      corps: fiche(p, d) + (d.telecharge ? telecharge() : '') + (hl ? msg('fsb-msg-av', 'horsreseau', t('bo.dc.horsReseauTitre'), t('bo.dc.v.horsReseau'), 'status') : '') +
        '<div class="dcb-pile">' + bp(t('bo.dc.v.voir'), { go: 'dc-fichier', dis: hl }) + bs(t('bo.dc.v.telecharger'), { act: 'dcTelecharger', dis: hl }) + '</div>' +
        '<p class="fsb-aide">' + t('bo.dc.v.voirNote') + '</p>' +
        actions((p.remplacee ? [] : [bs(t('bo.dc.modifier'), { go: 'dc-modifier' })]).concat([bs(t('bo.dc.supprimer'), { go: 'dc-supprimer' })]))
    });
  });

  /* Document fictif dessiné : aucune vraie pièce, aucune photo de personne */
  function apercu(p) {
    return '<svg class="dcb-apercu" viewBox="0 0 520 330" role="img" aria-label="' + t('bo.dc.v.apercuAlt') + '">' +
      '<rect x="1" y="1" width="518" height="328" rx="16" fill="#FFFFFF" stroke="#8A8A84" stroke-width="2"/>' +
      '<rect x="28" y="72" width="128" height="160" rx="8" fill="#E2E4DB"/><circle cx="92" cy="128" r="28" fill="#8A8A84"/><path d="M48 218c6-34 24-50 44-50s38 16 44 50z" fill="#8A8A84"/>' +
      '<text x="28" y="44" font-size="22" font-weight="800" fill="#141414">' + t('bo.dc.type.' + p.type) + '</text>' +
      '<text x="184" y="106" font-size="18" font-weight="700" fill="#141414">' + NOM + '</text>' +
      (p.num ? '<text x="184" y="140" font-size="16" fill="#2E302B">' + esc(p.num) + '</text>' : '') +
      (p.exp ? '<text x="184" y="170" font-size="16" fill="#2E302B">' + t('bo.dc.v.expiration') + ' ' + p.exp + '</text>' : '') +
      '<text x="260" y="286" font-size="28" font-weight="800" text-anchor="middle" fill="#5A5D55" letter-spacing="4">' + t('bo.dc.v.specimen') + '</text></svg>';
  }
  function voletFichier(c, d, corps) {
    var p = laPiece(d), hl = !c.online;
    return avecVolet(c, d, {
      titre: t('bo.dc.type.' + p.type), large: true,
      corps: (hl ? msg('fsb-msg-av', 'horsreseau', t('bo.dc.horsReseauTitre'), t('bo.dc.v.horsReseau'), 'status') : '') + corps + (d.telecharge ? telecharge() : '') +
        actions([bs(t('bo.dc.v.retourFiche'), { go: 'dc-voir' }), bp(t('bo.dc.v.telecharger'), { act: 'dcTelecharger', dis: hl })])
    });
  }
  E.dc_fichier = ecran(function (c, d) { return voletFichier(c, d, '<div class="dcb-cadre">' + apercu(laPiece(d)) + '</div>'); });
  E.dc_fichier_charge = ecran(function (c, d) { return voletFichier(c, d, '<p class="fsb-attente" role="status"><span class="fsb-spin" aria-hidden="true"></span>' + t('bo.dc.v.lecture') + '</p>'); });
  E.dc_fichier_echec = ecran(function (c, d) { return voletFichier(c, d, msg('fsb-msg-er', 'alerte', t('bo.dc.v.echecTitre'), t('bo.dc.v.echecTexte'), 'alert') + bs(t('bo.dc.reessayer'), { go: 'dc-fichier' })); });

  /* ---------- Modification ---------- */
  function modification(c, d, echoue) {
    var p = cible(d), hl = !c.online;
    var m = d.mod || { num: echoue ? 'DEMO-PERMIS-0170' : p.num || '', emis: p.emis || '', exp: p.exp || '' };
    var change = m.num !== (p.num || '') || m.emis !== (p.emis || '') || m.exp !== (p.exp || '');
    var errExp = d.modErr === 'exp' ? t('bo.dc.f.errExpiration') : d.modErr === 'date' ? t('bo.dc.f.errDate') : '';
    var permis = p.type === 'DRIVING_LICENSE';
    var corps = (echoue ? msg('fsb-msg-av', 'alerte', t('bo.dc.m.echecTitre'), t('bo.dc.m.echecTexte'), 'alert') : '') +
      (hl ? msg('fsb-msg-av', 'horsreseau', t('bo.dc.horsReseauTitre'), t('bo.dc.m.horsReseau'), 'status') : '') +
      '<div class="fsb-msg fsb-msg-in"><span class="fsb-ico">' + ic('info', 22) + '</span><div><p>' + t('bo.dc.m.fichierNote') + '</p></div></div>' +
      (p.type === 'PHOTO' ? '' : champ('dc-mnum', 'bo.dc.f.numero', 'bo.dc.f.facultatif', m.num, 'data-dcm="num" maxlength="50"', '') +
        champ('dc-memis', 'bo.dc.f.delivrance', 'bo.dc.f.facultatif', m.emis, 'data-dcm="emis" inputmode="numeric"', t('bo.dc.f.formatDate')) +
        champ('dc-mexp', 'bo.dc.f.expiration', permis ? 'bo.dc.f.obligatoire' : 'bo.dc.f.facultatif', m.exp, 'data-dcm="exp" inputmode="numeric"' + (permis ? ' aria-required="true"' : ''), t('bo.dc.f.formatDate'), errExp)) +
      (!change && !echoue ? '<p class="fsb-aide" data-dcm-raison>' + t('bo.dc.m.aucunChangement') + '</p>' : '') +
      actions([bs(t('bo.dc.f.annuler'), { go: 'dc-liste' }), bp(echoue ? t('bo.dc.reessayer') : t('bo.dc.m.enregistrer'), { act: 'dcEnregistrer', dis: hl || (!change && !echoue), extra: ' data-dcm-ok' })]);
    return avecVolet(c, d, { titre: t('bo.dc.m.titre'), corps: corps });
  }
  E.dc_modifier = ecran(function (c, d) { return modification(c, d, false); });
  E.dc_modifier_echec = ecran(function (c, d) { return modification(c, d, true); });

  /* ---------- Suppression ---------- */
  function suppression(c, d, etat) {
    var p = laPiece(d), hl = !c.online, busy = etat === 'envoi';
    var corps = '';
    if (etat === 'deja') {
      corps = msg('fsb-msg-av', 'info', t('bo.dc.s.dejaTitre'), t('bo.dc.s.dejaTexte'), 'alert') + actions([bp(t('bo.dc.f.actualiser'), { go: 'dc-supprimee' })]);
    } else {
      if (etat === 'nonconfirme') corps += msg('fsb-msg-av', 'alerte', t('bo.dc.s.echecTitre'), t('bo.dc.s.echecTexte'), 'alert');
      if (etat === 'serveur') corps += msg('fsb-msg-er', 'alerte', t('bo.dc.s.echecTitre'), t('bo.dc.s.serveurTexte'), 'alert');
      if (hl) corps += msg('fsb-msg-av', 'horsreseau', t('bo.dc.horsReseauTitre'), t('bo.dc.s.horsReseau'), 'status');
      corps += '<p class="fsb-confirm">' + t('bo.dc.type.' + p.type) + '</p>' + fiche(p, d) +
        '<p class="fsb-texte"><b>' + t('bo.dc.s.definitif') + '</b> ' + t('bo.dc.s.journal') + '</p>' +
        (busy ? '<p class="fsb-attente" role="status"><span class="fsb-spin" aria-hidden="true"></span>' + t('bo.dc.s.enCours') + '</p>' : '') +
        actions([etat === 'nonconfirme' || etat === 'serveur' ? bs(t('bo.dc.f.actualiser'), { go: 'dc-liste' }) : bs(t('bo.dc.s.annuler'), { go: 'dc-liste', dis: busy }),
          bouton('dcb-b-noir', busy ? t('bo.dc.s.enCours') : (etat ? t('bo.dc.s.reessayer') : t('bo.dc.s.confirmer')), { go: 'dc-suppr-envoi', dis: busy || hl })]);
    }
    return avecVolet(c, d, { titre: t('bo.dc.s.titre'), corps: corps, busy: busy });
  }
  E.dc_supprimer = ecran(function (c, d) { return suppression(c, d, ''); });
  E.dc_suppr_envoi = ecran(function (c, d) { return suppression(c, d, 'envoi'); });
  E.dc_suppr_nonconfirme = ecran(function (c, d) { return suppression(c, d, 'nonconfirme'); });
  E.dc_suppr_serveur = ecran(function (c, d) { return suppression(c, d, 'serveur'); });
  E.dc_suppr_deja = ecran(function (c, d) { return suppression(c, d, 'deja'); });
})();
