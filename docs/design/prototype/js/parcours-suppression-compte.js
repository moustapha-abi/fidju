/* FIDJU — prototype : parcours 10 et 11, suppression du compte passager (L1-ACC-03, issue #808, proposition 78).
   Hors des sept parcours clés. Règles tranchées le 28 décembre 2026 : 110 C, 111 A, 113 A, 114 A, 116 A. */
(function () {
  window.ACTS_EXT = window.ACTS_EXT || {};
  var A = window.ACTS_EXT;
  function online() { return window.FIDJU.etat.online; }

  /* supDoute : un envoi est resté sans réponse. Seule une réponse du serveur (acceptation ou refus motivé) le lève ;
     ni un renvoi en cours, ni une erreur du serveur, ni le retour à « Compte » */
  A.supOuvrir = function (v, d) { d.supEtat = d.supDoute ? 'incertain' : null; };
  A.supAnnuler = function () {};
  A.supConfirmer = function (v, d) {
    if (!online()) return false;
    d.supEtat = 'envoi'; return 'sc-envoi';
  };

  A.boRechercher = function (v, d) {
    var s = (document.getElementById('sup-rech').value || '').replace(/[\s\u00a0]/g, '');
    d.supAvis = false; /* le bandeau de résultat s'efface ; la demande lancée (supRef) reste au suivi */
    d.boRecherche = !/^7\d{8}$/.test(s) ? 'invalide' : (s === '770000012' ? 'trouve' : 'aucun');
  };
  A.boOuvrir = function (v, d) { d.boVolet = true; d.boRef = ''; d.boCoche = false; d.boEtat = null; d.supEnvoyee = null; };
  A.boFermer = function (v, d) { d.boVolet = false; d.boEtat = null; };
  A.boCocher = function (v, d) { if (d.boEtat !== 'envoi') d.boCoche = !d.boCoche; };
  A.boLancer = function (v, d) { d.boEtat = 'envoi'; d.supEnvoyee = d.boRef; return 'sb-envoi'; };
  A.boRelire = function (v, d) { d.boListe = null; };

  /* Saisie de la référence : le bouton et la consigne suivent sans refaire le rendu (le champ garde le focus) */
  document.addEventListener('input', function (ev) {
    var el = ev.target;
    if (!el || !el.hasAttribute || !el.hasAttribute('data-sup-ref')) return;
    var d = window.FIDJU.etat.d;
    if (d.boEtat === 'envoi') return; /* référence verrouillée pendant l'envoi */
    d.boRef = el.value.trim();
    var btn = document.querySelector('[data-sup-ok]');
    if (btn) { var pret = !!d.boRef && !!d.boCoche; btn.disabled = !pret; btn.setAttribute('aria-disabled', String(!pret)); }
  });

  function e(app, ecran, titre, note, plus) {
    var o = { app: app, ecran: ecran, titre: titre, heure: '10:24', note: note }, k;
    for (k in plus) o[k] = plus[k];
    return o;
  }
  var NET = { supEtat: null, supDoute: false };

  window.PARCOURS.push({
    id: 'p10', num: 10, titre: 'Suppression du compte passager', acteur: 'Passager', appareils: ['tel'],
    resume: 'Le passager ouvre l’onglet « Compte », confirme la suppression et revient à la connexion. Trois écrans : « Compte », confirmation, résultat.',
    erreurs: ['Sans réseau', 'Erreur du serveur', 'Réponse non reçue', 'Course en cours', 'Course encore à payer'],
    init: function () { return { lienCompte: 'sc-compte' }; },
    chemin: ['sc-accueil', 'sc-compte', 'sc-confirmer', 'sc-envoi', 'sc-fait', 'sc-connexion'],
    etapes: {
      'sc-accueil': e('tel', 'p_accueil', 'Accueil', 'L’onglet « Compte » de la barre basse (ou l’avatar) ouvre le compte en un appui.', {}),
      'sc-compte': e('tel', 'p_sup_compte', 'Compte', '« Supprimer mon compte » avec son pictogramme, à deux appuis de l’accueil. Écran non décrit dans les maquettes : contenu minimal proposé.', {}),
      'sc-confirmer': e('tel', 'p_sup_confirmer', 'Confirmation', '« Supprimer définitivement » (noir) et « Annuler » (blanc, en bas, sous le pouce) : couleur et position différentes. Le rouge reste réservé à l’alerte et aux erreurs. Couper le réseau pour voir le refus : rien n’est mis en file (décision 111 A).',
        { variantes: [
          { label: 'Course en cours', aide: 'Décision 110 C : refus', go: 'sc-course', erreur: true },
          { label: 'Course encore dans les courses non payées', aide: 'Décision 110 C : refus tant qu’elle y est et que le blocage n’est pas levé', go: 'sc-impaye', erreur: true }
        ] }),
      'sc-envoi': e('tel', 'p_sup_confirmer', 'Envoi en cours', 'Les deux boutons sont inactifs. La demande porte une clé d’idempotence : un renvoi n’est traité qu’une fois.',
        { evt: { label: 'Le serveur accepte la demande', go: 'sc-fait', set: NET },
          variantes: [
            { label: 'Erreur du serveur', go: 'sc-confirmer', set: { supEtat: 'erreur' }, erreur: true },
            { label: 'Réponse non reçue (délai ou coupure)', go: 'sc-confirmer', set: { supEtat: 'incertain', supDoute: true }, erreur: true },
            { label: 'Refus : course en cours', go: 'sc-course', set: NET, erreur: true },
            { label: 'Refus : course encore à payer', go: 'sc-impaye', set: NET, erreur: true }
          ] }),
      'sc-course': e('tel', 'p_sup_course', 'Refus : course en cours', 'Décision 110 C. La raison est écrite en français ; le compte reste actif.', { set: NET }),
      'sc-impaye': e('tel', 'p_sup_impaye', 'Refus : course à payer', 'Décision 110 C : le refus dure tant que la course est dans « Courses non payées » et que le blocage n’est pas levé. Une course levée, ou sortie de la liste, ne bloque plus ; le passager n’est pas informé de la levée (ADR 0075).', { set: NET }),
      'sc-fait': e('tel', 'p_sup_fait', 'Compte supprimé', 'Affiché seulement sur réponse du serveur. Les jetons, l’historique en cache et la file locale sont effacés du téléphone. Le délai n’est pas fixé (question ouverte 4).', {}),
      'sc-connexion': e('tel', 'p_sup_connexion', 'Retour à la connexion', 'Écran de saisie du numéro de l’app. Un autre téléphone resté connecté au même compte revient aussi à la connexion à son prochain appel.', {})
    }
  });

  var NEUF = { boRecherche: null, boVolet: false, boEtat: null, boRef: '', boCoche: false, boRole: null, boListe: null, supAvis: false, boRecue: false };
  function avec(o) { var r = {}, k; for (k in NEUF) r[k] = NEUF[k]; for (k in o) r[k] = o[k]; return r; }
  var SAISIE = { boRecherche: 'trouve', boVolet: true, boRef: 'DEMO-SUP-0004', boCoche: true };
  /* Étapes qui suivent le volet : la référence saisie est gardée ; ouvertes directement, elles montrent celle de démonstration */
  function suite(o) {
    return function (d) {
      var ref = d.boRef || SAISIE.boRef, r = avec(o), k;
      for (k in r) d[k] = r[k];
      d.boRef = ref;
    };
  }
  /* Acceptation : la ligne de suivi garde la référence envoyée. supRef et supEnvoyee sont hors de NEUF : ni une recherche
     ni un changement d'étape ne retirent une demande lancée ; « Recommencer » (init) les remet à zéro */
  function accepter(d) {
    var envoyee = d.supEnvoyee;
    suite({ supAvis: true })(d);
    d.supRef = envoyee || d.supRef || d.boRef;
    d.supEnvoyee = null;
  }
  function auVolet(boEtat) { return suite({ boRecherche: 'trouve', boVolet: true, boCoche: true, boEtat: boEtat }); }

  window.PARCOURS.push({
    id: 'p11', num: 11, titre: 'Demande de suppression reçue par courriel', acteur: 'Support client ou administrateur', appareils: ['bo'],
    resume: 'Le support cherche le compte par son numéro, lance la suppression avec le canal « courriel » et la référence, puis suit son état. Le courriel n’est jamais copié.',
    erreurs: ['Numéro incomplet ou sans compte', 'Course en cours', 'Course dans « Courses non payées »', 'Erreur et réponse non reçue', 'Autre rôle : refus'],
    init: function () { return avec({ supRef: null, supEnvoyee: null }); },
    chemin: ['sb-liste', 'sb-trouve', 'sb-volet', 'sb-envoi', 'sb-lancee'],
    etapes: {
      'sb-liste': e('bo', 'bo_sup', 'Demandes de suppression', 'Sous « Support ». Touchez « Rechercher » après avoir saisi 77 000 00 12.',
        { set: avec({}), variantes: [
          { label: 'Numéro incomplet', go: 'sb-invalide', erreur: true },
          { label: 'Aucun compte pour ce numéro', go: 'sb-aucun' },
          { label: 'Demande reçue, désactivation en cours', go: 'sb-recue' },
          { label: 'Aucune demande enregistrée', go: 'sb-vide' },
          { label: 'Lecture de la liste en échec', go: 'sb-panne', erreur: true },
          { label: 'Rôle opérateur : refus', go: 'sb-refus', erreur: true }
        ] }),
      'sb-trouve': e('bo', 'bo_sup', 'Compte trouvé', 'La vérification du titulaire précède le lancement (procédure : question ouverte 6).', { set: avec({ boRecherche: 'trouve' }) }),
      'sb-volet': e('bo', 'bo_sup', 'Volet : lancer la suppression', 'Canal « courriel » et référence obligatoires, vérification cochée. « Supprimer définitivement » est la confirmation.',
        { set: avec(SAISIE), variantes: [
          { label: 'Course en cours', go: 'sb-course', erreur: true },
          { label: 'Course dans « Courses non payées », non levée', go: 'sb-impaye', erreur: true },
          { label: 'Erreur du serveur', go: 'sb-erreur', erreur: true },
          { label: 'Réponse non reçue', go: 'sb-incertain', erreur: true }
        ] }),
      'sb-envoi': e('bo', 'bo_sup', 'Lancement en cours', '', { set: auVolet('envoi'), evt: { label: 'Le serveur accepte', go: 'sb-lancee' } }),
      'sb-lancee': e('bo', 'bo_sup', 'Suppression lancée', 'La ligne passe à « Compte désactivé » et le numéro est masqué. Les effets sont ceux d’une suppression depuis l’app.', { set: accepter }),
      'sb-invalide': e('bo', 'bo_sup', 'Numéro incomplet', '', { set: avec({ boRecherche: 'invalide' }) }),
      'sb-aucun': e('bo', 'bo_sup', 'Aucun compte', 'La réponse au demandeur ne doit pas dépendre de l’existence du compte (question ouverte 6).', { set: avec({ boRecherche: 'aucun' }) }),
      'sb-recue': e('bo', 'bo_sup', 'Demande reçue', 'État « Reçue » : le numéro complet reste affiché tant que la demande n’est pas traitée.', { set: avec({ boRecue: true }) }),
      'sb-vide': e('bo', 'bo_sup', 'Liste vide', '', { set: avec({ boListe: 'vide' }) }),
      'sb-panne': e('bo', 'bo_sup', 'Liste en échec', '', { set: avec({ boListe: 'erreur' }) }),
      'sb-refus': e('bo', 'bo_sup', 'Accès refusé', 'Tout autre rôle que support et administrateur reçoit un refus.', { set: avec({ boRole: 'operateur' }) }),
      'sb-course': e('bo', 'bo_sup', 'Refus : course en cours', 'Même règle que dans l’app (décision 110 C).', { set: auVolet('course') }),
      'sb-impaye': e('bo', 'bo_sup', 'Refus : course non payée', 'Décision 110 C : la levée du blocage (ADR 0075) est faite par un opérateur ou un administrateur, pas par le support.', { set: auVolet('impaye') }),
      'sb-erreur': e('bo', 'bo_sup', 'Erreur du serveur', '', { set: auVolet('erreur') }),
      'sb-incertain': e('bo', 'bo_sup', 'Réponse non reçue', '', { set: auVolet('incertain') })
    }
  });
})();
