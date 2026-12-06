/* FIDJU — prototype L0-05 : écrans du back-office (web, 1280 × 800).
   Le back-office est en français uniquement (ADR 0057, aucune bascule de langue). */
(function () {
  var E = window.ECRANS = window.ECRANS || {};
  var W = window.carte.W;
  var f = function (n) { return ui.fcfa(n); };

  /* Le menu « Caisse » et les remises de caisse sont réservés au gestionnaire de flotte
     et à l'administrateur (ADR 0012) : l'opérateur d'exploitation ne les voit pas. */
  var MENU = [
    ['flotte', 'carte', 'Flotte en direct'],
    ['courses', 'courses', 'Courses'],
    ['chauffeurs', 'personnes', 'Chauffeurs et services'],
    ['caisse', 'caisse', 'Caisse', 'gestion'],
    ['vehicules', 'tablette', 'Véhicules et tablettes'],
    ['tarifs', 'tarif', 'Tarifs et zones'],
    ['support', 'support', 'Support']
  ];

  var OPERATEUR = 'Opérateur d\'exploitation';
  function voitCaisse(role) { return /^(Gestionnaire de flotte|Administrateur)/.test(role || OPERATEUR); }

  function cadre(c, o) {
    var role = o.role || OPERATEUR;
    var menu = MENU.filter(function (m) { return m[3] !== 'gestion' || voitCaisse(role); }).map(function (m) {
      var badge = (o.badges || {})[m[0]];
      return '<li><button type="button" class="' + (m[0] === (o.actif || 'flotte') ? 'on' : '') + '"' + (o.liens && o.liens[m[0]] ? ' data-go="' + o.liens[m[0]] + '"' : ' data-toast="Écran non prototypé à ce stade"') + '>' +
        ic(m[1], 22) + '<span>' + m[2] + '</span>' + (badge ? '<em class="' + (badge.rouge ? 'rouge' : '') + '">' + badge.n + '</em>' : '') + '</button></li>';
    }).join('');
    return '<div class="bo">' +
      '<aside class="bo-menu"><div class="bo-marque"><span class="marque marque-jaune">FIDJU</span><small>Exploitation · Ziguinchor</small></div>' +
      '<ul>' + menu + '</ul>' +
      '<div class="bo-user"><span class="avatar petit">' + (o.initiales || 'OD') + '</span><div><b>' + (o.nom || 'Opérateur démo') + '</b><small>' + role + '</small></div></div></aside>' +
      '<main class="bo-main"><header class="bo-tete"><div><h1>' + o.titre + '</h1><span>' + (o.sousTitre || 'Jeudi 23 octobre 2026 · 10:24 · Ziguinchor') + '</span></div>' +
      '<div class="bo-tete-d">' + (o.enDirect !== false ? '<span class="direct"><span class="direct-pt"></span>En direct</span>' : '') +
      (o.boutonCreer !== false ? '<button type="button" class="btn btn-p bo-btn" ' + (o.creer ? 'data-go="' + o.creer + '"' : 'data-toast="Disponible dans le parcours 2"') + '>' + ic('plus', 22) + 'Créer une course pour un client</button>' : '') +
      '</div></header>' +
      (o.bandeau || '') +
      '<div class="bo-contenu">' + o.contenu + '</div></main>' +
      (o.tiroir ? '<div class="bo-voile"></div><section class="bo-tiroir">' + o.tiroir + '</section>' : '') +
      '</div>';
  }

  function vehicule(v) {
    var tons = { course: ['noir', 'En course'], dispo: ['vert', 'Disponible'], silence: ['gris', 'Tablette silencieuse'], hors: ['gris', 'Hors service'], alerte: ['rouge', 'Alerte de sécurité'], vers: ['jaune', 'Vers le client'] };
    var t = tons[v.etat];
    return '<li class="veh' + (v.mis ? ' mis' : '') + '"><span class="veh-n">' + v.n + '</span><div class="veh-c"><b>Tricycle ' + v.n + ' <span class="badge ' + t[0] + '">' + t[1] + '</span></b><span>' + v.qui + '</span>' +
      (v.info ? '<small>' + v.info + '</small>' : '') + '</div>' + (v.action || '') + '</li>';
  }

  function legende() {
    return '<div class="bo-legende"><span><i class="lp vert"></i>Disponible</span><span><i class="lp noir"></i>En course</span><span><i class="lp rouge"></i>Alerte</span><span><i class="lp gris"></i>Tablette silencieuse</span><span><i class="lz"></i>Zone de service</span></div>';
  }

  /* Tableau des remises : la ligne du service de Modou DÉMO est calculée à partir de ses courses */
  function remises(c, d, opts) {
    opts = opts || {};
    var t = ui.totaux(d);
    var lignes = [
      ['22/10 · 07:02 – 15:05', 'Lamine DÉMO', '01', 5, 2400, 'a'],
      ['22/10 · 15:10 – 21:00', 'Pape DÉMO', '03', 3, 1500, 'a']
    ];
    if (opts.avecModou) lignes.unshift(['23/10 · 07:04 – 15:02', 'Modou DÉMO', '02', t.nbEspeces, t.attendu, d.remiseValidee ? 'v' : 'a', true]);
    return '<section class="bo-carte-bloc"><div class="bloc-tete"><h2>Remises de caisse à valider</h2><span class="compte">' + lignes.filter(function (l) { return l[5] === 'a'; }).length + '</span>' +
      '<small>Créées par le système à la fermeture de chaque service</small></div>' +
      '<table class="bo-table"><thead><tr><th>Service</th><th>Chauffeur</th><th>Tricycle</th><th class="num">Courses en espèces</th><th class="num">Montant attendu</th><th>Statut</th><th></th></tr></thead><tbody>' +
      lignes.map(function (l) {
        return '<tr class="' + (l[6] ? 'nouv' : '') + '"><td>' + l[0] + '</td><td>' + l[1] + '</td><td>' + l[2] + '</td><td class="num">' + l[3] + '</td><td class="num"><b>' + f(l[4]) + '</b></td>' +
          '<td>' + (l[5] === 'v' ? '<span class="badge vert">Validée</span>' : '<span class="badge jaune">À valider</span>') + '</td>' +
          '<td class="num">' + (l[5] === 'a' ? '<button type="button" class="btn btn-s bo-mini" ' + (l[6] && opts.go ? 'data-go="' + opts.go + '"' : 'data-toast="Exemple : ouvrez la remise de Modou DÉMO"') + '>Ouvrir</button>' : '') + '</td></tr>';
      }).join('') + '</tbody></table></section>';
  }

  function sansChauffeur(o) {
    o = o || {};
    var corps = o.demande ? '<div class="demande' + (o.mis ? ' mis' : '') + '"><div><b>C-DEMO-1025 · Gare routière → Hôpital régional</b><span>Client : 77 000 00 12 · commandée par l\'opérateur · en attente depuis 2 min</span></div>' +
      '<div class="demande-act"><button type="button" class="btn btn-s bo-mini" data-toast="Appel au 77 000 00 12 (fictif)">' + ic('rappel', 18) + 'Rappeler</button>' +
      '<button type="button" class="btn btn-p bo-mini" data-go="' + (o.go || 'bo-attribuer') + '">Attribuer</button></div></div>'
      : '<p class="vide">' + ic('valide', 20) + 'Aucune demande en attente</p>';
    return '<section class="bo-carte-bloc"><div class="bloc-tete"><h2>Demandes sans chauffeur</h2>' + (o.demande ? '<span class="compte rouge">1</span>' : '<span class="compte">0</span>') + '</div>' + corps + '</section>';
  }

  /* Écran 5 — Flotte en direct (gabarit) */
  function flotte(c, d, o) {
    o = o || {};
    var vehs = o.vehicules || [
      { n: '01', etat: 'course', qui: 'Lamine DÉMO', info: 'C-DEMO-1023 · vers Lyndiane · arrivée 10:31' },
      { n: '02', etat: 'dispo', qui: 'Modou DÉMO', info: 'Boucotte · en service depuis 07:04' },
      { n: '03', etat: 'silence', qui: 'Pape DÉMO', info: 'Dernière position à 10:18 (il y a 6 min) · Escale', action: '<button type="button" class="btn btn-s bo-mini" data-toast="Appel de la tablette ou du chauffeur (fictif)">' + ic('telephone', 18) + 'Appeler</button>' }
    ];
    var tri = o.tricycles || [
      { x: 560, y: 640, n: '01', etat: 'course' },
      { x: 470, y: 487, n: '02', etat: 'dispo' },
      { x: 690, y: 256, n: '03', etat: 'silence', fantome: true }
    ];
    var carteHtml = carte({ w: 612, h: o.bandeau ? 400 : 476, vue: o.vue || [130, 150, 790, 614], tricycles: tri, reperes: o.reperes || ['marche', 'gare<', 'hopital'], trajets: o.trajets || [], depart: o.depart, arrivee: o.arrivee, extra: o.extra });
    var contenu = '<div class="bo-rangee"><section class="bo-carte">' + carteHtml + legende() + (o.surCarte || '') + '</section>' +
      '<div class="bo-col">' +
      (o.colHaut || '') +
      '<section class="bo-carte-bloc"><div class="bloc-tete"><h2>Véhicules</h2><span class="compte">3</span></div><ul class="vehs">' + vehs.map(vehicule).join('') + '</ul></section>' +
      (o.colBas !== undefined ? o.colBas : sansChauffeur(o.sc)) +
      '</div></div>' + (o.bas !== undefined ? o.bas : (o.bandeau || !voitCaisse(o.role) ? '' : remises(c, d)));
    return cadre(c, {
      titre: o.titre || 'Flotte en direct', contenu: contenu, boutonCreer: o.creer !== null, tiroir: o.tiroir, bandeau: o.bandeau, actif: o.actif, creer: o.creer,
      role: o.role, nom: o.nom, initiales: o.initiales, badges: o.badges, sousTitre: o.sousTitre, liens: o.liens
    });
  }

  E.bo_flotte = function (c, d) { return flotte(c, d, { creer: 'bo-creer' }); };

  /* Parcours 2 — création d'une course pour un client qui appelle (L1-RID-02) */
  E.bo_creer = function (c, d) {
    var tiroir = '<div class="tiroir-tete"><div><h2>Nouvelle course pour un client</h2><small>Le client n\'a pas l\'application : il reçoit les étapes par SMS</small></div><button type="button" class="fermer" data-go="bo-flotte" aria-label="Fermer">' + ic('fermer', 22) + '</button></div>' +
      '<div class="tiroir-corps">' +
      '<label class="lbl" for="tel">Téléphone du client</label><label class="champ champ-bo">' + ic('telephone', 20) + '<input id="tel" type="tel" value="77 000 00 12"></label>' +
      '<label class="lbl" for="dep">Départ</label><label class="champ champ-bo">' + ic('repere', 20) + '<input id="dep" type="text" value="Gare routière"></label>' +
      '<p class="aide-champ">Repère proposé : Gare routière (Kandé) · précision donnée par le client : « devant l\'entrée principale »</p>' +
      '<label class="lbl" for="arr">Destination</label><label class="champ champ-bo">' + ic('drapeau', 20) + '<input id="arr" type="text" value="Hôpital régional"></label>' +
      '<div class="tarif-bo"><div><small>Tarif unique en vigueur</small><b>' + f(500) + '</b></div><span>Prix annoncé au client avant validation · quel que soit le trajet (ADR 0007)</span></div>' +
      '<label class="lbl">Paiement</label><div class="choix-bo"><span class="on">' + ic('especes', 20) + 'Espèces au chauffeur</span><span class="off">' + ic('mobile', 20) + 'Wave · à confirmer</span></div>' +
      '<p class="aide-champ">Proposition L1-PAY-02 : espèces seulement pour une course saisie par l\'opérateur au lot 1. À confirmer par le product owner.</p>' +
      '</div><div class="tiroir-pied"><button type="button" class="btn btn-s bo-btn" data-go="bo-flotte">Annuler</button><button type="button" class="btn btn-p bo-btn" data-go="bo-course-recherche">Créer la course · ' + f(500) + '</button></div>';
    return flotte(c, d, { tiroir: tiroir, creer: 'bo-creer', depart: { p: W.gare }, arrivee: { p: W.hopital }, trajets: [{ p: 'gareHopital', tirets: true }] });
  };

  function timeline(etapes) {
    return '<ol class="bo-tl">' + etapes.map(function (e) {
      return '<li class="' + (e[2] || '') + '"><span class="tl-pt"></span><div><b>' + e[0] + '</b><small>' + e[1] + '</small></div></li>';
    }).join('') + '</ol>';
  }
  function sms(liste) {
    return '<div class="sms-liste"><h3>' + ic('sms', 18) + 'SMS envoyés au client</h3>' + liste.map(function (s) {
      return '<div class="sms"><small>' + s[0] + '</small><p>' + s[1] + '</p></div>';
    }).join('') + '</div>';
  }

  /* Détail d'une course opérateur au fil de son cycle */
  /* Montant payé : celui que le chauffeur a confirmé à l'encaissement (écart avec motif possible, L1-PAY-01) */
  function tiroirCourse(etat, d) {
    var r = ui.course(d || {}, 'C-DEMO-1025');
    var du = r ? r.du : 500, paye = r && r.recu != null ? r.recu : du;
    /* Course payée en deux parts (ADR 0081, décision 2) : Wave déclaré par le chauffeur + espèces ; le total est la somme des parts */
    var pw = r && r.partWave ? r.partWave : 0, deux = pw > 0, total = deux ? pw + paye : paye;
    var tl = [['DEMANDEE', '10:24 · créée par Opérateur démo', 'fait'], ['RECHERCHE', '10:24 · proposée au tricycle 02', etat === 'recherche' ? 'cours' : 'fait']];
    var smsL = [];
    if (etat === 'dispatch') tl = [['DEMANDEE', '10:24 · créée par Opérateur démo', 'fait'], ['RECHERCHE', '10:24 · aucun tricycle n\'a accepté', 'fait'], ['DISPATCH_OPERATEUR', '10:26 · attribuée à la main au tricycle 02', 'fait']];
    if (etat === 'acceptee' || etat === 'payee' || etat === 'dispatch') {
      tl.push(['ACCEPTEE', '10:26 · Tricycle 02 · Modou DÉMO', etat === 'acceptee' || etat === 'dispatch' ? 'cours' : 'fait']);
      smsL.push(['10:26', 'FIDJU : votre tricycle 02 arrive dans 6 min à Gare routière. Chauffeur : Modou. Prix : 500 FCFA, à payer en espèces.']);
    }
    if (etat === 'payee') {
      tl.push(['SUR_PLACE', '10:32', 'fait'], ['EN_COURSE', '10:33', 'fait'], ['TERMINEE', '10:41', 'fait'], ['PAYEE', '10:42 · ' + (deux ? 'Wave déclaré ' + f(pw) + ' + espèces ' + f(paye) + ' · total ' + f(total) + (total !== du ? ' sur ' + f(du) + ' dus, motif enregistré' : '') : 'espèces · ' + (paye !== du ? f(paye) + ' encaissés sur ' + f(du) + ' dus, motif enregistré' : f(paye))), 'cours']);
      smsL.push(['10:32', 'FIDJU : votre tricycle 02 est arrivé.']);
      /* Reçu par SMS au contenu minimal (issue #31) : numéro de reçu, date, montant et mode, sans trajet */
      if (!deux) smsL.push(['10:42', 'FIDJU : reçu C-DEMO-1025, ' + f(paye) + ' payés en espèces le 23/10/2026 à 10:42. Merci.']);
    }
    var titre = { recherche: 'Recherche d\'un tricycle…', acceptee: 'Tricycle 02 en route', dispatch: 'Tricycle 02 en route', payee: 'Course payée' }[etat];
    return '<div class="tiroir-tete"><div><h2>Course C-DEMO-1025 <span class="badge gris">Opérateur</span></h2><small>Gare routière → Hôpital régional · client 77 000 00 12</small></div><button type="button" class="fermer" data-go="bo-flotte" aria-label="Fermer">' + ic('fermer', 22) + '</button></div>' +
      '<div class="tiroir-corps"><div class="etat-course ' + (etat === 'payee' ? 'ok' : '') + '">' + (etat === 'recherche' ? ui.spinner(26) : ic(etat === 'payee' ? 'valide' : 'tricycle', 26)) + '<b>' + titre + '</b><span>' + f(etat === 'payee' ? total : du) + ' · ' + (deux ? 'Wave + espèces' : 'espèces') + '</span></div>' +
      timeline(tl) + (smsL.length ? sms(smsL) : '<p class="aide-champ">Le client recevra un SMS à l\'acceptation et à l\'arrivée du tricycle.</p>') +
      (deux ? '<p class="aide-champ">Reçu à deux parts : présentation à décider (question 7).</p>' : '') + '</div>' +
      '<div class="tiroir-pied">' + (etat === 'payee' ? '<button type="button" class="btn btn-p bo-btn" data-go="fin">Fermer la course</button>' :
        '<button type="button" class="btn btn-s bo-btn" data-toast="L\'annulation informe le client par SMS (non prototypé)">Annuler et informer le client</button>') + '</div>';
  }
  E.bo_course_recherche = function (c, d) {
    return flotte(c, d, { tiroir: tiroirCourse('recherche'), creer: 'bo-creer', depart: { p: W.gare }, arrivee: { p: W.hopital }, trajets: [{ p: 'gareHopital', tirets: true }] });
  };
  E.bo_course_acceptee = function (c, d) {
    return flotte(c, d, {
      tiroir: tiroirCourse(d.viaDispatch ? 'dispatch' : 'acceptee'), creer: 'bo-creer', depart: { p: W.gare }, arrivee: { p: W.hopital }, trajets: [{ p: 'approcheGare' }],
      tricycles: [{ x: 560, y: 640, n: '01', etat: 'course' }, { x: 720, y: 560, n: '02', etat: 'course' }, { x: 690, y: 256, n: '03', etat: 'silence', fantome: true }]
    });
  };
  E.bo_course_payee = function (c, d) {
    return flotte(c, d, { tiroir: tiroirCourse('payee', d), creer: 'bo-creer', arrivee: { p: W.hopital }, tricycles: [{ x: 560, y: 640, n: '01', etat: 'course' }, { x: 410, y: 258, n: '02', etat: 'dispo' }, { x: 690, y: 256, n: '03', etat: 'silence', fantome: true }] });
  };

  /* Parcours 3 — la course hélée apparaît en direct (L1-RID-03) */
  E.bo_helee = function (c, d) {
    return flotte(c, d, {
      creer: null, sousTitre: 'Jeudi 23 octobre 2026 · 10:13 · Ziguinchor',
      vehicules: [
        { n: '02', etat: 'course', qui: 'Modou DÉMO', info: 'Course hélée C-DEMO-1030 · démarrée à 10:12 · Lyndiane · 500 FCFA', mis: true },
        { n: '01', etat: 'dispo', qui: 'Lamine DÉMO', info: 'Escale · en service depuis 07:02' },
        { n: '03', etat: 'silence', qui: 'Pape DÉMO', info: 'Dernière position à 10:05 · Escale' }
      ],
      tricycles: [{ x: 560, y: 760, n: '02', etat: 'course', label: 'Course hélée' }, { x: 560, y: 300, n: '01', etat: 'dispo' }, { x: 690, y: 256, n: '03', etat: 'silence', fantome: true }],
      trajets: [{ p: 'helee' }], depart: { p: [560, 640] }
    });
  };

  /* Aucun chauffeur : DISPATCH_OPERATEUR (L1-DSP-02) */
  E.bo_sans_chauffeur = function (c, d) {
    return flotte(c, d, {
      creer: 'bo-creer', sc: { demande: true, mis: true }, depart: { p: W.gare }, arrivee: { p: W.hopital },
      vehicules: [
        { n: '01', etat: 'course', qui: 'Lamine DÉMO', info: 'C-DEMO-1023 · arrivée prévue 10:31' },
        { n: '02', etat: 'course', qui: 'Modou DÉMO', info: 'C-DEMO-1024 · arrivée prévue 10:33' },
        { n: '03', etat: 'silence', qui: 'Pape DÉMO', info: 'Dernière position à 10:18 · Escale' }
      ],
      tricycles: [{ x: 560, y: 640, n: '01', etat: 'course' }, { x: 545, y: 430, n: '02', etat: 'course' }, { x: 690, y: 256, n: '03', etat: 'silence', fantome: true }],
      bandeau: '<div class="bo-bandeau jaune">' + ic('attente', 22) + '<b>1 demande sans chauffeur</b><span>Aucun tricycle n\'a accepté la course C-DEMO-1025. Attribuez-la à la main, rappelez le client ou annulez en l\'informant.</span></div>'
    });
  };
  E.bo_attribuer = function (c, d) {
    var tiroir = '<div class="tiroir-tete"><div><h2>Attribuer la course C-DEMO-1025</h2><small>Gare routière → Hôpital régional · ' + f(500) + ' · espèces</small></div><button type="button" class="fermer" data-go="bo-sans-chauffeur" aria-label="Fermer">' + ic('fermer', 22) + '</button></div>' +
      '<div class="tiroir-corps"><p class="aide-champ">Seuls les tricycles en service sur un véhicule actif sont proposés. Un tricycle en course peut être choisi pour la course suivante.</p>' +
      '<ul class="choix-veh">' +
      '<li><button type="button" class="on" data-act="noop">' + '<span class="veh-n">02</span><div><b>Tricycle 02 · Modou DÉMO</b><span>En course · libre vers 10:33 · puis 6 min jusqu\'au client</span></div><span class="coche">' + ic('valide', 16) + '</span></button></li>' +
      '<li><button type="button" data-toast="Tricycle 01 : libre vers 10:31, plus loin du client">' + '<span class="veh-n">01</span><div><b>Tricycle 01 · Lamine DÉMO</b><span>En course · libre vers 10:31 · puis 12 min jusqu\'au client</span></div></button></li>' +
      '<li><button type="button" disabled><span class="veh-n">03</span><div><b>Tricycle 03 · Pape DÉMO</b><span>Tablette silencieuse : attribution impossible</span></div></button></li></ul>' +
      '<label class="lbl" for="msgc">Message au client (SMS)</label><label class="champ champ-bo zone"><textarea id="msgc" rows="3">FIDJU : un tricycle va venir vous chercher à Gare routière vers 10:39. Nous vous prévenons à son arrivée.</textarea></label></div>' +
      '<div class="tiroir-pied"><button type="button" class="btn btn-s bo-btn" data-go="bo-sans-chauffeur">Annuler</button><button type="button" class="btn btn-p bo-btn" data-act="viaDispatch" data-go="' + (d.apresAttrib || 'c-offre') + '">Attribuer au tricycle 02</button></div>';
    return flotte(c, d, {
      tiroir: tiroir, sc: { demande: true }, depart: { p: W.gare }, arrivee: { p: W.hopital },
      tricycles: [{ x: 560, y: 640, n: '01', etat: 'course' }, { x: 545, y: 430, n: '02', etat: 'course' }, { x: 690, y: 256, n: '03', etat: 'silence', fantome: true }]
    });
  };

  /* Parcours 6 — alerte de sécurité reçue par l'opérateur (L1-SAF-01) */
  E.bo_alerte = function (c, d) {
    var ack = !!d.alerteAck;
    var qui = d.alerteChauffeur ? 'le chauffeur' : 'le passager';
    var bandeau = '<div class="bo-bandeau rouge">' + ic('alerte', 24) + '<b>Alerte de sécurité · Tricycle 02</b><span>Déclenchée par ' + qui + ' à 10:33 · course C-DEMO-1024 · Boucotte, à 300 m du marché' + (ack ? ' · prise en charge par Opérateur démo à 10:33' : ' · SMS de secours à l\'équipe d\'astreinte si aucun accusé de réception sous [délai à fixer]') + '</span>' +
      (ack ? '<span class="badge blanc">Prise en charge</span>' : '<button type="button" class="btn btn-blanc bo-mini" data-act="alerteAck" data-go="bo-alerte-ack">Accuser réception</button>') + '</div>';
    var tiroir = ack ? '<div class="tiroir-tete"><div><h2>Alerte de sécurité <span class="badge rouge">En cours</span></h2><small>Course C-DEMO-1024 · Boucotte → Marché Saint-Maur</small></div></div>' +
      '<div class="tiroir-corps">' +
      '<div class="pers"><span class="avatar petit">AD</span><div><b>Passagère · Awa DÉMO</b><span>77 000 00 01 (fictif)</span></div><button type="button" class="btn btn-p bo-mini" data-toast="Appel au 77 000 00 01 (fictif)">' + ic('telephone', 18) + 'Appeler</button></div>' +
      '<div class="pers"><span class="avatar petit">MD</span><div><b>Chauffeur · Modou DÉMO</b><span>Tricycle 02 · DEMO-ZG-02</span></div><button type="button" class="btn btn-s bo-mini" data-toast="Appel de la tablette du tricycle 02 (fictif)">' + ic('telephone', 18) + 'Appeler</button></div>' +
      '<dl class="bo-dl"><div><dt>Position</dt><dd>Boucotte, à 300 m du Marché Saint-Maur · mise à jour il y a 4 s</dd></div><div><dt>Déclenchée</dt><dd>10:33 par ' + qui + ', après confirmation</dd></div><div><dt>Accusé de réception</dt><dd>10:33 · Opérateur démo</dd></div></dl>' +
      '<label class="lbl" for="noteal">Compte rendu (obligatoire pour clore)</label><label class="champ champ-bo zone"><textarea id="noteal" rows="3">Passagère rappelée : malaise léger, course poursuivie jusqu\'au marché. Exemple fictif.</textarea></label></div>' +
      '<div class="tiroir-pied"><button type="button" class="btn btn-p bo-btn" data-go="fin">Clore l\'alerte</button></div>' : null;
    return flotte(c, d, {
      bandeau: bandeau, tiroir: tiroir, creer: 'bo-creer',
      tricycles: [{ x: 560, y: 640, n: '01', etat: 'course' }, { x: 500, y: 535, n: '02', etat: 'alerte', halo: true, label: 'Alerte' }, { x: 690, y: 256, n: '03', etat: 'silence', fantome: true }],
      vehicules: [
        { n: '02', etat: 'alerte', qui: 'Modou DÉMO · passagère Awa DÉMO', info: 'Course C-DEMO-1024 · Boucotte', mis: true },
        { n: '01', etat: 'course', qui: 'Lamine DÉMO', info: 'C-DEMO-1023 · arrivée prévue 10:31' },
        { n: '03', etat: 'silence', qui: 'Pape DÉMO', info: 'Dernière position à 10:18 · Escale' }
      ]
    });
  };
  E.bo_alerte_ack = E.bo_alerte;

  /* Parcours 5 — validation de la remise de caisse par le gestionnaire (ADR 0012) */
  E.bo_caisse = function (c, d) {
    return cadre(c, {
      titre: 'Caisse', actif: 'caisse', role: 'Gestionnaire de flotte', nom: 'Gestionnaire démo', initiales: 'GD', sousTitre: 'Jeudi 23 octobre 2026 · 15:20', boutonCreer: false, enDirect: false,
      liens: { courses: 'bo-non-payees' }, badges: { caisse: { n: 3 }, courses: ui.totaux(d).nonPayees ? { n: ui.totaux(d).nonPayees, rouge: true } : null },
      contenu: '<div class="bo-onglets"><span class="on">Remises à valider</span><span>Remises validées</span><span>Écarts</span></div>' + remises(c, d, { avecModou: true, go: 'bo-remise' }),
      tiroir: null
    });
  };
  var ORIGINE = { helee: 'Hélée', app: 'App', operateur: 'Opérateur' };
  function pluriel(n, un, plusieurs) { return n + ' ' + (n > 1 ? plusieurs : un); }
  E.bo_remise = function (c, d) {
    var t = ui.totaux(d);
    var remis = d.montantRemis;
    var ecart = remis != null ? remis - t.attendu : null;
    var courses = t.especes.map(function (r) {
      var notes = [];
      if (r.promo) notes.push('Réduction ' + r.promo + ' −' + f(500 - r.du));
      if (r.recu != null && r.recu !== r.du) notes.push('Déclaré ' + f(r.recu) + ' à l\'encaissement, motif enregistré');
      return [r.id, r.h, ORIGINE[r.origine] || r.origine, r.du, notes.join(' · ')];
    });
    var tiroir = '<div class="tiroir-tete"><div><h2>Remise REM-DEMO-0042</h2><small>Modou DÉMO · Tricycle 02 · service du 23/10, 07:04 – 15:02</small></div><button type="button" class="fermer" data-go="bo-caisse" aria-label="Fermer">' + ic('fermer', 22) + '</button></div>' +
      '<div class="tiroir-corps">' +
      '<table class="bo-table compacte"><thead><tr><th>Course</th><th>Heure</th><th>Origine</th><th class="num">Montant dû</th></tr></thead><tbody>' +
      courses.map(function (r) { return '<tr><td>' + r[0] + (r[4] ? '<small class="sous">' + r[4] + '</small>' : '') + '</td><td>' + r[1] + '</td><td>' + r[2] + '</td><td class="num">' + f(r[3]) + '</td></tr>'; }).join('') +
      '</tbody><tfoot><tr><td colspan="3">Montant attendu (' + pluriel(t.nbEspeces, 'course payée', 'courses payées') + ' en espèces)</td><td class="num"><b>' + f(t.attendu) + '</b></td></tr><tr><td colspan="3">Somme déclarée par le chauffeur à l\'encaissement</td><td class="num">' + f(t.declare) + '</td></tr></tfoot></table>' +
      (t.nonPayees ? '<p class="msg msg-info">' + ic('info', 18) + '<span>' + pluriel(t.nonPayees, 'course terminée non payée', 'courses terminées non payées') + ' (' + t.impayees.map(function (r) { return r.id + ', Wave en attente'; }).join(' ; ') + ') : hors du montant attendu, ' + (t.nonPayees > 1 ? 'elles figurent' : 'elle figure') + ' dans « Courses non payées ».</span></p>' : '') +
      '<label class="lbl" for="remis">Montant remis (FCFA entiers)</label>' +
      '<div class="montant-saisie"><label class="champ champ-bo">' + ic('especes', 20) + '<input id="remis" type="text" inputmode="numeric" value="' + (remis != null ? remis : '') + '" placeholder="Saisir le montant compté"></label>' +
      '<button type="button" class="btn btn-n bo-mini" data-act="remis">Calculer l\'écart</button></div>' +
      (ecart != null ? '<div class="ecart-bo ' + (ecart === 0 ? 'ok' : 'neg') + '"><span>Écart (remis − attendu)</span><b>' + (ecart > 0 ? '+' : (ecart < 0 ? '−' : '')) + f(Math.abs(ecart)) + '</b></div>' : '') +
      (ecart ? '<label class="lbl" for="comm">Commentaire (obligatoire si l\'écart n\'est pas nul)</label><label class="champ champ-bo zone' + (d.commErreur ? ' err' : '') + '"><textarea id="comm" rows="2" placeholder="Expliquez l\'écart">' + ui.esc(d.commentaire || '') + '</textarea></label>' +
        (d.commErreur ? '<p class="msg msg-err">' + ic('info', 18) + '<span>Un écart non nul exige un commentaire avant validation.</span></p>' : '') : '') +
      '</div><div class="tiroir-pied"><button type="button" class="btn btn-s bo-btn" data-go="bo-caisse">Plus tard</button>' +
      '<button type="button" class="btn btn-p bo-btn" ' + (remis != null ? 'data-act="validerRemise"' : 'disabled') + '>Valider la remise</button></div>';
    return cadre(c, {
      titre: 'Caisse', actif: 'caisse', role: 'Gestionnaire de flotte', nom: 'Gestionnaire démo', initiales: 'GD', sousTitre: 'Jeudi 23 octobre 2026 · 15:20', boutonCreer: false, enDirect: false,
      badges: { caisse: { n: 3 } }, contenu: '<div class="bo-onglets"><span class="on">Remises à valider</span><span>Remises validées</span><span>Écarts</span></div>' + remises(c, d, { avecModou: true, go: 'bo-remise' }), tiroir: tiroir
    });
  };
  E.bo_remise_validee = function (c, d) {
    var att = ui.totaux(d).attendu;
    var remis = d.montantRemis != null ? d.montantRemis : att;
    var ecart = remis - att;
    var bandeau = '<div class="bo-bandeau vert">' + ic('valide', 22) + '<b>Remise REM-DEMO-0042 validée</b><span>15:21 · Gestionnaire démo · attendu ' + f(att) + ' · remis ' + f(remis) + ' · écart ' + (ecart > 0 ? '+' : '') + (ecart < 0 ? '−' : '') + f(Math.abs(ecart)) + (ecart ? ' · commentaire enregistré' : '') + ' · validation journalisée</span></div>';
    return cadre(c, {
      titre: 'Caisse', actif: 'caisse', role: 'Gestionnaire de flotte', nom: 'Gestionnaire démo', initiales: 'GD', sousTitre: 'Jeudi 23 octobre 2026 · 15:21', boutonCreer: false, enDirect: false,
      badges: { caisse: { n: 2 } }, bandeau: bandeau, liens: { courses: 'bo-non-payees' },
      contenu: '<div class="bo-onglets"><span class="on">Remises à valider</span><span>Remises validées</span><span>Écarts</span></div>' + remises(c, d, { avecModou: true }) +
        '<div class="fin-bo"><button type="button" class="btn btn-p bo-btn" data-go="fin">Terminer le parcours</button></div>'
    });
  };

  /* Courses non payées (ADR 0009) */
  E.bo_non_payees = function (c, d) {
    var lignes = ui.totaux(d).impayees.map(function (r) { return ['23/10 · ' + r.h, '02', 'Modou DÉMO', r.id, r.du, 'Wave', 'En attente, délai dépassé']; });
    return cadre(c, {
      titre: 'Courses non payées', actif: 'courses', role: 'Gestionnaire de flotte', nom: 'Gestionnaire démo', initiales: 'GD', sousTitre: 'Jeudi 23 octobre 2026 · 15:20', boutonCreer: false, enDirect: false,
      liens: { caisse: 'bo-caisse' }, badges: { courses: lignes.length ? { n: lignes.length, rouge: true } : null, caisse: { n: 3 } },
      contenu: '<div class="bo-onglets"><span>Toutes les courses</span><span class="on">Non payées</span></div>' +
        '<section class="bo-carte-bloc"><div class="bloc-tete"><h2>Courses terminées non payées</h2><span class="compte' + (lignes.length ? ' rouge' : '') + '">' + lignes.length + '</span><small>Statut TERMINEE · elles sortent de la liste au passage à PAYEE</small></div>' +
        '<table class="bo-table"><thead><tr><th>Date</th><th>Tricycle</th><th>Chauffeur</th><th>Course</th><th class="num">Montant dû</th><th>Mode choisi</th><th>Dernier paiement</th></tr></thead><tbody>' +
        (lignes.length ? lignes.map(function (l) { return '<tr><td>' + l[0] + '</td><td>' + l[1] + '</td><td>' + l[2] + '</td><td>' + l[3] + '</td><td class="num"><b>' + f(l[4]) + '</b></td><td>' + l[5] + '</td><td><span class="badge jaune">' + l[6] + '</span></td></tr>'; }).join('')
          : '<tr><td colspan="7"><p class="vide">' + ic('valide', 20) + 'Aucune course terminée non payée</p></td></tr>') +
        '</tbody></table></section>' +
        '<div class="fin-bo"><button type="button" class="btn btn-s bo-btn" data-go="bo-caisse">' + ic('retour', 20) + 'Retour à la caisse</button></div>'
    });
  };

  /* Parcours 7 — circulation hors service (ADR 0011), visible du gestionnaire uniquement */
  function hsVehicules(ferme) {
    return [
      { n: '01', etat: 'dispo', qui: 'Lamine DÉMO', info: 'En service depuis 15:10 · Boucotte' },
      { n: '02', etat: 'course', qui: 'Modou DÉMO', info: 'C-DEMO-1031 · vers Néma' },
      ferme ? { n: '03', etat: 'dispo', qui: 'Pape DÉMO', info: 'Service ouvert à 19:04 · alerte fermée automatiquement', mis: true }
        : { n: '03', etat: 'hors', qui: 'Dernier service : Pape DÉMO, 11:00 – 18:05', info: 'Hors service · position non affichée en direct', mis: true }
    ];
  }
  function blocAlertes(ferme) {
    return '<section class="bo-carte-bloc"><div class="bloc-tete"><h2>Alertes flotte</h2><span class="compte ' + (ferme ? '' : 'rouge') + '">' + (ferme ? 0 : 1) + '</span></div>' +
      (ferme ? '<p class="vide">' + ic('valide', 20) + 'Aucune alerte ouverte · dernière fermée à 19:04</p>'
        : '<button type="button" class="alerte-ligne" data-go="bo-hs-detail"><span class="al-ic">' + ic('alerte', 22) + '</span><div><b>Circulation hors service · Tricycle 03</b><span>18:52 · déplacement de 1,4 km depuis la fin de service (18:05)</span></div>' + ic('suivant', 20) + '</button>') +
      '</section>';
  }
  E.bo_hs = function (c, d) {
    return flotte(c, d, {
      role: 'Gestionnaire de flotte', nom: 'Gestionnaire démo', initiales: 'GD', sousTitre: 'Jeudi 23 octobre 2026 · 18:53 · heures d\'ouverture en cours', creer: null,
      vehicules: hsVehicules(false), colHaut: blocAlertes(false), colBas: '',
      tricycles: [{ x: 470, y: 487, n: '01', etat: 'dispo' }, { x: 380, y: 590, n: '02', etat: 'course' }],
      surCarte: '<div class="carte-note">' + ic('info', 18) + '<span>Tricycle 03 hors service : sa position n\'est pas affichée en direct (ADR 0011).</span></div>',
      bas: '<section class="bo-carte-bloc note-bloc">' + ic('cadenas', 20) + '<p>Les alertes de circulation hors service et de prise de service hors planning ne sont visibles que du gestionnaire de flotte.</p></section>'
    });
  };
  E.bo_hs_detail = function (c, d) {
    var extra = function (k) {
      return '<line x1="320" y1="400" x2="340" y2="560" stroke="#B42318" stroke-width="3" stroke-dasharray="6 6" vector-effect="non-scaling-stroke"/>' +
        '<circle cx="320" cy="400" r="' + 9 * k + '" fill="#FFFFFF" stroke="#141414" stroke-width="' + 3 * k + '"/>' +
        '<circle cx="340" cy="560" r="' + 11 * k + '" fill="#B42318" stroke="#FFFFFF" stroke-width="' + 3 * k + '"/>';
    };
    var tiroir = '<div class="tiroir-tete"><div><h2>Circulation hors service <span class="badge rouge">Ouverte</span></h2><small>Tricycle 03 · DEMO-ZG-03 · visible du gestionnaire uniquement</small></div><button type="button" class="fermer" data-go="bo-hs" aria-label="Fermer">' + ic('fermer', 22) + '</button></div>' +
      '<div class="tiroir-corps"><div class="mini-carte">' + carte({ w: 412, h: 220, vue: [120, 370, 420, 224], extra: extra, quartiers: true }) +
      '<div class="mini-leg"><span><i class="lp blanc"></i>Fin de service, 18:05</span><span><i class="lp rouge"></i>Dernière position, 18:52</span></div></div>' +
      '<dl class="bo-dl"><div><dt>Déplacement</dt><dd>1,4 km depuis la position de fin de service (seuil : [à fixer])</dd></div><div><dt>Dernière position</dt><dd>18:52 · Néma · précision 15 m</dd></div><div><dt>Dernier service</dt><dd>Pape DÉMO · 11:00 – 18:05 · Tricycle 03</dd></div><div><dt>Fermeture</dt><dd>Automatique à l\'ouverture d\'un service sur ce tricycle</dd></div></dl>' +
      '<label class="lbl" for="noths">Note du gestionnaire</label><label class="champ champ-bo zone"><textarea id="noths" rows="3">Chauffeur appelé à 18:55 : passage à la station de carburant. Exemple fictif.</textarea></label></div>' +
      '<div class="tiroir-pied"><button type="button" class="btn btn-s bo-btn" data-toast="Appel de Pape DÉMO, 77 000 00 03 (fictif)">' + ic('telephone', 20) + 'Appeler le chauffeur</button><button type="button" class="btn btn-p bo-btn" data-toast="Note enregistrée et journalisée">Enregistrer la note</button></div>';
    return flotte(c, d, {
      role: 'Gestionnaire de flotte', nom: 'Gestionnaire démo', initiales: 'GD', sousTitre: 'Jeudi 23 octobre 2026 · 18:55', creer: null,
      vehicules: hsVehicules(false), colHaut: blocAlertes(false), colBas: '', tiroir: tiroir,
      tricycles: [{ x: 470, y: 487, n: '01', etat: 'dispo' }, { x: 380, y: 590, n: '02', etat: 'course' }],
      bas: '<section class="bo-carte-bloc note-bloc">' + ic('cadenas', 20) + '<p>Les alertes de circulation hors service et de prise de service hors planning ne sont visibles que du gestionnaire de flotte.</p></section>'
    });
  };
  E.bo_hs_ferme = function (c, d) {
    return flotte(c, d, {
      role: 'Gestionnaire de flotte', nom: 'Gestionnaire démo', initiales: 'GD', sousTitre: 'Jeudi 23 octobre 2026 · 19:05', creer: null,
      vehicules: hsVehicules(true), colHaut: blocAlertes(true), colBas: '',
      bandeau: '<div class="bo-bandeau vert">' + ic('valide', 22) + '<b>Alerte fermée automatiquement</b><span>Pape DÉMO a ouvert un service sur le tricycle 03 à 19:04 · note du gestionnaire conservée</span></div>',
      tricycles: [{ x: 470, y: 487, n: '01', etat: 'dispo' }, { x: 380, y: 590, n: '02', etat: 'course' }, { x: 340, y: 560, n: '03', etat: 'dispo' }],
      bas: '<div class="fin-bo"><button type="button" class="btn btn-p bo-btn" data-go="fin">Terminer le parcours</button></div>'
    });
  };
  E.bo_hs_nuit = function (c, d) {
    return flotte(c, d, {
      role: 'Gestionnaire de flotte', nom: 'Gestionnaire démo', initiales: 'GD', sousTitre: 'Jeudi 23 octobre 2026 · 23:40 · en dehors des heures d\'ouverture', creer: null, colBas: '',
      vehicules: [
        { n: '01', etat: 'hors', qui: 'Dernier service : Lamine DÉMO, 15:10 – 21:00', info: 'Aucune position reçue en dehors des heures d\'ouverture' },
        { n: '02', etat: 'hors', qui: 'Dernier service : Modou DÉMO, 15:00 – 21:02', info: 'Aucune position reçue en dehors des heures d\'ouverture' },
        { n: '03', etat: 'hors', qui: 'Dernier service : Pape DÉMO, 19:04 – 21:00', info: 'Aucune position reçue en dehors des heures d\'ouverture' }
      ],
      colHaut: '<section class="bo-carte-bloc"><div class="bloc-tete"><h2>Alertes flotte</h2><span class="compte">0</span></div><p class="vide">' + ic('horloge', 20) + 'En dehors des heures d\'ouverture : les tablettes n\'envoient aucune position, aucune alerte de circulation hors service n\'est possible.</p></section>',
      tricycles: [],
      bas: '<div class="fin-bo"><button type="button" class="btn btn-s bo-btn" data-go="bo-hs">' + ic('retour', 20) + 'Revenir à 18:53</button></div>'
    });
  };
})();
