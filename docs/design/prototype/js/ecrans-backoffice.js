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
    var compte = o.compte || ['OD', 'Opérateur démo'];
    var menu = MENU.filter(function (m) { return m[3] !== 'gestion' || voitCaisse(role); }).map(function (m) {
      var badge = (o.badges || {})[m[0]];
      return '<li><button type="button" class="' + (m[0] === (o.actif || 'flotte') ? 'on' : '') + '"' + (o.liens && o.liens[m[0]] ? ' data-go="' + o.liens[m[0]] + '"' : ' data-toast="Écran non prototypé à ce stade"') + '>' +
        ic(m[1], 22) + '<span>' + m[2] + '</span>' + (badge ? '<em class="' + (badge.rouge ? 'rouge' : '') + '">' + badge.n + '</em>' : '') + '</button></li>';
    }).join('');
    var tete = o.reel
      ? '<header class="bo-tete sa-compte"><span class="avatar petit">' + compte[0] + '</span><div><b>' + compte[1] + '</b><span>' + role + '</span></div><button type="button" class="btn btn-s bo-btn" data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '">' + c.t('bo.sa.deconnexion') + '</button></header>'
      : null;
    return '<div class="bo' + (o.reel ? ' bo-reel' : '') + '">' +
      '<aside class="bo-menu"><div class="bo-marque"><span class="bo-plaque"><img src="../logo/vectoriel/logo-fidju-sans-slogan.svg" alt="FIDJU" width="166" height="40"></span><small>Exploitation · Ziguinchor</small></div>' +
      '<ul>' + menu + '</ul>' +
      '<div class="bo-user"><span class="avatar petit">' + (o.initiales || 'OD') + '</span><div><b>' + (o.nom || 'Opérateur démo') + '</b><small>' + role + '</small></div></div></aside>' +
      '<main class="bo-main">' + (tete || '<header class="bo-tete"><div><h1>' + o.titre + '</h1><span>' + (o.sousTitre || 'Jeudi 23 octobre 2026 · 10:24 · Ziguinchor') + '</span></div>' +
      '<div class="bo-tete-d">' + (o.enDirect !== false ? '<span class="direct"><span class="direct-pt"></span>En direct</span>' : '') +
      (o.boutonCreer !== false ? '<button type="button" class="btn btn-p bo-btn" ' + (o.creer ? 'data-go="' + o.creer + '"' : 'data-toast="' + ui.esc(o.toastCreer || 'Disponible dans le parcours 2') + '"') + '>' + ic('plus', 22) + 'Créer une course pour un client</button>' : '') +
      '</div></header>') +
      (o.bandeau || '') +
      '<div class="bo-contenu">' + o.contenu + '</div></main>' +
      (o.tiroir ? '<div class="bo-voile"></div><section class="bo-tiroir">' + o.tiroir + '</section>' : '') +
      '</div>';
  }

  /* Gabarit du back-office, repris par les écrans ajoutés dans un fichier à part (parcours 11) */
  window.BO_CADRE = cadre;

  var TONS = { course: 'noir', dispo: 'vert', silence: 'gris', hors: 'gris', alerte: 'rouge', vers: 'jaune' };
  function vehicule(c, v) {
    return '<li class="veh' + (v.mis ? ' mis' : '') + '"><span class="veh-n">' + v.n + '</span><div class="veh-c"><b>' + c.t('bo.flotte.tricycle', { n: v.n }) + ' <span class="badge ' + TONS[v.etat] + '">' + c.t('bo.flotte.etat.' + v.etat) + '</span></b><span>' + v.qui + '</span>' +
      (v.info ? '<small>' + v.info + '</small>' : '') + '</div>' + (v.action || '') + '</li>';
  }

  /* Flotte du pilote : huit tricycles, 01 à 08 (ADR 0061, qui remplace les trois de l'ADR 0002). Chauffeurs, lieux et heures fictifs.
     Chaque écran part de cette situation et ne décrit que ce qui change : surcharge(n) → champs à remplacer. */
  var FLOTTE = [
    { n: '01', qui: 'Lamine DÉMO', etat: 'course', x: 560, y: 640, id: 'C-DEMO-1023', vers: 'Lyndiane', arrivee: '10:31', lieu: 'Santhiaba', depuis: '07:02' },
    { n: '02', qui: 'Modou DÉMO', etat: 'dispo', x: 470, y: 487, id: 'C-DEMO-1024', vers: 'Boucotte', arrivee: '10:33', lieu: 'Boucotte', depuis: '07:04' },
    { n: '03', qui: 'Pape DÉMO', etat: 'silence', x: 690, y: 256, lieu: 'Escale', vu: '10:18', age: '6 min', depuis: '07:01' },
    { n: '04', qui: 'Ibou DÉMO', etat: 'course', x: 302, y: 612, id: 'C-DEMO-1019', vers: 'Néma', arrivee: '10:29', lieu: 'Néma', depuis: '07:03' },
    { n: '05', qui: 'Fatou DÉMO', etat: 'dispo', x: 320, y: 400, id: 'C-DEMO-1020', vers: 'Santhiaba', arrivee: '10:35', lieu: 'Santhiaba', depuis: '07:05' },
    { n: '06', qui: 'Sékou DÉMO', etat: 'course', x: 620, y: 300, id: 'C-DEMO-1021', vers: 'Tilène', arrivee: '10:27', lieu: 'Colobane', depuis: '07:00' },
    { n: '07', qui: 'Ablaye DÉMO', etat: 'dispo', x: 700, y: 455, id: 'C-DEMO-1026', vers: 'Kandé', arrivee: '10:36', lieu: 'Tilène', depuis: '07:08' },
    { n: '08', qui: 'Bakary DÉMO', etat: 'dispo', x: 690, y: 560, id: 'C-DEMO-1027', vers: 'Goumel', arrivee: '10:38', lieu: 'Kandé', depuis: '07:06' }
  ];
  function detail(c, v) {
    if (v.etat === 'course') return c.t('bo.flotte.enCourse', { id: v.id, lieu: v.vers, heure: v.arrivee });
    if (v.etat === 'silence') return c.t('bo.flotte.silence', { heure: v.vu || '10:18', age: v.age || '6 min', lieu: v.lieu });
    return c.t('bo.flotte.dispo', { lieu: v.lieu, heure: v.depuis });
  }
  function flottePilote(c, surcharge, premier) {
    var tous = FLOTTE.map(function (base) {
      var v = {}, k, plus = (surcharge && surcharge(base)) || {};
      for (k in base) v[k] = base[k];
      for (k in plus) v[k] = plus[k];
      if (v.info === undefined) v.info = detail(c, v);
      if (v.etat === 'silence' && v.action === undefined) v.action = '<button type="button" class="btn btn-s bo-mini" data-toast="Appel de la tablette ou du chauffeur (fictif)">' + ic('telephone', 18) + 'Appeler</button>';
      return v;
    });
    var liste = premier ? tous.filter(function (v) { return v.n === premier; }).concat(tous.filter(function (v) { return v.n !== premier; })) : tous;
    return {
      vehicules: liste,
      tricycles: tous.filter(function (v) { return !v.sansMarqueur; }).map(function (v) {
        return { x: v.x, y: v.y, n: v.n, etat: v.etat, fantome: v.etat === 'silence', halo: v.halo, label: v.label };
      })
    };
  }
  /* Aucun tricycle n'accepte : tous ceux qui répondent sont en course, la tablette 03 reste silencieuse */
  function toutOccupe(v) {
    if (v.n === '03') return null;
    return v.n === '02' ? { etat: 'course', x: 545, y: 430 } : { etat: 'course' };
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
    var parc = o.parc || flottePilote(c);
    var vehs = parc.vehicules;
    var tri = o.tricycles || parc.tricycles;
    var carteHtml = carte({ w: 612, h: o.bandeau ? 400 : 476, vue: o.vue || [130, 150, 790, 614], tricycles: tri, reperes: o.reperes || ['marche', 'gare<', 'hopital'], trajets: o.trajets || [], depart: o.depart, arrivee: o.arrivee, extra: o.extra });
    /* Comme dans le back-office livré, les demandes sans chauffeur sont en tête de colonne, au-dessus des huit véhicules */
    var contenu = '<div class="bo-rangee"><section class="bo-carte">' + carteHtml + legende() + (o.surCarte || '') + '</section>' +
      '<div class="bo-col">' +
      (o.colHaut !== undefined ? o.colHaut : sansChauffeur(o.sc)) +
      '<section class="bo-carte-bloc"><div class="bloc-tete"><h2>' + c.t('bo.flotte.vehicules') + '</h2><span class="compte">' + vehs.length + '</span></div><ul class="vehs serre">' + vehs.map(function (v) { return vehicule(c, v); }).join('') + '</ul></section>' +
      '</div></div>' + (o.bas !== undefined ? o.bas : (o.bandeau || !voitCaisse(o.role) ? '' : remises(c, d)));
    return cadre(c, {
      titre: o.titre || 'Flotte en direct', contenu: contenu, boutonCreer: o.creer !== null, tiroir: o.tiroir, bandeau: o.bandeau, actif: o.actif, creer: o.creer,
      role: o.role, nom: o.nom, initiales: o.initiales, badges: o.badges, sousTitre: o.sousTitre, liens: o.liens
    });
  }

  E.bo_flotte = function (c, d) { return flotte(c, d, { creer: 'bo-creer' }); };

  /* Parcours 2 — création d'une course pour un client qui appelle (L1-RID-02) */
  function volet(c, d, inconnu) {
    var fermer = inconnu ? 'bo-courses-inconnu' : 'bo-flotte';
    var tiroir = '<div class="tiroir-tete"><div><h2>Nouvelle course pour un client</h2><small>Le client n\'a pas l\'application : il reçoit les étapes par SMS</small></div><button type="button" class="fermer" data-go="' + fermer + '" aria-label="Fermer">' + ic('fermer', 22) + '</button></div>' +
      '<div class="tiroir-corps">' +
      '<label class="lbl" for="tel">Téléphone du client</label><label class="champ champ-bo">' + ic('telephone', 20) + '<input id="tel" type="tel" value="77 000 00 12"></label>' +
      '<label class="lbl" for="dep">Départ</label><label class="champ champ-bo">' + ic('repere', 20) + '<input id="dep" type="text" value="Gare routière"></label>' +
      '<p class="aide-champ">Repère proposé : Gare routière (Kandé) · précision donnée par le client : « devant l\'entrée principale »</p>' +
      '<label class="lbl" for="arr">Destination</label><label class="champ champ-bo">' + ic('drapeau', 20) + '<input id="arr" type="text" value="Hôpital régional"></label>' +
      '<div class="tarif-bo"><div><small>Tarif unique en vigueur</small><b>' + f(500) + '</b></div><span>Prix annoncé au client avant validation · quel que soit le trajet (ADR 0007)</span></div>' +
      '<label class="lbl">Paiement</label><div class="choix-bo"><span class="on">' + ic('especes', 20) + 'Espèces au chauffeur</span><span class="off">' + ic('mobile', 20) + 'Wave · à confirmer</span></div>' +
      '<p class="aide-champ">Proposition L1-PAY-02 : espèces seulement pour une course saisie par l\'opérateur au lot 1. À confirmer par le product owner.</p>' +
      (inconnu ? '<p class="msg msg-attention" role="alert">' + ic('info', 18) + '<span>' + c.t('bo.courses.erreurReseau') + '</span></p>' : '') +
      '</div><div class="tiroir-pied"><button type="button" class="btn btn-s bo-btn" data-go="' + fermer + '">Annuler</button><button type="button" class="btn btn-p bo-btn" data-go="bo-course-recherche">Créer la course · ' + f(500) + '</button></div>';
    return flotte(c, d, { tiroir: tiroir, creer: 'bo-creer', depart: { p: W.gare }, arrivee: { p: W.hopital }, trajets: [{ p: 'gareHopital', tirets: true }] });
  }
  E.bo_creer = function (c, d) { return volet(c, d, false); };
  E.bo_creer_inconnu = function (c, d) { return volet(c, d, true); };

  /* « Courses », où l'opérateur arrive après la création depuis la flotte (L1-RID-02, comme dans le back-office livré).
     Textes repris mot pour mot de backoffice/src/app/i18n/fr.json, sauf le message d'issue inconnue (proposition 65). */
  function courses(c, d, o) {
    var nouvelle = { le: '23/10/2026 · 10:24', statut: 'recherche', origine: 'operateur', de: 'Gare routière', vers: 'Hôpital régional', tel: '+221 77 000 00 12' };
    var lignes = [
      { le: '23/10/2026 · 09:20', statut: 'payee', origine: 'app', de: 'Boucotte', vers: 'Marché Saint-Maur', nom: 'Awa DÉMO', tel: '+221 77 000 00 01', chauffeur: 'Modou DÉMO', plaque: 'DEMO-ZG-02', parc: '02', du: 400 },
      { le: '23/10/2026 · 08:47', statut: 'payee', origine: 'app', de: 'Escale', vers: 'Gare routière', nom: 'Client DÉMO', tel: '+221 77 000 00 02', chauffeur: 'Modou DÉMO', plaque: 'DEMO-ZG-02', parc: '02' },
      { le: '23/10/2026 · 07:31', statut: 'payee', origine: 'helee', de: 'Lyndiane', vers: 'Port', chauffeur: 'Modou DÉMO', plaque: 'DEMO-ZG-02', parc: '02' }
    ];
    if (o.enTete) lignes.unshift(nouvelle);
    var tr = lignes.map(function (l) {
      var cherche = l.statut === 'recherche';
      return '<tr' + (cherche ? ' class="nouv"' : '') + '><th scope="row"><u>' + l.le + '</u></th>' +
        '<td><span class="badge ' + (cherche ? 'gris' : 'vert') + '">' + c.t('bo.courses.statut.' + l.statut) + '</span>' +
        (cherche ? '<button type="button" class="bo-lien" data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '">' + c.t('bo.courses.annuler') + '</button>' : '') + '</td>' +
        '<td><span class="badge gris">' + c.t('bo.courses.origine.' + l.origine) + '</span></td>' +
        '<td>' + l.de + '<small class="sous">→ ' + l.vers + '</small></td>' +
        '<td>' + (l.tel ? (l.nom ? '<b>' + l.nom + '</b><small class="sous">' + l.tel + '</small>' : l.tel) : '—') + '</td>' +
        '<td>' + (l.chauffeur ? '<b>' + l.chauffeur + '</b><small class="sous">' + l.plaque + ' · ' + c.t('bo.courses.parc', { n: l.parc }) + '</small>' : c.t('bo.courses.nonAttribuee')) + '</td>' +
        '<td class="num"><b>' + f(500) + '</b>' + (l.du ? '<small class="sous">' + c.t('bo.courses.du', { montant: f(l.du) }) + '</small>' : '') + '</td></tr>';
    }).join('');
    var message = o.inconnu
      ? '<div class="bo-notice attention" role="status"><div>' + ic('info', 22) + '<p><b>' + c.t('bo.courses.inconnuTitre') + '</b> ' + c.t('bo.courses.inconnuTexte') + '</p></div><span class="bo-proposition">' + c.t('proto.propositionPO') + '</span></div>'
      : '<div class="bo-notice ok" role="status">' + c.t('bo.courses.creee') + '</div>';
    var contenu = '<div class="bo-intro"><p>' + c.t('bo.courses.intro') + '</p><p><span class="badge vert">' + c.t('bo.courses.direct') + '</span> ' + c.t('bo.courses.directTexte') + '</p></div>' +
      '<div class="bo-onglets"><span class="on">' + c.t('bo.courses.toutes') + '</span><span>' + c.t('bo.courses.nonPayees') + '</span></div>' + message +
      '<section class="bo-carte-bloc"><div class="bloc-tete"><h2>' + c.t('bo.courses.liste') + '</h2><small>' + c.t('bo.courses.lue', { n: lignes.length, le: '23/10/2026 · 10:24' }) + '</small>' +
      '<button type="button" class="btn btn-s bo-mini bo-actualiser" data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '">' + c.t('bo.courses.actualiser') + '</button></div>' +
      '<table class="bo-table"><thead><tr>' + ['creeeLe', 'statutCol', 'origineCol', 'trajet', 'client', 'chauffeurCol'].map(function (k) { return '<th scope="col">' + c.t('bo.courses.col.' + k) + '</th>'; }).join('') +
      '<th scope="col" class="num">' + c.t('bo.courses.col.prix') + '</th></tr></thead><tbody>' + tr + '</tbody></table></section>';
    return cadre(c, { titre: c.t('bo.courses.titre'), actif: 'courses', liens: { flotte: 'bo-flotte' }, toastCreer: c.t('proto.nonPrototype'), contenu: contenu });
  }
  E.bo_courses_creee = function (c, d) { return courses(c, d, { enTete: true }); };
  E.bo_courses_inconnu = function (c, d) { return courses(c, d, { inconnu: true }); };
  E.bo_courses_inconnu_presente = function (c, d) { return courses(c, d, { inconnu: true, enTete: true }); };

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
  function tiroirCourse(c, etat, d) {
    var r = ui.course(d || {}, 'C-DEMO-1025');
    var du = r ? r.du : 500, paye = r && r.recu != null ? r.recu : du;
    /* Course payée en deux parts (ADR 0081, décision 2) : Wave déclaré par le chauffeur + espèces ; le total est la somme des parts */
    var pw = r && r.partWave ? r.partWave : 0, deux = pw > 0, total = deux ? pw + paye : paye;
    var tl = [['DEMANDEE', '10:24 · créée par Opérateur démo', 'fait'], ['RECHERCHE', '10:24 · proposée au tricycle 02', 'fait']];
    var smsL = [];
    if (etat === 'dispatch') tl = [['DEMANDEE', '10:24 · créée par Opérateur démo', 'fait'], ['RECHERCHE', '10:24 · aucun tricycle n\'a accepté', 'fait'], ['DISPATCH_OPERATEUR', '10:26 · attribuée à la main au tricycle 02', 'fait']];
    if (etat === 'acceptee' || etat === 'payee' || etat === 'dispatch') {
      tl.push(['ACCEPTEE', '10:26 · Tricycle 02 · Modou DÉMO', etat === 'acceptee' || etat === 'dispatch' ? 'cours' : 'fait']);
      smsL.push(['10:26', 'FIDJU : votre tricycle 02 arrive dans 6 min à Gare routière. Chauffeur : Modou. Prix : 500 FCFA, à payer en espèces.']);
    }
    if (etat === 'payee') {
      tl.push(['SUR_PLACE', '10:32', 'fait'], ['EN_COURSE', '10:33', 'fait'], ['TERMINEE', '10:41', 'fait'], ['PAYEE', '10:42 · ' + (deux ? c.t('bo.course.payeeDeux', { w: f(pw), e: f(paye), t: f(total) }) + (total !== du ? c.t('bo.course.surDus', { du: f(du) }) : '') : 'espèces · ' + (paye !== du ? f(paye) + ' encaissés sur ' + f(du) + ' dus, motif enregistré' : f(paye))), 'cours']);
      smsL.push(['10:32', 'FIDJU : votre tricycle 02 est arrivé.']);
      /* Reçu par SMS au contenu minimal (issue #31) : numéro de reçu, date, montant et mode, sans trajet */
      if (!deux) smsL.push(['10:42', 'FIDJU : reçu C-DEMO-1025, ' + f(paye) + ' payés en espèces le 23/10/2026 à 10:42. Merci.']);
    }
    var titre = { acceptee: 'Tricycle 02 en route', dispatch: 'Tricycle 02 en route', payee: 'Course payée' }[etat];
    return '<div class="tiroir-tete"><div><h2>Course C-DEMO-1025 <span class="badge gris">Opérateur</span></h2><small>Gare routière → Hôpital régional · client 77 000 00 12</small></div><button type="button" class="fermer" data-go="bo-flotte" aria-label="Fermer">' + ic('fermer', 22) + '</button></div>' +
      '<div class="tiroir-corps"><div class="etat-course ' + (etat === 'payee' ? 'ok' : '') + '">' + ic(etat === 'payee' ? 'valide' : 'tricycle', 26) + '<b>' + titre + '</b><span>' + f(etat === 'payee' ? total : du) + ' · ' + (deux ? c.t('bo.course.modeDeux') : 'espèces') + '</span></div>' +
      timeline(tl) + (smsL.length ? sms(smsL) : '<p class="aide-champ">Le client recevra un SMS à l\'acceptation et à l\'arrivée du tricycle.</p>') +
      (deux ? '<p class="aide-champ">' + c.t('bo.course.recuDeux') + '</p>' : '') + '</div>' +
      '<div class="tiroir-pied">' + (etat === 'payee' ? '<button type="button" class="btn btn-p bo-btn" data-go="fin">Fermer la course</button>' :
        '<button type="button" class="btn btn-s bo-btn" data-toast="L\'annulation informe le client par SMS (non prototypé)">Annuler et informer le client</button>') + '</div>';
  }
  E.bo_course_acceptee = function (c, d) {
    return flotte(c, d, {
      tiroir: tiroirCourse(c, d.viaDispatch ? 'dispatch' : 'acceptee'), creer: 'bo-creer', depart: { p: W.gare }, arrivee: { p: W.hopital }, trajets: [{ p: 'approcheGare' }],
      parc: flottePilote(c, function (v) { return v.n === '02' ? { etat: 'course', x: 720, y: 560, info: c.t('bo.flotte.enCourse', { id: 'C-DEMO-1025', lieu: 'Hôpital régional', heure: '10:41' }) } : null; })
    });
  };
  E.bo_course_payee = function (c, d) {
    return flotte(c, d, { tiroir: tiroirCourse(c, 'payee', d), creer: 'bo-creer', arrivee: { p: W.hopital }, parc: flottePilote(c, function (v) { return v.n === '02' ? { x: 410, y: 258, lieu: 'Santhiaba' } : null; }) });
  };

  /* Parcours 3 — la course hélée apparaît en direct (L1-RID-03) */
  E.bo_helee = function (c, d) {
    return flotte(c, d, {
      creer: null, sousTitre: 'Jeudi 23 octobre 2026 · 10:13 · Ziguinchor',
      parc: flottePilote(c, function (v) {
        if (v.n === '02') return { etat: 'course', x: 560, y: 690, label: 'Course hélée', info: 'Course hélée C-DEMO-1030 · démarrée à 10:12 · Lyndiane · 500 FCFA', mis: true };
        if (v.n === '01') return { etat: 'dispo', x: 560, y: 300, lieu: 'Escale' };
        if (v.n === '03') return { vu: '10:05', age: '8 min' };
        return null;
      }, '02'),
      trajets: [{ p: 'helee' }], depart: { p: [560, 640] }
    });
  };

  /* Aucun chauffeur : DISPATCH_OPERATEUR (L1-DSP-02) */
  E.bo_sans_chauffeur = function (c, d) {
    return flotte(c, d, {
      creer: 'bo-creer', sc: { demande: true, mis: true }, depart: { p: W.gare }, arrivee: { p: W.hopital },
      parc: flottePilote(c, toutOccupe),
      bandeau: '<div class="bo-bandeau jaune">' + ic('attente', 22) + '<b>1 demande sans chauffeur</b><span>Aucun tricycle n\'a accepté la course C-DEMO-1025. Attribuez-la à la main, rappelez le client ou annulez en l\'informant.</span></div>'
    });
  };
  E.bo_attribuer = function (c, d) {
    var tiroir = '<div class="tiroir-tete"><div><h2>Attribuer la course C-DEMO-1025</h2><small>Gare routière → Hôpital régional · ' + f(500) + ' · espèces</small></div><button type="button" class="fermer" data-go="bo-sans-chauffeur" aria-label="Fermer">' + ic('fermer', 22) + '</button></div>' +
      '<div class="tiroir-corps"><p class="aide-champ">Seuls les tricycles en service sur un véhicule actif sont proposés. Un tricycle en course peut être choisi pour la course suivante.</p>' +
      '<ul class="choix-veh">' +
      '<li><button type="button" class="on" data-act="noop">' + '<span class="veh-n">02</span><div><b>Tricycle 02 · Modou DÉMO</b><span>En course · libre vers 10:33 · puis 6 min jusqu\'au client</span></div><span class="coche">' + ic('valide', 16) + '</span></button></li>' +
      '<li><button type="button" data-toast="Tricycle 01 : libre vers 10:31, plus loin du client">' + '<span class="veh-n">01</span><div><b>Tricycle 01 · Lamine DÉMO</b><span>En course · libre vers 10:31 · puis 12 min jusqu\'au client</span></div></button></li>' +
      FLOTTE.slice(3).map(function (v) {
        return '<li><button type="button" data-toast="' + ui.esc(c.t('bo.attribuer.libreVersToast', { n: v.n, heure: v.arrivee })) + '"><span class="veh-n">' + v.n + '</span><div><b>' + c.t('bo.flotte.tricycle', { n: v.n }) + ' · ' + v.qui + '</b><span>' + c.t('bo.attribuer.libreVers', { heure: v.arrivee }) + '</span></div></button></li>';
      }).join('') +
      '<li><button type="button" disabled><span class="veh-n">03</span><div><b>Tricycle 03 · Pape DÉMO</b><span>Tablette silencieuse : attribution impossible</span></div></button></li></ul>' +
      '<label class="lbl" for="msgc">Message au client (SMS)</label><label class="champ champ-bo zone"><textarea id="msgc" rows="3">FIDJU : un tricycle va venir vous chercher à Gare routière vers 10:39. Nous vous prévenons à son arrivée.</textarea></label></div>' +
      '<div class="tiroir-pied"><button type="button" class="btn btn-s bo-btn" data-go="bo-sans-chauffeur">Annuler</button><button type="button" class="btn btn-p bo-btn" data-act="viaDispatch" data-go="' + (d.apresAttrib || 'c-offre') + '">Attribuer au tricycle 02</button></div>';
    return flotte(c, d, {
      tiroir: tiroir, sc: { demande: true }, depart: { p: W.gare }, arrivee: { p: W.hopital },
      parc: flottePilote(c, toutOccupe)
    });
  };

  /* Parcours 6 — alerte de sécurité reçue par l'opérateur (L1-SAF-01, issue #771) : bandeau compact au-dessus de la carte.
     L'écran reprend la géométrie du back-office livré (menu 264 px, barre du compte, introduction et mode, carte de
     clamp(440px, hauteur - 320px, 720px), colonne de 336 px) pour montrer ce qui reste visible sans défiler.
     Libellés du bandeau : ceux du back-office livré (clés bo.sa.*, copiées de fr.json). Données fictives. */
  var ALERTES = {
    a1: { n: '02', heure: '10:33:12', age: { minutes: 0, s: 40 }, chauffeur: 'Modou DÉMO', passager: 'Awa DÉMO', position: '10:33:10', x: 500, y: 535 },
    a3: { n: '07', heure: '10:29:48', age: { minutes: 4 }, chauffeur: 'Ablaye DÉMO', passager: 'Moussa DÉMO', parChauffeur: true, position: null, sms: '10:32:30' },
    a2: { n: '05', heure: '10:26:05', age: { minutes: 7 }, chauffeur: 'Fatou DÉMO', passager: 'Binta DÉMO', parChauffeur: true, position: '10:26:02', x: 320, y: 400,
      accuse: '10:27:30', commentaire: 'Chauffeur rappelé, la course continue. Exemple fictif.' },
    a4: { n: '04', heure: '10:14:20', age: { minutes: 19 }, chauffeur: 'Ibou DÉMO', passager: 'Ndèye DÉMO', position: '10:14:18', x: 302, y: 612, accuse: '10:15:02' },
    a5: { n: '01', heure: '10:11:40', age: { minutes: 22 }, chauffeur: 'Lamine DÉMO', passager: 'Coumba DÉMO', position: '10:11:38', x: 612, y: 372, sms: '10:14:00', accuse: '10:14:45' },
    a6: { n: '03', heure: '10:09:15', age: { minutes: 24 }, chauffeur: 'Pape DÉMO', passager: 'Sény DÉMO', position: '10:09:12', x: 668, y: 560, sms: '10:12:00' },
    a7: { n: '06', heure: '10:06:30', age: { minutes: 27 }, chauffeur: 'Khady DÉMO', passager: 'Yaya DÉMO', parChauffeur: true, position: '10:06:28', x: 430, y: 300, sms: '10:09:00' },
    a8: { n: '08', heure: '10:02:10', age: { minutes: 31 }, chauffeur: 'Sékou DÉMO', passager: 'Astou DÉMO', position: null, sms: '10:04:30' }
  };
  /* Ordre : de la plus récente à la plus ancienne. Au-delà de trois alertes, les alertes à accuser sont groupées
     en tête (jamais dans une zone qui défile), les accusées suivent ; chaque groupe garde cet ordre. */
  var CAS = { une: ['a1'], deux: ['a1', 'a2'], trois: ['a1', 'a3', 'a2'], quatre: ['a1', 'a3', 'a2', 'a4'],
    cinq: ['a1', 'a2', 'a4', 'a5', 'a6'], cinqAccuser: ['a1', 'a3', 'a2', 'a6', 'a7', 'a8'], aucune: [] };

  /* Alerte de sécurité gardée sur le téléphone (HELD_SAFETY_ALERT, ADR 0093, contrat 3.29.0 ; issue #783, proposition 69).
     Champs de l'alerte seulement : driver, vehicle (ou null), nombre gardé, heldSince (ou null), heldExpiresAt,
     heldSafetyOutcome. Ni contenu, ni course, ni position, ni passager. Données fictives. */
  var GARDEES = {
    g1: { chauffeur: 'Modou DÉMO', n: '02', nb: 1, depuis: '27/12/2026 · 09:12', fin: '30/12/2026 · 09:12' },
    g1b: { chauffeur: 'Modou DÉMO', n: '02', nb: 1, depuis: '24/12/2026 · 09:10', fin: '27/12/2026 · 09:10', depassee: true },
    g2: { chauffeur: 'Pape DÉMO', n: '03', nb: 1, depuis: '24/12/2026 · 08:05', fin: '27/12/2026 · 08:05', issue: 'EXPIRED_ON_PHONE' },
    g3: { chauffeur: 'Pape DÉMO', n: '03', nb: 2, depuis: '26/12/2026 · 17:40', fin: '29/12/2026 · 17:40', issue: 'NO_LONGER_HELD' },
    g4: { chauffeur: 'Ibou DÉMO', n: null, nb: 1, depuis: null, fin: null }
  };
  var ROLES = {
    operateur: ['OD', 'Opérateur démo', OPERATEUR], gestionnaire: ['GD', 'Gestionnaire démo', 'Gestionnaire de flotte'],
    support: ['SD', 'Support démo', 'Support'], admin: ['AD', 'Administrateur démo', 'Administrateur']
  };
  var peutAccuser = function (d) { return d.sgRole !== 'support'; };

  /* Ordre reçu du serveur (la plus récente d'abord) ; une alerte perdue dont l'accusé est donné quitte le bandeau */
  function gardees(d) {
    return (d.sg || []).map(function (id) {
      var a = {}, k; for (k in GARDEES[id]) a[k] = GARDEES[id][k];
      a.id = id; a.gardee = true; a.plaque = a.n ? 'DEMO-ZG-' + a.n : null;
      a.accuse = d.sgAck && d.sgAck[id];
      a.aAccuser = !a.accuse;
      return a;
    }).filter(function (a) { return !(a.issue && a.accuse); });
  }

  function carteGardee(c, d, a) {
    var plaque = a.plaque || c.t('bo.sg.vehiculeInconnu');
    var badge = a.issue ? c.t('bo.sg.issue.' + a.issue) : c.t(a.accuse ? 'bo.sg.priseEnCharge' : 'bo.sg.aPrendre');
    var dates = c.t('bo.sg.ancienne', { at: a.depuis || c.t('bo.sg.heureInconnue') }) + ' · ' +
      (a.depassee ? c.t('bo.sg.depassee', { at: a.fin }) : c.t(a.issue ? 'bo.sg.echeance' : 'bo.sg.suppression', { at: a.fin || c.t('bo.sg.heureInconnue') }));
    var droite = '';
    if (a.accuse) droite = '<p class="sg-ack">' + c.t('bo.sg.priseA', { at: a.accuse }) + '<br>' + ROLES[d.sgRole || 'operateur'][2] + '</p>';
    else if (peutAccuser(d)) {
      var cle = a.issue ? 'bo.sg.accuser' : 'bo.sg.prendre';
      droite = '<button type="button" class="sa-btn sg-btn" data-act="saAccuser" data-v="' + a.id + '" aria-label="' + ui.esc(c.t(cle + 'Aria', { plate: plaque, at: a.depuis || c.t('bo.sg.heureInconnue') })) + '">' + c.t(cle) + '</button>';
    }
    return '<li class="sa-carte sg ' + (a.accuse ? 'sg-pec' : 'sg-ouverte') + '" tabindex="-1" data-alerte="' + a.id + '" aria-label="' + ui.esc(c.t('bo.sg.cardLabel', { plate: plaque })) + '">' +
      '<div class="sa-qui"><p>' + ic('telephone', 18) + '<b>' + c.t('bo.sg.titre') + '</b><span class="sa-statut">' + badge + '</span></p>' +
      '<p class="sa-heure">' + a.chauffeur + ' · ' + plaque + (a.n ? ' · ' + c.t('bo.sa.fleetNumber', { n: a.n }) : '') + ' · ' + (a.nb === 1 ? c.t('bo.sg.nbUne') : c.t('bo.sg.nbPlusieurs', { n: a.nb })) + '</p>' +
      '<p class="sa-heure">' + dates + '</p></div>' + droite + '</li>';
  }

  function alertes(d) {
    return CAS[d.saCas || 'une'].map(function (id) {
      var a = {}; for (var k in ALERTES[id]) a[k] = ALERTES[id][k];
      a.id = id; a.plaque = 'DEMO-ZG-' + a.n;
      if (id === 'a1') { a.parChauffeur = !!d.alerteChauffeur; if (d.alerteAck) a.accuse = '10:33:58'; }
      else if (d.saAcc && d.saAcc[id]) a.accuse = '10:33:58';
      a.aAccuser = !a.accuse;
      return a;
    });
  }

  function carteAlerte(c, d, a) {
    if (a.gardee) return carteGardee(c, d, a);
    var v = { plate: a.plaque };
    var ouvert = d.saOuvert === a.id;
    var age = a.age.s ? c.t('bo.sa.age.secondes', { s: a.age.s }) : c.t('bo.sa.age.minutes', { m: a.age.minutes });
    var qui = a.parChauffeur ? c.t('bo.sa.role.chauffeur') + ' · ' + a.chauffeur : c.t('bo.sa.role.passager') + ' · ' + a.passager;
    var det = '<div class="sa-det" id="sa-det-' + a.id + '"' + (ouvert ? '' : ' hidden') + '>' +
      '<dl class="sa-pers"><div><dt>' + c.t('bo.sa.raisedBy') + '</dt><dd>' + qui + '</dd></div><div><dt>' + c.t('bo.sa.passenger') + '</dt><dd>' + a.passager + '</dd></div><div><dt>' + c.t('bo.sa.driver') + '</dt><dd>' + a.chauffeur + '</dd></div></dl>' +
      (a.position ? '<p class="sa-pos">' + c.t('bo.sa.positionAt', { at: a.position }) + '</p>' : '') +
      (a.accuse ? '<p class="sa-fort">' + c.t('bo.sa.ackAtBy', { at: a.accuse, role: c.t('bo.sa.role.operateur') }) + '</p>' : '') +
      (a.accuse && a.commentaire ? '<div class="sa-comm"><p>' + c.t('bo.sa.ackComment') + '</p><p>' + a.commentaire + '</p></div>' : '') +
      '</div>';
    var btn = function (cle, act, label, extra) {
      return '<button type="button" class="sa-btn" data-act="' + act + '" data-v="' + a.id + '" aria-label="' + ui.esc(c.t(label, v)) + '"' + (extra || '') + '>' + c.t(cle) + '</button>';
    };
    return '<li class="sa-carte ' + (a.aAccuser ? 'aaccuser' : 'accusee') + (d.saSel === a.id ? ' choisie' : '') + (ouvert ? ' ouverte' : '') + '" tabindex="-1" data-alerte="' + a.id + '" aria-label="' + ui.esc(c.t('bo.sa.cardLabel', v)) + '">' +
      '<div class="sa-qui"><p><b>' + a.plaque + '</b><span class="sa-num">' + c.t('bo.sa.fleetNumber', { n: a.n }) + '</span><span class="sa-statut">' + c.t(a.aAccuser ? 'bo.sa.status.OPEN' : 'bo.sa.status.ACKNOWLEDGED') + '</span></p>' +
      '<p class="sa-heure">' + c.t('bo.sa.since', { at: a.heure }) + ' ' + c.t(a.parChauffeur ? 'bo.sa.par.chauffeur' : 'bo.sa.par.passager') + '</p>' +
      '<p class="sa-heure">' + age + (a.sms ? ' · <span class="sa-sms">' + c.t('bo.sa.escalatedAt', { at: a.sms }) + '</span>' : '') + '</p></div>' +
      '<button type="button" class="sa-btn sa-plier" data-act="saDetail" data-v="' + a.id + '" aria-expanded="' + ouvert + '" aria-controls="sa-det-' + a.id + '" aria-label="' + ui.esc(c.t('bo.sa.detailsLabel', v)) + '">' + c.t('bo.sa.details') + ic('bas', 18) + '</button>' +
      det +
      '<div class="sa-actions">' +
      (a.aAccuser && peutAccuser(d) ? btn('bo.sa.acknowledge', 'saAccuser', 'bo.sa.acknowledgeLabel') : '<span></span>') +
      (a.position ? btn('bo.sa.locate', 'saLocaliser', 'bo.sa.locateLabel', ' aria-pressed="' + (d.saSel === a.id) + '"') : '<span class="sa-sanspos">' + c.t('bo.sa.noPosition') + '</span>') +
      '<button type="button" class="sa-btn" data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '" aria-label="' + ui.esc(c.t('bo.sa.rideLabel', v)) + '">' + c.t('bo.sa.ride') + '</button>' +
      '</div></li>';
  }

  /* Répartition des lignes du bandeau. Jusqu'à trois alertes : une seule liste, rien ne défile. Au-delà : toutes les
     alertes à accuser sont affichées ; les accusées occupent ce qui reste des trois lignes (une au moins) et défilent. */
  function repartition(liste) {
    if (liste.length <= 3) return { fixes: liste, defilantes: [], visibles: 0, lignes: liste.length };
    var fixes = liste.filter(function (a) { return a.aAccuser; });
    var defilantes = liste.filter(function (a) { return !a.aAccuser; });
    var visibles = defilantes.length ? Math.min(defilantes.length, Math.max(1, 3 - fixes.length)) : 0;
    return { fixes: fixes, defilantes: defilantes, visibles: visibles, lignes: fixes.length + visibles };
  }
  /* Proposition 69 : à accuser ou non, une alerte gardée ne passe jamais au-dessus d'une alerte réelle du même groupe
     (jusqu'à trois lignes : après toutes les alertes réelles). liste reçoit les réelles puis les gardées. */

  /* Hauteur des premières lignes de la liste qui défile : 64 px, 68 px pour une alerte gardée, 6 px d'écart */
  function hauteur(lignes) { return lignes.reduce(function (h, a) { return h + (a.gardee ? 68 : 64) + 6; }, -6); }

  function bandeauAlertes(c, d, liste) {
    var n = liste.filter(function (a) { return a.aAccuser && !a.gardee; }).length;
    var g = liste.filter(function (a) { return a.aAccuser && a.gardee; }).length;
    /* Alertes réelles et alertes gardées sont comptées à part (proposition 69) */
    var parts = [];
    if (n) parts.push(n === 1 ? c.t('bo.sa.summaryOne') : c.t('bo.sa.summaryMany', { count: n }));
    if (g) parts.push(g === 1 ? c.t('bo.sg.resumeUne') : c.t('bo.sg.resumePlusieurs', { n: g }));
    /* Proposition 70 : plus rien n'attend un geste. La phrase « Toutes… accusé de réception » ne vaut que sans alerte gardée ;
       une alerte gardée prise en charge n'est pas accusée, elle est comptée pour ce qu'elle est. */
    var pec = liste.filter(function (a) { return !a.aAccuser && a.gardee; }).length;
    if (!parts.length && pec) {
      var acc = liste.length - pec;
      if (acc) parts.push(acc === 1 ? c.t('bo.sa.summaryAccOne') : c.t('bo.sa.summaryAccMany', { count: acc }));
      parts.push(pec === 1 ? c.t('bo.sg.resumePecUne') : c.t('bo.sg.resumePecPlusieurs', { n: pec }));
    }
    var resume = parts.length ? parts.join(' · ') : c.t('bo.sa.summaryNone');
    var r = repartition(liste);
    var ul = function (classe, items, style) {
      return items.length ? '<ul class="sa-liste' + classe + '"' + (style || '') + '>' + items.map(function (a) { return carteAlerte(c, d, a); }).join('') + '</ul>' : '';
    };
    return '<section class="sa" aria-labelledby="sa-titre"><div class="sa-tete"><h2 id="sa-titre" tabindex="-1">' + c.t('bo.sa.title') + '</h2><p>' + resume + '</p>' +
      (r.defilantes.length > r.visibles ? '<p class="sa-defiler">' + c.t('bo.sa.scroll', { n: liste.length }) + '</p>' : '') + '</div>' +
      ul('', r.fixes) + ul(' bornee', r.defilantes, ' style="--sa-vis:' + r.visibles + ';--sa-h:' + hauteur(r.defilantes.slice(0, r.visibles)) + 'px"') +
      (d.sgRecue ? '<p class="sg-recue">' + ic('valide', 18) + '<span>' + c.t('bo.sg.recue', { plate: 'DEMO-ZG-02' }) + '</span></p>' : '') + '</section>';
  }
  /* Bandeau des seules alertes gardées, repris sur la page du gestionnaire (parcours 9) */
  window.SABANDEAU = function (c, d) { var l = gardees(d); return l.length ? bandeauAlertes(c, d, l) : ''; };
  /* Volet ouvert depuis ce bandeau (d.saVolet) : celui du parcours 6, posé sur la page du gestionnaire ; null s'il est fermé */
  window.SAVOLET = function (c, d) {
    var a = gardees(d).filter(function (x) { return x.id === d.saVolet; })[0];
    return a ? '<section class="bo-tiroir" role="dialog" aria-modal="true">' + voletAccuse(c, a) + '</section>' : null;
  };

  /* Volet commun d'accusé de réception, tel que livré (AlertAcknowledgementForm) */
  function voletAccuse(c, a) {
    var titre = c.t('bo.sa.ackTitle'), sous, intro = c.t('bo.sa.ackIntro'), action = c.t('bo.sa.acknowledge');
    if (a.gardee) {
      var plaque = a.plaque || c.t('bo.sg.vehiculeInconnu');
      titre = c.t(a.issue ? 'bo.sg.volet.titreAccuser' : 'bo.sg.volet.titrePrendre');
      sous = c.t('bo.sg.volet.sous', { plate: plaque, nom: a.chauffeur });
      intro = c.t(a.issue ? 'bo.sg.volet.introPerdue' : 'bo.sg.volet.introEnCours');
      action = c.t(a.issue ? 'bo.sg.accuser' : 'bo.sg.prendre');
    } else sous = c.t('bo.sa.ackSubtitle', { plate: a.plaque, at: a.heure });
    return '<div class="tiroir-tete"><div><h2>' + titre + '</h2><small>' + sous + '</small></div>' +
      '<button type="button" class="fermer" data-act="saFermer" aria-label="' + c.t('bo.sa.fermer') + '">' + ic('fermer', 22) + '</button></div>' +
      '<div class="tiroir-corps"><p>' + intro + '</p><label class="lbl" for="sa-comm">' + c.t('bo.sa.comment') + '</label><label class="champ champ-bo zone"><textarea id="sa-comm" rows="3" aria-describedby="sa-comm-aide"></textarea></label>' +
      '<p class="aide" id="sa-comm-aide">' + c.t('bo.sa.commentHelp') + '</p><p class="aide">' + c.t('bo.sa.count') + '</p>' +
      '<p class="aide">' + c.t('bo.sa.medicalHelp') + '</p></div>' +
      '<div class="tiroir-pied"><button type="button" class="btn btn-s bo-btn" data-act="saFermer">' + c.t('bo.sa.annuler') + '</button>' +
      '<button type="button" class="btn btn-p bo-btn" data-act="saEnvoyer" data-v="' + a.id + '">' + action + '</button></div>';
  }

  E.bo_alerte = function (c, d) {
    var liste = alertes(d), tout = liste.concat(gardees(d));
    var parc = flottePilote(c, function (v) {
      var a = liste.filter(function (x) { return x.n === v.n; })[0];
      if (!a) return null;
      var s = { etat: 'alerte', qui: a.chauffeur, info: c.t('bo.sa.since', { at: a.heure }) };
      if (a.id === 'a1') { s.x = a.x; s.y = a.y; s.halo = !d.saSel; s.label = c.t('bo.sa.mapLabel'); s.mis = true; }
      else if (a.position) { s.x = a.x; s.y = a.y; }
      else s.sansMarqueur = true;
      if (d.saSel === a.id) { s.halo = true; s.label = c.t('bo.sa.mapLabel'); }
      return s;
    }, '02');
    var choisie = liste.filter(function (a) { return a.id === d.saSel; })[0];
    /* Tant qu'un bandeau est affiché, la carte prend la hauteur restante de la fenêtre (240 px au moins). Hauteur du
       bandeau replié : 39 px et 70 px par ligne affichée ; déplier une alerte ne redimensionne pas la carte. */
    var hBandeau = tout.length ? 39 + 70 * repartition(tout).lignes + (d.sgRecue ? 40 : 0) : 0;
    var carteHtml = carte({ w: 580, h: Math.max(240, 490 - hBandeau), vue: choisie ? [choisie.x - 372, choisie.y - 307, 744, 614] : [130, 150, 744, 614], tricycles: parc.tricycles, reperes: ['marche', 'gare<', 'hopital'] });
    var zoom = '<div class="sa-zoom"><button type="button" aria-label="' + c.t('bo.sa.zoomIn') + '" data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '">+</button><button type="button" aria-label="' + c.t('bo.sa.zoomOut') + '" data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '">−</button></div>';
    var volet = d.saVolet ? tout.filter(function (a) { return a.id === d.saVolet; })[0] : null;
    var contenu = '<div class="bo-reel-page"><div class="sa-titre-page"><h1>' + c.t('bo.sa.pageTitle') + '</h1><button type="button" class="btn btn-p bo-btn" data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '">' + c.t('bo.sa.creer') + '</button></div>' +
      '<p class="sa-intro">' + c.t('bo.sa.intro') + '</p><p class="sa-mode"><span>' + c.t('bo.sa.liveLabel') + '</span> ' + c.t('bo.sa.live') + '</p>' +
      (tout.length ? bandeauAlertes(c, d, tout) : '') +
      '<div class="sa-rangee" style="--sa-h:' + hBandeau + 'px"><section class="sa-bloc-carte" aria-label="' + c.t('bo.sa.mapTitle') + '"><div class="bo-carte">' + carteHtml + zoom + '</div>' + legende() + '</section>' +
      '<div class="sa-col">' + sansChauffeur() +
      '<section class="bo-carte-bloc"><div class="bloc-tete"><h2>' + c.t('bo.flotte.vehicules') + '</h2><span class="compte">' + parc.vehicules.length + '</span></div><ul class="vehs serre">' + parc.vehicules.map(function (v) { return vehicule(c, v); }).join('') + '</ul></section></div></div></div>';
    var role = ROLES[d.sgRole || 'operateur'];
    return cadre(c, { reel: true, role: role[2], compte: role, nom: role[1], initiales: role[0], contenu: contenu, tiroir: volet ? voletAccuse(c, volet) : null });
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
  function hsParc(c, ferme) {
    return flottePilote(c, function (v) {
      if (v.n === '01') return { etat: 'dispo', x: 470, y: 487, info: c.t('bo.flotte.dispo', { lieu: 'Boucotte', heure: '15:10' }) };
      if (v.n === '02') return { etat: 'course', x: 380, y: 590, info: c.t('bo.flotte.enCourse', { id: 'C-DEMO-1031', lieu: 'Néma', heure: '19:02' }) };
      if (v.n === '03') return ferme ? { etat: 'dispo', x: 340, y: 560, info: 'Service ouvert à 19:04 · alerte fermée automatiquement', mis: true }
        : { etat: 'hors', sansMarqueur: true, qui: 'Dernier service : Pape DÉMO, 11:00 – 18:05', info: 'Hors service · position non affichée en direct', mis: true };
      var p = { depuis: '15:00' };
      if (v.n === '04') { p.etat = 'dispo'; p.x = 420; p.y = 660; p.lieu = 'Lyndiane'; }
      if (v.n === '05') { p.etat = 'dispo'; p.x = 545; p.y = 430; p.lieu = 'Colobane'; }
      if (v.n === '06') { p.etat = 'course'; p.arrivee = '19:00'; }
      if (v.n === '07') { p.etat = 'dispo'; }
      if (v.n === '08') { p.etat = 'course'; p.arrivee = '19:05'; }
      return p;
    }, '03');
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
      parc: hsParc(c, false), colHaut: blocAlertes(false),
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
      parc: hsParc(c, false), colHaut: blocAlertes(false), tiroir: tiroir,
      bas: '<section class="bo-carte-bloc note-bloc">' + ic('cadenas', 20) + '<p>Les alertes de circulation hors service et de prise de service hors planning ne sont visibles que du gestionnaire de flotte.</p></section>'
    });
  };
  E.bo_hs_ferme = function (c, d) {
    return flotte(c, d, {
      role: 'Gestionnaire de flotte', nom: 'Gestionnaire démo', initiales: 'GD', sousTitre: 'Jeudi 23 octobre 2026 · 19:05', creer: null,
      parc: hsParc(c, true), colHaut: blocAlertes(true),
      bandeau: '<div class="bo-bandeau vert">' + ic('valide', 22) + '<b>Alerte fermée automatiquement</b><span>Pape DÉMO a ouvert un service sur le tricycle 03 à 19:04 · note du gestionnaire conservée</span></div>',
      bas: '<div class="fin-bo"><button type="button" class="btn btn-p bo-btn" data-go="fin">Terminer le parcours</button></div>'
    });
  };
  E.bo_hs_nuit = function (c, d) {
    return flotte(c, d, {
      role: 'Gestionnaire de flotte', nom: 'Gestionnaire démo', initiales: 'GD', sousTitre: 'Jeudi 23 octobre 2026 · 23:40 · en dehors des heures d\'ouverture', creer: null,
      parc: flottePilote(c, function (v) {
        var services = { '01': '15:10 – 21:00', '02': '15:00 – 21:02', '03': '19:04 – 21:00' };
        return { etat: 'hors', sansMarqueur: true, qui: 'Dernier service : ' + v.qui + ', ' + (services[v.n] || '15:00 – 21:00'), info: 'Aucune position reçue en dehors des heures d\'ouverture' };
      }),
      colHaut: '<section class="bo-carte-bloc"><div class="bloc-tete"><h2>Alertes flotte</h2><span class="compte">0</span></div><p class="vide">' + ic('horloge', 20) + 'En dehors des heures d\'ouverture : les tablettes n\'envoient aucune position, aucune alerte de circulation hors service n\'est possible.</p></section>',
      bas: '<div class="fin-bo"><button type="button" class="btn btn-s bo-btn" data-go="bo-hs">' + ic('retour', 20) + 'Revenir à 18:53</button></div>'
    });
  };
})();
