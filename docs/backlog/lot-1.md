# Lot 1 — MVP pilote

Objectif : faire rouler le pilote complet à Ziguinchor avec 3 tricycles. Les critères de sortie (G2) sont ceux de la section 11 du dossier de conception.

Ordre de réalisation conseillé : comptes, flotte et services, suivi des positions, commande et tarification, dispatch, cycle de course, paiement, caisse, sécurité, notifications.

## Comptes et identité

### L1-ACC-01 — Connexion par numéro de téléphone

- Module : account
- Agents : backend, mobile
- Priorité : P0
- Validation humaine : oui

En tant que passager, je veux me connecter avec mon numéro et un code reçu par SMS afin de commander sans mot de passe.

Critères d'acceptation
- Étant donné un numéro sénégalais valide, quand je le saisis, alors je reçois un code à usage unique valable quelques minutes.
- Étant donné un code correct, quand je le saisis, alors je suis connecté et mon compte est créé s'il n'existait pas.
- Étant donné trop de tentatives erronées, quand je saisis un nouveau code, alors la saisie est bloquée temporairement.
- Les codes ne figurent jamais dans les journaux.

Questions ouvertes
- Durée de validité du code et nombre de tentatives : à fixer avec la conformité.

### L1-ACC-02 — Comptes chauffeurs et back-office

- Module : account
- Agents : backend, backoffice
- Priorité : P0
- Validation humaine : oui

En tant qu'administrateur, je veux créer les comptes des chauffeurs et des utilisateurs du back-office avec leur rôle afin de contrôler les accès.

Critères d'acceptation
- Les rôles opérateur, gestionnaire, support et administrateur existent dans Keycloak et sont vérifiés par l'API.
- Le back-office exige mot de passe et double facteur.
- Un chauffeur se connecte sur la tablette avec son identifiant ; un chauffeur désactivé ne peut plus se connecter.

## Flotte et services

### L1-FLT-01 — Véhicules et tablettes

- Module : fleet
- Agents : backend, backoffice
- Priorité : P0
- Validation humaine : non

En tant que gestionnaire, je veux enregistrer les 3 tricycles et leur tablette afin de suivre la flotte.

Critères d'acceptation
- Un véhicule a une immatriculation, un modèle, une capacité et un statut ; une tablette a un IMEI, un numéro de SIM et un véhicule associé.
- Une tablette ne peut être associée qu'à un seul véhicule à la fois.

### L1-DRV-01 — Prise et fin de service

- Module : driver
- Agents : backend, mobile
- Priorité : P0
- Validation humaine : non

En tant que chauffeur, je veux ouvrir et fermer mon service sur la tablette afin d'être disponible pour les courses.

Critères d'acceptation
- Étant donné un chauffeur connecté, quand il ouvre son service, alors l'heure, le véhicule et le kilométrage sont enregistrés et il passe « Disponible ».
- Étant donné un service ouvert, quand il le ferme, alors le récapitulatif des courses et des espèces encaissées s'affiche.
- Un service ne peut pas être fermé pendant une course en cours.

## Suivi des positions

### L1-TRK-01 — Envoi des positions depuis la tablette

- Module : tracking
- Agents : mobile, backend
- Priorité : P0
- Validation humaine : oui

En tant que gestionnaire, je veux recevoir la position de chaque tricycle pendant le service afin de voir la flotte en direct.

Critères d'acceptation
- Pendant un service, la tablette envoie sa position plus souvent en course qu'au repos ; hors service, elle n'envoie rien.
- Pendant une coupure réseau, les positions sont gardées et renvoyées au retour, sans doublon.
- Les positions sont stockées avec leur source dans l'hypertable TimescaleDB.
- La position affichée au back-office a moins de 10 s de retard quand le réseau est disponible.

### L1-TRK-02 — Alerte tablette silencieuse

- Module : tracking
- Agents : backend, backoffice
- Priorité : P0
- Validation humaine : non

En tant que gestionnaire, je veux être alerté quand une tablette n'émet plus pendant un service afin de réagir vite.

Critères d'acceptation
- Étant donné un service ouvert, quand aucune position n'arrive pendant le délai paramétré, alors une alerte apparaît au back-office avec la dernière position connue.
- L'alerte se ferme automatiquement au retour des positions.

### L1-TRK-03 — Géofence et circulation hors service

- Module : tracking
- Agents : backend, backoffice
- Priorité : P1
- Validation humaine : non

En tant que gestionnaire, je veux être alerté quand un tricycle sort de la zone de service afin de vérifier la situation.

Critères d'acceptation
- La zone de service est un polygone éditable au back-office.
- Une sortie de zone pendant un service crée une alerte.

## Commande et tarification

### L1-PRC-01 — Tarif unique de la course

- Module : pricing
- Agents : backend, backoffice
- Priorité : P0
- Validation humaine : non

En tant que passager, je veux connaître le prix avant de commander afin de décider en confiance.

Critères d'acceptation
- Étant donné un départ et une arrivée dans la zone de service, quand je demande le prix, alors j'obtiens le tarif unique en vigueur (500 FCFA à l'ouverture), en FCFA entiers, quels que soient la distance et le nombre de passagers (jusqu'à 3) (ADR 0007).
- L'administrateur peut modifier le tarif au back-office ; la modification est journalisée (qui, quand, ancien et nouveau montant) et ne s'applique qu'aux courses créées ensuite.
- La course garde le prix annoncé au moment de sa création, même si le tarif change ensuite.

### L1-RID-01 — Commande depuis l'app passager

- Module : ride
- Agents : mobile, backend
- Priorité : P0
- Validation humaine : non

En tant que passager, je veux choisir ma destination, voir le prix et commander afin d'être pris en charge.

Critères d'acceptation
- Le départ est ma position, modifiable sur la carte ; la destination se choisit par recherche, carte ou repère.
- Le parcours compte au plus 3 écrans (destination, prix et paiement, suivi).
- La commande crée une course au statut `DEMANDEE`, puis `RECHERCHE`.

### L1-RID-02 — Commande saisie par l'opérateur

- Module : ride
- Agents : backoffice, backend
- Priorité : P0
- Validation humaine : non

En tant qu'opérateur, je veux créer une course pour un client qui appelle afin de servir les passagers sans smartphone.

Critères d'acceptation
- L'opérateur saisit le téléphone du client, le départ et la destination ; le tarif unique en vigueur s'affiche avant validation.
- La course suit le même cycle que depuis l'app ; le client reçoit les étapes clés par SMS.

### L1-RID-03 — Course hélée

- Module : ride
- Agents : mobile, backend
- Priorité : P0
- Validation humaine : non

En tant que chauffeur, je veux démarrer en un geste une course pour un passager qui m'arrête dans la rue afin qu'elle soit tracée et encaissée.

Critères d'acceptation
- Un bouton unique sur la tablette crée une course au statut `EN_COURSE`, origine « hélée », départ à la position actuelle.
- Le prix annoncé est le tarif unique en vigueur à la création de la course ; la destination est saisie pendant ou à la fin de la course, sans effet sur le prix.
- La course apparaît en direct au back-office.

## Dispatch et cycle de course

### L1-DSP-01 — Attribution automatique

- Module : dispatch
- Agents : backend, mobile
- Priorité : P0
- Validation humaine : non

En tant que passager, je veux qu'un chauffeur proche accepte ma course rapidement afin d'attendre peu.

Critères d'acceptation
- Les chauffeurs disponibles dans le rayon paramétré sont classés par temps d'arrivée OSRM.
- La course est proposée au premier ; sans réponse dans le délai paramétré, au suivant.
- Rayon, délai et nombre de tentatives sont des paramètres d'administration.

### L1-DSP-02 — Bascule en dispatch opérateur

- Module : dispatch
- Agents : backend, backoffice
- Priorité : P0
- Validation humaine : non

En tant qu'opérateur, je veux recevoir les courses sans chauffeur afin de les attribuer à la main ou de rappeler le client.

Critères d'acceptation
- Faute de candidat, la course passe au statut `DISPATCH_OPERATEUR` et apparaît dans « Demandes sans chauffeur ».
- L'opérateur attribue la course à un chauffeur, ou l'annule en informant le passager.
- Le passager voit un message clair pendant l'attente.

### L1-RID-04 — Suivi et cycle de vie de la course

- Module : ride
- Agents : backend, mobile, backoffice
- Priorité : P0
- Validation humaine : non

En tant que passager, je veux suivre l'approche du chauffeur et les étapes de la course afin de savoir où j'en suis.

Critères d'acceptation
- Les statuts suivent le cycle du dossier (section 6) ; chaque transition est journalisée et poussée par WebSocket.
- Le passager voit la position du chauffeur, le temps d'arrivée estimé et les étapes Acceptée, Sur place, En course.
- L'annulation est possible jusqu'à la prise en charge, par le passager, le chauffeur ou l'opérateur.
- Le passager peut partager son trajet par lien SMS.

## Paiement

### L1-PAY-01 — Paiement en espèces

- Module : payment
- Agents : backend, mobile
- Priorité : P0
- Validation humaine : oui

En tant que chauffeur, je veux enregistrer l'encaissement en espèces afin que la course passe au statut payé.

Critères d'acceptation
- À la fin de la course, le chauffeur confirme le montant encaissé ; un écart avec le prix annoncé exige un motif.
- Le montant s'ajoute aux espèces à remettre du service.

### L1-PAY-02 — Paiement Wave

- Module : payment
- Agents : backend, mobile, conformite
- Priorité : P0
- Validation humaine : oui

En tant que passager, je veux payer ma course avec Wave depuis l'application afin de ne pas manipuler d'espèces.

Critères d'acceptation
- Le paiement se fait en environnement de test Wave jusqu'à validation humaine du passage en production.
- La notification serveur de Wave est vérifiée et traitée une seule fois, même reçue plusieurs fois.
- Un paiement refusé ou abandonné laisse au passager le choix de payer en espèces.
- Aucune donnée de compte Wave n'est stockée ; seule la référence de transaction.

Questions ouvertes
- Paiement avant ou après la course : à trancher par le product owner.

## Chauffeurs et caisse

### L1-DRV-02 — Remise de caisse

- Module : driver
- Agents : backend, backoffice
- Priorité : P0
- Validation humaine : oui

En tant que gestionnaire, je veux valider la remise des espèces en fin de service afin de contrôler les recettes.

Critères d'acceptation
- Le montant attendu est calculé à partir des courses payées en espèces du service.
- Le gestionnaire saisit le montant remis ; l'écart est calculé et un écart non nul exige un commentaire.
- La validation est journalisée (qui, quand, montants).

## Sécurité

### L1-SAF-01 — Bouton d'alerte

- Module : safety
- Agents : mobile, backend, backoffice
- Priorité : P0
- Validation humaine : non

En tant que passager ou chauffeur, je veux déclencher une alerte pendant une course afin d'obtenir de l'aide.

Critères d'acceptation
- L'alerte demande une confirmation pour éviter les déclenchements accidentels.
- L'opérateur la reçoit immédiatement avec la course, les personnes et la position ; un SMS part si le back-office n'accuse pas réception.

### L1-SAF-02 — Notation mutuelle

- Module : safety
- Agents : mobile, backend
- Priorité : P1
- Validation humaine : non

En tant que passager, je veux noter la course afin de signaler un problème ou une bonne expérience.

Critères d'acceptation
- Note de 1 à 5 et commentaire facultatif après la course ; le chauffeur peut aussi signaler un passager.

## Notifications

### L1-NOT-01 — Push et SMS de secours

- Module : notification
- Agents : backend, mobile
- Priorité : P0
- Validation humaine : non

En tant que passager, je veux être prévenu des étapes clés même si l'application est fermée afin de ne pas rater mon tricycle.

Critères d'acceptation
- Les étapes Acceptée, Sur place et Terminée envoient une notification push.
- Si l'appareil n'est pas joignable, un SMS part pour Acceptée et Sur place.
- Les gabarits existent en français et en wolof ; la langue suit le profil.
- En développement et en recette, les envois passent par un faux fournisseur.
