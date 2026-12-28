/* FIDJU — prototype L0-05 : écrans de l'app passager (téléphone 390 × 844).
   Tous les textes passent par c.t() (fichier i18n.js, français seul, ADR 0057). */
(function () {
  var E = window.ECRANS = window.ECRANS || {};
  var W = window.carte.W;

  var DEST = {
    marche: { p: W.marche, cle: null, nom: 'Marché Saint-Maur', zone: 'p.zone.escale', tr: 'moiMarche' },
    gare: { p: W.gare, cle: 'p.rep.gare', zone: 'p.zone.kande', tr: 'moiGare' },
    hopital: { p: W.hopital, cle: 'p.rep.hopital', zone: 'p.zone.escale', tr: 'moiHopital' },
    maison: { p: W.maison, cle: 'p.rep.maison', zone: 'p.zone.nema', tr: 'moiMaison' }
  };
  function dest(d) { return DEST[d.dest] || DEST.marche; }
  function destNom(c, d) { var x = dest(d); return x.cle ? c.t(x.cle) : x.nom; }
  /* Cadre de carte englobant un tracé, au ratio du conteneur */
  function cadre(points, w, h, marge) {
    var xs = points.map(function (p) { return p[0]; }), ys = points.map(function (p) { return p[1]; });
    var x0 = Math.min.apply(null, xs), x1 = Math.max.apply(null, xs), y0 = Math.min.apply(null, ys), y1 = Math.max.apply(null, ys);
    var vw = (x1 - x0) + marge * 2, vh = (y1 - y0) + marge * 2;
    if (vw / vh < w / h) vw = vh * w / h; else vh = vw * h / w;
    return [(x0 + x1) / 2 - vw / 2, (y0 + y1) / 2 - vh / 2, vw, vh];
  }
  E.destNom = destNom;

  /* Logo du client (docs/design/logo/vectoriel), jamais le nom en texte (CLAUDE.md, ressources du client) */
  var LOGO_P = '<span class="marque marque-logo"><img src="../logo/vectoriel/logo-fidju-sans-slogan.svg" alt="FIDJU" height="32"></span>';
  function entete(c, opts) {
    opts = opts || {};
    return '<div class="p-entete">' +
      (opts.retour ? '<button type="button" class="pastille" data-go="' + opts.retour + '">' + ic('retour', 22) + '<span>' + c.t('commun.retour') + '</span></button>'
        : LOGO_P) +
      '<span class="p-entete-d">' +
      (opts.retour ? '' : '<button type="button" class="avatar-btn" ' + (opts.compte ? 'data-go="' + opts.compte + '"' : 'data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '"') + ' aria-label="' + c.t('p.nav.compte') + '">AD</button>') +
      '</span></div>';
  }

  function recapTrajet(c, d) {
    return '<div class="trajet">' +
      '<div class="trajet-l"><span class="pt noir"></span><div><small>' + c.t('p.depart') + '</small><b>' + c.t('p.maPosition') + '</b><span>' + c.t('p.departLieu') + '</span></div></div>' +
      '<div class="trajet-l"><span class="pt vert"></span><div><small>' + c.t('p.arrivee') + '</small><b>' + destNom(c, d) + '</b><span>' + c.t(dest(d).zone) + '</span></div></div>' +
      '</div>';
  }

  function modeLib(c, d) {
    return d.paiement === 'especes' ? c.t('p.pay.especes') : (d.paiement === 'om' ? 'Orange Money' : 'Wave');
  }

  /* Écran 1 — Accueil */
  E.p_accueil = function (c, d) {
    var tri = [{ x: 650, y: 430 }, { x: 560, y: 560 }, { x: 380, y: 600 }];
    return carte({ w: 390, h: 844, vue: window.carte.centre(470, 487, 0.66, 390, 844, 175, 265), moi: {}, tricycles: tri, reperes: ['marche<'] }) +
      ui.barreTel(c, 'carte') + entete(c, { compte: d.lienCompte }) +
      '<div class="p-bandeau-dispo"><span class="point-vert"></span>' + c.t('p.accueil.dispo', { n: 3 }) + '</div>' +
      ui.horsLigne(c, 'p.hl.accueil') +
      '<section class="volet volet-accueil">' +
      '<span class="poignee"></span>' +
      '<h1 class="titre-volet">' + c.t('p.accueil.titre') + '</h1>' +
      '<button type="button" class="champ" data-go="recherche-dest">' + ic('recherche', 22) + '<span class="ph">' + c.t('p.accueil.champ') + '</span></button>' +
      '<button type="button" class="ligne-depart" data-toast="' + ui.esc(c.t('p.accueil.ajuster')) + '">' + ic('position', 22) + '<span><small>' + c.t('p.depart') + '</small><b>' + c.t('p.maPosition') + ' · ' + c.t('p.departLieu') + '</b></span><em>' + c.t('commun.modifier') + '</em></button>' +
      '<div class="reperes">' +
      '<button type="button" class="repere" data-act="dest" data-v="marche" data-go="prix">' + ic('marche', 20) + '<span>Marché Saint-Maur</span></button>' +
      '<button type="button" class="repere" data-act="dest" data-v="gare" data-go="prix">' + ic('gare', 20) + '<span>' + c.t('p.rep.gare') + '</span></button>' +
      '<button type="button" class="repere" data-act="dest" data-v="hopital" data-go="prix">' + ic('hopital', 20) + '<span>' + c.t('p.rep.hopital') + '</span></button>' +
      '<button type="button" class="repere" data-act="dest" data-v="maison" data-go="prix">' + ic('maison', 20) + '<span>' + c.t('p.rep.maison') + '</span></button>' +
      '</div></section>' + ui.nav(c, 'accueil', d.lienCompte ? { compte: d.lienCompte } : null);
  };

  /* Écran 1 (variante) — recherche d'une destination */
  E.p_recherche_dest = function (c, d) {
    var res = [
      ['marche', 'Marché Saint-Maur', 'p.res.marche', 'marche'],
      ['hopital', c.t('p.rep.hopital'), 'p.res.hopital', 'hopital'],
      ['gare', c.t('p.rep.gare'), 'p.res.gare', 'gare']
    ];
    return ui.barreTel(c) +
      '<div class="p-plein">' +
      '<div class="p-entete statique"><button type="button" class="pastille" data-go="accueil">' + ic('retour', 22) + '<span>' + c.t('commun.retour') + '</span></button></div>' +
      ui.horsLigne(c, 'p.hl.recherche') +
      '<h1 class="titre-page">' + c.t('p.accueil.titre') + '</h1>' +
      '<label class="champ actif">' + ic('recherche', 22) + '<input type="text" value="Marché" aria-label="' + c.t('p.accueil.champ') + '"></label>' +
      '<ul class="resultats">' + res.map(function (r) {
        return '<li><button type="button" data-act="dest" data-v="' + r[3] + '" data-go="prix"><span class="res-ic">' + ic(r[0], 22) + '</span><span><b>' + r[1] + '</b><small>' + c.t(r[2]) + '</small></span>' + ic('suivant', 20) + '</button></li>';
      }).join('') + '</ul>' +
      '<button type="button" class="btn btn-s" data-toast="' + ui.esc(c.t('proto.nonPrototype')) + '">' + ic('carte', 22) + c.t('p.res.carte') + '</button>' +
      '<p class="aide">' + c.t('p.res.aide') + '</p>' +
      '</div>';
  };

  /* Écran 2 — Prix et paiement */
  E.p_prix = function (c, d) {
    var promo = '';
    if (d.promo) {
      promo = '<div class="promo-ok">' + ic('tarif', 20) + '<span>' + c.t('p.prix.promoOk', { code: d.promo }) + '</span><b>−' + ui.fcfa(ui.reduction(d)) + '</b>' +
        '<button type="button" class="lien" data-act="promo-retirer">' + c.t('commun.retirer') + '</button></div>';
    } else if (d.promoSaisie) {
      promo = '<div class="promo-saisie"><label class="champ petit">' + ic('tarif', 20) + '<input id="code-promo" type="text" value="' + ui.esc(d.promoValeur || 'BIENVENUE') + '" aria-label="' + c.t('p.prix.promoAjout') + '"></label>' +
        '<button type="button" class="btn btn-n btn-court" data-act="promo-appliquer">' + c.t('commun.appliquer') + '</button></div>';
      if (d.promoErreur) promo += '<p class="msg msg-err" role="alert">' + ic('info', 20) + '<span>' + c.t(d.promoErreur) + '</span></p>';
    } else {
      promo = '<button type="button" class="lien-ligne" data-act="promo-ouvrir">' + ic('tarif', 20) + '<span>' + c.t('p.prix.promoAjout') + '</span>' + ic('plus', 20) + '</button>';
    }
    var modes = [['wave', 'mobile', 'Wave', ''], ['om', 'mobile', 'Orange Money', c.t('p.pay.lot2')], ['especes', 'especes', c.t('p.pay.especes'), '']];
    var choix = '<div class="modes" role="radiogroup" aria-label="' + c.t('p.prix.payTitre') + '">' + modes.map(function (m) {
      var inactif = m[0] === 'om';
      return '<button type="button" role="radio" aria-checked="' + (d.paiement === m[0]) + '" class="mode' + (d.paiement === m[0] ? ' on' : '') + (inactif ? ' inactif' : '') + '"' +
        (inactif ? ' disabled' : ' data-act="paiement" data-v="' + m[0] + '"') + '>' + ic(m[1], 24) + '<b>' + m[2] + '</b>' + (m[3] ? '<small>' + m[3] + '</small>' : '') +
        (d.paiement === m[0] ? '<span class="coche">' + ic('valide', 14) + '</span>' : '') + '</button>';
    }).join('') + '</div>';

    var bouton = c.online
      ? '<button type="button" class="btn btn-p" data-go="recherche">' + c.t('p.prix.commander') + '</button>'
      : '<button type="button" class="btn btn-p" disabled>' + c.t('p.prix.commander') + '</button><p class="msg msg-hl">' + c.t('p.hl.commande') + '</p>';

    var tr = window.carte.trajets[dest(d).tr];
    var bp = cadre(tr, 390, 120, 40);
    return carte({ w: 390, h: 844, vue: window.carte.centre(bp[0] + bp[2] / 2, bp[1] + bp[3] / 2, 390 / bp[2], 390, 844, 195, 172), trajets: [{ p: tr }], moi: {}, arrivee: { p: dest(d).p } }) +
      ui.barreTel(c, 'carte') + entete(c, { retour: 'accueil' }) +
      ui.horsLigne(c, 'p.hl.prix') +
      '<section class="volet volet-prix"><div class="volet-defile">' +
      recapTrajet(c, d) +
      '<div class="offre"><span class="offre-ic">' + ic('tricycle', 30) + '</span><div><b>' + c.t('p.prix.offre') + '</b><span>' + c.t('p.prix.places') + '</span><small>' + c.t('p.prix.fixe') + '</small></div>' +
      '<div class="offre-prix">' + (d.promo ? '<s>' + ui.fcfa(500) + '</s>' : '') + '<b>' + ui.fcfa(ui.du(d)) + '</b>' + (d.promo ? '<small>' + c.t('p.prix.du') + '</small>' : '') + '</div></div>' +
      promo +
      '<h2 class="sous-titre">' + c.t('p.prix.payTitre') + '</h2>' + choix +
      '<p class="aide">' + ic('info', 18) + c.t('p.prix.intention') + '</p>' +
      '</div><div class="volet-pied">' + bouton + '</div></section>';
  };

  /* RECHERCHE — après la commande */
  E.p_recherche = function (c, d) {
    return carte({ w: 390, h: 844, vue: [300, 300, 340, 735], moi: {}, cercle: W.moi, tricycles: [{ x: 700, y: 455 }, { x: 395, y: 372 }] }) +
      ui.barreTel(c, 'carte') + entete(c) + ui.horsLigne(c, 'p.hl.suivi') +
      '<section class="volet volet-court">' +
      '<div class="attente-ligne">' + ui.spinner(44) + '<div><h1 class="titre-volet">' + c.t('p.rech.titre') + '</h1><p>' + c.t('p.rech.texte') + '</p></div></div>' +
      '<div class="recap-mini">' + ic('drapeau', 20) + '<span>' + destNom(c, d) + '</span><b>' + ui.fcfa(ui.du(d)) + ' · ' + modeLib(c, d) + '</b></div>' +
      '<button type="button" class="btn btn-s" data-act="annulerOuvrir" data-v="recherche">' + c.t('p.rech.annuler') + '</button>' +
      '</section>';
  };

  /* DISPATCH_OPERATEUR — aucun chauffeur disponible */
  E.p_aucun = function (c, d) {
    return carte({ w: 390, h: 844, vue: [300, 300, 340, 735], moi: {}, tricycles: [] }) +
      ui.barreTel(c, 'carte') + entete(c) + ui.horsLigne(c, 'p.hl.suivi') +
      '<section class="volet volet-court">' +
      '<div class="icone-ronde jaune">' + ic('attente', 30) + '</div>' +
      '<h1 class="titre-volet">' + c.t('p.aucun.titre') + '</h1>' +
      '<p class="texte">' + c.t('p.aucun.texte') + '</p>' +
      '<div class="recap-mini">' + ic('drapeau', 20) + '<span>' + destNom(c, d) + '</span><b>' + ui.fcfa(ui.du(d)) + ' · ' + modeLib(c, d) + '</b></div>' +
      '<div class="rangee-btn"><button type="button" class="btn btn-s" data-toast="' + ui.esc(c.t('p.aucun.appel')) + '">' + ic('telephone', 22) + c.t('p.aucun.appeler') + '</button>' +
      '<button type="button" class="btn btn-s" data-act="annulerOuvrir" data-v="aucun">' + c.t('p.rech.annuler') + '</button></div>' +
      '</section>';
  };

  /* ANNULEE : par le passager (texte de l'app), par le chauffeur ou par l'opérateur (d.paPar). Le motif saisi par le chauffeur ou
     l'opérateur n'est pas montré au passager (proposition 59, choix ouvert) ; aucune donnée du chauffeur n'est ajoutée. */
  E.p_annulee = function (c, d) {
    var par = { chauffeur: 'p.annul.parChauffeur', operateur: 'p.annul.parOperateur' }[d.paPar];
    return ui.barreTel(c) + '<div class="p-plein centre">' +
      '<div class="icone-ronde gris">' + ic('fermer', 30) + '</div>' +
      '<h1 class="titre-page">' + c.t('p.annul.titre') + '</h1>' + (par ? '<p class="texte">' + c.t(par) + '</p>' : '') + '<p class="texte">' + c.t('p.annul.texte') + '</p>' +
      '<button type="button" class="btn btn-p" data-go="accueil">' + c.t('p.retourAccueil') + '</button></div>';
  };

  /* Annulation par le passager (L1-RID-04, issue #652, proposition 59). Page de confirmation ouverte depuis la recherche, l'attente de
     l'opérateur, ACCEPTEE et SUR_PLACE (jamais EN_COURSE). Motif obligatoire au contrat (RideCancellation.reason, 1 à 500 caractères) :
     liste courte à toucher, sans saisie ; le libellé touché remplit `reason`. Zone qui défile (titre, rappel, question, choix) avec l'indice
     de défilement de l'app ; raison et boutons fixés en bas. États : choix vide, choix fait, envoi en cours, sans réseau,
     non confirmée (réseau, serveur occupé, déjà en cours de traitement). Rien n'est gardé sans réseau (option prudente, comme l'alerte). */
  var MOTIFS = [['avis', 'p.ann.m.avis'], ['attente', 'p.ann.m.attente'], ['trajet', 'p.ann.m.trajet'], ['autre', 'p.ann.m.autre'], ['autreRaison', 'p.ann.m.autreRaison']];
  var ANN_DEPUIS = { recherche: 1, aucun: 1, vers: 1, 'suivi-surplace': 1 };
  function annDepuis(d) { return ANN_DEPUIS[d.paDepuis] ? d.paDepuis : 'vers'; }
  E.annDepuis = annDepuis;
  function ecranAnnuler(c, d, envoi) {
    var depuis = annDepuis(d);
    var attribuee = depuis === 'vers' || depuis === 'suivi-surplace';
    var inc = d.paIncertain || null;
    var motif = d.paMotif || '';
    var verrou = envoi || !!inc;
    var inactif = !c.online || (!motif && !inc) || envoi;
    var raison;
    if (envoi) raison = { sp: true, t: 'p.ann.envoi' };
    else if (!c.online) raison = { ic: 'horsreseau', t: inc ? 'p.ann.incertainHl' : 'p.ann.hl' };
    else if (inc) raison = { ic: 'erreur', t: { reseau: 'p.ann.incertainReseau', occupe: 'p.ann.incertainOccupe', cours: 'p.ann.incertainCours' }[inc] };
    else raison = motif ? { ic: 'valide', t: attribuee ? 'p.ann.preteCourse' : 'p.ann.preteDemande' } : { ic: 'info', t: 'p.ann.vide' };
    var titre = inc ? 'p.ann.titreIncertain' : (attribuee ? 'p.ann.titreCourse' : 'p.ann.titreDemande');
    var liste = '<div class="motifs" role="radiogroup" aria-labelledby="ann-q">' + MOTIFS.map(function (m) {
      var on = motif === m[0];
      return '<button type="button" role="radio" aria-checked="' + on + '" class="motif' + (on ? ' on' : '') + '" data-motif-choix="' + m[0] + '"' + (verrou ? ' disabled' : '') + '>' +
        '<span class="radio" aria-hidden="true"></span><span>' + c.t(m[1]) + '</span></button>';
    }).join('') + '</div>';
    var defile = '<h1 class="titre-page" id="ann-titre">' + c.t(titre) + '</h1>' +
      '<div class="recap-mini">' + ic('drapeau', 20) + '<span>' + destNom(c, d) + '</span><b>' + ui.fcfa(ui.du(d)) + ' · ' + modeLib(c, d) + '</b></div>' +
      '<h2 class="sous-titre" id="ann-q">' + c.t('p.ann.question') + '</h2>' + liste;
    var etat = '<p class="msg msg-info grand" id="ann-raison" role="status">' + (raison.sp ? '<span class="disque-noir">' + ui.spinner(20, true) + '</span>' : ic(raison.ic, 22)) + '<span>' + c.t(raison.t) + '</span></p>';
    var btn = '<button type="button" class="btn btn-p" data-ann-ok data-act="annulerConfirmer"' + (inactif ? ' disabled aria-disabled="true"' : '') + '>' + c.t(inc ? 'p.ann.reessayer' : 'p.ann.confirmer') + '</button>' +
      '<button type="button" class="btn btn-s" data-act="annulerRetour" data-go="' + depuis + '"' + (envoi ? ' disabled aria-disabled="true"' : '') + '>' + c.t('p.ann.retour') + '</button>';
    return ui.barreTel(c) + '<div class="p-plein p-annuler" data-attribuee="' + attribuee + '">' +
      ui.horsLigne(c, 'commun.sansReseau') +
      '<div class="ann-defwrap"><div class="ann-defile" data-defile>' + defile + '</div><div class="indice-defile" aria-hidden="true" hidden>' + ic('bas', 24) + '</div></div>' +
      '<div class="ann-fixe">' + etat + btn + '</div></div>';
  }
  E.p_annuler = function (c, d) { return ecranAnnuler(c, d, false); };
  E.p_annuler_envoi = function (c, d) { return ecranAnnuler(c, d, true); };

  /* Refus de l'annulation : 409 RIDE_NOT_CANCELLABLE (déjà prise en charge, terminée ou annulée par un autre acteur) et autres refus du
     contrat (401, 403, 404, 400). Gabarit « formulaire » : pastille, titre, texte ; « Retour au suivi » relit la course (jamais en rouge). */
  E.p_annuler_refus = function (c, d) {
    var q = d.paRefus || '409';
    var est409 = q === '409';
    /* Refus reçu au renvoi, après un premier envoi non confirmé : le premier envoi a pu aboutir, l'écran ne dit jamais « n'a pas été envoyée » ni « rien n'a été annulé » */
    var renvoi = !!d.paRenvoi;
    var texte = est409 ? c.t('p.ann.refusTexte') : c.t('p.ann.r' + q + (renvoi ? 'Renvoi' : ''));
    return ui.barreTel(c) + '<div class="p-plein centre p-annuler-refus">' +
      ui.horsLigne(c, 'commun.sansReseau') +
      '<div class="icone-ronde jaune">' + ic(est409 ? 'info' : 'erreur', 30) + '</div>' +
      '<h1 class="titre-page">' + c.t(est409 ? 'p.ann.refusTitre' : (renvoi ? 'p.ann.titreIncertain' : 'p.ann.nonEnvoyee')) + '</h1>' +
      '<p class="texte">' + texte + '</p>' +
      (est409 ? '<p class="texte">' + c.t(renvoi ? 'p.ann.refusSuiteRenvoi' : 'p.ann.refusSuite') + '</p>' : '') +
      '<button type="button" class="btn btn-p" data-act="annulerRetour" data-go="' + (est409 ? 'suivi-encourse' : annDepuis(d)) + '">' + c.t('p.ann.retour') + '</button></div>';
  };

  /* Écran 3 — Suivi du chauffeur (ACCEPTEE, SUR_PLACE, EN_COURSE) */
  E.p_suivi = function (c, d, etape) {
    etape = etape || 'acceptee';
    var titre = { acceptee: c.t('p.suivi.arrive', { min: 4 }), surplace: c.t('p.suivi.surplace'), encourse: c.t('p.suivi.encourse', { dest: destNom(c, d), h: '10:41' }) }[etape];
    var idx = { acceptee: 0, surplace: 1, encourse: 2 }[etape];
    var etapes = ['p.suivi.e1', 'p.suivi.e2', 'p.suivi.e3'].map(function (k, i) {
      return '<li class="' + (i < idx ? 'fait' : (i === idx ? 'cours' : '')) + '"><span class="pastille-etape">' + (i < idx ? ic('valide', 14) : (i + 1)) + '</span>' + c.t(k) + '</li>';
    }).join('');
    var tri, trajets, vue;
    var C = window.carte.centre;
    if (etape === 'acceptee') { tri = [{ x: 620, y: 466, halo: true, fantome: !c.online }]; trajets = [{ p: [[620, 466], [560, 470], [470, 487]], tirets: true }]; vue = C(545, 476, 1.45, 390, 844, 195, 310); }
    else if (etape === 'surplace') { tri = [{ x: 490, y: 484, fantome: !c.online }]; trajets = []; vue = C(475, 486, 1.6, 390, 844, 195, 310); }
    else {
      var trc = window.carte.trajets[dest(d).tr]; tri = [{ x: trc[1][0], y: trc[1][1], fantome: !c.online }]; trajets = [{ p: trc.slice(1) }];
      var bb = cadre(trc, 390, 330, 50); vue = C(bb[0] + bb[2] / 2, bb[1] + bb[3] / 2, 390 / bb[2], 390, 844, 195, 312);
    }
    var moi = etape === 'encourse' ? null : {};
    return carte({ w: 390, h: 844, vue: vue, moi: moi, tricycles: tri, trajets: trajets, arrivee: etape === 'encourse' ? { p: dest(d).p } : null }) +
      ui.barreTel(c, true) +
      '<div class="bandeau-noir"><div class="bn-l">' + ic(etape === 'encourse' ? 'navigation' : 'horloge', 26) + '<b>' + titre + '</b></div></div>' +
      ui.horsLigne(c, 'p.hl.suiviPos') +
      '<section class="volet volet-suivi">' +
      '<ol class="etapes">' + etapes + '</ol>' +
      /* ADR 0033 (remplace l'ADR 0018 pour la note) : note moyenne sur 12 mois glissants, « 4,8 ★ »,
         affichée à partir de 5 notes, « Nouveau chauffeur » en dessous. ADR 0018 : avatar à la seule initiale du prénom. */
      /* Note ou badge sur la ligne du prénom : la ligne du tricycle garde toute la largeur (écran de 360 dp) */
      '<div class="chauffeur"><span class="avatar">M</span><div><div class="ch-nom"><b>Modou</b>' +
      (d.nouveauChauffeur
        ? '<span class="badge jaune note-nouveau">' + c.t('p.suivi.nouveau') + '</span>'
        : '<span class="note-ch" role="img" aria-label="' + ui.esc(c.t('p.suivi.noteA11y', { n: '4,8' })) + '">4,8 ' + ic('etoile', 18) + '</span>') +
      '</div><span class="ch-tricycle">' + c.t('p.suivi.tricycle', { n: '02' }) + ' · DEMO-ZG-02</span></div></div>' +
      '<div class="actions3">' +
      '<button type="button" class="act" data-toast="' + ui.esc(c.t('p.suivi.appelToast')) + '">' + ic('telephone', 24) + '<span>' + c.t('p.suivi.appeler') + '</span></button>' +
      '<button type="button" class="act" data-toast="' + ui.esc(c.online ? c.t('p.suivi.partageToast') : c.t('p.suivi.partageFile')) + '">' + ic('partager', 24) + '<span>' + c.t('p.suivi.partager') + '</span></button>' +
      '<button type="button" class="act rouge" data-act="alerteDepuis" data-v="' + ETAPE_SUIVI[etape] + '" data-go="alerte-confirm">' + ic('alerte', 24) + '<span>' + c.t('p.suivi.alerte') + '</span></button>' +
      '</div>' +
      '<div class="pied-suivi"><span>' + ic(d.paiement === 'especes' ? 'especes' : 'mobile', 20) + '<span><b>' + ui.fcfa(ui.du(d)) + '</b> · ' + modeLib(c, d) + ' · ' + c.t('p.suivi.apres') + '</span></span>' +
      (etape !== 'encourse' ? '<button type="button" class="lien" data-act="annulerOuvrir" data-v="' + ETAPE_SUIVI[etape] + '">' + c.t('commun.annuler') + '</button>' : '') + '</div>' +
      '</section>';
  };
  /* Étape du parcours qui affiche chaque état du suivi : l'alerte y ramène après annulation ou envoi */
  var ETAPE_SUIVI = { acceptee: 'vers', surplace: 'suivi-surplace', encourse: 'suivi-encourse' };
  var SUIVI_ETAPE = { 'vers': 'acceptee', 'suivi-surplace': 'surplace', 'suivi-encourse': 'encourse' };
  function alerteDepuis(d) { return SUIVI_ETAPE[d.alerteDepuis] ? d.alerteDepuis : 'suivi-encourse'; }
  E.alerteDepuis = alerteDepuis;
  E.p_suivi_acceptee = function (c, d) { return E.p_suivi(c, d, 'acceptee'); };
  E.p_suivi_surplace = function (c, d) { return E.p_suivi(c, d, 'surplace'); };
  E.p_suivi_encourse = function (c, d) { return E.p_suivi(c, d, 'encourse'); };

  /* Alerte — confirmation (fenêtre par-dessus le suivi) */
  E.p_alerte_confirm = function (c, d) {
    var depuis = alerteDepuis(d);
    return E.p_suivi(c, d, SUIVI_ETAPE[depuis]) +
      '<div class="voile"></div><div class="dialogue" role="alertdialog" aria-labelledby="dlg-t">' +
      '<div class="icone-ronde rouge">' + ic('alerte', 30) + '</div>' +
      '<h2 id="dlg-t">' + c.t('p.alerte.titre') + '</h2><p>' + c.t('p.alerte.texte') + '</p>' +
      '<button type="button" class="btn btn-d" data-go="alerte-envoyee">' + c.t('p.alerte.oui') + '</button>' +
      '<button type="button" class="btn btn-s" data-go="' + depuis + '">' + c.t('commun.annuler') + '</button></div>';
  };

  E.p_alerte_envoyee = function (c, d) {
    var hl = !c.online;
    return ui.barreTel(c, true) + '<div class="p-plein alerte-plein">' +
      '<div class="icone-ronde blanc">' + ic(hl ? 'horsreseau' : 'bouclier', 32) + '</div>' +
      '<h1>' + c.t(hl ? 'p.alerte.hlTitre' : 'p.alerte.envoyee') + '</h1>' +
      '<p>' + c.t(hl ? 'p.alerte.hlTexte' : 'p.alerte.envoyeeTexte') + '</p>' +
      '<div class="alerte-info">' + ic('repere', 20) + '<span>' + c.t(hl ? 'p.alerte.positionFile' : 'p.alerte.position') + '</span></div>' +
      '<button type="button" class="btn btn-blanc" data-toast="' + ui.esc(c.t('p.alerte.appelToast')) + '">' + ic('telephone', 22) + c.t('p.alerte.appeler') + '</button>' +
      '<button type="button" class="btn btn-contour-blanc" data-go="' + alerteDepuis(d) + '">' + c.t('p.alerte.retour') + '</button></div>';
  };

  /* TERMINEE — arrivée et paiement après la course (ADR 0009) */
  E.p_arrivee = function (c, d) {
    var corps;
    if (d.paiement === 'especes') {
      corps = '<div class="msg msg-info">' + ic('especes', 22) + '<span>' + c.t('p.arr.especes', { m: ui.fcfa(ui.du(d)) }) + '</span></div>' +
        '<div class="attente-ligne petit">' + ui.spinner(28) + '<p>' + c.t('p.arr.chauffeurConfirme') + '</p></div>';
    } else {
      corps = (c.online
        ? '<button type="button" class="btn btn-p" data-go="wave-attente">' + c.t('p.arr.payerWave', { m: ui.fcfa(ui.du(d)) }) + '</button>'
        : '<button type="button" class="btn btn-p" disabled>' + c.t('p.arr.payerWave', { m: ui.fcfa(ui.du(d)) }) + '</button><p class="msg msg-hl">' + c.t('p.hl.paiement') + '</p>') +
        '<button type="button" class="btn btn-s" data-go="especes-attente">' + c.t('p.arr.payerEspeces') + '</button>';
    }
    var pa = dest(d).p;
    return carte({ w: 390, h: 844, vue: window.carte.centre(pa[0], pa[1], 1.7, 390, 844, 195, 250), arrivee: { p: pa }, tricycles: [{ x: pa[0] - 16, y: pa[1] + 6 }] }) +
      ui.barreTel(c, 'carte') + entete(c) + ui.horsLigne(c, 'p.hl.suivi') +
      '<section class="volet volet-arrivee">' +
      '<div class="succes-ligne">' + ic('drapeau', 24) + '<div><h1 class="titre-volet">' + c.t('p.arr.titre') + '</h1><span>' + destNom(c, d) + ' · 10:41</span></div></div>' +
      '<div class="montant-du"><span>' + c.t('p.arr.du') + '</span><b>' + ui.fcfa(ui.du(d)) + '</b>' +
      (d.promo ? '<small>' + c.t('p.arr.detail', { p: ui.fcfa(500), r: ui.fcfa(ui.reduction(d)) }) + '</small>' : '<small>' + c.t('p.prix.fixe') + '</small>') + '</div>' +
      corps + '</section>';
  };

  E.p_wave_attente = function (c, d) {
    return ui.barreTel(c) + '<div class="p-plein centre">' +
      '<div class="attente-grand">' + ui.spinner(64) + '</div>' +
      '<h1 class="titre-page">' + c.t('p.wave.titre') + '</h1>' +
      '<p class="texte">' + c.t('p.wave.texte', { m: ui.fcfa(ui.du(d)) }) + '</p>' +
      '<div class="msg msg-info">' + ic('horloge', 20) + '<span>' + c.t('p.wave.delai') + '</span></div>' +
      '<button type="button" class="btn btn-s" data-go="especes-attente">' + c.t('p.wave.annuler') + '</button></div>';
  };

  E.p_wave_refuse = function (c, d) {
    return ui.barreTel(c) + '<div class="p-plein centre">' +
      '<div class="icone-ronde rouge">' + ic('fermer', 30) + '</div>' +
      '<h1 class="titre-page">' + c.t('p.wref.titre') + '</h1>' +
      '<p class="texte">' + c.t('p.wref.texte') + '</p>' +
      '<div class="montant-du compact"><span>' + c.t('p.wref.payez') + '</span><b>' + ui.fcfa(ui.du(d)) + '</b><small>' + c.t('p.wref.especes') + '</small></div>' +
      '<div class="attente-ligne petit">' + ui.spinner(28) + '<p>' + c.t('p.arr.chauffeurConfirme') + '</p></div>' +
      '<button type="button" class="btn btn-s" data-go="wave-attente">' + c.t('p.wref.reessayer') + '</button></div>';
  };

  E.p_especes_attente = function (c, d) {
    return ui.barreTel(c) + '<div class="p-plein centre">' +
      '<div class="icone-ronde jaune">' + ic('especes', 30) + '</div>' +
      '<h1 class="titre-page">' + c.t('p.esp.titre', { m: ui.fcfa(ui.du(d)) }) + '</h1>' +
      '<p class="texte">' + c.t('p.esp.texte') + '</p>' +
      '<div class="attente-ligne petit">' + ui.spinner(28) + '<p>' + c.t('p.arr.chauffeurConfirme') + '</p></div></div>';
  };

  /* PAYEE — reçu et notation (L1-PAY-04) : prix annoncé, réduction, montant payé, mode.
     En espèces, le montant payé est celui que le chauffeur a confirmé à l'encaissement ;
     s'il diffère du montant dû (écart avec motif, L1-PAY-01), le montant dû est rappelé. */
  E.p_recu = function (c, d) {
    var especes = d.modeFinal === 'especes';
    var ref = d.paiement === 'especes' || especes ? '—' : 'TEST-WAVE-000123';
    var mode = especes ? c.t('p.pay.especes') : modeLib(c, d);
    var du = ui.du(d);
    var paye = especes && d.montantPaye != null ? d.montantPaye : du;
    var lignes = [
      [c.t('p.recu.date'), '23/10/2026 · 10:42'],
      [c.t('p.depart'), c.t('p.departLieu')],
      [c.t('p.arrivee'), destNom(c, d)],
      [c.t('p.recu.prix'), ui.fcfa(ui.prix(d))]
    ];
    if (d.promo) lignes.push([c.t('p.recu.reduc', { code: d.promo }), '−' + ui.fcfa(ui.reduction(d))]);
    if (paye !== du) lignes.push([c.t('p.arr.du'), ui.fcfa(du)]);
    lignes.push([c.t('p.recu.paye'), '<b class="recu-paye">' + ui.fcfa(paye) + '</b>']);
    lignes.push([c.t('p.recu.mode'), mode]);
    lignes.push([c.t('p.recu.ref'), ref]);
    return ui.barreTel(c) + '<div class="p-plein recu-page">' +
      '<div class="p-entete statique">' + LOGO_P + '</div>' +
      ui.horsLigne(c, 'p.hl.recu') +
      '<div class="succes-bandeau">' + ic('valide', 26) + '<div><b>' + c.t('p.recu.titre') + '</b><span>' + c.t('p.recu.sous') + '</span></div></div>' +
      '<div class="recu"><div class="recu-tete"><span>' + c.t('p.recu.recu') + ' · C-DEMO-1024</span><b>' + ui.fcfa(paye) + '</b></div>' +
      '<dl>' + lignes.map(function (l) { return '<div><dt>' + l[0] + '</dt><dd>' + l[1] + '</dd></div>'; }).join('') + '</dl>' +
      '<button type="button" class="lien-ligne" data-toast="' + ui.esc(c.online ? c.t('p.recu.smsToast') : c.t('p.recu.smsFile')) + '">' + ic('sms', 20) + '<span>' + c.t('p.recu.sms') + '</span>' + ic('suivant', 20) + '</button></div>' +
      '<button type="button" class="btn btn-p" data-go="fin">' + c.t('p.retourAccueil') + '</button></div>';
  };

  /* PAYEE — « Course payée » et note de la course (L1-SAF-02, issue #704, proposition 62), sans le reçu (L1-PAY-04, reporté, ADR 0064).
     Gabarit des écrans de saisie de l'app (propositions 58 et 59) : zone qui défile avec l'indice de défilement, ligne d'état et boutons fixés en bas.
     La note est facultative : « Retour à l'accueil » repart sans rien envoyer. Contrat rateRide : score de 1 à 5 obligatoire, commentaire de 1 000 caractères
     au plus, facultatif ; la clé d'idempotence est posée à la première tentative et reprise au renvoi (« Réessayer l'envoi »). Étoiles et commentaire
     sont verrouillés pendant l'envoi et tant que la réponse n'est pas confirmée : un renvoi de contenu différent sous la même clé serait refusé (422).
     Rien n'est gardé sans réseau (option prudente, choix 2 de la proposition 62). */
  var CAUSES_NOTE = { reseau: 'p.note.incertainReseau', occupe: 'p.note.incertainOccupe', cours: 'p.note.incertainCours' };
  function ecranNoter(c, d, envoi) {
    var inc = d.noIncertain || null;
    var n = d.note || 0;
    var verrou = envoi || !!inc;
    var inactif = !c.online || (!n && !inc) || envoi;
    var raison;
    if (envoi) raison = { sp: true, t: 'p.note.envoi' };
    else if (!c.online) raison = { ic: 'horsreseau', t: inc ? 'p.note.incertainHl' : 'p.note.hl' };
    else if (inc) raison = { ic: 'erreur', t: CAUSES_NOTE[inc] };
    else raison = n ? { ic: 'valide', t: 'p.note.prete' } : { ic: 'info', t: 'p.note.vide' };
    var comm = d.noComm || '';
    var defile = '<div class="succes-ligne">' + ic('valide', 24) + '<div><h1 class="titre-volet">' + c.t('p.payee.titre') + '</h1><span>' + c.t('p.payee.texte') + '</span></div></div>' +
      '<h2 class="sous-titre" id="note-t">' + c.t(inc ? 'p.note.titreIncertain' : 'p.note.titre') + '</h2>' +
      ui.etoiles(c, n, 'note', { titre: 'note-t', verrou: verrou }) +
      '<p class="note-valeur' + (n ? ' choisie' : '') + '" id="note-valeur" role="status">' + (n ? ui.noteLib(c, n) : c.t('p.note.aucune')) + '</p>' +
      '<div class="note-comm"><div class="note-lib"><label for="note-comm">' + c.t('p.note.comm') + '</label><span id="note-compte" aria-hidden="true">' + c.t('p.note.compte', { n: comm.length }) + '</span></div>' +
      '<p class="aide note-aide" id="note-aide">' + ic('info', 18) + '<span>' + c.t('p.note.aide') + '</span></p>' +
      '<label class="champ zone' + (verrou ? ' verrou' : '') + '"><textarea id="note-comm" data-note-comm rows="3" maxlength="1000" aria-describedby="note-aide"' + (verrou ? ' readonly' : '') + '>' + ui.esc(comm) + '</textarea></label>' +
      '</div>';
    var etat = '<p class="msg msg-info grand' + (!envoi && c.online && !inc && n ? ' pret' : '') + '" id="note-raison" role="status">' + (raison.sp ? '<span class="disque-noir">' + ui.spinner(20, true) + '</span>' : ic(raison.ic, 22)) + '<span>' + c.t(raison.t) + '</span></p>';
    var btn = '<button type="button" class="btn btn-p" data-note-ok data-act="noterEnvoyer"' + (inactif ? ' disabled aria-disabled="true"' : '') + '>' + c.t(inc ? 'p.ann.reessayer' : 'p.note.envoyer') + '</button>' +
      '<button type="button" class="btn btn-s" data-note-quitter data-go="accueil"' + (envoi ? ' disabled aria-disabled="true"' : '') + '>' + c.t('p.retourAccueil') + '</button>';
    return ui.barreTel(c) + '<div class="p-plein p-annuler p-noter">' +
      ui.horsLigne(c, 'commun.sansReseau') +
      '<div class="ann-defwrap"><div class="ann-defile" data-defile>' + defile + '</div><div class="indice-defile" aria-hidden="true" hidden>' + ic('bas', 24) + '</div></div>' +
      '<div class="ann-fixe">' + etat + btn + '</div></div>';
  }
  E.p_payee = function (c, d) { return ecranNoter(c, d, false); };
  E.p_payee_envoi = function (c, d) { return ecranNoter(c, d, true); };

  /* Note enregistrée (201) : l'écran dit ce qui est vrai et rien de plus (aucune promesse sur le chauffeur) ; la seule suite est « Retour à l'accueil ». */
  E.p_payee_ok = function (c, d) {
    var n = d.note || 4;
    var etoiles = '<div class="etoiles lecture" aria-hidden="true">' + [1, 2, 3, 4, 5].map(function (i) { return '<span class="' + (i <= n ? 'on' : '') + '">' + ic('etoile', 30) + '</span>'; }).join('') + '</div>';
    return ui.barreTel(c) + '<div class="p-plein centre p-noter-ok">' +
      ui.horsLigne(c, 'commun.sansReseau') +
      '<div class="icone-ronde vert">' + ic('valide', 30) + '</div>' +
      '<h1 class="titre-page" role="status">' + c.t('p.note.okTitre') + '</h1>' +
      '<p class="texte">' + c.t('p.note.okTexte') + '</p>' +
      etoiles + '<p class="note-valeur choisie">' + c.t('p.note.okVotre', { l: ui.noteLib(c, n) }) + '</p>' +
      '<button type="button" class="btn btn-p" data-go="accueil">' + c.t('p.retourAccueil') + '</button></div>';
  };

  /* Refus du contrat : 409 RATING_ALREADY_SUBMITTED (déjà notée), 409 RIDE_NOT_FINISHED, 401, 403, 404, 400. Gabarit « formulaire » comme le refus de l'annulation.
     Refus reçu au renvoi (après « Note non confirmée ») : le premier envoi a pu aboutir, l'écran ne dit jamais « n'a pas été enregistrée ». */
  E.p_payee_refus = function (c, d) {
    var q = d.noRefus || 'deja';
    var renvoi = !!d.noRenvoi;
    var titre, texte, icone = 'erreur';
    if (q === 'deja') { titre = 'p.note.dejaTitre'; texte = 'p.note.dejaTexte'; icone = 'info'; }
    else if (q === 'nonfini') { titre = 'p.note.nonFiniTitre'; texte = 'p.note.nonFiniTexte'; icone = 'info'; }
    else { titre = renvoi ? 'p.note.titreIncertain' : 'p.note.refusTitre'; texte = 'p.note.r' + q + (renvoi ? 'Renvoi' : ''); }
    return ui.barreTel(c) + '<div class="p-plein centre p-annuler-refus">' +
      ui.horsLigne(c, 'commun.sansReseau') +
      '<div class="icone-ronde jaune">' + ic(icone, 30) + '</div>' +
      '<h1 class="titre-page">' + c.t(titre) + '</h1>' +
      '<p class="texte">' + c.t(texte) + '</p>' +
      '<button type="button" class="btn btn-p" data-go="accueil">' + c.t('p.retourAccueil') + '</button></div>';
  };
})();
