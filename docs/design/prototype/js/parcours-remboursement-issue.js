/* FIDJU — prototype : parcours 17, issue d'un remboursement Wave « à vérifier » notée par le support (L1-PAY-03, issue #813).
   Écrans dans ecrans-remboursement-issue.js, textes dans i18n-remboursement-issue.js, choix et questions dans la proposition 80
   du README de design. Données toutes fictives. */
(function () {
  var COM = 'Vérifié dans le compte marchand Wave, historique du 23/10/2026 (exemple fictif)';
  var REF = 'TEST-WAVE-R-000045';

  function etat(plus) {
    return function (d) {
      var base = { riRole: 'support', riEtat: 'support', riIssue: null, riRef: '', riCom: '', riErr: null, riAlerte: null, riMessage: false, riGarder: false, riDefile: 'ri-hist' };
      var k;
      for (k in base) d[k] = base[k];
      for (k in plus) d[k] = plus[k];
    };
  }
  var REMPLI = { riIssue: 'SUCCEEDED', riRef: REF, riCom: COM, riDefile: null };
  var REMPLI_NON = { riIssue: 'FAILED', riRef: '', riCom: COM, riDefile: null };

  window.ACTS_EXT = window.ACTS_EXT || {};
  var A = {
    riOuvrir: function (v, d) { d.riIssue = null; d.riRef = ''; d.riCom = ''; d.riErr = null; d.riDefile = null; return 'ri-saisie'; },
    riIssue: function (v, d) { d.riIssue = v; d.riErr = null; return false; },
    riVerifier: function (v, d) {
      var e = {};
      if (!d.riIssue) e.issue = true;
      if (d.riIssue === 'SUCCEEDED' && !(d.riRef || '').trim()) e.ref = true;
      if (!(d.riCom || '').trim()) e.com = true;
      d.riErr = Object.keys(e).length ? e : null;
      return d.riErr ? false : 'ri-confirme';
    },
    riEnvoyer: function () { return 'ri-envoi'; },
    riRelire: function (v, d) { if (d.riAlerte === 'erreur') d.riAlerte = null; return false; },
    /* Après le 409 : la course relue montre l'état réel (ici, une réponse de Wave arrivée avant la saisie) */
    riRelireCourse: function (v, d) { d.riEtat = 'wave'; d.riMessage = false; d.riDefile = 'ri-hist'; return 'ri-relue'; }
  };
  for (var nom in A) window.ACTS_EXT[nom] = A[nom];

  document.addEventListener('input', function (ev) {
    var el = ev.target, k = el && el.getAttribute && el.getAttribute('data-ri');
    if (!k) return;
    window.FIDJU.etat.d[k === 'ri-ref' ? 'riRef' : 'riCom'] = el.value;
  });

  /* Le volet s'ouvre sur la section utile (comme un défilement de l'agent) */
  function placer() {
    var z = document.querySelector('[data-ri-defile]');
    if (!z || z.getAttribute('data-fait')) return;
    var id = z.getAttribute('data-ri-defile');
    var cible = id === 'bas' ? null : document.getElementById(id);
    z.setAttribute('data-fait', '1');
    window.RI_DEFILER(z, cible);
  }
  /* Fenêtre basse (zoom 200 %) : c'est le volet entier qui défile */
  window.RI_DEFILER = function (z, cible) {
    var s = getComputedStyle(z).overflowY === 'visible' ? z.parentNode : z;
    s.scrollTop = cible ? s.scrollTop + cible.getBoundingClientRect().top - s.getBoundingClientRect().top - 12 : s.scrollHeight;
  };
  new MutationObserver(placer).observe(document.getElementById('racine'), { childList: true, subtree: true });
  if (document.fonts && document.fonts.addEventListener) document.fonts.addEventListener('loadingdone', function () {
    var z = document.querySelector('[data-ri-defile]');
    if (z) { z.removeAttribute('data-fait'); placer(); }
  });

  function bo(titre, ecran, set, note, plus) {
    var e = { app: 'bo', ecran: ecran, titre: titre, statut: 'PAYEE', set: etat(set), note: note };
    for (var k in plus) e[k] = plus[k];
    return e;
  }
  /* Étape qui garde ce qui a été saisi ; ouverte seule par son adresse, elle part des valeurs d'exemple */
  function garde(titre, ecran, note, plus, defauts) {
    var e = bo(titre, ecran, {}, note, plus);
    e.set = function (d) {
      if (d.riIssue === null) etat(defauts || REMPLI)(d);
      d.riErr = null;
      /* La saisie est en cours : un retour depuis la confirmation la garde */
      d.riGarder = true;
    };
    return e;
  }
  /* La saisie repart vide, sauf au retour depuis la confirmation (« Modifier » ou retour du navigateur) */
  function saisie(titre, note, plus) {
    var e = bo(titre, 'ri_saisie', {}, note, plus);
    var vide = etat({ riDefile: null });
    e.set = function (d) {
      if (!d.riGarder) return vide(d);
      d.riGarder = false; d.riErr = null; d.riDefile = null;
    };
    return e;
  }
  var v = function (label, go, aide, erreur, set, act) { return { label: label, go: go, aide: aide, erreur: !!erreur, set: set, act: act }; };

  function resultat(titre, note, issue, plus) {
    var e = bo(titre, 'ri_detail', {}, note, plus);
    e.set = function (d) {
      var oui = (issue || d.riIssue || 'SUCCEEDED') === 'SUCCEEDED';
      if (issue || d.riIssue === null) etat(oui ? REMPLI : REMPLI_NON)(d);
      d.riEtat = oui ? 'effectue' : 'echec';
      d.riMessage = true; d.riAlerte = null; d.riDefile = null; d.riGarder = false;
    };
    return e;
  }

  window.PARCOURS.push({
    id: 'p17', num: 17, titre: 'Issue d\'un remboursement à vérifier', acteur: 'Support', appareils: ['bo'],
    resume: 'Wave n\'a répondu à aucun envoi\u00a0: une alerte signale le remboursement au support, qui vérifie auprès de Wave puis note l\'issue, effectué (avec la référence) ou échec, avec un commentaire. Une seule saisie. L\'administrateur lit sans pouvoir noter.',
    erreurs: ['Champs manquants', 'Issue déjà connue (409)', 'Référence ou texte refusé', 'Réponse non reçue', 'Erreur du serveur', 'Accès refusé', 'Réseau coupé', 'Rôle sans la saisie'],
    init: function () { var d = {}; etat({})(d); return d; },
    chemin: ['ri-alerte', 'ri-course', 'ri-saisie', 'ri-confirme', 'ri-envoi', 'ri-note'],
    etapes: {
      'ri-alerte': bo('Bandeau du support', 'ri_alerte', {}, 'Alerte REFUND_UNCONFIRMED, support seul. Elle porte la course et le remboursement, ni montant ni numéro. Pas d\'accusé de réception\u00a0: elle disparaît quand l\'issue est connue. Emplacement proposé (question 1 de la proposition 80).', { variantes: [
        v('Deux remboursements à vérifier', 'ri-alerte-deux'), v('Alertes non lues', 'ri-alerte-erreur', null, true)] }),
      'ri-course': bo('Remboursement à vérifier, à noter', 'ri_detail', {}, 'Renvois épuisés (supportCheckRequiredAt renseigné)\u00a0: le support voit «\u00a0Noter l\'issue\u00a0».', { variantes: [
        v('Renvois encore en cours', 'ri-renvois', 'Rien à noter avant le dernier renvoi.'), v('Vu par l\'administrateur', 'ri-admin', 'Il lit, il ne note pas (choix 146 A).')] }),
      'ri-saisie': saisie('Saisie de l\'issue', 'Aucune présélection. La référence Wave n\'est demandée que pour «\u00a0Wave a remboursé\u00a0».', { hl: 'Réseau coupé\u00a0: «\u00a0Vérifier\u00a0» est inactif, rien ne part.', variantes: [
        v('Exemple rempli\u00a0: Wave a remboursé', 'ri-saisie-oui'), v('Exemple rempli\u00a0: Wave n\'a pas remboursé', 'ri-saisie-non'), v('Saisie incomplète', 'ri-saisie-erreurs', null, true)] }),
      'ri-confirme': garde('Confirmation', 'ri_confirme', 'Une seule saisie (choix 147 A)\u00a0: les effets sont écrits avant d\'enregistrer.', { variantes: [
        v('Confirmation d\'un échec', 'ri-confirme-non')] }),
      'ri-envoi': garde('Envoi en cours', 'ri_envoi', 'Volet verrouillé. Le back-office envoie toujours une clé d\'idempotence.', { evt: { label: 'Le serveur enregistre l\'issue', go: 'ri-note' }, variantes: [
        v('409\u00a0: plus de saisie attendue', 'ri-r-plus', null, true), v('422\u00a0: référence manquante', 'ri-r-reference', null, true), v('400\u00a0: texte refusé', 'ri-r-texte', null, true),
        v('404\u00a0: introuvable', 'ri-r-404', null, true), v('Réponse non reçue', 'ri-r-perdue', null, true), v('Erreur du serveur (500)', 'ri-r-500', null, true), v('Accès refusé (403)', 'ri-r-403', null, true)] }),
      'ri-note': resultat('Issue notée', 'Selon le choix saisi. L\'alerte est fermée\u00a0; la course reste «\u00a0Payée\u00a0».', null, { variantes: [
        v('Exemple\u00a0: effectué', 'ri-effectue'), v('Exemple\u00a0: échec', 'ri-echec')] }),

      'ri-alerte-deux': bo('Deux remboursements à vérifier', 'ri_alerte', { riAlerte: 'deux' }, 'Une ligne par remboursement.'),
      'ri-alerte-erreur': bo('Alertes non lues', 'ri_alerte', { riAlerte: 'erreur' }, 'L\'échec de lecture n\'est pas affiché comme «\u00a0aucune alerte\u00a0».'),
      'ri-renvois': bo('À vérifier, renvois en cours', 'ri_detail', { riEtat: 'renvois' }, 'Ni alerte ni saisie\u00a0: FIDJU redemande à Wave. La cadence vient de la configuration du cœur et n\'est pas affichée.'),
      'ri-admin': bo('À vérifier, vu par l\'administrateur', 'ri_detail', { riRole: 'admin' }, 'Ni bouton de saisie ni alerte. Le chemin de l\'administrateur vers la course reste à définir (proposition 73).'),
      'ri-saisie-oui': bo('Saisie remplie\u00a0: remboursé', 'ri_saisie', REMPLI, 'Référence et vérification.'),
      'ri-saisie-non': bo('Saisie remplie\u00a0: non remboursé', 'ri_saisie', REMPLI_NON, 'Pas de référence (le serveur la refuse avec un échec).'),
      'ri-saisie-erreurs': bo('Saisie incomplète', 'ri_saisie', { riIssue: 'SUCCEEDED', riErr: { ref: true, com: true }, riDefile: null }, 'Erreurs par champ, avec icône et phrase.'),
      'ri-confirme-non': bo('Confirmation d\'un échec', 'ri_confirme', REMPLI_NON, 'Le risque de double paiement est rappelé avant d\'enregistrer.'),
      'ri-effectue': resultat('Effectué, noté par le support', 'Référence, auteur de l\'issue et vérification. Plus de «\u00a0Rembourser\u00a0».', 'SUCCEEDED'),
      'ri-echec': resultat('Échec, constaté par le support', 'La cause affichée attend la question 149 du contrat. «\u00a0Nouvelle tentative\u00a0» redevient possible.', 'FAILED'),
      'ri-r-plus': garde('Refus\u00a0: plus de saisie attendue', 'ri_r_plus', '409 REFUND_OUTCOME_NOT_ALLOWED.'),
      'ri-relue': bo('Course relue après le refus', 'ri_detail', { riEtat: 'wave' }, 'Exemple\u00a0: Wave a répondu avant la saisie. Ni «\u00a0Issue notée par\u00a0» ni vérification.'),
      'ri-r-reference': bo('Refus\u00a0: référence manquante', 'ri_saisie', { riIssue: 'SUCCEEDED', riCom: COM, riErr: { ref: true }, riDefile: null }, '422 REFUND_PROVIDER_REFERENCE_REQUIRED\u00a0: retour à la saisie, le texte est gardé.'),
      'ri-r-texte': bo('Refus\u00a0: texte refusé', 'ri_saisie', { riIssue: 'SUCCEEDED', riRef: REF, riCom: COM, riErr: { com: 'serveur' }, riDefile: 'bas' }, '400 VALIDATION_ERROR sur le commentaire.'),
      'ri-r-404': garde('Refus\u00a0: introuvable', 'ri_r_404', '404 RESOURCE_NOT_FOUND.'),
      'ri-r-perdue': garde('Réponse non reçue', 'ri_r_perdue', 'Même clé d\'idempotence au renvoi\u00a0: le serveur rend la même réponse.'),
      'ri-r-500': garde('Erreur du serveur', 'ri_r_500', 'Traitée comme une réponse non reçue.'),
      'ri-r-403': garde('Accès refusé', 'ri_r_403', 'Rôle retiré depuis l\'ouverture de la page.')
    }
  });
})();
