/* FIDJU — prototype : parcours 9, actions gardées sur un téléphone (issue #783, L1-DRV-01, partie 1, maquette).
   Hors des sept parcours clés : il s'ajoute après le parcours 8, sans toucher aux autres. Propositions et choix ouverts : proposition 68 du README de design. */
(function () {
  var H = '10:24';
  function e(ecran, titre, note, plus) {
    var o = { app: 'bo', ecran: ecran, titre: titre, heure: H, note: note }, k;
    for (k in plus) o[k] = plus[k];
    return o;
  }
  /* Entrée dans un état de sécurité : la ligne du bandeau repart non traitée, volet fermé */
  var BANDEAU_NEUF = { sgAck: null, saVolet: null };
  var ETATS = [
    { label: 'Deux alertes, dont des actions supprimées', go: 'ag-supprimees' },
    { label: 'Actions supprimées, plus rien de gardé', go: 'ag-supprimees-rien' },
    { label: 'Une alerte de sécurité gardée, mise en avant', go: 'ag-securite', set: BANDEAU_NEUF },
    { label: 'Une alerte de sécurité supprimée à 72 h', go: 'ag-securite-supprimee', set: BANDEAU_NEUF },
    { label: 'Seule action gardée : une alerte de sécurité', go: 'ag-seule', set: BANDEAU_NEUF },
    { label: 'Seules actions gardées : deux alertes de sécurité', go: 'ag-seules', set: BANDEAU_NEUF },
    { label: 'Seule alerte de sécurité gardée, échéance dépassée', go: 'ag-seule-depassee', set: BANDEAU_NEUF, erreur: true },
    { label: 'Seule suppression : une alerte de sécurité, plus rien de gardé', go: 'ag-perdue-seule', set: BANDEAU_NEUF },
    { label: 'Seule suppression : une alerte de sécurité, d’autres actions gardées', go: 'ag-perdue-autres', set: BANDEAU_NEUF },
    { label: 'Échéance de 72 h dépassée, sans nouveau signalement', go: 'ag-depassee', erreur: true },
    { label: 'Téléphone associé à aucun véhicule', go: 'ag-sans-vehicule' },
    { label: 'Aucune alerte', go: 'ag-vide' },
    { label: 'Chargement', go: 'ag-chargement' },
    { label: 'Lecture des alertes en échec', go: 'ag-erreur', erreur: true },
    { label: 'Relecture en échec (réseau)', go: 'ag-relecture', erreur: true },
    { label: 'Rôle opérateur : aucun panneau', go: 'ag-operateur' },
    { label: 'Rôle administrateur : aucun panneau', go: 'ag-admin' }
  ];
  window.PARCOURS.push({
    id: 'p9', num: 9, titre: 'Actions gardées sur un téléphone', acteur: 'Gestionnaire de flotte', appareils: ['bo'],
    resume: 'La session d’un chauffeur a expiré et son téléphone garde des actions. Le gestionnaire de flotte le voit sur « Flotte en direct » : les nombres changent, l’alerte se ferme d’elle-même quand tout est parti, ou demande un accusé de réception après une suppression à 72 heures.',
    erreurs: ['Actions supprimées à 72 heures', 'Échéance dépassée sans signalement', 'Alerte changée pendant la saisie', 'Accusé non confirmé', 'Lecture ou relecture en échec', 'Autres rôles : rien'],
    /* Heure portée par la ligne du bandeau à sa prise en charge (« maintenant » est 10:24 à ce parcours) */
    init: function () { return { sgHeure: '10:26' }; },
    chemin: ['ag-flotte', 'ag-nombres', 'ag-supprimees', 'ag-volet-acc', 'ag-accusee', 'ag-nouvelle'],
    etapes: {
      'ag-flotte': e('ag_flotte', 'Flotte en direct : une alerte ouverte', 'Panneau en tête de la colonne de droite, pour le gestionnaire de flotte seul : chauffeur, véhicule, nombre d’actions gardées par type, heure de la plus ancienne et échéance à 72 heures. Aucun montant, course, motif, donnée du passager ni position. Rien n’a été supprimé : « Prendre en charge » est facultatif, l’alerte se ferme d’elle-même.',
        { evt: { label: 'Le téléphone envoie un nouveau signalement', go: 'ag-nombres' },
          variantes: [{ label: 'Tout est parti : le téléphone ne garde plus rien', go: 'ag-close-auto' }].concat(ETATS) }),
      'ag-nombres': e('ag_nombres', 'Les nombres changent', 'Message ALERT_UPDATED : les nombres par type sont remplacés sur la même carte ; l’heure de la plus ancienne et l’échéance ne changent pas. Aucune nouvelle carte.',
        { evt: { label: 'Plus tard : une autre alerte, avec des actions supprimées à 72 heures', go: 'ag-supprimees' }, variantes: [{ label: 'Tout est parti', go: 'ag-close-auto' }] }),
      'ag-supprimees': e('ag_supprimees', 'Actions supprimées à 72 heures', 'La carte dit les actions supprimées, à part de celles encore gardées, et demande l’accusé de réception (bouton noir). L’alerte de Modou DÉMO, sans suppression, reste en dessous.',
        { variantes: ETATS }),
      'ag-volet-acc': e('ag_volet_acc', 'Volet : accuser réception', 'Volet commun du back-office (460 px). Il rappelle les nombres supprimés et gardés, et dit ce que fait l’accusé selon le cas. Commentaire facultatif, mêmes consignes que les autres alertes.',
        { variantes: [{ label: 'Alerte déjà accusée depuis un autre poste', go: 'ag-volet-perime', erreur: true }, { label: 'Réponse du serveur non reçue', go: 'ag-volet-incertain', erreur: true }] }),
      'ag-accusee': e('ag_accusee', 'Réception accusée, des actions restent gardées', 'ACKNOWLEDGED : la carte reste, avec l’heure et le rôle de l’auteur, jamais son nom. Elle se fermera quand le téléphone ne gardera plus rien.',
        { evt: { label: 'Le 28/12 : le téléphone supprime d’autres actions à 72 heures', go: 'ag-nouvelle' }, variantes: [{ label: 'Le téléphone ne garde plus rien', go: 'ag-close-auto-2' }] }),
      'ag-nouvelle': e('ag_nouvelle', 'Nouvelle alerte après une suppression nouvelle', 'Le 28/12 à 10:24, après l’échéance du 28/12 à 08:05. La carte accusée est close (RESOLVED) et une nouvelle alerte « Réception à accuser » la remplace : elle porte les seules suppressions nouvelles et les actions encore gardées.', {}),
      'ag-securite': e('ag_securite', 'Alerte de sécurité gardée, mise en avant', 'L’entrée SAFETY_ALERT quitte la liste des types et passe en tête de la carte, en bloc rouge. Le gestionnaire reçoit aussi l’alerte HELD_SAFETY_ALERT : sa ligne est dans les alertes de sécurité, en haut, et se prend en charge ici aussi, dans le volet du parcours 6. Deux accusés distincts (proposition 69).', {}),
      'ag-securite-supprimee': e('ag_securite_supprimee', 'Alerte de sécurité supprimée à 72 heures', 'La suppression d’une alerte de sécurité est mise en avant à part. La ligne du bandeau, « Supprimée sur le téléphone », attend son propre accusé (proposition 69).', {}),
      'ag-seule': e('ag_seule', 'Seule une alerte de sécurité est gardée', 'La liste des types serait vide : ni « Encore gardées sur le téléphone », ni liste. Le bloc rouge porte le nombre, les dates suivent, la consigne est au singulier (proposition 70).', {}),
      'ag-volet-seule': e('ag_volet_seule', 'Volet : prendre en charge (alerte de sécurité seule)', 'Volet de la proposition 68, inchangé.', {}),
      'ag-seule-prise': e('ag_seule_prise', 'Alerte de sécurité seule, carte prise en charge', 'ACKNOWLEDGED : la carte reste. La ligne du bandeau garde son propre geste.', {}),
      'ag-seules': e('ag_seules', 'Seules des alertes de sécurité sont gardées', 'Deux alertes de sécurité : même carte, consigne au pluriel (proposition 70).', {}),
      'ag-seule-depassee': e('ag_seule_depassee', 'Alerte de sécurité seule, échéance dépassée', 'Le texte vise l’alerte et non « ces actions » (proposition 70).', {}),
      'ag-perdue-seule': e('ag_perdue_seule', 'Seule une alerte de sécurité a été supprimée', 'Pas de bloc « Actions supprimées à 72 h » à liste vide : le bloc rouge dit ce qui s’est passé, « Accuser réception » le suit (proposition 70).', {}),
      'ag-volet-perdue-seule': e('ag_volet_perdue_seule', 'Volet : accuser la suppression', 'Volet de la proposition 68, inchangé. Plus rien n’est gardé : l’accusé ferme l’alerte.', {}),
      'ag-close-perdue-seule': e('ag_close_perdue_seule', 'Alerte close par l’accusé', 'La carte disparaît. La ligne du bandeau attend toujours son propre accusé.', {}),
      'ag-perdue-autres': e('ag_perdue_autres', 'Alerte de sécurité supprimée, d’autres actions gardées', 'Le bloc rouge porte seul la suppression ; la liste des actions encore gardées reste.', {}),
      'ag-securite-prise': e('ag_securite_prise', 'Actions gardées prises en charge (alerte de sécurité)', 'La carte du panneau passe à ACKNOWLEDGED, avec l’heure et le rôle. La ligne du bandeau ne change pas : elle a son propre geste (proposition 69).', {}),
      'ag-securite-accusee': e('ag_securite_accusee', 'Suppression accusée (alerte de sécurité)', 'La carte du panneau passe à « Réception accusée » ; des actions restent gardées, elle reste. La ligne « Supprimée sur le téléphone » du bandeau attend toujours son accusé, ou l’a déjà reçu à part (proposition 69).', {}),
      'ag-volet-secu': e('ag_volet_secu', 'Volet : prendre en charge les actions gardées', 'Volet de la proposition 68, inchangé : la ligne « Alerte de sécurité » reste dans le récapitulatif.', {}),
      'ag-volet-secu-acc': e('ag_volet_secu_acc', 'Volet : accuser réception des actions supprimées', 'Volet de la proposition 68, inchangé.', {}),
      'ag-volet-pec': e('ag_volet_pec', 'Volet : prendre en charge (rien de supprimé)', 'Même volet, sans suppression : la prise en charge ne ferme pas l’alerte.', {}),
      'ag-volet-pec-2': e('ag_volet_pec_2', 'Volet : prendre en charge', 'Même volet, après le signalement suivant.', {}),
      'ag-prise': e('ag_prise', 'Prise en charge, sans suppression', 'ACKNOWLEDGED : la carte reste jusqu’à sa fermeture automatique.', { evt: { label: 'Le téléphone ne garde plus rien', go: 'ag-close-auto' } }),
      'ag-close-auto': e('ag_close_auto', 'Alerte close d’elle-même', 'RESOLVED sans suppression : la carte disparaît. Une ligne dit pourquoi (choix 4, proposition 68).', {}),
      'ag-close-auto-2': e('ag_close_apres_accuse', 'Alerte accusée, puis close', 'Accusée et plus rien de gardé : RESOLVED, la carte de Pape DÉMO disparaît, celle de Modou DÉMO reste.', {}),
      'ag-supprimees-rien': e('ag_supprimees_rien', 'Actions supprimées, plus rien de gardé', 'L’alerte reste ouverte jusqu’à l’accusé de réception, qui la ferme.', {}),
      'ag-volet-rien': e('ag_volet_rien', 'Volet : l’accusé ferme l’alerte', 'Plus rien n’est gardé : l’accusé passe directement l’alerte à RESOLVED.', {}),
      'ag-close-acc': e('ag_close_acc', 'Alerte close par l’accusé', 'La carte disparaît, avec une ligne de confirmation.', {}),
      'ag-volet-incertain': e('ag_volet_incertain', 'Accusé non confirmé', 'Message existant du volet commun : un nouvel essai n’enregistre pas deux fois.', {}),
      'ag-volet-perime': e('ag_volet_perime', 'Alerte changée pendant la saisie', 'Message existant du volet commun : l’alerte n’est plus à traiter, la saisie n’est pas enregistrée. Derrière, la liste relue la montre accusée.', {}),
      'ag-volet-neuve': e('ag_volet_neuve', 'Volet : accuser la nouvelle alerte', 'Seules les suppressions nouvelles sont à accuser.', {}),
      'ag-accusee-2': e('ag_accusee_2', 'Nouvelle alerte accusée', 'ACKNOWLEDGED, des actions restent gardées.', {}),
      'ag-depassee': e('ag_depassee', 'Échéance dépassée, sans nouveau signalement', 'Le téléphone est éteint ou sans réseau : l’écran ne dit pas que les actions sont supprimées, seulement que l’échéance est passée (choix 3).', {}),
      'ag-sans-vehicule': e('ag_sans_vehicule', 'Téléphone sans véhicule', 'Contrat : l’alerte peut ne porter aucun véhicule (téléphone dissocié).', {}),
      'ag-vide': e('ag_vide', 'Aucune alerte', 'Le panneau reste, comme les autres panneaux d’alertes.', {}),
      'ag-chargement': e('ag_chargement', 'Chargement', 'Première lecture de la liste.', {}),
      'ag-erreur': e('ag_erreur', 'Lecture en échec', 'Aucune donnée affichée ; « Réessayer » relit.', {}),
      'ag-relecture': e('ag_relecture', 'Relecture en échec', 'La liste reste, avec l’avertissement que les autres panneaux portent déjà.', {}),
      'ag-operateur': e('ag_operateur', 'Rôle opérateur', 'L’opérateur ne voit ni le panneau ni un message à sa place (contrat : ces alertes ne lui sont pas servies).', {}),
      'ag-admin': e('ag_admin', 'Rôle administrateur', 'Même chose pour l’administrateur.', {})
    }
  });
})();
