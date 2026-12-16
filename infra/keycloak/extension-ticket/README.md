# Extension Keycloak « ticket passager »

Story L1-ACC-01, issue #669 (suite de #512), partie 1. Décisions : ADR 0077 (mécanisme B) et ADR 0086 (choix techniques). Version de Keycloak : **26.7.5** (celle de `infra/docker-compose.yml` et `infra/recette/compose.yaml`).

## Ce que fait l'extension

Après la vérification du code SMS, le cœur signe un **ticket** (JWS ES256, usage unique, 60 s) et le présente, par le réseau interne, au point de jeton du royaume : `POST /realms/<royaume>/protocol/openid-connect/token`, `grant_type=password`, `client_id=fidju-passenger-app`. Le flux « direct grant » de ce client est remplacé par un flux dédié qui ne contient que l'authentificateur `fidju-passenger-ticket` (« Ticket passager FIDJU »). Il ne lit **jamais** `username`, `password`, `totp` : un mot de passe valide sans ticket est refusé. Si le ticket et le compte sont bons, Keycloak rend un jeton d'accès et un jeton de renouvellement comme pour toute connexion (avec `scope=offline_access`, une session hors ligne).

Rien n'est embarqué dans le jar : JDK (ES256, SHA-256) et classes de Keycloak (Jackson, SPI). La clé privée n'existe jamais côté Keycloak ; la configuration ne porte que des clés publiques.

## Contrat du ticket (pour l'agent `backend`)

**Paramètre** : un seul champ de formulaire, `fidju_ticket` (`application/x-www-form-urlencoded`), avec `grant_type=password` et `client_id=fidju-passenger-app`. Deux valeurs, une valeur vide ou aucune : refus. Taille maximale : 2048 caractères.

**Forme** : JWS compact `en-tête.charge.signature`, trois segments Base64url sans bourrage.

| En-tête | Règle |
| --- | --- |
| `alg` | `ES256` exactement. `none`, `HS256`, `RS256`, `ES384`, etc. : refusés |
| `kid` | **Empreinte RFC 7638 (SHA-256) de la clé publique**, Base64url sans bourrage : SHA-256 de `{"crv":"P-256","kty":"EC","x":"…","y":"…"}` (membres dans cet ordre, coordonnées sur 32 octets). Un `kid` inconnu est refusé |
| `crit` | interdit |

Signature : `R‖S` sur 64 octets (format JWS, pas DER), courbe P-256, SHA-256.

| Revendication | Règle |
| --- | --- |
| `iss` | texte, égal au réglage `issuer` |
| `aud` | **une seule chaîne**, égale au réglage `audience` (propre à ce flux). Une liste, même d'une valeur : refusée |
| `sub` | **identifiant Keycloak du compte** (pas le numéro de téléphone) : 1 à 64 caractères `A-Za-z0-9-` |
| `iat`, `exp` | entiers en secondes, entre 1 et 253 402 300 799. `0`, négatifs, décimaux, hors bornes : refusés |
| `jti` | texte de 1 à 128 caractères `A-Za-z0-9._~-`, **unique** : usage unique |

Toutes obligatoires. Autres revendications : ignorées. Doublon de clé JSON ou donnée après le document : refusés. Dates : `exp - iat` au plus **60 s** (et `exp > iat`) ; tolérance d'horloge de **5 s** (`iat` au plus 5 s dans le futur, `exp` dépassé d'au plus 5 s). Ces bornes sont fixées dans le code, pas réglables.

**Réponse en cas de refus** : HTTP 400, `{"error":"invalid_grant","error_description":"<code>"}`.

| `error_description` | Sens |
| --- | --- |
| `fidju_ticket_refused` | tout refus portant sur le ticket (absent, mal formé, signature, algorithme, clé, dates, rejeu, client autre, compte inconnu…). Le motif précis n'est pas rendu |
| `fidju_account_not_passenger` | ticket authentique, mais le compte n'a pas exactement `PASSENGER` (voir « Rôles ») |
| `fidju_account_disabled` | ticket authentique, compte passager désactivé |
| `fidju_account_action_required` | ticket authentique, compte passager avec une action requise (non contournée) |

Les codes sur le compte ne sont rendus **qu'après** la vérification complète du ticket (signature, revendications, dates, usage unique). Tout autre `error` (`invalid_request`, `invalid_scope`, `not_allowed`, 5xx) vient de Keycloak : pour le cœur, c'est « autre raison », donc `502 IDENTITY_PROVIDER_ERROR` dans `verifyOtp`. Un ticket authentique est **consommé** même si le compte est refusé ensuite.

**Pour le cœur** : fabriquer un ticket neuf pour chaque échange, juste avant de le présenter ; ne jamais le renvoyer à l'app ni l'écrire dans un journal ; ne pas rejouer un ticket après un échec (un rejeu est refusé).

## Rôles : « exactement PASSENGER »

Rôles **effectifs** du compte : rôles directs, rôles des groupes et de leurs groupes parents, rôles composites développés, rôle par défaut du royaume développé aussi. Le compte est passager si cet ensemble est `PASSENGER` plus, au plus, `offline_access` et le rôle par défaut du royaume (`default-roles-<royaume>`), tous trois **rôles de royaume**. Tout rôle de client, tout autre rôle (`uma_authorization`, `DRIVER`, `ADMIN`…), un compte de service : refus `fidju_account_not_passenger`, **avant** le contrôle du compte désactivé (un compte du personnel reçoit le même motif, actif ou non). Un `default-roles-…` qui contiendrait autre chose provoque donc le refus, du fait de ses rôles développés. Un graphe de plus de 1000 rôles est refusé.

## Usage unique, y compris après un redémarrage

Comment Keycloak 26.7.5 garde ses objets à usage unique (`SingleUseObjectProvider`) : en mémoire (cache Infinispan), sauf les clés finissant par `.revoked`, que le fournisseur recopie en base ; le fournisseur en base complet (`jpa`) n'existe que si la fonction `stateless` (préversion) est activée, ce qui n'est pas le cas. Un `jti` mis en mémoire est donc **perdu au redémarrage**.

**Choix** (le plus simple qui tienne) : le `jti` est consommé de façon atomique en mémoire (`putIfAbsent`, durée = fin de validité + tolérance), et **tout ticket émis avant le démarrage du serveur (+ 5 s de tolérance) est refusé**. Un ticket déjà utilisé avant un redémarrage a nécessairement un `iat` antérieur au démarrage : il est refusé même s'il est encore dans sa durée de validité. Pas de dépendance à la persistance interne de Keycloak, qui change d'une version à l'autre.

Conséquence assumée : un ticket émis juste avant un redémarrage de Keycloak est refusé même jamais utilisé ; le code SMS est déjà consommé, le passager en redemande un (ADR 0086, « Panne de Keycloak »). Pendant les 5 premières secondes après le démarrage, les tickets sont refusés de la même façon. Limite : valable pour **un seul serveur Keycloak** ; une grappe sans cache partagé demanderait une mémoire commune des `jti`.

## Configuration

Dans le royaume : un flux d'authentification de premier niveau, une seule exécution `Ticket passager FIDJU` en `REQUIRED`, et sa configuration ; puis le client `fidju-passenger-app` avec « Direct access grants » activé et, dans ses réglages d'avancé, la substitution de flux (`authenticationFlowBindingOverrides.direct_grant`) vers ce flux. Le flux du royaume n'est pas touché : les autres clients gardent leur connexion et leur protection contre la force brute. L'essai (`essai/essayer-ticket.sh`) montre la création complète par l'API d'administration.

| Réglage | Sens |
| --- | --- |
| `issuer` | valeur exacte de `iss` |
| `audience` | valeur exacte de `aud`, propre au flux |
| `client_id` | seul client qui peut présenter un ticket : `fidju-passenger-app`. Un autre client lié au flux par erreur est refusé |
| `public_keys` | une ou plusieurs clés publiques, séparées par `##` : X.509 SubjectPublicKeyInfo DER en Base64 standard, courbe P-256 |

**Réglage obligatoire du client : `fullScopeAllowed: false`**, avec une portée (scope mappings) limitée aux rôles `PASSENGER` et `offline_access`. Raison : les rôles du compte ne sont contrôlés qu'à l'échange. Sans cette limite, un passager déjà connecté (session hors ligne) à qui l'on donne ensuite le rôle `ADMIN` obtiendrait, au renouvellement, un jeton d'accès portant `ADMIN`. Avec la portée limitée, le jeton renouvelé ne porte jamais autre chose ; l'essai le prouve.

**Fermé par défaut** : aucune clé, ou **une seule** entrée invalide (Base64, non EC, autre courbe) : aucun ticket n'est accepté. Un réglage `issuer`, `audience` ou `client_id` vide : idem.

**Rotation** : mettre les deux clés (`ancienne##nouvelle`), faire signer le cœur avec la nouvelle, puis retirer l'ancienne. Générer une paire (la clé privée reste chez le cœur, hors du dépôt) :

```bash
openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -out cle-ticket.pem   # privée : au cœur seul
openssl pkey -in cle-ticket.pem -pubout -outform DER | openssl base64 -A             # publique : valeur de public_keys
```

## Journaux et événements

Ni ticket, ni jeton, ni nom d'utilisateur, ni numéro n'est écrit par l'extension. Un refus produit un événement `LOGIN_ERROR` dont le champ `error` est le seul motif : `fidju_ticket_<motif>` (`bad_signature`, `replayed`, `expired`, `issued_before_start`, `unknown_key`, `no_valid_key`…) ou `fidju_account_<motif>` (`not_passenger`, `disabled`, `action_required`). Les refus portant sur le ticket ne portent pas d'identifiant de compte (`userId="null"`). Les seuls refus `fidju_account_*` portent l'**identifiant Keycloak opaque** du compte (`userId`), jamais son nom. Keycloak journalise aussi l'adresse IP de l'appelant : ce sera celle du cœur, puisque c'est lui qui présente le ticket, pas celle du téléphone du passager.

À savoir : **Keycloak lui-même** écrit le nom d'utilisateur dans certains de ses événements d'erreur, notamment après une authentification réussie (constaté : `scope=offline_access` demandé par un compte sans le rôle `offline_access`, `error="not_allowed"`). D'où le nom d'utilisateur opaque exigé par l'ADR 0086 : sans lui, le numéro irait au journal.

## Essayer

```bash
# Tests unitaires du validateur et des règles (JUnit 5) : logique pure, sans Keycloak
cd infra/keycloak/extension-ticket && ./mvnw verify

# En CI : workflow « Keycloak ticket passager » (tests, image, essai). En local, avec Docker :
docker build --tag fidju-keycloak-ticket:ci infra/keycloak/extension-ticket
infra/keycloak/extension-ticket/essai/essayer-ticket.sh --image fidju-keycloak-ticket:ci --sortie resultats.md

# En local, sans Docker : distribution Keycloak décompressée et jar de l'extension (JDK 21 requis)
infra/keycloak/extension-ticket/essai/essayer-ticket.sh --distribution /chemin/keycloak-26.7.5 \
  --jar infra/keycloak/extension-ticket/target/fidju-keycloak-ticket.jar --sortie resultats.md
```

L'essai démarre un Keycloak éphémère (`start-dev`, base H2 jetable), crée le royaume `essai-ticket-passager` (jamais un royaume `fidju`) avec des clés, mots de passe et comptes jetables et fictifs, rejoue chaque critère de l'issue et chaque garde-fou, puis détruit tout. Il redémarre Keycloak pour le rejeu. Un écart fait échouer le script ; le tableau (≈ 105 contrôles) est écrit dans `--sortie` et dans le résumé du job. Ports : `FIDJU_ESSAI_PORT` (18081 par défaut). Il demande `curl`, `jq`, `openssl`, `perl`, et `docker` ou `java`.

## Montée de version de Keycloak

L'interface « authentificateur » de Keycloak est **interne** (`KC-SERVICES0047` au démarrage : « may change without notice »). À chaque montée de version :

1. changer d'un seul geste `keycloak.version` du `pom.xml`, l'image du `Dockerfile` (étiquette et condensé) et `infra/docker-compose.yml` : le workflow refuse des versions différentes. La recette n'a plus de version à elle : elle déploie l'image construite depuis ce `Dockerfile` ;
2. vérifier que les `provided` du `pom.xml` suivent la distribution (Jackson, `jakarta.ws.rs-api`) ;
3. laisser la CI refaire les tests et l'essai ; tout écart se corrige avant la fusion, jamais en assouplissant l'essai.

## Développement (partie 2a) et reste à faire

Fait dans l'environnement de développement (`infra/docker-compose.yml`, `infra/keycloak/realm-fidju.json`, `infra/keycloak/demarrer-dev.sh`) :

- image de cette extension utilisée par le service `keycloak` ; flux `fidju-ticket-passager` lié au client `fidju-passenger-app` ; `fullScopeAllowed: false`, portée `PASSENGER` et `offline_access` ; autres modes de connexion fermés ;
- `default-roles-fidju` vidé (constat C21 corrigé, `offline_access` absent) ; `offline_access` donné aux comptes passagers de test et retiré des autres clients ;
- durées 30 jours d'inactivité et 90 jours au plus sur la session hors ligne de ce client, plafond du back-office inchangé ; journal des connexions gardé 90 jours en base ;
- clé publique par la variable `FIDJU_KC_PASSENGER_TICKET_PUBLIC_KEYS` (vide par défaut, fermé sans clé), paire générée sur le poste par `infra/scripts/generer-cle-ticket.sh` ; `iss` et `aud` par `FIDJU_ACCOUNT_PASSENGER_TICKET_ISSUER` et `_AUDIENCE`, mêmes noms que le cœur ;
- essai rejouable sur le vrai royaume : `infra/scripts/essayer-connexion-passager.sh`.

Fait dans la recette (partie 2b, `infra/recette/compose.yaml`, `infra/recette/keycloak/demarrer.sh` ; détail dans `infra/recette/README.md`, « Connexion du passager ») : image de l'extension construite par le workflow « Recette » et désignée par empreinte ; mêmes réglages qu'en développement, posés à chaque démarrage sur un royaume déjà peuplé comme sur un premier import ; `default-roles` vide, `offline_access` retiré des autres clients ; session hors ligne de 30 et 90 jours, journal des connexions de 90 jours ; prénom et nom facultatifs ; clés publiques dans le secret facultatif `passager_ticket_cles_publiques` (vide : fermé), geste humain dans `docs/backlog/actions/recette-cle-ticket-passager.md` ; essai en CI : `infra/scripts/essayer-connexion-passager-recette.sh`.

Reste à faire :

- câblage du cœur en recette (clé privée, émetteur, audience, adresse interne) ;
- journal d'administration : durée à décider par le product owner ;
- nom d'utilisateur opaque (#671, partie 3) ;
- débit du point de jeton à limiter (chaque requête anonyme, ticket absent ou faux, écrit un événement) : valeur à décider ;
- journaux du conteneur à 30 jours au plus ;
- adresse IP du passager : Keycloak ne voit que celle du cœur (le ticket est présenté par le cœur) ; à traiter avec le cœur ;
- déconnexion, suppression et désactivation (L1-ACC-03). L'essai de l'extension en donne déjà un premier constat : compte désactivé ou supprimé, jeton hors ligne refusé ; déconnexion par le point de fin de session avec le jeton hors ligne, session bien révoquée ;
- la protection contre la force brute de Keycloak ne s'applique pas à ce flux (ni mot de passe ni identifiant à deviner, et un compte verrouillé sur un autre flux n'est pas refusé ici) ; la limite des essais de code est celle du cœur.
