# 0055 — Arbitrages mobiles du 12 novembre : navigation, appels de l'API et connexion du chauffeur

- Statut : acceptée
- Date : 12 novembre 2026
- Décideur : Moustapha, product owner titulaire. Réponses écrites du 12 novembre 2026 :
  - données au choix parmi les options proposées pendant la préparation de la deuxième vague de missions Codex (PR #290, `docs/codex/missions.md`) :
    - navigation des apps Flutter : « go_router (Recommandé) » ;
    - appels typés de l'API dans les apps : « Écrits à la main (Recommandé) » ;
    - connexion du chauffeur sur la tablette : « Champs dans l'app ». Option non recommandée, choisie en sachant qu'elle demande une nouvelle ADR ;
  - mécanisme de cette connexion, question ouverte de la première version de cette ADR (PR #293), posée avec deux options, « A : champs lus par l'app » et « B : page Keycloak intégrée (Recommandé) » ; réponse écrite au choix, dans la conversation de travail avec l'agent `product-owner`, le 12 novembre 2026 : « B : page Keycloak intégrée (Recommandé) ».
- Remplace en partie :
  - ADR 0014, point 3, pour les seuls mots « client d'API généré depuis `openapi.yaml` » : les appels sont écrits à la main (décision 2). Le reste de l'ADR 0014 est inchangé, génération de code de Riverpod et de drift comprise ;
  - ADR 0040, section « Conséquences », « Mobile », puce « Mode kiosque : la page de connexion de Keycloak s'ouvre dans un onglet de navigateur ; la MDM doit autoriser ce navigateur, et lui seul, en plus de l'app » : la page de connexion de Keycloak s'affiche dans une vue web intégrée à l'écran de connexion de l'app, et aucun navigateur n'est autorisé dans le kiosque (décision 3).
- Inchangé : ADR 0040 entière, hors la puce « Mode kiosque » ci-dessus (flux permis du point 1, connexion directe par mot de passe refusée, règle « Rôles selon le flux » du point 3, assertion JWT signée par une clé de l'Android Keystore, rattachement par `azp`, révocation) ; ADR 0010 (matricule et mot de passe, aucun code SMS, déconnexion en fin de service ; le cœur n'expose aucune route de connexion pour les chauffeurs et ne voit jamais leur mot de passe) ; ADR 0014, point 4 (authentification hors file, mot de passe conservé nulle part sur l'appareil) ; ADR 0020 ; ADR 0021 (verrouillage, durées de session).
- Numérotation : 0055 était libre sur `main` et sur les branches distantes le 12 novembre 2026.

## Contexte

La deuxième vague de missions Codex (ADR 0054) pose le socle des deux apps Flutter. Trois choix n'étaient pas écrits, ou l'étaient autrement que ce que les missions demandent :

1. **Navigation.** Aucune ADR ne fixe le paquet de navigation. La mission 2 (issue #282) en a besoin pour la fabrique de routes commune et les gardes de session.
2. **Appels typés de l'API.** L'ADR 0014, point 3, prévoit un « client d'API généré depuis `openapi.yaml` ». Aucun générateur n'est retenu ni installé. Le contrat dépasse 340 Ko et les apps n'en utilisent qu'une partie.
3. **Connexion du chauffeur.** Le prototype (`docs/design/prototype/js/ecrans-chauffeur.js`, écran `c_connexion`) dessine un écran en deux panneaux : à gauche la marque, l'heure, le tricycle, la tablette et le rappel hors service ; à droite la bascule FR · WO, les champs « Matricule » et « Mot de passe », le bouton « Se connecter », les messages d'échec et d'absence de réseau. Or l'ADR 0040 (points 1 et 4, conséquence « Mobile ») fait saisir le matricule et le mot de passe sur la page de connexion de Keycloak, ouverte dans un onglet de navigateur (Custom Tab), par le flux du code d'autorisation avec PKCE, sur le client confidentiel de la tablette. La conformité recommandait cette page, aux couleurs de FIDJU, et s'oppose à la connexion directe par mot de passe (constat C12, issue #28 ; revue de la PR #48, question 1 ; revue de la PR #54, constat C26).

Le product owner titulaire a choisi les champs dans l'app, comme le prototype. Deux mécanismes réalisaient ce choix : l'un en respectait la lettre (champs de l'app, lus par son code, octroi par mot de passe), l'autre l'apparence (champs dans l'écran de l'app, servis par Keycloak). La première version de cette ADR lui a posé la question ; il a retenu le second, recommandé. L'avis de conformité sur la PR #293 (commit 231d6fe) juge ce mécanisme acceptable aux conditions reprises dans la décision 3.

## Décision

### 1. Navigation : go_router

1. Les deux apps naviguent avec **`go_router`** (paquet publié par l'équipe Flutter), version stable courante, figée par `pubspec.lock`.
2. Une fabrique de routes commune vit dans `mobile/shared/` ; chaque app déclare ses routes. Les redirections (session absente, service ouvert, tablette révoquée) sont des gardes qui lisent l'état Riverpod (ADR 0014) ; aucun écran ne décide seul de la navigation après une connexion ou une déconnexion. Ces gardes ne servent qu'à l'affichage : l'autorisation reste au cœur.
3. Aucun autre paquet de navigation (`auto_route`, `beamer`…) : refusé en revue, comme un autre gestionnaire d'état (ADR 0014).

### 2. Appels typés de l'API : écrits à la main, contrôlés contre le contrat

1. Les appels de l'API et leurs modèles sont **écrits à la main** dans `mobile/shared/` (et, pour les appels propres à une app, dans cette app), d'après `docs/api/openapi.yaml`. Le contrat reste la source de vérité : le code le suit, jamais l'inverse.
2. Chaque appel déclare un descripteur (`operationId`, méthode, chemin). Un **test de conformité** lit `docs/api/openapi.yaml` et **échoue** si une opération déclarée n'existe pas au contrat, ou n'a pas la même méthode et le même chemin. Il tourne dans la CI mobile.
3. Limite assumée : ce test ne vérifie pas les corps (champs, types, valeurs d'énumération). Les tests de chaque appel utilisent des exemples de requête et de réponse tirés du schéma du contrat, avec des données fictives seulement ; à toute évolution du contrat, l'architecte signale dans la pull request du contrat les opérations des apps touchées, et l'agent `mobile` met à jour les appels.
4. Aucun générateur de code client n'est ajouté. La génération de code de Riverpod et de drift (`build_runner`, ADR 0014) n'est pas concernée.

### 3. Connexion du chauffeur : page de Keycloak au thème FIDJU, intégrée à l'écran de l'app

**Principe.** Le chauffeur saisit son matricule et son mot de passe dans l'écran de connexion de l'app chauffeur, tel que le dessine le prototype (`c_connexion`), sans changer d'application ni voir de barre de navigateur.

**Mécanisme.**

1. **Écran.** Le panneau de gauche (marque, heure, tricycle, tablette, rappel hors service), la bascule FR · WO, le message « sans réseau » et le rappel de déconnexion en fin de service sont des éléments natifs de l'app. Le panneau de droite contient une **vue web intégrée** à l'app (WebView Android), sans barre d'adresse, qui affiche la page de connexion de Keycloak. L'écran de connexion et l'écran de déverrouillage portent `FLAG_SECURE`.
2. **Flux.** Celui de l'ADR 0040, inchangé : code d'autorisation avec PKCE `S256` sur le client confidentiel de la tablette ; échange du code et renouvellements authentifiés par l'assertion JWT signée par la clé de l'Android Keystore. La connexion directe par mot de passe reste refusée sur tous les clients.
3. **Thème FIDJU de Keycloak.** Il rend la page identique au panneau de droite du prototype : mêmes libellés, champs, bouton, couleurs de la charte, textes `fr` et `wo`. La langue choisie dans l'app est transmise à Keycloak (`ui_locales`) ; la langue `wo` est ajoutée au royaume. Le thème :
   - ne charge **aucune ressource externe** : la police Outfit et les images sont servies par Keycloak, sans service de polices ni réseau de diffusion, donc sans transfert à un tiers ;
   - ne contient aucun lien hors du royaume ni aucun secret ;
   - affiche des messages d'échec neutres, qui ne disent pas lequel des deux champs est faux, et un état « trop d'essais » (C26, point 2) ;
   - couvre aussi la page de changement du mot de passe initial ;
   - déclare le champ du mot de passe de type `password`.
4. **Règles de la vue web.** Ce sont elles qui portent la garantie du mécanisme.
   - a. **Aucune interface JavaScript.** Aucun appel à `addJavaScriptChannel`, `runJavaScript` ni `runJavaScriptReturningResult` (Flutter), ni à `addJavascriptInterface` ni `evaluateJavascript` (Android) dans l'app chauffeur. Aucune lecture du contenu de la page ni des champs. Contrôle statique en CI sur `mobile/chauffeur/` (code Dart et dossier `android/`), en plus des tests.
   - b. **TLS.** HTTPS seulement. Toute erreur de certificat annule le chargement et n'est jamais ignorée. Aucun contenu mixte, aucun accès aux fichiers ni aux contenus de l'appareil depuis la vue web.
   - c. **Navigation en liste blanche.** Les navigations du document principal ne sont admises que vers l'origine exacte de Keycloak configurée (lue dans la configuration gérée) et le chemin `/auth/realms/fidju/`. Les sous-ressources (feuilles de style, police, images du thème) ne sont admises que sur cette même origine, sous `/auth/realms/fidju/` et `/auth/resources/` (chemin des ressources du thème, comme dans la fiche d'essai, réglage C7). Sont refusés : toute autre adresse ou origine, les schémas `intent:`, `tel:`, `mailto:` et tout autre schéma, les nouvelles fenêtres, les téléchargements. Aucune activité externe n'est lancée depuis la page.
   - d. **Adresse de retour.** Valeur exacte déclarée sur le client de la tablette, interceptée par l'app avant tout chargement, jamais chargée. **Aucun filtre d'intention** n'est déclaré dans le manifeste pour son schéma : aucune autre app ne peut remettre un code à l'app. Le paramètre `state` et le vérificateur PKCE sont gardés en mémoire seulement ; `state` est vérifié au retour.
   - e. **Effacement de la session web.** Cookies, stockage web, cache et données de formulaire de la vue web sont effacés **avant chaque demande de connexion**, puisqu'un plantage ou un redémarrage peut sauter la déconnexion ; ils le sont aussi à chaque déconnexion (fin de service, « Ce n'est pas moi », expiration, révocation). Chaque demande porte `prompt=login`, déverrouillage compris.
   - f. **Saisie automatique.** La vue web est exclue du service de saisie automatique d'Android ; aucun mot de passe n'est proposé à l'enregistrement. Le service de saisie automatique et Samsung Pass sont désactivés par la MDM.
   - g. **Débogage.** Débogage de la vue web désactivé dans toute version publiée (recette comprise) ; admis seulement dans les versions de développement.
   - h. **Mises à jour.** La MDM laisse passer les mises à jour d'« Android System WebView », qui portent ses correctifs de sécurité.
   - i. **Réseau.** L'absence de réseau est détectée par l'app, qui affiche son propre message sans charger la page.
   - j. **Contrôles de l'app après l'échange du code.** Le jeton d'accès doit porter le rôle `DRIVER` et `azp` égal à l'identifiant du client de cette tablette ; au déverrouillage, `sub` doit aussi être celui de la session ouverte. Tout autre jeton est refusé : jetons effacés, session Keycloak fermée, message d'échec. Le cœur garde ses propres contrôles (ADR 0040, points 3 et 5).
5. **Kiosque.** La vue web fait partie de l'app : aucun navigateur n'est autorisé dans le kiosque, Chrome compris.
6. **Tests obligatoires** (app chauffeur) : configuration de la vue web (aucune interface JavaScript, débogage désactivé hors développement, saisie automatique exclue) ; contrôle statique de la règle 4 a ; adresse hors liste blanche refusée, schémas `intent:`, `tel:` et `mailto:` refusés, nouvelle fenêtre refusée ; erreur de certificat qui annule le chargement ; adresse de retour interceptée sans chargement, `state` erroné refusé ; effacement de la session web avant chaque demande et à chaque cas de déconnexion ; `prompt=login` présent dans chaque demande ; jeton sans `DRIVER`, avec un autre `azp`, ou avec un autre `sub` au déverrouillage, refusé ; mot de passe et jetons absents des journaux, des exceptions, de drift et de `shared_preferences` ; message « sans réseau » sans chargement de la page.

**Réglages exigés de chaque client de tablette.** `infra/scripts/controler-royaume-recette.sh` contrôle le fichier du royaume importé, qui ne contient aucun client de tablette : ces clients sont créés par le script d'enrôlement (ADR 0040, points 8 et 12). Son contrôle reste juste, mais il ne couvre pas les tablettes. Pour chaque client `fidju-tablette-*`, le script d'enrôlement pose, et une vérification **sur le royaume déployé** contrôle (relecture du client par l'API d'administration à la fin du script d'enrôlement, ou contrôle ajouté à `infra/recette/verifier.sh`, au choix de l'agent `devops`) :

- connexion directe par mot de passe fermée, flux implicite fermé ;
- code d'autorisation avec PKCE `S256` obligatoire ;
- authentification du client par JWT signé ES256, sans secret ;
- `fullScopeAllowed: false`, portée limitée à `DRIVER` et `TABLET` (ADR 0040, point 1) ;
- adresse de retour exacte, sans joker ;
- thème de connexion FIDJU.

**Écart à la RFC 8252, accepté par le product owner titulaire.** La RFC 8252 (« OAuth 2.0 for Native Apps », section 8.12) dit qu'une app native ne doit pas (« MUST NOT ») passer par une vue web intégrée pour la demande d'autorisation, parce que l'app peut lire ce qu'on y saisit. Le titulaire accepte cet écart en retenant B. Il est acceptable ici pour trois raisons, reprises de l'avis de conformité :

- l'app, Keycloak et la tablette ont le même exploitant : aucune app tierce n'est en jeu ;
- en kiosque, le chauffeur ne voit de toute façon aucune barre d'adresse à vérifier ;
- l'échange du code et chaque renouvellement exigent l'assertion signée par la clé de la tablette.

Le code de l'app pourrait techniquement lire le mot de passe : la garantie tient aux règles et aux tests ci-dessus, vérifiés en revue, et non à une barrière technique. La première version de cette ADR, sur laquelle le titulaire a répondu, formulait cet écart moins fermement (« demande un navigateur externe plutôt qu'une vue web intégrée ») : la formulation exacte est à lui rappeler dans la PR #293 avant la fusion. Le thème est à maintenir à chaque montée de version majeure de Keycloak.

**Exigences maintenues.**

- Le mot de passe n'est conservé nulle part sur l'appareil, pas même dans `flutter_secure_storage`, et n'apparaît dans aucun journal (ADR 0014, point 4). La connexion ne passe jamais par la file locale ; sans réseau, elle échoue avec un message clair (L1-ACC-02). Le déverrouillage (ADR 0021) demande donc aussi le réseau.
- Jetons émis sur le client de la tablette, stockés par `flutter_secure_storage` ; renouvellement avec l'assertion signée (ADR 0040, point 2). La mission 5 (`KeycloakTokenClient`, client identifié par un paramètre) devra admettre cette authentification du client pour la tablette.
- Matricule ni mémorisé ni prérempli ; message d'échec qui ne dit pas lequel des deux champs est faux (L1-ACC-02 ; C26).
- Mot de passe initial temporaire, changement à la première connexion et blocage progressif après échecs : faits par Keycloak, au thème FIDJU. La procédure reste à fixer : question 23 de `docs/api/README.md` (« Remise des identifiants initiaux ») et issue #28.
- Verrouillage après 30 minutes d'inactivité hors course (ADR 0021) : le chauffeur ressaisit son mot de passe sur la même page intégrée, avec `prompt=login` ; l'app vérifie `sub` (règle 4 j). Le cas d'un autre chauffeur qui se présente sur l'écran verrouillé relève de la story L1-ACC-02 et n'est pas tranché ici.
- Aucun secret dans le dépôt : ni le thème, ni le script d'enrôlement, ni l'app n'en contiennent ; la clé de la tablette reste dans l'Android Keystore (ADR 0040).
- Pas de double facteur pour le chauffeur : l'ADR 0020 ne vise que les rôles du back-office, et aucune ADR ne le demande pour le chauffeur. Un compte du back-office qui tenterait de se connecter sur la tablette passerait par son second facteur (ADR 0020) et recevrait un jeton sans rôle du back-office (portée limitée par client), refusé par l'app (règle 4 j). Le mécanisme retenu permettrait d'ajouter un double facteur au chauffeur plus tard.
- Le cœur n'expose aucune route de connexion pour les chauffeurs (ADR 0010).

**Options écartées.**

- **A. Champs lus par l'app, octroi par mot de passe** (« Direct Access Grants » de Keycloak, sur le client de la tablette authentifié par l'assertion signée). Elle respectait la lettre du choix. Écartée par le product owner titulaire. Motifs :
  - flux que le « OAuth 2.0 Security Best Current Practice » (RFC 9700) interdit (« MUST NOT ») et que le projet OAuth 2.1, non encore publié, retire ; Keycloak le propose encore, sans garantie de durée ;
  - le mot de passe passe par le code de l'app par conception (mémoire Dart, champ de saisie, requête construite par l'app) ;
  - Keycloak refuse cet octroi tant qu'une action requise est en attente : le changement du mot de passe initial aurait de toute façon demandé une page de Keycloak, donc une vue web ; un mot de passe définitif remis par le gestionnaire, connu de celui qui l'a créé, ne permettrait plus d'imputer sûrement au chauffeur les encaissements faits sous son nom (ADR 0012) ;
  - il fallait ouvrir la connexion directe par mot de passe sur les clients de tablette, et remplacer dans l'ADR 0040 la liste des flux permis et la phrase « Connexion directe par mot de passe refusée » du point 1, la parenthèse « flux code d'autorisation » de la règle « Rôles selon le flux » du point 3, et la puce « échange du code et renouvellement » de la conséquence « Mobile » ;
  - elle allait contre l'avis écrit de la conformité (C12, C26) et fermait la porte à un double facteur.
- **Champs natifs qui remplissent en arrière-plan le formulaire HTML de Keycloak** : le mot de passe passe par le code de l'app comme en A, et le mécanisme casse au moindre changement des pages de Keycloak.
- **Onglet de navigateur (Custom Tab) au thème FIDJU**, mécanisme précédent de l'ADR 0040 : il ne respecte ni la lettre ni l'apparence du choix (barre du navigateur visible, panneau de gauche masqué), et demande d'autoriser Chrome dans le kiosque, ce qui ouvre une voie de sortie.
- **Route de connexion du cœur relayant le mot de passe à Keycloak** : contraire à l'ADR 0010.
- **« OAuth 2.0 for First-Party Applications »** (projet de l'IETF, conçu pour une saisie native sans octroi par mot de passe) : pas un standard publié, et non proposé par la distribution standard de Keycloak 26 au moment de la rédaction (à revérifier). À réexaminer s'il le devient.

## Conséquences

- **Agent `mobile`** :
  - `go_router` et la fabrique de routes commune (mission 2) ; dans l'app chauffeur, liens profonds désactivés ; dans l'app passager, seuls les liens déclarés sont admis, sous les gardes ;
  - appels écrits à la main avec descripteurs et test de conformité (missions 3 et 7, puis toutes les missions qui ajoutent un appel) ; ni corps de requête ni en-tête `Authorization` dans les journaux, vérifié par des tests (missions 3 et 5) ;
  - écran de connexion du chauffeur avec la vue web intégrée, les règles 4 a à 4 j et les tests du point 6 de la décision 3 ; le paquet Flutter de vue web est nommé dans la mission, aucune autre dépendance ;
  - L1-ACC-02, verrouillage : vérifier sur Keycloak 26 si une reconnexion avec `prompt=login` ouvre une nouvelle session ; si oui, l'ancienne est fermée et la durée maximale de 12 heures (ADR 0021) n'est pas remise à zéro. Écran verrouillé sans réseau pendant un service : comportement à décrire dans la story.
- **Agent `design`** : le prototype (`c_connexion`) est déjà aligné sur le principe. Il fournit la maquette du thème Keycloak (panneau de droite, états d'échec, de « trop d'essais » et de changement du mot de passe initial), aux mesures de la tablette (zones tactiles de 64 dp, bouton principal de 72 dp), et relit les captures de la page servie par Keycloak dans l'app ; textes `wo` repris de `docs/design/textes-wolof.md` (clés `d.cnx.*`).
- **Agent `devops`** :
  - thème de connexion FIDJU déployé dans Keycloak, en développement et en recette, sans ressource externe ; langue `wo` ajoutée au royaume (`supportedLocales`) avec ses fichiers de messages ;
  - script d'enrôlement : réglages exigés de chaque client de tablette (ci-dessus), et leur vérification sur le royaume déployé ;
  - contrôle statique de la règle 4 a dans la CI mobile (`.github/workflows/mobile.yml`, les workflows étant interdits à Codex) ;
  - MDM : Chrome retiré de la liste autorisée du kiosque (`docs/backlog/actions/essai-tablette-mdm.md`, réglages C2 et C7) ; service de saisie automatique et Samsung Pass désactivés (C4) ; mises à jour d'« Android System WebView » autorisées (C2) ;
  - fiche d'essai : point 4 « Navigateur » de l'app d'essai (section 1.1), tests 5a et 5b réécrits pour la vue web : vue web limitée à Keycloak et `https://www.google.com` refusé, aucune activité externe lancée depuis la page, Chrome absent de la liste autorisée, puis connexion complète sans enregistrement du mot de passe (test 5b, toujours reporté au point 12 de l'ADR 0040) ;
  - `controler-royaume-recette.sh` : inchangé.
- **Agent `conformite`** : après la fusion, issue #28 et constats C12 et C26 mis à jour (page de Keycloak au thème FIDJU dans la vue web de l'app, règles de cette ADR) ; restent ouverts les règles de mot de passe du royaume, la procédure du mot de passe initial et du mot de passe oublié (question 23 ; C26, point 3), « Ce n'est pas moi » et la limite par adresse IP au frontal (revue de la PR #48). Revue de la mission 9 et du thème. Le thème ne charge rien chez un tiers : aucun nouveau destinataire au registre des traitements.
- **Agent `architecte`** : aucune évolution du contrat. Question 23 de `docs/api/README.md` à trancher avec la conformité, sans contrainte nouvelle.
- **Agent `product-owner`** : story L1-ACC-02 alignée sur la décision 3 ; `docs/backlog/lot-1.md`, question ouverte de L1-ACC-02 sur la remise du mot de passe initial : « question 17 » à remplacer par « question 23 » ; `docs/backlog/planning-lot-1.md` aligné sur la décision 2 ; rappel au titulaire, dans la PR #293, de la formulation exacte de l'écart à la RFC 8252.
- **Missions Codex** (`docs/codex/missions.md`) :
  - mission 2 : `go_router` confirmé, liens profonds selon ci-dessus ;
  - mission 3 : appels écrits à la main et test de conformité confirmés ;
  - mission 7 : appels du passager écrits à la main ;
  - mission 9 : **suspendue tant que cette ADR n'est pas fusionnée**, puis réécrite selon la décision 3 : panneau de gauche natif, vue web intégrée au panneau de droite, règles 4 a à 4 j et tests du point 6, faux authentificateur en test. Le thème Keycloak (agents `devops` et `design`), le contrôle statique en CI (agent `devops`) et l'authentificateur réel avec la clé du Keystore (vague 3) restent hors de la mission.
- La pull request de cette ADR porte le label `validation-humaine` (authentification).
