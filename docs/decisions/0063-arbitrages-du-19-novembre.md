# 0063 — Arbitrages du 19 novembre : alerte de sortie de zone, attribution sans paramètres, refus 403 du back-office, estimation et repères sans compte, anonymisation à 12 mois, lecture du motif d'écart

- Statut : acceptée
- Date : 19 novembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 19 novembre 2026, 16 h 12 (heure de Dakar), dans la conversation de travail avec l'agent `product-owner`, à une liste de choix présentés chacun avec une recommandation de l'agent `product-owner` : « tout recommandé ». Chaque choix portait une recommandation ; la réponse retient donc, pour chacun, l'option recommandée. Les décisions 1 à 18 ci-dessous sont celles qui ont été publiées le 19 novembre 2026 dans le dernier commentaire de chaque issue ou pull request concernée (#357, #358, #337, #323, #322, #199).
  - Réponses complémentaires du même jour, après 16 h 12 (heure exacte non relevée), dans la conversation de travail, chacune à un choix entre deux options (décisions 19 et 20) : « Garder le texte avec les pièces comptables » (l'option écartée, « Effacer le texte, garder le montant », portait la mention « Recommandé » et la recommandation de la conformité : cette réponse n'est donc pas celle de la recommandation) ; « Oui, au lot 1 (Recommandé) ».
- Complète : ADR 0039 (point 2 : course en `RECHERCHE` avant L1-DSP-01), ADR 0048 (trace d'accès aux encaissements et aux motifs d'écart), ADR 0061 (décisions 5, 8 et 9 : positions d'un service ouvert, anonymisation à 12 mois, séjour des courses impayées). Précise aussi, sans les remplacer, ADR 0046 (motif d'écart), ADR 0057 (français seul), et s'appuie sur ADR 0022 (purge des positions) et ADR 0035 (purge des estimations) comme conditions préalables de l'anonymisation. La géofence relève de L1-TRK-03 (ADR 0052, D2), non de l'ADR 0011, qui porte sur les positions hors service. Aucune ADR existante n'est modifiée ni remplacée.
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

Options écartées : ne pas compter le premier point d'un service comme une sortie ; une alerte par franchissement de limite (bruit) ; une fermeture automatique de l'alerte au retour dans la zone ; un filtre de précision sur la position (question 2 de #357), proposé et non retenu.

Précisions de rédaction : une nouvelle alerte n'est créée qu'à une nouvelle sortie après l'accusé (un point dans la zone, puis un point hors zone), jamais pour les points suivants d'une même excursion ; l'alerte ouverte n'est pas complétée par les points suivants et ne garde que le premier point de sortie (minimisation).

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
10. **Question 54 : l'estimation anonyme n'est pas reprise à la commande** (choix A). Le cœur n'enregistre ni l'estimation anonyme, ni ses points, ni l'adresse IP ; l'adresse IP ne figure que dans le compteur en mémoire de la limite de débit et dans le journal d'accès du frontal (registre, T9). À la commande, le prix est recalculé pour le compte connecté.

Options écartées : `searchPlaces` ouverte sans compte ; reprise de l'estimation anonyme à la commande ; conservation d'une trace des estimations de visiteurs par le cœur.

### E. Anonymisation des courses à 12 mois (issue #322, PR #333, questions 1 à 7)

Cette section précise la décision 8 de l'ADR 0061 (anonymisation à 12 mois, qui n'existe pas encore dans le cœur). Elle tranche les questions de la section 8 du modèle `docs/conception/anonymisation-courses.md`, dont le §3.1 donne le périmètre complet effacé.

11. **Question 1, point de départ des 12 mois : la création de la course** (choix B).
12. **Question 2, départ et arrivée : suppression** (choix A). Le contrat d'API change : `Ride.pickup` devient facultatif ou absent après anonymisation, à porter par l'architecte.
13. **Question 3, statistiques de lieu sur les courses anonymisées : aucune au lot 1** (choix A).
14. **Question 4, champ `Ride.anonymizedAt` dans l'API : ajouté** (choix A).
15. **Question 5, motif d'annulation : effacé** (choix B). Le contrat change déjà pour la question 2.
16. **Question 6, courses non terminées depuis plus de 12 mois : anonymisées** (choix A).
17. **Question 7, conservation de la course anonymisée : la durée légale de conservation des pièces comptables, puis suppression** (choix A). Cette durée est à faire préciser par un juriste ; elle est un paramètre, sans valeur fixée dans le code.

**Périmètre effacé** (modèle `anonymisation-courses.md`, §3.1) : nom, numéro et langue du client (`customer_name`, `customer_phone`, `customer_language`), indication pour le chauffeur (`driver_note`), libellés et repères de départ et d'arrivée, départ, arrivée, motif d'annulation. **La course anonymisée reste pseudonymisée** : les identifiants du chauffeur, du compte passager et des auteurs d'annulation et de transition subsistent ; c'est donc une donnée personnelle jusqu'à sa suppression (décision 17). Cette anonymisation ne tient que si les positions liées sont purgées à 3 mois (ADR 0022) et les estimations (ADR 0035) : sinon les décisions 12 et 13 sont contournées (voir « Ce qui reste ouvert »).

Options écartées : départ au lieu de la fin de course ; arrondi du départ et de l'arrivée au quartier ; statistiques de lieu agrégées ; champ `anonymizedAt` seulement interne ; motif d'annulation gardé ; courses non terminées laissées telles quelles ; conservation sans limite de la course anonymisée. Le détail de chaque option est dans la pull request #333 et l'issue #322.

### F. Lecture du motif d'écart hors de la vue de caisse (L1-PAY-01, issue #199, réserve R1, ADR 0048)

18. **La trace d'accès en table est étendue aux lectures du motif d'écart hors de la vue de caisse** (choix A) : les routes `getPayment`, `listRidePayments` et `lastPayment` de `listUnpaidRides`, ouvertes au gestionnaire de flotte et à l'administrateur (contrat 3.11.0, `Payment.discrepancyReason`), comme pour la vue de caisse (ADR 0046 et 0048). `getRide` ne rend pas le motif d'écart : le point 4 de l'ADR 0048 (`ADMIN` absent de `getRide`) vise le motif d'annulation. Les règles de l'ADR 0048 (Q42 : lecture refusée en 5xx si la trace ne s'écrit pas ; Q43 : une ligne de trace par lecture réussie) et la durée de conservation de 3 mois de l'ADR 0046 s'appliquent à ces lectures. La trace ne recopie jamais le motif.

Option écartée : trace limitée à la vue de caisse.

Recommandation : l'option A (« on note aussi ces lectures ») a été formulée par l'agent `product-owner` dans la conversation de travail avec le titulaire, le 19 novembre 2026, avant sa réponse de 16 h 12. Elle ne figure ni dans #199 ni dans l'avis de conformité sur #330, qui présentaient A et B sans préférence ; la règle « tout recommandé » repose donc sur cette conversation.

La lecture du motif par le chauffeur auteur de l'encaissement n'est pas tracée : c'est sa propre donnée, ce que la conformité admet.

Lecture de l'agent `product-owner` : « comme pour la vue de caisse » est lu comme reprenant les règles de l'ADR 0048 (Q42, Q43) et la conservation de 3 mois. À corriger par le titulaire si elle est fausse.

### G. Motif d'écart, commentaire de remise et story d'anonymisation (réponses complémentaires du 19 novembre 2026)

19. **Le motif d'écart de caisse écrit par le chauffeur (`Payment.discrepancyReason`) et le commentaire de validation d'une remise de caisse (`cash_handovers.comment`) ne sont pas couverts par l'anonymisation.** Réponse : « Garder le texte avec les pièces comptables ». Ces textes sont conservés avec les pièces comptables jusqu'à la fin de la durée légale de conservation (à préciser par un juriste, décision 17), puis supprimés avec elles. Une remise de caisse appartient au service entier (une remise par `shift_id`, ADR 0012, migration V23) : elle, son commentaire de validation et son journal de validation ont leur propre échéance et ne sont supprimés qu'une fois la conservation de toutes les courses du service achevée (dernière échéance), non à celle de chaque course. **Risque accepté par le titulaire :** ces textes libres peuvent contenir un nom ou un numéro de client, et le garder au-delà de 12 mois. Option écartée : « Effacer le texte, garder le montant » (recommandation de la conformité : effacement à 12 mois après la création de la course, montant de l'écart et validation gardés, sous réserve de l'avis du juriste). Une consigne « N'écrivez ni le nom ni le numéro du client » est affichée dans les écrans de saisie de ces deux champs (app chauffeur et back-office) ; elle réduit le risque sans l'écarter.
20. **L'anonymisation des courses à 12 mois fait l'objet d'une story du lot 1.** Réponse : « Oui, au lot 1 (Recommandé) ». La story est L1-RID-05 dans `docs/backlog/lot-1.md` (critères tirés de `docs/conception/anonymisation-courses.md` et des décisions 11 à 17). Elle est livrée avant toute donnée réelle (ADR 0061, décision 8), avec les deux purges préalables. Renvoi : issue #322.

## Ce que cette ADR ne décide pas

- Les valeurs de la limite de débit des routes ouvertes (question 51) : proposées par l'équipe, soumises au titulaire.
- La durée légale de conservation de la course anonymisée (décision 17) : à faire préciser par un juriste.
- Le moment où l'app propose le champ du code promotionnel à un visiteur (décision 9) : avec `design`.
- Les déplacements successifs hors service (`OFF_DUTY_MOVEMENT`) de L1-TRK-03.

## Ce qui reste ouvert

- Valeurs de la limite de débit (question 51) : proposition de l'équipe, décision du titulaire avec la pull request `backend`.
- Durée légale des pièces comptables (décision 17) : avis d'un juriste. Elle borne aussi la conservation du motif d'écart et du commentaire de remise (décision 19).
- Anonymisation à 12 mois : toujours absente du cœur ; elle reste une condition avant toute donnée réelle (ADR 0061, décision 8). La contrainte `rides_operator_ck` (migration V11) doit être levée par la même livraison.
- **Conditions préalables de l'anonymisation** (modèle `anonymisation-courses.md`, §5.7), sans lesquelles les décisions 12 et 13 sont contournées : purge des positions à 3 mois (ADR 0022) et purge des estimations (ADR 0035). Conditions avant toute donnée réelle.

## Conséquences

### Par agent

- **Agent `architecte`**
  - Anonymisation (décisions 11 à 17) : ajouter `Ride.anonymizedAt` (date d'anonymisation, absente tant que la course n'est pas anonymisée) ; `Ride.pickup` devient facultatif ou absent après anonymisation, avec la forme retenue dite dans la description de `Ride` ; le motif d'annulation est absent après anonymisation ; l'arrivée est supprimée de la même façon. Dire pour `listRides`, `getRide` et `listUnpaidRides` ce que rend une course anonymisée. Décrire le déclencheur (12 mois après la création, toutes courses confondues, y compris non terminées) et la suppression à l'échéance légale (paramètre). Nouvelle version du contrat.
  - Alerte `OUT_OF_ZONE` (décisions 1 et 2) : dire dans la description de l'alerte (table des types, `AlertType`) qu'une seule alerte de ce type est ouverte par service tant qu'elle n'est pas accusée, que le premier point d'un service hors zone la déclenche, et qu'aucune zone tracée n'en produit.
  - Estimation sans compte (décisions 7 à 10) : le contrat 3.9.0 dit que `searchPlaces` reste réservée aux comptes (`x-roles` inchangé), que le code promotionnel est refusé sans compte, que l'estimation anonyme n'est pas enregistrée par le cœur (adresse IP seulement dans le compteur de la limite de débit et le journal d'accès du frontal, T9) et n'est pas reprise à la commande, avec la limite de débit (valeurs : question 51).
  - Trace des lectures (décision 18) : dire que `getPayment`, `listRidePayments` et `lastPayment` de `listUnpaidRides` sont tracées ; préciser le grain de la trace pour les listes (une ligne par réponse 200 qui rend au moins un motif non nul, avec les identifiants des paiements concernés) ; modèle de la table de trace étendu en conséquence (identifiants seuls, jamais le motif).
- **Agent `backend`**
  - Alerte `OUT_OF_ZONE` (PR #357) : le premier point d'un service hors zone crée l'alerte ; pas de nouvelle alerte pour un service tant qu'une alerte `OUT_OF_ZONE` ouverte existe (bruit à la limite, lot renvoyé après coupure) ; aucune alerte sans zone tracée ; fermeture par `acknowledgeAlert` seulement. Correction de la pull request avec test de chaque cas ; ensuite `@codex review` et complément de conformité.
  - Attribution (décision 5, PR #358) : paramètres jamais saisis, bascule immédiate en `DISPATCH_OPERATEUR` ; test du cas ; la partie 4 (classement et propositions) peut avancer.
  - Estimation (décisions 7 à 10) : routes ouvertes avec limite de débit (valeurs soumises au titulaire), sans identifiant d'appelant, sans enregistrement de l'estimation ni de l'adresse IP par le cœur ; refus du code promotionnel sans compte.
  - Anonymisation (décisions 11 à 17) : tâche planifiée à 12 mois après la création ; effacement du périmètre complet (§3.1 du modèle : nom, numéro et langue du client, indication pour le chauffeur, libellés et repères, départ, arrivée, motif d'annulation) ; renseignement de `anonymizedAt` ; courses non terminées incluses ; fin de la contrainte `rides_operator_ck` ; suppression à l'échéance légale (paramètre) ; tests avec horloge simulée aux bornes.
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
  - Registre des traitements et dossier CDP : anonymisation à 12 mois après la création, effacement du périmètre complet du §3.1, course restant pseudonymisée, pas de statistique de lieu, conservation de la course anonymisée selon la durée légale des pièces comptables (décisions 11 à 17), avec l'avis du juriste ; trace d'accès étendue aux lectures du motif d'écart (décision 18) ; estimation anonyme non enregistrée par le cœur, adresse IP limitée au compteur de débit et au journal du frontal, T9 (décision 10) ; alignement avec la politique de confidentialité (ADR 0061, décision 8).
  - Avis sur la limite de débit proposée (question 51) et sur la trace des lectures (décision 18).
- **Conséquences des décisions 19 et 20**
  - **Agent `conformite`** : registre (T5 : motif d'écart et commentaire de remise gardés avec les pièces comptables jusqu'à la fin de la durée légale, texte libre pouvant contenir un nom ou un numéro de client, risque accepté), politique de confidentialité §7 si elle annonce autre chose, dossier CDP ; consigne aux chauffeurs (note d'information) et aux gestionnaires de ne pas écrire de nom ni de numéro de client dans ces champs ; avis sur la story L1-RID-05.
  - **Agents `mobile` et `backoffice`** : afficher « N'écrivez ni le nom ni le numéro du client » sous le champ du motif d'écart (app chauffeur) et sous le champ du commentaire de validation d'une remise (back-office). Libellés dans le fichier de traduction.
  - **Agent `design`** : emplacement et forme de la consigne dans les deux écrans de saisie.
  - **Agent `architecte`** : `payments_discrepancy_reason_ck` (V21) et `cash_handovers.comment` (V23) ne sont pas modifiés par l'anonymisation ; la suppression à l'échéance légale traite ces champs avec les pièces comptables (modèle, §8, Q7) ; la remise de caisse et son journal de validation suivent la dernière échéance des courses du service, non celle de chaque course.
- **Agent `devops`** : limite de débit des routes ouvertes au niveau du proxy ou du cœur, selon les valeurs retenues (question 51) ; tâche d'anonymisation planifiée surveillée (échec journalisé et alerté) ; restauration de sauvegarde : les anonymisations intervenues depuis la sauvegarde sont rejouées, comme les suppressions de comptes (L1-ACC-03).
- **Agent `qa`** : scénarios pour les décisions 1 à 5, 8 à 10, 12, 16 et 18.
- **Agent `product-owner`** : stories de `docs/backlog/lot-1.md` mises à jour par la même pull request (L1-TRK-03, L1-DSP-01, L1-PAY-01, L1-DRV-02, L1-ACC-02, L1-ACC-01, L1-RID-01, L1-PRC-02, L1-PAY-02) ; la story L1-RID-05 (anonymisation à 12 mois, décision 20) est ajoutée à `docs/backlog/lot-1.md` et inscrite au planning (`docs/backlog/planning-lot-1.md`, §3.2).

## Contradictions relevées pendant la rédaction

1. Le contrat sur `main` est en version 3.11.0 (`info.version`) ; les questions 51 à 54 de #323 parlent de « contrat 3.9.0 ». Lecture retenue : 3.9.0 est la version visée par #323 au moment de la question ; la numérotation de la prochaine version revient à l'architecte.
2. Décision 18 : une première rédaction visait « détail d'une course » et « administrateur ». `getRide` ne rend pas `Payment.discrepancyReason` (le schéma `Ride` n'embarque aucun `Payment`) ; l'écran du back-office lit `listRidePayments`. Les routes qui rendent le motif d'écart hors de la vue de caisse sont `getPayment`, `listRidePayments` et `lastPayment` de `listUnpaidRides`, ouvertes au gestionnaire de flotte et à l'administrateur. Le point 4 de l'ADR 0048 (`ADMIN` absent de `getRide`) porte sur le motif d'annulation, non sur le motif d'écart ; il n'y a donc pas de contradiction entre cette ADR et l'ADR 0048. La lecture par le chauffeur auteur n'est pas tracée (admis par la conformité).
3. Décision 15 (motif d'annulation effacé) : aucune décision ne vise le motif d'écart saisi à l'encaissement (`Payment.discrepancyReason`, texte libre de 500 caractères au plus, rattaché à la pièce comptable). Il est conservé avec les pièces comptables (L1-ACC-03) ; la décision 19 tranche : il est gardé avec les pièces comptables et supprimé avec elles.
4. Décision 16, ADR 0061 (décisions 7 et 9) : la décision 11 (date de création, option B, pour toutes les courses) fait passer chaque course à l'anonymisation 12 mois après sa création, quel que soit son statut ; une course `TERMINEE` impayée, qui sort de la liste « Courses non payées » à 90 jours, est donc couverte par la décision 11 elle-même. La question 6 ne visait que les courses de `DEMANDEE` à `EN_COURSE`. Pas de conflit de durées : le cœur refuse de démarrer si la durée d'anonymisation ne dépasse pas le maximum de `unpaidRideListingDays` (modèle, §5.2).
5. L1-TRK-03 dit « en dehors des heures d'ouverture, aucune position n'est reçue » ; l'ADR 0061 (point 5) fait envoyer les positions d'un service ouvert à toute heure. L'alerte `OUT_OF_ZONE` vise un service ouvert : elle peut donc partir en dehors des heures d'ouverture. La phrase de la story ne vise que le hors service ; elle est précisée dans la story.
6. Le contrat garde `searchPlaces` avec un géocodeur auto-hébergé (« repères locaux et géocodeur »), alors que la décision D6 du 8 novembre 2026 (L1-RID-01) exclut le géocodeur au lot 1. Sans effet sur la décision 8 ; à signaler à l'architecte.
