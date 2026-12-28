/* FIDJU — prototype : partage du trajet par lien (L1-RID-04, issue #822, proposition 75).
   Écrans de l'app passager (360 × 800) et page web ouverte par le proche. Tous les textes viennent de i18n.js (français seul, ADR 0057).
   Les valeurs non décidées sont affichées « [à fixer] » : rien n'est inventé. */
(function () {
  var E = window.ECRANS = window.ECRANS || {};
  /* Logo du client, jamais le nom en texte */
  var LOGO = '<img class="pt-logo" src="../logo/vectoriel/logo-fidju-sans-slogan.svg" alt="FIDJU">';
  var NUMERO = '77 000 00 21';

  function fixer(c) { return '<span class="pt-fixer">' + c.t('commun.aFixer') + '</span>'; }
  function adresse(c) { return '<span class="pt-fixer">' + c.t('commun.adresseAFixer') + '</span>'; }
  function ligne(c, icone, texte, classe) {
    return '<p class="msg ' + (classe || 'msg-info') + ' grand" role="' + (classe === 'msg-err' ? 'alert' : 'status') + '">' + icone + '<span>' + texte + '</span></p>';
  }
  function attente(c, cle) { return ligne(c, '<span class="disque-noir">' + ui.spinner(20, true) + '</span>', c.t(cle)); }
  function retourSuivi(c, d, classe, verrou) {
    return '<button type="button" class="btn ' + (classe || 'btn-s') + '" data-act="partagerRetour"' + (verrou ? ' disabled aria-disabled="true"' : '') + '>' + c.t('p.partage.retourSuivi') + '</button>';
  }
  function btn(classe, contenu, attrs, inactif) {
    return '<button type="button" class="btn ' + classe + '" ' + attrs + (inactif ? ' disabled aria-disabled="true"' : '') + '>' + contenu + '</button>';
  }
  function page(c, contenu, pied, classe) {
    return ui.barreTel(c) + '<div class="p-plein pt-page ' + (classe || '') + '">' + ui.horsLigne(c, 'commun.sansReseau') +
      '<div class="pt-corps">' + contenu + '</div><div class="pt-pied">' + pied + '</div></div>';
  }
  function pastilleRetour(c, go, verrou) {
    return '<div class="p-entete statique"><button type="button" class="pastille" data-go="' + go + '"' + (verrou ? ' disabled' : '') + '>' + ic('retour', 22) + '<span>' + c.t('commun.retour') + '</span></button></div>';
  }
  var ETAPE = { acceptee: 'pt-suivi-acceptee', surplace: 'pt-suivi-surplace', encourse: 'pt-suivi-encourse' };
  E.ptEtape = function (d) { return d.ptRetour || ETAPE[d.ptDepuis] || ETAPE.acceptee; };

  /* État d'échec commun aux deux canaux : sans réseau (rien n'est envoyé), erreur, trop de demandes */
  function etat(c, d, canal) {
    if (!c.online) return ligne(c, ic('horsreseau', 22), c.t(d.ptDoute ? 'p.partage.incertainHl' : 'p.partage.hl'));
    if (d.ptEtat === 'erreur') return ligne(c, ic('erreur', 22), c.t(canal === 'sms' ? 'p.partage.erreurSms' : 'p.partage.erreurLien'), 'msg-err');
    if (d.ptEtat === 'trop') return ligne(c, ic('attente', 22), c.t('p.partage.trop', { fixer: fixer(c) }));
    return '';
  }

  /* 1. Choix du canal */
  function choix(c, d, envoi) {
    var bloque = !c.online || d.ptEtat === 'trop' || envoi;
    var vu = [['info', 'p.partage.vuStatut'], ['compte', 'p.partage.vuChauffeur'], ['tricycle', 'p.partage.vuTricycle'], ['repere', 'p.partage.vuPosition']];
    var contenu = pastilleRetour(c, E.ptEtape(d), envoi) +
      '<h1 class="titre-page">' + c.t('p.partage.titre') + '</h1>' +
      '<div class="pt-vu"><h2>' + c.t('p.partage.vuTitre') + '</h2><ul>' + vu.map(function (v) { return '<li>' + ic(v[0], 22) + '<span>' + c.t(v[1]) + '</span></li>'; }).join('') + '</ul>' +
      '<p class="pt-sansnum">' + ic('bouclier', 22) + '<span>' + c.t('p.partage.sansNumero') + '</span></p>' +
      '<p class="pt-ouvert">' + ic('partager', 22) + '<span>' + c.t('p.partage.ouvert') + '</span></p></div>' +
      '<p class="pt-note">' + c.t('p.partage.duree', { fixer: fixer(c) }) + '</p>';
    var pied = (envoi ? attente(c, 'p.partage.preparation') : etat(c, d, 'autre')) +
      btn('btn-p', ic('sms', 24) + '<span>' + c.t('p.partage.parSms') + '</span>', 'data-act="partagerSms"', bloque) +
      btn('btn-s', ic('partager', 24) + '<span>' + c.t('p.partage.autre') + '</span>', 'data-act="partagerAutre"', bloque);
    return page(c, contenu, pied, 'pt-choix');
  }
  E.pt_choix = function (c, d) { return choix(c, d, false); };
  E.pt_prepare = function (c, d) { return choix(c, d, true); };

  /* 2. Numéro du proche et envoi du SMS */
  function numero(c, d, envoi) {
    var saisie = d.ptNum == null ? '' : d.ptNum;
    var n = saisie.replace(/[\s.\-()]/g, '').replace(/^(\+221|00221|221(?=\d{9}$))/, '');
    var complet = /^\d{9}$/.test(n);
    var invalide = d.ptEtat === 'invalide';
    var incertain = !!d.ptDoute;
    var inactif = !c.online || envoi || d.ptEtat === 'trop' || invalide || (!complet && !incertain);
    var message;
    if (envoi) message = attente(c, 'p.partage.envoi');
    else if (!c.online) message = etat(c, d, 'sms');
    else if (incertain && d.ptEtat === 'trop') message = ligne(c, ic('attente', 22), c.t('p.partage.incertainTrop', { fixer: fixer(c) }));
    else if (incertain) message = ligne(c, ic('erreur', 22), c.t(d.ptEtat === 'erreur' ? 'p.partage.incertainEchec' : 'p.partage.incertain'));
    else if (invalide) message = '';
    else if (d.ptEtat) message = etat(c, d, 'sms');
    else message = ligne(c, ic(complet ? 'valide' : 'info', 22), c.t(complet ? 'p.partage.pret' : 'p.partage.vide'));
    var contenu = pastilleRetour(c, 'pt-choix', envoi) +
      '<h1 class="titre-page">' + c.t('p.partage.smsTitre') + '</h1>' +
      '<label class="lbl" for="pt-tel">' + c.t('p.partage.numeroLib') + '</label>' +
      '<div class="champ pt-champ' + (invalide ? ' err' : '') + '"><span class="pt-indicatif">+221</span>' +
      '<input id="pt-tel" data-pt-tel type="tel" inputmode="tel" autocomplete="off" placeholder="' + c.t('p.partage.numeroEx') + '" value="' + ui.esc(saisie) + '"' +
      (invalide ? ' aria-invalid="true" aria-describedby="pt-err"' : '') + (envoi || incertain ? ' readonly' : '') + '></div>' +
      (invalide ? '<p class="pt-erreur" id="pt-err" role="alert">' + ic('erreur', 20) + '<span>' + c.t('p.partage.numeroErreur') + '</span></p>' : '') +
      '<p class="pt-apercu-titre">' + c.t('p.partage.apercuTitre') + '</p>' +
      '<p class="pt-sms">' + c.t('sms.partage', { url: adresse(c) }) + '</p>' +
      '<p class="pt-note">' + c.t('p.partage.conservation', { fixer: fixer(c) }) + '</p>';
    var pied = '<div id="pt-raison">' + message + '</div>' +
      btn('btn-p', '<span>' + c.t(incertain || d.ptEtat === 'erreur' ? 'p.partage.reessayer' : 'p.partage.envoyer') + '</span>', 'data-pt-ok data-act="partagerEnvoyer"', inactif) +
      retourSuivi(c, d, 'btn-s', envoi);
    return page(c, contenu, pied, 'pt-numero');
  }
  E.pt_numero = function (c, d) { return numero(c, d, false); };
  E.pt_envoi = function (c, d) { return numero(c, d, true); };

  /* 3. Résultats */
  function resultat(c, icone, couleur, titre, textes, pied) {
    return page(c, '<div class="pt-resultat"><span class="icone-ronde ' + couleur + '">' + ic(icone, 32) + '</span><h1 class="titre-page">' + c.t(titre) + '</h1>' + textes + '</div>', pied, 'pt-fin');
  }
  E.pt_envoye = function (c, d) {
    return resultat(c, 'valide', 'vert', 'p.partage.envoyeTitre',
      '<p class="texte">' + c.t('p.partage.envoyeTexte', { num: '<b class="pt-num">+221\u00a0' + ui.esc((d.ptNum || NUMERO).replace(/ /g, '\u00a0')) + '</b>' }) + '</p>' +
      '<p class="texte">' + c.t('p.partage.envoyeVerifier') + '</p><p class="pt-note">' + c.t('p.partage.duree', { fixer: fixer(c) }) + '</p>',
      retourSuivi(c, d, 'btn-p'));
  };
  /* Lien créé mais SMS non parti (RideShareLink.smsSent = false) */
  E.pt_sans_sms = function (c, d) {
    return resultat(c, 'erreur', 'rouge', 'p.partage.nonPartiTitre', '<p class="texte">' + c.t('p.partage.nonPartiTexte') + '</p>',
      (c.online ? '' : etat(c, d, 'autre')) +
      btn('btn-p', ic('partager', 24) + '<span>' + c.t('p.partage.autre') + '</span>', 'data-go="pt-feuille"', !c.online) + retourSuivi(c, d));
  };
  /* 409 RIDE_NOT_ACTIVE */
  E.pt_inactive = function (c, d) {
    return resultat(c, 'info', 'gris', 'p.partage.inactiveTitre', '<p class="texte">' + c.t(d.ptDoute ? 'p.partage.inactiveTexteDoute' : 'p.partage.inactiveTexte') + '</p>',
      '<button type="button" class="btn btn-p" data-go="arrivee">' + c.t('p.partage.voirCourse') + '</button>');
  };
  /* Feuille de partage du téléphone : composant du système, simulé ; son contenu n'est pas dessiné par FIDJU */
  E.pt_feuille = function (c, d) {
    var apps = [['sms', 'proto.feuille.messages'], ['mobile', 'proto.feuille.messagerie'], ['copier', 'proto.feuille.copier']];
    return choix(c, d, false) + '<div class="voile"></div><div class="pt-feuille" role="dialog" aria-label="' + c.t('proto.feuille.titre') + '">' +
      '<span class="poignee"></span><h2>' + c.t('proto.feuille.titre') + '</h2><p class="pt-sms">' + c.t('p.partage.message', { url: adresse(c) }) + '</p>' +
      '<div class="pt-apps">' + apps.map(function (a) { return '<button type="button" data-go="pt-choix">' + ic(a[0], 28) + '<span>' + c.t(a[1]) + '</span></button>'; }).join('') + '</div>' +
      '<button type="button" class="btn btn-s" data-go="pt-choix">' + c.t('commun.annuler') + '</button></div>';
  };

  /* ---------- Page web ouverte par le proche ---------- */
  var STATUT = {
    recherche: ['attente', 'web.st.recherche', 'web.st.rechercheTexte'],
    acceptee: ['horloge', 'web.st.acceptee', 'web.st.accepteeTexte'],
    surplace: ['repere', 'web.st.surplace', 'web.st.surplaceTexte'],
    encourse: ['navigation', 'web.st.encourse', 'web.st.encourseTexte']
  };
  function tete(c) {
    return '<header class="pw-tete">' + LOGO + '<span>' + c.t('web.titre') + '</span></header>';
  }
  function pied(c) {
    return '<footer class="pw-pied"><a href="#" onclick="return false">' + c.t('web.confidentialite') + '</a></footer>';
  }
  function plan(c, d, etatPage, large) {
    var w = large ? 760 : 328, h = large ? 696 : 248;
    var p = { acceptee: [620, 466], surplace: [490, 484], encourse: [570, 415] }[etatPage] || [620, 466];
    return window.carte({ w: w, h: h, vue: window.carte.centre(p[0], p[1], 1.25, w, h, w / 2, h / 2), zone: false,
      tricycles: [{ x: p[0], y: p[1], grand: true, fantome: !c.online || d.webAvis === 'erreur' }] });
  }
  /* Message seul (chargement, échec, lien indisponible, course close) : même gabarit */
  function message(c, icone, couleur, titre, texte, action) {
    return '<div class="pw pw-seul">' + tete(c) + '<main class="pw-message">' +
      (icone === 'attente-tourne' ? ui.spinner(56) : '<span class="icone-ronde ' + couleur + '">' + ic(icone, 32) + '</span>') +
      '<h1>' + c.t(titre) + '</h1>' + (texte ? '<p>' + c.t(texte) + '</p>' : '') + (action || '') + '</main>' + pied(c) + '</div>';
  }
  E.web_partage = function (c, d) {
    var s = d.web || 'acceptee';
    if (s === 'chargement') return message(c, 'attente-tourne', '', 'web.chargement', '');
    if (s === 'echec') return message(c, c.online ? 'erreur' : 'horsreseau', c.online ? 'rouge' : 'gris', 'web.echecTitre', c.online ? 'web.echecTexte' : 'web.echecHl',
      '<button type="button" class="btn btn-p" data-act="webRelire">' + ic('actualiser', 22) + '<span>' + c.t('web.reessayer') + '</span></button>');
    /* Lien expiré ou inconnu (404 SHARE_LINK_NOT_FOUND) : une seule page, qui ne dit rien de la course */
    if (s === 'indisponible') return message(c, 'info', 'gris', 'web.indispoTitre', 'web.indispoTexte');
    if (s === 'terminee') return message(c, 'valide', 'vert', 'web.st.terminee', 'web.st.termineeTexte');
    if (s === 'annulee') return message(c, 'fermer', 'gris', 'web.st.annulee', 'web.st.annuleeTexte');
    var st = STATUT[s] || STATUT.acceptee;
    var large = c.w >= 900;
    var heure = d.webHeure || { acceptee: '10:25', surplace: '10:29', encourse: '10:31' }[s] || '10:24';
    var avis = !c.online ? { ic: 'horsreseau', t: 'web.hl', cl: 'msg-hl' } : (d.webAvis === 'erreur' ? { ic: 'erreur', t: 'web.actualiserEchec', cl: 'msg-err' } : null);
    var chauffeur = s === 'recherche' ? '' :
      '<div class="chauffeur pw-chauffeur"><span class="avatar" aria-hidden="true">M</span><div><small>' + c.t('web.chauffeur') + '</small><b>Modou</b>' +
      '<span>' + c.t('p.suivi.tricycle', { n: '02' }) + ' · DEMO-ZG-02</span></div></div>';
    var position;
    if (s === 'recherche') position = '';
    else if (d.webSansPos) position = '<p class="msg msg-info grand pw-sanspos">' + ic('repere', 22) + '<span>' + c.t('web.sansPosition') + '</span></p>';
    else position = '<section class="pw-carte" aria-label="' + ui.esc(c.t('web.carteA11y', { h: heure })) + '">' +
      '<div class="pw-plan" aria-hidden="true">' + plan(c, d, s, large) + '<span class="pw-attrib">' + c.t('web.attribution') + '</span></div>' +
      '<p class="pw-releve">' + ic('horloge', 22) + '<span>' + c.t('web.releve', { h: '<b>' + heure + '</b>' }) + '</span></p></section>';
    return '<div class="pw' + (position && !d.webSansPos ? '' : ' sans-carte') + '">' + tete(c) + '<main class="pw-corps">' +
      (avis ? '<p class="msg ' + avis.cl + ' pw-avis" role="status">' + ic(avis.ic, 22) + '<span>' + c.t(avis.t, { h: heure }) + '</span></p>' : '') +
      '<div class="pw-statut" role="status">' + ic(st[0], 28) + '<div><h1>' + c.t(st[1]) + '</h1><p>' + c.t(st[2]) + '</p></div></div>' +
      chauffeur + position +
      '<button type="button" class="btn btn-s pw-actualiser" data-act="webRelire"' + (c.online ? '' : ' disabled aria-disabled="true"') + '>' + ic('actualiser', 22) + '<span>' + c.t('web.actualiser') + '</span></button>' +
      '</main>' + pied(c) + '</div>';
  };
})();
