# 0055 — Arbitrages mobiles du 12 novembre : navigation, appels de l'API et connexion du chauffeur

- Statut : acceptée pour les décisions 1 et 2 ; décision 3 : principe retenu, mécanisme à confirmer (question ouverte au product owner titulaire, voir la décision 3).
- Date : 12 novembre 2026
- Décideur : Moustapha, product owner titulaire. Réponses écrites du 12 novembre 2026, données au choix parmi les options proposées par l'agent `product-owner` pendant la préparation de la deuxième vague de missions Codex (PR #290, `docs/codex/missions.md`) :
  - navigation des apps Flutter : « go_router (Recommandé) » ;
  - appels typés de l'API dans les apps : « Écrits à la main (Recommandé) » ;
  - connexion du chauffeur sur la tablette : « Champs dans l'app ». Option non recommandée, choisie en sachant qu'elle demande une nouvelle ADR.
- Remplace en partie :
  - ADR 0014, point 3, pour les seuls mots « client d'API généré depuis `openapi.yaml` » : les appels sont écrits à la main (décision 2). Le reste de l'ADR 0014 est inchangé, génération de code de Riverpod et de drift comprise ;
  - ADR 0040, section « Conséquences », « Mobile », puce « Mode kiosque : la page de connexion de Keycloak s'ouvre dans un onglet de navigateur ; la MDM doit autoriser ce navigateur, et lui seul, en plus de l'app » : la saisie se fait dans l'écran de connexion de l'app (décision 3) ;
  - sous condition, ADR 0040, point 1, phrase « Connexion directe par mot de passe refusée » : remplacée seulement si le product owner titulaire retient le mécanisme A de la décision 3.
- Inchangé : ADR 0010 (matricule et mot de passe, aucun code SMS, déconnexion en fin de service ; le cœur n'expose aucune route de connexion pour les chauffeurs et ne voit jamais leur mot de passe), ADR 0014, point 4 (authentification hors file, mot de passe conservé nulle part sur l'appareil), ADR 0021 (verrouillage, durées de session), ADR 0040 hors les deux points ci-dessus (client confidentiel par tablette, assertion JWT signée par une clé de l'Android Keystore, rattachement par `azp`, révocation).
- Numérotation : 0055 était libre sur `main` et sur les branches distantes le 12 novembre 2026.

## Contexte

La deuxième vague de missions Codex (ADR 0054) pose le socle des deux apps Flutter. Trois choix n'étaient pas écrits, ou l'étaient autrement que ce que les missions demandent :

1. **Navigation.** Aucune ADR ne fixe le paquet de navigation. La mission 2 (issue #282) en a besoin pour la fabrique de routes commune et les gardes de session.
2. **Appels typés de l'API.** L'ADR 0014, point 3, prévoit un « client d'API généré depuis `openapi.yaml` ». Aucun générateur n'est retenu ni installé. Le contrat dépasse 340 Ko et les apps n'en utilisent qu'une partie.
3. **Connexion du chauffeur.** Le prototype (`docs/design/prototype/js/ecrans-chauffeur.js`, écran `c_connexion`) dessine un écran en deux panneaux : à gauche la marque, l'heure, le tricycle, la tablette et le rappel hors service ; à droite la bascule FR · WO, les champs « Matricule » et « Mot de passe », le bouton « Se connecter », les messages d'échec et d'absence de réseau. Or l'ADR 0040 (points 1 et 4, conséquence « Mobile ») fait saisir le matricule et le mot de passe sur la page de connexion de Keycloak, ouverte dans un onglet de navigateur (Custom Tab), par le flux du code d'autorisation avec PKCE, sur le client confidentiel de la tablette. La conformité recommande cette page, aux couleurs de FIDJU, et s'oppose à la connexion directe par mot de passe (constat C12, issue #28 ; revue de la PR #48, question 1 ; revue de la PR #54, constat C26). Le royaume de développement refuse la connexion directe sur les clients des apps et des tablettes, et `infra/scripts/controler-royaume-recette.sh` la refuse sur tout client de la recette.

Le product owner titulaire a choisi les champs dans l'app, comme le prototype. Ce choix fixe un principe ; le mécanisme qui le réalise reste à choisir entre deux options qui n'ont ni la même portée ni les mêmes risques (décision 3).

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

### 3. Connexion du chauffeur : champs dans l'écran de l'app

**Principe retenu.** Le chauffeur saisit son matricule et son mot de passe dans l'écran de connexion de l'app chauffeur, tel que le dessine le prototype (`c_connexion`), sans changer d'application ni voir de barre de navigateur. Le panneau de gauche, la bascule FR · WO, l'état « sans réseau » et le rappel de déconnexion en fin de service sont des éléments natifs de l'app.

**Mécanisme : à confirmer.** Deux mécanismes respectent ce principe. Le premier respecte la lettre du choix (les champs sont ceux de l'app, lus par son code) ; le second en respecte l'apparence (les champs sont dans l'écran de l'app, mais servis par Keycloak, et le code de l'app ne lit pas le mot de passe).

#### Mécanisme A : champs natifs et octroi par mot de passe (« Direct Access Grants » de Keycloak)

Les champs sont des widgets Flutter. L'app envoie le matricule et le mot de passe au point de jeton de Keycloak (`grant_type=password`), sur le client confidentiel de la tablette, authentifié par l'assertion JWT signée de l'ADR 0040. Keycloak rend les jetons du chauffeur, avec le client de la tablette dans `azp`.

- **Ce qui est gardé.** Rattachement du jeton `DRIVER` à la tablette (`azp`) et révocation (ADR 0040) ; seule une tablette enrôlée peut présenter un mot de passe, puisque chaque requête exige l'assertion signée par sa clé ; le cœur ne voit pas le mot de passe (ADR 0010) ; blocage progressif de Keycloak après échecs, qui s'applique aussi à cet octroi (à vérifier lors de l'essai sur la version déployée).
- **Risques et coûts.**
  - Flux déconseillé : le « OAuth 2.0 Security Best Current Practice » (RFC 9700) dit qu'il ne doit pas être utilisé, et OAuth 2.1 le retire. Keycloak le propose encore, sans garantie de durée.
  - Le mot de passe passe par le code de l'app (mémoire Dart, champ de saisie, requête HTTP construite par l'app). Toute fuite par un journal, un rapport d'erreur, un message d'exception ou un outil de débogage devient possible ; seules la revue et les tests l'empêchent.
  - **Mot de passe initial temporaire impossible tel quel** : Keycloak refuse cet octroi tant qu'une action requise est en attente (changement du mot de passe à la première connexion). Il faudrait soit remettre au chauffeur un mot de passe définitif, en personne, soit construire un changement de mot de passe hors de Keycloak, qui ferait passer le mot de passe par le cœur (contraire à l'ADR 0010) ou rouvrirait la console de compte (fermée, constat C21). La question 17 du contrat et l'issue #28 en dépendent.
  - Remplace l'ADR 0040, point 1 (« Connexion directe par mot de passe refusée ») : l'octroi est activé sur chaque client de tablette par le script d'enrôlement, et la règle « aucune connexion directe par mot de passe » de `controler-royaume-recette.sh` reçoit une exception limitée aux clients `fidju-tablette-<tabletId>`.
  - Va contre l'avis écrit de la conformité (C12, C26) : une nouvelle revue de conformité est nécessaire, avec ses conditions.
  - Un double facteur ajouté plus tard ne se ferait pas par ce flux.
- **Garde-fous obligatoires si A est retenu** : mot de passe effacé du contrôleur de saisie dès la requête partie, jamais copié dans un état Riverpod persistant, jamais dans une exception, un journal ni un rapport d'erreur (tests sur `debugPrint`, exceptions et requêtes simulées) ; aucune autre route que le point de jeton de Keycloak ne reçoit le mot de passe ; octroi ouvert sur les seuls clients de tablette, jamais sur `fidju-passenger-app` ni `fidju-backoffice`.

#### Mécanisme B : page de Keycloak au thème FIDJU, intégrée à l'écran de l'app (recommandé)

Le panneau de droite de l'écran de connexion contient une vue web intégrée à l'app (WebView Android), sans barre d'adresse, qui affiche la page de connexion de Keycloak. Un thème de connexion FIDJU la rend identique au panneau du prototype : mêmes libellés, champs, bouton, couleurs, police Outfit servie par Keycloak, textes `fr` et `wo`. Le flux reste celui de l'ADR 0040 : code d'autorisation avec PKCE, échange du code et renouvellements authentifiés par l'assertion signée de la tablette.

- **Ce qui est gardé.** ADR 0040 entière, hors la puce « Mode kiosque » remplacée ; ADR 0010 ; aucune exception dans `controler-royaume-recette.sh` ; mot de passe initial temporaire et changement à la première connexion faits par les pages de Keycloak, au même thème ; blocage progressif et messages d'échec neutres de Keycloak ; un double facteur resterait possible plus tard.
- **Risques et coûts.**
  - La RFC 8252 (« OAuth 2.0 for Native Apps ») demande un navigateur externe plutôt qu'une vue web intégrée, parce qu'une app pourrait lire ce qu'on y saisit. Le risque visé est celui d'une app tierce ; ici l'app, le serveur d'identité et la tablette appartiennent au même exploitant, en kiosque. Il reste vrai que le code de l'app **pourrait** lire le mot de passe : la garantie tient à des règles de code vérifiées en revue et par des tests (ci-dessous), non à une barrière technique.
  - Session de Keycloak dans la vue web : sur une tablette partagée, un cookie de session laissé en place connecterait le chauffeur suivant au nom du précédent. Les cookies et le stockage de la vue web sont effacés à chaque déconnexion, et chaque demande de connexion porte `prompt=login`.
  - Un thème Keycloak à écrire et à maintenir (modèles et feuille de style), à reprendre à chaque montée de version majeure de Keycloak, et la langue `wo` à ajouter au royaume (`supportedLocales`).
  - Écart avec la recommandation de la conformité, qui préférait l'onglet de navigateur (Custom Tab) : à confirmer par sa revue. En contrepartie, Chrome n'a plus à être autorisé dans le kiosque, ce qui retire une voie de sortie (test 5a de la fiche d'essai).
- **Règles de la vue web** : aucune interface JavaScript exposée à la page (`addJavascriptInterface`), aucun script injecté, aucune lecture du contenu de la page ; navigation limitée à l'adresse de Keycloak du royaume, l'adresse de retour interceptée par l'app et jamais chargée ; aucun enregistrement des mots de passe ni saisie automatique ; débogage de la vue web désactivé hors développement ; l'absence de réseau est détectée par l'app, qui affiche son propre message sans charger la page.

#### Ce qui ne change pas, quel que soit le mécanisme

- Le mot de passe n'est conservé nulle part sur l'appareil, pas même dans `flutter_secure_storage`, et n'apparaît dans aucun journal (ADR 0014, point 4). La connexion ne passe jamais par la file locale ; sans réseau, elle échoue avec un message clair (L1-ACC-02).
- Jetons émis sur le client de la tablette, stockés par `flutter_secure_storage` ; renouvellement avec l'assertion signée (ADR 0040, point 2). La mission 5 (`KeycloakTokenClient`, client identifié par un paramètre) devra admettre cette authentification du client pour la tablette.
- Matricule ni mémorisé ni prérempli ; champ du mot de passe jamais proposé à l'enregistrement ; message d'échec qui ne dit pas lequel des deux champs est faux (L1-ACC-02 ; C26).
- Verrouillage après 30 minutes d'inactivité hors course (ADR 0021) : le chauffeur ressaisit son mot de passe par le même mécanisme ; l'app vérifie que le compte authentifié est celui de la session ouverte. Le cas d'un autre chauffeur qui se présente sur l'écran verrouillé relève de la story L1-ACC-02 et n'est pas tranché ici.
- Aucun secret dans le dépôt : ni le thème, ni le script d'enrôlement, ni l'app n'en contiennent ; la clé de la tablette reste dans l'Android Keystore (ADR 0040).
- Pas de double facteur pour le chauffeur : l'ADR 0020 ne vise que les rôles du back-office, et aucune ADR ne le demande pour le chauffeur.
- Le cœur n'expose aucune route de connexion pour les chauffeurs (ADR 0010). Une route du cœur qui relaierait le mot de passe à Keycloak est écartée.

#### Pistes écartées

- **Champs natifs qui remplissent en arrière-plan le formulaire HTML de Keycloak** : le mot de passe passe par le code de l'app comme en A, et le mécanisme casse au moindre changement des pages de Keycloak.
- **Onglet de navigateur (Custom Tab) au thème FIDJU**, mécanisme actuel de l'ADR 0040 : il ne respecte ni la lettre ni l'apparence du choix (barre du navigateur visible, panneau de gauche masqué).
- **« OAuth 2.0 for First-Party Applications »** (projet de l'IETF, conçu pour une saisie native sans octroi par mot de passe) : pas un standard publié, et non proposé par la distribution standard de Keycloak 26 au moment de la rédaction (à revérifier). À réexaminer s'il le devient.

#### Question ouverte au product owner titulaire

« Champs dans l'app » veut-il dire :

- **A.** des champs de l'app, lus par son code, avec l'octroi par mot de passe (lettre du choix ; flux retiré d'OAuth 2.1, contraire à l'avis de la conformité, mot de passe initial temporaire à revoir) ;
- **B.** des champs affichés dans l'écran de l'app, identiques au prototype, servis par Keycloak dans une vue web intégrée (apparence du choix ; le code de l'app ne lit pas le mot de passe, ADR 0040 gardée).

**Recommandation de l'architecte : B.** Le chauffeur voit le même écran ; le mot de passe initial temporaire, le blocage et un éventuel double facteur restent dans Keycloak ; l'ADR 0040 et le contrôle du royaume de recette restent valables ; le risque propre à B (vue web intégrée) est borné par des règles de code testables et par le kiosque.

## Conséquences

- **Agent `mobile`** : `go_router` et la fabrique de routes commune (mission 2) ; appels écrits à la main avec descripteurs et test de conformité (missions 3 et 7, puis toutes les missions qui ajoutent un appel) ; écran de connexion du chauffeur selon le mécanisme confirmé, avec les tests de la décision 3 (mot de passe absent des journaux, des exceptions, de drift, de `shared_preferences` et de `flutter_secure_storage` ; et, en B, cookies effacés à la déconnexion, navigation hors de Keycloak refusée, aucune interface JavaScript).
- **Agent `design`** : le prototype (`c_connexion`) est déjà aligné sur le principe. En B, il fournit la maquette du thème Keycloak (panneau de droite, états d'échec, de blocage et de changement du mot de passe initial) et relit les captures de la page servie par Keycloak dans l'app ; textes `wo` repris de `docs/design/textes-wolof.md` (clés `d.cnx.*`).
- **Agent `devops`** : en B, thème de connexion FIDJU déployé dans Keycloak (développement et recette), langue `wo` ajoutée au royaume, adresse de retour de l'app déclarée sur les clients de tablette ; Chrome retiré de la liste autorisée du kiosque et tests 5a et 5b de `docs/backlog/actions/essai-tablette-mdm.md` adaptés. En A, octroi par mot de passe activé par le script d'enrôlement sur les seuls clients de tablette, exception correspondante dans `controler-royaume-recette.sh`, liste autorisée du kiosque réduite à l'app.
- **Agent `conformite`** : revue de cette ADR (authentification) avant sa fusion ; mise à jour de sa position sur C12, C26 et l'issue #28 selon le mécanisme confirmé ; revue de la mission 9.
- **Agent `architecte`** : à la réponse du product owner titulaire, statut de la décision 3 mis à jour par une ADR courte qui consigne le mécanisme retenu ; section « Sécurité et rôles » du contrat et `docs/api/README.md` (question 17) alignés si A est retenu.
- **Agent `product-owner`** : `docs/backlog/planning-lot-1.md` (« client d'API généré du contrat ») et la story L1-ACC-02 alignés sur les décisions 2 et 3.
- **Missions Codex** (`docs/codex/missions.md`) :
  - mission 2 : `go_router` confirmé ;
  - mission 3 : appels écrits à la main et test de conformité confirmés ;
  - mission 7 : appels du passager écrits à la main ;
  - mission 9 : **suspendue tant que cette ADR n'est pas fusionnée**, puis réécrite selon le mécanisme confirmé. L'interface de l'authentificateur, la machine d'état, le panneau de gauche et l'état « sans réseau » ne dépendent pas du mécanisme ; le contenu du panneau de droite en dépend.
- La pull request de cette ADR porte le label `validation-humaine` (authentification).
