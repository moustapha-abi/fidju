/* FIDJU — prototype : parcours 14, partage du trajet par lien (L1-RID-04, issue #822, proposition 75).
   Hors des sept parcours clés. Les règles non décidées sont des questions ouvertes (README) ; l'écran montre l'option la plus prudente. */
(function () {
  window.ACTS_EXT = window.ACTS_EXT || {};
  var A = window.ACTS_EXT;
  function online() { return window.FIDJU.etat.online; }
  function normalise(s) { return (s || '').replace(/[\s.\-()\u00a0\u202f]/g, '').replace(/^(\+221|00221|221(?=\d{9}$))/, ''); }

  /* Doute gardé : après « Réponse non reçue », le premier SMS peut être parti. Seule une réponse qui établit le résultat
     (SMS envoyé, ou lien créé sans SMS) le lève : ni un réessai en échec, ni la sortie de l'écran, qui garde alors le numéro. */
  function oublie(d) { d.ptEtat = null; if (!d.ptDoute) d.ptNum = ''; }
  /* L'étape et l'heure du suivi d'origine sont gardées : « Retour au suivi » ramène au parcours appelant (1, 6 ou 14) */
  A.partagerDepuis = function (v, d) {
    var S = window.FIDJU.etat, h = window.PARCOURS.filter(function (p) { return p.id === S.pid; })[0].etapes[S.step].heure;
    d.ptDepuis = v; d.ptRetour = S.step; d.ptHeure = typeof h === 'function' ? h(d) : h; oublie(d);
  };
  A.partagerSms = function (v, d) { d.ptEtat = null; return 'pt-numero'; };
  A.partagerAutre = function (v, d) { if (!online()) return false; d.ptEtat = null; return 'pt-prepare'; };
  A.partagerRetour = function (v, d) { oublie(d); return window.ECRANS.ptEtape(d); };
  A.partagerEnvoyer = function (v, d) {
    var el = document.getElementById('pt-tel');
    if (el) d.ptNum = el.value.trim();
    if (!online()) return false;
    if (!/^\d{9}$/.test(normalise(d.ptNum))) { d.ptEtat = 'invalide'; return false; }
    d.ptEtat = null;
    return 'pt-envoi';
  };
  A.webRelire = function (v, d) {
    if (!online()) return false;
    d.webAvis = null;
    if (d.web === 'echec') d.web = 'acceptee';
  };

  /* Saisie du numéro : la ligne de raison et le bouton suivent sans refaire le rendu (le champ garde le focus) */
  document.addEventListener('input', function (ev) {
    var el = ev.target;
    if (!el || !el.hasAttribute || !el.hasAttribute('data-pt-tel')) return;
    var S = window.FIDJU.etat, t = window.FIDJU.t;
    S.d.ptNum = el.value;
    if (S.d.ptEtat === 'invalide' || S.d.ptEtat === 'erreur') {
      S.d.ptEtat = null;
      var err = document.getElementById('pt-err'); if (err) err.remove();
      el.removeAttribute('aria-invalid'); el.closest('.champ').classList.remove('err');
    }
    var complet = /^\d{9}$/.test(normalise(el.value));
    var b = document.querySelector('[data-pt-ok]');
    if (b) { var non = !complet || !S.online || S.d.ptEtat === 'trop'; b.disabled = non; b.setAttribute('aria-disabled', String(non)); }
    var rs = document.getElementById('pt-raison');
    if (rs && S.online && !S.d.ptEtat) rs.innerHTML = '<p class="msg msg-info grand" role="status">' + ic(complet ? 'valide' : 'info', 22) + '<span>' + t(complet ? 'p.partage.pret' : 'p.partage.vide') + '</span></p>';
  });

  function e(app, ecran, titre, note, plus) {
    var o = { app: app, ecran: ecran, titre: titre, heure: function (d) { return d.ptHeure || '10:25'; }, note: note }, k;
    for (k in plus) o[k] = plus[k];
    return o;
  }
  var HL = 'Sans réseau : aucun lien ne peut être créé. Rien n’est envoyé et rien n’est gardé pour plus tard (question ouverte).';
  var NUM = '77 000 00 21';
  function web(etat, plus) {
    return function (d) { d.web = etat; d.webSansPos = false; d.webAvis = null; d.webHeure = null; if (plus) for (var k in plus) d[k] = plus[k]; };
  }
  var PAGE_VARIANTES = [
    { label: 'Position pas encore disponible', go: 'pw-sanspos' },
    { label: 'Actualisation en échec (erreur ou trop de demandes)', go: 'pw-avis', erreur: true },
    { label: 'Perte de réseau', net: false, go: 'pw-acceptee', erreur: true },
    { label: 'Course en attente d’un chauffeur', go: 'pw-recherche' },
    { label: 'Course annulée', go: 'pw-annulee' },
    { label: 'Lien expiré ou inconnu', go: 'pw-indispo', erreur: true },
    { label: 'Chargement', go: 'pw-chargement' },
    { label: 'Page impossible à charger', go: 'pw-echec', erreur: true },
    { label: 'Voir sur un grand écran (1280 px)', go: 'pw-acceptee', set: { webLarge: true } },
    { label: 'Revenir au format téléphone', go: 'pw-acceptee', set: { webLarge: false } }
  ];

  window.PARCOURS.push({
    id: 'p14', num: 14, titre: 'Partage du trajet par lien', acteur: 'Passager, puis le proche', appareils: ['tel'],
    resume: 'Depuis le suivi, le passager envoie le lien par SMS à un proche ou le partage avec une application de son téléphone. Le proche suit la course sur une page web, sans compte.',
    erreurs: ['Numéro non valable', 'Sans réseau', 'Erreur, réponse non reçue, trop de demandes', 'Course plus en cours', 'Lien expiré ou inconnu'],
    init: function () { return { dest: 'marche', paiement: 'wave', origine: 'app', ptDepuis: 'acceptee', ptEtat: null, ptDoute: false, ptNum: '', web: 'acceptee', webLarge: false }; },
    chemin: ['pt-suivi-acceptee', 'pt-choix', 'pt-numero', 'pt-envoi', 'pt-envoye', 'pw-acceptee', 'pw-surplace', 'pw-encourse', 'pw-terminee', 'pw-indispo'],
    etapes: {
      'pt-suivi-acceptee': e('pas', 'p_suivi_acceptee', 'Suivi : le chauffeur arrive', '« Partager mon trajet » est sur les trois écrans de suivi.', { statut: 'ACCEPTEE', set: { ptDepuis: 'acceptee', ptRetour: null },
        variantes: [{ label: 'Depuis « Sur place »', go: 'pt-suivi-surplace' }, { label: 'Depuis « En course »', go: 'pt-suivi-encourse' }] }),
      'pt-suivi-surplace': e('pas', 'p_suivi_surplace', 'Suivi : chauffeur sur place', 'Même action.', { statut: 'SUR_PLACE', heure: '10:29', set: { ptDepuis: 'surplace', ptRetour: null } }),
      'pt-suivi-encourse': e('pas', 'p_suivi_encourse', 'Suivi : en course', 'Même action. L’annulation n’est plus proposée.', { statut: 'EN_COURSE', heure: '10:31', set: { ptDepuis: 'encourse', ptRetour: null } }),
      'pt-choix': e('pas', 'pt_choix', 'Partager : choix', 'Ce que verra le proche est écrit avant tout envoi. Deux moyens : SMS envoyé par FIDJU, ou partage par une application du téléphone.', { hl: HL,
        variantes: [{ label: 'Partage par une autre application', go: 'pt-prepare' }, { label: 'Sans réseau', net: false, go: 'pt-choix', erreur: true },
          { label: 'Erreur du serveur', go: 'pt-choix', set: { ptEtat: 'erreur' }, erreur: true }, { label: 'Trop de demandes (429)', go: 'pt-choix', set: { ptEtat: 'trop' }, erreur: true },
          { label: 'Course plus en cours (409)', go: 'pt-inactive', erreur: true }] }),
      'pt-numero': e('pas', 'pt_numero', 'Numéro du proche', 'Saisissez 77 000 00 21 (fictif). Le texte du SMS est montré avant l’envoi ; il reste à valider.', { hl: HL,
        set: function (d) { if (d.ptEtat == null && !d.ptNum) d.ptNum = NUM; },
        variantes: [{ label: 'Champ vide', go: 'pt-vide', erreur: true }, { label: 'Numéro non valable', go: 'pt-invalide', erreur: true },
          { label: 'Sans réseau', net: false, go: 'pt-numero', erreur: true }] }),
      'pt-vide': e('pas', 'pt_numero', 'Champ vide', 'Bouton inactif avec sa raison.', { set: { ptEtat: null, ptDoute: false, ptNum: '' } }),
      'pt-invalide': e('pas', 'pt_numero', 'Numéro non valable', 'Refus local ou du serveur (INVALID_PHONE_NUMBER).', { set: { ptEtat: 'invalide', ptDoute: false, ptNum: '77 000 00' } }),
      'pt-envoi': e('pas', 'pt_envoi', 'Envoi en cours', 'La demande porte une clé d’idempotence : un renvoi n’envoie pas un second lien.', { set: function (d) { if (!d.ptNum) d.ptNum = NUM; },
        evt: { label: 'Le serveur envoie le SMS', go: 'pt-envoye', set: { ptEtat: null } },
        variantes: [{ label: 'Lien créé, SMS non parti', go: 'pt-sans-sms', erreur: true },
          { label: 'Erreur du serveur', go: 'pt-numero', set: { ptEtat: 'erreur' }, erreur: true },
          { label: 'Réponse non reçue', go: 'pt-numero', set: { ptDoute: true }, erreur: true },
          { label: 'Trop de demandes (429)', go: 'pt-numero', set: { ptEtat: 'trop' }, erreur: true },
          { label: 'Course plus en cours (409)', go: 'pt-inactive', erreur: true }] }),
      'pt-envoye': e('pas', 'pt_envoye', 'SMS envoyé', 'Le numéro est rappelé pour que le passager le vérifie. « Envoyé » ne veut pas dire « reçu » : l’écran le dit.', { set: { ptDoute: false },
        evt: { label: 'Le proche ouvre le lien', go: 'pw-acceptee' } }),
      'pt-sans-sms': e('pas', 'pt_sans_sms', 'SMS non parti', 'smsSent = false au contrat : le lien existe, le passager peut le partager lui-même.', { set: { ptDoute: false } }),
      'pt-prepare': e('pas', 'pt_prepare', 'Préparation du lien', 'Le lien est créé par le cœur avant d’ouvrir la feuille de partage.', { evt: { label: 'Le lien est prêt', go: 'pt-feuille' } }),
      'pt-feuille': e('pas', 'pt_feuille', 'Feuille de partage du téléphone', 'Composant du système (simulé). L’app ne sait pas si le message est parti : elle ne l’affirme jamais et revient au choix.', {}),
      'pt-inactive': e('pas', 'pt_inactive', 'Course plus en cours', '409 RIDE_NOT_ACTIVE : course terminée, payée ou annulée. « Voir ma course » relit la course : le prototype montre le cas d’une course terminée, les variantes les deux autres.', {
        variantes: [{ label: '« Voir ma course » : course payée', go: 'payee' }, { label: '« Voir ma course » : course annulée', go: 'annulee-operateur' }] }),
      'pw-acceptee': e('web', 'web_partage', 'Page du proche : chauffeur en route', 'Statut, prénom du chauffeur, tricycle, position et heure du relevé. Aucun numéro, aucun nom du passager, aucune adresse, aucun prix, aucun temps d’arrivée.', { statut: 'ACCEPTEE', set: web('acceptee'), variantes: PAGE_VARIANTES,
        evt: { label: 'Le chauffeur arrive au départ', go: 'pw-surplace' } }),
      'pw-surplace': e('web', 'web_partage', 'Page du proche : sur place', '', { statut: 'SUR_PLACE', set: web('surplace'), evt: { label: 'La course démarre', go: 'pw-encourse' } }),
      'pw-encourse': e('web', 'web_partage', 'Page du proche : en course', '', { statut: 'EN_COURSE', set: web('encourse'), evt: { label: 'La course se termine', go: 'pw-terminee' } }),
      'pw-terminee': e('web', 'web_partage', 'Page du proche : course terminée', 'Plus de chauffeur ni de position. Ce message reste servi 15 minutes après la fin de la course, puis le lien n’est plus disponible.', { statut: 'TERMINEE', set: web('terminee'),
        evt: { label: '15 minutes après la fin de la course : le lien expire', go: 'pw-indispo' } }),
      'pw-indispo': e('web', 'web_partage', 'Page du proche : lien indisponible', '404 SHARE_LINK_NOT_FOUND. Le lien est valable 2 heures au plus et s’arrête 15 minutes après la fin de la course : même page pour un lien expiré ou inconnu, sans rien dire de la course.', { set: web('indisponible') }),
      'pw-annulee': e('web', 'web_partage', 'Page du proche : course annulée', 'Ni motif, ni auteur. Reste affichée 15 minutes, comme « Course terminée ».', { statut: 'ANNULEE', set: web('annulee') }),
      'pw-recherche': e('web', 'web_partage', 'Page du proche : en attente d’un chauffeur', 'Cas d’une course revenue sans chauffeur après le partage.', { statut: 'RECHERCHE', set: web('recherche') }),
      'pw-sanspos': e('web', 'web_partage', 'Page du proche : pas de position', 'lastPosition absent.', { statut: 'ACCEPTEE', set: web('acceptee', { webSansPos: true }) }),
      'pw-avis': e('web', 'web_partage', 'Page du proche : actualisation en échec', 'Les dernières informations restent, avec leur heure ; le repère est grisé.', { statut: 'ACCEPTEE', set: web('acceptee', { webAvis: 'erreur' }) }),
      'pw-chargement': e('web', 'web_partage', 'Page du proche : chargement', '', { set: web('chargement') }),
      'pw-echec': e('web', 'web_partage', 'Page du proche : chargement impossible', '', { set: web('echec') })
    }
  });

  /* Étapes prêtées entre parcours (marquées « emprunt », hors de la matrice de couverture) : une étape déjà présente n'est jamais remplacée */
  function preter(source, cible, app) {
    Object.keys(source).forEach(function (k) {
      if (cible.etapes[k]) return;
      var copie = { emprunt: true }, c;
      for (c in source[k]) copie[c] = source[k][c];
      if (app && copie.app === 'tel') copie.app = app;
      cible.etapes[k] = copie;
    });
  }
  function parcours(id) { return window.PARCOURS.filter(function (p) { return p.id === id; })[0]; }
  var p1 = parcours('p1'), p6 = parcours('p6'), p14 = parcours('p14');

  /* Le bouton « Partager mon trajet » des écrans de suivi des parcours 1 et 6 ouvre le partage dans le parcours en cours */
  var partage = {};
  Object.keys(p14.etapes).forEach(function (k) { partage[k] = p14.etapes[k]; });
  preter(partage, p1);
  preter(partage, p6);

  /* En retour, les étapes du parcours 1 servent à « Alerte » et « Annuler » des suivis du parcours 14, et à « Voir ma course »
     (parcours 14 et 6). L'état de départ reprend celui du parcours 1, complété par celui du parcours. */
  [[p14, 'pas'], [p6]].forEach(function (x) {
    var p = x[0], init = p.init;
    preter(p1.etapes, p, x[1]);
    p.init = function () { var d = p1.init(), o = init(), k; for (k in o) d[k] = o[k]; return d; };
  });
})();
