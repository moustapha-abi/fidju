/* FIDJU — prototype : étapes du paiement Wave en ligne, ajoutées au parcours 1 (L1-PAY-02, issue #268, proposition 77). */
(function () {
  var p = window.PARCOURS.filter(function (x) { return x.id === 'p1'; })[0];
  p.chemin.splice(p.chemin.indexOf('wave-attente'), 0, 'wave-ouverture');
  p.erreurs.push('Wave : réponse perdue, service indisponible, refus, abandon, délai écoulé');

  function etat(wv, titre, note, extra) {
    var e = { app: 'tel', ecran: 'p_wave_etat', ref: 3, statut: 'TERMINEE', titre: titre, heure: '10:42', set: { wv: wv }, note: note };
    for (var k in extra) e[k] = extra[k];
    return e;
  }
  function v(label, go, aide) { return { label: label, go: go, erreur: true, aide: aide }; }
  var payee = { modeFinal: 'wave', recuAcces: true, dejaPaye: false };

  p.etapes['wave-ouverture'] = etat('ouverture', 'Ouverture de Wave',
    'La demande part (initiateMobileMoneyPayment, avec une clé d\'idempotence). Le cœur répond avec l\'adresse de paiement, que l\'app ouvre dans Wave. Un second toucher est impossible.',
    { evt: { label: 'Le passager valide dans Wave puis revient dans FIDJU', go: 'wave-attente' },
      variantes: [v('Wave ne s\'ouvre pas sur le téléphone', 'wave-pas-ouvert'), v('Réponse perdue (réseau coupé)', 'wave-incertain'), v('Wave ne répond pas (502)', 'wave-fournisseur'),
        v('Paiement Wave en ligne fermé (422)', 'wave-ferme'), v('409 : paiement déjà en cours', 'wave-en-cours'), v('409 : course déjà payée', 'payee-deja'), v('409 : course non payable', 'wave-non-payable'),
        { label: 'Page où Wave renvoie le passager', go: 'wave-retour', aide: 'Proposition 77, choix 1.' }] });
  p.etapes['wave-attente'] = etat('attente', 'Paiement en attente de confirmation',
    'Au retour dans l\'app, les paiements de la course sont relus : le retour depuis Wave ne prouve rien. La course passe à PAYEE sur la seule notification serveur de Wave, reçue en direct (PAYMENT_RECEIVED).',
    { hl: 'Sans réseau : l\'attente reste affichée, « Ouvrir Wave à nouveau » est inactif, rien n\'est mis en file.',
      evt: { label: 'Wave confirme le paiement', go: 'payee', set: payee },
      variantes: [v('Paiement refusé', 'wave-refuse'), v('Paiement abandonné ou session expirée', 'wave-abandon'), v('Délai d\'attente écoulé', 'wave-delai'),
        v('Délai écoulé, paiement jamais lancé', 'wave-delai-sans-demande'), { label: 'Sans réseau', go: 'wave-attente-hl', net: false, erreur: true }, v('Lecture de l\'état en échec', 'wave-lecture-erreur'),
        { label: 'Le chauffeur encaisse en espèces', go: 'payee', set: { modeFinal: 'especes', recuAcces: true, dejaPaye: false }, aide: 'La demande Wave en attente est annulée par le cœur.' },
        { label: 'Voir le téléphone du chauffeur', go: 'paiement' },
        { label: 'Le chauffeur déclare un paiement par le QR du tricycle', go: 'payee', set: { modeFinal: 'waveqr', recuAcces: true, dejaPaye: false }, aide: 'Réglage inactif par défaut (ADR 0089). La demande en ligne est annulée (ADR 0082, décision 2).' }] });
  p.etapes['wave-attente-hl'] = etat('attenteHl', 'Attente sans réseau',
    'L\'app ne peut pas savoir si le paiement est arrivé. Le téléphone du chauffeur, s\'il a du réseau, le dit. Au retour du réseau, les paiements sont relus.',
    { set: { wv: 'attenteHl' }, variantes: [{ label: 'Le réseau revient', go: 'wave-attente', net: true }] });
  p.etapes['wave-confirmer'] = { app: 'tel', ecran: 'p_wave_confirmer', ref: 3, statut: 'TERMINEE', titre: 'Confirmer le paiement en espèces', heure: '10:43',
    note: 'Demandé seulement tant qu\'une demande Wave est en attente. « Payer en espèces » passe le mode à Espèces (changeRidePaymentMethod), ce qui annule la demande Wave (choix 2 de la proposition 77).',
    variantes: [{ label: 'Le paiement Wave était déjà arrivé (409)', go: 'payee-deja', erreur: true }] };
  p.etapes['wave-refuse'] = etat('refuse', 'Paiement Wave refusé',
    'Statut FAILED. L\'app invite à payer en espèces au chauffeur et permet de réessayer (nouveau paiement). Le texte de refus de Wave (failureReason) n\'est pas affiché.',
    { evt: { label: 'Voir le téléphone du chauffeur', go: 'paiement', set: { waveRefuse: true } } });
  p.etapes['wave-abandon'] = etat('abandon', 'Paiement Wave abandonné',
    'Statut CANCELLED ou EXPIRED. Même repli que pour un refus.', { evt: { label: 'Voir le téléphone du chauffeur', go: 'paiement', set: { waveRefuse: true } } });
  p.etapes['wave-delai'] = etat('delai', 'Délai écoulé, demande encore en attente',
    'L\'échéance (mobilePaymentDeadlineAt) est passée et la demande est toujours PENDING : les espèces passent en premier, Wave reste possible (le contrat l\'accepte). Aucune durée n\'est affichée.',
    { hl: 'Sans réseau : « Ouvrir Wave à nouveau » est inactif.' });
  p.etapes['wave-delai-sans-demande'] = etat('delaiSans', 'Délai écoulé, aucune demande',
    'Le passager n\'a pas lancé le paiement avant l\'échéance.', {});
  p.etapes['wave-pas-ouvert'] = etat('pasOuvert', 'Wave ne s\'est pas ouvert',
    'La demande existe (PENDING) mais le téléphone n\'a pas pu ouvrir l\'adresse. « Ouvrir Wave à nouveau » reprend la même adresse, sans nouvelle demande.', {});
  p.etapes['wave-incertain'] = etat('incertain', 'Demande non confirmée',
    'La réponse n\'est pas arrivée. « Réessayer » renvoie la même demande avec la même clé d\'idempotence : jamais deux paiements. Rien n\'est mis en file.', {});
  p.etapes['wave-fournisseur'] = etat('fournisseur', 'Wave indisponible',
    '502 PAYMENT_PROVIDER_ERROR : le cœur n\'a rien écrit.', {});
  p.etapes['wave-ferme'] = etat('ferme', 'Paiement Wave fermé',
    '422 PAYMENT_PROVIDER_NOT_AVAILABLE : aucun fournisseur ouvert (compte marchand non ouvert, #12). Pas de « Réessayer ».', {});
  p.etapes['wave-en-cours'] = etat('enCours', 'Paiement déjà en cours',
    '409 PAYMENT_IN_PROGRESS : l\'app relit les paiements de la course et reprend la demande en attente.', {});
  p.etapes['wave-non-payable'] = etat('pasPayable', 'Course non payable',
    '409 PAYMENT_NOT_ALLOWED_IN_STATUS : l\'écran de l\'app n\'est pas à jour. « Actualiser » relit la course.', {});
  p.etapes['wave-lecture'] = etat('lecture', 'Vérification du paiement',
    'Chargement : à la réouverture de l\'app ou au retour depuis Wave, avant d\'afficher un état.', { evt: { label: 'La lecture aboutit', go: 'wave-attente' } });
  p.etapes['wave-lecture-erreur'] = etat('lectureErr', 'Lecture de l\'état en échec',
    'Erreur serveur à la lecture : aucun état n\'est deviné.', {});
  p.etapes['wave-retour'] = { app: 'tel', ecran: 'p_wave_retour', ref: 3, statut: 'TERMINEE', titre: 'Page web de retour depuis Wave', heure: '10:42',
    note: 'Page servie à success_url et error_url, les mêmes mots dans les deux cas. Elle ne dit pas si le paiement a réussi. Option A du choix 1.',
    evt: { label: 'Le passager rouvre FIDJU', go: 'wave-lecture' } };
  p.etapes['payee-deja'] = { app: 'tel', ecran: 'p_payee', ref: 3, statut: 'PAYEE', titre: 'Course déjà payée', heure: '10:43', set: { modeFinal: 'wave', recuAcces: true, dejaPaye: true },
    note: '409 PAYMENT_ALREADY_COMPLETED, à l\'initiation ou au passage en espèces : l\'app relit la course et l\'affiche payée.' };
  p.etapes['accueil-a-payer'] = { app: 'tel', ecran: 'p_wave_accueil', ref: 1, statut: 'TERMINEE', titre: 'Accueil : une course à payer', heure: '10:45',
    note: 'Après « Retour à l\'accueil » ou à la réouverture : la course TERMINEE reste ouverte et empêche une nouvelle commande (ADR 0071, décision 1).' };
  p.etapes['especes-attente'].hl = 'Sans réseau : le passager paie au chauffeur. Rien n\'est mis en file sur le téléphone du passager (choix 3 de la proposition 77).';
})();
