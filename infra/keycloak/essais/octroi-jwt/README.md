# Essai : l'octroi par assertion JWT (RFC 7523) de Keycloak 26.7.5 peut-il remplacer l'authentificateur sur mesure ?

Issue #590. ADR 0077, décision 2 : l'octroi par assertion JWT remplace l'extension Java « s'il est stable, sans préversion, dans la version de Keycloak en service (26.7.5), et seulement s'il applique tous les garde-fous de la décision 1 ». Cet essai le vérifie. Il **expose** ce qu'on obtient ; il ne tranche rien (la décision revient au product owner, sur proposition de l'architecte).

> **État de l'essai : il n'a pas encore tourné.** Il a été écrit sans démon Docker ni accès à Maven Central, d'après la lecture des sources de Keycloak à l'étiquette `26.7.5` (fichiers et lignes cités plus bas). Le script est contrôlé par `bash -n` et `shellcheck`, et la fabrication des tickets (signature RS256 vérifiée avec openssl) a été essayée à part. **La première exécution réelle est celle de la CI** (workflow `Essai octroi JWT`, résumé du job) : tant qu'elle n'a pas eu lieu, les résultats ci-dessous sont des *attendus d'après les sources*, pas des constats. Un écart entre l'attendu et l'obtenu fait échouer le job et le tableau dit lequel : il faut alors corriger l'attendu (ou le script), puis relire cette page.

## Ce qui est essayé

Le script `essayer-octroi-jwt.sh` :

1. démarre un Keycloak éphémère avec la même image que `infra/docker-compose.yml` (version exacte lue dans ce fichier, jamais `latest`), en `start-dev`, base H2 jetable, port local `18080` ;
2. crée par l'API d'administration un royaume **d'essai** `essai-octroi-jwt` (jamais un royaume `fidju`, `realm-fidju.json` et `infra/recette/` ne sont pas touchés) ;
3. y crée les rôles `PASSENGER`, `DRIVER`, `ADMIN`, des comptes de test, un fournisseur d'identité `jwt-authorization-grant` configuré avec une **clé publique de TEST** générée à la volée par openssl (RSA 2048), et les clients de test ;
4. fabrique et signe des tickets (la clé privée de test ne quitte pas le dossier temporaire du script), les échange au point de jeton avec `grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer`, et compare chaque résultat à l'attendu ;
5. écrit le tableau (sortie standard, résumé du job GitHub, fichier `--sortie`), puis détruit le conteneur et toutes les clés.

Aucun secret n'est dans le dépôt : mot de passe d'administration, secrets des clients et clés sont tirés au hasard à chaque exécution, masqués dans les journaux de la CI, gardés dans un dossier `0700`, détruits à la fin. Le jeton d'administration et les secrets ne passent jamais en argument de commande.

Lancer à la main (Docker, `curl`, `jq`, `openssl` requis) :

```sh
infra/keycloak/essais/octroi-jwt/essayer-octroi-jwt.sh [--sortie resultats.md] [--garder]
```

En CI : `.github/workflows/essai-octroi-jwt.yml`, sur les pull requests qui touchent `infra/keycloak/essais/octroi-jwt/**`, `infra/docker-compose.yml`, `infra/recette/compose.yaml` (la recette épingle Keycloak 26.7.5 par empreinte) ou le workflow, et par `workflow_dispatch`. Le script lit la version dans le compose de développement et échoue si celle de la recette diffère : l'essai est donc rejoué à chaque montée de version de Keycloak dans l'un ou l'autre compose (point « essai refait à chaque montée de version » de l'ADR).

### Valeurs d'essai (pas des décisions)

| Valeur | Réglage de l'essai | Statut |
| --- | --- | --- |
| Durée maximale du ticket | 60 s (`jwtAuthorizationGrantMaxAllowedAssertionExpiration`) | **Valeur d'essai.** L'ADR dit « environ 60 s » et laisse la borne haute ferme à fixer. |
| Tolérance d'horloge | 0 s | Valeur d'essai. |
| Algorithme de signature | RS256 | Valeur d'essai : openssl signe RS256 en une ligne ; ES256 demanderait de convertir la signature DER en 64 octets. L'algorithme reste à fixer (ADR 0077, « Ce qui reste ouvert »). **ES256 n'est pas essayé.** |
| Émetteur du ticket | `https://coeur.essai.invalid` | Fictif, jamais résolu (clé publique saisie, pas d'adresse JWKS). |
| Audience du flux | `fidju-flux-passager-essai` | Fictive. |

## Configuration de Keycloak mise en jeu

| Élément | Réglage | Source (étiquette 26.7.5) |
| --- | --- | --- |
| Fonction | `JWT_AUTHORIZATION_GRANT`, `Type.DEFAULT` : active sans option de démarrage, ni préversion ni expérimentale | `common/src/main/java/org/keycloak/common/Profile.java` l. 96 ; `JWTAuthorizationGrantTypeFactory.java` l. 57-60 |
| Fournisseur d'identité | `providerId` `jwt-authorization-grant` ; paramètres `issuer`, `useJwksUrl`, `publicKeySignatureVerifier`, `publicKeySignatureVerifierKeyId`, `jwtAuthorizationGrantAssertionSignatureAlg`, `jwtAuthorizationGrantMaxAllowedAssertionExpiration`, `jwtAuthorizationGrantAllowedClockSkew`, `jwtAuthorizationGrantAssertionReuseAllowed`, `jwtAuthorizationGrantLimitAccessTokenExp` | `JWTAuthorizationGrantIdentityProviderFactory.java` l. 14 ; `JWTAuthorizationGrantConfig.java` l. 12-22 et 28-113 |
| Client présentateur | attributs `oauth2.jwt.authorization.grant.enabled` (`true`), `.idp` (alias autorisés), `.audience` (liste JSON `[{"key":alias,"value":audience}]`) | `OIDCConfigAttributes.java` l. 98-100 ; `OIDCAdvancedConfigWrapper.java` l. 270-288 |
| Compte à connecter | lien d'identité fédérée `(alias, userId = sub du ticket)` créé par l'API d'administration (`POST /users/{id}/federated-identity/{alias}`) | `JWTAuthorizationGrantType.java` l. 139-144 |

## Résultat d'après les sources : le point bloquant

**1. Le client public ne peut pas présenter le ticket.** `DefaultJWTAuthorizationGrantValidator.validateClient()` refuse tout client public : `"Public client not allowed to use authorization grant"` (`DefaultJWTAuthorizationGrantValidator.java` l. 52-55) ; l'octroi appelle cette vérification avant toute autre (`JWTAuthorizationGrantType.java` l. 98-99). L'octroi exige de plus l'attribut `oauth2.jwt.authorization.grant.enabled` sur le client (même fichier, l. 57-60). Conséquences :

- L'octroi ne peut **pas** émettre les jetons du client public `fidju-passenger-app` (« jetons du client public », ADR 0077 décision 1). Il faut un **client confidentiel** distinct, qui s'authentifie au point de jeton (secret ou clé) *avant* l'examen du ticket (`TokenEndpoint.java` l. 154-157 et 209-220). Les jetons émis portent ce client en `azp`.
- Cela correspond à l'option « de préférence le cœur lui-même présente le ticket » de l'ADR : le ticket ne quitte pas le serveur. L'option « octroi direct du client public, qui n'accepte que le ticket » **n'existe pas** avec cet octroi.
- Deux façons de loger ce client confidentiel, à arbitrer : (a) un client dédié (celui de l'essai, `essai-presentateur`), (b) `fidju-backend` lui-même. Avec (b), `fidju-backend` ne reçoit aucun rôle de plus, mais il reçoit la capacité d'échanger un ticket contre des jetons de passager : ce serait un droit nouveau au sens de l'ADR. L'essai suit (a) et montre que le client « backend » reste inchangé et refusé. **Nuance sur (a)** : « aucun droit nouveau pour `fidju-backend` » n'est vrai que pour les rôles Keycloak du compte de service. Le cœur détiendrait un secret de plus (le client présentateur) qui, avec sa clé de signature, donne des jetons pour tout compte lié au fournisseur ; avec `manage-users`, qu'il a déjà, il peut créer ce lien sur un compte du personnel ; sans contrôle des rôles dans Keycloak, la compromission du cœur suffit donc à obtenir des jetons pour un compte du personnel.

**2. Pas de jeton de renouvellement, session transitoire.** L'octroi « ne génère jamais de refresh token » (`JWTAuthorizationGrantType.java` l. 216-219) et crée une session utilisateur `TRANSIENT` (l. 182-183). Le jeton d'accès n'est donc pas renouvelable par Keycloak : pour obtenir de nouveaux jetons, le cœur doit présenter un nouveau ticket. Cela touche ce que dit `realm-fidju.json` du client passager (« l'app ne fait que les renouveler et se déconnecter »), la session de l'app (ADR 0066) et la durée de vie du jeton d'accès : ce sont des points à arbitrer, pas à deviner. Option de réglage : `jwtAuthorizationGrantLimitAccessTokenExp` (défaut `false`) ramène l'expiration du jeton d'accès à celle du ticket si elle est plus courte (`JWTAuthorizationGrantType.java` l. 188-192) : à ne pas activer avec un ticket de 60 s sans y penser.

**3. Le contrôle des rôles exacts n'existe pas dans l'octroi.** La classe n'examine ni les rôles du compte ni leur nombre (`JWTAuthorizationGrantType.java` l. 139-153) : un compte `PASSENGER` + `DRIVER`, `PASSENGER` + `ADMIN`, ou même `DRIVER` seul, obtient des jetons. C'est le seul garde-fou de l'ADR que l'octroi n'applique pas.

## Garde-fous de la décision 1 : attendu d'après les sources

« Natif » : appliqué par Keycloak sans extension. Chaque ligne est un cas du script ; le tableau d'exécution (résumé du job) donne l'obtenu.

| Garde-fou de l'ADR 0077 | Cas joué | Attendu | Natif | Source (26.7.5) |
| --- | --- | --- | --- | --- |
| Jetons émis pour un compte conforme | Ticket valide, compte actif `PASSENGER` | Accepté ; `azp` = client présentateur ; **aucun** `refresh_token` ; rôle `PASSENGER` dans le jeton ; `sub` du jeton = identifiant Keycloak du compte | - | `JWTAuthorizationGrantType.java` l. 140-144, 187-193, 216-219 |
| Compte désactivé refusé | Compte `enabled=false`, lien présent | Refusé : HTTP 400, `invalid_grant`, « User is not enabled » | oui | `JWTAuthorizationGrantType.java` l. 145-147 ; conversion en `invalid_grant` l. 196-199 |
| Compte non entièrement configuré | (non joué : actions requises) | Refusé : « Account is not fully set up » | oui | `JWTAuthorizationGrantType.java` l. 148-150 |
| Rôles exactement `PASSENGER` | `PASSENGER` + `DRIVER` ; `PASSENGER` + `ADMIN` ; `DRIVER` seul | **Acceptés** | **non** | aucun contrôle de rôle l. 139-153 |
| Compte inconnu | `sub` sans lien d'identité | Refusé : « User not found » (la recherche se fait par lien d'identité fédérée ; `preferred_username` ne sert pas à retrouver le compte) | oui | `JWTAuthorizationGrantType.java` l. 140-144 ; `JWTAuthorizationGrantIdentityProvider.java` l. 42-48 |
| Ticket à usage unique | Même ticket présenté deux fois | Second essai refusé : « Token reuse detected » (identifiant `jti` gardé jusqu'à l'expiration ; `jti` obligatoire sauf si le rejeu est permis, interdit par défaut) | oui | `AbstractBaseJWTValidator.java` l. 94-102 et 107-120 ; `JWTAuthorizationGrantConfig.java` l. 38-40 |
| Audience propre au flux | Audience par défaut de Keycloak ; audience autre ; audience absente ; deux audiences | Tous refusés : « Invalid token audience » / « Multiple audiences not allowed » (l'attribut d'audience du client remplace les valeurs par défaut, qui sont l'émetteur du royaume et l'URL du point de jeton) | oui | `JWTAuthorizationGrantType.java` l. 173-178 ; `AbstractBaseJWTValidator.java` l. 126-137 ; `JWTAuthorizationGrantIdentityProvider.java` l. 61-69 |
| Client autre refusé | Client confidentiel sans l'attribut ; client avec l'attribut mais sans le fournisseur dans sa liste ; client public ; client « backend » | Tous refusés : « … not supported for the requested client » / « Identity Provider is not allowed for the client » / « Public client not allowed … » | oui | `DefaultJWTAuthorizationGrantValidator.java` l. 52-61 ; `JWTAuthorizationGrantType.java` l. 118-121 |
| Ticket expiré | `exp` passé | Refusé : « Token is not active » | oui | `AbstractBaseJWTValidator.java` l. 71-73 ; `JsonWebToken.java` l. 91-93 |
| Ticket de durée trop longue | `iat` ancien de 90 s, `exp` futur ; `exp` à 1 h sans `iat` | Refusés : « issued too far in the past » ; « expiration is too far in the future and iat claim not present » | oui | `AbstractBaseJWTValidator.java` l. 75-92 |
| Durée bornée par `iat` + durée maximale | `iat` maintenant, `exp` à 1 h | **Accepté** : avec `iat`, la durée utile est ramenée à la durée maximale du fournisseur ; `exp` seul ne borne pas la durée | - (information) | `AbstractBaseJWTValidator.java` l. 81-91 |
| `exp` obligatoire | Ticket sans `exp` | Refusé : « Token exp claim is required » | oui | `AbstractBaseJWTValidator.java` l. 67-69 |
| Cas limite `exp = 0` | `exp` à 0, sans `iat` | **Sans attendu ferme** : `isExpired()` ignore `exp = 0` et la durée calculée est négative ; le cas est joué pour le constater | - (information) | `JsonWebToken.java` l. 91-93 ; `AbstractBaseJWTValidator.java` l. 75-79 |
| Revendications minimales | Sans `sub`, sans `iss`, sans `jti`, émetteur inconnu | Refusés : « Missing claim: sub », « Missing claim: iss », « Token jti claim is required », « No Identity Provider for provided issuer » | oui | `DefaultJWTAuthorizationGrantValidator.java` l. 63-73 ; `JWTAuthorizationGrantType.java` l. 108-111 |
| Clé de signature détenue par le cœur seul | Signé par une autre clé ; `alg` = `none` | Refusés : « Invalid signature » ; « Invalid signature algorithm ». Algorithmes symétriques refusés ; un seul algorithme imposé par fournisseur | oui | `JWTAuthorizationGrantIdentityProvider.java` l. 36-40 et 92-114 ; `AbstractBaseJWTValidator.java` l. 143-174 |
| Aucun autre mode de connexion ouvert | Mot de passe VALIDE (compte `passager-mdp`, mot de passe jetable) sur le client présentateur et sur le client public, avec un cas témoin (même compte, même mot de passe, client `essai-temoin` du royaume d'essai où le flux direct est ouvert : jeton émis, ce qui prouve que le mot de passe est bon) ; `client_credentials` sur le présentateur ; ticket comme assertion d'authentification du client ; ticket comme jeton source d'un échange de jeton (RFC 8693) ; page de connexion du navigateur ; lien du fournisseur sur la page de connexion ; flux du client présentateur | Mot de passe : refus dont le code `.error` doit être `unauthorized_client` (le cas échoue sinon : un `invalid_grant` ne prouverait rien). `client_credentials`, assertion du client et échange de jeton : tout refus HTTP 400/401/403 sans jeton est accepté, mais le tableau marque la colonne « Garde-fou natif » **« non vérifié »** (motif du refus non établi par les sources lues) et le cas n'est pas compté comme garde-fou natif prouvé ; le pied du tableau en donne le nombre. Page de connexion du navigateur sur le client public : son adresse de retour est autorisée, pour que seul le flux standard désactivé puisse provoquer le refus ; le cas exige un renvoi HTTP 302 vers cette adresse avec `error=unauthorized_client` (`AuthorizationEndpointChecker.java` l. 241-247 ; l'adresse de retour est contrôlée avant, `AuthorizationEndpoint.java` l. 162-180), et toute erreur de transport, de serveur ou autre motif est un écart. Lien du fournisseur : constaté, non établi par les sources lues | oui pour les cas à code d'erreur vérifié (réglage des clients) ; « non vérifié » pour les autres | réglages des clients (`standardFlowEnabled`, `directAccessGrantsEnabled`, `serviceAccountsEnabled` à `false`) |
| Aucun droit nouveau pour `fidju-backend` | Rôles du compte de service et attributs du client « backend » avant et après la configuration | Identiques | oui (avec un client présentateur dédié) | configuration de l'essai |
| Journaux : ni ticket ni jetons | Journal du conteneur après tous les cas ; la signature de CHAQUE ticket présenté (nominal, refusés, rejoués, expirés, autre clé) et de CHAQUE jeton reçu (accès, refresh, id) est gardée dans le dossier temporaire 0700 puis cherchée dans le journal, sans jamais être affichée ; le tableau donne le nombre de signatures contrôlées | Aucune de ces signatures dans le journal (le cas échoue si une seule y figure) ; les échecs apparaissent en événements `JWT_AUTHORIZATION_GRANT_ERROR` avec un motif (`reason`), le `sub` du ticket (`identity_provider_user_id`) et l'adresse IP | à constater | `JWTAuthorizationGrantType.java` l. 95-96, 112, 151-152, 197-198 |
| Limitation de portée (information) | Compte `PASSENGER` + `DRIVER`, client présentateur avec `fullScopeAllowed = false` et mappage de portée `PASSENGER` | Jetons émis, mais rôles du jeton limités à `PASSENGER` : **une limitation, pas un refus** | - (information) | portée des rôles du client |

## Conclusion : ce que chaque option implique

L'octroi par assertion JWT est **stable** (`Type.DEFAULT`) en 26.7.5 et applique nativement la plupart des garde-fous (compte désactivé, rejeu, audience propre au flux, client, durée, signature). Mais il **n'applique pas tous** ceux de la décision 1 : pas de contrôle des rôles exacts, jetons d'un client confidentiel et non du client public, pas de refresh token.

**Règle de l'ADR 0077, décision 2 : la variante RFC 7523 n'est admise que « si elle applique tous les garde-fous de la décision 1 » ; à défaut, « l'extension est retenue ».** D'après les sources, la variante RFC 7523 seule ne remplit pas cette condition : **l'extension (option B, authentificateur sur mesure) est donc retenue** tant qu'aucune nouvelle ADR n'en décide autrement. Rien n'est tranché ici : c'est la règle déjà décidée par le product owner titulaire qui s'applique si l'essai confirme ces écarts.

| Variante | Statut au regard de l'ADR 0077 | Ce qu'elle donne et ce qu'il lui manque |
| --- | --- | --- |
| **B : authentificateur sur mesure (extension Java, image personnalisée)** | **Variante retenue par l'ADR** (décision 1), seule option qui reste si RFC 7523 ne suffit pas. Non essayée ici. | Jetons du client public, flux dédié ; refresh token et session à examiner séparément (un authentificateur crée une session ordinaire). |
| **RFC 7523 seule** | Variante admise **seulement** si tous les garde-fous sont appliqués : elle ne l'est pas, d'après les sources. | Plus d'extension ni d'image personnalisée, garde-fous natifs listés ci-dessus. Écarts : (1) jetons du client confidentiel présentateur ; (2) pas de `refresh_token`, session transitoire ; (3) pas de contrôle des rôles exacts : un compte chauffeur ou back-office obtient des jetons si le cœur signe un ticket pour lui. Le seul rempart est alors le cœur (il ne signe que pour un compte créé `PASSENGER`, et vérifie que le numéro n'est pas celui du personnel, ADR 0010), donc ce n'est plus « Keycloak, au moment de l'échange ». Avec un client présentateur dédié, le cœur détient en plus un secret qui, avec sa clé de signature, donne des jetons pour tout compte lié au fournisseur ; il peut créer ce lien sur un compte du personnel avec `manage-users` : la compromission du cœur suffit. |

**Propositions hors de la variante admise** (à ne pas lire comme des options de même rang que B : elles sortent du cadre de la décision 2 et demanderaient une **nouvelle ADR décidée par le product owner titulaire**, après avis de l'agent `conformite`) :

- *RFC 7523 + limitation de portée du client présentateur* (cas joué en fin d'essai). La limitation **ne vaut pas le refus** exigé par la décision 1 et l'ADR 0010 : un compte du personnel (PASSENGER + DRIVER ou ADMIN) reçoit quand même un jeton, sans ses autres rôles ; un compte DRIVER seul reçoit un jeton sans aucun rôle utile.
- *RFC 7523 + petite extension de contrôle des rôles* (exécuteur de politique de clients, `JWTAuthorizationGrantContext`, appelé à `JWTAuthorizationGrantType.java` l. 163-171 ; le contexte ne transmet pas le compte, l'extension devrait le relire). Non essayée, à confirmer par l'architecte. Elle garderait une image Keycloak personnalisée et un essai à chaque montée de version, et les écarts (1) et (2) subsisteraient.

### Points encore ouverts de l'ADR 0077, selon la variante RFC 7523

- **Clé de signature du ticket.** Le fournisseur porte une clé publique saisie (avec `kid`) ou une adresse JWKS (`PublicKeyStorageManager.java` l. 68-97). Une clé saisie impose de reconfigurer le fournisseur à chaque rotation ; une adresse JWKS impose que Keycloak joigne le cœur (clés publiques seulement, aucun ticket). Un seul algorithme est imposé par fournisseur, asymétrique obligatoire. Clé distincte par environnement : un fournisseur et une clé par royaume. Le fournisseur et le client présentateur doivent entrer dans `realm-fidju.json` et dans le royaume de recette (non modifiés par cette pull request).
- **Rejeu.** Le `jti` est gardé par Keycloak dans son stockage d'objets à usage unique jusqu'à l'expiration calculée (`AbstractBaseJWTValidator.java` l. 107-120). L'audience propre au flux se règle par client et par fournisseur. **Non vérifié : ce que devient ce stockage au redémarrage de Keycloak ou avec plusieurs nœuds** (rejeu possible dans la fenêtre du ticket si le stockage est vidé). Le `jti` est consommé *avant* la recherche du compte : un ticket refusé pour compte désactivé est tout de même brûlé (l. 137 puis 141).
- **Durée.** Borne haute ferme = `iat` + durée maximale du fournisseur (défaut 300 s si on ne règle rien, `JWTAuthorizationGrantConfig.java` l. 42-44) : c'est `iat` qui compte, `exp` seul ne borne rien. La tolérance d'horloge ne s'applique pas à `exp` mais seulement à un `iat` dans le futur (`AbstractBaseJWTValidator.java` l. 82 ; `JsonWebToken.java` l. 129-131).
- **Qui présente le ticket.** Obligatoirement un client confidentiel, donc le cœur : le ticket ne quitte pas le serveur (c'est la préférence de l'ADR). Le cœur détient alors deux éléments : la clé de signature et le secret ou la clé du client présentateur.
- **Journaux.** Événements `JWT_AUTHORIZATION_GRANT` et `_ERROR` avec motif, `sub` du ticket (qui ne doit pas être le numéro de téléphone), nom du compte et adresse IP. La durée de conservation est celle du royaume (événements d'administration et de connexion) ; à reporter au registre des traitements. Le script contrôle qu'aucune signature de ticket ou de jeton n'est écrite.
- **Développement et recette (faux fournisseur SMS).** L'émission est entièrement décidée par le cœur : en développement, le cœur signe des tickets sans vérifier de code SMS, avec une clé et un fournisseur propres au royaume de développement. Keycloak n'a aucun mode à part ; c'est une règle du cœur qui ne doit pas exister en production.
- **Image Keycloak personnalisée.** Inutile pour RFC 7523 seule ou avec limitation de portée ; nécessaire seulement avec l'extension de contrôle des rôles.
- **Nouveau point découvert.** Chaque compte passager doit porter un **lien d'identité fédérée** vers le fournisseur (créé par le cœur à la création du compte, avec le droit `manage-users` qu'il a déjà). Un compte créé sans ce lien ne peut pas se connecter.

## Limites de l'essai

- Pas encore exécuté (voir l'encadré en tête) ; l'attendu vient de la lecture des sources, les numéros de ligne sont ceux de l'étiquette `26.7.5` lue le 10 décembre 2026.
- `start-dev` avec base H2 sur un nœud : ne dit rien du mode de production, du redémarrage ni de plusieurs nœuds.
- RS256 seulement (voir « Valeurs d'essai »).
- Le contrôle de l'audience, du rejeu et de la durée est joué avec les réglages de l'essai (60 s), qui ne sont pas des décisions.
- Les cas « échange de jeton » (RFC 8693) et « lien du fournisseur sur la page de connexion » n'ont pas d'attendu issu des sources : leur résultat est un constat.
- Le cas « actions requises » du compte n'est pas joué.
