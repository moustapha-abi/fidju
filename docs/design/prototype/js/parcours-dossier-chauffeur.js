/* FIDJU — prototype : parcours 15, dossier du chauffeur au back-office (L1-DRV-03, issue #823, partie 3, maquette).
   Hors des sept parcours clés. Numéro 15 : les numéros 8 à 14 sont pris sur main ou sur des branches de design ouvertes.
   Écrans dans ecrans-dossier-chauffeur.js, textes dans i18n-dossier-chauffeur.js ; propositions et choix : proposition 76 du README. */
(function () {
  function etat() { return window.FIDJU.etat; }
  var FICHIERS = { ID_CARD: 'identite-pape-demo.jpg', DRIVING_LICENSE: 'permis-pape-demo.pdf', PHOTO: 'photo-pape-demo.png' };
  /* Valeurs d'exemple préremplies pour la démonstration ; le vrai formulaire est vide */
  function formNeuf(type) {
    return { type: type, fichier: null, num: type === 'DRIVING_LICENSE' ? 'DEMO-PERMIS-0107' : '', emis: type === 'DRIVING_LICENSE' ? '21/12/2026' : '', exp: type === 'DRIVING_LICENSE' ? '08/01/2032' : '', err: null };
  }
  function rempli(plus) {
    var f = formNeuf('DRIVING_LICENSE'), k;
    f.fichier = { nom: FICHIERS.DRIVING_LICENSE, taille: '418 Ko' };
    for (k in plus) f[k] = plus[k];
    return f;
  }

  window.ACTS_EXT = Object.assign(window.ACTS_EXT || {}, {
    dcOuvrirAjout: function (v, d) { d.form = formNeuf(v); d.vide = d.vide || false; return 'dc-ajout'; },
    dcType: function (v, d) { var f = formNeuf(v); f.fichier = null; d.form = f; return false; },
    dcChoisir: function (v, d) {
      d.form = d.form || formNeuf('DRIVING_LICENSE');
      d.form.fichier = { nom: FICHIERS[d.form.type], taille: '418 Ko' }; d.form.err = null; return false;
    },
    /* Contrôles que le navigateur sait faire : fichier présent, date d'expiration du permis. Le serveur fait foi. */
    dcEnvoyer: function (v, d) {
      var f = d.form = d.form || formNeuf('DRIVING_LICENSE');
      if (!etat().online) return false;
      if (!f.fichier || f.err === 'format' || f.err === 'taille' || f.err === 'serveur-fichier') { f.err = f.err || 'fichier'; return false; }
      if (f.type === 'DRIVING_LICENSE' && !f.exp.trim()) { f.err = 'exp'; return false; }
      if (f.type !== 'PHOTO' && ((f.exp && !window.DC_DATE(f.exp)) || (f.emis && !window.DC_DATE(f.emis)))) { f.err = 'date'; return false; }
      f.err = null;
      /* Gardé à part : le formulaire est remis à neuf à l'ajout suivant */
      if (f.type === 'DRIVING_LICENSE') { d.envoye = { num: f.num, emis: f.emis, exp: f.exp.trim() }; d.numero = null; }
      return 'dc-envoi';
    },
    dcPiece: function (v, d) {
      var p = v.split(':');
      d.piece = p[1]; d.ancienne = p[2] === 'r'; d.mod = null; d.modErr = null; d.telecharge = false;
      return p[0];
    },
    dcRemplacees: function (v, d) { d.remplacees = !d.remplacees; return false; },
    dcTelecharger: function (v, d) { if (!etat().online) return false; d.telecharge = true; return false; },
    dcEnregistrer: function (v, d) {
      if (!etat().online) return false;
      var m = d.mod;
      if (m) {
        if ((d.piece || 'DRIVING_LICENSE') === 'DRIVING_LICENSE' && !m.exp.trim()) { d.modErr = 'exp'; return false; }
        if ((m.exp && !window.DC_DATE(m.exp)) || (m.emis && !window.DC_DATE(m.emis))) { d.modErr = 'date'; return false; }
        if ((d.piece || 'DRIVING_LICENSE') === 'DRIVING_LICENSE') d.numero = m.num;
      }
      d.modErr = null; d.mod = null; return 'dc-modifiee';
    }
  });

  /* Saisie : l'état suit le champ sans refaire le rendu (il garde le focus) */
  document.addEventListener('input', function (ev) {
    var el = ev.target;
    if (!el || !el.getAttribute) return;
    var d = etat().d;
    var a = el.getAttribute('data-dc'), m = el.getAttribute('data-dcm');
    if (a) { d.form = d.form || formNeuf('DRIVING_LICENSE'); d.form[a] = el.value; }
    if (m) {
      if (!d.mod) {
        d.mod = {};
        document.querySelectorAll('.appareil [data-dcm]').forEach(function (i) { d.mod[i.getAttribute('data-dcm')] = i.value; });
      }
      d.mod[m] = el.value;
      var ok = document.querySelector('.appareil [data-dcm-ok]'); if (ok) ok.disabled = !etat().online;
      var r = document.querySelector('.appareil [data-dcm-raison]'); if (r) r.remove();
    }
  });

  function e(ecran, titre, heure, note, plus) {
    var o = { app: 'bo', ecran: ecran, titre: titre, heure: heure, note: note }, k;
    for (k in plus) o[k] = plus[k];
    return o;
  }
  var DOSSIER = { vide: false, remplacees: false, telecharge: false, ancienne: false };
  function avec(o) { var r = {}, k; for (k in DOSSIER) r[k] = DOSSIER[k]; for (k in o) r[k] = o[k]; return r; }

  window.PARCOURS.push({
    id: 'p15', num: 15, titre: 'Dossier du chauffeur', acteur: 'Gestionnaire de flotte', appareils: ['bo'],
    resume: 'Depuis «\u00a0Chauffeurs et services\u00a0», le gestionnaire de flotte ouvre le dossier d\'un chauffeur dont le permis expire bientôt, ajoute le permis renouvelé, le consulte, corrige son numéro et supprime une photo.',
    erreurs: ['Dossier vide', 'Permis expiré', 'Fichier refusé (format, taille, image illisible)', 'Envoi interrompu ou non confirmé', 'Sans réseau', 'Erreur du serveur', 'Rôle non autorisé'],
    init: function () { return { permis: 'bientot', ajoute: false, photo: true, vide: false, numero: null, piece: 'DRIVING_LICENSE', form: null, envoye: null, mod: null, modErr: null, telecharge: false, remplacees: false, ancienne: false }; },
    chemin: ['dc-chauffeurs', 'dc-liste', 'dc-ajout', 'dc-envoi', 'dc-ajoutee', 'dc-voir', 'dc-fichier', 'dc-modifier', 'dc-modifiee', 'dc-supprimer', 'dc-supprimee'],
    etapes: {
      'dc-chauffeurs': e('dc_chauffeurs', 'Chauffeurs : ouvrir un dossier', '11:00',
        'Bloc «\u00a0Chauffeurs\u00a0» du back-office réel, avec une colonne «\u00a0Dossier\u00a0» proposée pour le gestionnaire de flotte et l\'administrateur (listDriverDocuments). La liste ne montre aucun état de pièce : l\'alerte d\'expiration est la partie 2, non dessinée.',
        { variantes: [
          { label: 'Rôle administrateur', go: 'dc-chauffeurs-admin' },
          { label: 'Rôle opérateur : pas de colonne «\u00a0Dossier\u00a0»', go: 'dc-chauffeurs-operateur', aide: 'Aucun lien, comme les autres gestes réservés. Le support n\'ouvre pas cette page.' }] }),
      'dc-chauffeurs-admin': e('dc_chauffeurs_admin', 'Même écran, rôle administrateur', '11:00', 'Même accès que le gestionnaire de flotte, comme au contrat (question 3 de l\'issue #823, à confirmer par la conformité).'),
      'dc-chauffeurs-operateur': e('dc_chauffeurs_operateur', 'Même écran, rôle opérateur', '11:00', 'L\'opérateur d\'exploitation lit la liste des chauffeurs, sans accès au dossier.',
        { variantes: [{ label: 'Adresse du dossier ouverte directement (403)', go: 'dc-403', erreur: true }] }),

      'dc-liste': e('dc_liste', 'Dossier : permis bientôt expiré', '11:00',
        'Une ligne par type de pièce, avec l\'état, l\'expiration et la date d\'ajout. Le numéro de pièce n\'est montré que sur la fiche. Ouvrir ce dossier est journalisé. «\u00a0Expire bientôt\u00a0» est un affichage : le délai n\'est pas fixé. Touchez «\u00a0Ajouter une pièce\u00a0».',
        { set: { vide: false }, hl: 'Réseau coupé après la lecture : le dossier reste affiché avec un avertissement, les envois sont inactifs.',
          variantes: [
            { label: 'Permis expiré', go: 'dc-liste', set: avec({ permis: 'expire', ajoute: false }), aide: 'Badge noir avec icône : le rouge reste réservé aux erreurs et aux alertes de sécurité.' },
            { label: 'Permis loin de l\'expiration', go: 'dc-liste', set: avec({ permis: 'valide', ajoute: false }) },
            { label: 'Dossier vide', go: 'dc-vide' },
            { label: 'Chargement', go: 'dc-charge' },
            { label: 'Sans réseau à l\'ouverture', go: 'dc-hl', erreur: true },
            { label: 'Erreur du serveur à l\'ouverture', go: 'dc-erreur', erreur: true },
            { label: 'Accès refusé (403)', go: 'dc-403', erreur: true },
            { label: 'Rôle administrateur', go: 'dc-liste-admin' }] }),
      'dc-liste-admin': e('dc_liste_admin', 'Dossier, rôle administrateur', '11:00', 'Mêmes gestes que le gestionnaire de flotte.'),
      'dc-vide': e('dc_liste', 'Dossier vide', '11:00', 'Aucune pièce : les trois attendues sont nommées, avec l\'action d\'ajout.', { set: avec({ vide: true, ajoute: false }) }),
      'dc-charge': e('dc_charge', 'Chargement du dossier', '11:00', 'Aucune pièce affichée avant la réponse.', { evt: { label: 'La réponse arrive', go: 'dc-liste' } }),
      'dc-hl': e('dc_hl', 'Sans réseau à l\'ouverture', '11:00', 'Rien n\'est gardé sur l\'ordinateur : pas de dossier en mémoire.'),
      'dc-erreur': e('dc_erreur', 'Erreur du serveur à l\'ouverture', '11:00', '5xx : message et nouvel essai.'),
      'dc-403': e('dc_403', 'Accès refusé', '11:00', '403 FORBIDDEN : aucune donnée du chauffeur à l\'écran, pas même son nom.'),

      'dc-ajout': e('dc_ajout', 'Volet : ajouter une pièce', '11:01',
        'uploadDriverDocument. Une nouvelle pièce d\'un type remplace la pièce en vigueur, qui est gardée. Touchez «\u00a0Choisir un fichier\u00a0», puis «\u00a0Envoyer la pièce\u00a0». Numéro et dates préremplis pour la démonstration ; le vrai formulaire est vide.',
        { hl: 'Envoi inactif sans réseau, avec sa raison.',
          variantes: [
            { label: 'Aucun fichier choisi', go: 'dc-ajout', set: function (d) { d.form = formNeuf('DRIVING_LICENSE'); d.form.err = 'fichier'; }, erreur: true },
            { label: 'Fichier refusé : format', go: 'dc-ajout', set: function (d) { d.form = rempli({ fichier: { nom: 'permis-pape-demo.docx', taille: '96 Ko' }, err: 'format' }); }, erreur: true },
            { label: 'Fichier refusé : taille', go: 'dc-ajout', set: function (d) { d.form = rempli({ fichier: { nom: 'permis-pape-demo-scan.pdf' }, err: 'taille' }); }, erreur: true, aide: 'La limite n\'est pas fixée.' },
            { label: 'Refus du serveur : image illisible (422)', go: 'dc-ajout', set: function (d) { d.form = rempli({ fichier: { nom: 'permis-pape-demo.jpg', taille: '2,1 Mo' }, err: 'serveur-fichier' }); }, erreur: true },
            { label: 'Permis sans date d\'expiration', go: 'dc-ajout', set: function (d) { d.form = rempli({ exp: '', err: 'exp' }); }, erreur: true },
            { label: 'Permis déjà expiré', go: 'dc-ajout', set: function (d) { d.form = rempli({ exp: '14/12/2026' }); }, aide: 'Accepté puis signalé (question 4 de #823).' }] }),
      'dc-envoi': e('dc_envoi', 'Envoi en cours', '11:02', 'Le volet ne se ferme pas pendant l\'envoi.',
        { evt: { label: 'La réponse du serveur arrive : pièce enregistrée', go: 'dc-ajoutee' },
          variantes: [
            { label: 'Envoi interrompu par le réseau', go: 'dc-interrompu', erreur: true },
            { label: 'Réponse non reçue', go: 'dc-nonconfirme', erreur: true },
            { label: 'Erreur du serveur', go: 'dc-serveur', erreur: true },
            { label: 'Fichier refusé par le serveur (422)', go: 'dc-ajout', erreur: true, set: function (d) { d.form = rempli({ err: 'serveur-fichier' }); } },
            { label: 'Accès refusé (403)', go: 'dc-envoi-403', erreur: true }] }),
      'dc-interrompu': e('dc_interrompu', 'Envoi interrompu', '11:02', 'Critère de la story : aucune pièce partielle, invitation à recommencer. La saisie est gardée.'),
      'dc-nonconfirme': e('dc_nonconfirme', 'Envoi non confirmé', '11:02', 'Le fichier est parti, la réponse non : l\'écran n\'affirme ni l\'un ni l\'autre. Suppose que le back-office envoie une clé d\'idempotence.'),
      'dc-serveur': e('dc_serveur', 'Erreur du serveur à l\'envoi', '11:02', '5xx, dont le 503 non déclaré au contrat (PR #825).'),
      'dc-envoi-403': e('dc_envoi_403', 'Ajout refusé (403)', '11:02', 'Rôle retiré depuis l\'ouverture de la page.'),
      'dc-ajoutee': e('dc_ajoutee', 'Dossier : permis remplacé', '11:02', 'Le nouveau permis remplace l\'ancien, qui passe dans les pièces remplacées. Envoyé avec une date passée, il reste affiché comme expiré. Touchez «\u00a0Consulter\u00a0» sur la ligne du permis.',
        { set: { ajoute: true, vide: false }, variantes: [{ label: 'Pièces remplacées affichées', go: 'dc-ajoutee', set: { remplacees: true } }] }),

      'dc-voir': e('dc_voir', 'Fiche d\'une pièce', '11:03', 'getDriverDocument, journalisé. Le fichier n\'est lu que sur demande.',
        { variantes: [{ label: 'Télécharger le fichier', go: 'dc-voir', set: { telecharge: true } }] }),
      'dc-fichier': e('dc_fichier', 'Fichier de la pièce', '11:03', 'downloadDriverDocumentFile, journalisé, sans mise en cache. Document fictif dessiné. «\u00a0Revenir à la fiche\u00a0», puis «\u00a0Modifier\u00a0».',
        { variantes: [
          { label: 'Lecture en cours', go: 'dc-fichier-charge' },
          { label: 'Fichier non affiché', go: 'dc-fichier-echec', erreur: true },
          { label: 'Fichier téléchargé', go: 'dc-fichier', set: { telecharge: true } }] }),
      'dc-fichier-charge': e('dc_fichier_charge', 'Lecture du fichier', '11:03', 'Attente de la réponse.', { evt: { label: 'Le fichier arrive', go: 'dc-fichier' } }),
      'dc-fichier-echec': e('dc_fichier_echec', 'Fichier non affiché', '11:03', 'Erreur à la lecture du fichier.'),

      'dc-modifier': e('dc_modifier', 'Volet : modifier la pièce', '11:04', 'updateDriverDocument : numéro, date de délivrance, date d\'expiration. «\u00a0Enregistrer\u00a0» reste inactif sans changement. Corrigez le numéro.',
        { variantes: [
          { label: 'Date d\'expiration effacée (422)', go: 'dc-modifier', erreur: true, set: function (d) { d.piece = 'DRIVING_LICENSE'; d.mod = { num: 'DEMO-PERMIS-0107', emis: '21/12/2026', exp: '' }; d.modErr = 'exp'; } },
          { label: 'Modification non confirmée', go: 'dc-modifier-echec', erreur: true, set: function (d) { d.mod = { num: 'DEMO-PERMIS-0170', emis: '21/12/2026', exp: '08/01/2032' }; d.modErr = null; } }] }),
      'dc-modifier-echec': e('dc_modifier_echec', 'Modification non confirmée', '11:04', 'Réponse perdue ou erreur du serveur : saisie gardée, nouvel essai.'),
      'dc-modifiee': e('dc_modifiee', 'Dossier : pièce modifiée', '11:04', 'Touchez «\u00a0Supprimer\u00a0» sur la ligne de la photo.', { set: { mod: null, modErr: null, remplacees: false, ancienne: false } }),

      'dc-supprimer': e('dc_supprimer', 'Volet : confirmer la suppression', '11:05', 'deleteDriverDocument : suppression définitive, confirmée. Bouton noir : le rouge reste réservé aux erreurs.',
        { hl: 'Suppression inactive sans réseau, avec sa raison.',
          variantes: [
            { label: 'Suppression non confirmée', go: 'dc-suppr-nonconfirme', erreur: true },
            { label: 'Erreur du serveur', go: 'dc-suppr-serveur', erreur: true },
            { label: 'Pièce déjà supprimée (404)', go: 'dc-suppr-deja', erreur: true }] }),
      'dc-suppr-envoi': e('dc_suppr_envoi', 'Suppression en cours', '11:05', 'Le volet ne se ferme pas pendant la demande.', { evt: { label: 'La réponse arrive : pièce supprimée', go: 'dc-supprimee' } }),
      'dc-suppr-nonconfirme': e('dc_suppr_nonconfirme', 'Suppression non confirmée', '11:05', 'Réponse perdue : la pièce est peut-être supprimée.'),
      'dc-suppr-serveur': e('dc_suppr_serveur', 'Erreur à la suppression', '11:05', '5xx.'),
      'dc-suppr-deja': e('dc_suppr_deja', 'Pièce déjà supprimée', '11:05', '404 : supprimée entre-temps.'),
      'dc-supprimee': e('dc_supprimee', 'Dossier : photo supprimée', '11:05', 'La ligne «\u00a0Photo du chauffeur\u00a0» revient à «\u00a0Aucune pièce\u00a0», avec «\u00a0Ajouter\u00a0».', { set: { photo: false, vide: false, piece: 'DRIVING_LICENSE' } })
    }
  });
})();
