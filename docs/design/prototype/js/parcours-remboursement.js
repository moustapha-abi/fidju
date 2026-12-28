/* FIDJU — prototype : parcours 12, remboursement d'une course (L1-PAY-03, issue #813).
   Écrans dans ecrans-remboursement.js, textes dans i18n.js (clés bo.rb.* et p.rb.*), choix et questions dans la proposition 73 du README de design. */
(function () {
  var MOTIF = 'Réclamation du passager (exemple fictif)';
  var DETAIL = 'Espèces remises au passager par le support, au bureau (exemple fictif)';

  /* État de départ d'une étape : chaque étape repose ses valeurs, pour s'ouvrir seule par son adresse */
  function etat(plus) {
    return function (d) {
      var base = { rbRole: 'support', rbCas: 'wave', rbCible: null, rbComment: null, rbOp: 0, rbRembs: [], rbSansMessage: false, rbMotif: MOTIF, rbDetail: DETAIL, rbHist: null, rbLecture: null, rbErr: null, rbPartiel: false, rbMontant: '', rbSansReponse: false, rbDefile: null, rbRecu: null };
      var k;
      for (k in base) d[k] = base[k];
      for (k in plus) d[k] = plus[k];
      if (d.rbHist) window.RB_POSER(d);
    };
  }

  window.ACTS_EXT = window.ACTS_EXT || {};
  var A = {
    rbOuvrir: function (v, d) { d.rbOp = (d.rbOp || 0) + 1; d.rbCible = v; d.rbDefile = null; d.rbErr = null; d.rbHist = null; d.rbComment = v === 'w' ? (d.rbComment || null) : 'manuel'; return 'rb-form'; },
    rbComment: function (v, d) { d.rbComment = v; d.rbErr = null; return false; },
    rbVerifier: function (v, d) {
      var e = {};
      var wave = (d.rbCas || 'wave') === 'wave';
      var man = !wave || d.rbComment === 'manuel';
      if (wave && !d.rbComment) e.mode = true;
      if (!(d.rbMotif || '').trim()) e.motif = true;
      if (man && !(d.rbDetail || '').trim()) e.detail = true;
      if (d.rbPartiel) { var n = /^\d+$/.test(d.rbMontant || '') ? +d.rbMontant : 0; if (n < 1 || n > window.RB_RESTE(d)) e.montant = true; }
      d.rbErr = Object.keys(e).length ? e : null;
      return d.rbErr ? false : 'rb-confirme';
    },
    rbEnvoyer: function () { return 'rb-envoi'; },
    rbManuel: function (v, d) { d.rbComment = 'manuel'; d.rbDetail = ''; return 'rb-form'; },
    rbActualiser: function (v, d) {
      if (d.rbLecture) { d.rbLecture = null; return false; }
      return d.rbHist === 'attente' ? 'rb-ok' : false;
    },
    rbAccueil: function () { return false; }
  };
  for (var nom in A) window.ACTS_EXT[nom] = A[nom];

  document.addEventListener('input', function (ev) {
    var el = ev.target, k = el && el.getAttribute && el.getAttribute('data-rb');
    if (!k) return;
    window.FIDJU.etat.d[{ 'rb-motif': 'rbMotif', 'rb-detail': 'rbDetail', 'rb-montant': 'rbMontant' }[k]] = el.value;
  });

  /* Le volet s'ouvre sur la section utile (comme un défilement de l'agent) */
  function placer() {
    var z = document.querySelector('[data-rb-defile]');
    if (!z || z.getAttribute('data-fait')) return;
    var cible = z.getAttribute('data-rb-defile') === 'bas' ? null : document.getElementById(z.getAttribute('data-rb-defile'));
    z.setAttribute('data-fait', '1');
    z.scrollTop = cible ? cible.offsetTop - z.offsetTop - 12 : z.scrollHeight;
  }
  new MutationObserver(placer).observe(document.getElementById('racine'), { childList: true, subtree: true });
  /* La police change les hauteurs : on replace après son chargement */
  if (document.fonts && document.fonts.addEventListener) document.fonts.addEventListener('loadingdone', function () {
    var z = document.querySelector('[data-rb-defile]');
    if (z) { z.removeAttribute('data-fait'); placer(); }
  });

  var s = 'PAYEE';
  function bo(titre, ecran, set, note, plus) {
    var e = { app: 'bo', ecran: ecran, titre: titre, statut: s, set: etat(set), note: note };
    for (var k in plus) e[k] = plus[k];
    return e;
  }
  function tel(titre, set, note, plus) {
    var e = bo(titre, 'p_recu_rembourse', set, note, plus);
    e.app = 'tel';
    e.heure = '11:20';
    return e;
  }
  /* Étapes qui suivent la saisie : elles gardent ce qui a été saisi (ouvertes seules, elles partent de init) */
  function garde(e) { delete e.set; return e; }
  function suite(e, plus) { e.set = function (d) { var k; for (k in plus) d[k] = plus[k]; d.rbLecture = null; d.rbSansMessage = false; if (d.rbHist) window.RB_POSER(d); }; return e; }
  var v = function (label, go, aide, erreur) { return { label: label, go: go, aide: aide, erreur: !!erreur }; };

  /* Réponse simulée selon le mode saisi (createRefund) : par l'API de Wave, le remboursement est en attente ;
     noté à la main (espèces et QR compris), il est effectué dès sa saisie */
  function aLaMain() { var f = window.FIDJU; return !!f && !!window.RB_MANUEL(f.etat.d); }
  function accepte() { return aLaMain() ? 'rb-ok' : 'rb-attente'; }
  function selonMode(e, cle, fn) { Object.defineProperty(e, cle, { get: fn, enumerable: true }); return e; }
  function envoi() {
    var e = garde(bo('Envoi en cours', 'rb_envoi', {}, 'Volet verrouillé. Le back-office envoie toujours une clé d\'idempotence, gardée tant que la réponse n\'est pas connue. La réponse simulée suit le mode saisi.'));
    selonMode(e, 'evt', function () {
      return { label: aLaMain() ? 'Le serveur répond : remboursement effectué (noté à la main)' : 'Le serveur répond : remboursement en attente de Wave', go: accepte() };
    });
    /* Les réponses propres à Wave ne sont proposées que pour un remboursement par son API */
    return selonMode(e, 'variantes', function () {
      var wave = !aLaMain();
      return [
        wave && v('Refus de Wave ensuite', 'rb-echec', null, true), wave && v('Pas de réponse de Wave ensuite', 'rb-echec-muet', null, true), v('Déjà en attente (409 REFUND_PENDING)', 'rb-r-pending', null, true),
        v('Déjà remboursé (422)', 'rb-r-deja', null, true), v('Paiement non réussi (409)', 'rb-r-paiement', null, true), wave && v('Wave ne rembourse pas (422)', 'rb-r-fournisseur', null, true),
        wave && v('Fournisseur en erreur (502)', 'rb-r-502', null, true), v('Réponse non reçue', 'rb-r-incertain', null, true), v('Erreur du serveur (500)', 'rb-r-serveur', null, true), v('Accès refusé (403)', 'rb-r-403', null, true)
      ].filter(Boolean);
    });
  }
  function incertain() {
    var e = garde(bo('Réponse non reçue', 'rb_r_incertain', {}, 'Même clé d\'idempotence au renvoi : le serveur rend le remboursement déjà créé.'));
    return selonMode(e, 'variantes', function () { return [v('Renvoyer : la demande avait abouti', accepte())]; });
  }
  /* « Fermer », « Annuler », « Retour à la course » et « Relire la course » : les remboursements déjà faits restent */
  function retour() {
    var e = garde(bo('Retour à la course', 'rb_detail', {}, 'La course relue garde ses remboursements : un paiement déjà remboursé ne propose plus «\u00a0Rembourser\u00a0». Pour repartir de zéro, ouvrir l\'étape 1.'));
    e.set = function (d) { d.rbLecture = null; d.rbErr = null; d.rbDefile = null; d.rbSansMessage = true; };
    return e;
  }
  /* Résultats : ils gardent le paiement, le motif et le détail saisis */
  function resultat(titre, ecran, set, note, plus) { return suite(bo(titre, ecran, {}, note, plus), set); }

  window.PARCOURS.push({
    id: 'p12', num: 12, titre: 'Remboursement d\'une course', acteur: 'Support et administrateur', appareils: ['bo', 'tel'],
    resume: 'Depuis le détail d\'une course payée, le support rembourse un paiement avec un motif : par Wave si l\'API le permet, sinon en notant un remboursement fait à la main. La course reste «\u00a0Payée\u00a0», l\'historique garde chaque tentative et le passager reçoit un SMS et son reçu montre la date et le montant.',
    erreurs: ['Champs manquants', 'Refus de Wave ou pas de réponse', 'Remboursement déjà en attente ou déjà fait', 'Réponse non reçue', 'Erreur du serveur', 'Accès refusé', 'Rôle sans l\'action', 'Reçu hors ligne'],
    init: function () { var d = {}; etat({})(d); return d; },
    chemin: ['rb-course', 'rb-form', 'rb-confirme', 'rb-envoi', 'rb-attente', 'rb-ok', 'rb-sms', 'rb-recu'],
    etapes: {
      'rb-course': bo('Détail de la course payée (support)', 'rb_detail', {}, 'Volet de détail existant : chaque paiement réussi porte «\u00a0Rembourser\u00a0», puis vient l\'historique des remboursements de la course (listRefunds).', { variantes: [
        v('Paiement en espèces', 'rb-course-especes'), v('Payée en deux parts (Wave et espèces)', 'rb-course-mixte', 'Un bouton par paiement : le remboursement porte sur un paiement (contrat).'),
        v('Administrateur', 'rb-course-admin', 'L\'API ne lui ouvre pas encore la course : voir proposition 73.'), v('Opérateur ou gestionnaire : sans l\'action', 'rb-course-operateur'),
        v('Déjà remboursée', 'rb-course-rembourse'), v('Historique en lecture', 'rb-hist-chargement'), v('Historique non lu', 'rb-hist-erreur', null, true)] }),
      'rb-retour': retour(),
      'rb-form': garde(bo('Saisie : montant, motif, mode', 'rb_form', {}, 'Montant total du paiement, non modifiable tant que le remboursement partiel n\'est pas décidé (contrat). Pour un paiement Wave en ligne, deux modes ; le motif est obligatoire.', { hl: 'Réseau coupé : «\u00a0Vérifier\u00a0» est inactif, rien ne part.', variantes: [
        v('Wave non choisi et motif vide', 'rb-form-erreurs', null, true), v('Remboursement noté à la main', 'rb-form-manuel'), v('Paiement en espèces', 'rb-form-especes'), v('Paiement déclaré par QR', 'rb-form-qr'),
        v('Variante non retenue : montant partiel', 'rb-form-partiel', 'R1 A : remboursement total seulement.')] })),
      'rb-confirme': garde(bo('Confirmation', 'rb_confirme', {}, 'Récapitulatif et effets avant tout envoi. Le bouton dit ce qui se passe : «\u00a0Demander\u00a0» (Wave) ou «\u00a0Enregistrer\u00a0» (à la main).', { variantes: [
        v('Confirmation d\'un remboursement en espèces', 'rb-confirme-especes')] })),
      'rb-envoi': envoi(),
      'rb-attente': suite(bo('En attente de Wave', 'rb_detail', {}, 'Le montant est réservé : plus de bouton «\u00a0Rembourser\u00a0» sur ce paiement. «\u00a0Actualiser\u00a0» relit la course.', { evt: { label: 'Wave confirme le remboursement', go: 'rb-ok' } }), { rbHist: 'attente', rbDefile: null }),
      'rb-ok': resultat('Remboursement effectué', 'rb_detail', { rbHist: 'ok', rbDefile: null }, 'Date, auteur, motif. Par Wave : référence du remboursement. À la main : le détail saisi, sans référence. La course reste «\u00a0Payée\u00a0».', { evt: { label: 'Le passager reçoit le SMS', go: 'rb-sms' }, variantes: [
        v('Exemple : espèces notées à la main', 'rb-ok-manuel')] }),
      'rb-sms': suite(tel('SMS au passager', {}, 'R3 B : envoyé quand le remboursement est effectué (après la confirmation de Wave, ou dès la saisie à la main). Date et montant seulement, sans accent (ADR 0062). Aucun SMS en attente ou en échec, ni sans numéro connu.', { ecran: 'p_sms_rembourse', evt: { label: 'Le passager ouvre son reçu', go: 'rb-recu' } }), {}),
      'rb-recu': suite(tel('Reçu du passager avec le remboursement', {}, 'Date et montant seulement : ni motif, ni mode, ni auteur (contrat, ReceiptRefund). Le montant principal reste le montant payé.', { hl: 'Reçu gardé sur le téléphone : un remboursement plus récent peut manquer.', variantes: [
        v('Course payée en espèces', 'rb-recu-especes'), v('Non retenue : deux remboursements partiels', 'rb-recu-partiel'), v('Payée en deux parts', 'rb-recu-mixte', 'R6 B : une ligne par part.'), v('Chargement', 'rb-recu-chargement'), v('Erreur de lecture', 'rb-recu-erreur', null, true)] }), { rbRecu: null }),

      'rb-course-especes': bo('Détail : paiement en espèces', 'rb_detail', { rbCas: 'especes', rbComment: 'manuel' }, 'Même volet, sans référence Wave.'),
      'rb-course-mixte': bo('Détail : deux parts', 'rb_detail', { rbCas: 'mixte', rbComment: 'manuel', rbDefile: 'rb-pay' }, 'Deux paiements, deux boutons. L\'ordre de remboursement des parts reste une question ouverte (ADR 0081, question 9) : aucun ordre n\'est imposé.'),
      'rb-course-admin': bo('Détail vu par l\'administrateur', 'rb_detail', { rbRole: 'admin' }, 'Même volet que le support. Manque au contrat : getRide et listRides n\'ouvrent pas la course à l\'administrateur (proposition 73, question à l\'architecte).'),
      'rb-course-operateur': bo('Détail vu par l\'opérateur', 'rb_detail', { rbRole: 'operateur', rbHist: 'ok', rbSansMessage: true }, 'Ni bouton ni historique : listRefunds et createRefund sont réservés au support et à l\'administrateur. La ligne «\u00a0Remboursé\u00a0» vient du paiement. Même vue pour le gestionnaire de flotte.'),
      'rb-course-rembourse': bo('Détail : déjà remboursée', 'rb_detail', { rbHist: 'ok', rbSansMessage: true, rbDefile: 'rb-pay' }, 'Aucun second remboursement proposé.'),
      'rb-hist-chargement': bo('Historique en lecture', 'rb_detail', { rbLecture: 'chargement' }, 'La section se charge seule, le reste du volet est utilisable.'),
      'rb-hist-erreur': bo('Historique non lu', 'rb_detail', { rbLecture: 'erreur' }, 'L\'échec reste dans sa section, avec «\u00a0Réessayer\u00a0». Le bouton «\u00a0Rembourser\u00a0» suit le paiement, que le serveur contrôle de toute façon.'),
      'rb-form-erreurs': bo('Saisie incomplète', 'rb_form', { rbComment: null, rbMotif: '', rbErr: { mode: true, motif: true } }, 'Erreurs par champ, avec icône et phrase.'),
      'rb-form-manuel': bo('Saisie : noté à la main', 'rb_form', { rbComment: 'manuel', rbDefile: 'bas' }, 'Un seul champ libre pour le moyen, la personne et la référence : le contrat n\'a que manualDetails.'),
      'rb-form-especes': bo('Saisie : espèces', 'rb_form', { rbCas: 'especes', rbComment: 'manuel', rbCible: 'e', rbDetail: '' }, 'Pas de choix de mode pour des espèces.'),
      'rb-form-qr': bo('Saisie : Wave déclaré par QR', 'rb_form', { rbCas: 'qr', rbComment: 'manuel', rbCible: 'q', rbDetail: '' }, 'Sans référence de transaction : à la main seulement (contrat).'),
      'rb-form-partiel': bo('Non retenue : montant partiel', 'rb_form', { rbPartiel: true, rbMontant: '100' }, 'Non retenue (R1 A) ; le contrat la refuse (422 REFUND_PARTIAL_NOT_ALLOWED).'),
      'rb-confirme-especes': bo('Confirmation : espèces', 'rb_confirme', { rbCas: 'especes', rbComment: 'manuel', rbCible: 'e' }, 'La remise de caisse n\'est pas modifiée (contrat) ; la story laisse la question ouverte.'),
      'rb-ok-manuel': bo('Enregistré à la main', 'rb_detail', { rbCas: 'especes', rbComment: 'manuel', rbHist: 'ok' }, 'Pas de référence : le détail saisi la porte.'),
      'rb-echec': resultat('Échec : refus de Wave', 'rb_detail', { rbHist: 'echec', rbSansReponse: false, rbDefile: 'bas' }, 'Cause rendue par le serveur (failureReason, exemple fictif). La réservation est levée.', { variantes: [v('La nouvelle tentative aboutit', 'rb-echec-ok')] }),
      'rb-echec-muet': resultat('Échec : pas de réponse de Wave', 'rb_detail', { rbHist: 'echec', rbSansReponse: true, rbDefile: 'bas' }, 'Proposition : faire vérifier dans Wave avant de réessayer. Risque de double remboursement signalé à l\'architecte (proposition 73).'),
      'rb-echec-ok': resultat('Après la nouvelle tentative', 'rb_detail', { rbHist: 'echec-ok', rbDefile: 'rb-hist' }, 'L\'échec reste dans l\'historique, au-dessous de la tentative effectuée. Un seul remboursement effectué.'),
      'rb-r-pending': garde(bo('Refus : déjà en attente', 'rb_r_pending', {}, '409 REFUND_PENDING.')),
      'rb-r-deja': garde(bo('Refus : déjà remboursé', 'rb_r_deja', {}, '422 REFUND_AMOUNT_EXCEEDED.')),
      'rb-r-paiement': garde(bo('Refus : paiement non réussi', 'rb_r_paiement', {}, '409 REFUND_NOT_ALLOWED.')),
      'rb-r-fournisseur': garde(bo('Refus : Wave ne rembourse pas', 'rb_r_fournisseur', {}, '422 REFUND_PROVIDER_NOT_SUPPORTED. Tant que la documentation Wave n\'est pas confirmée (L0-H3), c\'est la réponse attendue (ADR 0013).')),
      'rb-r-502': garde(bo('Fournisseur en erreur', 'rb_r_502', {}, '502 PAYMENT_PROVIDER_ERROR.')),
      'rb-r-incertain': incertain(),
      'rb-r-serveur': garde(bo('Erreur du serveur', 'rb_r_serveur', {}, '500 : traité comme une réponse non reçue.')),
      'rb-r-403': garde(bo('Accès refusé', 'rb_r_403', {}, '403 : rôle retiré depuis l\'ouverture de la page. Une session expirée garde le message commun et «\u00a0Se reconnecter\u00a0».')),
      'rb-recu-especes': tel('Reçu : espèces', { rbCas: 'especes' }, 'Sans référence de transaction.'),
      'rb-recu-partiel': tel('Reçu : deux remboursements (exemple)', { rbPartiel: true }, 'Une ligne par remboursement et le total. Les montants partiels illustrent la variante non retenue (R1 A).'),
      'rb-recu-mixte': tel('Reçu : payée en deux parts', { rbCas: 'mixte', rbComment: 'manuel', rbCible: 'e' }, 'R6 B : une ligne par part, avec son montant. Exemple : la part en espèces est remboursée.'),
      'rb-recu-chargement': tel('Reçu : chargement', { rbRecu: 'chargement' }, 'Lecture du reçu.'),
      'rb-recu-erreur': tel('Reçu : erreur', { rbRecu: 'erreur' }, 'Sans reçu gardé sur le téléphone.')
    }
  });
})();
