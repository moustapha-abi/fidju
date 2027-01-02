# 0097 — Page du proche : emplacement du code et forme de l'adresse

- Statut : acceptée, choix « 1A 2A »
- Date : 2 janvier 2027, 15 h 51 UTC
- Décideur : Moustapha, product owner titulaire. Réponse écrite, texte exact : « 1-A, 2A, 159.A, 146 A, public voulu pour ne plus trop payer pour le moment », consignée dans la [PR #906](https://github.com/moustapha-abi/fidju/pull/906#issuecomment-8310626350) et signalée dans l'issue #822 (159 et 146 concernent la PR #899, la fin concerne la visibilité du dépôt).
- Date de proposition : 30 décembre 2026
- Proposée par : l'architecte de l'équipe FIDJU, à la demande du commentaire du 30 décembre 2026 sur l'issue #822 (« Page du proche : points à trancher avant de la démarrer »).
- Applique : réponse **134 A** du product owner titulaire (29 décembre 2026, 17 h 22, heure de Dakar, consignée dans l'issue #822 : page du proche sur un sous-domaine de `fidju.sn`, servi par le serveur OVHcloud) ; ADR 0004 (hébergement OVHcloud en Europe) ; ADR 0029 (site public sur GitHub Pages, inchangé).
- Inchangés : le contrat 3.36.0 (`createRideShareLink`, `getSharedRide`, `RideShareLink`, `SharedRideView`) ; les décisions du 28 décembre 2026 sur le partage (validité, contenu de la page, pas de temps réel) ; les questions 130 à 132 de `docs/api/README.md`.
- Numérotation : 0097 était libre sur `main` et sur toutes les branches distantes `lot1/*` le 30 décembre 2026 (dernière ADR : 0096).
- Story : L1-RID-04 (« Le passager peut partager son trajet par lien SMS »), issue #822 ; maquette : PR #824, parcours 14, proposition 75 de `docs/design/README.md`.

## Contexte

- Le lien envoyé par SMS (`RideShareLink.url`) ouvre une page web, la « page du proche » : statut, prénom du chauffeur, tricycle et plaque, dernière position et heure du relevé ; actualisation par un bouton (décisions du 28 décembre 2026). La page appelle `GET /api/v1/shared-rides/{shareToken}` (`getSharedRide`), route publique sans authentification. L'adresse de base du lien est une configuration du cœur (`FIDJU_RIDE_SHARE_LINK_URL_TEMPLATE`, suites de la PR #870).
- Réponse 134 A : la page est sur un **sous-domaine de `fidju.sn`, servi par le serveur OVHcloud**. Le dossier `site/` est publié par GitHub Pages (ADR 0029) : il ne peut pas servir cette page.
- Aucun dossier du dépôt n'a reçu ce code, et la table « Structure du dépôt » de `CLAUDE.md` n'a aucun responsable pour lui.
- Frontal actuel de la recette (`infra/recette/caddy/Caddyfile`) : un seul nom, `recette.fidju.sn`, qui sert le back-office, Keycloak (`/auth`), le cœur (`/api`, `/ws`), le fond de carte (`/carte`) et les APK (`/apk`). Le journal d'accès garde l'adresse demandée et l'en-tête `Referer` ; il filtre des paramètres de requête (code OIDC, `customerPhone`), **aucun segment de chemin**.
- Le contrat dit déjà (description de `getSharedRide`) : « Le jeton du chemin est masqué dans les journaux d'accès et d'application. » Le jeton passe donc dans le chemin de l'appel au cœur **quelle que soit la forme de l'adresse de la page** : le masquage du chemin `/api/v1/shared-rides/…` au frontal et dans le cœur est dû dans tous les cas. Il n'est pas encore en place dans le `Caddyfile`.
- Le jeton est un secret de lecture : qui le connaît suit la course (maquette : « toute personne qui reçoit le lien peut ouvrir la page »).

## Décision

1. **Emplacement du code (1A)** : la page du proche a son propre dossier, `partage/`, porté par l'agent `backoffice`, construit et servi à part du back-office, de Keycloak et du cœur.
2. **Forme de l'adresse (2A)** : le jeton est placé après `#` (`https://<sous-domaine>/#<jeton>`).

Options écartées : 1B (route publique du back-office), 1C (page servie par le cœur) et 2B (jeton dans le chemin). Leur analyse est gardée ci-dessous.

## Point 1 — Emplacement du code

Estimations de l'architecte, en ordre de grandeur, pour la partie 1 (page sur bouchon, sans la carte), hors relectures.

### Option A (retenue) : nouveau dossier `partage/`, porté par l'agent `backoffice`

Petite application web autonome, construite et servie à part : sa propre image de fichiers statiques (même modèle que `infra/recette/images/backoffice.Dockerfile` et `backoffice.Caddyfile`), son propre bloc de site dans le frontal pour le sous-domaine.

- Avantages :
  - **Origine séparée du back-office et de Keycloak** : un défaut de script dans la page publique n'atteint ni la session du back-office ni les pages de connexion (le `Caddyfile` relève déjà ce risque pour Keycloak sous `/auth`).
  - **Surface minimale** : le bloc du sous-domaine n'expose que les fichiers de la page, `GET /api/v1/shared-rides/*` vers le cœur et, quand la carte viendra, `/carte/*`. Ni `/auth`, ni le reste de `/api`, ni `/ws`. Appels sur la même origine que la page : aucune règle CORS, `connect-src 'self'`.
  - **Mises en ligne indépendantes** : un changement de la page ne redéploie ni le cœur (pas de coupure des WebSocket des tablettes) ni le back-office.
  - **Aucune technologie nouvelle** : Angular et MapLibre GL, dans la version et avec l'outillage de `backoffice/` (lint, tests, fichiers de traduction), ou HTML, CSS et script sans cadriciel comme `site/`. Le choix entre les deux revient à l'agent `backoffice` dans la PR de la partie 1, sans dépendance au code de `backoffice/src`.
  - Page pensée d'abord pour le téléphone (360 px), alors que le back-office vise 1280 px.
- Coûts :
  - un dossier et une ligne de plus dans `CLAUDE.md` ;
  - une image, un service de la pile, un job de CI et un bloc du frontal (agent `devops`) ; ordre de grandeur : une demi-journée à une journée pour `devops`, en plus de la page ;
  - un conteneur de plus sur le serveur (le back-office tient dans 128 Mo ; la page en demande moins). Variante sans conteneur : fichiers servis directement par le frontal depuis un volume, au choix de `devops`.
- Conformité : la page et ses journaux restent sur le serveur OVHcloud en Europe (ADR 0004). En-têtes propres au bloc : politique de contenu fermée, `Referrer-Policy: no-referrer`, `Permissions-Policy` sans géolocalisation (la page n'a pas besoin de la position du proche), `X-Robots-Tag: noindex`, aucun cadre.
- Recette et déploiement : un enregistrement DNS de plus par environnement (geste du titulaire) ; certificat obtenu par le frontal comme pour `recette.fidju.sn`. Les captures Playwright de la maquette (`docs/design/apercus/capturer-partage-trajet.js`, 360 et 1280 px) servent de référence à la relecture `design`.

### Option B (écartée) : route publique du back-office Angular

- Avantages : aucun dossier, aucune image, aucun job de CI nouveaux ; outillage déjà en place.
- Coûts et risques :
  - le sous-domaine de la réponse 134 A servirait l'application du back-office : son code (routes, rôles, écrans d'exploitation) serait livré au public, ou il faudrait un second point d'entrée de construction, ce qui revient à l'option A dans le même dossier ;
  - même image et mêmes mises en ligne que le back-office : un correctif de la page passe par une mise en ligne du back-office, et l'inverse ;
  - politique de contenu et en-têtes partagés avec une interface authentifiée ;
  - une seule application pour deux publics (exploitants à 1280 px, proches au téléphone).
- Conformité : défavorable par rapport à A (exposition du code d'exploitation, origine commune si la route était servie sous `recette.fidju.sn`).

### Option C (écartée) : page statique servie par le cœur

- Avantages : pas de conteneur nouveau ; la page et l'API sur le même service.
- Coûts et risques :
  - code d'interface dans `backend/` (agent `backend`), avec soit une construction web dans celle du cœur, soit une page écrite à la main sans les tests et le lint de l'outillage web ;
  - chaque changement de la page redémarre le cœur (positions, WebSocket des tablettes, paiements) ;
  - en-têtes et politique de contenu de pages HTML à tenir dans Spring, en plus du frontal ;
  - mélange des responsabilités du monolithe modulaire (le cœur sert l'API, pas d'écran).
- Conformité : neutre (même serveur), mais le journal du cœur reçoit en plus l'adresse de la page.

### Motif du choix : option A

Seule option qui sépare l'origine publique du back-office et de Keycloak, garde le cœur hors des mises en ligne de la page et n'ajoute aucune technologie. Son coût est borné et revient une fois à `devops`.

## Point 2 — Forme de l'adresse

Rappel : dans les deux options, l'appel de la page au cœur porte le jeton dans le chemin de `getSharedRide` ; son masquage au frontal et dans le cœur est dû par le contrat.

### Option A (retenue) : jeton après `#` (`https://<sous-domaine>/#<jeton>`)

- Avantages :
  - le navigateur n'envoie jamais la partie après `#` : le jeton n'apparaît ni dans la requête de la page, ni dans son journal d'accès, ni dans un en-tête `Referer` (qui ne porte jamais cette partie) ;
  - un seul endroit à masquer, le chemin de `getSharedRide`, au lieu de deux ;
  - la page est un seul fichier : le serveur n'a aucune règle de chemin à tenir.
- Coûts :
  - la page lit le jeton dans l'adresse par script (de toute façon nécessaire : la page appelle l'API par script) ;
  - à vérifier en recette : le lien reste cliquable en entier dans les apps SMS des téléphones visés (le caractère `#` fait partie de l'alphabet GSM de base ; aucun accent, ADR 0062).
- Conformité : favorable (moins de copies du secret, rien à masquer côté page).
- Contrat : inchangé (`RideShareLink.url` reste une adresse) ; seule la valeur de `FIDJU_RIDE_SHARE_LINK_URL_TEMPLATE` porte le `#`.

### Option B (écartée) : jeton dans le chemin (`https://<sous-domaine>/<jeton>`), avec masquage des journaux

- Avantages : adresse sans caractère spécial ; lecture du jeton par le chemin.
- Coûts et risques :
  - un second masquage à tenir (journal d'accès de la page, au frontal) ; un oubli ou une régression du filtre écrit le jeton en clair ;
  - le jeton part dans l'en-tête `Referer` des requêtes de la page (API, tuiles) sauf `Referrer-Policy: no-referrer`, à garder sans faute ;
  - règle de chemin dans le serveur de fichiers (toute adresse sert la page).
- Conformité : acceptable seulement si le masquage est contrôlé par un test du frontal.

### Motif du choix : option A

Elle retire le secret de la requête de la page au lieu de compter sur un filtre. Avec l'une ou l'autre option : `Referrer-Policy: no-referrer` sur le bloc du sous-domaine, aucune ressource d'un tiers, masquage du chemin `/api/v1/shared-rides/…` au frontal (adresse demandée et `Referer`) et dans le cœur, vérifié par un contrôle du type `infra/recette/verifier.sh`.

## Point 3 — Contradiction signalée, non tranchée

- `site/confidentialite.html`, §3.2 : « Le lien cesse de fonctionner à la fin de la course. »
- Décision du product owner titulaire du 28 décembre 2026 (issue #822, PR #824), reprise par le contrat 3.36.0 (`createRideShareLink`, `getSharedRide`, `RideShareLink.expiresAt`) et la proposition 75 de `docs/design/README.md` : le lien vit 2 heures au plus depuis sa création et s'arrête au plus tard 15 minutes après le passage à `TERMINEE` ou `ANNULEE` ; pendant ces 15 minutes, la page ne montre que le statut.

Cette ADR ne tranche pas et ne modifie ni la politique ni le contrat. Elle relève que la page, construite selon le contrat, affichera « Course terminée » ou « Course annulée » après la fin de la course, ce que la politique publiée ne dit pas. La correction du texte revient à l'agent `conformite` (story `validation-humaine`, accord du titulaire), comme demandé dans l'issue #822 ; la page ne s'ouvre pas au public avant l'alignement des deux textes.

## Conséquences

- **Structure du dépôt** : ligne à ajouter à la table « Structure du dépôt » de `CLAUDE.md`, dans la PR de la partie 1 de la page (l'architecte ne modifie pas `CLAUDE.md` dans cette PR) :

  `| partage/ | Page web du proche, ouverte par le lien de partage du trajet (L1-RID-04, ADR 0097), servie par le serveur OVHcloud sur un sous-domaine de fidju.sn | backoffice (page), devops (image, frontal, publication), design (relecture) |`

- **Agent `backoffice`** : code de la page dans `partage/` (textes dans un fichier de traduction, français seul, ADR 0057 ; logo et charte de `docs/design/` ; police Outfit servie par la page ; zones tactiles de 48 dp ; contrastes WCAG AA) ; jeton lu après `#` ; appel de `getSharedRide` sur la même origine ; tests de la page, dont la réponse `404 SHARE_LINK_NOT_FOUND`.
- **Agent `devops`** : image, service de la pile de recette, job de CI, bloc du frontal pour le sous-domaine (fichiers de la page, `GET /api/v1/shared-rides/*` vers le cœur, `/carte/*` quand la carte viendra, rien d'autre), en-têtes du point 1, `Cache-Control: no-store` sur la page. Masquage du jeton au frontal par un filtre `regexp` sur `request>uri` et sur `request>headers>Referer` dans le `Caddyfile` (à combiner avec le filtre `query` déjà posé sur ces deux champs) ; ce masquage est en place et contrôlé par `infra/recette/verifier.sh` avant que `getSharedRide` soit servie en recette. Valeurs de DNS préparées pour le titulaire.
- **Nom du sous-domaine** : non fixé par la réponse 134 A. Proposition de l'architecte, à confirmer par le titulaire avec `devops` : `partage.fidju.sn` pour la production et un nom propre à la recette sous `fidju.sn`. Le nom choisi n'entre que dans la configuration (`FIDJU_RIDE_SHARE_LINK_URL_TEMPLATE`) et dans le frontal.
- **Agent `backend`** : masquage du jeton du chemin dans les journaux d'application du cœur (déjà exigé par le contrat), et aussi dans les traces et les métriques (étiquette d'URI sous forme de modèle `/api/v1/shared-rides/{shareToken}`, jamais l'adresse réelle) ; `Cache-Control: no-store` sur la réponse de `getSharedRide` (positions) ; valeur de `FIDJU_RIDE_SHARE_LINK_URL_TEMPLATE` avec `#` dans la configuration de recette.
- **Agent `conformite`** : avis sur la PR de la page (positions GPS : `validation-humaine`) ; registre des traitements à compléter si besoin (journaux du sous-domaine) ; correction du §3.2 de la politique (point 3).
- **Agent `qa`** : scénario de bout en bout « lien reçu, page ouverte, actualisation, lien arrêté » en recette, et contrôle du lien cliquable dans l'app SMS d'un téléphone de test.
- **Contrat d'API** : aucun changement. `docs/api/README.md`, question 134 : à noter comme tranchée (réponse du 29 décembre 2026) par la prochaine PR de contrat de l'architecte, avec le renvoi à cette ADR.
- **Gestes humains** : enregistrements DNS du sous-domaine (production et recette) chez OVHcloud, saisis par le titulaire.
