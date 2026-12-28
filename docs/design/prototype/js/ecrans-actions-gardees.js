/* FIDJU — prototype : actions gardées sur un téléphone, alerte HELD_DRIVER_ACTIONS du gestionnaire de flotte
   (issue #783, L1-DRV-01, partie 1, maquette). Panneau en tête de la colonne de droite de « Flotte en direct » du back-office réel
   (1280 × 800), son volet d'accusé de réception et ses états. Coque reprise du parcours 8 (window.FSB).
   Textes d'interface dans i18n.js (clés bo.ag.*, français seul, ADR 0057) ; restent écrits ici les données fictives et les formats.
   Contrat 3.28.0 : champs de l'alerte seulement (driver, vehicle, heldActions, heldSince, heldExpiresAt, expiredActions) ;
   jamais de montant, de course, de motif, de donnée du passager ni de position. Aucune règle métier ajoutée (proposition 68). */
(function () {
  var E = window.ECRANS = window.ECRANS || {};
  var T;
  var t = function (cle, vars) { return ui.esc(T('bo.ag.' + cle, vars)); };
  var ecran = function (fn) { return function (c, d) { T = c.t; return fn(c, d); }; };

  /* ---------- Alertes fictives. « Maintenant » : 27/12/2026 10:24, Ziguinchor. ---------- */
  var MODOU = { id: 'modou', nom: 'Modou DÉMO', plaque: 'DEMO-ZG-02', parc: '02', statut: 'OPEN',
    gardees: [['CASH_PAYMENT', 2], ['RIDE_STATUS', 3], ['SHIFT_CLOSE', 1]], depuis: '26/12/2026 · 17:40', age: ['h', 16, 44], fin: '29/12/2026 · 17:40', supprimees: [] };
  /* Signalement suivant : une fin de course et un paiement Wave déclaré de plus, l'heure de la plus ancienne ne change pas */
  var MODOU_2 = vari(MODOU, { gardees: [['CASH_PAYMENT', 3], ['RIDE_STATUS', 4], ['WAVE_QR_DECLARATION', 1], ['SHIFT_CLOSE', 1]] });
  var MODOU_PEC = vari(MODOU_2, { statut: 'ACKNOWLEDGED', ack: '10:26' });
  var MODOU_DEPASSEE = vari(MODOU, { depuis: '24/12/2026 · 09:10', age: ['j', 3], fin: '27/12/2026 · 09:10', depassee: true });
  var PAPE = { id: 'pape', nom: 'Pape DÉMO', plaque: 'DEMO-ZG-03', parc: '03', statut: 'OPEN',
    gardees: [['RIDE_STATUS', 2], ['CASH_PAYMENT', 1]], depuis: '25/12/2026 · 08:05', age: ['j', 2], fin: '28/12/2026 · 08:05',
    supprimees: [['CASH_PAYMENT', 2], ['RIDE_STATUS', 1]] };
  var PAPE_RIEN = vari(PAPE, { gardees: [], depuis: null, fin: null });
  var PAPE_ACC = vari(PAPE, { statut: 'ACKNOWLEDGED', ack: '10:27' });
  /* Nouvelle alerte après une suppression nouvelle. L'instant est le 28/12/2026 à 10:24 : la plus ancienne action gardée par PAPE (25/12 08:05)
     a atteint 72 heures le 28/12 à 08:05. Elle porte les seules suppressions nouvelles et les actions encore gardées. */
  var PAPE_NEUVE = vari(PAPE, { gardees: [['RIDE_STATUS', 1]], supprimees: [['CASH_PAYMENT', 1], ['RIDE_STATUS', 1]], depuis: '26/12/2026 · 12:30', age: ['j', 1], fin: '29/12/2026 · 12:30' });
  /* L'autre alerte, au même instant (28/12 10:24) : mêmes actions, ancienneté d'un jour */
  var MODOU_28 = vari(MODOU_2, { age: ['j', 1] });
  var SANS_VEHICULE = vari(MODOU, { plaque: null, parc: null });

  /* Alerte de sécurité parmi les actions gardées, puis supprimée (proposition 69) */
  var MODOU_SECU = vari(MODOU, { gardees: [['SAFETY_ALERT', 1], ['CASH_PAYMENT', 2], ['RIDE_STATUS', 3]], depuis: '27/12/2026 · 09:12', age: ['h', 1, 12], fin: '30/12/2026 · 09:12' });
  var PAPE_SECU = vari(PAPE, { supprimees: [['SAFETY_ALERT', 1], ['CASH_PAYMENT', 2], ['RIDE_STATUS', 1]] });

  /* L'alerte de sécurité est la seule action gardée, ou la seule supprimée (proposition 70) */
  var SEULE = vari(MODOU, { gardees: [['SAFETY_ALERT', 1]], depuis: '27/12/2026 · 09:12', age: ['h', 1, 12], fin: '30/12/2026 · 09:12' });
  var SEULES = vari(SEULE, { gardees: [['SAFETY_ALERT', 2]] });
  var SEULE_DEPASSEE = vari(SEULE, { depuis: '24/12/2026 · 09:10', age: ['j', 3], fin: '27/12/2026 · 09:10', depassee: true });
  var PERDUE_SEULE = vari(PAPE, { gardees: [], depuis: null, fin: null, supprimees: [['SAFETY_ALERT', 1]] });
  var PERDUE_ET_AUTRES = vari(PAPE, { supprimees: [['SAFETY_ALERT', 1]] });

  function vari(base, plus) { var o = {}, k; for (k in base) o[k] = base[k]; for (k in plus) o[k] = plus[k]; return o; }
  function plaque(a) { return a.plaque || T('bo.ag.vehiculeInconnu'); }

  /* Alerte de sécurité d'abord, à part des autres types (proposition 69). Le nombre n'est pas répété dans la liste. */
  var secu = function (l) { return l.filter(function (x) { return x[0] === 'SAFETY_ALERT'; })[0]; };
  var autres = function (l) { return l.filter(function (x) { return x[0] !== 'SAFETY_ALERT'; }); };
  function miseEnAvant(a) {
    var g = secu(a.gardees), s = secu(a.supprimees), bloc = function (cle, n, plus) {
      return '<div class="ag-secu"><p>' + ic('alerte', 20) + '<b>' + t('securite.' + cle) + '</b><b>' + n + '</b></p>' + plus + '</div>';
    };
    /* Sans autre type supprimé, le bloc dit lui-même ce qui s'est passé : pas de bloc « Actions supprimées » à liste vide (proposition 70) */
    var seule = s && !autres(a.supprimees).length ? '<p>' + t('securite.' + (s[1] === 1 ? 'supprimeeUne' : 'supprimeePlusieurs')) + '</p>' : '';
    return (g ? bloc('gardee', g[1], '<p>' + t('securite.bandeau') + '</p>') : '') + (s ? bloc('supprimee', s[1], seule) : '');
  }

  /* ---------- Carte d'alerte ---------- */
  function nombres(liste) {
    return '<dl class="ag-nb">' + liste.map(function (l) { return '<div><dt>' + t('type.' + l[0]) + '</dt><dd>' + l[1] + '</dd></div>'; }).join('') + '</dl>';
  }
  function age(a) { return a[0] === 'h' ? t('ilya', { h: a[1], m: a[2] }) : t('ilyaJ', { j: a[1] }); }
  function carteAlerte(a, o) {
    var suppr = a.supprimees.length > 0, acc = a.statut === 'ACKNOWLEDGED';
    /* Proposition 70 : une liste des types n'est affichée que si elle a au moins une ligne */
    var lignes = autres(a.gardees), lignesSuppr = autres(a.supprimees), nb = function (l) { return secu(l) ? secu(l)[1] : 0; };
    var secuSeule = !lignes.length && nb(a.gardees) > 0, perdueSeule = !lignesSuppr.length && nb(a.supprimees) > 0;
    var forme = function (n) { return n === 1 ? 'Une' : 'Plusieurs'; };
    var badge = acc ? '<span class="ag-badge ag-b-neutre">' + t(suppr ? 'accusee' : 'priseEnCharge') + '</span>'
      : '<span class="ag-badge ' + (suppr ? 'ag-b-fort' : 'ag-b-av') + '">' + t(suppr ? 'aAccuser' : 'aTraiter') + '</span>';
    var h = '<li class="ag-carte" data-alerte="' + a.id + '">' +
      '<div class="ag-tete">' + badge + '<div><h3>' + ui.esc(a.nom) + '</h3><span class="ag-veh">' + ui.esc(plaque(a)) + (a.parc ? ' · ' + t('parc', { n: a.parc }) : '') + '</span></div></div>' + miseEnAvant(a);
    /* Le bouton suit ce qu'il concerne : sous les suppressions s'il y en a, sinon en fin de carte */
    var bouton = '';
    if (!acc) {
      var go = o.volet && o.volet[a.id];
      bouton = '<button type="button" class="fsb-b ' + (suppr ? 'ag-b-dark' : 'fsb-b-s') + ' ag-action" ' + (go ? 'data-go="' + go + '"' : 'data-toast="' + ui.esc(T('proto.nonPrototype')) + '"') +
        ' aria-label="' + t(!suppr ? 'prendreAria' : perdueSeule ? 'securite.accuserAria' + forme(nb(a.supprimees)) : 'accuserAria', { nom: a.nom }) + '">' + t(suppr ? 'accuser' : 'prendre') + '</button>';
    }
    if (suppr) {
      h += (lignesSuppr.length ? '<div class="ag-suppr"><p class="ag-suppr-t">' + ic('alerte', 20) + '<b>' + t('supprimeesTitre') + '</b></p><p>' + t('supprimeesTexte') + '</p>' + nombres(lignesSuppr) + '</div>' : '') + bouton;
    }
    if (a.gardees.length) {
      h += (lignes.length ? '<p class="ag-sous">' + t('gardees') + '</p>' + nombres(lignes) : '') +
        '<dl class="ag-dates"><div><dt>' + t('ancienne') + '</dt><dd>' + a.depuis + '<small>' + age(a.age) + '</small></dd></div>' +
        (a.depassee ? '' : '<div class="ag-ech"><dt>' + t('echeance') + '</dt><dd>' + a.fin + '</dd></div>') + '</dl>' +
        (a.depassee ? '<div class="ag-depassee"><p>' + ic('horloge', 20) + '<b>' + t('depasseeTitre') + '</b></p><p>' + a.fin + '</p><p>' + t(secuSeule ? 'securite.depassee' + forme(nb(a.gardees)) : 'depasseeTexte') + '</p></div>'
          : '<p class="ag-consigne">' + t(secuSeule ? 'securite.consigne' + forme(nb(a.gardees)) : 'consigne') + '</p>');
    } else {
      h += '<p class="ag-rien">' + ic('info', 18) + '<span>' + t('plusRienGarde') + '</span></p>';
    }
    if (acc) {
      h += '<p class="ag-ack">' + t(suppr ? 'accuseeLigne' : 'ackLigne', { heure: a.ack }) + '</p><p class="ag-consigne">' + t('suiteAuto') + '</p>';
    } else if (!suppr) {
      h += bouton;
    }
    return h + '</li>';
  }

  /* ---------- Panneau (gestionnaire de flotte seulement) ---------- */
  function panneau(o) {
    var alertes = o.alertes || [];
    var lu = o.kind ? '' : '<p>' + (alertes.length === 0 ? t('liveNone') : alertes.length === 1 ? t('liveOne') : t('liveMany', { n: alertes.length })) + '</p>';
    if (o.relecture) lu = '<p>' + t('liveOne') + '</p><p class="ag-avert">' + t('relectureEchec') + '</p>';
    var corps;
    if (o.kind === 'chargement') corps = '<div class="ag-etat ag-etat-ligne" role="status"><span class="fsb-spin" aria-hidden="true"></span><p>' + t('chargement') + '</p></div>';
    else if (o.kind === 'erreur') corps = '<div class="ag-etat ag-etat-err" role="alert"><p>' + ic('erreur', 20) + '<span>' + t('echecLecture') + '</span></p><button type="button" class="fsb-b fsb-b-s" data-go="ag-flotte">' + t('reessayer') + '</button></div>';
    else if (!alertes.length) corps = '<div class="ag-etat"><p><b>' + t('vide') + '</b></p><p>' + t('videAide') + '</p></div>';
    else corps = '<ul class="ag-liste">' + alertes.map(function (a) { return carteAlerte(a, o); }).join('') + '</ul>';
    /* Annonce aux lecteurs d'écran : plaque seule, jamais de nom, comme les autres panneaux. La ligne visible de fermeture, qui nomme le chauffeur, n'est pas une zone annoncée */
    var annonce = o.annonce ? '<p class="fsb-cache" role="status">' + t('annonce.' + o.annonce[0], { plaque: o.annonce[1] }) + '</p>' : '';
    return '<section class="ag-bloc ag-panneau" aria-labelledby="ag-titre"><h2 id="ag-titre">' + t('titre') + '</h2><div class="ag-lu">' + lu + '</div>' +
      (o.close ? '<p class="ag-close">' + ic('valide', 20) + '<span>' + o.close + '</span></p>' : '') + annonce + corps + '</section>';
  }

  /* État du bandeau des alertes de sécurité : son accusé (d.sgAck, d.saVolet) est distinct de celui des cartes du panneau */
  function bandeau(o) { return { sg: o.sg, sgRole: o.role || 'gestionnaire', sgAck: o.d.sgAck, saVolet: o.d.saVolet }; }

  /* ---------- Page « Flotte en direct » ---------- */
  var FLOTTE = [
    ['01', 'course', 'Lamine DÉMO', 560, 640, '10:23'], ['02', 'dispo', 'Awa DÉMO', 470, 487, '10:24'], ['03', 'hors', null, 690, 256, '26/12 21:02'],
    ['04', 'course', 'Ibou DÉMO', 302, 612, '10:24'], ['05', 'dispo', 'Fatou DÉMO', 320, 400, '10:23'], ['06', 'course', 'Sékou DÉMO', 620, 300, '10:24'],
    ['07', 'dispo', 'Ablaye DÉMO', 700, 455, '10:22'], ['08', 'dispo', 'Bakary DÉMO', 690, 560, '10:24']
  ];
  var ETATS_VEH = { course: 'enCourse', dispo: 'dispo', hors: 'horsService' };
  function vehicules() {
    return '<section class="ag-bloc"><h2>' + t('vehicules') + '</h2><div class="ag-lu"><p>' + t('vehiculesLus') + '</p></div><ul class="ag-vehs">' + FLOTTE.map(function (v) {
      return '<li><button type="button" data-toast="' + ui.esc(T('proto.nonPrototype')) + '"><span class="ag-vtete"><b>DEMO-ZG-' + v[0] + ' <small>' + t('parc', { n: v[0] }) + '</small></b><span class="ag-badge ag-v-' + v[1] + '">' + t(ETATS_VEH[v[1]]) + '</span></span>' +
        '<span>' + (v[2] ? ui.esc(v[2]) : t('sansChauffeur')) + '</span><span>' + t('positionA', { at: v[5] }) + '</span></button></li>';
    }).join('') + '</ul></section>';
  }
  function legende() {
    return '<p class="ag-legende">' + [['course', T('bo.ag.enCourse')], ['dispo', T('bo.ag.dispo')], ['hors', T('bo.ag.leg.dimmed')], ['zone', T('bo.ag.leg.zone')], ['silent', T('bo.ag.leg.silent')], ['sortie', T('bo.ag.leg.zoneExit')], ['alerte', T('bo.ag.leg.safety')]]
      .map(function (l) { return '<span><i class="ag-l-' + l[0] + '" aria-hidden="true"></i>' + ui.esc(l[1]) + '</span>'; }).join('') + '</p>';
  }
  function page(o) {
    var role = o.role || 'gestionnaire';
    var map = carte({ w: 580, h: 480, vue: [130, 150, 790, 654], reperes: ['marche', 'gare<', 'hopital'],
      tricycles: FLOTTE.map(function (v) { return { x: v[3], y: v[4], n: v[0], etat: v[1], fantome: v[1] === 'hors' }; }) });
    var vide = function (titre, texte) { return '<section class="ag-bloc"><h2>' + t(titre) + '</h2><div class="ag-lu"><p>' + t('liveNone') + '</p></div><div class="ag-etat"><p>' + t(texte) + '</p></div></section>'; };
    return '<header class="fsb-entete ag-entete"><h1>' + t('titrePage') + '</h1><p>' + t('intro') + '</p><p class="ag-mode"><span class="ag-badge ag-v-dispo">' + t('modeBadge') + '</span> ' + t('mode') + '</p></header>' +
      (o.sg ? '<div class="ag-bandeau">' + window.SABANDEAU(o.c, bandeau(o)) + '</div>' : '') +
      '<div class="ag-grille"><div>' + '<div class="ag-carte-geo">' + map + '</div>' + legende() + '</div><div class="ag-col">' +
      /* Le panneau n'existe que pour FLEET_MANAGER : ni message, ni place vide pour les autres rôles */
      (role === 'gestionnaire' ? panneau(o) : '') + vide('tablettes', 'tablettesVide') + vide('zone', 'zoneVide') + vehicules() + '</div></div>';
  }

  /* ---------- Volet commun d'accusé de réception (460 px) ---------- */
  function liste(l) { return l.length ? l.map(function (x) { return t('type.' + x[0]) + ' : ' + x[1]; }).join('<br>') : t('volet.aucune'); }
  function volet(a, o) {
    var suppr = a.supprimees.length > 0;
    var titre = t(suppr ? 'volet.titreAccuser' : 'volet.titrePrendre');
    var intro = !suppr ? 'volet.introSans' : a.gardees.length ? 'volet.introSupprGarde' : 'volet.introSupprRien';
    var msg = o.perime ? '<div class="fsb-msg fsb-msg-av" role="alert">' + ic('alerte', 22) + '<div><p>' + t('volet.perime') + '</p></div></div>'
      : o.incertain ? '<div class="fsb-msg fsb-msg-av" role="alert">' + ic('alerte', 22) + '<div><p>' + t('volet.incertain') + '</p></div></div>' : '';
    var actions = o.perime ? '<button type="button" class="fsb-b fsb-b-s" data-go="' + o.ferme + '">' + t('volet.fermer') + '</button>'
      : '<button type="button" class="fsb-b fsb-b-s" data-go="' + o.annule + '">' + t('volet.annuler') + '</button><button type="button" class="fsb-b fsb-b-p" data-go="' + o.ok + '">' + t(suppr ? 'accuser' : 'prendre') + '</button>';
    return '<section class="fsb-volet" role="dialog" aria-modal="true" aria-labelledby="ag-vt">' +
      '<header class="fsb-vtete"><div><h2 id="ag-vt">' + titre + '</h2><p>' + t('volet.sous', { plaque: plaque(a), nom: a.nom }) + '</p></div>' +
      '<button type="button" class="fsb-b fsb-b-s fsb-b-petit" data-go="' + (o.annule || o.ferme) + '">' + t('volet.fermer') + '</button></header>' +
      '<div class="fsb-vcorps"><p class="fsb-texte">' + t(intro) + '</p><dl class="fsb-recap ag-recap">' +
      (suppr ? '<div><dt>' + t('volet.recapSuppr') + '</dt><dd>' + liste(a.supprimees) + '</dd></div>' : '') +
      '<div><dt>' + t('volet.recapGarde') + '</dt><dd>' + liste(a.gardees) + '</dd></div></dl>' +
      '<div class="fsb-champ"><label for="ag-comm">' + t('volet.commentaire') + ' <span class="fsb-mute">' + t('volet.facultatif') + '</span></label>' +
      '<textarea id="ag-comm" class="ag-comm" rows="4" maxlength="1000"' + (o.perime ? ' readonly' : '') + '></textarea>' +
      '<p class="fsb-aide">' + t('volet.aide') + '</p><p class="fsb-aide">' + t('volet.compte', { n: 0 }) + '</p></div>' + msg +
      '<div class="fsb-actions">' + actions + '</div></div></section>';
  }

  function vue(o) {
    /* L'alerte du volet, et les panneaux derrière lui */
    var html = window.FSB(o.c, { role: o.role, actif: 'flotte', contenu: page(o), volet: o.drawer ? volet(o.drawer[0], o.drawer[1]) : o.sg ? window.SAVOLET(o.c, bandeau(o)) : null });
    return html;
  }
  function def(nom, o) {
    E[nom] = ecran(function (c, d) {
      var x = typeof o === 'function' ? o(c) : o;
      var y = vari(x, { c: c, d: d });
      return vue(y);
    });
  }
  function close(cle, a) { return function () { return t(cle, { plaque: plaque(a), nom: a.nom }); }; }

  def('ag_flotte', { alertes: [MODOU], annonce: ['nouvelle', MODOU.plaque], volet: { modou: 'ag-volet-pec' } });
  def('ag_nombres', { alertes: [MODOU_2], annonce: ['maj', MODOU.plaque], volet: { modou: 'ag-volet-pec-2' } });
  def('ag_volet_pec', { alertes: [MODOU], drawer: [MODOU, { annule: 'ag-flotte', ok: 'ag-prise' }] });
  def('ag_volet_pec_2', { alertes: [MODOU_2], drawer: [MODOU_2, { annule: 'ag-nombres', ok: 'ag-prise' }] });
  def('ag_prise', { alertes: [MODOU_PEC] });
  def('ag_close_auto', function () { return { alertes: [], close: close('closeAuto', MODOU)(), annonce: ['close', MODOU.plaque] }; });
  def('ag_depassee', { alertes: [MODOU_DEPASSEE], volet: { modou: 'ag-volet-pec' } });
  def('ag_sans_vehicule', { alertes: [SANS_VEHICULE] });
  def('ag_supprimees', { alertes: [PAPE, MODOU_2], annonce: ['supprimees', PAPE.plaque], volet: { pape: 'ag-volet-acc', modou: 'ag-volet-pec-2' } });
  def('ag_volet_acc', { alertes: [PAPE, MODOU_2], drawer: [PAPE, { annule: 'ag-supprimees', ok: 'ag-accusee' }] });
  def('ag_volet_incertain', { alertes: [PAPE, MODOU_2], drawer: [PAPE, { annule: 'ag-supprimees', ok: 'ag-accusee', incertain: true }] });
  def('ag_volet_perime', { alertes: [PAPE_ACC, MODOU_2], drawer: [PAPE, { perime: true, ferme: 'ag-accusee' }] });
  def('ag_accusee', { alertes: [PAPE_ACC, MODOU_2], volet: { modou: 'ag-volet-pec-2' } });
  def('ag_nouvelle', { alertes: [PAPE_NEUVE, MODOU_28], annonce: ['supprimees', PAPE.plaque], volet: { pape: 'ag-volet-neuve', modou: 'ag-volet-pec-2' } });
  def('ag_volet_neuve', { alertes: [PAPE_NEUVE, MODOU_28], drawer: [PAPE_NEUVE, { annule: 'ag-nouvelle', ok: 'ag-accusee-2' }] });
  def('ag_accusee_2', { alertes: [vari(PAPE_NEUVE, { statut: 'ACKNOWLEDGED', ack: '10:26' }), MODOU_28] });
  def('ag_supprimees_rien', { alertes: [PAPE_RIEN], volet: { pape: 'ag-volet-rien' } });
  def('ag_volet_rien', { alertes: [PAPE_RIEN], drawer: [PAPE_RIEN, { annule: 'ag-supprimees-rien', ok: 'ag-close-acc' }] });
  def('ag_close_acc', function () { return { alertes: [], close: close('closeAccuse', PAPE)(), annonce: ['closeAccuse', PAPE.plaque] }; });
  def('ag_close_apres_accuse', function () { return { alertes: [MODOU_2], close: close('closeAuto', PAPE)(), annonce: ['close', PAPE.plaque], volet: { modou: 'ag-volet-pec-2' } }; });
  def('ag_securite', { alertes: [MODOU_SECU], sg: ['g1'], volet: { modou: 'ag-volet-secu' } });
  def('ag_volet_secu', { alertes: [MODOU_SECU], sg: ['g1'], drawer: [MODOU_SECU, { annule: 'ag-securite', ok: 'ag-securite-prise' }] });
  def('ag_securite_supprimee', { alertes: [PAPE_SECU], sg: ['g2'], volet: { pape: 'ag-volet-secu-acc' } });
  def('ag_volet_secu_acc', { alertes: [PAPE_SECU], sg: ['g2'], drawer: [PAPE_SECU, { annule: 'ag-securite-supprimee', ok: 'ag-securite-accusee' }] });
  /* Après confirmation dans le panneau : la carte seule change, la ligne du bandeau garde son propre état */
  def('ag_securite_prise', { alertes: [vari(MODOU_SECU, { statut: 'ACKNOWLEDGED', ack: '10:26' })], sg: ['g1'] });
  def('ag_securite_accusee', { alertes: [vari(PAPE_SECU, { statut: 'ACKNOWLEDGED', ack: '10:27' })], sg: ['g2'] });
  def('ag_seule', { alertes: [SEULE], sg: ['g1'], volet: { modou: 'ag-volet-seule' } });
  def('ag_volet_seule', { alertes: [SEULE], sg: ['g1'], drawer: [SEULE, { annule: 'ag-seule', ok: 'ag-seule-prise' }] });
  def('ag_seule_prise', { alertes: [vari(SEULE, { statut: 'ACKNOWLEDGED', ack: '10:26' })], sg: ['g1'] });
  def('ag_seules', { alertes: [SEULES], sg: ['g1'] });
  def('ag_seule_depassee', { alertes: [SEULE_DEPASSEE], sg: ['g1b'] });
  def('ag_perdue_seule', { alertes: [PERDUE_SEULE], sg: ['g2'], volet: { pape: 'ag-volet-perdue-seule' } });
  def('ag_volet_perdue_seule', { alertes: [PERDUE_SEULE], sg: ['g2'], drawer: [PERDUE_SEULE, { annule: 'ag-perdue-seule', ok: 'ag-close-perdue-seule' }] });
  def('ag_close_perdue_seule', function () { return { alertes: [], sg: ['g2'], close: close('closeAccuse', PERDUE_SEULE)(), annonce: ['closeAccuse', PERDUE_SEULE.plaque] }; });
  def('ag_perdue_autres', { alertes: [PERDUE_ET_AUTRES], sg: ['g2'] });
  def('ag_vide', { alertes: [] });
  def('ag_chargement', { kind: 'chargement' });
  def('ag_erreur', { kind: 'erreur' });
  def('ag_relecture', { alertes: [MODOU], relecture: true, volet: { modou: 'ag-volet-pec' } });
  def('ag_operateur', { role: 'operateur', alertes: [MODOU] });
  def('ag_admin', { role: 'admin', alertes: [MODOU] });
})();
