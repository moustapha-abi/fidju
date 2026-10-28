# Lot 0 — Cadrage

Objectif : lever les arbitrages ouverts, valider les parcours et les maquettes, poser le socle technique pour que le lot 1 démarre sans blocage.

Validation de sortie (G1) : maquettes validées par le product owner, contrat d'API v1 accepté, environnement de développement qui démarre en une commande, CI verte sur les quatre applications vides.

## Actions humaines (hors agents)

| ID | Action | Responsable |
| --- | --- | --- |
| L0-H1 | Arbitrer la tarification : forfait par zone ou prix au kilomètre. Tranché : tarif unique de 500 FCFA par course, ADR 0007 | Product owner |
| L0-H2 | Ouvrir les comptes développeur Apple et Google Play au nom de FIDJU | Client / ABI |
| L0-H3 | Lancer les contrats marchands Wave et Orange Money, obtenir les accès de test | Client / ABI |
| L0-H4 | Choisir le modèle de tablette, la fixation et l'alimentation | Product owner, technicien terrain |
| L0-H5 | Choisir l'opérateur des cartes SIM selon la couverture à Ziguinchor | Technicien terrain |
| L0-H6 | Commander le serveur cloud OVHcloud (recette puis production) | ABI |
| L0-H7 | Vérifier les autorisations des tricycles passagers auprès de la commune | Client |
| L0-H8 | Fixer la durée de conservation des positions GPS, en service et hors service ; celle des positions hors service peut être plus courte (ADR 0011) | Product owner, conformité |
| L0-H9 | Choisir le fournisseur de la passerelle SMS | ABI |

## Arbitrages rendus

- L0-H1, tarification : tarif unique de 500 FCFA par course (ADR 0007, 21 octobre 2026).
- Paiement mobile déclenché après la course, repli en espèces en cas d'échec ou de délai dépassé (ADR 0009, 23 octobre 2026).
- Connexion du chauffeur sur la tablette par identifiant (matricule) et mot de passe, sans code SMS (ADR 0010, 23 octobre 2026).
- Position espacée hors service pendant les heures d'ouverture, rien en dehors ; alerte « circulation hors service » (ADR 0011, 23 octobre 2026).
- Remise de caisse créée par le système à la fermeture du service (ADR 0012, 23 octobre 2026).
- Codes promotionnels, remboursement, reçu, dossier chauffeur, planning des services et entretien des véhicules ajoutés au lot 1 en P1 (ADR 0013, 23 octobre 2026).

Restent ouverts : statuts de véhicule (`ACTIVE`, `MAINTENANCE`, `RETIRED` retenus de fait par L1-FLT-02, sauf avis contraire du product owner) et notation par le chauffeur (L1-SAF-02).

## Stories

### L0-01 — Contrat d'API v1

- Module : tous
- Agents : architecte, backend, mobile, backoffice
- Priorité : P0
- Validation humaine : non

En tant qu'équipe, je veux un contrat OpenAPI des routes du lot 1 afin que back-end, apps et back-office avancent en parallèle.

Critères d'acceptation
- Étant donné les modules du lot 1, quand le contrat est publié dans `docs/api/openapi.yaml`, alors chaque parcours clé de la section 2 du dossier se réalise avec ses routes.
- Les destinations et messages WebSocket sont décrits dans `docs/api/websocket.md`.
- Chaque requête de modification venant d'un appareil porte un identifiant client unique.

### L0-02 — Frontières des modules et ADR techniques

- Module : tous
- Agents : architecte
- Priorité : P0
- Validation humaine : non

En tant qu'équipe, je veux les frontières Spring Modulith et les choix techniques restants actés afin de ne pas les rediscuter en cours de lot.

Critères d'acceptation
- Une ADR fixe la gestion d'état Flutter.
- Une ADR fixe le format des identifiants (UUID v7 ou équivalent) et la gestion des fuseaux.
- La liste des événements publics de chaque module est écrite.

### L0-03 — Environnement de développement en une commande

- Module : infra
- Agents : devops
- Priorité : P0
- Validation humaine : non

En tant que développeur, je veux démarrer toute la plateforme localement en une commande afin de travailler sans configuration manuelle.

Critères d'acceptation
- `docker compose up` lance PostgreSQL (PostGIS, TimescaleDB), Keycloak avec un royaume de test, OSRM sur l'extrait du Sénégal.
- Des comptes de test existent pour chaque rôle, listés dans `infra/README.md` sans mot de passe réel.

### L0-04 — Squelettes des quatre applications et CI

- Module : infra
- Agents : devops, backend, mobile, backoffice
- Priorité : P0
- Validation humaine : non

En tant qu'équipe, je veux un squelette compilable par application et une CI qui le vérifie afin que chaque pull request soit testée.

Critères d'acceptation
- `backend/`, `backoffice/`, `mobile/passager/`, `mobile/chauffeur/` compilent et lancent un test minimal.
- Un workflow GitHub Actions par application tourne sur chaque pull request.
- Le back-end répond sur une route de santé ; le test Spring Modulith passe.

### L0-05 — Prototype cliquable des parcours

- Module : produit
- Agents : design, product-owner
- Priorité : P0
- Validation humaine : oui (validation des maquettes par le product owner)

En tant que product owner, je veux tester les parcours sur des maquettes cliquables afin de les valider avant le développement.

Critères d'acceptation
- Les cinq écrans de `docs/conception/maquettes.md` sont déclinés pour les sept parcours clés, y compris les cas d'erreur (aucun chauffeur, paiement refusé, perte de réseau).
- Le product owner a validé par écrit dans l'issue.

### L0-06 — Vérification de la couverture OpenStreetMap de Ziguinchor

- Module : cartographie
- Agents : backend
- Priorité : P1
- Validation humaine : non

En tant qu'équipe, je veux savoir si les rues et repères de Ziguinchor sont dans OpenStreetMap afin d'anticiper le géocodage.

Critères d'acceptation
- Un rapport liste les quartiers et repères trouvés et manquants.
- Une liste initiale de repères (nom, quartier, coordonnées) est proposée pour validation par le product owner.

### L0-07 — Registre des traitements et dossier CDP

- Module : conformité
- Agents : conformite
- Priorité : P1
- Validation humaine : oui

En tant que FIDJU, je veux un registre des traitements et un projet de déclaration CDP afin de déclarer avant le lancement.

Critères d'acceptation
- `docs/conformite/registre-traitements.md` et `docs/conformite/dossier-cdp.md` couvrent géolocalisation des passagers et des chauffeurs, paiements, transfert vers l'Europe.
- La note d'information des chauffeurs salariés est rédigée.

### L0-08 — Site public sur fidju.sn

- Module : site public (hors des quatre applications)
- Agents : design (page et contenu), conformite (politique de confidentialité), devops (mise en ligne et HTTPS)
- Priorité : P0, échéance le 5 novembre 2026
- Validation humaine : oui
- Ajoutée après la sortie G1 (ADR 0025, ADR 0026) ; hébergement sur GitHub Pages (ADR 0029). Issue #81.

En tant que Kanuuren SUARL, je veux un site public sur `fidju.sn`, avec une page de présentation et la politique de confidentialité, afin de remplir les conditions d'inscription d'Apple et de Google Play et de donner aux stores l'adresse de la politique de confidentialité.

Critères d'acceptation
- `https://fidju.sn` présente en français le service FIDJU (tricycle à Ziguinchor, 500 FCFA, ADR 0007), l'exploitant Kanuuren SUARL et le contact `contact@fidju.sn`.
- `https://fidju.sn/confidentialite` donne la politique de confidentialité des apps passager et chauffeur : responsable de traitement, données, finalités, durées (ADR 0022), hébergement (ADR 0004 et ADR 0029), droits et contact.
- HTTPS avec un certificat valide, sans avertissement du navigateur.
- Ni traceur, ni cookie, ni police ou script chargé depuis un tiers.
- Textes relus par le product owner titulaire avant la mise en ligne.
