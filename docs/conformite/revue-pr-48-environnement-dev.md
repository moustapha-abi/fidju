# Revue conformité — PR #48 « Environnement de développement en une commande »

Agent `conformite` · 23 octobre 2026 · avis préparatoire, à valider par le product owner ; il ne remplace pas la relecture humaine ni l'accord écrit du product owner titulaire (ADR 0008).

## Périmètre

- PR #48 « feat(infra): environnement de développement en une commande (PostgreSQL, Keycloak, OSRM) », branche `lot0/infra-environnement-dev`, labels `validation-humaine` et `lot-0`, story L0-03 (issue #39).
- Revu au commit de tête `612790d`, sur la base `f598c19` (`git diff origin/main...HEAD`).
- Fichiers : `infra/docker-compose.yml`, `infra/.env.example`, `infra/README.md`, `infra/keycloak/realm-fidju.json`, `infra/postgres/initdb/100-fidju.sh`, `infra/scripts/check-stack.sh`, `infra/osrm/*`, `.github/workflows/infra.yml`.
- Référentiels : règles communes de l'équipe (fichier racine du dépôt), consignes de l'agent `devops`, ADR 0003, 0010 et 0011, `docs/api/openapi.yaml` (section « Sécurité et rôles », tag `account`, `x-roles`), dossier de conception (section 8), revues `revue-contrat-api-v1.md` et `revue-pr-22-arbitrages.md`, issues #27 (C11) et #28 (C12), OWASP Top 10 (2021), OWASP API Security Top 10 (2023), OWASP Mobile Top 10 (2024).
- Le royaume est lu tel qu'importé par Keycloak 26.7.5 : les réglages absents du fichier prennent les valeurs par défaut de Keycloak, qui comptent dans l'analyse (rôles par défaut, portées des clients, durées de session).
- Hors périmètre : la CI de la PR, encore en cours au moment de la revue ; la revue Codex.
- Aucune donnée personnelle réelle : comptes de test en `@fidju.test` (domaine réservé), coordonnées de lieux publics de Ziguinchor (Escale, aéroport).

## Suivi des constats des revues précédentes

| # | Statut | Ce que change la PR #48 |
| --- | --- | --- |
| C11 (#27) | Partiellement reflété, issue à garder ouverte | Une identité et un secret distincts par tablette, sans secret partagé entre tablettes ; jetons d'accès de 5 minutes ; pas de jeton de renouvellement en client credentials. L'authentification reste par secret partagé (`client-secret`) et non par JWT signé avec une clé de l'Android Keystore : acceptable en développement, la cible de #27 est inchangée et le README le dit. Le refus par défaut des routes autres que `submitPositions` et `getTabletReportingConfig` relève du cœur (à tester dès L0-04). Brute force : la protection de Keycloak porte sur les comptes utilisateurs, pas sur les secrets des clients ; argument de plus pour la clé par appareil. |
| C12 (#28) | Partiellement traité, issue à garder ouverte | Fait : code d'autorisation avec PKCE `S256` obligatoire sur `fidju-driver-app` et `fidju-backoffice` ; connexion directe par mot de passe refusée sur les trois clients des apps, contrôlée par `check-stack.sh` ; blocage temporaire et progressif (`permanentLockout: false`, 10 échecs, puis attente croissante de 1 à 15 minutes par défaut, compteur remis à zéro après 12 heures). Un tiers qui connaît un matricule peut encore retarder un chauffeur de 15 minutes par série d'essais : à compléter en recette par une limite par adresse IP au proxy. Reste ouvert : aucune politique de mot de passe dans le royaume, mot de passe initial temporaire non traité (comptes de test en `temporary: false`, normal en développement), durées de session non réglées sur `fidju-driver-app`. Le README envisage d'autoriser la connexion directe sur `fidju-driver-app` si l'app affiche son propre formulaire : la conformité s'y oppose (C12, OAuth 2.1), voir question 1. |
| B7 | Inchangé, et aggravé par C20 | Durées de session de la tablette non fixées (réglages par défaut du royaume : 30 minutes d'inactivité, 10 heures au plus). Les jetons hors ligne (C20) permettent d'échapper à ces durées. |
| R12 | Complété | Traitements de Keycloak à porter au registre (L0-07) : comptes et identifiants des chauffeurs et du back-office, journaux de connexion (adresse IP, identifiant) une fois activés (R18), identité des tablettes. |

## Nouveaux constats

### Bloquant avant mise en production

| # | Emplacement | Constat et impact | Règle |
| --- | --- | --- | --- |
| B10 | `realm-fidju.json` : `fullScopeAllowed: true` sur tous les clients ; README, « Double facteur du back-office » ; flux navigateur par défaut | **Le rôle d'un jeton ne dit pas par quel client il a été obtenu, et le double facteur du back-office se contourne.** Chaque client délivre tous les rôles de royaume du compte, avec la même audience `fidju-backend` : un compte `ADMIN` obtient un jeton `ADMIN` par `fidju-driver-app` (client public, page de connexion Keycloak) ou par `fidju-dev-cli`, et le cœur ne voit que le rôle et l'audience. Le double facteur est prévu compte par compte (action requise `CONFIGURE_TOTP`) ; or le flux navigateur par défaut ne demande l'OTP qu'aux comptes qui l'ont configuré : un compte non enrôlé, ou qui supprime son OTP depuis la console de compte (C21), se connecte par mot de passe seul. Si l'OTP était ensuite lié au seul client du back-office, l'app chauffeur deviendrait une porte d'entrée sans double facteur vers un jeton `ADMIN`. À corriger dans le royaume de recette : portée de rôles par client (`fullScopeAllowed: false` et rôles associés : `fidju-passenger-app` → `PASSENGER`, `fidju-driver-app` → `DRIVER`, `fidju-backoffice` → `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN`, tablettes → `TABLET`) ; OTP exigé par le flux (étape requise, et non conditionnelle) pour tout compte qui porte un rôle du back-office, quel que soit le client ; le cœur vérifie le client émetteur (`azp`) contre une liste par environnement et par rôle, et refuse `fidju-dev-cli` hors profil de développement. Recommandé dès ce royaume de développement, pour que le cœur et les apps soient construits contre la bonne configuration et que `check-stack.sh` le vérifie. | Dossier §8 « mot de passe et double facteur pour le back-office » ; ADR 0010 ; OWASP API2, API5 |

### À corriger au lot 1

| # | Emplacement | Constat et impact | Règle |
| --- | --- | --- | --- |
| C20 | Rôle composite `default-roles-fidju` (créé à l'import, il contient `offline_access`) ; portées facultatives par défaut des clients ; `revokeRefreshToken` absent | **Jetons hors ligne et renouvellement sans rotation.** Toute personne qui connaît un matricule et son mot de passe peut dérouler le flux PKCE de `fidju-driver-app` avec `scope=offline_access` et obtenir un jeton de renouvellement hors ligne : il survit à la durée maximale de session, à la déconnexion par le point de fin de session et reste valable 30 jours d'inactivité, sans durée maximale. Sur une tablette partagée, c'est contraire à l'ADR 0010 (déconnexion obligatoire, expiration d'une session laissée ouverte) et à B7. Les jetons de renouvellement des clients publics ne tournent pas : un jeton copié reste réutilisable. Correction : retirer `offline_access` des rôles par défaut et la portée `offline_access` des clients des apps ; `revokeRefreshToken: true` et `refreshTokenMaxReuse: 0` ; durées de session sur `fidju-driver-app` dès qu'elles sont fixées (question 2 de la revue de la PR #22). | ADR 0010 ; OWASP API2 ; OWASP Mobile M3 |
| C21 | Rôles par défaut `manage-account` et `view-profile` (console de compte `/realms/fidju/account`) ; `loginWithEmailAllowed: true` | **Console de compte ouverte et identifiant de connexion supplémentaire.** Chauffeurs et utilisateurs du back-office peuvent modifier eux-mêmes leur nom et leur adresse électronique, consulter leurs sessions et supprimer leur OTP (B10). L'identité d'un chauffeur est gérée par l'administrateur et rattachée au dossier chauffeur : une modification par l'intéressé désynchronise Keycloak et le cœur. La connexion par adresse électronique ajoute un identifiant que l'ADR 0010 ne prévoit pas (le matricule). Correction : retirer `manage-account` des rôles par défaut (ou désactiver la console de compte), attributs du profil modifiables par l'administrateur seulement, `loginWithEmailAllowed: false`. | ADR 0010 ; OWASP API5 |
| C22 | Compte de service `fidju-backend` : `manage-users`, `view-users`, `query-users` de `realm-management` ; description « obtention des jetons des passagers » | **Le secret du cœur vaut administration de tous les comptes.** `manage-users` permet de créer et supprimer tout compte, d'en changer le mot de passe et de lui attribuer n'importe quel rôle de royaume, `ADMIN` compris. C'est nécessaire à `createUser`, mais une faille du cœur ou une fuite du secret donne la main sur le back-office. À prévoir : secret dans le coffre du serveur seulement, rotation documentée, jamais journalisé ; chaque appel d'administration Keycloak inscrit au journal d'audit (dossier §8) ; restriction par les permissions fines d'administration de Keycloak 26 si possible. Pour l'ADR de la connexion passager par code SMS : si le mécanisme retenu est l'échange de jeton avec usurpation d'identité (`impersonation`), ce droit doit être limité aux comptes `PASSENGER` dans Keycloak, et non par le seul code du cœur ; sinon la règle de l'ADR 0010 (« aucun jeton n'est délivré par code SMS à un compte qui a un autre rôle que `PASSENGER` ») ne tient qu'à l'absence de faille du cœur. | ADR 0010 ; OWASP API5 ; règles communes, « Points de contrôle humains » (secrets) |

### Remarques

| # | Emplacement | Constat |
| --- | --- | --- |
| R13 | Ensemble de la PR | Points vérifiés conformes : aucun secret réel, valeurs préfixées `dev-` et signalées comme publiques dans `.env.example`, le README et le royaume (`${…}` seulement dans le JSON) ; `infra/.env` ignoré par git (`.gitignore`, règle `.env` et `.env.*` sauf `.env.example`), seul `.env.example` suivi ; ports PostgreSQL, Keycloak et OSRM publiés sur `127.0.0.1` seulement, port de gestion 9000 de Keycloak non publié ; rôle applicatif `fidju` sans privilège de superutilisateur, propriétaire de sa seule base ; base `keycloak` séparée, créée depuis `template0`, rôle `keycloak` sans accès à `fidju` ; mots de passe passés à psql en variables et non dans le texte SQL ; télémétrie TimescaleDB coupée ; sept rôles conformes aux `x-roles` du contrat ; inscription libre, réinitialisation par courriel et « se souvenir de moi » désactivés (tablette partagée) ; jetons d'accès de 5 minutes ; aucun flux implicite ; client `fidju-dev-cli` marqué « développement uniquement » ; extrait OSM vérifié par somme MD5. |
| R14 | `docker-compose.yml`, ancre `x-env-files` | Toutes les variables sont injectées dans tous les conteneurs : `osrm-download` (image tierce, en root, accès à Internet) reçoit le mot de passe du superutilisateur, l'administration Keycloak et les secrets des tablettes ; `postgres` reçoit ceux de Keycloak. Sans effet ici (valeurs publiques), mais le schéma ne doit pas être repris : en recette, variables par service, secrets par fichier ou secret Docker, variables obligatoires sans valeur par défaut (`${VAR:?}`). |
| R15 | `.github/workflows/infra.yml` | Conformes : `permissions: contents: read`, déclenchement `pull_request` (et non `pull_request_target`), aucun secret utilisé, aucun jeton ni mot de passe affiché par `check-stack.sh`, pile et volumes détruits en fin de job, cache limité à la PR qui l'a créé. À aligner sur `backend.yml` (déjà sur `main`) : actions épinglées par empreinte de commit (`actions/checkout`, `actions/cache` sont en `@v4`) et `persist-credentials: false` sur `checkout`. Images épinglées par étiquette, pas par empreinte : suffisant en développement, empreinte (`@sha256:`) recommandée pour les images de recette et de production. |
| R16 | `postgres/initdb/100-fidju.sh` | La base `keycloak` garde le droit `CONNECT` de `PUBLIC` : le rôle `fidju` peut s'y connecter (sans lire les tables). Ajouter `REVOKE ALL ON DATABASE keycloak FROM PUBLIC`, par symétrie. En recette : séparer le rôle des migrations Flyway (propriétaire du schéma) du rôle d'exécution du cœur (lecture et écriture des données seulement), pour limiter l'effet d'une injection SQL (OWASP A03). Le superutilisateur est joignable sur `127.0.0.1` avec un mot de passe public : acceptable en développement seulement. |
| R17 | Ports sur `127.0.0.1` | Ils protègent du réseau local, pas d'une page web visitée par le développeur (rebond DNS vers `localhost:8180`, compte d'administration connu). Sans enjeu tant que la pile ne contient que des données fictives : ne jamais y charger une copie de données de recette ou de production. |
| R18 | Royaume : `eventsEnabled` et `adminEventsEnabled` absents | Journaux de connexion et d'administration désactivés. En recette et en production : les activer, avec une durée de conservation, et les porter au registre (adresse IP, identifiant). Ils sont la seule trace des échecs de connexion et des changements de rôles. |
| R19 | `fidju-driver-app`, `redirectUris` et `post.logout.redirect.uris` : `sn.fidju.chauffeur:/*` | Adresse de retour à motif : en recette, adresse exacte, alignée sur l'identifiant de l'app chauffeur (PR #49). Avec PKCE obligatoire, le risque d'interception du code reste faible. |
| R20 | README, « Keycloak » : matricule mis en minuscules | Le cœur doit comparer `employeeNumber` et le nom d'utilisateur Keycloak sans tenir compte de la casse (ou stocker la forme normalisée), sinon un chauffeur peut être rattaché au mauvais dossier ou à aucun. |

## Risque de reprise en recette ou en production

La PR présente cette configuration comme de développement, et le dit. Mais le nom du royaume (`fidju`), la structure des clients et le `docker-compose.yml` seront naturellement le point de départ de la recette. Rien n'empêche techniquement cette reprise. Liste de ce qui ne doit pas passer tel quel :

| Élément | Développement (cette PR) | Exigence en recette et en production |
| --- | --- | --- |
| Mode de Keycloak | `start-dev`, HTTP | `start`, TLS, nom d'hôte fixe, en-têtes du proxy réglés |
| `sslRequired` | `external` | `all` |
| Variables | `.env.example` chargé d'office, valeurs publiques par défaut | `.env.example` jamais chargé ; variables obligatoires sans valeur par défaut, secrets posés par un humain hors du dépôt (R14) |
| Administration Keycloak | `admin` / `dev-keycloak-admin`, royaume `master` | compte d'amorçage supprimé, comptes nominatifs avec double facteur, console d'administration non exposée publiquement |
| Clients et comptes de développement | `fidju-dev-cli`, six comptes de test, trois tablettes `dev` | absents ; le cœur refuse `azp = fidju-dev-cli` hors profil de développement (B10) |
| Portée des rôles | `fullScopeAllowed: true` partout | rôles par client (B10) |
| Double facteur du back-office | facultatif, compte par compte | exigé par le flux pour tout rôle du back-office (B10) |
| Mots de passe | aucune politique | politique issue de #28, mot de passe initial temporaire |
| Sessions et renouvellement | durées par défaut, `offline_access`, pas de rotation | C20, B7 |
| Console de compte, connexion par courriel | ouvertes | C21 |
| Authentification des tablettes | secret partagé par tablette | clé propre à l'appareil (#27) |
| Adresses de retour | `localhost`, motifs | adresses exactes (R19) |
| Journaux Keycloak | désactivés | activés, avec durée de conservation (R18) |

Recommandation : un royaume de recette dans un fichier distinct, et un contrôle de CI qui refuse dans ce fichier tout client en `-dev`, tout compte de test, `directAccessGrantsEnabled: true`, `fullScopeAllowed: true` et `sslRequired` différent de `all`.

## Questions à arbitrer par le product owner

1. **Formulaire de connexion de l'app chauffeur** (question ouverte du README) : recommandation : garder la page de connexion Keycloak, ouverte par l'onglet de navigateur intégré (Custom Tabs), aux couleurs de FIDJU, en français et en wolof ; ne pas autoriser la connexion directe par mot de passe sur `fidju-driver-app` (C12, #28). À trancher avec l'architecte et l'agent mobile, avant le codage de L1-ACC-02.
2. **Double facteur du back-office (B10)** : recommandation : obligatoire pour les quatre rôles du back-office dès la recette, imposé par le flux et non compte par compte.
3. Les questions 2 (session de la tablette) de la revue de la PR #22 et la remise du mot de passe initial (#28) restent ouvertes ; les valeurs choisies seront à reporter dans le royaume de recette.

## Conclusion

La PR répond aux points de base : aucun secret réel, ports limités au poste, rôle applicatif sans superutilisateur, base Keycloak séparée, PKCE `S256` obligatoire et connexion directe refusée sur les clients des apps, blocage temporaire et progressif, identité distincte par tablette. Elle fait avancer #28 (PKCE, blocage progressif), sans le clore.

Les faiblesses tiennent surtout aux valeurs par défaut de Keycloak que le royaume ne surcharge pas : rôles non restreints par client et double facteur contournable (B10), jetons hors ligne contraires à l'ADR 0010 (C20), console de compte ouverte (C21). Elles sont sans conséquence en développement, mais c'est contre ce royaume que le cœur et les apps vont être écrits, et c'est lui qui servira de modèle à la recette.

## Avis sur la fusion de la PR #48

**`conforme avec réserves`**, au sens de la fusion de cet environnement de développement (et non de la recette ni de la production). Réserves :

1. **C20, dans cette PR** : retirer `offline_access` des rôles par défaut du royaume (ou la portée `offline_access` des clients `fidju-driver-app`, `fidju-backoffice` et `fidju-passenger-app`). La configuration actuelle contredit l'ADR 0010 et risque d'être reprise par l'app chauffeur en cours de construction (PR #49).
2. **Reprise en recette, dans cette PR** : ajouter au README (section « Comptes de test » ou « Variables ») une mention « à ne pas reprendre en recette ni en production » qui renvoie au tableau ci-dessus.
3. **Issues** : une issue pour B10 et pour chacun des constats C21 et C22, ouverte avant la fusion ; #27 et #28 restent ouvertes.
4. **CI verte sur le commit de tête** : c'est la preuve des critères d'acceptation de L0-03 (démarrage complet de la pile, extensions, routage OSRM), encore en cours au moment de la revue.
5. Boucle de revue Codex terminée et accord écrit du product owner titulaire avant la fusion (ADR 0008).

Recommandations non bloquantes pour cette PR : portée des rôles par client dès le développement (B10), console de compte et connexion par courriel (C21), R14 à R20, en particulier l'épinglage des actions par empreinte et `persist-credentials: false` (R15).
