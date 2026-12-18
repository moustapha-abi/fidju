/* FIDJU — prototype : parcours 8, fermeture d'un service oublié par le gestionnaire de flotte (issue #735, L1-DRV-01 et L1-TRK-01, partie 3).
   Hors des sept parcours clés du dossier de conception : il s'ajoute après eux, sans toucher à leurs étapes ni à leurs écrans.
   Les écrans sont dans ecrans-fermeture-service.js ; les propositions et choix ouverts, dans la proposition 64 du README de design. */
(function () {
  /* Plus bas que ce kilométrage, le serveur refuse la fermeture (422 ODOMETER_INVALID) : dernier relevé lu du tricycle (exemple fictif) */
  var DERNIER_RELEVE = 12486;

  /* Actions des écrans du parcours 8, appelées par app.js (window.ACTS_EXT). Elles ne contrôlent que ce que le navigateur sait :
     champ vide ou non numérique. Le contrôle du kilométrage est celui du serveur, qui fait foi. */
  window.ACTS_EXT = {
    fsControler: function (v, d) {
      var s = String(d.fsKm == null ? '' : d.fsKm).trim();
      if (!s) { d.fsErr = 'vide'; return false; }
      if (!/^\d+$/.test(s)) { d.fsErr = 'format'; return false; }
      d.fsErr = null;
      return 'fs-confirme';
    },
    fsConfirmer: function (v, d) {
      var en = window.FIDJU && window.FIDJU.etat;
      /* Sans réseau, la demande part sans que la réponse revienne */
      if (en && !en.online) return 'fs-reseau';
      if (parseInt(d.fsKm, 10) < DERNIER_RELEVE) { d.fsErr = '422'; return 'fs-km-refuse'; }
      d.fsErr = null;
      return 'fs-envoi';
    },
    fsCourses: function () { setTimeout(function () { var z = document.querySelector('.appareil .toast'); if (z) { z.textContent = 'Écran «\u00a0Courses\u00a0» non prototypé à ce stade'; z.classList.add('vu'); setTimeout(function () { z.classList.remove('vu'); }, 2600); } }, 0); return false; },
    fsAccueil: function () { setTimeout(function () { var z = document.querySelector('.appareil .toast'); if (z) { z.textContent = 'Accueil du back-office non prototypé à ce stade'; z.classList.add('vu'); setTimeout(function () { z.classList.remove('vu'); }, 2600); } }, 0); return false; }
  };

  /* Saisie du kilométrage : l'état suit le champ sans refaire le rendu (il garde le focus) ; Entrée vérifie la fermeture */
  document.addEventListener('input', function (ev) {
    var el = ev.target;
    if (!el || !el.hasAttribute || !el.hasAttribute('data-fs-km')) return;
    window.FIDJU.etat.d.fsKm = el.value;
    window.FIDJU.etat.d.fsErr = null;
    var champ = el.closest('.fsb-saisie'); if (champ) champ.classList.remove('fsb-inv');
    el.removeAttribute('aria-invalid');
    var m = document.getElementById('fs-km-err'); if (m) m.remove();
  });
  document.addEventListener('keydown', function (ev) {
    if (ev.key !== 'Enter' || !ev.target || !ev.target.hasAttribute || !ev.target.hasAttribute('data-fs-km')) return;
    ev.preventDefault();
    var b = document.querySelector('[data-act="fsControler"]'); if (b) b.click();
  });

  var REPONSES = 'La réponse du serveur arrive : le service est fermé';

  window.PARCOURS.push({
    id: 'p8', num: 8, titre: 'Fermeture d\'un service oublié', acteur: 'Gestionnaire de flotte', appareils: ['bo'],
    resume: 'Un chauffeur a oublié de fermer son service. Le gestionnaire de flotte le ferme depuis «\u00a0Chauffeurs et services\u00a0» : le volet l\'invite à joindre le chauffeur, demande le kilométrage de fin, dit ce que produit la fermeture, puis la ligne du service montre qu\'un gestionnaire l\'a fermé.',
    erreurs: ['Kilométrage refusé', 'Service déjà fermé', 'Course en cours', 'Paiement Wave en attente', 'Réponse non reçue (réseau)', 'Accès refusé', 'Rôle administrateur : service sans l\'action'],
    init: function () { return { fsKm: '12540', fsErr: null, fsLu: true }; },
    chemin: ['fs-liste', 'fs-volet', 'fs-confirme', 'fs-envoi', 'fs-ok', 'fs-liste-apres', 'fs-caisse'],
    etapes: {
      'fs-liste': { app: 'bo', ecran: 'fs_liste', titre: 'Chauffeurs et services : un service ouvert', heure: '18:42',
        note: 'Écran du back-office réel, rôle gestionnaire de flotte. Chaque service ouvert porte l\'action «\u00a0Fermer le service\u00a0» sous son statut, comme «\u00a0Annuler la course\u00a0» sous le statut d\'une course. Rien dans la liste ne dit quel service a été oublié : aucune règle (durée, heure) n\'est décidée. Les services sont ceux de la maquette : Pape DÉMO a ouvert le sien à 07:04.',
        variantes: [{ label: 'Rôle administrateur (ou opérateur) : le service sans l\'action', go: 'fs-liste-admin', aide: 'L\'administrateur et l\'opérateur d\'exploitation lisent les services ; seul le gestionnaire de flotte peut en fermer un (ADR 0021).' }] },
      'fs-liste-admin': { app: 'bo', ecran: 'fs_liste_admin', titre: 'Même écran, rôle administrateur', heure: '18:42',
        note: 'L\'administrateur voit le service, sans l\'action : aucun lien, comme «\u00a0Annuler la course\u00a0» pour qui ne peut pas annuler. Même vue pour l\'opérateur. Aucun texte n\'explique l\'absence (retenu par l\'équipe, proposition 64).' },
      'fs-volet': { app: 'bo', ecran: 'fs_volet', titre: 'Volet : kilométrage de fin', heure: '18:42',
        note: 'Rappel du service, invitation à joindre d\'abord le chauffeur avec sa raison (question 98 du contrat, recommandation A), champ du kilométrage de fin obligatoire. Aucune heure de fin à saisir. Valeur d\'exemple préremplie pour la démonstration ; le vrai champ est vide. Le navigateur contrôle seulement «\u00a0vide\u00a0» et «\u00a0pas un nombre\u00a0» : le reste est contrôlé par le serveur.',
        variantes: [
          { label: 'Champ vide', go: 'fs-volet', set: { fsKm: '', fsErr: 'vide' }, erreur: true, aide: 'Équivaut à «\u00a0Vérifier la fermeture\u00a0» sans rien saisir.' },
          { label: 'Kilométrage inférieur au dernier relevé (12 400)', go: 'fs-volet', set: { fsKm: '12400', fsErr: null }, erreur: true, aide: 'Puis «\u00a0Vérifier la fermeture\u00a0» et «\u00a0Fermer le service\u00a0» : le serveur refuse (422 ODOMETER_INVALID).' },
          { label: 'Dernier relevé du tricycle non lu', go: 'fs-volet', set: { fsLu: false }, aide: 'La liste des véhicules n\'a pas pu être lue : le volet le dit, le serveur contrôlera.' }] },
      'fs-km-refuse': { app: 'bo', ecran: 'fs_km_refuse', titre: 'Kilométrage refusé (422)', heure: '18:43',
        note: '422 ODOMETER_INVALID : kilométrage inférieur au dernier relevé valide du tricycle ou au kilométrage de début du service. Rien n\'est écrit, le service reste ouvert. Retour à la saisie, valeur gardée, champ marqué par un contour rouge épais, avec icône et phrase, et non par la couleur seule.',
        variantes: [{ label: 'Corriger avec 12 540', go: 'fs-volet', set: { fsKm: '12540', fsErr: null }, aide: 'Puis «\u00a0Vérifier la fermeture\u00a0».' }] },
      'fs-confirme': { app: 'bo', ecran: 'fs_confirme', titre: 'Volet : confirmer la fermeture', heure: '18:43',
        note: 'Seconde étape, comme la validation d\'une remise : le kilométrage saisi, ce que produit la fermeture en mots simples, et ce que le téléphone du chauffeur fait ou ne fait pas. Le bouton porte le même nom que l\'action : «\u00a0Fermer le service\u00a0». «\u00a0Modifier la saisie\u00a0» revient au champ.',
        hl: 'Sans réseau, la demande part mais la réponse ne revient pas : «\u00a0Fermeture non confirmée\u00a0».' },
      'fs-envoi': { app: 'bo', ecran: 'fs_envoi', titre: 'Envoi en cours', heure: '18:43',
        note: 'Pendant l\'envoi, le volet ne se ferme pas, «\u00a0Modifier la saisie\u00a0» est inactif et le bouton principal dit «\u00a0Fermeture en cours…\u00a0». Le prototype ne joue pas l\'attente : choisissez la réponse du serveur.',
        evt: { label: REPONSES, go: 'fs-ok' },
        variantes: [
          { label: 'Service déjà fermé (409 NO_OPEN_SHIFT)', go: 'fs-deja', erreur: true },
          { label: 'Course en cours (409 RIDE_IN_PROGRESS)', go: 'fs-course', erreur: true },
          { label: 'Paiement Wave en attente (409 WAVE_PAYMENT_PENDING)', go: 'fs-wave', erreur: true },
          { label: 'Kilométrage refusé (422 ODOMETER_INVALID)', go: 'fs-km-refuse', erreur: true, set: { fsErr: '422', fsKm: '12400' } },
          { label: 'Réponse non reçue (réseau)', go: 'fs-reseau', erreur: true },
          { label: 'Accès refusé (403 FORBIDDEN)', go: 'fs-403', erreur: true }] },
      'fs-ok': { app: 'bo', ecran: 'fs_ok', titre: 'Service fermé', heure: '18:43',
        note: 'Réponse 200 (ShiftSummary) : heure de fermeture, kilométrage enregistré, récapitulatif du service et remise de caisse créée (cashHandoverId), «\u00a0À valider\u00a0». Deux sorties : «\u00a0Voir la remise de caisse\u00a0» ou «\u00a0Revenir à la liste\u00a0». Le texte du téléphone reste vrai : il l\'apprend plus tard.' },
      'fs-liste-apres': { app: 'bo', ecran: 'fs_liste_apres', titre: 'Après la fermeture : la ligne du service', heure: '18:43',
        note: 'Message de page, puis la ligne : «\u00a0Fermé\u00a0» avec «\u00a0par un gestionnaire de flotte\u00a0» (closedByRole, le rôle seul, jamais le nom). «\u00a0Fin\u00a0» dit «\u00a0heure de la fermeture\u00a0» et «\u00a0Durée\u00a0» dit «\u00a0jusqu\'à la fermeture\u00a0» : endedAt n\'est pas l\'heure à laquelle le chauffeur a fini de travailler. Un service fermé par son chauffeur ne porte aucune mention.' },
      'fs-caisse': { app: 'bo', ecran: 'fs_caisse', titre: 'Caisse : la remise créée à la fermeture', heure: '18:44',
        note: 'La remise du service fermé est en tête de la liste, «\u00a0À valider\u00a0», montant attendu calculé par le serveur à partir des courses payées en espèces. La validation reste celle de la remise de caisse existante (ADR 0012), non redessinée ici.' },
      'fs-deja': { app: 'bo', ecran: 'fs_deja', titre: 'Service déjà fermé (409)', heure: '18:43',
        note: '409 NO_OPEN_SHIFT : le chauffeur ou un autre gestionnaire a fermé le service avant. Rien n\'est écrit : ni le kilométrage, ni une seconde remise. «\u00a0Actualiser la liste\u00a0» montre le service fermé.' },
      'fs-liste-deja': { app: 'bo', ecran: 'fs_liste_deja', titre: 'Liste actualisée : fermé par le chauffeur', heure: '18:44',
        note: 'Le service est fermé par son chauffeur : «\u00a0Fermé\u00a0» sans mention, comme tout service fermé par son chauffeur. Aucune remise en double.' },
      'fs-course': { app: 'bo', ecran: 'fs_course', titre: 'Course en cours (409)', heure: '18:43',
        note: '409 RIDE_IN_PROGRESS. Le refus ne dit pas l\'état de la course : les deux cas sont écrits. Course acceptée ou chauffeur sur place : l\'opérateur d\'exploitation l\'annule (cancelRide ne s\'ouvre pas au gestionnaire de flotte). Course en cours : seul le chauffeur la termine ; sans lui, aucun geste n\'existe encore (question 97 du contrat, ouverte). Aucun geste n\'est promis.',
        variantes: [{ label: 'Réessayer la fermeture', go: 'fs-confirme', aide: 'Nouvelle demande avec une nouvelle clé d\'idempotence.' }] },
      'fs-wave': { app: 'bo', ecran: 'fs_wave', titre: 'Paiement Wave en attente (409)', heure: '18:43',
        note: '409 WAVE_PAYMENT_PENDING : toutes les courses en attente sont listées (pendingWaveRides), sans donnée du passager (ADR 0069) : référence courte, montant dû, échéance. Le gestionnaire ne déclare aucun encaissement à la place du chauffeur.' },
      'fs-reseau': { app: 'bo', ecran: 'fs_reseau', titre: 'Fermeture non confirmée (réseau)', heure: '18:43',
        note: 'La réponse n\'est pas arrivée. L\'écran ne dit ni «\u00a0fermé\u00a0» ni «\u00a0refusé\u00a0». «\u00a0Réessayer la fermeture\u00a0» rejoue la même demande avec la même clé d\'idempotence : le service ne se ferme qu\'une fois et le serveur rend sa première réponse, refus compris.',
        hl: 'Réseau coupé : c\'est l\'état affiché quand «\u00a0Fermer le service\u00a0» est touché sans réseau.' },
      'fs-403': { app: 'bo', ecran: 'fs_403', titre: 'Accès refusé (403)', heure: '18:43',
        note: '403 FORBIDDEN : le compte n\'est pas gestionnaire de flotte (rôle retiré depuis l\'ouverture de la page, par exemple). Message commun du back-office, puis retour à l\'accueil. Une session expirée (401) garde le message et le bouton «\u00a0Se reconnecter\u00a0» existants.' }
    }
  });
})();
