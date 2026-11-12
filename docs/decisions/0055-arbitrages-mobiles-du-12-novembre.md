# 0055 — Arbitrages mobiles du 12 novembre : navigation, appels de l'API et connexion du chauffeur

- Statut : acceptée
- Date : 12 novembre 2026
- Décideur : Moustapha, product owner titulaire. Réponses écrites du 12 novembre 2026, données au choix parmi les options proposées pendant la préparation de la deuxième vague de missions Codex (PR #290, `docs/codex/missions.md`), puis à la question ouverte de la première version de cette ADR (PR #293) :
  - navigation des apps Flutter : « go_router (Recommandé) » ;
  - appels typés de l'API dans les apps : « Écrits à la main (Recommandé) » ;
  - connexion du chauffeur sur la tablette : « Champs dans l'app ». Option non recommandée, choisie en sachant qu'elle demande une nouvelle ADR ;
  - mécanisme de cette connexion, au choix entre les mécanismes A (champs natifs et octroi par mot de passe) et B (page de Keycloak intégrée à l'app) : « B : page Keycloak intégrée (Recommandé) ».
- Remplace en partie :
  - ADR 0014, point 3, pour les seuls mots « client d'API généré depuis `openapi.yaml` » : les appels sont écrits à la main (décision 2). Le reste de l'ADR 0014 est inchangé, génération de code de Riverpod et de drift comprise ;
  - ADR 0040, section « Conséquences », « Mobile », puce « Mode kiosque : la page de connexion de Keycloak s'ouvre dans un onglet de navigateur ; la MDM doit autoriser ce navigateur, et lui seul, en plus de l'app » : la page de connexion de Keycloak s'affiche dans une vue web intégrée à l'écran de connexion de l'app, et aucun navigateur n'est autorisé dans le kiosque (décision 3).
- Inchangé : ADR 0010 (matricule et mot de passe, aucun code SMS, déconnexion en fin de service ; le cœur n'expose aucune route de connexion pour les chauffeurs et ne voit jamais leur mot de passe), ADR 0014, point 4 (authentification hors file, mot de passe conservé nulle part sur l'appareil), ADR 0021 (verrouillage, durées de session), ADR 0040 hors la puce ci-dessus, point 1 compris (client confidentiel par tablette, code d'autorisation avec PKCE, connexion directe par mot de passe refusée, assertion JWT signée par une clé de l'Android Keystore, rattachement par `azp`, révocation).
- Numérotation : 0055 était libre sur `main` et sur les branches distantes le 12 novembre 2026.

## Contexte

La deuxième vague de missions Codex (ADR 0054) pose le socle des deux apps Flutter. Trois choix n'étaient pas écrits, ou l'étaient autrement que ce que les missions demandent :

1. **Navigation.** Aucune ADR ne fixe le paquet de navigation. La mission 2 (issue #282) en a besoin pour la fabrique de routes commune et les gardes de session.
2. **Appels typés de l'API.** L'ADR 0014, point 3, prévoit un « client d'API généré depuis `openapi.yaml` ». Aucun générateur n'est retenu ni installé. Le contrat dépasse 340 Ko et les apps n'en utilisent qu'une partie.
3. **Connexion du chauffeur.** Le prototype (`docs/design/prototype/js/ecrans-chauffeur.js`, écran `c_connexion`) dessine un écran en deux panneaux : à gauche la marque, l'heure, le tricycle, la tablette et le rappel hors service ; à droite la bascule FR · WO, les champs « Matricule » et « Mot de passe », le bouton « Se connecter », les messages d'échec et d'absence de réseau. Or l'ADR 0040 (points 1 et 4, conséquence « Mobile ») fait saisir le matricule et le mot de passe sur la page de connexion de Keycloak, ouverte dans un onglet de navigateur (Custom Tab), par le flux du code d'autorisation avec PKCE, sur le client confidentiel de la tablette. La conformité recommande cette page, aux couleurs de FIDJU, et s'oppose à la connexion directe par mot de passe (constat C12, issue #28 ; revue de la PR #48, question 1 ; revue de la PR #54, constat C26). Le royaume de développement refuse la connexion directe sur les clients des apps et des tablettes, et `infra/scripts/controler-royaume-recette.sh` la refuse sur tout client de la recette.

Le product owner titulaire a choisi les champs dans l'app, comme le prototype. Deux mécanismes réalisaient ce choix : l'un en respectait la lettre (champs de l'app, lus par son code, octroi par mot de passe), l'autre l'apparence (champs dans l'écran de l'app, servis par Keycloak). La première version de cette ADR lui a posé la question ; il a retenu le second, recommandé.

## Décision

### 1. Navigation : go_router

1. Les deux apps naviguent avec **`go_router`** (paquet publié par l'équipe Flutter), version stable courante, figée par `pubspec.lock`.
2. Une fabrique de routes commune vit dans `mobile/shared/` ; chaque app déclare ses routes. Les redirections (session absente, service ouvert, tablette révoquée) sont des gardes qui lisent l'état Riverpod (ADR 0014) ; aucun écran ne décide seul de la navigation après une connexion ou une déconnexion.
3. Aucun autre paquet de navigation (`auto_route`, `beamer`…) : refusé en revue, comme un autre gestionnaire d'état (ADR 0014).

### 2. Appels typés de l'API : écrits à la main, contrôlés contre le contrat

1. Les appels de l'API et leurs modèles sont **écrits à la main** dans `mobile/shared/` (et, pour les appels propres à une app, dans cette app), d'après `docs/api/openapi.yaml`. Le contrat reste la source de vérité : le code le suit, jamais l'inverse.
2. Chaque appel déclare un descripteur (`operationId`, méthode, chemin). Un **test de conformité** lit `docs/api/openapi.yaml` et **échoue** si une opération déclarée n'existe pas au contrat, ou n'a pas la même méthode et le même chemin. Il tourne dans la CI mobile.
3. Limite assumée : ce test ne vérifie pas les corps (champs, types, valeurs d'énumération). Les tests de chaque appel utilisent des exemples de requête et de réponse tirés du schéma du contrat ; à toute évolution du contrat, l'architecte signale dans la pull request du contrat les opérations des apps touchées, et l'agent `mobile` met à jour les appels.
4. Aucun générateur de code client n'est ajouté. La génération de code de Riverpod et de drift (`build_runner`, ADR 0014) n'est pas concernée.

### 3. Connexion du chauffeur : page de Keycloak au thème FIDJU, intégrée à l'écran de l'app

**Principe.** Le chauffeur saisit son matricule et son mot de passe dans l'écran de connexion de l'app chauffeur, tel que le dessine le prototype (`c_connexion`), sans changer d'application ni voir de barre de navigateur.

**Mécanisme.**

1. **Écran.** Le panneau de gauche (marque, heure, tricycle, tablette, rappel hors service), la bascule FR · WO, le message « sans réseau » et le rappel de déconnexion en fin de service sont des éléments natifs de l'app. Le panneau de droite contient une **vue web intégrée** à l'app (WebView Android), sans barre d'adresse, qui affiche la page de connexion de Keycloak.
2. **Thème FIDJU.** Un thème de connexion Keycloak rend cette page identique au panneau de droite du prototype : mêmes libellés, champs, bouton, couleurs de la charte, police Outfit servie par Keycloak (aucune police chargée d'un service tiers), textes `fr` et `wo`. La langue choisie dans l'app est transmise à Keycloak (`ui_locales`) ; la langue `wo` est ajoutée au royaume. Le même thème couvre les pages d'échec, de blocage après trop d'essais et de changement du mot de passe initial.
3. **Flux.** Celui de l'ADR 0040, inchangé : code d'autorisation avec PKCE sur le client confidentiel de la tablette ; échange du code et renouvellements authentifiés par l'assertion JWT signée par la clé de l'Android Keystore. L'adresse de retour est interceptée par l'app dans la vue web et n'est jamais chargée. La connexion directe par mot de passe reste refusée sur tous les clients.
4. **Session de Keycloak dans la vue web.** Chaque demande de connexion porte `prompt=login`. À chaque déconnexion (fin de service, « Ce n'est pas moi », expiration, révocation), l'app efface les cookies et le stockage de la vue web, en plus des jetons (ADR 0014, point 4), pour qu'aucune session ne serve au chauffeur suivant.
5. **Règles de code de la vue web.** Aucune interface JavaScript exposée à la page (`addJavascriptInterface` ou équivalent du paquet Flutter), aucun script injecté ni évalué, aucune lecture du contenu de la page ou des champs ; navigation limitée à l'adresse de Keycloak du royaume configurée, toute autre adresse refusée ; aucun enregistrement des mots de passe ni saisie automatique (thème et réglages de la vue web) ; débogage de la vue web désactivé hors développement. L'absence de réseau est détectée par l'app, qui affiche son propre message sans charger la page.
6. **Tests obligatoires** : aucune interface JavaScript ni injection de script (test sur la configuration de la vue web et contrôle statique du code de l'app chauffeur) ; cookies et stockage de la vue web effacés à chaque cas de déconnexion ; `prompt=login` présent dans chaque demande ; navigation hors de Keycloak refusée ; adresse de retour interceptée sans chargement ; mot de passe et jetons absents des journaux, des exceptions, de drift, de `shared_preferences` ; message « sans réseau » sans chargement de la page.
7. **Kiosque.** La vue web fait partie de l'app : aucun navigateur n'est autorisé dans le kiosque, Chrome compris.

**Risque résiduel, accepté.** La RFC 8252 (« OAuth 2.0 for Native Apps ») demande un navigateur externe plutôt qu'une vue web intégrée, parce qu'une app pourrait lire ce qu'on y saisit. Le risque visé est celui d'une app tierce ; ici l'app, le serveur d'identité et la tablette appartiennent au même exploitant, en kiosque. Le code de l'app **pourrait** techniquement lire le mot de passe : la garantie tient aux règles et aux tests des points 5 et 6, vérifiés en revue, non à une barrière technique. Le thème est à maintenir à chaque montée de version majeure de Keycloak.

**Exigences maintenues.**

- Le mot de passe n'est conservé nulle part sur l'appareil, pas même dans `flutter_secure_storage`, et n'apparaît dans aucun journal (ADR 0014, point 4). La connexion ne passe jamais par la file locale ; sans réseau, elle échoue avec un message clair (L1-ACC-02).
- Jetons émis sur le client de la tablette, stockés par `flutter_secure_storage` ; renouvellement avec l'assertion signée (ADR 0040, point 2). La mission 5 (`KeycloakTokenClient`, client identifié par un paramètre) devra admettre cette authentification du client pour la tablette.
- Matricule ni mémorisé ni prérempli ; champ du mot de passe jamais proposé à l'enregistrement ; message d'échec qui ne dit pas lequel des deux champs est faux (L1-ACC-02 ; C26).
- Mot de passe initial temporaire, changement à la première connexion et blocage progressif après échecs : faits par Keycloak, au thème FIDJU. La question 17 du contrat et l'issue #28 restent à trancher, sans contrainte nouvelle.
- Verrouillage après 30 minutes d'inactivité hors course (ADR 0021) : le chauffeur ressaisit son mot de passe sur la même page intégrée ; l'app vérifie que le compte authentifié est celui de la session ouverte. Le cas d'un autre chauffeur qui se présente sur l'écran verrouillé relève de la story L1-ACC-02 et n'est pas tranché ici.
- Aucun secret dans le dépôt : ni le thème, ni le script d'enrôlement, ni l'app n'en contiennent ; la clé de la tablette reste dans l'Android Keystore (ADR 0040).
- Pas de double facteur pour le chauffeur : l'ADR 0020 ne vise que les rôles du back-office, et aucune ADR ne le demande pour le chauffeur. Le mécanisme retenu permettrait d'en ajouter un plus tard.
- Le cœur n'expose aucune route de connexion pour les chauffeurs (ADR 0010).

**Options écartées.**

- **A. Champs natifs et octroi par mot de passe** (« Direct Access Grants » de Keycloak, sur le client de la tablette authentifié par l'assertion signée). Elle respectait la lettre du choix. Écartée par le product owner titulaire, pour ces motifs :
  - flux interdit par le « OAuth 2.0 Security Best Current Practice » (RFC 9700) et retiré d'OAuth 2.1 ; Keycloak le propose encore, sans garantie de durée ;
  - le mot de passe passe par le code de l'app (mémoire Dart, champ de saisie, requête construite par l'app) ;
  - Keycloak refuse cet octroi tant qu'une action requise est en attente : le mot de passe initial temporaire, avec changement à la première connexion, aurait demandé un mécanisme hors de Keycloak, par le cœur (contraire à l'ADR 0010) ou par la console de compte (fermée, constat C21) ;
  - elle remplaçait l'ADR 0040, point 1, et demandait une exception dans `controler-royaume-recette.sh` ;
  - elle allait contre l'avis écrit de la conformité (C12, C26) et fermait la porte à un double facteur.
- **Champs natifs qui remplissent en arrière-plan le formulaire HTML de Keycloak** : le mot de passe passe par le code de l'app comme en A, et le mécanisme casse au moindre changement des pages de Keycloak.
- **Onglet de navigateur (Custom Tab) au thème FIDJU**, mécanisme précédent de l'ADR 0040 : il ne respecte ni la lettre ni l'apparence du choix (barre du navigateur visible, panneau de gauche masqué), et demande d'autoriser Chrome dans le kiosque.
- **Route de connexion du cœur relayant le mot de passe à Keycloak** : contraire à l'ADR 0010.
- **« OAuth 2.0 for First-Party Applications »** (projet de l'IETF, conçu pour une saisie native sans octroi par mot de passe) : pas un standard publié, et non proposé par la distribution standard de Keycloak 26 au moment de la rédaction (à revérifier). À réexaminer s'il le devient.

## Conséquences

- **Agent `mobile`** : `go_router` et la fabrique de routes commune (mission 2) ; appels écrits à la main avec descripteurs et test de conformité (missions 3 et 7, puis toutes les missions qui ajoutent un appel) ; écran de connexion du chauffeur avec la vue web intégrée, les règles et les tests de la décision 3 (points 4 à 6) ; effacement des cookies et du stockage de la vue web ajouté à chaque chemin de déconnexion (fin de service, « Ce n'est pas moi », expiration, révocation). Le paquet Flutter de vue web est nommé dans la mission ; aucune autre dépendance.
- **Agent `design`** : le prototype (`c_connexion`) est déjà aligné sur le principe. Il fournit la maquette du thème Keycloak (panneau de droite, états d'échec, de blocage après trop d'essais et de changement du mot de passe initial), aux mesures de la tablette (zones tactiles de 64 dp, bouton principal de 72 dp), et relit les captures de la page servie par Keycloak dans l'app ; textes `wo` repris de `docs/design/textes-wolof.md` (clés `d.cnx.*`).
- **Agent `devops`** : thème de connexion FIDJU déployé dans Keycloak, en développement et en recette, avec la police Outfit servie par Keycloak ; langue `wo` ajoutée au royaume (`supportedLocales`) avec ses fichiers de messages ; thème de connexion appliqué aux clients de tablette et adresse de retour de l'app déclarée sur ces clients (script d'enrôlement) ; Chrome retiré de la liste autorisée du kiosque ; tests 5a et 5b de `docs/backlog/actions/essai-tablette-mdm.md` adaptés (aucun navigateur ouvrable ; connexion complète dans la vue web, sans enregistrement du mot de passe). `controler-royaume-recette.sh` est inchangé.
- **Agent `conformite`** : revue de cette ADR (authentification) avant sa fusion ; mise à jour de sa position sur C12 et C26 (vue web intégrée au lieu de l'onglet de navigateur) ; revue de la mission 9 et du thème.
- **Agent `architecte`** : aucune évolution du contrat ; `docs/api/README.md`, question 17 (mot de passe initial), à trancher avec la conformité, sans contrainte nouvelle.
- **Agent `product-owner`** : story L1-ACC-02 alignée sur la décision 3 ; `docs/backlog/planning-lot-1.md` aligné sur la décision 2.
- **Missions Codex** (`docs/codex/missions.md`) :
  - mission 2 : `go_router` confirmé ;
  - mission 3 : appels écrits à la main et test de conformité confirmés ;
  - mission 7 : appels du passager écrits à la main ;
  - mission 9 : **suspendue tant que cette ADR n'est pas fusionnée**, puis réécrite selon la décision 3 : panneau de gauche natif, vue web intégrée au panneau de droite, règles et tests des points 4 à 6, faux authentificateur en test. Le thème Keycloak (agents `devops` et `design`) et l'authentificateur réel avec la clé du Keystore (vague 3) restent hors de la mission.
- La pull request de cette ADR porte le label `validation-humaine` (authentification).
