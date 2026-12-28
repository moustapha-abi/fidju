/* FIDJU — prototype L0-05 : les sept parcours clés du dossier de conception (section 2).
   Chaque parcours décrit ses étapes : appareil, écran, statut de course, écran de référence
   (1 à 5, voir docs/conception/maquettes.md), événement système et cas d'erreur à jouer. */
(function () {
  var REF = {
    1: 'Accueil (passager)',
    2: 'Prix et paiement (passager)',
    3: 'Suivi du chauffeur (passager)',
    4: 'Course proposée (chauffeur)',
    5: 'Flotte en direct (back-office)'
  };

  var P = [];
  /* Le doute d'une annulation est propre à une course : une course annulée ou terminée l'efface, avec sa raison et le renvoi */
  function razAnnulation(d) { d.paMotif = ''; d.paIncertain = null; d.paDoute = null; d.paRenvoi = false; }

  /* Courses fictives du service en cours : la source des compteurs de la tablette,
     du récapitulatif de fin de service et de la remise de caisse (ADR 0012). */
  function course(id, h, origine, du, mode, statut) {
    return { id: id, h: h, origine: origine, du: du, recu: mode === 'especes' ? du : null, mode: mode, statut: statut || 'PAYEE', promo: du < 500 ? 'BIENVENUE' : null };
  }
  function matinee() {
    return [course('C-DEMO-1012', '07:31', 'helee', 500, 'especes'), course('C-DEMO-1015', '08:47', 'app', 500, 'especes'), course('C-DEMO-1018', '09:20', 'app', 400, 'especes')];
  }

  /* Rappel d'un encaissement en espèces en file ou refusé (L1-PAY-01, issue #199, proposition 52). Fonctions de variante : elles
     posent l'état du rappel et ajustent la course (refusée : elle repasse « terminée non payée » et sort des espèces à remettre ;
     en file : de même, car « Espèces à remettre » vient du cœur et ne compte pas un encaissement qu'il n'a pas reçu, comme dans l'app livrée ;
     reçue : la course repasse payée et le rappel disparaît). */
  function rappelEnc(etat, id, retour, h, origine) {
    return function (d) {
      d.service = d.service || [];
      var r = ui.course(d, id);
      if (!r) { r = course(id, h, origine, 500, 'especes'); d.service.push(r); }
      if (etat) { r.statut = 'TERMINEE'; r.recu = null; }
      else { r.statut = 'PAYEE'; r.recu = r.du; }
      d.rappelEnc = etat; d.rappelCourse = etat ? id : null; d.rappelRetour = retour;
      if (etat === 'file') d.file = Math.max(d.file || 0, 1);
      if (etat !== 'file' && d.file) d.file = 0;
    };
  }

  /* Étapes du paiement par Wave avec le QR fixe du marchand et du paiement en deux parts (ADR 0081, issue #547), jouées
     depuis le choix du mode d'une course hélée (parcours 3) et depuis l'écran espèces d'une course de l'opérateur
     (parcours 2). Chaque règle qui dépend d'une question ouverte de l'ADR est une proposition du README (39 à 49). */
  function etapesWave(h, retour) {
    return {
      'wave-qr': { app: 'chf', ecran: 'c_wave_qr', ref: 4, statut: 'TERMINEE', titre: 'Téléphone : paiement par Wave (QR du tricycle)', heure: h,
        note: 'Le chauffeur montre l\'autocollant QR du tricycle, le passager scanne et saisit le montant. Avant de déclarer, le chauffeur regarde l\'écran du passager : montant, nom du marchand, paiement réussi à l\'instant (proposition 40, question 2 de l\'ADR 0081). « Le passager a payé par Wave » est le geste principal (96 dp) : la course passe à PAYEE sur cette déclaration, sans confirmation de Wave (ADR 0081, décision 1). Pictogramme QR neutre et nom du marchand « [à fournir] » : le compte Wave de Kanuuren n\'existe pas encore (question 12, #12).',
        hl: 'Sans réseau : la déclaration est gardée sur le téléphone et partira au retour du réseau, sans doublon (proposition 46, question 13).',
        variantes: [{ label: 'Le passager ne peut pas payer par Wave', go: 'encaisser', act: 'modeEsp', erreur: true, aide: 'Repli en espèces : « Le passager paie en espèces » mène à l\'encaissement du montant dû (ADR 0009).' }] },
      'part-wave': { app: 'chf', ecran: 'c_part_wave', ref: 4, statut: 'TERMINEE', titre: 'Téléphone : part payée par Wave', heure: h,
        note: 'Pour toute course, le chauffeur saisit la part que le passager paie par Wave ; le solde en espèces s\'affiche pendant la saisie (ADR 0081, décision 2). Saisie après la fin de la course (proposition 41, question 1) ; part strictement positive et strictement inférieure au montant dû (proposition 42, question 15).',
        variantes: [{ label: 'Part égale au montant dû', go: 'part-wave', set: { partSaisie: '500', partErreur: false, partWave: null }, erreur: true, aide: 'Puis « Valider la part Wave » : le message dit la borne.' },
          { label: 'Aucun montant saisi', go: 'part-wave', set: { partSaisie: '', partErreur: false, partWave: null }, erreur: true, aide: 'Puis « Valider la part Wave ».' },
          { label: 'Part de 200 FCFA', go: 'part-wave', set: { partSaisie: '200', partErreur: false, partWave: null }, aide: 'Solde en espèces : 300 FCFA.' }] },
      'part-wave-qr': { app: 'chf', ecran: 'c_wave_qr', ref: 4, statut: 'TERMINEE', titre: 'Téléphone : part Wave à payer (QR du tricycle)', heure: h,
        note: 'Même écran que le paiement par Wave, pour la part saisie. « Le passager a payé 200 FCFA par Wave » déclare la part ; le chauffeur encaisse ensuite le solde en espèces. Pour une course de l\'opérateur ou de l\'app, la part passe aussi par le QR fixe : proposition 45 (questions 4 et 5).',
        hl: 'Sans réseau : la déclaration de la part est gardée sur le téléphone et partira au retour du réseau (proposition 46).' }
    };
  }

  /* Statut de course affiché pendant une alerte du passager : celui de l'étape du suivi d'où elle part */
  function statutSuivi(d) { return { 'vers': 'ACCEPTEE', 'suivi-surplace': 'SUR_PLACE' }[d.alerteDepuis] || 'EN_COURSE'; }
  function heureSuivi(d) { return { 'vers': '10:26', 'suivi-surplace': '10:30' }[d.alerteDepuis] || '10:33'; }

  /* ---------- Parcours 1 : commande par le passager ---------- */
  P.push({
    id: 'p1', num: 1, titre: 'Commande par le passager', acteur: 'Passager', appareils: ['tel', 'chf'],
    resume: 'Départ détecté, destination par repère, code promo, prix et montant dû, intention de paiement, attribution, suivi, paiement Wave après la course, « Course payée » et note de la course.',
    erreurs: ['Aucun chauffeur', 'Course refusée par le chauffeur', 'Paiement Wave refusé', 'Paiement en espèces choisi à la commande', 'Montant encaissé différent', 'Code promo invalide', 'Alerte pendant le suivi', 'Perte de réseau', 'Annulation par le passager', 'Annulation par le chauffeur ou l\'opérateur', 'Note de la course : sans réseau, non confirmée, refus'],
    init: function () { return { dest: 'marche', paiement: 'wave', promo: null, origine: 'app', service: matinee(), courseId: 'C-DEMO-1024', apresPaye: 'payee', sigOffert: true }; },
    chemin: ['accueil', 'prix', 'recherche', 'c-offre', 'vers', 'suivi-surplace', 'suivi-encourse', 'arrivee', 'wave-attente', 'payee'],
    etapes: {
      'accueil': { app: 'tel', ecran: 'p_accueil', ref: 1, titre: 'Accueil : où allez-vous ?', heure: '10:24',
        note: 'La position de départ est détectée. Le passager choisit une destination par repère (Marché Saint-Maur), par la recherche ou sur la carte.',
        hl: 'Sans réseau : la carte et les repères restent affichés (tuiles en cache), la disponibilité des tricycles n\'est plus garantie.' },
      'recherche-dest': { app: 'tel', ecran: 'p_recherche_dest', ref: 1, titre: 'Recherche d\'une destination', heure: '10:24',
        note: 'Recherche par quartier, repère ou adresse. Les repères locaux sont proposés en premier.' },
      'prix': { app: 'tel', ecran: 'p_prix', ref: 2, titre: 'Prix et paiement', heure: '10:24',
        note: 'Tarif unique 500 FCFA (ADR 0007). Code BIENVENUE : réduction de 100 FCFA portée à part, montant dû 400 FCFA (ADR 0013). Le mode choisi est une intention : rien n\'est débité (ADR 0009). Orange Money est grisé : prévu au lot 2.',
        hl: 'Sans réseau : le code ne peut pas être vérifié et la commande est impossible ; l\'app propose d\'appeler FIDJU.',
        variantes: [{ label: 'Saisir un code promo invalide', go: 'prix', set: { promo: null, promoSaisie: true, promoValeur: 'FIDJU2025', promoErreur: null }, aide: 'Puis appuyez sur « Appliquer ».' },
          { label: 'Payer en espèces après la course', go: 'prix', set: { paiement: 'especes' }, aide: 'Le mode « Espèces » est choisi ; puis « Commander ».' }] },
      'recherche': { app: 'tel', ecran: 'p_recherche', ref: 3, statut: 'RECHERCHE', titre: 'Recherche d\'un chauffeur', heure: '10:25',
        note: 'La course passe à DEMANDEE puis RECHERCHE. Elle est proposée au tricycle le plus proche en temps d\'arrivée.',
        evt: { label: 'Le tricycle 02 reçoit la proposition', go: 'c-offre' },
        variantes: [{ label: 'Aucun chauffeur disponible', go: 'aucun', erreur: true },
          { label: 'Annuler la demande', go: 'annuler', act: 'annulerOuvrir', v: 'recherche', erreur: true, aide: 'Confirmation, motif à choisir, puis envoi (L1-RID-04, proposition 59).' }] },
      'aucun': { app: 'tel', ecran: 'p_aucun', ref: 3, statut: 'DISPATCH_OPERATEUR', titre: 'Aucun chauffeur : relais opérateur', heure: '10:26',
        note: 'Faute de candidat, la course bascule chez l\'opérateur, qui l\'attribue à la main ou rappelle le client (L1-DSP-02). Le côté back-office se joue dans le parcours 2.',
        evt: { label: 'L\'opérateur attribue le tricycle 02', go: 'vers' },
        variantes: [{ label: 'Annuler la demande', go: 'annuler', act: 'annulerOuvrir', v: 'aucun', erreur: true, aide: 'Même confirmation que depuis la recherche (proposition 59).' },
          { label: 'L\'opérateur annule la demande', go: 'annulee-operateur', erreur: true, aide: 'Ce que voit le passager quand l\'opérateur annule (proposition 59).' }] },
      'c-offre': { app: 'chf', ecran: 'c_offre', ref: 4, statut: 'RECHERCHE', titre: 'Le chauffeur reçoit la course', heure: '10:25',
        note: 'Téléphone du tricycle 02 : prise en charge, arrivée, montant dû, mode de paiement, barre de temps restant (le délai de réponse est un paramètre d\'administration, L1-DSP-01). « Accepter » fait passer la course à ACCEPTEE ; « Refuser » la propose à un autre tricycle.',
        hl: 'Sans réseau : la réponse ne peut pas partir, « Accepter » et « Refuser » sont inactifs et l\'écran le dit ; sans réponse, la course passe à un autre tricycle.',
        variantes: [{ label: 'Délai de réponse écoulé', go: 'offre-refusee', set: { expiree: true }, erreur: true, aide: 'Sans réponse, la course est proposée à un autre tricycle.' }] },
      'offre-refusee': { app: 'chf', ecran: 'c_offre_refusee', ref: 4, statut: 'RECHERCHE', titre: 'Course refusée par le chauffeur', heure: '10:25',
        note: 'Le refus (ou le délai écoulé) laisse le chauffeur disponible : la proposition passe à un autre tricycle. Le chauffeur qui refuse n\'est pas reproposé pour cette course. Au pilote, faute d\'autre tricycle libre, la course bascule chez l\'opérateur (DISPATCH_OPERATEUR).',
        evt: { label: 'Aucun autre tricycle n\'accepte : relais opérateur', go: 'aucun' } },
      'c-vers': { app: 'chf', ecran: 'c_vers', ref: 4, statut: 'ACCEPTEE', titre: 'Téléphone : vers le passager', heure: '10:25', set: { carteEtat: null },
        note: 'Après « Accepter » : lieu de prise en charge, prénom du passager (ADR 0069), distance et temps restants. « Je suis arrivé » fait passer la course à SUR_PLACE ; l\'appel part de l\'app, sans affichage du numéro (ADR 0019). « Annuler la course » ouvre la saisie du motif obligatoire (variante du parcours). Pas de bouton Alerte à ce statut (L1-SAF-01, décision du 6 décembre 2026).',
        variantes: [{ label: 'Voir le suivi côté passager', go: 'vers' }, { label: 'Annuler la course', go: 'c-annuler', erreur: true },
          { label: 'Carte indisponible', go: 'c-vers-carte-indispo', erreur: true }, { label: 'Course sans point de prise en charge', go: 'c-vers-sans-point', erreur: true }] },
      'c-vers-carte-indispo': { app: 'chf', ecran: 'c_vers', ref: 4, statut: 'ACCEPTEE', titre: 'Téléphone : carte indisponible', heure: '10:25', set: { carteEtat: 'indisponible' },
        note: 'La carte ne s\'affiche pas (style ou tuiles en échec) : un message neutre la remplace, sans repère ni détail technique. La course reste utilisable. L\'app réessaie au retour du réseau.',
        variantes: [{ label: 'Revenir à la carte', go: 'c-vers' }] },
      'c-vers-sans-point': { app: 'chf', ecran: 'c_vers', ref: 4, statut: 'ACCEPTEE', titre: 'Téléphone : course sans point de prise en charge', heure: '10:25', set: { carteEtat: 'sanspoint' },
        note: 'La course n\'a pas de point lisible : pas de carte, pas de faux repère. Le panneau et ses gestes ne changent pas.',
        variantes: [{ label: 'Revenir à la carte', go: 'c-vers' }] },
      'c-surplace': { app: 'chf', ecran: 'c_surplace', ref: 4, statut: 'SUR_PLACE', titre: 'Téléphone : sur place', heure: '10:29',
        note: '« Démarrer la course » fait passer la course à EN_COURSE. Pas de bouton Alerte à ce statut (L1-SAF-01, décision du 6 décembre 2026).', variantes: [{ label: 'Voir le suivi côté passager', go: 'suivi-surplace' }, { label: 'Passager absent : annuler', go: 'c-annuler-sp', erreur: true }] },
      'c-encourse': { app: 'chf', ecran: 'c_encourse', ref: 4, statut: 'EN_COURSE', titre: 'Téléphone : en course', heure: '10:31',
        note: 'Arrivée, montant dû et mode de paiement. « Terminer la course » (96 dp) fait passer la course à TERMINEE. Le bouton Alerte ouvre la confirmation (étapes variantes ci-dessous ; le parcours 6 joue la réception par l\'opérateur).',
        variantes: [{ label: 'Voir le suivi côté passager', go: 'suivi-encourse' }, { label: 'Alerte du chauffeur', go: 'c-alerte', erreur: true }] },
      'c-alerte': { app: 'chf', ecran: 'c_alerte', ref: 4, statut: 'EN_COURSE', titre: 'Téléphone : confirmation de l\'alerte', heure: '10:32', set: { alerteRetour: 'c-encourse', alerteFile: false },
        note: 'Le chauffeur peut déclencher l\'alerte pendant la course, au statut EN_COURSE seulement : le bouton n\'est pas offert vers le passager ni sur place (L1-SAF-01, décision du 6 décembre 2026, PR #545). Une confirmation évite les déclenchements accidentels : « Envoyer l\'alerte » est un geste de sécurité (rouge, 96 dp, décidé), « Annuler » ramène à la course. L\'écran dit ce que l\'opérateur reçoit. Même écran dans les parcours 1, 2, 3 et 6.',
        hl: 'Sans réseau, partie livrée de l\'app : « Envoyer l\'alerte » est inactif et la raison est écrite au-dessus (« Elle n\'est pas gardée sur le téléphone »). La mise en file est la partie 2.',
        variantes: [{ label: 'Sans réseau (partie livrée)', net: false, go: 'c-alerte', erreur: true }, { label: 'Sans réseau, avec mise en file (partie 2, pas encore livrée)', net: false, go: 'c-alerte-file', erreur: true }] },
      'c-alerte-file': { app: 'chf', ecran: 'c_alerte', ref: 4, statut: 'EN_COURSE', titre: 'Téléphone : confirmation sans réseau, mise en file (partie 2)', heure: '10:32', set: { alerteRetour: 'c-encourse', alerteFile: true },
        note: 'Cible de la partie 2, pas encore livrée : sans réseau, le bouton reste actif et l\'alerte est mise en file sur le téléphone. Elle partira au retour du réseau ; la durée de garde d\'une alerte en file n\'est pas décidée (README, proposition 30).' },
      'c-alerte-envoyee': { app: 'chf', ecran: 'c_alerte_envoyee', ref: 4, statut: 'EN_COURSE', titre: 'Téléphone : alerte envoyée', heure: '10:32', set: { alerteRetour: 'c-encourse' },
        note: 'L\'alerte part avec la position du téléphone et la course. « Appeler l\'opérateur » est l\'action principale, dessinée ici pour la partie 2 : l\'app livrée ne l\'a pas encore. La réception par l\'opérateur au back-office se joue dans le parcours 6. Au retour à la course, le bouton Alerte reste offert : une seconde alerte est possible (décision du 6 décembre 2026). Le retrait d\'une alerte n\'est pas décidé. Le téléphone ne dit pas si l\'opérateur a pris l\'alerte en charge : cet accusé n\'est pas prévu pour le chauffeur (question ouverte du README).',
        hl: 'Partie 2, pas encore livrée : sans réseau, l\'écran dit « Alerte en attente d\'envoi », jamais « envoyée » ; l\'opérateur n\'a rien reçu et le chauffeur peut l\'appeler tout de suite. Ce que dit l\'écran quand le téléphone n\'a aucun signal n\'est pas décidé (proposition 30).',
        variantes: [{ label: 'Alerte en attente (partie 2)', net: false, go: 'c-alerte-envoyee', erreur: true }] },
      'vers': { app: 'tel', ecran: 'p_suivi_acceptee', ref: 3, statut: 'ACCEPTEE', titre: 'Suivi : le chauffeur arrive', heure: '10:25',
        note: 'Bandeau noir avec le temps d\'arrivée, étapes Acceptée, Sur place, En course, chauffeur (prénom, initiale, tricycle, note moyenne sur 12 mois « 4,8 ★ », ou « Nouveau chauffeur » sous 5 notes, ADR 0033), boutons Appeler, Partager (lien SMS) et Alerte. Annulation possible jusqu\'à la prise en charge. Le bouton Alerte ouvre la confirmation du parcours 6.',
        hl: 'Sans réseau : la dernière position reste affichée en grisé avec son âge ; le partage est mis en file.',
        evt: { label: 'Le chauffeur arrive au point de départ', go: 'suivi-surplace' },
        variantes: [{ label: 'Annuler la course', go: 'annuler', act: 'annulerOuvrir', v: 'vers', erreur: true, aide: 'Lien « Annuler » du suivi : confirmation, motif, envoi (proposition 59).' },
          { label: 'Perte de réseau pendant le suivi', net: false, go: 'vers', erreur: true },
          { label: 'Chauffeur avec moins de 5 notes', go: 'vers', set: { nouveauChauffeur: true }, aide: 'La note n\'est pas affichée : « Nouveau chauffeur » (ADR 0033).' },
          { label: 'Chauffeur avec 5 notes ou plus', go: 'vers', set: { nouveauChauffeur: false }, aide: 'Note moyenne sur 12 mois glissants : « 4,8 ★ ».' }] },
      'suivi-surplace': { app: 'tel', ecran: 'p_suivi_surplace', ref: 3, statut: 'SUR_PLACE', titre: 'Suivi : chauffeur sur place', heure: '10:29',
        note: 'Le chauffeur a signalé son arrivée. Le passager reçoit une notification (SMS de secours si l\'app n\'est pas joignable).',
        evt: { label: 'Le passager monte, la course démarre', go: 'suivi-encourse' },
        variantes: [{ label: 'Annuler la course', go: 'annuler', act: 'annulerOuvrir', v: 'suivi-surplace', erreur: true, aide: 'Offerte aussi avec le chauffeur sur place (proposition 59).' }] },
      'suivi-encourse': { app: 'tel', ecran: 'p_suivi_encourse', ref: 3, statut: 'EN_COURSE', titre: 'Suivi : en course', heure: '10:31',
        note: 'Trajet vers la destination. L\'annulation n\'est plus proposée après la prise en charge : le lien « Annuler » a disparu (proposition 59).',
        evt: { label: 'Arrivée : le chauffeur termine la course', go: 'arrivee' } },
      'annulee': { app: 'tel', ecran: 'p_annulee', statut: 'ANNULEE', titre: 'Course annulée', heure: '10:26', set: function (d) { d.paPar = 'passager'; razAnnulation(d); },
        note: 'Annulation avant la prise en charge : aucun remboursement, rien n\'ayant été débité (ADR 0009). Textes de l\'app, repris mot pour mot.',
        variantes: [{ label: 'Annulée par le chauffeur', go: 'annulee-chauffeur', aide: 'Ce que voit le passager quand le chauffeur annule (proposition 59).' },
          { label: 'Annulée par l\'opérateur', go: 'annulee-operateur', aide: 'Ce que voit le passager quand l\'opérateur annule (proposition 59).' }] },
      'annulee-chauffeur': { app: 'tel', ecran: 'p_annulee', statut: 'ANNULEE', titre: 'Course annulée par le chauffeur', heure: '10:27', set: function (d) { d.paPar = 'chauffeur'; razAnnulation(d); },
        note: 'Le passager est informé par notification (cancelRide) et l\'écran de suivi passe à ANNULEE : le rôle de l\'auteur est rendu (cancellation.cancelledBy.role). Une seule phrase nouvelle, « Votre chauffeur a annulé la course. » ; ni le motif saisi par le chauffeur, ni aucune donnée du chauffeur ne sont ajoutés (choix ouvert, proposition 59). Aucun remboursement : rien n\'a été débité.' },
      'annulee-operateur': { app: 'tel', ecran: 'p_annulee', statut: 'ANNULEE', titre: 'Course annulée par l\'opérateur', heure: '10:27', set: function (d) { d.paPar = 'operateur'; razAnnulation(d); },
        note: 'Même écran quand l\'opérateur annule la demande (par exemple depuis « Demandes sans chauffeur ») : « Un opérateur FIDJU a annulé la course. ». Le motif saisi par l\'opérateur n\'est pas montré (choix ouvert, proposition 59).' },
      'arrivee': { app: 'tel', ecran: 'p_arrivee', ref: 3, statut: 'TERMINEE', titre: 'Arrivée : montant dû', heure: '10:41', set: razAnnulation,
        note: 'La course passe à TERMINEE : le passager voit le montant dû et valide le paiement Wave. Il peut aussi payer en espèces au chauffeur. Si « Espèces » a été choisi à la commande, l\'app attend la confirmation du chauffeur : la suite se joue sur le téléphone du chauffeur.',
        hl: 'Sans réseau : le paiement Wave est impossible, l\'app invite à payer en espèces au chauffeur.',
        evt: { label: 'Voir le téléphone du chauffeur', go: 'paiement', si: function (d) { return d.paiement === 'especes'; } } },
      'wave-attente': { app: 'tel', ecran: 'p_wave_attente', ref: 3, statut: 'TERMINEE', titre: 'Paiement Wave en cours', heure: '10:41',
        note: 'Le passager confirme dans Wave. La notification serveur de Wave fait passer la course à PAYEE. Délai d\'attente : paramètre à fixer.',
        evt: { label: 'Wave confirme le paiement', go: 'payee', set: { modeFinal: 'wave' } },
        variantes: [{ label: 'Paiement Wave refusé', go: 'wave-refuse', erreur: true }] },
      'wave-refuse': { app: 'tel', ecran: 'p_wave_refuse', ref: 3, statut: 'TERMINEE', titre: 'Paiement refusé : repli espèces', heure: '10:42',
        note: 'Paiement refusé, abandonné ou délai dépassé : l\'app invite à payer en espèces ; le téléphone propose « Encaisser en espèces » (ADR 0009).',
        evt: { label: 'Voir le téléphone du chauffeur', go: 'paiement', set: { waveRefuse: true } } },
      'especes-attente': { app: 'tel', ecran: 'p_especes_attente', ref: 3, statut: 'TERMINEE', titre: 'Paiement en espèces', heure: '10:42',
        note: 'Le passager paie en espèces ; le chauffeur confirme l\'encaissement sur son téléphone.',
        evt: { label: 'Voir le téléphone du chauffeur', go: 'paiement', set: { paiement: 'especes' } } },
      'paiement': { app: 'chf', ecran: 'c_paiement', ref: 4, statut: 'TERMINEE', titre: 'Téléphone : encaissement', heure: '10:42',
        note: 'Pendant l\'attente Wave, le téléphone affiche « Paiement Wave en attente » et « Encaisser en espèces » (possible à tout moment, ADR 0061 point 6) ; le délai d\'attente est un paramètre d\'administration (L1-PAY-02), à fixer. Après un refus, un abandon ou le délai écoulé, l\'encaissement en espèces est proposé directement.',
        hl: 'Sans réseau : l\'écran garde « Paiement Wave en attente », la confirmation de Wave ne peut pas arriver et l\'encaissement en espèces reste possible, mis en file (L1-PAY-02).',
        variantes: [{ label: 'Wave confirme le paiement', go: 'paye', act: 'payerWave', aide: 'La notification serveur de Wave fait passer la course à PAYEE, mode Wave.' }] },
      'encaisser': { app: 'chf', ecran: 'c_encaisser', ref: 4, statut: 'TERMINEE', titre: 'Téléphone : confirmer l\'encaissement', heure: '10:42',
        note: 'Le téléphone propose le montant dû, « Encaisser » en 96 dp ; un montant reçu différent ouvre l\'écart et son motif obligatoire (L1-PAY-01). L\'écart de l\'exemple (−100 FCFA) est fixe : la saisie du montant reçu et le trop-perçu restent à trancher. Le montant confirmé est le montant payé repris sur le reçu du passager.',
        hl: 'Sans réseau : l\'encaissement est mis en file et rejoué au retour du réseau, sans doublon (identifiant client unique).',
        variantes: [{ label: 'Le montant reçu est différent', go: 'encaisser', set: { ecart: true, motif: null }, erreur: true, aide: 'Choisissez un motif : « Confirmer » reste inactif tant qu\'aucun motif n\'est choisi.' }] },
      'paye': { app: 'chf', ecran: 'c_paye', ref: 4, statut: 'PAYEE', titre: 'Téléphone : course payée', heure: '10:42',
        note: 'La course passe à PAYEE, dans le mode confirmé (espèces encaissées par le chauffeur, ou Wave). Les espèces comptent dans le montant attendu de la remise de caisse. Sans réseau (choix C, 9 décembre 2026, issue #562) : la pastille dit « Payée · en file », mais l\'écran ne dit pas « Course payée » ; il dit « Encaissement en file, pas encore reçu par FIDJU » (espèces) ou « Déclaration en file, pas encore reçue par FIDJU » (Wave, QR), avec la consigne « Gardez le téléphone allumé. ».',
        evt: { label: 'Voir l\'écran du passager', go: 'payee' },
        variantes: [{ label: 'Signaler le passager', go: 'c-signaler', aide: 'Porte d\'entrée secondaire sous « Je suis disponible » (L1-SAF-02, issue #635).' }] },
      'recu': { app: 'tel', ecran: 'p_recu', ref: 3, statut: 'PAYEE', titre: 'Reçu (L1-PAY-04, reporté)', heure: '10:42',
        note: 'Reçu (L1-PAY-04), reporté après le 22 décembre (ADR 0064) : il n\'est pas dans le parcours principal. Date au fuseau Africa/Dakar, prix annoncé, réduction, montant payé, mode, référence de transaction fictive. En espèces, le montant payé est celui que le chauffeur a confirmé ; s\'il diffère du montant dû, celui-ci est rappelé (proposition). Envoi par SMS. La note de la course n\'est plus sur cette page : elle est sur « Course payée » (proposition 62).' },
      'alerte-confirm': { app: 'tel', ecran: 'p_alerte_confirm', ref: 3, statut: statutSuivi, titre: 'Alerte : confirmation', heure: heureSuivi,
        note: 'Même écran que le parcours 6 : une confirmation évite les déclenchements accidentels (L1-SAF-01). « Annuler » ramène à l\'étape du suivi d\'où part l\'alerte.' },
      'alerte-envoyee': { app: 'tel', ecran: 'p_alerte_envoyee', ref: 3, statut: statutSuivi, titre: 'Alerte envoyée', heure: heureSuivi,
        note: 'Même écran que le parcours 6. « Retour au suivi » ramène à l\'étape d\'où part l\'alerte. La réception par l\'opérateur au back-office se joue dans le parcours 6.',
        hl: 'Sans réseau (proposition) : l\'alerte part au retour du réseau et l\'app propose l\'appel téléphonique à l\'opérateur, qui ne demande pas de données.',
        variantes: [{ label: 'Alerte sans réseau', net: false, go: 'alerte-envoyee', erreur: true }] }
    }
  });

  /* ---------- Parcours 2 : commande par l'opérateur ---------- */
  P.push({
    id: 'p2', num: 2, titre: 'Commande par l\'opérateur', acteur: 'Opérateur d\'exploitation', appareils: ['bo', 'chf'],
    resume: 'Un client sans smartphone appelle : l\'opérateur saisit téléphone, départ et destination, voit le tarif unique, et la course suit le même cycle avec SMS au client.',
    erreurs: ['Aucun chauffeur : attribution manuelle', 'Course refusée par le chauffeur', 'Issue inconnue après la création', 'Montant encaissé différent', 'Perte de réseau (tablette)'],
    init: function () { return { origine: 'operateur', paiement: 'especes', service: matinee(), courseId: 'C-DEMO-1025', apresPaye: 'bo-course-payee', sigOffert: true, apresAttrib: 'vers' }; },
    chemin: ['bo-flotte', 'bo-creer', 'bo-course-recherche', 'c-offre', 'vers', 'paiement', 'encaisser', 'paye', 'bo-course-payee'],
    etapes: {
      'bo-flotte': { app: 'bo', ecran: 'bo_flotte', ref: 5, titre: 'Flotte en direct', heure: '10:24',
        note: 'Menu latéral, carte avec la zone de service et les 8 tricycles numérotés de 01 à 08 (ADR 0061), demandes sans chauffeur en tête de colonne, liste des véhicules (dont une tablette silencieuse avec Appeler). Les remises de caisse ne sont pas montrées à l\'opérateur : elles sont réservées au gestionnaire de flotte et à l\'administrateur (ADR 0012).' },
      'bo-creer': { app: 'bo', ecran: 'bo_creer', ref: 5, statut: '—', titre: 'Créer une course pour un client', heure: '10:24',
        note: 'Téléphone, départ et destination par repère ; le tarif unique en vigueur est affiché avant validation (L1-RID-02). Paiement : espèces seulement au lot 1, proposition à confirmer.',
        variantes: [{ label: 'Issue inconnue : la réponse du serveur est perdue', go: 'bo-creer-inconnu', erreur: true }] },
      'bo-creer-inconnu': { app: 'bo', ecran: 'bo_creer_inconnu', ref: 5, statut: '—', titre: 'Issue inconnue : le volet après l\'envoi', heure: '10:24',
        note: 'La réponse n\'arrive pas : on ne sait pas si la course existe. Comme dans le back-office livré, le volet reste ouvert avec le message d\'erreur réseau. Un nouvel essai depuis ce volet ne crée pas la course deux fois. « Annuler » ou la croix renvoient vers « Courses ».' },
      'bo-courses-inconnu': { app: 'bo', ecran: 'bo_courses_inconnu', ref: 5, statut: '—', titre: 'Issue inconnue : renvoi vers « Courses »', heure: '10:24',
        note: 'Proposition à valider par le product owner titulaire (README, proposition 65). Le back-office livré ouvre « Courses » sans message. Ici, un avertissement explique le renvoi, sans dire que la course existe.',
        variantes: [{ label: 'La course figure dans la liste', go: 'bo-courses-inconnu-presente' }] },
      'bo-courses-inconnu-presente': { app: 'bo', ecran: 'bo_courses_inconnu_presente', ref: 5, statut: 'RECHERCHE', titre: 'Issue inconnue : la course figure dans la liste', heure: '10:24',
        note: 'La course avait été enregistrée : elle est en tête de la liste, il ne faut pas la ressaisir (proposition 65).' },
      'bo-course-recherche': { app: 'bo', ecran: 'bo_courses_creee', ref: 5, statut: 'RECHERCHE', titre: 'Course créée : retour sur « Courses »', heure: '10:24',
        note: 'Après la création depuis la flotte, l\'opérateur arrive sur « Courses » : message de création et nouvelle course en tête, comme dans le back-office livré. La course suit le même cycle que depuis l\'app.',
        evt: { label: 'Le tricycle 02 reçoit la proposition', go: 'c-offre' },
        variantes: [{ label: 'Aucun tricycle n\'accepte', go: 'bo-sans-chauffeur', erreur: true }] },
      'bo-sans-chauffeur': { app: 'bo', ecran: 'bo_sans_chauffeur', ref: 5, statut: 'DISPATCH_OPERATEUR', titre: 'Demande sans chauffeur', heure: '10:26',
        note: 'La course passe à DISPATCH_OPERATEUR et apparaît dans « Demandes sans chauffeur » : attribuer, rappeler le client ou annuler en l\'informant.' },
      'bo-attribuer': { app: 'bo', ecran: 'bo_attribuer', ref: 5, statut: 'DISPATCH_OPERATEUR', titre: 'Attribution manuelle', heure: '10:26',
        note: 'L\'opérateur choisit un tricycle en service sur un véhicule actif et prévient le client par SMS.' },
      'c-offre': { app: 'chf', ecran: 'c_offre', ref: 4, statut: 'RECHERCHE', titre: 'Le chauffeur reçoit la course', heure: '10:25',
        note: 'L\'origine « Opérateur » est affichée ; paiement en espèces. « Refuser » la propose à un autre tricycle.',
        hl: 'Sans réseau : la réponse ne peut pas partir, « Accepter » et « Refuser » sont inactifs et l\'écran le dit.',
        variantes: [{ label: 'Délai de réponse écoulé', go: 'offre-refusee', set: { expiree: true }, erreur: true }] },
      'offre-refusee': { app: 'chf', ecran: 'c_offre_refusee', ref: 4, statut: 'RECHERCHE', titre: 'Course refusée par le chauffeur', heure: '10:25',
        note: 'Le refus (ou le délai écoulé) laisse le chauffeur disponible ; la proposition passe à un autre tricycle, ou au dispatch opérateur à défaut.',
        evt: { label: 'Aucun tricycle n\'accepte : demande sans chauffeur', go: 'bo-sans-chauffeur' } },
      'c-vers': { app: 'chf', ecran: 'c_vers', ref: 4, statut: 'ACCEPTEE', titre: 'Téléphone : vers le passager', heure: '10:26',
        note: 'Course de l\'opérateur : lieu de prise en charge et prénom du client.', variantes: [{ label: 'Voir le suivi au back-office', go: 'vers' }] },
      'c-surplace': { app: 'chf', ecran: 'c_surplace', ref: 4, statut: 'SUR_PLACE', titre: 'Téléphone : sur place', heure: '10:30', note: '« Démarrer la course » fait passer la course à EN_COURSE. Pas de bouton Alerte à ce statut (L1-SAF-01, décision du 6 décembre 2026).' },
      'c-encourse': { app: 'chf', ecran: 'c_encourse', ref: 4, statut: 'EN_COURSE', titre: 'Téléphone : en course', heure: '10:32', note: 'Montant dû 500 FCFA, paiement en espèces. « Terminer la course » fait passer la course à TERMINEE.',
        variantes: [{ label: 'Alerte du chauffeur', go: 'c-alerte', erreur: true }] },
      'c-alerte': { app: 'chf', ecran: 'c_alerte', ref: 4, statut: 'EN_COURSE', titre: 'Téléphone : confirmation de l\'alerte', heure: '10:33', set: { alerteRetour: 'c-encourse', alerteFile: false },
        note: 'Le chauffeur peut déclencher l\'alerte pendant la course, au statut EN_COURSE seulement : le bouton n\'est pas offert vers le passager ni sur place (L1-SAF-01, décision du 6 décembre 2026, PR #545). Une confirmation évite les déclenchements accidentels : « Envoyer l\'alerte » est un geste de sécurité (rouge, 96 dp, décidé), « Annuler » ramène à la course. L\'écran dit ce que l\'opérateur reçoit. Même écran dans les parcours 1, 2, 3 et 6.',
        hl: 'Sans réseau, partie livrée de l\'app : « Envoyer l\'alerte » est inactif et la raison est écrite au-dessus (« Elle n\'est pas gardée sur le téléphone »). La mise en file est la partie 2.',
        variantes: [{ label: 'Sans réseau (partie livrée)', net: false, go: 'c-alerte', erreur: true }, { label: 'Sans réseau, avec mise en file (partie 2, pas encore livrée)', net: false, go: 'c-alerte-file', erreur: true }] },
      'c-alerte-file': { app: 'chf', ecran: 'c_alerte', ref: 4, statut: 'EN_COURSE', titre: 'Téléphone : confirmation sans réseau, mise en file (partie 2)', heure: '10:33', set: { alerteRetour: 'c-encourse', alerteFile: true },
        note: 'Cible de la partie 2, pas encore livrée : sans réseau, le bouton reste actif et l\'alerte est mise en file sur le téléphone. Elle partira au retour du réseau ; la durée de garde d\'une alerte en file n\'est pas décidée (README, proposition 30).' },
      'c-alerte-envoyee': { app: 'chf', ecran: 'c_alerte_envoyee', ref: 4, statut: 'EN_COURSE', titre: 'Téléphone : alerte envoyée', heure: '10:33', set: { alerteRetour: 'c-encourse' },
        note: 'L\'alerte part avec la position du téléphone et la course. « Appeler l\'opérateur » est l\'action principale, dessinée ici pour la partie 2 : l\'app livrée ne l\'a pas encore. La réception par l\'opérateur au back-office se joue dans le parcours 6. Au retour à la course, le bouton Alerte reste offert : une seconde alerte est possible (décision du 6 décembre 2026). Le retrait d\'une alerte n\'est pas décidé. Le téléphone ne dit pas si l\'opérateur a pris l\'alerte en charge : cet accusé n\'est pas prévu pour le chauffeur (question ouverte du README).',
        hl: 'Partie 2, pas encore livrée : sans réseau, l\'écran dit « Alerte en attente d\'envoi », jamais « envoyée » ; l\'opérateur n\'a rien reçu et le chauffeur peut l\'appeler tout de suite. Ce que dit l\'écran quand le téléphone n\'a aucun signal n\'est pas décidé (proposition 30).',
        variantes: [{ label: 'Alerte en attente (partie 2)', net: false, go: 'c-alerte-envoyee', erreur: true }] },
      'vers': { app: 'bo', ecran: 'bo_course_acceptee', ref: 5, statut: 'ACCEPTEE', titre: 'Suivi de la course et SMS', heure: '10:26',
        note: 'Le back-office suit la course en direct ; le client reçoit les étapes clés par SMS (L1-RID-02).',
        evt: { label: 'Prise en charge, course, arrivée', go: 'paiement' } },
      'paiement': { app: 'chf', ecran: 'c_paiement', ref: 4, statut: 'TERMINEE', titre: 'Téléphone : encaissement', heure: '10:41', set: { partWave: null, partSaisie: '', partErreur: false },
        note: 'Course terminée : encaissement du tarif en espèces. Le lien « Une partie par Wave, le reste en espèces » ouvre la saisie de la part Wave, pour toute course (ADR 0081, décision 2 ; proposition 45).' },
      'encaisser': { app: 'chf', ecran: 'c_encaisser', ref: 4, statut: 'TERMINEE', titre: 'Téléphone : confirmer l\'encaissement', heure: '10:42',
        note: 'Montant dû proposé ; un écart exige un motif. Le montant confirmé est celui du reçu envoyé par SMS au client.',
        hl: 'Sans réseau : l\'encaissement est mis en file et rejoué au retour du réseau, sans doublon.' },
      'paye': { app: 'chf', ecran: 'c_paye', ref: 4, statut: 'PAYEE', titre: 'Téléphone : course payée', heure: '10:42', note: 'Course payée en espèces, ou en deux parts si une part a été payée par Wave (le reçu SMS d\'une course en deux parts reste à décrire : question 7 de l\'ADR 0081). Sans réseau (choix C, 9 décembre 2026, issue #562) : la pastille dit « Payée · en file », mais l\'écran ne dit pas « Course payée » ; il dit « Encaissement en file, pas encore reçu par FIDJU » (espèces) ou « Déclaration en file, pas encore reçue par FIDJU » (Wave, QR), avec la consigne « Gardez le téléphone allumé. ».' ,
        variantes: [{ label: 'Signaler le passager', go: 'c-signaler', aide: 'Porte d\'entrée secondaire sous « Je suis disponible » (L1-SAF-02, issue #635).' }] },
      'bo-course-payee': { app: 'bo', ecran: 'bo_course_payee', ref: 5, statut: 'PAYEE', titre: 'Course payée, reçu par SMS', heure: '10:42',
        note: 'Le reçu part par SMS au numéro saisi par l\'opérateur (L1-PAY-04) : numéro de reçu, date, montant payé et mode, sans départ ni arrivée. Le montant payé est celui que le chauffeur a confirmé à l\'encaissement. Contenu des SMS en attente de l\'arbitrage de l\'issue #31.' }
    }
  });

  (function () { var w = etapesWave('10:41'); for (var k in w) P[P.length - 1].etapes[k] = w[k]; })();

  /* ---------- Parcours 3 : course hélée ---------- */
  P.push({
    id: 'p3', num: 3, titre: 'Course hélée', acteur: 'Chauffeur', appareils: ['chf', 'bo'],
    resume: 'Un passager arrête le tricycle dans la rue : la course démarre en un geste, au tarif en vigueur. À la fin, il paie en espèces, par Wave en scannant le QR du tricycle, ou une partie par Wave et le solde en espèces.',
    erreurs: ['Montant encaissé différent', 'Wave par le QR du tricycle', 'Paiement en deux parts, part trop élevée', 'Alerte pendant la course', 'Perte de réseau pendant la course'],
    init: function () { return { origine: 'helee', paiement: 'especes', service: matinee().concat([course('C-DEMO-1026', '09:58', 'helee', 500, 'especes')]), courseId: 'C-DEMO-1030', apresPaye: 'dispo-apres', debut: '07:04' }; },
    chemin: ['dispo', 'helee', 'helee-dest', 'helee-fin', 'paiement', 'encaisser', 'paye', 'dispo-apres'],
    etapes: {
      'dispo': { app: 'chf', ecran: 'c_dispo', ref: 4, titre: 'Disponible', heure: '10:12',
        note: 'Téléphone en portrait : carte en haut, état « Disponible » en grand, compteurs « Courses du jour » et « Espèces à remettre », puis le geste clé « Course hélée » (96 dp) et « Fermer mon service » en action secondaire. Sans réseau, aucune nouvelle course n\'arrive : l\'état le dit, la course hélée reste possible. ' },
      'helee': { app: 'chf', ecran: 'c_helee', ref: 4, statut: 'EN_COURSE', titre: 'Course hélée démarrée', heure: '10:12',
        note: 'Un seul geste crée la course au statut EN_COURSE, origine « hélée », départ à la position actuelle, prix 500 FCFA. La destination est requise avant « Terminer la course » (le cœur refuse sinon), sans effet sur le prix : « Ajouter la destination » la saisit par repère, pendant la course. Le bouton Alerte ouvre la confirmation (étapes variantes ci-dessous).',
        hl: 'Sans réseau : la course est créée sur le téléphone et envoyée au retour du réseau ; l\'écran le dit.',
        variantes: [{ label: 'Terminer sans destination', go: 'helee-requise', erreur: true }, { label: 'Voir la course au back-office', go: 'bo-helee' }, { label: 'Perte de réseau pendant la course', net: false, go: 'helee', erreur: true },
          { label: 'Alerte du chauffeur', go: 'c-alerte', erreur: true }, { label: 'Voir les actions en attente d\'envoi', net: false, go: 'file' }] },
      'helee-requise': { app: 'chf', ecran: 'c_helee', ref: 4, statut: 'EN_COURSE', titre: 'Destination requise', heure: '10:14', set: { heleeDest: null, heleeRequise: true },
        note: 'Le chauffeur a touché « Terminer la course » sans destination : le cœur refuse (422 DROPOFF_REQUIRED), la course reste EN_COURSE. L\'écran explique le refus ; « Ajouter la destination » ouvre le choix du repère, puis « Terminer la course » peut être touché de nouveau.',
        variantes: [{ label: 'Ajouter la destination', go: 'helee-dest' }] },
      'helee-dest': { app: 'chf', ecran: 'c_helee_dest', ref: 4, statut: 'EN_COURSE', titre: 'Destination (requise pour terminer)', heure: '10:14', note: 'Choix rapide par repère. Sans effet sur le prix.' },
      'helee-fin': { app: 'chf', ecran: 'c_helee', ref: 4, statut: 'EN_COURSE', titre: 'Course hélée avec destination', heure: '10:16', note: 'Destination enregistrée : « Terminer la course » est accepté et mène à l\'encaissement.' },
      'bo-helee': { app: 'bo', ecran: 'bo_helee', ref: 5, statut: 'EN_COURSE', titre: 'La course hélée au back-office', heure: '10:13',
        note: 'La course apparaît en direct au back-office (L1-RID-03).', evt: { label: 'Revenir au téléphone', go: 'helee' } },
      'paiement': { app: 'chf', ecran: 'c_paiement', ref: 4, statut: 'TERMINEE', titre: 'Course terminée : choix du mode', heure: '10:20', set: { partWave: null, partSaisie: '', partErreur: false },
        note: 'Le chauffeur choisit comment le passager paie (ADR 0081) : espèces (jaune, cas courant, marche sans réseau), Wave par le QR du tricycle, ou une partie par Wave et le solde en espèces. Aucun mode n\'est imposé : la mise en avant des espèces est une proposition (proposition 39).',
        hl: 'Sans réseau : les trois choix restent possibles ; ce qui est choisi est gardé sur le téléphone et envoyé au retour du réseau.' },
      'encaisser': { app: 'chf', ecran: 'c_encaisser', ref: 4, statut: 'TERMINEE', titre: 'Encaissement', heure: '10:20',
        note: 'Le montant dû est proposé. « Le montant est différent » montre l\'écart et le motif obligatoire. Après une part Wave, l\'écran propose le solde en espèces et rappelle la part déjà payée par Wave (proposition 44, question 14).',
        hl: 'Sans réseau : l\'encaissement est enregistré sur le téléphone et rejoué au retour du réseau.' },
      'paye': { app: 'chf', ecran: 'c_paye', ref: 4, statut: 'PAYEE', titre: 'Course payée', heure: '10:20', note: 'Le montant affiché est celui que le chauffeur a confirmé ; en cas d\'écart, le montant dû et l\'écart sont rappelés. Course payée en deux parts : une ligne par part et son mode, puis le total (proposition 49, question 7) ; course payée par Wave : « Payé par Wave, déclaré sur le téléphone », sans « confirmé ». Les compteurs du jour sont mis à jour. Pas de reçu passager pour une course hélée sans compte : question ouverte L1-PAY-04. Sans réseau (choix C, 9 décembre 2026, issue #562) : la pastille dit « Payée · en file », mais l\'écran ne dit pas « Course payée » ; il dit « Encaissement en file, pas encore reçu par FIDJU » (espèces) ou « Déclaration en file, pas encore reçue par FIDJU » (Wave, QR), avec la consigne « Gardez le téléphone allumé. ».' },
      'c-alerte': { app: 'chf', ecran: 'c_alerte', ref: 4, statut: 'EN_COURSE', titre: 'Téléphone : confirmation de l\'alerte', heure: '10:15', set: { alerteRetour: 'helee', alerteFile: false },
        note: 'Le chauffeur peut déclencher l\'alerte pendant la course, au statut EN_COURSE seulement : le bouton n\'est pas offert vers le passager ni sur place (L1-SAF-01, décision du 6 décembre 2026, PR #545). Une confirmation évite les déclenchements accidentels : « Envoyer l\'alerte » est un geste de sécurité (rouge, 96 dp, décidé), « Annuler » ramène à la course. L\'écran dit ce que l\'opérateur reçoit. Même écran dans les parcours 1, 2, 3 et 6.',
        hl: 'Sans réseau, partie livrée de l\'app : « Envoyer l\'alerte » est inactif et la raison est écrite au-dessus (« Elle n\'est pas gardée sur le téléphone »). La mise en file est la partie 2.',
        variantes: [{ label: 'Sans réseau (partie livrée)', net: false, go: 'c-alerte', erreur: true }, { label: 'Sans réseau, avec mise en file (partie 2, pas encore livrée)', net: false, go: 'c-alerte-file', erreur: true }] },
      'c-alerte-file': { app: 'chf', ecran: 'c_alerte', ref: 4, statut: 'EN_COURSE', titre: 'Téléphone : confirmation sans réseau, mise en file (partie 2)', heure: '10:15', set: { alerteRetour: 'helee', alerteFile: true },
        note: 'Cible de la partie 2, pas encore livrée : sans réseau, le bouton reste actif et l\'alerte est mise en file sur le téléphone. Elle partira au retour du réseau ; la durée de garde d\'une alerte en file n\'est pas décidée (README, proposition 30).' },
      'c-alerte-envoyee': { app: 'chf', ecran: 'c_alerte_envoyee', ref: 4, statut: 'EN_COURSE', titre: 'Téléphone : alerte envoyée', heure: '10:15', set: { alerteRetour: 'helee' },
        note: 'L\'alerte part avec la position du téléphone et la course. « Appeler l\'opérateur » est l\'action principale, dessinée ici pour la partie 2 : l\'app livrée ne l\'a pas encore. La réception par l\'opérateur au back-office se joue dans le parcours 6. Au retour à la course, le bouton Alerte reste offert : une seconde alerte est possible (décision du 6 décembre 2026). Le retrait d\'une alerte n\'est pas décidé. Le téléphone ne dit pas si l\'opérateur a pris l\'alerte en charge : cet accusé n\'est pas prévu pour le chauffeur (question ouverte du README).',
        hl: 'Partie 2, pas encore livrée : sans réseau, l\'écran dit « Alerte en attente d\'envoi », jamais « envoyée » ; l\'opérateur n\'a rien reçu et le chauffeur peut l\'appeler tout de suite. Ce que dit l\'écran quand le téléphone n\'a aucun signal n\'est pas décidé (proposition 30).',
        variantes: [{ label: 'Alerte en attente (partie 2)', net: false, go: 'c-alerte-envoyee', erreur: true }] },
      'file': { app: 'chf', ecran: 'c_file', statut: 'EN_COURSE', titre: 'Actions en attente d\'envoi', heure: '10:16', set: { file: 2, fileRetour: 'helee' },
        note: 'La file locale vue depuis le bandeau « Hors réseau » : les actions gardées sur le téléphone et leur état (ADR 0014, point 4). Réseau revenu, l\'écran dit que tout est parti. Aucune action ne se supprime depuis cet écran. Vue pendant la course, l\'écran ramène à la course et non au service. Le point d\'entrée (toucher le bandeau) reste à confirmer (README).' },
      'dispo-apres': { app: 'chf', ecran: 'c_dispo', ref: 4, titre: 'De nouveau disponible', heure: '10:21', note: 'Retour au statut Disponible, compteurs à jour : « Espèces à remettre » ne compte que les espèces, jamais une part Wave (ADR 0081, décision 4). Si l\'encaissement n\'est pas encore reçu par FIDJU (en file, ou refusé au renvoi), un rappel s\'affiche au-dessus de l\'état, tant que le cœur ne l\'a pas accepté : carte à toucher, qui ouvre la course concernée (proposition 52). Il ne bloque rien : « Course hélée » et « Fermer mon service » restent offerts.',
        variantes: [{ label: 'Encaissement resté en file (sans réseau)', net: false, go: 'dispo-apres', set: rappelEnc('file', 'C-DEMO-1030', 'dispo-apres', '10:20', 'helee'), aide: 'Rappel « Encaissement en file, pas encore reçu par FIDJU ». Touchez la carte pour ouvrir la course. « Espèces à remettre » ne compte pas l\'encaissement tant que FIDJU ne l\'a pas reçu (compteurs du cœur).' },
          { label: 'Réseau revenu, encaissement pas encore parti', net: true, go: 'dispo-apres', set: rappelEnc('file', 'C-DEMO-1030', 'dispo-apres', '10:20', 'helee'), aide: 'Même rappel : tant que FIDJU n\'a rien reçu, il reste.' },
          { label: 'Encaissement refusé au renvoi (remise déjà validée)', net: true, go: 'dispo-apres', erreur: true, set: rappelEnc('refus', 'C-DEMO-1030', 'dispo-apres', '10:20', 'helee'), aide: 'Rappel « Encaissement refusé » avec la consigne de prévenir le gestionnaire de flotte. Le compteur « Espèces à remettre » ne compte pas la course.' },
          { label: 'Encaissement reçu par FIDJU : le rappel disparaît', net: true, go: 'dispo-apres', set: rappelEnc(null, 'C-DEMO-1030', 'dispo-apres', '10:20', 'helee') }] },
      'enc-suivi': { app: 'chf', ecran: 'c_enc_suivi', ref: 4, statut: 'TERMINEE', titre: 'Course concernée par le rappel', heure: '10:22',
        note: 'Ouverte depuis la carte de rappel (proposition 52). Reprend les deux écrans de l\'app livrée : encaissement en file (pastille « Payée · en file », « Encaissement en file, pas encore reçu par FIDJU ») ou « Encaissement refusé » avec sa cause. « Je suis disponible » en geste principal, « Actualiser » en secondaire (inactif sans réseau). Les autres causes de refus (montant dû changé, course introuvable) et l\'encaissement expiré gardent le texte de l\'app : ils ne sont pas redessinés ici.' }
    }
  });
  (function () { var w = etapesWave('10:20'); for (var k in w) P[P.length - 1].etapes[k] = w[k]; })();

  /* ---------- Parcours 4 : prise de service ---------- */
  P.push({
    id: 'p4', num: 4, titre: 'Prise de service du chauffeur', acteur: 'Chauffeur', appareils: ['chf'],
    resume: 'Connexion par matricule et mot de passe, planning, contrôle rapide du véhicule, kilométrage, passage au statut Disponible.',
    erreurs: ['Matricule ou mot de passe incorrect', 'Kilométrage inférieur au dernier relevé', 'Prise de service hors planning', 'Perte de réseau'],
    init: function () { return { km: '12486', service: [], kmSuite: 'dispo', debut: '07:04', idAff: 'B', idAttente: false }; },
    chemin: ['connexion', 'planning', 'controle', 'km-debut', 'dispo'],
    etapes: {
      'connexion': { app: 'chf', ecran: 'c_connexion', titre: 'Connexion chauffeur', heure: '07:02', set: { recette: false, msPerdue: false },
        note: 'Téléphone en portrait, une colonne (ADR 0056). Matricule et mot de passe créés par l\'administrateur ; pas de code SMS (ADR 0010). Les champs, le bouton et les messages d\'échec forment la page Keycloak intégrée ; le logo, l\'heure, le tricycle et les rappels sont natifs (ADR 0055). En production, les deux champs sont vides à chaque affichage ; matricule ni mémorisé ni prérempli (ADR 0055, décision 3, exigences maintenues). Les valeurs affichées (DEMO-002, mot de passe) sont fictives. Un échec ne dit pas lequel des deux est faux.',
        hl: 'Sans réseau : l\'app ne charge pas la page de connexion ; elle affiche son propre message et un bouton « Réessayer » (ADR 0055, règle 4 i).',
        variantes: [{ label: 'Matricule ou mot de passe incorrect', go: 'connexion', set: { loginErreur: true, loginTrop: false }, erreur: true },
          { label: 'Trop d\'essais (blocage temporaire)', go: 'connexion', set: { loginTrop: true, loginErreur: false }, erreur: true },
          { label: 'Voir la zone servie par Keycloak', go: 'connexion', set: { zoneKc: true }, aide: 'Cadre pointillé : la page de connexion intégrée (ADR 0055). Le reste de l\'écran est natif.' },
          { label: 'Téléphone désactivé par le gestionnaire', go: 'desactive', erreur: true, aide: 'Le serveur refuse le téléphone après sa révocation (ADR 0040, point 9).' },
          { label: 'Recette : première mise en service du téléphone de test', go: 'ms-saisie', aide: 'Écran présent dans l\'APK de recette seulement (ADR 0087, proposition 61).' }] },
      'planning': { app: 'chf', ecran: 'c_planning', titre: 'Accueil « Hors service » et planning', heure: '07:03', set: { hsIncertain: false, hsA: false },
        note: 'Accueil de l\'app : carte « Hors service », planning (L1-DRV-04), puis le chauffeur connecté au-dessus des boutons (issue #837, proposition 72 ; option B recommandée, à trancher). « Ce n\'est pas moi » ouvre la confirmation. Sans réseau : dernière version reçue avec sa date, le nom déjà lu reste affiché.',
        variantes: [{ label: 'Accueil « Hors service » (service lu)', go: 'hors-service', aide: 'Accueil de l\'app livrée, sans service ouvert (proposition 63).' },
          { label: 'Démarrage sans réseau : service non lu (option B, recommandée)', net: false, go: 'hs-coupure', set: { hsA: false }, erreur: true, aide: 'Le service n\'a pas pu être lu : carte à titre neutre (proposition 63, choix 2).' },
          { label: 'Démarrage sans réseau : option A, accueil « Hors service » affirmé', net: false, go: 'hs-coupure', set: { hsA: true }, erreur: true, aide: 'Le comportement actuel de l\'app, avec « Actualiser » en plus (proposition 63, choix 2).' },
          { label: 'Connecté, option A : prénom', go: 'planning', set: { idAff: 'A', idLong: false, idInconnu: false } },
          { label: 'Connecté, option B : prénom et initiale (recommandée)', go: 'planning', set: { idAff: 'B', idLong: false, idInconnu: false } },
          { label: 'Connecté, option C : matricule', go: 'planning', set: { idAff: 'C', idLong: false, idInconnu: false } },
          { label: 'Connecté : prénom composé long (option B)', go: 'planning', set: { idAff: 'B', idLong: true, idInconnu: false } },
          { label: 'Connecté : nom pas encore lu', go: 'planning', set: { idInconnu: true }, erreur: true, aide: 'Aucune ligne, aucun texte de remplacement.' }] },
      'pas-moi': { app: 'chf', ecran: 'c_pas_moi', titre: 'Confirmation « Ce n\'est pas moi »', heure: '07:03', set: { hsIncertain: false, hsA: false },
        note: 'La fenêtre de l\'app, avec la ligne « Connecté » sous le titre (issue #837). « Annuler » reste le geste principal. Les actions pas encore envoyées sont annoncées avant de confirmer (issue #587).',
        variantes: [{ label: 'Connecté, option A : prénom', go: 'pas-moi', set: { idAff: 'A', idLong: false, idInconnu: false, idAttente: false }, net: true },
          { label: 'Connecté, option B : prénom et initiale (recommandée)', go: 'pas-moi', set: { idAff: 'B', idLong: false, idInconnu: false, idAttente: false }, net: true },
          { label: 'Connecté, option C : matricule', go: 'pas-moi', set: { idAff: 'C', idLong: false, idInconnu: false, idAttente: false }, net: true },
          { label: 'Connecté : prénom composé long (option B)', go: 'pas-moi', set: { idAff: 'B', idLong: true, idInconnu: false, idAttente: false }, net: true },
          { label: 'Une action pas encore envoyée', go: 'pas-moi', net: false, set: { idAttente: true }, erreur: true }] },
      /* Accueil « Hors service » de l'app et sa variante après une coupure du réseau au démarrage (README 63, issue #699) */
      'hors-service': { app: 'chf', ecran: 'c_hors_service', titre: 'Accueil « Hors service »', heure: '07:03', set: { hsIncertain: false, hsA: false },
        note: 'Accueil du chauffeur sans service ouvert : carte « Hors service », rappel de position (ADR 0065, point 2), « Prendre mon service » en geste principal. Le service a été lu : le véhicule est connu et s\'affiche en haut à droite. Textes de l\'app livrée (serviceOffDuty*). « Prendre mon service » ouvre le contrôle avant service.',
        variantes: [{ label: 'Le téléphone démarre sans réseau (option B)', net: false, go: 'hs-coupure', set: { hsA: false }, erreur: true, aide: 'Le service ne peut pas être lu : carte à titre neutre.' },
          { label: 'Le téléphone démarre sans réseau (option A)', net: false, go: 'hs-coupure', set: { hsA: true }, erreur: true, aide: 'Le service ne peut pas être lu : accueil « Hors service » affirmé.' }] },
      'hs-coupure': { app: 'chf', ecran: 'c_hors_service', titre: 'Service non lu après une coupure au démarrage', heure: '07:03', set: { hsIncertain: true },
        note: 'Cible (proposition 63, choix 2) : le réseau est coupé au démarrage, le service n\'a pas pu être lu. L\'app livrée affiche aujourd\'hui l\'accueil « Hors service » (option A, variante ci-contre), sans « Actualiser », et ne relit rien au retour du réseau. Option B, recommandée : carte au titre neutre « Votre service », la phrase « Impossible de lire l\'état du service. Touchez « Actualiser ». », pas de rappel de position ; « Actualiser » en secondaire et une relecture automatique, sans geste, au retour du réseau. « Prendre mon service » reste le geste principal : l\'ouverture est gardée sur le téléphone (ADR 0014, point 4). Le véhicule est inconnu : l\'en-tête reste vide.',
        hl: 'Réseau coupé : bandeau « Hors réseau » sans phrase (serviceOfflineBanner). Rien n\'est dit de ce qui sera envoyé tant que le chauffeur n\'a rien demandé.',
        evt: { label: 'Le réseau revient : le téléphone relit le service seul', go: 'hs-lecture', net: true },
        variantes: [{ label: 'Option A : accueil « Hors service » affirmé', go: 'hs-coupure', set: { hsA: true }, erreur: true, aide: 'Comportement actuel : titre « Hors service » et rappel de position alors que le service n\'est pas lu.' },
          { label: 'Option B : carte au titre neutre', go: 'hs-coupure', set: { hsA: false }, aide: 'Option recommandée.' },
          { label: 'Toucher « Actualiser » sans réseau', go: 'hs-lecture', aide: 'La lecture échoue de nouveau : l\'écran revient ici.' }] },
      'hs-lecture': { app: 'chf', ecran: 'c_lecture_service', titre: 'Lecture de votre service…', heure: '07:03', set: { hsIncertain: true },
        note: 'Écran de l\'app pendant la lecture du service (serviceLoading), sans geste. Il suit « Actualiser » ou le retour du réseau. L\'issue de la lecture est choisie ci-contre.',
        evt: { label: 'La lecture aboutit : service fermé', go: 'hors-service', net: true },
        variantes: [{ label: 'La lecture aboutit : le service était déjà ouvert', go: 'dispo', net: true, set: { serviceOuvert: true }, aide: 'Le téléphone passe à « Disponible ».' },
          { label: 'La lecture échoue : toujours pas de réseau', go: 'hs-coupure', net: false, erreur: true }] },
      'controle': { app: 'chf', ecran: 'c_controle', titre: 'Contrôle avant service', heure: '07:03',
        note: 'Contrôle prévu au parcours 4 du dossier ; liste des quatre points proposée, à valider par le product owner (aucune story ne la détaille). « Tout est en ordre » reste inactif tant que les quatre points ne sont pas touchés, avec la raison écrite au-dessus et le compte (« 2 sur 4 ») ; il ne coche rien à la place du chauffeur (choix du product owner du 12 novembre 2026, ADR 0060). « Signaler un problème » reste toujours possible.' },
      'km-debut': { app: 'chf', ecran: 'c_km_debut', titre: 'Relevé du kilométrage', heure: '07:04',
        note: 'Pavé numérique à grosses touches (64 dp) et gros chiffres. Un relevé inférieur au dernier est refusé avec un message clair (L1-FLT-02) ; un relevé vide aussi. Un relevé supérieur de plus de 300 km au dernier déclenche un avertissement avant l\'enregistrement, sans refus (« Corriger » en action principale, « C\'est bien ça » en secondaire ; ADR 0060). Sans réseau, le relevé est mis en file avec l\'ouverture du service.',
        variantes: [{ label: 'Kilométrage inférieur au dernier relevé', go: 'km-debut', set: { km: '12400', kmErreur: false }, erreur: true, aide: 'Puis appuyez sur « Valider le kilométrage ».' },
          { label: 'Prise de service hors planning', go: 'km-debut', set: { horsPlanning: true }, aide: 'Puis validez le kilométrage.' },
          { label: 'Kilométrage anormalement élevé', go: 'km-debut', set: { km: '92480', kmErreur: false, kmAvert: false }, aide: 'Puis « Valider le kilométrage » : avertissement avant d\'enregistrer, « Corriger » ou « C\'est bien ça ».' }] },
      'hors-planning': { app: 'chf', ecran: 'c_hors_planning', titre: 'Hors planning : signalement', heure: '07:04',
        note: 'Le service s\'ouvre et le gestionnaire est averti au back-office (alerte « prise de service hors planning »).' },
      'dispo': { app: 'chf', ecran: 'c_dispo', ref: 4, titre: 'Service ouvert, disponible', heure: '07:04', set: { serviceOuvert: true },
        note: 'Début de service horodaté, rattaché au créneau planifié. Le chauffeur passe « Disponible ».',
        variantes: [{ label: 'Position introuvable', go: 'gps', set: { gps: 'signal', gpsAvis: null, gpsEchec: null }, erreur: true },
          { label: 'Localisation coupée', go: 'gps', set: { gps: 'coupe', gpsAvis: null, gpsEchec: null }, erreur: true },
          { label: 'Localisation non autorisée', go: 'gps', set: { gps: 'refusee', gpsAvis: null, gpsEchec: null }, erreur: true },
          { label: 'Session expirée', go: 'session', erreur: true },
          { label: 'Voir les actions en attente d\'envoi', net: false, go: 'file' }] },
      'gps': { app: 'chf', ecran: 'c_gps', titre: 'Position du téléphone indisponible', heure: '09:41',
        note: 'Le téléphone ne trouve pas sa position, la localisation est coupée ou l\'autorisation est refusée : FIDJU ne voit plus le tricycle. Un seul bouton, « Réessayer la position » (relecture immédiate) : aucun bouton n\'ouvre les réglages du système, le téléphone est en mode kiosque et la gestion de flotte en est responsable (choix A2 et B1 du 9 décembre 2026 : « Prévenez le gestionnaire de flotte. »). Écran plein (choix C1). Une course proposée ou acceptée passe devant cet écran (événement ci-dessus). L\'écran ne dit pas ce que devient le service ni si une course peut être proposée sans position : ce n\'est pas décidé (README, proposition 31). « Réessayer la position » ramène à Disponible dans le prototype.',
        evt: { label: 'Une course est proposée au tricycle 02', go: 'gps-offre' },
        variantes: [{ label: 'Localisation coupée', go: 'gps', set: { gps: 'coupe', gpsAvis: null, gpsEchec: null } },
          { label: 'Localisation non autorisée', go: 'gps', set: { gps: 'refusee', gpsAvis: null, gpsEchec: null } },
          { label: 'Position introuvable', go: 'gps', set: { gps: 'signal', gpsAvis: null, gpsEchec: null } },
          { label: 'Fin de proposition : course refusée', go: 'gps', set: { gpsAvis: 'refusee', gpsEchec: null }, aide: 'Le message s\'écrit seul au-dessus du titre, puis disparaît (proposition 50).' },
          { label: 'Fin de proposition : délai écoulé', go: 'gps', set: { gpsAvis: 'expiree', gpsEchec: null } },
          { label: 'Fin de proposition : course plus disponible', go: 'gps', set: { gpsAvis: 'indispo', gpsEchec: null } },
          { label: 'Lecture de la course proposée en échec', go: 'gps', set: { gpsEchec: 'lecture', gpsAvis: null }, erreur: true, aide: 'Message et « Actualiser » au-dessus du titre ; sans réseau, le message le dit (proposition 51).' },
          { label: 'Lecture en échec, délai demandé par le cœur', go: 'gps', set: { gpsEchec: 'attente', gpsAvis: null }, erreur: true, aide: '« Actualiser » inactif, raison écrite.' }] },
      'gps-offre': { app: 'chf', ecran: 'c_offre', ref: 4, statut: 'RECHERCHE', titre: 'Course proposée pendant un problème de position', heure: '09:43', set: { refusVers: 'gps', accepteVers: 'gps-vers', gpsAvis: null, gpsEchec: null },
        note: 'Une proposition passe devant l\'écran de position (choix du 9 décembre 2026, résolution du merge avec la PR #560), comme une course acceptée. C\'est le même écran « Course proposée » que sans problème de position. « Refuser » ramène à l\'écran de position avec le message de fin de proposition ; le délai écoulé aussi. Que le cœur propose ou non une course à un tricycle sans position n\'est pas décidé (proposition 31).',
        hl: 'Sans réseau : la réponse ne peut pas partir, les deux boutons sont inactifs et l\'écran le dit.',
        variantes: [{ label: 'Délai de réponse écoulé', go: 'gps', set: { gpsAvis: 'expiree', refusVers: null, accepteVers: null }, erreur: true, aide: 'Retour à l\'écran de position avec « Délai écoulé ».' }] },
      'gps-vers': { app: 'chf', ecran: 'c_vers', ref: 4, statut: 'ACCEPTEE', titre: 'Course acceptée pendant un problème de position', heure: '09:43',
        note: 'Après « Accepter », la course acceptée passe devant l\'écran de position : c\'est l\'écran « Vers le passager » habituel. La suite de la course se joue dans le parcours 1.' },
      'session': { app: 'chf', ecran: 'c_session', titre: 'Session expirée', heure: '12:05',
        note: 'La session a expiré (ADR 0021, durée maximale paramétrée dans Keycloak). Se reconnecter demande le réseau. Le sort du service ouvert diffère entre l\'ADR 0021 (fermé) et le contrat d\'API (conservé) : l\'écran ne l\'affirme pas, la question est posée au product owner.',
        hl: 'Sans réseau : l\'écran le dit au-dessus du bouton ; « Me reconnecter » ouvre l\'écran de connexion, qui donne son propre message.' },
      'desactive': { app: 'chf', ecran: 'c_desactive', titre: 'Téléphone désactivé', heure: '07:02',
        note: 'Le gestionnaire de flotte a révoqué le téléphone (vol, perte) : le serveur refuse tous ses jetons (403 TABLET_REVOKED) et l\'app affiche ce refus sans réessayer en boucle. Aucune action : seule la remise en service par le gestionnaire et le technicien, non décidée, y mettra fin.' },
      /* Mise en service du téléphone de test (recette seulement), ADR 0087 : hors du chemin principal, atteinte depuis la connexion. */
      'ms-saisie': { app: 'chf', ecran: 'c_ms_saisie', titre: 'Recette : saisie de l\'identifiant de la fiche', heure: '07:00', set: function (d) { d.recette = true; d.msPerdue = false; d.msErr = false; },
        note: 'Premier lancement de l\'APK de recette (ADR 0087, décision 1) : l\'écran demande l\'identifiant de la fiche créée au back-office, au format fidju-tablette-<UUID>. « Valider l\'identifiant » reste inactif tant que le champ est vide, avec la raison écrite au-dessus. Aucune adresse n\'est demandée (figées à la compilation). Identifiant fictif.',
        hl: 'Sans réseau : cet écran n\'utilise pas le réseau, rien ne change à part la barre d\'état.',
        variantes: [{ label: 'Identifiant collé, au bon format', go: 'ms-saisie-pret', aide: 'Puis « Valider l\'identifiant ».' },
          { label: 'Identifiant collé sans « fidju-tablette- » (UUID seul)', go: 'ms-saisie-mauvais', erreur: true, aide: 'Puis « Valider l\'identifiant » : format refusé.' }] },
      'ms-saisie-pret': { app: 'chf', ecran: 'c_ms_saisie', titre: 'Recette : identifiant collé', heure: '07:00', set: function (d) { d.recette = true; d.msId = window.MS_ID; d.msErr = false; },
        note: 'Le champ est rempli : « Valider l\'identifiant » devient actif et la ligne du dessus avertit que l\'identifiant ne se change plus une fois validé. Valider lance la préparation de la clé.',
        variantes: [{ label: 'Effacer le champ', go: 'ms-saisie', set: { msId: '' } }] },
      'ms-saisie-mauvais': { app: 'chf', ecran: 'c_ms_saisie', titre: 'Recette : format refusé', heure: '07:00', set: function (d) { d.recette = true; d.msId = '00000000-0000-4000-8000-00000000de01'; d.msErr = false; },
        note: 'L\'UUID a été collé seul : c\'est la forme que demande le script d\'enrôlement, mais pas celle de l\'app. Touchez « Valider l\'identifiant » : l\'écran refuse, rien n\'est enregistré, le champ garde son texte. Pas de rouge : contour noir épais et message jaune clair.',
        variantes: [{ label: 'Coller le bon identifiant', go: 'ms-saisie-pret' }] },
      'ms-prepare': { app: 'chf', ecran: 'c_ms_prepare', titre: 'Recette : préparation de la clé', heure: '07:00', set: function (d) { d.recette = true; if (!d.msId) d.msId = window.MS_ID; },
        note: 'Le téléphone crée sa clé dans l\'Android Keystore. L\'identifiant n\'est pas encore verrouillé ; le bouton est inactif, l\'écran dit ce qui se passe.',
        evt: { label: 'La clé est créée', go: 'ms-cle' },
        variantes: [{ label: 'La création de la clé échoue', go: 'ms-echec', erreur: true }] },
      'ms-echec': { app: 'chf', ecran: 'c_ms_echec', titre: 'Recette : échec de création de la clé', heure: '07:00', set: function (d) { d.recette = true; if (!d.msId) d.msId = window.MS_ID; },
        note: 'La clé n\'a pas pu être créée. Rien n\'est verrouillé : « Réessayer » relance la préparation, « Modifier l\'identifiant » revient à la saisie. Aucun code technique affiché.' },
      'ms-cle': { app: 'chf', ecran: 'c_ms_cle', titre: 'Recette : clé publique et empreinte', heure: '07:01', set: function (d) { d.recette = true; if (!d.msId) d.msId = window.MS_ID; },
        note: 'Premier lancement seulement (ADR 0040, Conséquences : écran « réservé à la mise en service et absent de l\'usage courant »). Données affichées : l\'identifiant (verrouillé), l\'empreinte et la clé publique au format PEM. Le technicien lit l\'empreinte SUR CET ÉCRAN et la compare, caractère par caractère, à celle qu\'il calcule sur le fichier cle.pem reçu : une empreinte envoyée avec la clé ne prouve rien. Il compare aussi l\'identifiant à celui de la fiche. « Copier la clé publique » met le PEM dans le presse-papiers (choix A, tranché le 16 décembre 2026). Valeurs fictives.',
        variantes: [{ label: 'La clé a disparu après le verrouillage', go: 'ms-cle-perdue', erreur: true }] },
      'ms-cle-perdue': { app: 'chf', ecran: 'c_ms_cle_perdue', titre: 'Recette : clé remplacée, téléphone à enrôler de nouveau', heure: '07:45', set: function (d) { d.recette = true; d.msPerdue = true; if (!d.msId) d.msId = window.MS_ID; },
        note: 'L\'identifiant est verrouillé mais la clé du Keystore a disparu : le canal de plateforme en recrée une sans prévenir (TabletKeyChannel.ensureKey). La clé est contrôlée à chaque démarrage, avant la connexion, contre l\'empreinte enregistrée au verrouillage ; en cas d\'écart, cet écran remplace la connexion, l\'alerte persiste après redémarrage et par la porte, et prend fin à la première connexion réussie. L\'empreinte et la clé affichées sont celles de la nouvelle clé (valeurs fictives différentes de celles de « Clé créée »).' },
      'ms-verrouille': { app: 'chf', ecran: 'c_ms_verrouille', titre: 'Recette : identifiant et clé (porte de la connexion)', heure: '07:31', set: function (d) { d.recette = true; if (!d.msId) d.msId = window.MS_ID; },
        note: 'Ouvert par la porte « Identifiant et clé » de la connexion de recette, après la mise en service (choix de l\'ADR 0040 : l\'écran n\'est pas montré à chaque démarrage). Identifiant verrouillé, aucune saisie. Même écran que « Clé publique et empreinte », sans la coche « Clé créée ».' },
      'ms-connexion': { app: 'chf', ecran: 'c_connexion', titre: 'Recette : connexion chauffeur', heure: '07:30', set: function (d) { d.recette = true; d.deconnecte = false; d.loginErreur = false; d.loginTrop = false; },
        note: 'Écran affiché directement aux démarrages suivants. Bande « Recette · téléphone de test » en haut, et porte « Identifiant et clé » (48 dp au moins) vers l\'écran de la clé : porte native, hors de la page Keycloak, visible quel que soit l\'état de la page et du réseau, en recette seulement. Tant que le technicien n\'a pas lancé le script, la connexion échoue.',
        variantes: [{ label: 'Enrôlement pas encore fait : page d\'erreur de Keycloak', go: 'ms-refus', erreur: true },
          { label: 'Au démarrage, la clé ne correspond plus à celle du verrouillage', go: 'ms-cle-perdue', erreur: true, aide: 'L\'écran « Clé remplacée » remplace la connexion.' }] },
      'ms-refus': { app: 'chf', ecran: 'c_ms_refus', titre: 'Recette : connexion refusée, enrôlement pas encore fait', heure: '07:32', set: function (d) { d.recette = true; },
        note: 'Avec le code actuel, un client non créé donne une page d\'erreur 400 de Keycloak dans la vue web ; LoginWebViewGate.httpError ignore les statuts inférieurs à 500 : l\'app ne reçoit aucun échec et ne peut pas afficher ce message. Écran dessiné comme cible (consigne à mobile) : en recette, traiter ce 400 du document principal, ou garder un accès natif à l\'écran de la clé pendant l\'affichage de la page. Un client connu mais une clé différente donne, après la connexion, l\'échec de l\'échange du code. Pas de rouge.' },
      'file': { app: 'chf', ecran: 'c_file', titre: 'Actions en attente d\'envoi', heure: '09:50', set: { file: 2 },
        note: 'La file locale vue depuis le bandeau « Hors réseau » : les actions gardées sur le téléphone et leur état (ADR 0014, point 4). Réseau revenu, l\'écran dit que tout est parti. Le point d\'entrée (toucher le bandeau) reste à confirmer (README).' }
    }
  });

  /* ---------- Parcours 5 : fin de service ---------- */
  P.push({
    id: 'p5', num: 5, titre: 'Fin de service du chauffeur', acteur: 'Chauffeur, gestionnaire de flotte', appareils: ['chf', 'bo'],
    resume: 'Kilométrage de fin, récapitulatif des courses et des espèces, remise de caisse créée par le système, déconnexion, puis validation de la remise par le gestionnaire.',
    erreurs: ['Course en cours', 'Paiement Wave en attente (question ouverte)', 'Écart de caisse sans commentaire', 'Perte de réseau'],
    init: function () {
      return { service: [
        course('C-DEMO-1012', '07:31', 'helee', 500, 'especes'), course('C-DEMO-1015', '08:47', 'app', 500, 'especes'),
        course('C-DEMO-1016', '09:05', 'app', 500, 'wave'), course('C-DEMO-1018', '09:20', 'app', 400, 'especes'),
        course('C-DEMO-1020', '11:10', 'app', 500, 'wave'), course('C-DEMO-1021', '13:05', 'helee', 500, 'especes'),
        course('C-DEMO-1022', '14:48', 'app', 500, 'wave')
      ], courseId: 'C-DEMO-1022', kmFin: '12538', kmSuite: 'recap', apresPaye: 'recap', origine: 'app', paiement: 'wave', debut: '07:04' };
    },
    chemin: ['dispo', 'km-fin', 'recap', 'connexion', 'bo-caisse', 'bo-remise', 'bo-remise-validee'],
    etapes: {
      'dispo': { app: 'chf', ecran: 'c_dispo', ref: 4, titre: 'Fin de journée', heure: '15:00',
        note: 'Le chauffeur touche « Fermer mon service », en bas du panneau.',
        variantes: [{ label: 'Une course est en cours', go: 'fin-refusee', erreur: true },
          { label: 'Un paiement Wave est en attente', go: 'fin-wave', erreur: true, aide: 'Course C-DEMO-1022 : encaissez-la en espèces, ou attendez la fin du délai d\'attente Wave.',
            set: function (d) { var r = ui.course(d, 'C-DEMO-1022'); r.mode = 'wave'; r.statut = 'TERMINEE'; r.recu = null; d.rejeu = false; } },
          { label: 'Un encaissement en espèces est resté en file', net: false, go: 'dispo', set: rappelEnc('file', 'C-DEMO-1021', 'dispo', '13:05', 'helee'), aide: 'Rappel sur « Disponible », puis « Fermer mon service » : le même rappel s\'affiche au kilométrage de fin (proposition 52).' },
          { label: 'Un encaissement en espèces a été refusé au renvoi', net: true, go: 'dispo', erreur: true, set: rappelEnc('refus', 'C-DEMO-1021', 'dispo', '13:05', 'helee'), aide: 'Rappel « Encaissement refusé » sur « Disponible » et au kilométrage de fin ; la fermeture reste possible, c\'est le cœur qui décide.' }] },
      'fin-refusee': { app: 'chf', ecran: 'c_fin_refusee', ref: 4, statut: 'EN_COURSE', titre: 'Fermeture refusée : course en cours', heure: '15:00',
        note: 'Un service ne peut pas être fermé pendant une course en cours (L1-DRV-01) : le refus vient du serveur, le service reste ouvert et le chauffeur reste connecté.' },
      'fin-wave': { app: 'chf', ecran: 'c_fin_wave', ref: 4, statut: 'TERMINEE', titre: 'Fermeture refusée : paiement Wave en attente', heure: '15:00',
        note: 'Décision du 13 novembre 2026 (ADR 0061, point 6) : la fermeture est refusée tant qu\'un paiement Wave est en attente, du moment où la course se termine jusqu\'à l\'échéance du délai. Le chauffeur peut encaisser en espèces à tout moment, sans attendre la fin du délai, puis fermer. Aucun « Fermer quand même » : c\'est le paiement refusé, abandonné ou le délai écoulé qui lève le refus. Délai d\'attente : paramètre à fixer (L1-PAY-02). Code d\'erreur du refus : à ajouter au contrat par l\'architecte.',
        variantes: [{ label: 'Wave refusé, abandonné ou délai écoulé : fermeture permise', go: 'recap', aide: 'La course reste « Terminée non payée » : elle sort de la remise et entre dans « Courses non payées » (L1-PAY-02).' }] },
      'encaisser-fin': { app: 'chf', ecran: 'c_encaisser', ref: 4, statut: 'TERMINEE', titre: 'Encaisser avant de fermer', heure: '15:01', note: 'Encaissement en espèces de la course en attente.' },
      'paye': { app: 'chf', ecran: 'c_paye', ref: 4, statut: 'PAYEE', titre: 'Course payée', heure: '15:01', note: 'La course est payée en espèces : elle entre dans le montant attendu de la remise ; retour à la fermeture du service. Sans réseau (choix C, 9 décembre 2026, issue #562) : la pastille dit « Payée · en file », mais l\'écran ne dit pas « Course payée » ; il dit « Encaissement en file, pas encore reçu par FIDJU » (espèces) ou « Déclaration en file, pas encore reçue par FIDJU » (Wave, QR), avec la consigne « Gardez le téléphone allumé. ».' },
      'enc-suivi': { app: 'chf', ecran: 'c_enc_suivi', ref: 4, statut: 'TERMINEE', titre: 'Course concernée par le rappel', heure: '15:01',
        note: 'Ouverte depuis la carte de rappel de « Disponible » ou du kilométrage de fin (proposition 52). « Je suis disponible » ramène à « Disponible » ; le service reste ouvert.' },
      'km-fin': { app: 'chf', ecran: 'c_km_fin', titre: 'Kilométrage de fin', heure: '15:01', note: 'Relevé de fin de service, contrôlé comme le relevé de début : refusé s\'il est inférieur au dernier relevé (le relevé de début du service). Si un encaissement en espèces est en file ou refusé, le rappel de « Disponible » est répété sous le titre, en version courte : il ne bloque pas la validation du relevé (proposition 52).',
        variantes: [{ label: 'Kilométrage inférieur au dernier relevé', go: 'km-fin', set: { kmFin: '12400', kmErreur: false }, erreur: true, aide: 'Puis appuyez sur « Valider le kilométrage ».' },
          { label: 'Kilométrage anormalement élevé', go: 'km-fin', set: { kmFin: '92538', kmErreur: false, kmAvert: false }, erreur: true, aide: 'Puis « Valider le kilométrage » : avertissement, sans refus.' }] },
      'recap': { app: 'chf', ecran: 'c_recap', titre: 'Récapitulatif du service', heure: '15:02',
        note: 'Affiché une fois la fermeture acceptée par le cœur : le chauffeur est déjà déconnecté (décision du product owner du 6 décembre 2026, ADR 0010) et le récapitulatif reste affiché jusqu\'à « Terminer », qui ramène à l\'écran de connexion. Courses du service et montant attendu de la remise, calculé à partir des courses payées en espèces : 1 900 FCFA, ou 2 400 FCFA si la course Wave en attente a été encaissée en espèces. Le chauffeur ne saisit aucun montant : la remise est créée par le système à la fermeture (ADR 0012). Une course restée non payée (Wave refusé, abandonné, délai écoulé) n\'entre pas dans la remise.' ,
        variantes: [{ label: 'Une course hélée payée par Wave (QR), une course payée en deux parts', go: 'recap', aide: 'C-DEMO-1021 : 500 FCFA par Wave, déclarés. C-DEMO-1015 : 200 FCFA par Wave et 300 FCFA en espèces. La remise attendue ne compte que les espèces (ADR 0081, décision 4).',
          set: function (d) { var a = ui.course(d, 'C-DEMO-1021'); a.mode = 'waveqr'; a.recu = 500; a.partWave = null; var b = ui.course(d, 'C-DEMO-1015'); b.mode = 'mixte'; b.partWave = 200; b.recu = 300; } }] },

      'ferme': { app: 'chf', ecran: 'c_ferme', titre: 'Service fermé, déconnexion', heure: '15:02',
        note: 'Remise REM-DEMO-0042 créée par le système, montant à remettre au gestionnaire ; le téléphone déconnecte le chauffeur (ADR 0010). Déconnexion automatique proposée, à confirmer (question L1-ACC-02). Sans réseau, le téléphone ne peut rien affirmer : la fermeture est seulement enregistrée et mise en file, le service reste ouvert, aucun numéro de remise (créée par le serveur, ADR 0012), aucune déconnexion tant que le serveur n\'a pas accepté la fermeture (ADR 0014, point 4).' ,
        variantes: [{ label: 'Retour du réseau : fermeture refusée (paiement Wave en attente)', net: true, go: 'fin-wave', erreur: true, aide: 'La fermeture enregistrée sans réseau est rejouée et le serveur la refuse : le service reste ouvert.',
          set: function (d) { var r = ui.course(d, 'C-DEMO-1022'); r.mode = 'wave'; r.statut = 'TERMINEE'; r.recu = null; d.rejeu = true; } }] },
      'connexion': { app: 'chf', ecran: 'c_connexion', titre: 'Retour à l\'écran de connexion', heure: '15:03', set: { deconnecte: true },
        note: 'Le téléphone du tricycle revient à l\'écran de connexion pour le chauffeur suivant.',
        evt: { label: 'Le gestionnaire ouvre la caisse', go: 'bo-caisse' } },
      'bo-caisse': { app: 'bo', ecran: 'bo_caisse', titre: 'Caisse : remises à valider', heure: '15:20',
        note: 'La remise du service apparaît d\'elle-même dans la liste à valider.' },
      'bo-remise': { app: 'bo', ecran: 'bo_remise', titre: 'Valider la remise', heure: '15:20',
        note: 'Courses payées en espèces du service et montant attendu, recalculés à partir des encaissements. Le gestionnaire saisit le montant remis : un écart non nul exige un commentaire (ADR 0012). Essayez 1800.' },
      'bo-remise-validee': { app: 'bo', ecran: 'bo_remise_validee', titre: 'Remise validée', heure: '15:21', note: 'Validation journalisée (qui, quand, attendu, remis, écart, commentaire).' },
      'bo-non-payees': { app: 'bo', ecran: 'bo_non_payees', statut: 'TERMINEE', titre: 'Courses non payées', heure: '15:20', note: 'Liste « Courses non payées » (ADR 0009) : date, véhicule, chauffeur, montant dû, mode choisi, état du dernier paiement. Une course y entre quand son paiement Wave est refusé, abandonné ou que le délai est écoulé sans encaissement ; le service peut alors être fermé (ADR 0061, point 6).' }
    }
  });

  /* ---------- Parcours 6 : incident ---------- */
  /* Parcours 6, alertes gardées (proposition 69) : chaque étape fixe tout l'état du bandeau */
  function gardee(o) {
    var x = { saCas: 'aucune', alerteAck: false, alerteChauffeur: false, saOuvert: null, saSel: null, saVolet: null, saAcc: null, sg: [], sgAck: null, sgRole: null, sgRecue: false }, k;
    for (k in o) x[k] = o[k];
    return x;
  }
  function etape(titre, note, o) { return { app: 'bo', ecran: 'bo_alerte', ref: 5, titre: titre, heure: '10:33', note: note, set: gardee(o) }; }

  P.push({
    id: 'p6', num: 6, titre: 'Incident : bouton d\'alerte', acteur: 'Passager ou chauffeur, opérateur', appareils: ['tel', 'chf', 'bo'],
    resume: 'Le passager (ou le chauffeur) déclenche l\'alerte après confirmation ; l\'opérateur la reçoit avec la course, les personnes et la position.',
    erreurs: ['Alerte sans réseau', 'Alerte du chauffeur', 'Alerte gardée sur le téléphone'],
    init: function () { return { dest: 'marche', paiement: 'wave', origine: 'app', service: matinee(), courseId: 'C-DEMO-1024' }; },
    chemin: ['suivi-encourse', 'alerte-confirm', 'alerte-envoyee', 'bo-alerte', 'bo-alerte-ack'],
    etapes: {
      'suivi-encourse': { app: 'tel', ecran: 'p_suivi_encourse', ref: 3, statut: 'EN_COURSE', titre: 'Pendant la course', heure: '10:33',
        note: 'Le bouton Alerte, rouge, est toujours visible dans le suivi.',
        variantes: [{ label: 'Alerte déclenchée par le chauffeur', go: 'encourse' }] },
      'alerte-confirm': { app: 'tel', ecran: 'p_alerte_confirm', ref: 3, statut: 'EN_COURSE', titre: 'Confirmation de l\'alerte', heure: '10:33',
        note: 'Une confirmation évite les déclenchements accidentels (L1-SAF-01).' },
      'alerte-envoyee': { app: 'tel', ecran: 'p_alerte_envoyee', ref: 3, statut: 'EN_COURSE', titre: 'Alerte envoyée', heure: '10:33',
        note: 'Le passager est rassuré et peut appeler l\'opérateur.',
        hl: 'Sans réseau (proposition) : l\'alerte part au retour du réseau et l\'app propose l\'appel téléphonique à l\'opérateur, qui ne demande pas de données.',
        evt: { label: 'L\'opérateur reçoit l\'alerte', go: 'bo-alerte' },
        variantes: [{ label: 'Alerte sans réseau', net: false, go: 'alerte-envoyee', erreur: true }] },
      'encourse': { app: 'chf', ecran: 'c_encourse', ref: 4, statut: 'EN_COURSE', titre: 'Téléphone en course', heure: '10:33', note: 'Le chauffeur dispose aussi d\'un bouton Alerte pendant la course (L1-SAF-01).' },
      'c-alerte': { app: 'chf', ecran: 'c_alerte', ref: 4, statut: 'EN_COURSE', titre: 'Chauffeur : confirmation', heure: '10:33', set: { alerteRetour: 'encourse', alerteFile: false },
        note: 'Le chauffeur peut déclencher l\'alerte pendant la course, au statut EN_COURSE seulement : le bouton n\'est pas offert vers le passager ni sur place (L1-SAF-01, décision du 6 décembre 2026, PR #545). Une confirmation évite les déclenchements accidentels : « Envoyer l\'alerte » est un geste de sécurité (rouge, 96 dp, décidé), « Annuler » ramène à la course. L\'écran dit ce que l\'opérateur reçoit. Même écran dans les parcours 1, 2, 3 et 6.',
        hl: 'Sans réseau, partie livrée de l\'app : « Envoyer l\'alerte » est inactif et la raison est écrite au-dessus (« Elle n\'est pas gardée sur le téléphone »). La mise en file est la partie 2.',
        variantes: [{ label: 'Sans réseau (partie livrée)', net: false, go: 'c-alerte', erreur: true }, { label: 'Sans réseau, avec mise en file (partie 2, pas encore livrée)', net: false, go: 'c-alerte-file', erreur: true }] },
      'c-alerte-file': { app: 'chf', ecran: 'c_alerte', ref: 4, statut: 'EN_COURSE', titre: 'Téléphone : confirmation sans réseau, mise en file (partie 2)', heure: '10:33', set: { alerteRetour: 'encourse', alerteFile: true },
        note: 'Cible de la partie 2, pas encore livrée : sans réseau, le bouton reste actif et l\'alerte est mise en file sur le téléphone. Elle partira au retour du réseau ; la durée de garde d\'une alerte en file n\'est pas décidée (README, proposition 30).' },
      'c-alerte-envoyee': { app: 'chf', ecran: 'c_alerte_envoyee', ref: 4, statut: 'EN_COURSE', titre: 'Chauffeur : alerte envoyée', heure: '10:33', set: { alerteRetour: 'encourse' },
        note: 'L\'alerte part avec la position du téléphone et la course. « Appeler l\'opérateur » est l\'action principale, dessinée ici pour la partie 2 : l\'app livrée ne l\'a pas encore. Au retour à la course, le bouton Alerte reste offert : une seconde alerte est possible (décision du 6 décembre 2026). Le retrait d\'une alerte n\'est pas décidé. Le téléphone ne dit pas si l\'opérateur a pris l\'alerte en charge : cet accusé n\'est pas prévu pour le chauffeur (question ouverte du README).',
        hl: 'Partie 2, pas encore livrée : sans réseau, l\'écran dit « Alerte en attente d\'envoi », jamais « envoyée » ; l\'opérateur n\'a rien reçu et le chauffeur peut l\'appeler tout de suite. Ce que dit l\'écran quand le téléphone n\'a aucun signal n\'est pas décidé (proposition 30).',
        evt: { label: 'L\'opérateur reçoit l\'alerte', go: 'bo-alerte', set: { alerteChauffeur: true } },
        variantes: [{ label: 'Alerte en attente (partie 2)', net: false, go: 'c-alerte-envoyee', erreur: true }] },
      'bo-gardee': { app: 'bo', ecran: 'bo_alerte', ref: 5, titre: 'Alerte de sécurité gardée sur le téléphone', heure: '10:33', set: gardee({ sg: ['g1'] }),
        note: 'La session du chauffeur a expiré sans réseau : son téléphone garde une alerte de sécurité et le signale. La ligne, blanche à contour en tirets, donne le chauffeur, le véhicule, le nombre, la plus ancienne et l\'échéance. Ni position ni course : ni « Voir sur la carte », ni « Voir la course », ni marqueur. Pas de SMS (ADR 0093 ; README, proposition 69).',
        evt: { label: 'Le chauffeur se reconnecte : l\'alerte de sécurité arrive', go: 'bo-gardee-recue' },
        variantes: [
          { label: 'Prise en charge', go: 'bo-gardee-pec' },
          { label: 'Prise en charge, avec une alerte accusée', go: 'bo-gardee-pec-accusee' },
          { label: 'Deux prises en charge, avec deux alertes accusées', go: 'bo-gardee-pec-plusieurs' },
          { label: 'Supprimée sur le téléphone, à accuser', go: 'bo-gardee-expiree' },
          { label: 'Renvoi refusé ou plus gardée, à accuser', go: 'bo-gardee-refusee' },
          { label: 'Plusieurs en attente pour un même chauffeur', go: 'bo-gardee-plusieurs' },
          { label: 'Avec des alertes reçues (ordre)', go: 'bo-gardee-melange' },
          { label: 'Au-delà de trois lignes', go: 'bo-gardee-six' },
          { label: 'Heure inconnue, véhicule inconnu', go: 'bo-gardee-inconnue', erreur: true },
          { label: 'Échéance de 72 h dépassée, sans nouveau signalement', go: 'bo-gardee-depassee', erreur: true },
          { label: 'Rôle support : lecture sans accusé', go: 'bo-gardee-support' },
          { label: 'Rôle gestionnaire de flotte', go: 'bo-gardee-gestionnaire' },
          { label: 'Rôle administrateur', go: 'bo-gardee-admin' }
        ] },
      'bo-gardee-recue': etape('Alerte arrivée : la ligne gardée se ferme', 'L\'alerte de sécurité arrive d\'abord, puis l\'alerte gardée se ferme (SAFETY_ALERT_RECEIVED) : le bandeau ne se vide pas. Une ligne verte le dit, sans nom. L\'alerte reçue suit la proposition 67, avec son escalade par SMS.', { saCas: 'une', alerteChauffeur: true, sgRecue: true }),
      'bo-gardee-pec': etape('Alerte gardée prise en charge', 'ACKNOWLEDGED : la ligne reste, avec l\'heure et le rôle. Elle se ferme quand l\'alerte arrive ; si elle est perdue, une nouvelle ligne demande un accusé.', { sg: ['g1'], sgAck: { g1: '10:34' } }),
      'bo-gardee-pec-accusee': etape('Une alerte accusée, une gardée prise en charge', 'Plus rien n\'attend un geste. Le résumé compte à part les réceptions accusées et les alertes gardées prises en charge (proposition 70).', { saCas: 'une', alerteAck: true, sg: ['g1'], sgAck: { g1: '10:34' } }),
      'bo-gardee-pec-plusieurs': etape('Deux accusées, deux gardées prises en charge', 'Mêmes comptes au pluriel (proposition 70).', { saCas: 'deux', alerteAck: true, sg: ['g1', 'g4'], sgAck: { g1: '10:34', g4: '10:20' } }),
      'bo-gardee-expiree': etape('Supprimée sur le téléphone', 'EXPIRED_ON_PHONE : la ligne reste jusqu\'à l\'accusé de réception, qui la ferme.', { sg: ['g2'] }),
      'bo-gardee-refusee': etape('Renvoi refusé ou plus gardée', 'NO_LONGER_HELD : la ligne reste jusqu\'à l\'accusé de réception. Si l\'alerte gardée avait été prise en charge, c\'est une nouvelle ligne à accuser.', { sg: ['g3'] }),
      'bo-gardee-plusieurs': etape('Plusieurs alertes en attente pour un chauffeur', 'Chaque alerte perdue a sa ligne et son accusé ; une alerte en cours peut s\'y ajouter.', { sg: ['g2', 'g3'] }),
      'bo-gardee-melange': etape('Avec des alertes reçues', 'Jusqu\'à trois lignes : les alertes reçues d\'abord, dans l\'ordre de la proposition 67, puis les alertes gardées.', { saCas: 'deux', sg: ['g2'] }),
      'bo-gardee-six': etape('Au-delà de trois lignes', 'Tout ce qui est à accuser ou à prendre en charge reste affiché : les reçues, puis les gardées. Les lignes accusées ou prises en charge défilent, les reçues avant les gardées.', { saCas: 'quatre', sg: ['g1', 'g2', 'g4'], sgAck: { g4: '10:20' } }),
      'bo-gardee-inconnue': etape('Heure et véhicule inconnus', 'heldSince null : « heure inconnue » pour la plus ancienne et l\'échéance. vehicle null : « Véhicule inconnu ».', { sg: ['g4'] }),
      'bo-gardee-depassee': etape('Échéance dépassée, sans nouveau signalement', 'Le back-office ne sait pas si le téléphone a supprimé l\'alerte : il dit seulement que l\'échéance est passée (choix 3 de la proposition 68).', { sg: ['g1b'] }),
      'bo-gardee-support': etape('Rôle support', 'Le support lit les alertes et ne les accuse pas : aucun bouton, ni sur la ligne reçue ni sur la ligne gardée.', { saCas: 'deux', sg: ['g1'], sgRole: 'support' }),
      'bo-gardee-gestionnaire': etape('Rôle gestionnaire de flotte', 'Même bandeau, mêmes gestes. Son panneau des actions gardées se joue au parcours 9.', { sg: ['g1'], sgRole: 'gestionnaire' }),
      'bo-gardee-admin': etape('Rôle administrateur', 'Même bandeau, mêmes gestes que l\'opérateur.', { sg: ['g1'], sgRole: 'admin' }),
      'bo-alerte': { app: 'bo', ecran: 'bo_alerte', ref: 5, statut: 'EN_COURSE', titre: 'Alerte reçue au back-office', heure: '10:33', set: { sg: null, sgAck: null, sgRole: null, sgRecue: false },
        note: 'Bandeau compact au-dessus de la carte : une ligne par alerte, avec l\'auteur (passager ou chauffeur), l\'heure du SMS d\'escalade s\'il est parti et les trois gestes. « Détails » déplie les noms et la position. Au-delà de trois alertes, les alertes à accuser restent toutes affichées et seules les accusées défilent (L1-SAF-01, issue #771 ; README, proposition 67).',
        variantes: [
          { label: 'Alerte de sécurité gardée sur le téléphone', go: 'bo-gardee' },
          { label: 'Une alerte à accuser', go: 'bo-alerte', set: { saCas: 'une', alerteAck: false, saOuvert: null, saSel: null, saVolet: null, saAcc: null } },
          { label: 'Alerte dépliée', go: 'bo-alerte', set: { saCas: 'une', alerteAck: false, saOuvert: 'a1', saSel: null, saVolet: null, saAcc: null } },
          { label: 'Une à accuser, une accusée', go: 'bo-alerte', set: { saCas: 'deux', alerteAck: false, saOuvert: null, saSel: null, saVolet: null, saAcc: null } },
          { label: 'Trois alertes, dont une sans position', go: 'bo-alerte', set: { saCas: 'trois', alerteAck: false, saOuvert: null, saSel: null, saVolet: null, saAcc: null } },
          { label: 'Quatre alertes : les accusées défilent', go: 'bo-alerte', set: { saCas: 'quatre', alerteAck: false, saOuvert: null, saSel: null, saVolet: null, saAcc: null } },
          { label: 'Cinq alertes, dont trois accusées', go: 'bo-alerte', set: { saCas: 'cinq', alerteAck: false, saOuvert: null, saSel: null, saVolet: null, saAcc: null } },
          { label: 'Six alertes, dont cinq à accuser', go: 'bo-alerte', set: { saCas: 'cinqAccuser', alerteAck: false, saOuvert: null, saSel: null, saVolet: null, saAcc: null } }
        ] },
      'bo-alerte-ack': { app: 'bo', ecran: 'bo_alerte_ack', ref: 5, statut: 'EN_COURSE', titre: 'Réception accusée', heure: '10:34',
        note: 'Réception accusée : la ligne passe en blanc cerclé de rouge et reste affichée tant que l\'alerte est ouverte ou accusée. « Détails » montre l\'heure et le rôle de l\'accusé.' }
    }
  });

  /* ---------- Parcours 7 : usage hors service ---------- */
  P.push({
    id: 'p7', num: 7, titre: 'Usage hors service', acteur: 'Gestionnaire de flotte', appareils: ['chf', 'bo'],
    resume: 'Cible reportée après le 22 décembre (ADR 0064) : hors service, pendant les heures d\'ouverture, le téléphone enverrait une position espacée, et un déplacement au-delà du seuil alerterait le gestionnaire, qui appellerait le chauffeur. Pendant le pilote, hors service, le téléphone n\'envoie aucune position (ADR 0065).',
    erreurs: ['En dehors des heures d\'ouverture : aucune position'],
    init: function () { return { tri: '03' }; },
    chemin: ['c-hs', 'bo-hs', 'bo-hs-detail', 'bo-hs-ferme'],
    etapes: {
      'c-hs': { app: 'chf', ecran: 'c_connexion', titre: 'Tablette hors service', heure: '18:52',
        note: 'Aucun chauffeur connecté. Pendant le pilote, hors service, le téléphone ne mesure ni n\'envoie aucune position, à toute heure (ADR 0065, point 1) ; le rappel affiché au chauffeur le dit : « Hors service, le téléphone n\'envoie pas sa position à FIDJU. » (ADR 0065, point 2, qui remplace le texte de l\'ADR 0059). Les étapes suivantes montrent la cible de l\'alerte « circulation hors service », reportée après le 22 décembre (ADR 0064) : elle ne fonctionne pas pendant le pilote.',
        evt: { label: '18:52 : le tricycle 03 se déplace hors service (cible reportée)', go: 'bo-hs' },
        variantes: [{ label: 'Téléphone volé : désactivé par le gestionnaire', go: 'c-desactive', erreur: true, aide: 'Le gestionnaire révoque le téléphone au back-office (ADR 0040, point 9) ; le téléphone affiche le refus.' }] },
      'c-desactive': { app: 'chf', ecran: 'c_desactive', titre: 'Téléphone désactivé', heure: '19:10',
        note: 'Après la révocation, le serveur refuse tous les jetons du téléphone (403 TABLET_REVOKED) et l\'app affiche ce refus sans réessayer en boucle. Aucune action sur l\'écran : la remise en service n\'est pas décidée (ADR 0040, point 9).',
        evt: { label: 'Revenir à l\'écran hors service', go: 'c-hs' } },
      'bo-hs': { app: 'bo', ecran: 'bo_hs', ref: 5, titre: 'Alerte circulation hors service', heure: '18:53',
        note: 'Cible reportée après le 22 décembre (ADR 0064) : aucune position hors service n\'est collectée pendant le pilote (ADR 0065). Le tricycle hors service n\'apparaît pas en direct sur la carte (ADR 0011) ; seule l\'alerte le montre, au gestionnaire uniquement.',
        variantes: [{ label: 'En dehors des heures d\'ouverture', go: 'bo-hs-nuit' }] },
      'bo-hs-detail': { app: 'bo', ecran: 'bo_hs_detail', ref: 5, titre: 'Détail de l\'alerte', heure: '18:55',
        note: 'Point de référence (fin du dernier service), dernière position, dernier service connu ; le gestionnaire appelle le chauffeur et note l\'échange.',
        evt: { label: '19:04 : un service s\'ouvre sur le tricycle 03', go: 'bo-hs-ferme' } },
      'bo-hs-ferme': { app: 'bo', ecran: 'bo_hs_ferme', ref: 5, titre: 'Alerte fermée automatiquement', heure: '19:05',
        note: 'L\'ouverture d\'un service sur le véhicule ferme l\'alerte.' },
      'bo-hs-nuit': { app: 'bo', ecran: 'bo_hs_nuit', ref: 5, titre: 'Hors des heures d\'ouverture', heure: '23:40',
        note: 'En dehors des heures d\'ouverture, la tablette n\'envoie aucune position : aucune alerte possible.' }
    }
  });

  /* Annulation de la course par le chauffeur (L1-RID-04, issue #301) : depuis « Annuler la course » (ACCEPTEE) et « Passager absent :
     annuler » (SUR_PLACE). Étapes hors chemin principal, jouées depuis les écrans « vers le passager » et « sur place » des
     parcours 1 et 2. Le motif d'exemple des étapes « saisi » est un texte libre fictif, pas une liste proposée. */
  function etapesAnnulation(hVers, hSp) {
    var EX = 'Le passager ne répond pas à mon appel.';
    var NOTE = 'Motif obligatoire, texte libre de 1 à 500 caractères (cancelRide) : « Confirmer l\'annulation » reste inactif tant que le motif est vide. Aucune liste de motifs : elle reste à fixer par le product owner. Aucun remboursement ni pénalité (ADR 0009). Offerte en ACCEPTEE et SUR_PLACE seulement.';
    var HL = 'Sans réseau : « Confirmer l\'annulation » est inactif et l\'écran le dit. L\'annulation n\'est pas gardée sur le téléphone, n\'apparaît pas dans « Actions en attente d\'envoi » et n\'est jamais présentée comme envoyée (option prudente, question ouverte du README).';
    var NOTE_INC = 'La demande d\'annulation est partie mais sa réponse n\'est pas arrivée (réseau perdu pendant l\'envoi, délai, serveur occupé). L\'écran ne dit ni « annulée » ni « le passager est prévenu » : l\'annulation n\'est pas confirmée. Le motif reste dans le champ, verrouillé ; « Confirmer l\'annulation » la renvoie au retour du réseau (même motif, même clé d\'idempotence). « Revenir à la course » ne fait que fermer l\'écran. Textes de l\'app.';
    var HL_INC = 'Hors réseau : « Confirmer l\'annulation » est inactif et le texte dit que l\'annulation n\'est pas confirmée (jamais « le passager n\'est pas prévenu » : la demande a peut-être été reçue). Réseau de retour : le texte reste « non confirmée » et le bouton redevient actif.';
    function jeu(sp, h) {
      var vers = sp ? 'c-surplace' : 'c-vers', k = sp ? 'c-annuler-sp' : 'c-annuler', st = sp ? 'SUR_PLACE' : 'ACCEPTEE';
      /* État « non confirmée » : le motif saisi est conservé ; le motif d'exemple n'est posé qu'à l'ouverture directe de l'étape (champ vide) */
      function incertain(q) { return function (d) { Object.assign(d, base, { annIncertain: q }); if (!(d.annMotif || '').trim()) d.annMotif = EX; }; }
      var base = { annDepuis: vers, annSimule409: false, annSimuleIncertain: null, annIncertain: null };
      var o = {};
      o[k] = { app: 'chf', ecran: sp ? 'c_annuler_sp' : 'c_annuler', ref: 4, statut: st, titre: 'Téléphone : annuler la course' + (sp ? ' (passager absent)' : ''), heure: h,
        set: Object.assign({ annMotif: '' }, base), note: NOTE, hl: HL,
        variantes: [{ label: 'Motif saisi', go: k + '-saisi', aide: 'Le bouton devient actif ; « Confirmer l\'annulation » enregistre l\'annulation.' },
          { label: 'Course déjà démarrée ou annulée (409)', go: k + '-409', erreur: true, aide: 'Saisissez le motif puis confirmez : le cœur refuse (RIDE_NOT_CANCELLABLE).' },
          { label: 'Annulation non confirmée : réseau perdu à l\'envoi', go: k + '-perdu', erreur: true, aide: 'Saisissez le motif puis confirmez : la demande part, le réseau tombe, la réponse n\'arrive pas.' },
          { label: 'Annulation non confirmée : serveur occupé', go: k + '-occupe', erreur: true, aide: 'Saisissez le motif puis confirmez : la demande part, le serveur ne répond pas à temps.' },
          { label: 'Sans réseau', net: false, go: k + '-saisi', erreur: true }] };
      o[k + '-saisi'] = { app: 'chf', ecran: sp ? 'c_annuler_sp' : 'c_annuler', ref: 4, statut: st, titre: 'Téléphone : motif saisi', heure: h,
        set: Object.assign({ annMotif: EX }, base), note: 'Motif d\'exemple saisi (texte libre fictif). « Confirmer l\'annulation » passe la course à ANNULEE et ramène à « Disponible » avec un message. Le passager est informé (cancelRide).', hl: HL,
        variantes: [{ label: 'Sans réseau', net: false, go: k + '-saisi', erreur: true }] };
      o[k + '-409'] = { app: 'chf', ecran: sp ? 'c_annuler_sp' : 'c_annuler', ref: 4, statut: st, titre: 'Téléphone : annulation, cas du refus 409', heure: h,
        set: Object.assign({ annMotif: EX }, base, { annSimule409: true }), note: 'Cas à tester : touchez « Confirmer l\'annulation », le cœur répond 409 RIDE_NOT_CANCELLABLE (la course a démarré ou un autre acteur l\'a annulée entre-temps).' };
      o[k + '-perdu'] = { app: 'chf', ecran: sp ? 'c_annuler_sp' : 'c_annuler', ref: 4, statut: st, titre: 'Téléphone : annulation, cas du réseau perdu à l\'envoi', heure: h,
        set: Object.assign({ annMotif: EX }, base, { annSimuleIncertain: 'reseau' }), note: 'Cas à tester : touchez « Confirmer l\'annulation ». La demande part, le réseau tombe avant la réponse : l\'annulation est non confirmée (état suivant).' };
      o[k + '-occupe'] = { app: 'chf', ecran: sp ? 'c_annuler_sp' : 'c_annuler', ref: 4, statut: st, titre: 'Téléphone : annulation, cas du serveur occupé', heure: h,
        set: Object.assign({ annMotif: EX }, base, { annSimuleIncertain: 'occupe' }), note: 'Cas à tester : touchez « Confirmer l\'annulation ». La demande part, la réponse n\'arrive pas à temps (délai, serveur occupé) : l\'annulation est non confirmée (état suivant).' };
      /* Annulation non confirmée (c_annuler_incertain) : la demande est partie, sa réponse n'est pas arrivée. Rien n'est dit de plus que les
         textes de l'app ; la consigne « appeler l'opérateur ? » n'est pas dessinée (question ouverte du README, point 19). */
      o[k + '-incertain'] = { app: 'chf', ecran: 'c_annuler_incertain', ref: 4, statut: st, titre: 'Téléphone : annulation non confirmée', heure: h,
        set: incertain('occupe'), note: NOTE_INC, hl: HL_INC,
        variantes: [{ label: 'Réseau perdu à l\'envoi', net: false, go: k + '-incertain', erreur: true, aide: 'Le bouton est inactif jusqu\'au retour du réseau ; le texte ne dit pas que le passager n\'est pas prévenu.' },
          { label: 'Réseau de retour', net: true, go: k + '-incertain', aide: 'Le bouton redevient actif : « Confirmer l\'annulation » renvoie la demande avec le même motif.' },
          { label: 'Renvoi : déjà en cours de traitement', go: k + '-incertain-cours', erreur: true, aide: 'Le cœur répond que la demande est en cours : toucher de nouveau dans un instant.' }] };
      o[k + '-incertain-cours'] = { app: 'chf', ecran: 'c_annuler_incertain', ref: 4, statut: st, titre: 'Téléphone : annulation en cours de traitement', heure: h,
        set: incertain('cours'), note: 'Après un renvoi : la demande précédente est encore en cours de traitement. Le motif reste verrouillé, « Confirmer l\'annulation » permet de renvoyer dans un instant (même clé d\'idempotence, un seul effet).' };
      return o;
    }
    var e = Object.assign(jeu(false, hVers), jeu(true, hSp));
    e['c-annuler-refus'] = { app: 'chf', ecran: 'c_annuler_refus', ref: 4, titre: 'Téléphone : annulation impossible (409)', heure: hSp,
      note: 'Refus 409 RIDE_NOT_CANCELLABLE : course déjà prise en charge, terminée ou annulée par un autre acteur. Rien n\'est annulé ; « Revenir à la course » rouvre la course, dont l\'app relit l\'état (le prototype revient à l\'étape d\'origine).' };
    e['c-annulee'] = { app: 'chf', ecran: 'c_annulee', ref: 4, statut: 'ANNULEE', titre: 'Téléphone : course annulée, disponible', heure: hSp,
      note: 'Annulation enregistrée : la course est ANNULEE, le passager est informé, le chauffeur redevient disponible. L\'effet sur les compteurs du jour n\'est pas décidé (README).',
      variantes: [{ label: 'Voir l\'écran du passager', go: 'annulee-chauffeur', aide: 'Ce que voit le passager quand le chauffeur annule (proposition 59).' },{ label: 'Signaler le passager', go: 'c-signaler-an', aide: 'Porte d\'entrée secondaire dans le message de l\'annulation (L1-SAF-02, issue #635) : le contrat admet ANNULEE après attribution.' }] };
    return e;
  }
  /* Signalement d'un passager par le chauffeur (L1-SAF-02, issue #635, proposition 58). Deux portes d'entrée : la course payée
     (étapes « c-signaler… », retour à « paye ») et la course annulée après attribution (étapes « c-signaler-an… », retour à
     « c-annulee »). L'envoi passe par « envoi en cours », dont la réponse se joue au bouton d'événement du panneau (enregistré) ou
     aux variantes (409, 403, 404). Texte d'exemple fictif. */
  function etapesSignalement(h) {
    var EX = 'Le passager a insulté le chauffeur pendant la course.';
    var NOTE = 'Champ libre de 1 à 2 000 caractères (reportRideIssue, ReportCreate.description) : « Envoyer le signalement » reste inactif tant que le champ est vide. Aucune identité du passager (ADR 0069, question 4 de l\'issue #635), aucune note de 1 à 5 (question 1). Pas de rouge : réservé à l\'alerte.';
    var HL = 'Sans réseau (question 3 de l\'issue #635, à valider) : option prudente, comme l\'annulation. « Envoyer le signalement » est inactif et l\'écran le dit. Le signalement n\'est pas gardé sur le téléphone, n\'apparaît pas dans « Actions en attente d\'envoi » et n\'est jamais présenté comme envoyé. L\'autre option, la mise en file comme l\'encaissement (clé d\'idempotence déjà exigée par le contrat), n\'est pas dessinée.';
    function jeu(an) {
      var dep = an ? 'c-annulee' : 'paye', k = an ? 'c-signaler-an' : 'c-signaler', st = an ? 'ANNULEE' : 'PAYEE', o = {};
      var base = { sigDepuis: dep, sigFait: false, sigRefus: null, sigReprise: false, sigPerdu: null, sigPerduPaye: false };
      o[k] = { app: 'chf', ecran: 'c_signaler', ref: 4, statut: st, titre: 'Téléphone : signaler un passager' + (an ? ' (course annulée)' : ''), heure: h,
        set: Object.assign({ sigTexte: '' }, base), note: NOTE, hl: HL,
        variantes: [{ label: 'Texte saisi', go: k + '-saisi', aide: 'Le bouton devient actif.' }, { label: 'Sans réseau', net: false, go: k + '-saisi', erreur: true }, { label: 'Une nouvelle course arrive pendant la saisie', go: 'sig-offre', aide: 'Proposition 66.' }] };
      o[k + '-saisi'] = { app: 'chf', ecran: 'c_signaler', ref: 4, statut: st, titre: 'Téléphone : signalement saisi', heure: h,
        set: Object.assign({ sigTexte: EX }, base), note: 'Texte d\'exemple fictif. « Envoyer le signalement » envoie la demande et passe à « envoi en cours ».', hl: HL,
        variantes: [{ label: 'Sans réseau', net: false, go: k + '-saisi', erreur: true }, { label: 'Une nouvelle course arrive pendant la saisie', go: 'sig-offre', aide: 'Proposition 66.' }] };
      o[k + '-envoi'] = { app: 'chf', ecran: 'c_signaler_envoi', ref: 4, statut: st, titre: 'Téléphone : envoi du signalement en cours', heure: h,
        set: function (d) { Object.assign(d, base); if (!(d.sigTexte || '').trim()) d.sigTexte = EX; },
        note: 'Demande partie, réponse du cœur attendue : le champ est verrouillé, le bouton affiche « Envoi en cours… » et reste inactif, « Revenir à la course » aussi. Le bouton d\'événement du panneau joue la réponse « enregistré » ; les variantes jouent les refus du contrat.',
        evt: { label: 'Le cœur répond : signalement enregistré', go: k + '-fait', set: { sigFait: true } },
        variantes: [{ label: 'Refus 409 : statut non admis', go: k + '-409', set: { sigRefus: '409' }, erreur: true }, { label: 'Refus 403 : course d\'un autre chauffeur', go: k + '-403', set: { sigRefus: '403' }, erreur: true }, { label: 'Refus 404 : course introuvable', go: k + '-404', set: { sigRefus: '404' }, erreur: true }] };
      o[k + '-fait'] = { app: 'chf', ecran: 'c_signaler_fait', ref: 4, statut: st, titre: 'Téléphone : signalement enregistré', heure: h,
        set: function (d) { Object.assign(d, base, { sigFait: true }); }, note: 'Signalement enregistré (201) : retour à ' + (an ? '« Disponible »' : '« Course payée »') + ' avec le message « Signalement enregistré. FIDJU l\'a reçu. ». La porte d\'entrée disparaît : le contrat ne dit pas si une course admet un second signalement (question ouverte du README, proposition 58). Le traitement par le support relève du lot 2 : l\'écran ne promet aucune suite.' };
      ['409', '403', '404'].forEach(function (q) {
        o[k + '-' + q] = { app: 'chf', ecran: 'c_signaler_refus', ref: 4, titre: 'Téléphone : signalement refusé (' + q + ')', heure: h, set: function (d) { Object.assign(d, base, { sigRefus: q }); },
          note: { '409': 'Refus 409 : la course n\'est pas dans un statut qui admet un signalement (le contrat n\'admet que TERMINEE, PAYEE, ANNULEE après attribution).', '403': 'Refus 403 : cette course n\'est pas celle de ce chauffeur.', '404': 'Refus 404 : la course n\'existe pas.' }[q] + ' Rien n\'est envoyé ; « Revenir à la course » rouvre l\'écran d\'origine, dont l\'app relit la course.' };
      });
      return o;
    }
    return Object.assign(jeu(false), jeu(true));
  }
  /* Signalement resté sans suite parce qu'une course est passée devant l'écran de saisie (issue #635, suite 1, proposition 66).
     Joué depuis la saisie (variante « Une nouvelle course arrive ») : proposition, puis retour à « Disponible » avec l'avis. */
  function etapesSignalementPerdu(h) {
    var NOTE = 'Proposition 66, textes à valider. Au premier retour à « Disponible » après la course qui a fermé l\'écran (proposition refusée, expirée ou retirée, course terminée puis « Je suis disponible », course annulée), un avis dit que le signalement n\'est pas parti. Le texte n\'est pas gardé (ADR 0085) : seule la course est rappelée (statut et prise en charge), sans identité du passager. « Course hélée » reste le geste principal. L\'avis reste jusqu\'à un de ses boutons : aucun délai nouveau, rien en file. Il attend que les messages de 8 secondes de « Disponible » soient partis : un seul message à la fois.';
    var HL = 'Sans réseau : l\'avis reste, « Refaire le signalement » reste actif ; c\'est l\'écran de saisie qui dit que rien ne peut partir (proposition 58).';
    function perdu(cas, depuis, plus) { return Object.assign({ sigPerdu: Object.assign({ cas: cas, depuis: depuis }, plus || {}), sigPerduPaye: false, sigReprise: false, sigFait: false, sigOffert: true, refusVers: null }); }
    function av(titre, cas, depuis, note, plus) {
      return { app: 'chf', ecran: 'c_dispo', ref: 4, titre: titre, heure: h, set: perdu(cas, depuis, plus), note: note || NOTE, hl: HL };
    }
    var o = {};
    o['sig-offre'] = { app: 'chf', ecran: 'c_offre', ref: 4, statut: 'RECHERCHE', titre: 'Téléphone : une course passe devant la saisie', heure: h,
      set: function (d) { Object.assign(d, { refusVers: d.sigDepuis === 'paye' ? 'sig-perdu-payee' : 'sig-perdu', sigPerdu: { cas: 'non', depuis: d.sigDepuis || 'c-annulee' }, sigReprise: false, expiree: false }); },
      note: 'La proposition (ou la course attribuée) passe devant l\'écran de saisie, qui se ferme ; le texte est perdu (ADR 0085, choix 1). « Refuser » ramène à « Disponible » avec l\'avis.',
      variantes: [{ label: 'Retour à « Disponible » après la course', go: 'sig-perdu', aide: 'Course terminée et payée, puis « Je suis disponible ».' }] };
    o['sig-perdu'] = av('Disponible : signalement non envoyé', 'non', 'c-annulee');
    o['sig-perdu'].variantes = [{ label: 'La course signalée était payée', go: 'sig-perdu-payee' },
      { label: 'Envoi parti, réponse jamais reçue', go: 'sig-perdu-doute', erreur: true },
      { label: 'Envoi refusé par FIDJU pendant que la course passait', go: 'sig-perdu-refus', erreur: true },
      { label: 'Sans réseau', net: false, go: 'sig-perdu', erreur: true },
      { label: 'Option B (choix 1) : avis sur « Course payée »', go: 'sig-perdu-paye-b', aide: 'Non recommandée.' },
      { label: 'Option B (choix 2) : avis sans reprise', go: 'sig-perdu-sans-reprise', aide: 'Non recommandée.' }];
    o['sig-perdu-payee'] = av('Disponible : signalement non envoyé (course payée)', 'non', 'paye');
    o['sig-perdu-doute'] = av('Disponible : signalement non confirmé', 'doute', 'c-annulee', 'L\'envoi était parti quand la course est arrivée, et la réponse n\'a pas été reçue (réseau coupé, serveur occupé) : l\'écran ne dit ni « envoyé » ni « non envoyé ». Refaire peut créer un second signalement : suite connue de #635. ' + NOTE);
    o['sig-perdu-refus'] = av('Disponible : signalement refusé', 'refus', 'c-annulee', 'Le cœur a refusé l\'envoi pendant que la course passait devant : pas de reprise, qui serait refusée de nouveau. Si le refus suit un envoi non confirmé, l\'avis « non confirmé » s\'affiche avec « J\'ai compris » seul (non dessiné).');
    o['sig-perdu-sans-reprise'] = av('Option B (choix 2) : avis sans reprise', 'non', 'c-annulee', 'Option B, non recommandée : le chauffeur apprend que le signalement n\'est pas parti mais ne peut plus le refaire, les deux portes d\'entrée étant passées.', { sansReprise: true });
    o['sig-perdu-paye-b'] = { app: 'chf', ecran: 'c_paye', ref: 4, statut: 'PAYEE', titre: 'Option B (choix 1) : avis sur « Course payée »', heure: h,
      set: Object.assign(perdu('non', 'c-annulee'), { sigPerduPaye: true }),
      note: 'Option B, non recommandée : l\'avis concerne la course d\'avant alors que l\'écran parle de la suivante ; il prend la place des compteurs et de « Signaler le passager » ; une proposition refusée ou expirée ne passe pas par cet écran.' };
    /* La saisie rouverte garde le statut de la course d'origine (payée ou annulée) ; « c-annulee » si rien n'est connu (étape ouverte directement). */
    function reprise(d) { d.sigReprise = true; d.sigDepuis = (d.sigPerdu && d.sigPerdu.depuis) || d.sigDepuis || 'c-annulee'; }
    o['sig-reprise'] = { app: 'chf', ecran: 'c_signaler', ref: 4, titre: 'Téléphone : refaire le signalement', heure: h, set: reprise,
      note: 'Même écran que la proposition 58, champ vide (rien n\'a été gardé). « Revenir à Disponible » remplace « Revenir à la course » et laisse l\'avis en place.',
      variantes: [{ label: 'Texte saisi', go: 'sig-reprise-saisi' }] };
    o['sig-reprise-saisi'] = { app: 'chf', ecran: 'c_signaler', ref: 4, titre: 'Téléphone : signalement ressaisi', heure: h, set: function (d) { reprise(d); d.sigTexte = 'Le passager a insulté le chauffeur pendant la course.'; }, note: 'Texte d\'exemple fictif.' };
    o['sig-reprise-envoi'] = { app: 'chf', ecran: 'c_signaler_envoi', ref: 4, titre: 'Téléphone : envoi du signalement refait', heure: h,
      set: function (d) { d.sigReprise = true; if (!(d.sigTexte || '').trim()) d.sigTexte = 'Le passager a insulté le chauffeur pendant la course.'; },
      note: 'Comme la proposition 58. Une course qui arrive ferme de nouveau l\'écran, et l\'avis revient.',
      evt: { label: 'Le cœur répond : signalement enregistré', go: 'sig-reprise-fait' },
      variantes: [{ label: 'Refus 409 : statut non admis', go: 'sig-reprise-409', erreur: true }] };
    o['sig-reprise-409'] = { app: 'chf', ecran: 'c_signaler_refus', ref: 4, titre: 'Téléphone : signalement refait refusé (409)', heure: h, set: { sigReprise: true, sigRefus: '409' }, note: 'Refus de la proposition 58 ; le bouton ramène à « Disponible », sans l\'avis.' };
    o['sig-reprise-fait'] = { app: 'chf', ecran: 'c_annulee', ref: 4, titre: 'Téléphone : signalement refait et enregistré', heure: h,
      set: { sigPerdu: null, sigReprise: false, sigFait: true }, note: 'Message existant « Signalement enregistré. FIDJU l\'a reçu. » ; l\'avis disparaît.' };
    o['sig-retour'] = { app: 'chf', ecran: 'c_dispo', ref: 4, titre: 'Téléphone : disponible, l\'avis reste', heure: h, set: { sigReprise: false }, note: 'Après « Revenir à Disponible » depuis la saisie rouverte : rien n\'est envoyé, l\'avis reste.' };
    o['sig-abandon'] = { app: 'chf', ecran: 'c_dispo', ref: 4, titre: 'Téléphone : disponible, avis retiré', heure: h, set: { sigPerdu: null, sigReprise: false }, note: 'Après « Ne pas le refaire » ou « J\'ai compris » : « Disponible » habituel, sans message.' };
    return o;
  }
  Object.assign(P[0].etapes, etapesSignalementPerdu('10:58'));
  Object.assign(P[1].etapes, etapesSignalementPerdu('10:58'));
  Object.assign(P[0].etapes, etapesSignalement('10:43'));
  Object.assign(P[1].etapes, etapesSignalement('10:43'));
  Object.assign(P[0].etapes, etapesAnnulation('10:26', '10:29'));
  Object.assign(P[1].etapes, etapesAnnulation('10:27', '10:31'));

  /* Annulation par le passager (L1-RID-04, issue #652, proposition 59), parcours 1 : confirmation ouverte depuis la recherche, l'attente de
     l'opérateur, ACCEPTEE et SUR_PLACE (jamais EN_COURSE). Étapes hors chemin principal, jouées depuis les écrans d'origine. La réponse du
     cœur est jouée depuis « Annulation en cours » : annulée (bouton d'événement), refus du contrat ou réponse qui n'arrive pas (variantes). */
  function etapesAnnulationPassager() {
    var DEP = { recherche: ['RECHERCHE', '10:25'], aucun: ['DISPATCH_OPERATEUR', '10:26'], vers: ['ACCEPTEE', '10:26'], 'suivi-surplace': ['SUR_PLACE', '10:30'] };
    function dep(d) { return DEP[d.paDepuis] ? d.paDepuis : 'vers'; }
    function statut(d) { return DEP[dep(d)][0]; }
    function heure(d) { return DEP[dep(d)][1]; }
    var HL = 'Sans réseau : « Confirmer l\'annulation » est inactif et l\'écran dit que la course n\'est pas annulée. L\'annulation n\'est pas gardée sur le téléphone et n\'entre dans aucune file (option prudente, comme l\'alerte ; choix ouvert, proposition 59). Le bandeau du haut dit seulement « Pas de réseau » : la phrase « Vos actions seront envoyées au retour du réseau » serait fausse ici.';
    var HL_INC = 'Hors réseau : le bouton est inactif et le texte dit que l\'annulation n\'est pas confirmée, jamais qu\'elle n\'est pas partie : la demande a peut-être été reçue. Réseau de retour : « Réessayer l\'envoi » redevient actif.';
    var o = {};
    o['annuler'] = { app: 'tel', ecran: 'p_annuler', ref: 3, statut: statut, titre: 'Annuler : confirmation et motif', heure: heure,
      set: function (d) { if (!DEP[d.paDepuis]) d.paDepuis = 'vers'; },
      note: 'Ouverte depuis la recherche, l\'attente de l\'opérateur, ACCEPTEE ou SUR_PLACE ; jamais en EN_COURSE. Le motif est obligatoire au contrat (RideCancellation.reason) : liste courte à toucher, sans saisie ; le libellé touché est envoyé comme motif. Libellés à valider. « Confirmer l\'annulation » reste inactif tant qu\'aucune raison n\'est choisie ; « Retour au suivi » n\'annule rien. Aucune donnée du chauffeur n\'est ajoutée à l\'écran, aucun frais ni délai (ADR 0009).',
      hl: HL,
      variantes: [{ label: 'Raison choisie', go: 'annuler-choisi', aide: 'Le bouton devient actif ; « Confirmer l\'annulation » envoie la demande.' },
        { label: 'Sans réseau', net: false, go: 'annuler-choisi', erreur: true }] };
    o['annuler-choisi'] = { app: 'tel', ecran: 'p_annuler', ref: 3, statut: statut, titre: 'Annuler : raison choisie', heure: heure,
      set: function (d) { if (!DEP[d.paDepuis]) d.paDepuis = 'vers'; if (!d.paMotif) d.paMotif = 'avis'; d.paIncertain = null; d.paDoute = null; },
      note: 'Raison d\'exemple choisie (« J\'ai changé d\'avis »). Le texte du bas annonce la suite : « Votre chauffeur sera prévenu. » (course attribuée) ou « Votre demande de course sera arrêtée. » (recherche, attente de l\'opérateur). « Confirmer l\'annulation » envoie la demande et passe à « Annulation en cours ».',
      hl: HL, variantes: [{ label: 'Sans réseau', net: false, go: 'annuler-choisi', erreur: true }] };
    o['annuler-envoi'] = { app: 'tel', ecran: 'p_annuler_envoi', ref: 3, statut: statut, titre: 'Annuler : annulation en cours', heure: heure,
      set: function (d) { if (!DEP[d.paDepuis]) d.paDepuis = 'vers'; if (!d.paMotif) d.paMotif = 'avis'; d.paIncertain = null; d.paDoute = null; d.paRenvoi = false; },
      note: 'Demande partie (même clé d\'idempotence en cas de renvoi), réponse du cœur attendue : la liste est verrouillée, le bouton est inactif, « Retour au suivi » aussi : le passager ne quitte pas l\'écran sans savoir. Le bouton d\'événement joue la réponse « course annulée » ; les variantes jouent les refus du contrat et les réponses qui n\'arrivent pas.',
      evt: { label: 'Le cœur répond : course annulée', go: 'annulee', set: { paPar: 'passager' } },
      variantes: [{ label: 'Refus 409 : déjà prise en charge', go: 'annuler-refus-409', erreur: true, aide: 'RIDE_NOT_CANCELLABLE : course déjà en cours, terminée ou annulée par un autre acteur.' },
        { label: 'Refus 401 : session terminée', go: 'annuler-refus-401', erreur: true },
        { label: 'Refus 403 : compte sans droit d\'annulation', go: 'annuler-refus-403', erreur: true },
        { label: 'Refus 404 : course introuvable ou d\'un autre compte', go: 'annuler-refus-404', erreur: true, aide: 'Le cœur répond 404, jamais 403, pour la course d\'un autre compte (RideRules.cancellationRole).' },
        { label: 'Refus 400 : demande refusée', go: 'annuler-refus-400', erreur: true },
        { label: 'Réponse perdue : réseau coupé pendant l\'envoi', net: false, go: 'annuler-incertain', set: { paIncertain: 'reseau' }, erreur: true, aide: 'Non confirmée : on ne sait pas si l\'annulation est partie.' },
        { label: 'Réponse perdue : serveur occupé', go: 'annuler-incertain', set: { paIncertain: 'occupe' }, erreur: true },
        { label: 'Renvoi : déjà en cours de traitement', go: 'annuler-incertain', set: { paIncertain: 'cours' }, erreur: true }] };
    o['annuler-incertain'] = { app: 'tel', ecran: 'p_annuler', ref: 3, statut: statut, titre: 'Annuler : annulation non confirmée', heure: heure,
      set: function (d) { if (!DEP[d.paDepuis]) d.paDepuis = 'vers'; if (!d.paMotif) d.paMotif = 'avis'; if (!d.paIncertain) d.paIncertain = 'occupe'; },
      note: 'La demande est partie mais sa réponse n\'est pas arrivée. L\'écran ne dit ni « annulée » ni « pas annulée » : l\'annulation n\'est pas confirmée. La raison reste choisie, verrouillée (un renvoi porte le même motif). « Réessayer l\'envoi » renvoie sous la même clé d\'idempotence : un seul effet, même si la première demande était arrivée. « Retour au suivi » relit la course, qui dira si elle est annulée. Textes de l\'alerte du passager, adaptés. Consigne pour `mobile` : le doute n\'est levé que par une relecture réussie de la course. « Retour au suivi » sans réseau (relecture échouée), puis « Annuler » : l\'écran revient en « Annulation non confirmée », même raison, même clé d\'idempotence, jamais « votre course n\'est pas annulée ». Joué : réseau coupé, « Retour au suivi », « Annuler ».',
      hl: HL_INC,
      variantes: [{ label: 'Réseau coupé', net: false, go: 'annuler-incertain', set: { paIncertain: 'reseau' }, erreur: true },
        { label: 'Réseau de retour', net: true, go: 'annuler-incertain', set: { paIncertain: 'reseau' }, aide: 'Le bouton redevient actif.' },
        { label: 'Serveur occupé', go: 'annuler-incertain', set: { paIncertain: 'occupe' }, erreur: true },
        { label: 'Renvoi : déjà en cours de traitement', go: 'annuler-incertain', set: { paIncertain: 'cours' }, erreur: true }] };
    ['409', '401', '403', '404', '400'].forEach(function (q) {
      o['annuler-refus-' + q] = { app: 'tel', ecran: 'p_annuler_refus', ref: 3, statut: statut, titre: 'Annuler : refus ' + q, heure: heure, set: { paRefus: q, paRenvoi: false },
        note: { '409': 'Refus 409 RIDE_NOT_CANCELLABLE : la course est déjà prise en charge, terminée ou annulée par un autre acteur. « Votre demande n\'a rien annulé. » ; « Retour au suivi » relit la course (le prototype rouvre le suivi « en course », cas d\'une prise en charge entre-temps ; si un autre acteur avait annulé, le suivi montrerait « Course annulée »).',
          '401': 'Refus 401 : session terminée. La demande est partie et a été refusée : « Votre demande n\'a rien annulé. ». L\'app demande de se reconnecter (parcours de connexion, hors maquette).',
          '403': 'Refus 403 : rôle sans droit d\'annulation (x-roles). La demande est partie et a été refusée : « Votre demande n\'a rien annulé. ».',
          '404': 'Refus 404 : la course n\'existe pas, ou n\'est pas celle de ce compte (le cœur répond 404 dans les deux cas, RideRules.cancellationRole). La demande est partie et a été refusée : « Votre demande n\'a rien annulé. ».',
          '400': 'Refus 400 : demande refusée par le cœur (ne devrait pas arriver avec une liste de motifs). La demande est partie et a été refusée : « Votre demande n\'a rien annulé. ».' }[q] };
    });
    /* Renvoi après une annulation non confirmée : le premier envoi a pu aboutir. Un refus reçu au renvoi ne dit donc jamais « l'annulation n'a pas été
       envoyée » ni « rien n'a été annulé » ; il dit que le premier envoi a peut-être été enregistré, et « Retour au suivi » relit la course. */
    var rv = Object.assign({}, o['annuler-envoi']);
    rv.titre = 'Annuler : renvoi en cours';
    rv.set = function (d) { if (!DEP[d.paDepuis]) d.paDepuis = 'vers'; if (!d.paMotif) d.paMotif = 'avis'; d.paIncertain = null; d.paRenvoi = true; };
    rv.note = 'Renvoi de « Réessayer l\'envoi », sous la même clé d\'idempotence, après une annulation non confirmée. Même écran que l\'envoi. Les refus joués ici (variantes) se lisent autrement qu\'au premier envoi : le premier envoi a peut-être abouti (proposition 59).';
    rv.variantes = o['annuler-envoi'].variantes.map(function (v) { return v.go.indexOf('annuler-refus-') === 0 ? Object.assign({}, v, { go: v.go.replace('annuler-refus-', 'annuler-renvoi-refus-') }) : v; });
    o['annuler-renvoi'] = rv;
    ['409', '401', '403', '404', '400'].forEach(function (q) {
      o['annuler-renvoi-refus-' + q] = Object.assign({}, o['annuler-refus-' + q], { titre: 'Annuler : refus ' + q + ' au renvoi', set: { paRefus: q, paRenvoi: true },
        note: 'Refus ' + q + ' reçu au renvoi, après un premier envoi non confirmé : le premier envoi a peut-être été enregistré (course annulée ou non). ' + (q === '409' ? 'Le 409 ne dit donc pas « Rien n\'a été annulé par votre demande » : « Votre premier envoi a peut-être été enregistré. Le suivi affiche l\'état à jour de votre course. »' : 'L\'écran ne dit pas « l\'annulation n\'a pas été envoyée » : titre « Annulation non confirmée », texte « Votre premier envoi a peut-être été enregistré… ».') + ' « Retour au suivi » relit la course.' });
    });
    return o;
  }
  Object.assign(P[0].etapes, etapesAnnulationPassager());

  /* Noter la course (L1-SAF-02, issue #704, proposition 62), parcours 1 : « Course payée » avec la note, sans le reçu. Étapes hors chemin principal pour
     les états ; la réponse du cœur est jouée depuis « Envoi de la note » : enregistrée (bouton d'événement), refus du contrat ou réponse qui n'arrive pas
     (variantes). Même gabarit et mêmes principes que l'annulation (proposition 59) : rien de gardé sans réseau, renvoi sous la même clé d'idempotence. */
  function etapesNoteCourse() {
    var o = {};
    var H = '10:42';
    var HL = 'Sans réseau : « Envoyer et terminer » est inactif, l\'écran dit que la note n\'est pas gardée (choix 2 de la proposition 62, tranché : exception à l\'ADR 0014, ADR 0088). Les étoiles et le commentaire restent à l\'écran tant qu\'il est ouvert ; « Retour à l\'accueil » reste possible et perd la note. Le bandeau dit seulement « Pas de réseau ».';
    var HL_INC = 'Hors réseau : le bouton est inactif et le texte dit que la note n\'est pas confirmée, jamais qu\'elle n\'est pas partie : elle a peut-être été reçue. Réseau de retour : « Réessayer l\'envoi » redevient actif.';
    function reprise(d) { d.note = d.note || 4; d.noIncertain = null; d.noRenvoi = false; }
    o['payee'] = { app: 'tel', ecran: 'p_payee', ref: 3, statut: 'PAYEE', titre: 'Course payée : noter la course', heure: H,
      set: function (d) { d.note = 0; d.noComm = ''; d.noIncertain = null; d.noRenvoi = false; d.noRefus = null; },
      note: 'Course payée (PAYEE), sans le reçu (L1-PAY-04 reporté, ADR 0064). Le passager touche de 1 à 5 étoiles, écrit un commentaire facultatif (1 000 caractères au plus) ou repart sans noter : « Retour à l\'accueil » n\'envoie rien. « Envoyer et terminer » reste inactif tant qu\'aucune étoile n\'est choisie, et la ligne d\'état le dit. Chaque étoile fait 56 dp et dit sa valeur (« 4 étoiles sur 5 ») ; la valeur choisie est aussi écrite sous les étoiles. Textes validés repris : « Notez votre course », « Un commentaire ? (facultatif) », « Envoyer et terminer », « Course payée », « Votre paiement est enregistré. », « Retour à l\'accueil ». Tapez dans le commentaire pour voir le compteur.',
      hl: HL,
      variantes: [{ label: 'Étoiles choisies (4)', go: 'payee-choisie', aide: 'Le bouton devient actif ; « Envoyer et terminer » envoie la note.' },
        { label: 'Sans réseau', net: false, go: 'payee-choisie', erreur: true },
        { label: 'Voir le reçu (L1-PAY-04, reporté)', go: 'recu', aide: 'Le reçu n\'est pas dans le parcours du pilote ; la note reste sur « Course payée ».' }] };
    o['payee-choisie'] = { app: 'tel', ecran: 'p_payee', ref: 3, statut: 'PAYEE', titre: 'Course payée : étoiles choisies', heure: H,
      set: function (d) { d.note = d.note || 4; d.noIncertain = null; d.noRenvoi = false; },
      note: 'Quatre étoiles choisies pour l\'exemple : les étoiles jusqu\'à la note sont pleines, les autres vides (la valeur ne repose pas sur la couleur seule), et « 4 étoiles sur 5 » est écrit dessous. La ligne d\'état annonce la suite : « Votre note sera envoyée à FIDJU. ». Le commentaire reste facultatif : la note part seule s\'il est vide ou ne contient que des espaces (le cœur le traite comme absent).',
      hl: HL, variantes: [{ label: 'Sans réseau', net: false, go: 'payee-choisie', erreur: true }] };
    o['payee-envoi'] = { app: 'tel', ecran: 'p_payee_envoi', ref: 3, statut: 'PAYEE', titre: 'Course payée : envoi de la note', heure: H, set: reprise,
      note: 'Requête partie avec sa clé d\'idempotence, réponse du cœur attendue : étoiles et commentaire verrouillés, « Envoyer et terminer » et « Retour à l\'accueil » inactifs : le passager ne quitte pas l\'écran sans savoir. Le bouton d\'événement joue la réponse « note enregistrée » ; les variantes jouent les refus du contrat et les réponses qui n\'arrivent pas.',
      evt: { label: 'Le cœur répond : note enregistrée (201)', go: 'payee-ok' },
      variantes: [{ label: 'Refus 409 : déjà notée', go: 'payee-refus-deja', erreur: true, aide: 'RATING_ALREADY_SUBMITTED : une note par personne et par course.' },
        { label: 'Refus 409 : course non terminée', go: 'payee-refus-nonfini', erreur: true, aide: 'RIDE_NOT_FINISHED : ne devrait pas arriver sur « Course payée ».' },
        { label: 'Refus 401 : session terminée', go: 'payee-refus-401', erreur: true },
        { label: 'Refus 403 : compte sans droit de noter', go: 'payee-refus-403', erreur: true },
        { label: 'Refus 404 : course introuvable ou d\'un autre compte', go: 'payee-refus-404', erreur: true },
        { label: 'Refus 400 : note refusée', go: 'payee-refus-400', erreur: true },
        { label: 'Réponse perdue : réseau coupé pendant l\'envoi', net: false, go: 'payee-incertain', set: { noIncertain: 'reseau' }, erreur: true, aide: 'Non confirmée : on ne sait pas si la note est partie.' },
        { label: 'Réponse perdue : serveur occupé', go: 'payee-incertain', set: { noIncertain: 'occupe' }, erreur: true },
        { label: 'Renvoi : déjà en cours de traitement', go: 'payee-incertain', set: { noIncertain: 'cours' }, erreur: true, aide: '409 IDEMPOTENCY_REQUEST_IN_PROGRESS.' }] };
    o['payee-incertain'] = { app: 'tel', ecran: 'p_payee', ref: 3, statut: 'PAYEE', titre: 'Course payée : note non confirmée', heure: H,
      set: function (d) { d.note = d.note || 4; if (!d.noIncertain) d.noIncertain = 'occupe'; },
      note: 'La requête est partie mais sa réponse n\'est pas arrivée. L\'écran ne dit ni « enregistrée » ni « pas enregistrée » : la note n\'est pas confirmée. Étoiles et commentaire restent verrouillés : un renvoi de contenu différent sous la même clé serait refusé (422 IDEMPOTENCY_KEY_REUSED). « Réessayer l\'envoi » renvoie sous la même clé d\'idempotence : une seule note, même si la première requête était arrivée (le cœur rejoue la réponse). « Retour à l\'accueil » reste possible. Consigne pour `mobile` : la clé est gardée en mémoire tant que l\'écran est ouvert ; elle n\'est pas écrite sur le téléphone.',
      hl: HL_INC,
      variantes: [{ label: 'Réseau coupé', net: false, go: 'payee-incertain', set: { noIncertain: 'reseau' }, erreur: true },
        { label: 'Réseau de retour', net: true, go: 'payee-incertain', set: { noIncertain: 'reseau' }, aide: 'Le bouton redevient actif.' },
        { label: 'Serveur occupé', go: 'payee-incertain', set: { noIncertain: 'occupe' }, erreur: true },
        { label: 'Renvoi : déjà en cours de traitement', go: 'payee-incertain', set: { noIncertain: 'cours' }, erreur: true }] };
    ['deja', 'nonfini', '401', '403', '404', '400'].forEach(function (q) {
      o['payee-refus-' + q] = { app: 'tel', ecran: 'p_payee_refus', ref: 3, statut: 'PAYEE', titre: 'Note : refus ' + ({ deja: '409 déjà notée', nonfini: '409 course non terminée' }[q] || q), heure: H, set: { noRefus: q, noRenvoi: false },
        note: { deja: 'Refus 409 RATING_ALREADY_SUBMITTED : ce compte a déjà noté cette course (autre téléphone, ou envoi précédent dont la clé a été perdue). L\'écran ne dit pas laquelle des deux : « Vous avez déjà noté cette course. », et que la première note est gardée (le cœur n\'a pas de modification). Aucune nouvelle tentative proposée.',
          nonfini: 'Refus 409 RIDE_NOT_FINISHED : la course n\'est ni TERMINEE ni PAYEE. Ne devrait pas arriver sur « Course payée » ; dessiné parce que le contrat le prévoit. « Votre note n\'a pas été enregistrée. »',
          '401': 'Refus 401 : session terminée. La requête est partie et a été refusée : « Votre note n\'a pas été enregistrée. ». L\'app demande de se reconnecter (parcours de connexion, hors maquette).',
          '403': 'Refus 403 : rôle sans droit de noter (x-roles : passager et chauffeur seulement). « Votre note n\'a pas été enregistrée. »',
          '404': 'Refus 404 : la course n\'existe pas, ou n\'est pas celle de ce compte (le cœur répond 404 dans les deux cas). « Votre note n\'a pas été enregistrée. »',
          '400': 'Refus 400 VALIDATION_ERROR : note hors de 1 à 5, commentaire de plus de 1 000 caractères ou caractère nul. Ne devrait pas arriver avec ce formulaire (note imposée par les étoiles, commentaire borné par le champ). « Votre note n\'a pas été enregistrée. »' }[q] };
    });
    var rv = Object.assign({}, o['payee-envoi']);
    rv.titre = 'Course payée : renvoi en cours';
    rv.set = function (d) { d.note = d.note || 4; d.noIncertain = null; d.noRenvoi = true; };
    rv.note = 'Renvoi de « Réessayer l\'envoi », sous la même clé d\'idempotence, après une note non confirmée. Même écran que l\'envoi. Les refus joués ici se lisent autrement qu\'au premier envoi : le premier envoi a peut-être abouti (« Votre premier envoi a peut-être été enregistré. »).';
    rv.variantes = o['payee-envoi'].variantes.filter(function (v) { return v.go !== 'payee-refus-nonfini'; }).map(function (v) { return v.go.indexOf('payee-refus-') === 0 ? Object.assign({}, v, { go: v.go.replace('payee-refus-', 'payee-renvoi-refus-') }) : v; });
    o['payee-renvoi'] = rv;
    ['deja', '401', '403', '404', '400'].forEach(function (q) {
      o['payee-renvoi-refus-' + q] = Object.assign({}, o['payee-refus-' + q], { titre: 'Note : refus ' + (q === 'deja' ? '409 déjà notée' : q) + ' au renvoi', set: { noRefus: q, noRenvoi: true },
        note: 'Refus ' + q + ' reçu au renvoi, après un premier envoi non confirmé : le premier envoi a peut-être été enregistré. ' + (q === 'deja' ? 'Le texte « Vous avez déjà noté cette course. » reste vrai dans les deux cas (c\'est peut-être la note du premier envoi).' : 'L\'écran ne dit pas « n\'a pas été enregistrée » : titre « Note non confirmée », texte « Votre premier envoi a peut-être été enregistré. ».') });
    });
    o['payee-ok'] = { app: 'tel', ecran: 'p_payee_ok', ref: 3, statut: 'PAYEE', titre: 'Note enregistrée', heure: H, set: function (d) { d.note = d.note || 4; d.noIncertain = null; },
      note: 'Réponse 201 (ou rejouée avec la même clé : même écran, une seule note). « Note enregistrée. FIDJU l\'a reçue. Merci. » et la note rappelée ; le commentaire n\'est pas rappelé. L\'écran ne promet rien sur le chauffeur (note moyenne montrée à partir de 5 notes, ADR 0033) et ne dit pas qui lira le commentaire. Seule suite : « Retour à l\'accueil ».' };
    return o;
  }
  Object.assign(P[0].etapes, etapesNoteCourse());
  /* Parcours 2 : course saisie par l'opérateur, sans app passager : pas d'écran « vu par le passager » */
  P[1].etapes['c-annulee'].variantes = P[1].etapes['c-annulee'].variantes.filter(function (v) { return v.go !== 'annulee-chauffeur'; });

  /* Course annulée par le passager ou par l'opérateur, vue du chauffeur (L1-RID-04, issue #654, proposition 60). Jouée depuis « vers le
     passager » (ACCEPTEE) et « sur place » (SUR_PLACE) ; « Je suis disponible » ramène à « Disponible », puis une nouvelle proposition
     s'affiche. Le cas d'une annulation apprise après une coupure de réseau montre le même écran et le même geste ; le redémarrage après l'annulation n'est pas couvert (README 60). */
  function etapesAnnuleeAutre(avecPassager) {
    var NOTE = 'Annulation reçue pendant la course (message du cœur ou relecture). Même gabarit que « Course payée » : pastille « Annulée », carte blanche qui dit l\'annulation en grand, puis « Je suis disponible » (jaune, 72 dp), le seul geste. Le chauffeur voit l\'annulation avant de repartir : l\'écran ne se ferme pas à l\'heure ; en revanche une proposition ou une attribution reçue passe devant (option A, proposition 60, variantes ci-dessous). Titre et texte sans auteur repris de l\'app (« Course annulée », « Cette course a été annulée. ») ; l\'auteur (« Le passager a annulé la course. », « Un opérateur FIDJU a annulé la course. ») est un texte proposé, à valider : le contrat rend le rôle de l\'auteur (cancellation.cancelledBy.role) au chauffeur, l\'app ne le lit pas encore. Aucun motif affiché (point non décidé), aucun frais, délai ni compteur, pas de rouge. Pas de « Signaler le passager » ici : suite possible (proposition 60). Pas d\'épingle de prise en charge : la position du passager ne reste pas affichée après l\'annulation.';
    var HL = 'Sans réseau : le bandeau « Pas de réseau » se pose sur la carte ; l\'écran, le texte et le bouton ne changent pas. « Je suis disponible » ne demande pas de réseau : l\'app oublie la course et revient à « Disponible », qui dit alors « Pas de réseau : aucune nouvelle course pour le moment. ». Les propositions sont relues au retour du réseau. Rien n\'est mis en file.';
    var REP = { label: 'Annulation apprise après une coupure de réseau', go: null, aide: 'Même écran, même geste. Le redémarrage après l\'annulation n\'est pas couvert (proposition 60).' };
    function etape(auteur, titre, h, reprise) {
      var k = 'c-annulee-' + auteur + (reprise ? '-reprise' : '');
      var e = { app: 'chf', ecran: 'c_annulee_autre', ref: 4, statut: 'ANNULEE', titre: titre, heure: h,
        set: { annAuteur: auteur, annAutreSuite: 'c-dispo-apres' },
        note: reprise ? 'Annulation apprise après une coupure de réseau : au retour du réseau, l\'app relit la course (ANNULEE) et affiche le même écran, avec le même geste. Le cas « redémarrage après l\'annulation » n\'est pas couvert : l\'app arrive sur « Disponible » sans écran ni message (proposition 60, question ouverte). ' + NOTE : NOTE, hl: HL, variantes: [] };
      if (!reprise) e.variantes.push({ label: 'Sans réseau', net: false, go: k, erreur: true, aide: 'Le bouton reste actif : le geste est local.' },
        { label: REP.label, go: k + '-reprise', aide: REP.aide });
      else e.variantes.push({ label: 'Sans réseau', net: false, go: k, erreur: true });
      e.variantes.push({ label: 'Une nouvelle proposition arrive sur cet écran', go: 'c-offre-apres', aide: 'Option A : la proposition passe devant l\'écran, comme après une annulation par le chauffeur.' },
        { label: 'Une course est attribuée par l\'opérateur', go: 'c-vers', aide: 'Option A : la course attribuée (déjà ACCEPTEE) passe devant et s\'ouvre à « Vers le passager » (le prototype reprend l\'écran du parcours).' });
      if (avecPassager && auteur === 'passager') e.variantes.push({ label: 'Voir l\'écran du passager', go: 'annulee', aide: 'Ce que voit le passager qui annule (proposition 59).' });
      if (avecPassager && auteur === 'operateur') e.variantes.push({ label: 'Voir l\'écran du passager', go: 'annulee-operateur', aide: 'Ce que voit le passager quand l\'opérateur annule (proposition 59).' });
      return e;
    }
    var o = {};
    if (avecPassager) { o['c-annulee-passager'] = etape('passager', 'Téléphone : course annulée par le passager', '10:27', false); o['c-annulee-passager-reprise'] = etape('passager', 'Téléphone : annulation apprise après une coupure de réseau (passager)', '10:27', true); }
    o['c-annulee-operateur'] = etape('operateur', 'Téléphone : course annulée par l\'opérateur', '10:27', false);
    o['c-annulee-operateur-reprise'] = etape('operateur', 'Téléphone : annulation apprise après une coupure de réseau (opérateur)', '10:27', true);
    o['c-annulee-sans-auteur'] = { app: 'chf', ecran: 'c_annulee_autre', ref: 4, statut: 'ANNULEE', titre: 'Téléphone : course annulée, auteur non précisé', heure: '10:27',
      set: { annAuteur: null, annAutreSuite: 'c-dispo-apres' }, hl: HL,
      note: 'Auteur autre que le passager ou l\'opérateur (gestionnaire de flotte, support, administrateur, système), ou rôle non lu : l\'écran dit seulement « Cette course a été annulée. » (texte de l\'app, repris mot pour mot). Même geste.',
      variantes: [{ label: 'Sans réseau', net: false, go: 'c-annulee-sans-auteur', erreur: true }] };
    o['c-dispo-apres'] = { app: 'chf', ecran: 'c_dispo', ref: 4, titre: 'Téléphone : disponible après l\'annulation', heure: '10:28', set: { annAuteur: null },
      note: 'Après « Je suis disponible » : le téléphone redevient disponible, sans message (comme après « Course payée »). Une nouvelle proposition s\'affiche (étape suivante). Sans réseau, l\'écran Disponible dit « Pas de réseau : aucune nouvelle course pour le moment. ».',
      evt: { label: 'Une nouvelle proposition arrive', go: 'c-offre-apres' } };
    var base = P[0].etapes['c-offre'];
    o['c-offre-apres'] = { app: 'chf', ecran: base.ecran, ref: 4, statut: 'RECHERCHE', titre: 'Téléphone : nouvelle proposition après l\'annulation', heure: '10:31',
      note: 'Le téléphone est de nouveau disponible : la proposition suivante s\'affiche comme à l\'ordinaire (« Accepter », « Refuser »). Sans ce retour à « Disponible », l\'app se croyait toujours en course et ignorait les propositions (constat de l\'issue #654).' };
    return o;
  }
  Object.assign(P[0].etapes, etapesAnnuleeAutre(true));
  Object.assign(P[1].etapes, etapesAnnuleeAutre(false));
  [P[0], P[1]].forEach(function (pc, i) {
    ['c-vers', 'c-surplace'].forEach(function (k) {
      var v = pc.etapes[k].variantes = pc.etapes[k].variantes || [];
      if (i === 0) v.push({ label: 'Le passager annule', go: 'c-annulee-passager', erreur: true, aide: 'Écran « Course annulée » du chauffeur (proposition 60).' });
      v.push({ label: 'L\'opérateur annule la course', go: 'c-annulee-operateur', erreur: true, aide: 'Même écran, auteur « opérateur » (proposition 60).' });
    });
  });

  /* Service de connexion en panne alors que le réseau marche (proposition 63, issue #699) : sur l'encaissement en espèces, la
     déclaration Wave (QR du tricycle) et l'écran des actions en attente, un cas à tester pose `panneCnx`. Aucun bandeau « Hors réseau » :
     le réseau marche. Le geste reste offert et l'action est gardée sur le téléphone, comme sans réseau (ADR 0040, point 7). */
  P.forEach(function (pc) {
    Object.keys(pc.etapes).forEach(function (k) {
      var e = pc.etapes[k];
      if (e.app !== 'chf') return;
      var v = e.variantes = e.variantes || [];
      if (e.ecran === 'c_encaisser' || e.ecran === 'c_wave_qr') {
        e.panne = 'Service de connexion en panne, réseau présent : le geste reste offert avec le montant déjà connu du téléphone, aucun bandeau « Hors réseau ». L\'action est gardée sur le téléphone et part seule quand le service revient ; l\'écran ne dit ni « payé » ni « reçu » avant la réponse du cœur.';
        v.push({ label: 'Le service de connexion est en panne (le réseau marche)', go: k, set: { panneCnx: true }, erreur: true,
          aide: e.ecran === 'c_wave_qr' ? 'Puis « Le passager a payé par Wave » : la déclaration est gardée sur le téléphone.' : 'Puis « Confirmer 500 FCFA encaissés » : l\'encaissement est gardé sur le téléphone.' });
      }
      if (e.ecran === 'c_file') {
        e.panne = 'Service de connexion en panne, réseau présent : les actions restent gardées, « Réessayer l\'envoi » ne les fait pas partir.';
        v.push({ label: 'Réseau revenu, service de connexion en panne', go: k, net: true, set: { panneCnx: true, fileEssai: false }, erreur: true, aide: 'Puis « Réessayer l\'envoi ».' });
      }
    });
  });

  window.PARCOURS = P;
  window.PARCOURS_REF = REF;
})();
