/* FIDJU — prototype : parcours 16, « Mes courses » et accès au reçu (L1-PAY-04, issue #814, proposition 79).
   Hors des sept parcours clés. */
(function () {
  window.I18N.fr['proto.mcEcranExistant'] = 'Ouvre l’écran de la course déjà dessiné (parcours 1).';
  function e(ecran, titre, note, set, plus) {
    var o = { app: 'pas', ecran: ecran, titre: titre, heure: '11:05', note: note, set: set }, k;
    for (k in plus) o[k] = plus[k];
    return o;
  }
  function liste(o) {
    var r = { lienCourses: 'mc-liste', mcEtat: null, mcSuite: null, mcOuverte: null }, k;
    for (k in o) r[k] = o[k];
    return r;
  }
  /* rcCourse (reçu choisi dans la liste) n'est pas remis à zéro : le réessai relit le reçu de la même course */
  var R = { rcEtat: null };
  /* Carte d'une course payée touchée : son reçu (app.js, window.ACTS_EXT) */
  (window.ACTS_EXT = window.ACTS_EXT || {}).mcRecu = function (v, d) { d.rcCourse = v; };

  window.PARCOURS.push({
    id: 'p16', num: 16, titre: 'Mes courses et reçu', acteur: 'Passager', appareils: ['pas'],
    resume: 'Le passager ouvre « Mes courses » et touche une course payée pour retrouver son reçu. Liste vide, chargement, hors ligne et erreurs.',
    erreurs: ['Sans réseau', 'Erreur du serveur', 'Sans compte', 'Course non payée ou annulée', 'Course anonymisée'],
    init: function () { return { lienCourses: 'mc-liste' }; },
    chemin: ['mc-accueil', 'mc-liste', 'mc-recu'],
    etapes: {
      'mc-accueil': { app: 'tel', ecran: 'p_accueil', titre: 'Accueil', heure: '11:05', set: { lienCourses: 'mc-liste' }, note: 'L’onglet « Mes courses » de la barre basse ouvre la liste.' },
      'mc-liste': e('p_mc_liste', 'Mes courses', 'La plus récente en tête (listRides). Une course payée ouvre son reçu ; une course annulée n’est pas touchable. Aucun montant hors des courses payées. Couper le réseau pour voir la liste gardée.', liste({}),
        { hl: 'La liste déjà chargée reste affichée ; « Voir les courses plus anciennes » est inactif.',
          variantes: [
            { label: 'Chargement', go: 'mc-chargement' },
            { label: 'Aucune course', go: 'mc-vide' },
            { label: 'Course en cours', go: 'mc-encours' },
            { label: 'Course terminée, pas encore payée', go: 'mc-impayee' },
            { label: 'Courses plus anciennes : chargement', go: 'mc-suite' },
            { label: 'Courses plus anciennes : échec', go: 'mc-suite-erreur', erreur: true },
            { label: 'Fin de la liste (course anonymisée)', go: 'mc-fin' },
            { label: 'Sans réseau, rien de chargé', go: 'mc-hl', net: false, erreur: true },
            { label: 'Actualisation en échec', go: 'mc-perime', erreur: true },
            { label: 'Erreur du serveur', go: 'mc-erreur', erreur: true },
            { label: 'Compte désactivé', go: 'mc-refus', erreur: true },
            { label: 'Sans compte', go: 'mc-visiteur' },
            { label: 'Session terminée', go: 'mc-session', erreur: true }
          ] }),
      'mc-chargement': e('p_mc_liste', 'Chargement', 'Première lecture, sans liste gardée.', liste({ mcEtat: 'chargement' }), { evt: { label: 'La liste arrive', go: 'mc-liste' } }),
      'mc-vide': e('p_mc_liste', 'Aucune course', 'Compte sans course. Une course commandée par téléphone auprès de l’opérateur n’est pas rattachée au compte : son reçu arrive par SMS.', liste({ mcEtat: 'vide' })),
      'mc-encours': e('p_mc_liste', 'Course en cours', 'La course ouverte est la plus récente. « Voir ma course » ouvre le suivi déjà livré.', liste({ mcOuverte: 'encours' })),
      'mc-impayee': e('p_mc_liste', 'Course pas encore payée', 'Course TERMINEE : pas de reçu (409 RIDE_NOT_PAID). Aucun montant ni solde. « Payer cette course » ouvre le même écran que l’accueil.', liste({ mcOuverte: 'impayee' })),
      'mc-suite': e('p_mc_liste', 'Courses plus anciennes : chargement', 'Pagination par curseur, à la demande du passager.', liste({ mcSuite: 'chargement' }), { evt: { label: 'La suite arrive', go: 'mc-fin' } }),
      'mc-suite-erreur': e('p_mc_liste', 'Courses plus anciennes : échec', 'Les courses déjà affichées restent.', liste({ mcSuite: 'erreur' })),
      'mc-fin': e('p_mc_liste', 'Fin de la liste', 'Plus de bouton. La course de plus de 12 mois n’a plus ni départ ni arrivée (ADR 0063) ; son reçu reste consultable.', liste({ mcSuite: 'fin' })),
      'mc-hl': e('p_mc_liste', 'Sans réseau, rien de chargé', 'Aucune course gardée sur le téléphone.', liste({ mcEtat: 'sansCache' })),
      'mc-perime': e('p_mc_liste', 'Actualisation en échec', 'La liste gardée reste affichée.', liste({ mcEtat: 'perime' })),
      'mc-erreur': e('p_mc_liste', 'Erreur du serveur', 'Aucune liste gardée.', liste({ mcEtat: 'erreur' })),
      'mc-refus': e('p_mc_liste', 'Compte désactivé', '403 : aucun réessai ne changerait la réponse.', liste({ mcEtat: 'refus' })),
      'mc-visiteur': e('p_mc_liste', 'Sans compte', 'L’accueil se voit sans compte (ADR 0061) : la liste n’est demandée qu’après la connexion.', liste({ mcEtat: 'visiteur' })),
      'mc-session': e('p_mc_liste', 'Session terminée', 'Les courses d’un compte ne restent pas à l’écran sans session.', liste({ mcEtat: 'session' })),
      'mc-recu': e('p_mc_recu', 'Reçu', 'Écran déjà livré (getRideReceipt), avec l’envoi par SMS (PR #889). « Retour » revient à la liste.', R,
        { hl: 'Un reçu déjà chargé reste affiché.',
          variantes: [
            { label: 'Chargement', go: 'mc-recu-chargement' },
            { label: 'Sans réseau, reçu jamais chargé', go: 'mc-recu-hl', net: false, erreur: true },
            { label: 'Erreur du serveur', go: 'mc-recu-erreur', erreur: true },
            { label: 'Course anonymisée', go: 'mc-recu-ancien' }
          ] }),
      'mc-recu-chargement': e('p_mc_recu', 'Reçu : chargement', 'Première lecture du reçu.', { rcEtat: 'chargement' }, { evt: { label: 'Le reçu arrive', go: 'mc-recu' } }),
      'mc-recu-hl': e('p_mc_recu', 'Reçu : sans réseau', 'Ce reçu n’a jamais été chargé sur ce téléphone.', { rcEtat: 'nonCharge' }),
      'mc-recu-erreur': e('p_mc_recu', 'Reçu : erreur', 'Le serveur ne répond pas.', { rcEtat: 'erreur' }),
      'mc-recu-ancien': e('p_mc_recu', 'Reçu d’une course anonymisée', 'Départ et arrivée absents du reçu (ADR 0063) : les deux lignes sont omises.', { rcEtat: null, rcCourse: 'ancien' })
    }
  });
})();
