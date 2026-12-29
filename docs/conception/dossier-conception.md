# FIDJU — Dossier de conception technique

Africa Blue Interaction · version du 23 octobre 2026 · Moustapha, product owner

> Document de référence de l'équipe. Toute évolution de périmètre, d'architecture ou de modèle de données passe par une mise à jour de ce fichier ou par une décision dans `docs/decisions/`.

## 1. Contexte et périmètre

FIDJU est une offre de transport de passagers en tricycle à petit prix. La plateforme doit permettre de commander une course, de l'attribuer à un chauffeur, de la suivre et de l'encaisser, tout en pilotant la flotte de véhicules.

Le pilote démarre à Ziguinchor (ville) avec 8 tricycles (ADR 0061, décision 1, qui remplace l'ADR 0002 sur ce point) conduits par des chauffeurs salariés de FIDJU. Chaque tricycle embarque une tablette Android fixe, avec sa propre carte SIM : elle fait tourner l'application chauffeur et sert de tracker GPS. Les serveurs sont hébergés sur un serveur cloud OVHcloud en Europe.

Ce dossier reprend le socle de l'offre initiale de gestion de flotte (suivi temps réel des véhicules, stack Spring Boot, Angular et Flutter). Il y ajoute la couche transport de personnes : commande, attribution, tarification, paiement et sécurité du passager. Le volet financier de l'offre est hors du champ de ce document.

**Dans le périmètre**

- Application passager Android et iOS (commande, suivi, paiement, notation)
- Application chauffeur sur la tablette fixée au tricycle (prise de service, courses, navigation, encaissements, remise de caisse)
- Back-office web (exploitation, dispatch, flotte, chauffeurs, tarifs, support)
- Suivi des véhicules par la tablette embarquée : position, géofences, alertes
- Paiement en espèces, Wave et Orange Money
- Notifications push et SMS

**Hors périmètre à ce stade**

- Livraison de colis et logistique
- Déploiement multi-pays et multi-devises
- Maintenance prédictive
- Immobilisation à distance : la tablette ne peut pas couper le moteur (voir section 8)

## 2. Acteurs et parcours utilisateurs

Six profils utilisent la plateforme ; le passager et le chauffeur passent par mobile, tous les autres par le back-office web.

| Acteur | Canal | Besoins principaux |
| --- | --- | --- |
| Passager | App Android ou iOS, ou appel à l'opérateur, ou hélage dans la rue | Connaître le prix avant de partir, être pris en charge vite, payer en espèces ou mobile money, voyager en sécurité |
| Chauffeur salarié | Tablette Android fixée au tricycle | Recevoir des courses proches, enregistrer les courses hélées, s'orienter, encaisser, suivre sa caisse du jour |
| Opérateur d'exploitation | Back-office web | Voir la flotte en direct, créer une course pour un client sans application, réattribuer, gérer les incidents |
| Gestionnaire de flotte | Back-office web | Planifier les services, suivre véhicules, tablettes, entretien et kilométrage, valider les remises de caisse |
| Support client | Back-office web | Traiter réclamations, objets perdus et remboursements |
| Administrateur | Back-office web | Gérer tarifs, zones, comptes et rôles |

**Parcours clés à concevoir en priorité**

1. Commande par le passager : position de départ détectée, destination choisie sur la carte ou par repère, code promotionnel éventuel, prix et montant dû affichés, choix du mode de paiement (simple intention), confirmation, attribution, suivi du chauffeur, paiement après la course, reçu, notation.
2. Commande par l'opérateur : un client appelle, l'opérateur saisit départ et destination et la course suit le même cycle. Ce canal est indispensable pour les passagers sans smartphone.
3. Course hélée : un passager arrête le tricycle dans la rue, le chauffeur démarre la course en un geste sur la tablette pour que le prix, le trajet et l'encaissement soient tracés. Avec 8 tricycles (ADR 0061, décision 1), ce canal reste au lot 1 ; l'ADR 0002 le voyait comme probablement le premier canal d'un pilote plus petit, et sa part réelle sera mesurée pendant le pilote.
4. Prise de service du chauffeur : connexion sur la tablette avec son identifiant (matricule) et son mot de passe, consultation de son planning, contrôle rapide du véhicule et relevé du kilométrage, passage en statut disponible ; le début de service est horodaté et rattaché au créneau planifié. Une prise de service hors planning reste possible, mais elle est signalée au gestionnaire.
5. Fin de service du chauffeur : relevé du kilométrage, récapitulatif des courses et des espèces à remettre ; le système crée la remise de caisse, puis la tablette déconnecte le chauffeur. Le gestionnaire saisit le montant remis et valide la remise dans le back-office.
6. Incident : bouton d'alerte passager ou chauffeur, l'opérateur reçoit l'alerte avec la position.
7. Usage hors service : hors service mais pendant les heures d'ouverture, la tablette envoie une position espacée ; un tricycle qui se déplace au-delà du seuil paramétré, ou qui sort de la zone pendant un service, déclenche une alerte au gestionnaire, qui appelle le chauffeur. Hors service et en dehors des heures d'ouverture, la tablette n'envoie aucune position. Un service ouvert envoie ses positions à toute heure, y compris en dehors des heures d'ouverture (ADR 0061, décision 5).

## 3. Exigences fonctionnelles par module

La plateforme se découpe en douze modules ; les neuf premiers forment le MVP du pilote (lot 1), les trois derniers arrivent au lot 2. Les codes promotionnels, le reçu, le remboursement, le dossier chauffeur, le planning et l'entretien ont leur story au lot 1, en priorité P1 (ADR 0013).

| Module | Fonctions principales | Lot |
| --- | --- | --- |
| Comptes et identité | Inscription et connexion des passagers par numéro de téléphone et code SMS, connexion des chauffeurs par identifiant et mot de passe (voir ADR 0010), profils, rôles | 1 |
| Commande et tarification | Prix affiché avant commande, course hélée démarrée par le chauffeur, tarif unique par course quels que soient le nombre de passagers et la distance (500 FCFA, modifiable par l'administrateur, voir ADR 0007), codes promotionnels (réduction portée à part, le prix annoncé reste le tarif en vigueur, voir ADR 0013) | 1 |
| Dispatch et attribution | Recherche des chauffeurs en service les plus proches, proposition, délai de réponse, bascule en dispatch manuel | 1 |
| Suivi de course | Position du chauffeur en direct, temps d'arrivée estimé, partage du trajet par lien SMS | 1 |
| Paiement | Espèces, Wave, Orange Money ; paiement mobile après la course avec repli en espèces et liste des courses non payées (voir ADR 0009) ; reçu ; remboursement | 1 |
| Chauffeurs et caisse | Dossier chauffeur (pièce d'identité, permis avec date d'expiration, photo) et alerte avant expiration du permis, planning et pointage des services, courses réalisées, remise de caisse créée par le système à la fin du service (voir ADR 0012), suivi des écarts | 1 |
| Flotte et suivi | Fiche véhicule, tablette associée (IMEI, numéro de SIM), kilométrage relevé à chaque prise et fin de service, entretiens planifiés par seuil ou par date et historique, véhicule en entretien exclu du dispatch, géofences, positions hors service espacées pendant les heures d'ouverture (voir ADR 0011), alertes (tablette silencieuse, sortie de zone, circulation hors service, entretien dû) | 1 |
| Sécurité | Bouton d'alerte, partage de trajet, notation mutuelle, signalements (enregistrés au lot 1, traités par le support au lot 2) | 1 |
| Notifications | Push, SMS de secours, gabarits de messages en français seul (ADR 0057) | 1 |
| Réservations | Courses planifiées, trajets récurrents | 2 |
| Pilotage | Tableaux de bord : courses, temps d'attente, taux d'acceptation, taux d'utilisation de la flotte, encaissements | 2 |
| Support | Tickets de réclamation, objets perdus, historique client | 2 |

## 4. Architecture technique

Un monolithe modulaire Spring Boot porte toute la logique métier ; la tablette du tricycle envoie ses positions par la même API que le reste de l'application chauffeur, sans passerelle dédiée.

```mermaid
flowchart TB
  subgraph Clients
    P["App passager<br/>Flutter · Android et iOS"]
    C["App chauffeur<br/>Flutter · tablette fixe + SIM + GPS"]
    B["Back-office<br/>Angular · web"]
  end
  subgraph OVH["Serveur cloud OVHcloud, Europe"]
    CORE["FIDJU Core<br/>Spring Boot 3 · monolithe modulaire<br/>REST + WebSocket (STOMP)"]
    PG[("PostgreSQL<br/>PostGIS · TimescaleDB")]
    KC["Keycloak<br/>OIDC · rôles"]
  end
  EXT["Services externes<br/>Wave · Orange Money · SMS · FCM · OSRM · tuiles OSM"]
  P -- "HTTPS · WebSocket · OIDC" --> CORE
  C --> CORE
  B --> CORE
  CORE --> PG
  CORE --> KC
  CORE --> EXT
```

Sans boîtier GPS dédié, il n'y a ni protocole constructeur à décoder ni file de messages à opérer. Si un boîtier à relais est ajouté plus tard, il arrivera par une passerelle séparée, sans toucher au cœur.

**Pourquoi un monolithe modulaire plutôt que des microservices.** L'équipe est en montée en compétence et la charge du pilote est modeste. Un seul déploiement, une seule base et des modules aux frontières strictes (Spring Modulith) donnent la vitesse de développement maintenant, et permettent d'extraire un module en service le jour où la charge le justifie.

| Couche | Choix | Raison |
| --- | --- | --- |
| Cœur applicatif | Java 21, Spring Boot 3, Spring Modulith | Stack maîtrisée par l'équipe ABI, frontières de modules vérifiées par les tests |
| Temps réel | WebSocket (STOMP) | Positions et statuts poussés aux apps et au back-office |
| Base de données | PostgreSQL, PostGIS, TimescaleDB | Requêtes géographiques et séries temporelles dans une seule base |
| Identité | Keycloak (OIDC) | Rôles centralisés pour apps et back-office |
| Back-office | Angular, MapLibre GL | Carte vectorielle fluide de la flotte en direct |
| Apps mobiles | Flutter | Un seul code pour l'app passager (Android et iOS) et l'app chauffeur sur tablette Android |
| Cartographie | Tuiles OSM, Nominatim ou Photon, OSRM | Auto-hébergé, sans coût à l'appel |
| Conteneurs | Docker | Environnements identiques du poste à la production |

Redis et une file de messages ne sont pas nécessaires pour les 8 tricycles du pilote (ADR 0061, décision 1 et conséquences). Ils s'ajouteront quand la flotte dépassera quelques dizaines de véhicules, sans changer les modules métier.

## 5. Modèle de données principal

Le modèle tient dans une base PostgreSQL unique : les données métier dans des tables classiques, les positions GPS dans une hypertable TimescaleDB, les coordonnées en type géographique PostGIS (SRID 4326).

| Entité | Rôle | Attributs clés |
| --- | --- | --- |
| Utilisateur | Toute personne qui se connecte | id Keycloak, téléphone, nom, langue, rôles |
| Passager | Profil client | utilisateur, note moyenne, moyens de paiement préférés |
| Demande de suppression de compte | Suppression d'un compte passager demandée depuis l'app ou hors de l'app (L1-ACC-03, contrat 3.33.0), gardée après l'effacement, sans numéro ni nom (elle ne sert pas de liste de rejeu après une restauration, qui la ramène à l'état de la sauvegarde : liste à tenir hors de la base restaurée, question 119 du README du contrat) | identifiant interne du compte, canal (app, courriel), référence de la demande (courriel), auteur, statut (reçue, compte désactivé, données effacées, échec), dates (demande, réception du courriel, désactivation, échéance d'effacement, effacement, échéance de réponse), étape et date du dernier échec, nombre de tentatives ; jamais le numéro, le nom ni le contenu du message |
| Chauffeur | Salarié de FIDJU | utilisateur, matricule (identifiant de connexion), permis, statut de service, note moyenne |
| Pièce du dossier chauffeur | Pièce enregistrée par le gestionnaire (données personnelles, accès restreint) | chauffeur, type (pièce d'identité, permis, photo), numéro, date de délivrance, date d'expiration (obligatoire pour le permis), fichier chiffré, statut (en vigueur, remplacée), auteur |
| Véhicule | Tricycle de la flotte | immatriculation, modèle, capacité en places, kilométrage, statut (actif, en entretien, retiré) |
| Tablette | Terminal fixé au tricycle | IMEI, modèle, numéro de SIM, véhicule associé, version de l'application, date de révocation (vol, ADR 0040 ; vide si la tablette n'est pas révoquée). Son identifiant figure dans le nom de son client Keycloak (`fidju-tablette-<id>`), sans autre colonne |
| Créneau planifié | Service prévu au planning | chauffeur, véhicule, début, fin, statut (prévu, commencé, annulé, manqué), service rattaché, auteur |
| Service | Période de travail d'un chauffeur sur un véhicule | chauffeur, véhicule, début, fin, kilométrage au début et à la fin, créneau planifié, indicateur hors planning |
| Relevé de kilométrage | Kilométrage d'un véhicule à un instant | véhicule, kilométrage, origine (prise de service, fin de service, entretien, saisie du gestionnaire, correction), service ou entretien d'origine, statut (valide, invalidé), relevé corrigé, motif, auteur et date de l'invalidation, relevé de remplacement, horodatage |
| Plan d'entretien | Entretien à prévoir | véhicule, nature, échéance par kilométrage ou par date, périodicité, préavis, état de l'échéance |
| Entretien réalisé | Historique des entretiens | véhicule, plan d'entretien, date, kilométrage, description, auteur |
| Zone | Périmètre géographique | polygone, type (service, interdite) |
| Tarif | Prix unique d'une course, avec historique | montant en XOF, date d'effet, date de fin, auteur de la modification |
| Code promotionnel | Réduction créée par l'administrateur | code, type de réduction (montant en XOF ou pourcentage), valeur, période de validité, nombre d'usages total et par passager, actif, auteur |
| Usage de code promotionnel | Journal des réductions appliquées | code, course, passager, réduction en XOF, statut (appliqué, libéré par une annulation), horodatages |
| Course | Trajet d'un passager | origine (app, opérateur, hélée), passager, chauffeur, véhicule, départ, arrivée, prix annoncé, code promotionnel, réduction, montant dû, prix final, mode de paiement prévu (intention), échéance du paiement mobile, statut, horodatages de chaque étape, date d'anonymisation (à 12 mois, voir ci-dessous) |
| Événement de course | Journal des changements de statut | course, statut, acteur, horodatage, position |
| Paiement | Encaissement d'une course | course, mode, canal (espèces, paiement en ligne, QR fixe du marchand déclaré par le chauffeur, pour toute course : ADR 0081, ADR 0082, contrat 3.21.0), montant, référence opérateur (vide pour une déclaration par QR fixe), statut, montant remboursé, révision (compteur propre au paiement, qui ordonne ses états), auteur ; pour une déclaration par QR fixe : véhicule, heure de la déclaration sur la tablette, heure de réception, identifiant client unique (clé d'idempotence) |
| Remboursement | Remboursement d'un paiement par le support ou l'administrateur | paiement, montant, mode (API du fournisseur ou manuel), motif, description de l'opération manuelle, référence du fournisseur, statut, auteur |
| Reçu | Justificatif d'une course payée | course, numéro de reçu, date d'émission, envois par SMS |
| Remise de caisse | Dépôt des espèces en fin de service, créée par le système à la fermeture du service | service, nombre de courses payées en espèces, montant attendu (somme des montants dus), montant déclaré par le chauffeur, montant remis, écart, commentaire, valideur |
| Trace d'accès aux encaissements d'une remise | Une ligne par page lue (réponse 200) des encaissements et des motifs d'écart d'une remise par le gestionnaire de flotte ou l'administrateur (décisions du product owner titulaire du 6 novembre 2026, issue #208 ; contrat 3.5.1, `listCashHandoverPayments`), conservée 3 mois puis purgée | remise, utilisateur qui consulte (identifiant Keycloak), horodatage UTC ; jamais le motif d'écart ni aucun montant |
| Position | Point GPS horodaté (hypertable) | source (tablette, boîtier plus tard), véhicule, service (absent hors service), catégorie (en service ou hors service), horodatage, point, vitesse, cap, précision |
| Alerte | Événement à traiter | type (sortie de zone, alerte de sécurité, tablette silencieuse, circulation hors service, entretien dû, permis bientôt expiré, prise de service hors planning), véhicule, chauffeur, course, service, statut |

Les prix sont stockés en francs CFA entiers (XOF, sans décimale). Chaque course garde le prix annoncé au passager (le tarif en vigueur à sa création), la réduction promotionnelle et le montant dû (prix annoncé moins réduction), distincts du prix final, pour tracer tout écart. La catégorie des positions permet une durée de conservation propre aux positions hors service.

Une course est gardée après 12 mois pour la caisse, les paiements et les statistiques, mais sans le nom ni le numéro du client d'une course saisie par l'opérateur, ni son départ et son arrivée précis (politique de confidentialité, §7 ; ADR 0061, décision 8). L'anonymisation est une mise à jour en place, faite une fois par une tâche planifiée du module `ride`, qui ne touche ni aux montants, ni aux statuts, ni au journal des transitions. Le résultat est une course **pseudonymisée**, pas anonyme : elle garde les identifiants du chauffeur, des auteurs des transitions et de l'annulation (et, plus tard, du compte passager) ainsi que ses horodatages ; elle reste une donnée personnelle. La purge des positions à 3 mois (ADR 0022) et celle des estimations de prix (ADR 0035) sont des conditions préalables avant toute donnée réelle : sans elles, le départ et l'arrivée resteraient retrouvables. Inventaire des colonnes, contraintes, tâche et questions ouvertes : [anonymisation-courses.md](anonymisation-courses.md) (issue #322).

**Une seule course ouverte par passager** (ADR 0069 ; contrat d'API 3.15.0, `createPassengerRide`, code `409 PASSENGER_RIDE_ALREADY_OPEN`). La règle doit tenir aussi pour deux commandes simultanées du même passager avec des clés d'idempotence différentes : une lecture préalable seule ne suffit pas. Mécanisme retenu par l'architecte : un **index unique partiel** sur la course, du même modèle que l'index qui garantit déjà une seule course en cours par chauffeur (`rides_active_driver_uk`, migration V10) :

- colonnes et filtre : `rides (passenger_id)` pour les lignes où `passenger_id` est renseigné et où le statut est `DEMANDEE`, `RECHERCHE`, `DISPATCH_OPERATEUR`, `ACCEPTEE`, `SUR_PLACE`, `EN_COURSE` ou `TERMINEE` (liste de l'ADR 0069, décision 2, complétée de `TERMINEE` par la réponse du product owner titulaire du 27 novembre 2026 à la question 62 du README du contrat, option B : une course terminée pas encore payée est ouverte) ; seuls `PAYEE` et `ANNULEE` sont hors de l'index ;
- à la création, le cœur lit d'abord la course ouverte du passager pour refuser sans écrire ; si deux requêtes passent ce contrôle en même temps, la seconde insertion viole l'index. Le traitement et la mémorisation de la réponse d'idempotence se faisant dans une seule transaction (`RideIdempotency.execute`), et une violation d'index (`23505`) interrompant toute la transaction PostgreSQL, l'insertion de la course (et les écritures qui l'accompagnent, dont l'usage du code promotionnel) se fait dans un **point de sauvegarde** (`SAVEPOINT`) : sur une violation de cet index, reconnue par son nom, le cœur revient au point de sauvegarde, puis enregistre le `409 PASSENGER_RIDE_ALREADY_OPEN` avec la clé dans la transaction externe, comme tout refus métier, sans course ni usage de code promotionnel. Toute autre violation reste une erreur serveur, non mémorisée ;
- le `detail` du `409` est un texte fixe : il ne reprend jamais le message de la base, qui contient la valeur de `passenger_id`. Même règle pour les journaux applicatifs : ni le message de la violation, ni l'identifiant du compte ;
- un changement de la liste des statuts par le titulaire se traduit par une nouvelle migration qui recrée l'index.

Option écartée : verrou consultatif par passager (`pg_advisory_xact_lock` sur une clé dérivée de `passenger_id`). Il ne protège que les chemins de code qui pensent à le prendre, ne laisse aucune trace dans le schéma et dépend d'une clé de hachage 64 bits tirée d'un UUID ; l'index, lui, tient quel que soit le chemin d'écriture (opération de l'API, tâche planifiée, futur chemin de code), se vérifie par un test de schéma et reprend une règle déjà en place pour le chauffeur. Les seules transitions qui font sortir une course de l'index sont `TERMINEE` → `PAYEE`, et `DEMANDEE`, `RECHERCHE`, `DISPATCH_OPERATEUR`, `ACCEPTEE` ou `SUR_PLACE` → `ANNULEE` (statuts annulables du tag `ride` du contrat ; aucune transition `TERMINEE` → `ANNULEE`) ; aucune ne revient de `PAYEE` ou de `ANNULEE` vers un statut ouvert (un remboursement laisse la course `PAYEE`, `createRefund`), et `EN_COURSE` → `TERMINEE` reste dans l'index : aucune transition ultérieure ne peut donc violer l'index. Conséquence : une course en espèces reste dans l'index jusqu'à l'encaissement saisi par le chauffeur, une course en mode mobile non réglée y reste sans limite de durée tant qu'elle n'est pas payée, anonymisation à 12 mois comprise : la course pseudonymisée garde son statut et son rattachement au compte (ADR 0063 ; [anonymisation-courses.md](anonymisation-courses.md)), jusqu'à sa suppression à la fin de la durée légale de conservation (ADR 0063, décision 17) (la levée du blocage d'une course restée impayée est une question ouverte du contrat, question 68), une course à montant dû nul en sort dès la fin de la course (passage direct à `PAYEE`). Aucune migration n'est écrite ici : elle est livrée par l'agent `backend` (issue #413).

## 6. Flux temps réel

Chaque course suit un cycle de statuts unique, partagé par les apps et le back-office ; chaque transition est journalisée dans les événements de course et poussée en direct par WebSocket.

```mermaid
stateDiagram-v2
  [*] --> DEMANDEE
  DEMANDEE --> RECHERCHE
  RECHERCHE --> ACCEPTEE
  RECHERCHE --> DISPATCH_OPERATEUR : aucun chauffeur
  DISPATCH_OPERATEUR --> ACCEPTEE : attribuée
  ACCEPTEE --> SUR_PLACE
  SUR_PLACE --> EN_COURSE
  EN_COURSE --> TERMINEE
  TERMINEE --> PAYEE : paiement après la course (Wave, Orange Money ou espèces)
  DEMANDEE --> ANNULEE
  RECHERCHE --> ANNULEE
  ACCEPTEE --> ANNULEE
  SUR_PLACE --> ANNULEE
  PAYEE --> [*]
  ANNULEE --> [*]
```

Une course reste annulable (par le passager, le chauffeur ou l'opérateur) jusqu'à la prise en charge. Une course sans chauffeur ne se perd pas : elle bascule chez l'opérateur, qui l'attribue à la main. Une course hélée démarre directement au statut `EN_COURSE`. Seuls les chauffeurs en service sur un véhicule actif sont proposés : un véhicule en entretien sort du dispatch.

**Cycle du paiement après la course** (ADR 0009)

1. À la commande, le passager choisit son mode de paiement : c'est une intention, rien n'est débité. Une annulation n'entraîne donc aucun remboursement.
2. Au passage à `TERMINEE`, le paiement est attendu pour le montant dû. La tablette affiche « Paiement Wave en attente » avec le bouton « Encaisser en espèces » ; l'app passager propose de payer.
3. Le passager valide le paiement Wave depuis l'app ; la notification serveur du fournisseur fait passer la course à `PAYEE`.
4. Si le paiement échoue, est abandonné ou n'aboutit pas dans le délai paramétré, le chauffeur encaisse en espèces depuis la tablette. L'encaissement en espèces annule un paiement mobile resté en attente.
5. Une course terminée et non payée reste `TERMINEE` et figure dans la liste « Courses non payées » du back-office.
6. Après paiement, le passager retrouve son reçu dans « Mes courses » et peut le recevoir par SMS ; le support ou l'administrateur peut rembourser, avec un motif journalisé.

**Attribution d'une course**

1. Le cœur cherche en base (PostGIS) les chauffeurs en service et disponibles dans un rayon autour du point de départ.
2. Il classe les candidats par temps d'arrivée calculé par OSRM, pas à vol d'oiseau.
3. La course est proposée au premier candidat avec un délai de réponse ; sans réponse, elle passe au suivant.
4. Faute de candidat, la course passe en dispatch opérateur. Avec 8 tricycles (ADR 0061), ce cas sera moins fréquent qu'avec les 3 prévus par l'ADR 0002, sans disparaître : l'opérateur doit pouvoir proposer une attente ou un rappel au client.

Rayon, délai de réponse et nombre de tentatives sont des paramètres d'administration, calibrés pendant le pilote.

**Positions GPS**

- **Une seule source : la tablette du tricycle.** Elle reste allumée et connectée, alimentée en permanence par le véhicule.
- Pendant un service : envoi plus fréquent en course qu'au repos, pour économiser data et batterie ; les positions sont gardées sur la tablette pendant une coupure réseau et renvoyées au retour.
- Le service ouvert prime sur les heures d'ouverture (ADR 0061, décision 5) : tant que le service est ouvert, la tablette envoie ses positions à toute heure, et le cœur les accepte. La seule borne de ces positions est la fermeture du service ; la fermeture automatique ou forcée d'un service oublié (issue #24) est une condition avant toute donnée réelle.
- Hors service, pendant les heures d'ouverture de FIDJU : position espacée, envoyée sous l'identité propre de la tablette puisqu'aucun chauffeur n'est connecté (ADR 0011). Hors service et en dehors des heures d'ouverture : aucun envoi ; un point hors service mesuré en dehors des heures d'ouverture est rejeté (`submitPositions`, motif `OUTSIDE_OPERATING_HOURS`). Les heures d'ouverture ne limitent que l'envoi hors service. Heures d'ouverture et cadence hors service sont des paramètres d'administration.
- Les positions hors service ne sont pas affichées en direct : elles servent seulement à l'alerte « circulation hors service », déclenchée quand le tricycle s'éloigne de sa position de fin de service au-delà d'un seuil paramétré. L'ouverture d'un service ferme l'alerte.
- Une tablette qui n'émet plus pendant un service déclenche une alerte « tablette silencieuse » au gestionnaire.
- Les positions sont stockées avec leur source : un boîtier GPS ajouté plus tard alimentera la même table sans changement de modèle.

## 7. Intégrations externes

Les contrats marchands Wave et Orange Money sont sur le chemin critique du pilote et doivent être lancés dès le cadrage.

| Intégration | Usage | Mode technique | Point d'attention |
| --- | --- | --- | --- |
| Wave | Paiement des courses | API marchand + notifications serveur (webhooks) ; en complément, pour toute course : QR fixe du compte marchand, paiement déclaré par le chauffeur, sans notification (ADR 0081, ADR 0082) | Contrat marchand, environnement de test ; rapprochement des déclarations avec le relevé Wave |
| Orange Money | Paiement des courses | API marchand + notifications serveur | Délai d'ouverture du compte marchand |
| Passerelle SMS locale | Codes de connexion, alertes, partage de trajet, secours sans data | API HTTP | Choix du fournisseur, nom d'expéditeur |
| Push Firebase (FCM) | Nouvelle course, statut, alertes | SDK Flutter + API serveur | Fallback SMS si l'app n'est pas joignable |
| Cartes SIM data des tablettes | Connectivité permanente des 8 tricycles (ADR 0061, décision 1) | Forfait data opérateur | Choisir l'opérateur le mieux couvert à Ziguinchor |
| Gestion des tablettes (MDM) | Mode kiosque, mises à jour, verrouillage et effacement à distance | Android Enterprise | Une seule application accessible au chauffeur |
| Cartographie OpenStreetMap | Carte, géocodage, itinéraires, temps d'arrivée | MapLibre, Nominatim ou Photon, OSRM, auto-hébergés | Couverture OSM de Ziguinchor à vérifier et enrichir avec des repères locaux |

Tous les appels sortants passent par un adaptateur par fournisseur dans le cœur applicatif. Un nouveau moyen de paiement, ou un boîtier GPS dédié plus tard, s'ajoute sans toucher aux modules métier. Les notifications de paiement sont vérifiées (signature) et traitées de façon idempotente.

## 8. Sécurité, confidentialité et conformité

La plateforme géolocalise des personnes en continu : la protection des données est une exigence de conception, pas une option.

**Accès et identité**

- Authentification centralisée par Keycloak (OIDC) : code SMS pour les passagers ; identifiant (matricule) et mot de passe pour les chauffeurs, créés par l'administrateur dans Keycloak, sans code SMS (ADR 0010) ; mot de passe et double facteur pour le back-office.
- Tablette partagée entre les chauffeurs d'un tricycle : déconnexion obligatoire en fin de service, expiration d'une session laissée ouverte (12 heures au plus, ADR 0021).
- Identité de chaque tablette (ADR 0040) : un client Keycloak confidentiel par tablette, `fidju-tablette-<id de la fiche>`, authentifié par une clé générée dans l'Android Keystore de la tablette, qui ne la quitte jamais ; aucun secret de tablette en recette ni en production. Le même client sert au compte de service de la tablette (rôle `TABLET`, positions hors service et configuration d'envoi seulement, refus par défaut partout ailleurs) et à la connexion des chauffeurs (rôle `DRIVER`), qui ne se connectent que depuis une tablette de la flotte. Le cœur déduit la tablette et son véhicule du client émetteur du jeton, jamais d'une donnée envoyée par l'app (règle « Tablette appelante » du contrat, sur toutes les routes du chauffeur et le WebSocket). Enrôlement par le technicien d'ABI après la création de la fiche au back-office.
- Tablette volée : blocage immédiat dans le cœur par le gestionnaire de flotte ou par l'administrateur (ADR 0041, point 1) depuis le back-office (fiche marquée révoquée, tous ses jetons refusés, même déjà émis), puis désactivation de son client dans Keycloak et effacement à distance par la gestion des tablettes (ADR 0040, point 9).
- Contrôle d'accès par rôle : chaque écran et chaque API déclare les rôles autorisés.
- Journal d'audit des actions sensibles : validation de caisse, modification de tarif, création et modification des codes promotionnels, remboursement, correction d'un relevé de kilométrage, révocation d'une tablette, accès aux trajets d'un passager, consultation et téléchargement du dossier chauffeur, consultation des encaissements et des motifs d'écart d'une remise de caisse (trace limitée aux identifiants, conservée 3 mois, décisions du product owner titulaire du 6 novembre 2026).

**Chiffrement**

- Chiffrement en transit (TLS 1.2 minimum) entre apps, back-office et serveurs, et chiffrement des disques et des sauvegardes. Formulation à retenir : « chiffrement en transit et au repos » (pas « bout-en-bout », le serveur devant lire les positions).
- Aucune donnée de carte ou de compte mobile money n'est stockée : seules les références de transaction renvoyées par Wave et Orange Money.

**Tablettes et immobilisation**

- Tablettes en mode kiosque : seule l'application FIDJU est accessible au chauffeur ; verrouillage et effacement à distance en cas de vol.
- Fixation antivol et alimentation câblée, pour que la tablette ne puisse pas être retirée ou éteinte en service sans alerte.
- Pas d'immobilisation à distance au pilote. Si le besoin apparaît, ajouter un boîtier GPS à relais (par exemple Teltonika FMB920), avec la règle : véhicule à l'arrêt uniquement, double validation, trace d'audit.

**Données personnelles**

- Déclaration du traitement auprès de la Commission de protection des données personnelles (CDP), au titre de la loi n° 2008-12. Elle couvre la géolocalisation des passagers et des chauffeurs, et le transfert des données vers un serveur OVHcloud situé en Europe.
- Chauffeurs salariés (ADR 0011) : positions fréquentes pendant le service, à toute heure tant que le service est ouvert, y compris en dehors des heures d'ouverture (ADR 0061, décision 5) ; la seule borne de ces positions est la fermeture du service, et la fermeture automatique ou forcée d'un service oublié (issue #24) est une condition avant toute donnée réelle. Hors service, position espacée pendant les heures d'ouverture uniquement, utilisée seulement pour l'alerte de circulation hors service et jamais affichée en direct ; aucune position hors service en dehors des heures d'ouverture. L'alerte de circulation hors service et l'alerte de prise de service hors planning ne sont visibles que du gestionnaire de flotte. Chaque chauffeur est informé par écrit de ces collectes, y compris de l'envoi d'un service resté ouvert après les heures d'ouverture, avant le démarrage (note d'information, dossier CDP).
- Dossier chauffeur (pièce d'identité, permis, photo) : accès réservé au gestionnaire de flotte et à l'administrateur, fichiers chiffrés, consultations journalisées.
- Minimisation : le chauffeur ne voit le numéro du passager que pendant la course ; l'historique de trajet n'est visible que du passager et du support habilité.
- Durées de conservation à fixer avec la conformité (point ouvert en section 12) : positions en service, positions hors service (durée qui peut être plus courte), pièces du dossier chauffeur ; purge automatique des positions par la politique de rétention TimescaleDB.
- Courses : anonymisation à 12 mois du nom et du numéro du client, du départ et de l'arrivée, la course restant, pseudonymisée, pour les comptes ([anonymisation-courses.md](anonymisation-courses.md), #322).
- Droits d'accès et de suppression exercés depuis l'app ou auprès du support.

## 9. Exigences non fonctionnelles

Valeurs de départ proposées pour le pilote, recalibrées sur les mesures terrain.

| Exigence | Cible proposée |
| --- | --- |
| Disponibilité du service | 99,5 % par mois |
| Délai d'attribution d'une course | 90 % des courses attribuées en moins de 60 s quand un tricycle est libre |
| Fraîcheur de la position sur la carte | moins de 10 s entre l'émission et l'affichage |
| Tablette chauffeur | Android 10 et plus, écran lisible en plein soleil, fixation antivibration, alimentation permanente par le véhicule |
| Téléphones passagers | Android 8 et plus (2 Go de RAM) et iOS 15 et plus, application de moins de 30 Mo |
| Consommation de données | mode économe par défaut : tuiles mises en cache, positions groupées hors course |
| Réseau dégradé | actions mises en file sur l'appareil et rejouées au retour du réseau ; SMS de secours pour les statuts critiques |
| Langues | français seul partout : apps passager et chauffeur, back-office, SMS et notifications, aucune bascule de langue (ADR 0057, qui remplace en partie l'ADR 0002 et l'ADR 0016) ; la valeur `wo` du contrat est réservée, aucune interface ne la propose ; besoin en diola ou en mandinka à vérifier sur le terrain à Ziguinchor |
| Accessibilité | zones tactiles d'au moins 48 dp, contrastes conformes WCAG AA, commande en 3 écrans maximum, course hélée démarrée en un geste |
| Dimensionnement | pilote : 8 tricycles (ADR 0061, décision 1), jusqu'à environ 1,6 position par seconde au total (calcul ci-dessous) ; architecture prévue pour monter à 500 véhicules sans refonte |
| Rétention et compression | compression TimescaleDB des positions après 7 jours, purge selon la durée de conservation retenue |

Pour le pilote, les cadences d'envoi sont des paramètres d'administration (`ReportingIntervals` du contrat : `idleSeconds`, `onRideSeconds`, `offDutySeconds`), sans valeur fixée à ce jour. Avec l'hypothèse d'une position toutes les 5 s en course (chiffrage des tablettes et des SIM du 6 novembre, `docs/backlog/actions/chiffrage-tablettes-sim-2026-11-06.md`, repris par l'ADR 0061), 8 tricycles tous en course donnent 8 ÷ 5 = 1,6 position par seconde au plus ; c'est le pire cas, puisque l'envoi au repos et hors service est moins fréquent. Ce calcul est à refaire quand les cadences seront fixées.

À 500 véhicules et une position toutes les 10 s, la charge serait de 50 positions par seconde, environ 4,3 millions de lignes par jour : un seul serveur de base de données bien dimensionné suffit encore.

## 10. Infrastructure, environnements et DevOps

Trois environnements conteneurisés sous Docker, déployés par une chaîne d'intégration continue, sur un serveur cloud OVHcloud situé en Europe.

| Environnement | Usage | Données |
| --- | --- | --- |
| Développement | Postes des développeurs, `docker compose` | Jeu de données fictif |
| Recette | Tests fonctionnels, démonstrations, tests terrain avec une tablette de test | Données fictives et tablette de test |
| Production | Service réel | Données réelles, sauvegardées |

- **Code et intégration continue** : un dépôt unique avec un dossier par application (cœur, back-office, app passager, app chauffeur, infrastructure), branche principale protégée, revue de code obligatoire, tests automatiques à chaque fusion.
- **Base de données** : migrations versionnées (Flyway), sauvegarde quotidienne et restauration à un instant donné (pgBackRest), test de restauration mensuel.
- **Observabilité** : métriques Prometheus et tableaux Grafana, journaux centralisés (Loki), alertes sur les tablettes silencieuses et les paiements en échec.
- **Apps mobiles** : diffusion par Google Play (piste de test fermée) et par l'App Store (TestFlight pour le pilote), sous un compte Apple Developer au nom de FIDJU, remontée des plantages via Firebase Crashlytics.
- **Hébergement** : serveur cloud OVHcloud en Europe, de préférence Marseille pour la latence vers le Sénégal. Pour 8 tricycles (ADR 0061, décision 1), une instance de production et une instance de recette suffisent ; leur capacité est revue par l'architecte et `devops` pour 8 tablettes (ADR 0061, conséquences). Le transfert des données hors du Sénégal est couvert par la déclaration CDP (section 8).

## 11. Découpage en lots et plan de réalisation

La réalisation avance en quatre lots ; chacun ne démarre qu'après validation du précédent, et le lot 1 suffit à faire rouler un pilote complet.

```mermaid
flowchart LR
  L0["Lot 0 · Cadrage<br/>Arbitrages ouverts<br/>Parcours et maquettes<br/>Tablettes et supports<br/>Socle technique CI"]
  L1["Lot 1 · MVP pilote<br/>Apps Android et iOS<br/>Dispatch, suivi<br/>Espèces et Wave<br/>Flotte et caisse"]
  L2["Lot 2 · Exploitation<br/>Orange Money<br/>Réservations<br/>Tableaux de bord<br/>Support, réclamations"]
  L3["Lot 3 · Extension<br/>Nouvelles villes<br/>Commande par USSD<br/>Boîtier GPS à relais<br/>Flotte élargie"]
  L0 -- "G1 · maquettes validées" --> L1
  L1 -- "G2 · pilote validé sur le terrain" --> L2
  L2 -- "G3 · objectifs pilote atteints" --> L3
```

Les durées seront chiffrées à la fin du lot 0, une fois les arbitrages rendus et les maquettes validées.

**Critères de sortie du lot 1**

- [ ] L'app passager est installable en test sur Android (Google Play) et sur iOS (TestFlight)
- [ ] Une course commandée depuis l'app passager est attribuée, suivie, encaissée et notée de bout en bout, sur Android comme sur iOS
- [ ] Une course saisie par l'opérateur suit le même cycle
- [ ] Une course hélée dans la rue est démarrée et encaissée depuis la tablette
- [ ] Les 8 tricycles remontent leur position sur la carte du back-office pendant tout le service
- [ ] Une tablette éteinte ou déconnectée déclenche l'alerte au gestionnaire
- [ ] La remise de caisse d'un chauffeur est saisie, rapprochée de ses courses et validée
- [ ] Sauvegarde et restauration de la base testées en recette

## 12. Organisation, risques et points à arbitrer

**Rôles dans l'équipe projet**

| Rôle | Responsabilités |
| --- | --- |
| Product owner et UX/CX | Priorisation du backlog, parcours, maquettes, tests utilisateurs terrain |
| Lead tech | Architecture, revues de code, qualité, arbitrages techniques |
| Développeurs back-end | Cœur Spring Boot, intégrations |
| Développeurs front et mobile | Back-office Angular, apps Flutter |
| Référent data | Tableaux de bord de pilotage, indicateurs du pilote |
| Technicien terrain | Pose des supports de tablette et de l'alimentation, tests en véhicule |

**Risques principaux**

| Risque | Effet | Parade |
| --- | --- | --- |
| Adresses peu normalisées | Prise en charge au mauvais endroit | Épingle sur la carte, repères locaux, appel chauffeur en un geste |
| Réseau mobile instable | Statuts perdus, positions en retard | File locale sur la tablette, SMS de secours |
| Tablette volée, cassée ou éteinte | Tricycle invisible, courses non tracées | Fixation antivol, alimentation câblée, mode kiosque, alerte tablette silencieuse, tablette de rechange |
| Revue App Store | Retard de publication sur iOS | Compte Apple ouvert dès le lot 0, soumission tôt via TestFlight ; le paiement d'une course étant un service physique, Wave et Orange Money restent hors achats intégrés |
| Passagers sans smartphone | Demande captée faible | Commande par téléphone via l'opérateur et course hélée dès le lot 1 |
| Délai des contrats Wave et Orange Money | Pilote sans paiement mobile | Lancer en espèces et Wave, ajouter Orange Money ensuite |
| Courses faites hors application | Recettes non tracées | Rapprochement des trajets de la tablette et des courses, remise de caisse quotidienne |
| Cadre réglementaire des tricycles passagers | Zones ou horaires interdits | Vérifier les autorisations auprès de la commune de Ziguinchor avant le lancement |
| Équipe en montée en compétence | Retards, dette technique | Monolithe modulaire, revues de code systématiques, tests automatisés |

**Décisions prises** (détail dans `docs/decisions/`)

| Sujet | Décision |
| --- | --- |
| Modèle chauffeur | Chauffeurs salariés de FIDJU |
| Flotte du pilote | 8 tricycles (ADR 0061, décision 1, qui remplace l'ADR 0002 sur ce point) |
| Zone du pilote | Ziguinchor, ville |
| Suivi des véhicules | Tablette Android fixée au tricycle, avec sa carte SIM ; pas de boîtier GPS dédié |
| Plateformes | App passager sur Android et iOS dès le pilote ; app chauffeur sur tablette Android |
| Hébergement | Serveur cloud OVHcloud en Europe |
| Tarification | Tarif unique de 500 FCFA par course |
| Paiement après la course | Mode de paiement choisi à la commande comme simple intention ; paiement mobile après la course, repli en espèces après échec ou délai, liste des courses non payées (ADR 0009) |
| Connexion des chauffeurs | Identifiant (matricule) et mot de passe dans Keycloak, sans code SMS ; déconnexion en fin de service et expiration de session (ADR 0010) |
| Positions hors service | Position espacée hors service pendant les heures d'ouverture, aucune position hors service en dehors ; alerte de circulation hors service ; information écrite des chauffeurs (ADR 0011). Un service ouvert envoie ses positions à toute heure (ADR 0061, décision 5) |
| Remise de caisse | Créée automatiquement par le système à la fermeture du service, validée par le gestionnaire (ADR 0012) |
| Fonctions ajoutées au lot 1 | Codes promotionnels, remboursement, reçu, dossier chauffeur, planning des services, entretien des véhicules, en priorité P1 ; traitement des signalements au lot 2 (ADR 0013) |

**Points à arbitrer avant le lancement du lot 1**

- [ ] Comptes développeur Apple et Google Play au nom de FIDJU
- [ ] Modèle de tablette et fixation
- [ ] Opérateur des cartes SIM selon la couverture à Ziguinchor
- [ ] Langues de l'interface au-delà du français (français seul, ADR 0057)
- [ ] Durées de conservation des positions GPS en service et hors service, et des pièces du dossier chauffeur
- [ ] Charte des applications à partir du logo FIDJU (jaune, noir, vert)
- [ ] Valeurs des paramètres d'exploitation : délai d'attente du paiement mobile, heures d'ouverture, cadence des positions hors service, seuil de déplacement hors service, préavis d'expiration du permis, durée de session de la tablette
