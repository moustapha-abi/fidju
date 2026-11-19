# 0063 — Arbitrages du 19 novembre : alerte de sortie de zone, attribution sans paramètres, refus 403 du back-office, estimation et repères sans compte, anonymisation à 12 mois, lecture du motif d'écart

- Statut : acceptée
- Date : 19 novembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 19 novembre 2026, 16 h 12 (heure de Dakar), dans la conversation de travail avec l'agent `product-owner`, à une liste de choix présentés chacun avec une recommandation de l'agent `product-owner` : « tout recommandé ». Chaque choix portait une recommandation ; la réponse retient donc, pour chacun, l'option recommandée. Les décisions ci-dessous sont celles qui ont été publiées le 19 novembre 2026 dans le dernier commentaire de chaque issue ou pull request concernée (#357, #358, #337, #323, #322, #199).
- Complète : ADR 0039 (point 2 : course en `RECHERCHE` avant L1-DSP-01), ADR 0048 (trace d'accès aux encaissements et aux motifs d'écart), ADR 0061 (décisions 5, 8 et 9 : positions d'un service ouvert, anonymisation à 12 mois, séjour des courses impayées). Précise aussi, sans les remplacer, ADR 0011 (géofence), ADR 0046 (motif d'écart) et ADR 0057 (français seul). Aucune ADR existante n'est modifiée ni remplacée.
- Numérotation : 0063 était libre sur `main` et sur les branches distantes le 19 novembre 2026 (dernière ADR : 0062).
- Issues et pull requests : #111 et PR #357 (L1-TRK-03), #358 (L1-DSP-01), #337 (refus 403 du back-office), #323 (estimation et repères sans compte), #322 et PR #333 (anonymisation), #199 (L1-PAY-01, réserve R1).

## Contexte

Six sujets attendaient un arbitrage du titulaire : une pull request de l'alerte de sortie de zone, une pull request d'attribution automatique, un point d'ergonomie du back-office, quatre questions de contrat sur l'estimation sans compte, sept questions sur l'anonymisation des courses, et une réserve de la conformité sur la lecture du motif d'écart. Chaque choix a été présenté avec une recommandation. La réponse unique « tout recommandé » les tranche tous dans le sens de la recommandation. Chaque décision est reprise ici telle que publiée le 19 novembre 2026 ; la lecture que l'agent `product-owner` en fait quand le texte de la réponse ne suffit pas est signalée comme telle.

## Décision

### A. Alerte de sortie de zone (L1-TRK-03, PR #357, issue #111)

1. **Le premier point d'un service, hors zone, vaut sortie** (choix A). Une alerte `OUT_OF_ZONE` part dès ce point. Le fait doit figurer dans la note d'information des chauffeurs.
2. **Une seule alerte `OUT_OF_ZONE` est ouverte par service tant qu'elle n'est pas accusée.** Aucune nouvelle alerte n'est créée pour ce service tant que la précédente est ouverte. Cela couvre le bruit le long de la limite de la zone et aussi un lot de positions renvoyé après une coupure réseau.
3. **Aucune zone tracée : aucune alerte** (confirmé).
4. **La fermeture reste l'accusé de réception** (`acknowledgeAlert`) : aucune fermeture automatique.

Options écartées : ne pas compter le premier point d'un service comme une sortie ; une alerte par franchissement de limite (bruit) ; une fermeture automatique de l'alerte au retour dans la zone.

Lecture de l'agent `product-owner` : la règle « une alerte ouverte par service » ne vise que `OUT_OF_ZONE`. La question ouverte de L1-TRK-03 sur les déplacements successifs hors service (`OFF_DUTY_MOVEMENT`) n'est pas tranchée par cette décision.

### B. Attribution automatique sans paramètres saisis (L1-DSP-01, PR #358, ADR 0039 point 2)

5. **Tant que les paramètres d'attribution (rayon, délai, nombre de tentatives) n'ont jamais été saisis, la course bascule aussitôt chez l'opérateur**, comme aujourd'hui, jusqu'à la première saisie (choix A). Aucune course n'est invisible de l'opérateur. Une fois les paramètres saisis, la règle « faute de candidat » de L1-DSP-01 s'applique.

Option écartée : laisser la course en `RECHERCHE` jusqu'à la saisie des paramètres.

Cette décision étend à L1-DSP-01 le principe de l'ADR 0039, point 2 (bascule immédiate tant que l'attribution automatique n'est pas livrée), au cas où elle est livrée mais non paramétrée.

### C. Back-office : refus 403 (issue #337)

6. **Après un refus 403, le back-office propose un bouton « Retour à l'accueil »** (choix A, point 2 de l'issue). Les autres points de #337 (contrôle par volet ou commun, libellé du 401) restent à traiter par l'équipe.

### D. Estimation et repères sans compte (issue #323, contrat 3.9.0, questions 51 à 54)

7. **Question 51 : valeurs de la limite de débit.** L'équipe (`backend`, `devops`, `conformite`) propose des valeurs chiffrées, soumises au titulaire avec la pull request `backend`. Aucune valeur n'est fixée par la présente ADR.
8. **Question 52 : `searchPlaces` reste réservée aux comptes.** Sans compte, le visiteur choisit un repère (liste des repères) ou pose l'épingle.
9. **Question 53 : un code promotionnel est refusé sans compte.** Le moment où l'app propose le champ est à voir avec `design`. (L1-PRC-02 est reportée après le 22 décembre, décision D2 de l'ADR 0052 : cette décision n'a pas d'effet sur le code avant cette date.)
10. **Question 54 : l'estimation anonyme n'est pas reprise à la commande** (choix A). Rien n'est gardé des visiteurs ; à la commande, le prix est recalculé pour le compte connecté.

Options écartées : `searchPlaces` ouverte sans compte ; reprise de l'estimation anonyme à la commande ; conservation d'une trace des estimations de visiteurs.

### E. Anonymisation des courses à 12 mois (issue #322, PR #333, questions 1 à 7)

Cette section précise la décision 8 de l'ADR 0061 (anonymisation à 12 mois, qui n'existe pas encore dans le cœur).

11. **Question 1, point de départ des 12 mois : la création de la course** (choix B).
12. **Question 2, départ et arrivée : suppression** (choix A). Le contrat d'API change : `Ride.pickup` devient facultatif ou absent après anonymisation, à porter par l'architecte.
13. **Question 3, statistiques de lieu sur les courses anonymisées : aucune au lot 1** (choix A).
14. **Question 4, champ `Ride.anonymizedAt` dans l'API : ajouté** (choix A).
15. **Question 5, motif d'annulation : effacé** (choix B). Le contrat change déjà pour la question 2.
16. **Question 6, courses non terminées depuis plus de 12 mois : anonymisées** (choix A).
17. **Question 7, conservation de la course anonymisée : la durée légale de conservation des pièces comptables, puis suppression** (choix A). Cette durée est à faire préciser par un juriste ; elle est un paramètre, sans valeur fixée dans le code.

Options écartées : départ au lieu de la fin de course ; arrondi du départ et de l'arrivée au quartier ; statistiques de lieu agrégées ; champ `anonymizedAt` seulement interne ; motif d'annulation gardé ; courses non terminées laissées telles quelles ; conservation sans limite de la course anonymisée. Le détail de chaque option est dans la pull request #333 et l'issue #322.

### F. Lecture du motif d'écart hors de la vue de caisse (L1-PAY-01, issue #199, réserve R1, ADR 0048)

18. **La trace d'accès en table est étendue aux lectures du motif d'écart hors de la vue de caisse** (choix A) : le détail d'une course et les routes du gestionnaire et de l'administrateur qui rendent le motif, comme pour la vue de caisse (ADR 0046 et 0048). Les règles de l'ADR 0048 (Q42 : lecture refusée en 5xx si la trace ne s'écrit pas ; Q43 : une ligne de trace par lecture réussie) et la durée de conservation de 3 mois de l'ADR 0046 s'appliquent à ces lectures. La trace ne recopie jamais le motif.

Option écartée : trace limitée à la vue de caisse.

Lecture de l'agent `product-owner` : « comme pour la vue de caisse » est lu comme reprenant les règles de l'ADR 0048 (Q42, Q43) et la conservation de 3 mois. À corriger par le titulaire si elle est fausse.

## Ce que cette ADR ne décide pas

- Les valeurs de la limite de débit des routes ouvertes (question 51) : proposées par l'équipe, soumises au titulaire.
- La durée légale de conservation de la course anonymisée (décision 17) : à faire préciser par un juriste.
- Le moment où l'app propose le champ du code promotionnel à un visiteur (décision 9) : avec `design`.
- Les déplacements successifs hors service (`OFF_DUTY_MOVEMENT`) de L1-TRK-03.
- Le traitement du motif d'écart saisi à l'encaissement (`Payment.discrepancyReason`) à l'anonymisation : voir « Contradictions relevées ».

## Ce qui reste ouvert

- Valeurs de la limite de débit (question 51) : proposition de l'équipe, décision du titulaire avec la pull request `backend`.
- Durée légale des pièces comptables (décision 17) : avis d'un juriste.
- Anonymisation à 12 mois : toujours absente du cœur ; elle reste une condition avant toute donnée réelle (ADR 0061, décision 8). La contrainte `rides_operator_ck` (migration V11) doit être levée par la même livraison.

## Conséquences

### Par agent

- **Agent `architecte`**
  - Anonymisation (décisions 11 à 17) : ajouter `Ride.anonymizedAt` (date d'anonymisation, absente tant que la course n'est pas anonymisée) ; `Ride.pickup` devient facultatif ou absent après anonymisation, avec la forme retenue dite dans la description de `Ride` ; le motif d'annulation est absent après anonymisation ; l'arrivée est supprimée de la même façon. Dire pour `listRides`, `getRide` et `listUnpaidRides` ce que rend une course anonymisée. Décrire le déclencheur (12 mois après la création, toutes courses confondues, y compris non terminées) et la suppression à l'échéance légale (paramètre). Nouvelle version du contrat.
  - Alerte `OUT_OF_ZONE` (décisions 1 et 2) : dire dans la description de l'alerte (table des types, `AlertType`) qu'une seule alerte de ce type est ouverte par service tant qu'elle n'est pas accusée, que le premier point d'un service hors zone la déclenche, et qu'aucune zone tracée n'en produit.
  - Estimation sans compte (décisions 7 à 10) : le contrat 3.9.0 dit que `searchPlaces` reste réservée aux comptes (`x-roles` inchangé), que le code promotionnel est refusé sans compte, que l'estimation anonyme ne laisse aucune trace et n'est pas reprise à la commande, avec la limite de débit (valeurs : question 51).
  - Trace des lectures (décision 18) : dire quelles routes rendent `Payment.discrepancyReason` hors de `listCashHandoverPayments` (détail d'une course, routes du gestionnaire et de l'administrateur) et que chacune est tracée ; modèle de la table de trace étendu en conséquence (identifiants seuls, jamais le motif).
- **Agent `backend`**
  - Alerte `OUT_OF_ZONE` (PR #357) : le premier point d'un service hors zone crée l'alerte ; pas de nouvelle alerte pour un service tant qu'une alerte `OUT_OF_ZONE` ouverte existe (bruit à la limite, lot renvoyé après coupure) ; aucune alerte sans zone tracée ; fermeture par `acknowledgeAlert` seulement. Correction de la pull request avec test de chaque cas ; ensuite `@codex review` et complément de conformité.
  - Attribution (décision 5, PR #358) : paramètres jamais saisis, bascule immédiate en `DISPATCH_OPERATEUR` ; test du cas ; la partie 4 (classement et propositions) peut avancer.
  - Estimation (décisions 7 à 10) : routes ouvertes avec limite de débit (valeurs soumises au titulaire), sans identifiant d'appelant, sans trace ; refus du code promotionnel sans compte.
  - Anonymisation (décisions 11 à 17) : tâche planifiée à 12 mois après la création ; suppression de départ, arrivée et motif d'annulation ; renseignement de `anonymizedAt` ; courses non terminées incluses ; fin de la contrainte `rides_operator_ck` ; suppression à l'échéance légale (paramètre) ; tests avec horloge simulée aux bornes.
  - Trace (décision 18) : écriture de la trace à chaque lecture du motif hors de la vue de caisse ; lecture refusée en 5xx si la trace ne s'écrit pas (ADR 0048, Q42) ; une ligne par lecture (Q43) ; purge à 3 mois ; avis de la conformité.
- **Agent `backoffice`**
  - Décision 6 : bouton « Retour à l'accueil » sur l'écran de refus 403.
  - Alerte `OUT_OF_ZONE` : une seule alerte ouverte par service s'affiche ; l'accusé de réception la ferme.
  - Courses anonymisées : le détail d'une course affiche l'absence de départ, d'arrivée et de motif d'annulation sans erreur ; aucune statistique de lieu (décision 13).
- **Agent `mobile`**
  - Estimation sans compte (décisions 8 à 10) : sans compte, repère ou épingle seulement (pas de recherche de lieu) ; champ du code promotionnel absent ou refusé sans compte ; à la connexion depuis « Commander » (ADR 0061, décision 3), le prix est recalculé pour le compte connecté, l'estimation anonyme n'est pas reprise. L'app gère une course sans départ ni arrivée dans l'historique.
  - Le message de refus de l'estimation sans compte est en français ; libellés dans le fichier de traduction.
- **Agent `design`** : moment et forme du champ du code promotionnel pour un visiteur (décision 9) ; écran de refus 403 avec « Retour à l'accueil » (décision 6).
- **Agent `conformite`**
  - Note d'information des chauffeurs (`docs/conformite/information-chauffeurs.md`) : annoncer que le premier point d'un service, s'il est hors zone, déclenche une alerte (décision 1), avec la mention de l'alerte unique par service.
  - Registre des traitements et dossier CDP : anonymisation à 12 mois après la création, suppression de départ, arrivée et motif d'annulation, pas de statistique de lieu, conservation de la course anonymisée selon la durée légale des pièces comptables (décisions 11 à 17), avec l'avis du juriste ; trace d'accès étendue aux lectures du motif d'écart (décision 18) ; estimation anonyme sans donnée conservée (décision 10) ; alignement avec la politique de confidentialité (ADR 0061, décision 8).
  - Avis sur la limite de débit proposée (question 51) et sur la trace des lectures (décision 18).
- **Agent `devops`** : limite de débit des routes ouvertes au niveau du proxy ou du cœur, selon les valeurs retenues (question 51) ; tâche d'anonymisation planifiée surveillée (échec journalisé et alerté) ; restauration de sauvegarde : les anonymisations intervenues depuis la sauvegarde sont rejouées, comme les suppressions de comptes (L1-ACC-03).
- **Agent `qa`** : scénarios pour les décisions 1 à 5, 8 à 10, 12, 16 et 18.
- **Agent `product-owner`** : stories de `docs/backlog/lot-1.md` mises à jour par la même pull request (L1-TRK-03, L1-DSP-01, L1-PAY-01, L1-DRV-02, L1-ACC-02, L1-ACC-01, L1-RID-01, L1-PRC-02, L1-PAY-02) ; aucune story d'anonymisation n'existe dans le backlog : une story est à proposer au titulaire (issue `decision-po`).

## Contradictions relevées pendant la rédaction

1. Le contrat sur `main` est en version 3.11.0 (`info.version`) ; les questions 51 à 54 de #323 parlent de « contrat 3.9.0 ». Lecture retenue : 3.9.0 est la version visée par #323 au moment de la question ; la numérotation de la prochaine version revient à l'architecte.
2. Décision 18 : « routes du gestionnaire et de l'administrateur » et « détail d'une course ». Or `ADMIN` est absent de `getRide`, voulu (ADR 0048, point 4, ADR 0046) : le motif d'écart n'est rendu à l'administrateur que sur les routes de caisse. La trace ne couvre que les routes qui rendent le motif ; à confirmer par l'architecte. Le chauffeur auteur lit son propre motif : la décision ne parle que du gestionnaire et de l'administrateur, aucune trace n'est donc prévue pour le chauffeur auteur (lecture à confirmer).
3. Décision 15 (motif d'annulation effacé) : aucune décision ne vise le motif d'écart saisi à l'encaissement (`Payment.discrepancyReason`, texte libre de 500 caractères au plus, rattaché à la pièce comptable). Il est conservé avec les pièces comptables (L1-ACC-03) ; s'il doit être effacé à 12 mois, c'est une décision à prendre.
4. Décision 16 et ADR 0061, décisions 7 et 9 : une course `TERMINEE` jamais payée reste dans l'historique et passe à l'anonymisation à 12 mois après sa création, alors que la liste « Courses non payées » la retire à 90 jours. Pas de conflit de durées (90 jours < 12 mois) ; mais « non terminées » (décision 16) est lu comme toute course qui n'est ni `PAYEE` ni `ANNULEE`, `TERMINEE` impayée comprise : à confirmer.
5. L1-TRK-03 dit « en dehors des heures d'ouverture, aucune position n'est reçue » ; l'ADR 0061 (point 5) fait envoyer les positions d'un service ouvert à toute heure. L'alerte `OUT_OF_ZONE` vise un service ouvert : elle peut donc partir en dehors des heures d'ouverture. La phrase de la story ne vise que le hors service ; elle est précisée dans la story.
6. Le contrat garde `searchPlaces` avec un géocodeur auto-hébergé (« repères locaux et géocodeur »), alors que la décision D6 du 8 novembre 2026 (L1-RID-01) exclut le géocodeur au lot 1. Sans effet sur la décision 8 ; à signaler à l'architecte.
