# Vague 2 de missions Codex : issues à créer

Corps des issues des missions 1 à 6 (socle mobile, story L1-MOB-00 du planning, section 3.2) et 8 (L1-RID-01), au modèle `.github/ISSUE_TEMPLATE/user-story.md`. Les missions 7, 9, 10, 11 et 12 utilisent les issues existantes #90, #83, #107 et #123. Procédure et textes des missions : `docs/codex/missions.md`.

Le label `mobile` n'existe pas encore sur GitHub : à créer. Le label `codex` est posé quand la mission est lancée. L1-MOB-00 sera ajoutée à `docs/backlog/lot-1.md` quand la PR du planning (#278) sera fusionnée.

## Mission 1

Titre : `[L1-MOB-00a] Socle mobile : charte, police Outfit, logo et composants de base`
Labels : `story`, `lot-1`, `mobile`

```
**Story** : `docs/backlog/planning-lot-1.md`, section 3.2 · identifiant `L1-MOB-00` (partie a)

En tant qu'équipe, nous voulons un thème, une police, un logo et des composants communs aux apps passager et chauffeur afin que tous les écrans suivent la charte sans la réécrire.

## Critères d'acceptation

- [ ] Étant donné le thème FIDJU, quand un texte s'affiche, alors la police est Outfit (graisses 400 à 800), avec le repli existant si un glyphe manque.
- [ ] Étant donné le widget du logo, quand il s'affiche sur fond blanc, jaune ou noir, alors il n'est ni recoloré ni déformé et repose sur la plaque blanche sur fond jaune ou noir.
- [ ] Étant donné un composant interactif, quand on mesure sa zone tactile, alors elle fait au moins 48 dp (64 dp en tablette), avec un contraste WCAG AA.
- [ ] Étant donné une taille de texte à 130 %, quand un composant s'affiche, alors aucun texte n'est tronqué sur une action.
- [ ] Aucun texte en dur dans `mobile/shared` ; le logo vient de `docs/design/logo/`.

## Agents

- Principal : mobile
- Associés : design (relecture des captures, du logo et de la police)

## Validation humaine

- [ ] Oui : paiement, authentification, données personnelles ou positions GPS (ajouter le label `validation-humaine`)
- [x] Non

## Questions ouvertes

- Les lettres du wolof (ë, ñ, ŋ) sont-elles dans la police Outfit du site (sous-ensemble latin) ? La mission le vérifie et le consigne ; les lettres manquantes se règlent avec l'agent `design`.
- Jeu d'icônes de la charte (section 6) : hors mission ; icônes Material provisoires, avec libellé.

Mission Codex : voir `docs/codex/missions.md`, mission 1 (ADR 0050 et 0054).
```

## Mission 2

Titre : `[L1-MOB-00b] Socle mobile : Riverpod, navigation et choix de langue`
Labels : `story`, `lot-1`, `mobile`

```
**Story** : `docs/backlog/planning-lot-1.md`, section 3.2 · identifiant `L1-MOB-00` (partie b)

En tant qu'équipe, nous voulons la gestion d'état de l'ADR 0014, une navigation commune et le choix de langue FR · WO afin que chaque parcours repose sur la même convention.

## Critères d'acceptation

- [ ] Étant donné l'app lancée sur un appareil en français ou en wolof, quand elle démarre, alors elle s'affiche dans cette langue, avec repli sur le français pour toute autre langue.
- [ ] Étant donné la bascule FR · WO, quand l'utilisateur change de langue, alors tous les textes changent sans redémarrage et le choix est conservé au lancement suivant.
- [ ] Aucun widget ne fait d'appel réseau ; tout état métier passe par un provider généré (ADR 0014, point 2).
- [ ] `mobile/README.md` décrit la convention avec un écran d'exemple complet (conséquence « Formation » de l'ADR 0014).

## Agents

- Principal : mobile
- Associés : design (bascule de langue)

## Validation humaine

- [ ] Oui : paiement, authentification, données personnelles ou positions GPS (ajouter le label `validation-humaine`)
- [x] Non

## Questions ouvertes

- Navigation : `go_router` retenu pour les gardes de session ; aucune ADR ne fixe la navigation. À confirmer par le product owner titulaire si l'on préfère `Navigator` seul.
- Fichiers générés (Riverpod, drift) : committés, car la CI ne lance pas `build_runner` (l'ADR 0014 le prévoit ; issue `devops` à ouvrir).

Mission Codex : voir `docs/codex/missions.md`, mission 2 (ADR 0050 et 0054).
```

## Mission 3

Titre : `[L1-MOB-00c] Socle mobile : client HTTP, erreurs Problem Details et clés d'idempotence`
Labels : `story`, `lot-1`, `mobile`

```
**Story** : `docs/backlog/planning-lot-1.md`, section 3.2 · identifiant `L1-MOB-00` (partie c)

En tant qu'équipe, nous voulons un client HTTP commun qui suit le contrat d'API (erreurs Problem Details, `Idempotency-Key`, pagination) afin que les apps appellent le cœur de la même façon et renvoient une action sans doublon.

## Critères d'acceptation

- [ ] Étant donné une réponse Problem Details, quand elle est reçue, alors l'appelant obtient le code métier, le statut, le `Retry-After` et les erreurs de champ ; un code inconnu ou un corps non JSON donne une erreur classée par statut.
- [ ] Étant donné une coupure réseau ou un délai dépassé, quand l'appel échoue, alors l'appelant peut renvoyer avec la même `Idempotency-Key`.
- [ ] Étant donné une requête de modification, quand elle est renvoyée, alors la clé d'origine est conservée ; la clé est un UUID v4 (ADR 0015).
- [ ] Aucun jeton, mot de passe, code SMS ni corps de requête dans un journal ou un message d'erreur.
- [ ] Un test de conformité échoue si une opération déclarée par le client est absente de `docs/api/openapi.yaml`.
- [ ] L'heure de Dakar s'affiche quel que soit le fuseau de l'appareil (ADR 0015).

## Agents

- Principal : mobile
- Associés : architecte (si le contrat manque une opération)

## Validation humaine

- [ ] Oui : paiement, authentification, données personnelles ou positions GPS (ajouter le label `validation-humaine`)
- [x] Non (le client n'enregistre ni ne lit aucun jeton : il appelle une interface)

## Questions ouvertes

- Appels typés des opérations : écrits à la main d'après le contrat (recommandé : contrat de 8 500 lignes, génération volumineuse et peu relisible, test de conformité en garde-fou) ou générés (ADR 0014, point 3). Réponse du product owner titulaire avant la mission 7 ; la présente mission convient aux deux cas.

Mission Codex : voir `docs/codex/missions.md`, mission 3 (ADR 0050 et 0054).
```

## Mission 4

Titre : `[L1-MOB-00d] Socle mobile : file locale des actions, renvoi avec Idempotency-Key`
Labels : `story`, `lot-1`, `mobile`, `validation-humaine`

```
**Story** : `docs/backlog/planning-lot-1.md`, section 3.2 · identifiant `L1-MOB-00` (partie d)

En tant qu'équipe, nous voulons une file locale des actions renvoyée avec leur `Idempotency-Key` d'origine afin que le réseau dégradé ne perde ni ne double aucune action (ADR 0014, points 4 et 7).

## Critères d'acceptation

- [ ] Étant donné une action enregistrée pendant une coupure, quand le réseau revient, alors elle est renvoyée avec sa clé d'origine, dans l'ordre, et supprimée à sa réponse définitive.
- [ ] Étant donné `requestOtp` ou `verifyOtp` (ou toute route sous `/api/v1/auth/`), quand l'appelant tente de les mettre en file, alors l'enregistrement est refusé ; rien n'est écrit en base.
- [ ] Étant donné une action de plus de 72 heures, quand la file se traite, alors elle n'est pas envoyée et elle est purgée.
- [ ] Étant donné un changement d'utilisateur, quand il a lieu, alors aucune action de l'ancien compte n'est envoyée sous le jeton du nouveau et sa file est purgée.
- [ ] Cas de test de l'ADR 0014 : renvoi après coupure avec la même clé, `Idempotent-Replayed`, `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`, `422 IDEMPOTENCY_KEY_REUSED`.
- [ ] Aucun jeton, mot de passe ni code dans la base, ni corps de requête dans les journaux.

## Agents

- Principal : mobile
- Associés : conformite (avis obligatoire), architecte

## Validation humaine

- [x] Oui : données personnelles conservées sur l'appareil (label `validation-humaine`)
- [ ] Non

## Questions ouvertes

- Mise à l'écart des actions d'une session de chauffeur expirée, et signalement au gestionnaire (ADR 0014, arbitrage 3) : hors de cette partie ; la route de signalement est à ajouter au contrat (issue #64).
- Chiffrement de la base de la tablette et exclusion des sauvegardes : partie f (mission 6).

Mission Codex : voir `docs/codex/missions.md`, mission 4 (ADR 0050 et 0054).
```

## Mission 5

Titre : `[L1-MOB-00e] Socle mobile : session, stockage des jetons et renouvellement`
Labels : `story`, `lot-1`, `mobile`, `validation-humaine`

```
**Story** : `docs/backlog/planning-lot-1.md`, section 3.2 · identifiant `L1-MOB-00` (partie e)

En tant qu'équipe, nous voulons une session commune qui garde les jetons dans le stockage sécurisé et les renouvelle afin que les connexions du passager et du chauffeur reposent sur le même mécanisme.

## Critères d'acceptation

- [ ] Étant donné des jetons valides, quand l'app redémarre, alors la session est rétablie depuis le Keystore ou le trousseau iOS.
- [ ] Étant donné un jeton d'accès proche de l'expiration, quand une requête part, alors il est renouvelé une seule fois, même avec plusieurs requêtes simultanées.
- [ ] Étant donné un renouvellement refusé, quand il échoue, alors l'utilisateur est déconnecté et ses jetons sont effacés.
- [ ] Étant donné une déconnexion, quand elle a lieu, alors les jetons sont effacés de l'appareil avant tout appel réseau ; l'appel de fin de session Keycloak n'est jamais mis en file (ADR 0014, point 4).
- [ ] Aucun jeton dans la base locale, les préférences, les journaux ni les messages d'erreur.

## Agents

- Principal : mobile
- Associés : conformite (avis obligatoire)

## Validation humaine

- [x] Oui : authentification (label `validation-humaine`)
- [ ] Non

## Questions ouvertes

- Adresse de l'émetteur Keycloak et identifiants des clients publics : paramètres de lancement (`--dart-define`), jamais dans le dépôt ; valeurs de recette fixées par l'agent `devops`.

Mission Codex : voir `docs/codex/missions.md`, mission 5 (ADR 0050 et 0054).
```

## Mission 6

Titre : `[L1-MOB-00f] Socle mobile : base locale des apps, chiffrement SQLCipher de la tablette, exclusion des sauvegardes`
Labels : `story`, `lot-1`, `mobile`, `validation-humaine`

```
**Story** : `docs/backlog/planning-lot-1.md`, section 3.2 · identifiant `L1-MOB-00` (partie f)

En tant qu'équipe, nous voulons une base locale chiffrée sur la tablette, hors sauvegardes, afin que les positions et les actions du chauffeur ne soient lisibles ni sur un appareil volé ni dans une sauvegarde (ADR 0014, point 7).

## Critères d'acceptation

- [ ] Étant donné la tablette, quand la base est ouverte sans la clé du Keystore, alors son contenu est illisible.
- [ ] Étant donné une sauvegarde Android ou iCloud, quand elle est faite, alors la base locale n'y figure pas (règles `dataExtractionRules` et `fullBackupContent` côté Android, `isExcludedFromBackup` côté iOS ; test de configuration).
- [ ] La clé de chiffrement n'apparaît dans aucun fichier du dépôt, de la base ni des journaux.
- [ ] `mobile/scripts/verifier-dossiers-plateforme.sh` réussit pour les deux apps.

## Agents

- Principal : mobile
- Associés : conformite (avis obligatoire), devops (contrôle « contenu conforme » de la CI)

## Validation humaine

- [x] Oui : positions GPS et données personnelles conservées sur l'appareil (label `validation-humaine`)
- [ ] Non

## Questions ouvertes

- Base de l'app passager : non chiffrée au pilote (ADR 0014, arbitrage 2).

Mission Codex : voir `docs/codex/missions.md`, mission 6 (ADR 0050 et 0054).
```

## Mission 8

Titre : `[L1-RID-01] Commande depuis l'app passager`
Labels : `story`, `lot-1`, `ride`

```
**Story** : `docs/backlog/lot-1.md` · identifiant `L1-RID-01`

En tant que passager, je veux choisir ma destination, voir le prix et commander afin d'être pris en charge.

## Critères d'acceptation

- [ ] Le départ est ma position, modifiable sur la carte ; la destination se choisit par repère, par épingle sur la carte ou par recherche dans les repères validés (D6, 8 novembre 2026 : pas de géocodeur au lot 1).
- [ ] Étant donné une saisie dans la recherche, quand le passager tape quelques lettres, alors l'app propose seulement des repères de la liste validée, avec pictogramme, sans adresse postale ni service tiers de recherche ; sans correspondance, elle propose l'épingle sur la carte.
- [ ] Étant donné une app sans réseau, quand le passager choisit un repère déjà chargé ou pose l'épingle, alors la liste des repères en cache reste utilisable ; la commande attend le réseau et n'est jamais envoyée en double (`Idempotency-Key`).
- [ ] Le parcours compte au plus 3 écrans (destination, prix et paiement, suivi).
- [ ] Le mode de paiement choisi sur l'écran prix et paiement est une intention : rien n'est débité à la commande (ADR 0009).
- [ ] La commande crée une course au statut `DEMANDEE`, puis `RECHERCHE`.

## Découpage

1. App passager : destination par repère et recherche locale dans les repères en cache (`listLandmarks`, contrat existant, cœur existant). Mission Codex 8.
2. App passager et cœur : carte, position de départ, épingle (dépend de la question ouverte ci-dessous et de la carte MapLibre des apps).
3. App passager : estimation du prix (`createPriceEstimate`, cœur existant), écran prix et paiement.
4. Cœur : `createPassengerRide` (absent : lien d'une course à un compte passager, dépend de L1-ACC-01 côté cœur) ; app : commande avec la file locale.

## Agents

- Principal : mobile
- Associés : backend, design

## Validation humaine

- [ ] Oui : paiement, authentification, données personnelles ou positions GPS (ajouter le label `validation-humaine`)
- [x] Non (backlog : « Validation humaine : non » ; la partie 4 touche le compte du passager, à reclasser par l'agent `product-owner` avant sa mission si la course est rattachée à un compte)

## Questions ouvertes

- Épingle posée hors de la zone de service : refus avant l'envoi, ou course acceptée avec le tarif prévu pour une destination hors zone. Le contrat refuse déjà à l'estimation (`422 OUTSIDE_SERVICE_AREA`, `createPriceEstimate`). Recommandation : refus. À trancher avant la partie 2.
- Le contrat de `searchPlaces` (« combine les repères locaux et le géocodeur ») contredit D6 : la recherche se fait côté app dans les repères en cache ; description à corriger par l'agent `architecte`.
- Le schéma `Landmark` n'a pas de catégorie : pictogramme générique de repère ; catégories (marché, gare, hôpital) à ajouter au contrat si la maquette doit les distinguer.
- Raccourcis de l'accueil (Marché Saint-Maur, Gare routière, Hôpital régional, « Maison ») : le contrat n'en désigne aucun, et « Maison » est un lieu du passager. À décider avec l'agent `design`.
- Quand demander la connexion : au lancement (provisoire, mission 7) ou à la commande (recommandé, après avoir vu le prix).

Mission Codex : voir `docs/codex/missions.md`, mission 8 (ADR 0050 et 0054).
```
