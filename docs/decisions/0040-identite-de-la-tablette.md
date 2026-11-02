# 0040 — Identité de la tablette et rattachement des jetons

- Statut : acceptée
- Date : 2 novembre 2026
- Décideur : Moustapha, product owner (réponses du 2 novembre 2026 : « 1-a, 2-a, 3-b, 4-b, 5-a, 6-a ») ; issue #123, questions 2 et 4 ; issues #27 et #52
- Complète : ADR 0011 (« le mécanisme exact d'authentification de l'appareil reste à acter »), ADR 0038 (point 4, portée de la règle « Tablette appelante »)
- Remplace en partie :
  - ADR 0010, conséquence « La tablette s'authentifie directement auprès de Keycloak (flux OIDC standard, client public de l'app chauffeur) » : le client public unique devient un client confidentiel propre à chaque tablette. Le reste de l'ADR 0010 est inchangé (matricule et mot de passe, pas de code SMS, déconnexion en fin de service) ;
  - ADR 0010 et ADR 0021, pour le seul endroit où se règlent les durées de session de la tablette : sur le client de chaque tablette, et non plus sur un client unique de l'app chauffeur. Les valeurs de l'ADR 0021 sont inchangées ;
  - ADR 0015, section « Identifiants », point 3, exception « **Identité `TABLET`** (ADR 0011) : l'identifiant du compte de service Keycloak de la tablette est conservé tel quel, à côté de l'identifiant FIDJU de la tablette (UUID v7, point 1) » : l'identifiant Keycloak qui rattache la tablette à sa fiche devient l'identifiant de son client (`azp`), et non plus celui de son compte de service, qui n'est pas conservé (point 3 de la décision). La phrase qui suit dans l'ADR 0015 (« Le mécanisme d'authentification de l'appareil reste à fixer ») est levée par la présente ADR ; le reste de l'ADR 0015 est inchangé.

## Contexte

### Ce qui est décidé

- La tablette fixée au tricycle fait tourner l'app chauffeur et sert de tracker (ADR 0003). Elle est partagée par les chauffeurs du tricycle, qui s'y connectent avec leur matricule et leur mot de passe, auprès de Keycloak (ADR 0010).
- Hors service, aucun chauffeur n'est connecté : la tablette envoie ses positions sous sa propre identité, un compte de service Keycloak propre à chaque tablette (rôle `TABLET`), provisionné par la gestion des tablettes (MDM), dont le secret ne figure jamais dans le dépôt (ADR 0011). L'identifiant Keycloak de la tablette est conservé tel quel, à côté de l'identifiant FIDJU de la fiche `Tablet` (ADR 0015, point 3).
- Constat C2 de la revue de conformité du contrat : le service et les positions doivent être rattachés à la tablette et au chauffeur appelants, identifiés par le jeton, et non à des identifiants déclarés par le client (ADR 0034, point 4 ; ADR 0035, point 1). Le contrat 3.0.0 pose la règle « Tablette appelante » (`docs/api/openapi.yaml`, section « Sécurité et rôles ») et le refus `403 TABLET_IDENTITY_REQUIRED`, sans fixer comment le jeton identifie la tablette (ADR 0037).
- La règle « Tablette appelante » est étendue à toutes les routes `DRIVER` (fin de service, courses, encaissements, WebSocket), avant tout usage par de vrais chauffeurs (ADR 0038, point 4).

### Ce que demandent les revues de conformité

- **C11** (`docs/conformite/revue-pr-22-arbitrages.md`, issue #27) : une clé propre à chaque tablette, générée dans l'Android Keystore, avec authentification du client Keycloak par JWT signé, sans secret partagé entre tablettes ; une révocation par la MDM en cas de vol ; des jetons courts ; un refus par défaut, vérifié par des tests, de toute route autre que `submitPositions` et `getTabletReportingConfig` pour le rôle `TABLET`. Proposition : utiliser cette identité d'appareil aussi pour la connexion du chauffeur (un client confidentiel par tablette), le serveur déduisant le véhicule du client émetteur du jeton, ce qui lève C2.
- **Revue de la PR #48** (C11, état en développement) : une identité et un secret distincts par tablette sont acceptables en développement ; la protection de Keycloak contre les essais en série porte sur les comptes utilisateurs, pas sur les secrets des clients, argument de plus pour la clé par appareil.
- **C22** (issue #52) : le secret du cœur (`fidju-backend`) vaut déjà administration de tous les comptes (`manage-users`). Toute extension de ses droits Keycloak élargit ce risque.
- **C35 (c)** (`docs/conformite/revue-pr-75-deploiement-recette.md`) : avant de créer des clients confidentiels en recette, vérifier qu'un secret de client ne finit pas dans les événements d'administration de Keycloak.

### Existant dans le dépôt

- **Développement** (`infra/keycloak/realm-fidju.json`, `infra/README.md`) : trois clients confidentiels `fidju-tablette-dev-1` à `-3`, flux client credentials, authentification par secret (valeurs publiques de développement), rôle `TABLET` ; client public `fidju-driver-app` (code d'autorisation avec PKCE) pour le chauffeur ; jeton d'accès de 300 secondes ; aucun jeton hors ligne, rotation des jetons de renouvellement.
- **Recette** (`infra/recette/`) : ni client de l'app chauffeur ni client de tablette. Aucun jeton `DRIVER` ni `TABLET` n'y est délivré.
- **Cœur** : `ClientRolePolicy` (module `account`) filtre déjà les rôles selon le client émetteur du jeton (`azp`) ; un client dont l'identifiant suit `fidju.security.tablet-client-pattern` (`^fidju-tablette-[a-z0-9-]+$`) ne peut faire valoir que `TABLET`. `submitPositions` n'est réalisé que pour `DRIVER`, en attendant cette décision. La fiche `Tablet` (table `tablets`, `V1__vehicles_and_tablets.sql`) n'a aucun lien avec Keycloak.

### Questions posées (issue #123)

- **Question 2** : comment le jeton identifie la tablette pour `TABLET` et pour `DRIVER` (client Keycloak confidentiel par tablette, attribut du jeton ou second jeton) ; authentification de l'appareil (secret distinct ou clé de l'Android Keystore) ; lien avec la fiche `Tablet` et qui le crée ; révocation en cas de vol.
- **Question 4** : tablette de rechange, et points mesurés avant l'association en cours (`BEFORE_TABLET_ASSOCIATION`).

### Critères de comparaison

1. Le jeton identifie la tablette pour les deux rôles, sans donnée déclarée par l'app.
2. Aucun secret partagé entre tablettes ni dans le dépôt, et le moins possible de secrets manipulés par des personnes (les agents n'en créent ni n'en lisent aucun).
3. Révocation rapide d'une tablette volée.
4. Faisable avec Keycloak 26 sans extension maison, et en Flutter sur tablette Android.
5. Provisionnement par la MDM et coût d'exploitation raisonnables pour 3 tricycles et une ou deux tablettes de rechange.
6. Aucune technologie hors de la stack du dossier de conception.

## Options comparées

### Option 1 — Client Keycloak confidentiel par tablette, authentifié par JWT signé avec une clé de l'Android Keystore

**Principe.** Chaque tablette a son client Keycloak confidentiel. Le client s'authentifie auprès de Keycloak par une assertion JWT signée (méthode « Signed JWT » de Keycloak, `private_key_jwt` d'OpenID Connect), avec une clé privée générée dans l'Android Keystore de la tablette, qui ne la quitte jamais. Keycloak ne connaît que la clé publique. Le même client sert aux deux usages :

- hors service, flux client credentials : jeton du compte de service de la tablette, rôle `TABLET` ;
- connexion du chauffeur, flux code d'autorisation avec PKCE : l'échange du code et chaque renouvellement exigent l'assertion signée par la tablette. Le jeton `DRIVER` porte alors le client de la tablette dans `azp`.

Le cœur lit `azp` dans les deux cas, et la tablette est identifiée sans aucune donnée déclarée par l'app.

- **Sécurité.** Aucun secret à transmettre, à stocker ni à faire tourner : la clé privée est non exportable, et matérielle quand la tablette le permet (TEE ou StrongBox). Un compte chauffeur ne peut pas obtenir de jeton depuis un autre appareil : sans la clé, l'échange du code échoue. Le jeton `DRIVER` identifie la tablette, ce qui lève C2 sur toutes les routes `DRIVER` (ADR 0038). L'assertion est à usage unique (`jti`) et de courte durée, ce qui limite le rejeu. Risque résiduel : une tablette volée et allumée garde l'usage de sa clé. Le voleur peut obtenir un jeton `TABLET` (positions hors service seulement, refus par défaut ailleurs), mais pas de jeton `DRIVER` sans mot de passe de chauffeur. D'où la révocation (question 3).
- **Faisabilité Keycloak 26.** Standard, sans extension : authentificateur de client « Signed JWT », algorithme ES256 ; clé publique importée sur le client (certificat ou clé publique, à vérifier sur la version 26.x déployée), par la console ou par `kcadm.sh`. Point à vérifier : la valeur d'audience que Keycloak exige dans l'assertion (émetteur du royaume ou adresse du point de jeton), qui a été durcie dans les versions 26.x.
- **Faisabilité Flutter.** Aucun paquet Flutter courant ne signe une assertion avec une clé de l'Android Keystore. Il faut un petit canal de plateforme en Kotlin : génération de la paire EC P-256 (`KeyPairGenerator` sur `AndroidKeyStore`, usage signature, SHA-256), signature `SHA256withECDSA`, conversion de la signature DER au format JWS (R‖S sur 64 octets). L'en-tête et les champs de l'assertion se construisent en Dart. Le flux code d'autorisation garde la page de connexion de Keycloak ; seul l'échange du code et le renouvellement passent par une requête construite par l'app, car les bibliothèques AppAuth n'exposent pas l'authentification par assertion à Flutter. Le Keystore est utilisable depuis le service d'arrière-plan qui envoie les positions hors service.
- **Provisionnement par la MDM.** La MDM ne pousse aucun secret : seulement l'identifiant du client et les adresses (émetteur Keycloak, API), par la configuration gérée d'Android Enterprise. La clé est générée sur la tablette au premier lancement. Sa clé publique doit ensuite être inscrite sur le client Keycloak : affichée sous forme de code QR sur un écran d'enrôlement, ou remontée à la console MDM par le retour d'état d'application d'Android Enterprise, selon ce que permet la MDM retenue (question 2).
- **Révocation en cas de vol.** Désactivation du client dans Keycloak : plus aucun jeton, ni `TABLET` ni `DRIVER`, et plus aucun renouvellement, puisque tous exigent l'assertion. Les jetons d'accès déjà émis restent valables jusqu'à leur expiration (300 secondes aujourd'hui). Effacement à distance par la MDM, qui détruit la clé. Blocage immédiat côté cœur en option (question 3). Remise en service : nouvelle clé, nouvel enrôlement.
- **Coût d'exploitation.** Quatre ou cinq clients (3 tricycles, rechange). Un enrôlement par tablette, à refaire seulement après un effacement ou un remplacement. Aucune rotation de secret. Code propre à maintenir : le canal Kotlin et l'échange de jetons, de l'ordre de quelques centaines de lignes avec leurs tests.

### Option 2 — Client Keycloak confidentiel par tablette, avec un secret distinct

**Principe.** Comme l'option 1, mais le client s'authentifie par un secret propre à chaque tablette (méthode `client-secret`, ce que fait déjà le royaume de développement).

- **Sécurité.** Pas de secret partagé entre tablettes, et le même rattachement par `azp` lève C2. Mais le secret existe en clair hors de la tablette : il est généré dans Keycloak, saisi dans la console de la MDM, stocké chez l'éditeur de la MDM, puis sur la tablette. Il peut en être extrait (appareil compromis, sauvegarde, accès à la console MDM) et réutilisé depuis n'importe quel appareil, pour un jeton `TABLET` ou pour connecter un chauffeur hors de la tablette. Keycloak ne protège pas un secret de client contre les essais en série (revue de la PR #48). C'est l'écart que relève C11.
- **Faisabilité Keycloak 26.** Immédiate : c'est la configuration actuelle du développement.
- **Faisabilité Flutter.** Simple : les bibliothèques AppAuth acceptent un secret de client ; stockage par `flutter_secure_storage` (ADR 0014).
- **Provisionnement par la MDM.** Le secret passe par la configuration gérée de la MDM. Chaque création ou rotation est un geste humain sur un secret réel : aucun agent ne peut le faire (`CLAUDE.md`, points de contrôle humains).
- **Révocation en cas de vol.** Désactivation du client ou régénération du secret, effacement par la MDM. Même délai résiduel que l'option 1.
- **Coût d'exploitation.** Faible au départ, puis rotations manuelles à planifier, à chaque fois par le product owner titulaire ou la personne qu'il désigne. Vérification de C35 (c) obligatoire avant la création des clients en recette.

### Option 3 — Second jeton de la tablette, présenté avec celui du chauffeur

**Principe.** Le chauffeur garde le client public `fidju-driver-app`. La tablette obtient en parallèle son propre jeton `TABLET` (par l'option 1 ou 2) et le présente dans un second en-tête avec le jeton du chauffeur, sur chaque route `DRIVER` et à la connexion STOMP. Le cœur valide les deux jetons et les associe.

- **Sécurité.** Elle dépend entièrement de l'authentification de la tablette, qu'il faut de toute façon choisir entre l'option 1 et l'option 2. Le chauffeur peut toujours se connecter depuis n'importe quel appareil ; seules les routes du cœur le refusent. Un jeton `TABLET` intercepté peut être associé au jeton d'un chauffeur sur un autre appareil pendant sa durée de vie. Deux jetons à valider, deux contrôles à ne pas oublier sur chaque route.
- **Faisabilité Keycloak 26.** Aucune difficulté pour Keycloak.
- **Faisabilité Flutter.** Deux cycles de jetons (renouvellement, expiration, reprise hors ligne) à tenir en parallèle ; second en-tête sur toutes les requêtes et à la connexion WebSocket.
- **Contrat.** Nouvel en-tête sur toutes les routes `DRIVER` et sur `/ws`, règle d'erreur pour chaque combinaison (jeton de tablette absent, expiré, d'une autre tablette). C'est le changement de contrat le plus large des trois options.
- **Provisionnement, révocation et coût.** Ceux de l'option d'authentification retenue pour la tablette, plus la complexité de l'association des deux jetons.

### Pistes écartées

- **Attribut ajouté au jeton par Keycloak** (identifiant de tablette dans le jeton du chauffeur) : soit l'attribut vient d'une valeur envoyée par l'app (identifiant d'appareil, IMEI), ce qui reproduit le défaut relevé par C2 ; soit il faut un authentificateur Keycloak écrit sur mesure, extension à maintenir à chaque version de Keycloak, hors de la stack actuelle.
- **Certificat client TLS (mTLS)** : possible avec Keycloak, mais il faudrait faire porter le certificat jusqu'à Keycloak et au cœur à travers le frontal Caddy, et gérer une autorité de certification. Disproportionné pour 3 tablettes.
- **Jetons liés à la clé de l'appareil (DPoP)** : renforcement possible plus tard, au-dessus de l'option 1, pour qu'un jeton intercepté soit inutilisable sur un autre appareil. Pas nécessaire pour le pilote.

### Synthèse

| Critère | Option 1 : clé du Keystore | Option 2 : secret par tablette | Option 3 : second jeton |
| --- | --- | --- | --- |
| Tablette identifiée pour `TABLET` et `DRIVER` | Oui, par `azp` | Oui, par `azp` | Oui, par le second jeton |
| Chauffeur connecté hors de sa tablette | Impossible (pas de jeton) | Possible si le secret fuit | Possible ; refusé par le cœur seulement |
| Secret manipulé par des personnes | Aucun | Un par tablette, à chaque rotation | Selon l'authentification de la tablette |
| Keycloak 26 | Standard, sans extension | Standard, déjà en développement | Standard |
| Flutter | Canal Kotlin et échange de jetons à écrire | Bibliothèques existantes | Deux cycles de jetons |
| Contrat d'API | Règle existante, texte précisé | Règle existante, texte précisé | Nouvel en-tête partout |
| Révocation | Client désactivé ; clé effacée par la MDM | Client désactivé ou secret régénéré | Selon l'authentification de la tablette |
| Coût pour 3 tricycles | Enrôlement unique par tablette | Rotations manuelles | Le plus élevé |
| Répond à C11 | Oui | Non (écart accepté en développement seulement) | Selon l'authentification de la tablette |

## Décision

L'architecte recommandait l'**option 1**. Elle seule répond à C11 sans réserve. Elle lève C2 sur toutes les routes `DRIVER` par un seul mécanisme, et ne demande ni extension Keycloak ni nouvel en-tête dans le contrat. Surtout, aucun secret réel ne doit être créé, transmis ou renouvelé à la main. Son surcoût est concentré dans l'app chauffeur (canal Kotlin) et dans un enrôlement unique par tablette, supportable à l'échelle du pilote.

Le product owner titulaire a retenu l'option 1 (question 1, réponse A). En conséquence :

1. **Un client par tablette.** Chaque tablette de la flotte a un client Keycloak confidentiel, nommé `fidju-tablette-<tabletId>`, où `<tabletId>` est l'identifiant FIDJU (UUID) de sa fiche `Tablet`. Flux permis : client credentials (compte de service, rôle `TABLET`) et code d'autorisation avec PKCE (connexion du chauffeur). Connexion directe par mot de passe refusée. Portée limitée aux rôles `DRIVER` et `TABLET`, pour que Keycloak lui-même ne délivre aucun autre rôle par ce client. Le compte de service de la tablette ne porte que le rôle `TABLET` ; aucun compte de chauffeur ne porte `TABLET`. Aucun jeton hors ligne, rotation des jetons de renouvellement, comme aujourd'hui.
2. **Authentification de l'appareil.** Méthode « Signed JWT », ES256, clé EC P-256 générée dans l'Android Keystore de la tablette, non exportable, matérielle quand le modèle le permet. Assertion de courte durée, `jti` unique. En recette et en production, aucun secret de client pour les tablettes. En développement, les secrets publics actuels restent admis (revue de la PR #48).
3. **Rattachement à la fiche `Tablet`.** Le cœur lit le client émetteur (`azp`) du jeton, en déduit l'identifiant de la fiche et vérifie qu'elle existe dans la flotte et qu'elle n'est pas révoquée (point 9). Sinon : `403 TABLET_IDENTITY_REQUIRED` pour une tablette inconnue ; le code de refus d'une tablette révoquée est fixé par le contrat. Le rattachement par `azp` ne demande aucune nouvelle colonne ; seule la marque de révocation (point 9, réponse 3-B) en ajoute une sur la fiche `Tablet`. Le cœur n'a pas besoin de droits d'administration supplémentaires dans Keycloak (C22). La fiche est créée d'abord au back-office (L1-FLT-01), le client ensuite. Cette règle remplace l'ADR 0015 (section « Identifiants », point 3, exception « Identité `TABLET` ») : l'identifiant Keycloak conservé pour la tablette est l'identifiant de son client, seul commun aux jetons `TABLET` et `DRIVER`, et non l'identifiant du compte de service.
   **Rôles selon le flux.** Le client émetteur identifie la tablette ; le flux qui a produit le jeton fixe le rôle admis. `TABLET` n'est admis que d'un jeton du compte de service de la tablette (flux client credentials) ; `DRIVER` n'est admis que d'un jeton d'utilisateur (flux code d'autorisation, sujet du jeton différent du compte de service). Le cœur refuse tout jeton qui porte à la fois `DRIVER` et `TABLET`, quel que soit son client.
4. **Connexion du chauffeur.** Elle ne passe plus que par le client de la tablette. Le client public `fidju-driver-app` n'est créé ni en recette ni en production ; il disparaît du royaume de développement quand l'app chauffeur passe au nouveau mécanisme. Le cœur n'accepte le rôle `DRIVER` que d'un jeton d'utilisateur émis par un client de tablette (point 3, « Rôles selon le flux »).
5. **Portée** (ADR 0038, point 4). Toutes les routes `DRIVER` et la connexion STOMP d'un chauffeur résolvent la tablette appelante par `azp`, sur un jeton d'utilisateur seulement. Le rôle `TABLET`, admis seulement d'un jeton du compte de service, n'a accès qu'à `submitPositions` et à `getTabletReportingConfig`. Toute autre route lui est refusée par défaut, et des tests le vérifient (C11).
6. **Durées de session.** Les valeurs de l'ADR 0021 (12 heures au plus ; inactivité au moins égale au verrouillage de 30 minutes) se règlent sur chaque client de tablette. Keycloak bornant un client par son royaume, le royaume doit permettre ces 12 heures, et le client du back-office garder ses 10 heures (ADR 0034, point 2 ; déjà relevé dans `infra/recette/README.md`).
7. **Heure de la tablette.** L'assertion porte une date d'expiration : une tablette dont l'horloge dérive serait refusée par Keycloak. La MDM impose l'heure automatique du réseau. L'app traite un refus de Keycloak comme une erreur réseau, avec nouvel essai, sans fermer le service. Cela ne change pas la règle de l'ADR 0015 : l'heure du serveur fait foi.

Les choix d'exploitation, tranchés par le product owner titulaire (questions ci-dessous), complètent ces points :

8. **Enrôlement** (question 2, réponse A). Le client Keycloak d'une tablette est créé, et sa clé publique inscrite, par le technicien d'ABI (geste fait par une personne habilitée sur Keycloak, avec le script tenu par l'agent `devops`), sur demande du gestionnaire, après la création de la fiche au back-office. Le cœur ne reçoit aucun droit d'administration supplémentaire dans Keycloak (C22) ; aucune route d'enrôlement n'est ajoutée au contrat.
9. **Révocation d'une tablette volée** (question 3, réponse B). Trois gestes complémentaires :
   - blocage immédiat dans le cœur, déclenché par le gestionnaire de flotte depuis le back-office : la tablette est marquée révoquée sur sa fiche `Tablet`, et le cœur refuse aussitôt tous ses jetons, `TABLET` comme `DRIVER`, y compris les jetons d'accès déjà émis et pas encore expirés ;
   - désactivation de son client dans Keycloak par le technicien d'ABI : plus aucun jeton ni renouvellement ;
   - effacement à distance par la MDM, qui détruit la clé.
   Le contrat ajoute une route de révocation et un champ sur la fiche `Tablet`. Les règles qui ne sont pas encore décidées, en particulier qui peut lever une révocation et à quelles conditions, seront proposées plus tard au product owner titulaire ; tant qu'elles ne le sont pas, le contrat ne prévoit aucune levée de révocation.
10. **Tablette de rechange** (question 4, réponse B, écart à la recommandation). La tablette de rechange est enrôlée au moment du besoin, et non à l'avance : fiche, client Keycloak et clé sont créés quand une tablette doit être remplacée. En cas de panne ou de vol, le tricycle attend le passage du technicien d'ABI pour l'enrôlement avant de reprendre le service.
11. **Points mesurés avant l'association en cours** (question 5, réponse A). La règle actuelle du contrat est gardée : ces points sont rejetés (`BEFORE_TABLET_ASSOCIATION`) et non conservés, jamais rattachés au véhicule actuel. Pas d'historique des associations tablette-véhicule.
12. **Recette** (question 6, réponse A). Clé de l'Android Keystore dès la première tablette de test en recette ; aucune connexion de tablette en recette avant que l'app chauffeur sache signer. Aucun secret provisoire de tablette n'est créé en recette.

## Questions au product owner titulaire et réponses

1. **Mécanisme d'identité de la tablette** (issue #123, question 2).
   - A : un client Keycloak par tablette, authentifié par une clé générée dans la tablette et qui ne la quitte jamais ; le chauffeur se connecte par ce même client (option 1, recommandée).
   - B : un client Keycloak par tablette, authentifié par un secret propre à chaque tablette, saisi dans la MDM (option 2).
   - C : le chauffeur garde l'app de connexion commune, et la tablette présente en plus son propre jeton (option 3).

   Recommandation : **A**. Aucun secret à créer ni à renouveler à la main ; un chauffeur ne peut pas se connecter ailleurs que sur une tablette de la flotte ; c'est ce que demande la conformité (C11).

   **Réponse : A.**

2. **Enrôlement d'une tablette** (création de son client Keycloak et inscription de sa clé publique).
   - A : par le technicien d'ABI (agent `devops` pour le script, geste fait par une personne habilitée sur Keycloak), sur demande du gestionnaire, après la création de la fiche au back-office.
   - B : par le gestionnaire, depuis le back-office ; le cœur crée alors lui-même le client dans Keycloak, ce qui demande d'étendre ses droits d'administration (constat C22) et d'ajouter des routes au contrat.

   Recommandation : **A** pour le pilote : quatre ou cinq enrôlements en tout, aucun droit de plus pour le cœur. B pourra être reconsidérée quand la flotte grandira (lot 3).

   **Réponse : A.**

3. **Révocation d'une tablette volée.**
   - A : désactivation du client dans Keycloak par le technicien d'ABI, et effacement par la MDM. Les jetons déjà émis restent valables jusqu'à leur expiration (durée de vie du jeton d'accès, 300 secondes aujourd'hui).
   - B : comme A, plus un blocage immédiat dans le cœur, déclenché par le gestionnaire depuis le back-office (la tablette est marquée « révoquée » sur sa fiche, et le cœur refuse aussitôt tous ses jetons). Il faut une route au contrat et un champ de plus sur la fiche `Tablet`.

   Recommandation : **B**, si le gestionnaire est le premier informé d'un vol, à toute heure. Le cœur consultera la fiche de la tablette à chaque appel, une fois la règle « Tablette appelante » réalisée (aujourd'hui, la résolution par `azp` n'est pas réalisée et `submitPositions` n'accepte que `DRIVER`) ; le contrôle de révocation ne coûtera alors presque rien de plus. Le technicien désactive ensuite le client et réenrôle la tablette si elle est retrouvée.

   **Réponse : B.**

4. **Tablette de rechange** (issue #123, question 4).
   - A : la rechange est enrôlée à l'avance (fiche, client Keycloak, clé), sans véhicule ; en cas de panne ou de vol, le gestionnaire l'associe au tricycle depuis le back-office, hors service.
   - B : la rechange est enrôlée seulement au moment du besoin.

   Recommandation : **A**. Le tricycle repart sans attendre le technicien. Une rechange sans véhicule ne peut ni ouvrir de service ni faire rattacher ses positions (`409 TABLET_NOT_ASSOCIATED`).

   **Réponse : B**, écart à la recommandation. La rechange est enrôlée au moment du besoin ; le tricycle attend le passage du technicien (point 10).

5. **Points mesurés avant l'association en cours de la tablette** (issue #123, question 4 ; règle `BEFORE_TABLET_ASSOCIATION` du contrat 3.0.0).
   - A : garder la règle actuelle : ces points sont rejetés et non conservés, jamais rattachés au véhicule actuel.
   - B : tenir l'historique des associations tablette-véhicule et rattacher ces points au véhicule de l'époque, s'il y en avait un. Il faut une nouvelle table et une évolution du contrat.

   Recommandation : **A**. Le changement de tablette n'est possible qu'hors service (`409 VEHICLE_IN_SHIFT`). Les seuls points perdus sont ceux encore en attente d'envoi sur la tablette au moment du changement. Avec 3 tricycles, ce cas est rare et ne justifie pas un historique.

   **Réponse : A.**

6. **Recette, avant que l'app chauffeur sache signer avec la clé.**
   - A : clé dès la première tablette de test en recette ; pas de connexion de tablette en recette avant que l'app sache signer.
   - B : secret provisoire par tablette de test en recette, saisi par le product owner titulaire, jusqu'à la livraison de la clé dans l'app.

   Recommandation : **A**. Le cœur ne dépend pas de la méthode d'authentification (il lit `azp`) : la partie 2 de L1-TRK-01 se développe et se teste avec le royaume de développement. B ajouterait un secret réel à créer puis à supprimer.

   **Réponse : A.**

## Conséquences

### Architecte

- Pull request du contrat (`docs/api/openapi.yaml`, version mineure) : la section « Sécurité et rôles » nomme le mécanisme (client émetteur du jeton). La règle « Tablette appelante » s'étend à toutes les routes `DRIVER` et à la connexion STOMP (ADR 0038, point 4). Le refus par défaut du rôle `TABLET` hors `submitPositions` et `getTabletReportingConfig` est écrit dans le contrat. Révocation (point 9) : route de révocation réservée au gestionnaire de flotte depuis le back-office (rôles autorisés précisés dans le contrat), champ de révocation sur le schéma `Tablet`, code de refus d'un jeton de tablette révoquée. Aucune route de levée de révocation tant que ses règles ne sont pas décidées ; l'architecte les proposera au product owner titulaire.
- `docs/api/websocket.md` : la connexion STOMP d'un chauffeur exige un jeton émis par le client d'une tablette non révoquée ; une session ouverte par une tablette révoquée est fermée.
- `docs/api/README.md` : question 22 levée par renvoi à cette ADR.
- `docs/conception/evenements-modules.md`, section 3.2 : `VehicleDirectory` donne la tablette correspondant à un client émetteur, et indique si elle est révoquée.
- Dossier de conception, section 8 (accès et identité) et section 5 (champ de révocation de la fiche Tablette), mis à jour par la pull request du contrat.
- À traiter dans la même pull request : un lot de positions envoyé après un changement de tablette, avec un `shiftId` de l'ancien véhicule, est aujourd'hui refusé en entier (`404`). Il faudra plutôt un rejet point par point, cohérent avec la règle `BEFORE_TABLET_ASSOCIATION` gardée (point 11).

### Back-end

- Module `fleet` : résolution de la tablette d'après le client émetteur, dans `VehicleDirectory` (identifiant de la fiche lu dans `azp`, fiche existante et non révoquée). Marque de révocation sur la fiche `Tablet` (migration Flyway), route de révocation selon le contrat, révocation journalisée. Contrôle à chaque appel, pour que le refus soit immédiat, y compris pour les jetons déjà émis.
- Module `account` : `ClientRolePolicy` admet `DRIVER` et `TABLET` pour les seuls clients de tablette, selon le flux : `TABLET` d'un jeton du compte de service, `DRIVER` d'un jeton d'utilisateur ; jeton portant les deux rôles refusé ; `DRIVER` refusé par tout autre client en recette et en production.
- Modules `driver`, `tracking`, `ride` et `payment` : la tablette et le véhicule appelants viennent de cette résolution sur toutes les routes `DRIVER` et à la connexion STOMP. `submitPositions` est réalisé pour `TABLET`.
- Tests : jeton sans client de tablette, client de tablette inconnu de la flotte, tablette sans véhicule, tablette révoquée (jetons `TABLET` et `DRIVER` encore valides, routes REST et connexion STOMP), refus par défaut du rôle `TABLET` sur toutes les autres routes, jeton `DRIVER` émis par un autre client, jeton `TABLET` issu d'un flux utilisateur, jeton `DRIVER` issu du compte de service, jeton portant à la fois `DRIVER` et `TABLET` (tous refusés) ; route de révocation refusée aux rôles non autorisés.
- Avant tout usage par de vrais chauffeurs (ADR 0034, point 4 ; ADR 0038, point 4).

### Mobile

- App chauffeur : canal Kotlin pour la clé de l'Android Keystore (génération, signature ES256), construction de l'assertion en Dart, échange du code et renouvellement avec l'assertion, flux client credentials pour le service hors service.
- Écran d'enrôlement (empreinte et clé publique de la tablette), réservé à la mise en service et absent de l'usage courant ; forme exacte selon la MDM retenue. Il sert aussi pour une tablette de rechange, enrôlée au moment du besoin (point 10).
- Jetons stockés par `flutter_secure_storage` (ADR 0014). Refus pour cause d'heure traité comme une erreur réseau, avec nouvel essai. Refus pour tablette révoquée affiché selon le contrat, sans nouvel essai en boucle.
- Mode kiosque : la page de connexion de Keycloak s'ouvre dans un onglet de navigateur ; la MDM doit autoriser ce navigateur, et lui seul, en plus de l'app.
- Pas de connexion de tablette en recette avant que l'app sache signer avec la clé (point 12) ; développement et tests contre le royaume de développement d'ici là.

### Back-office

- Fiche d'une tablette : action « Révoquer » réservée aux rôles autorisés par le contrat, avec confirmation, et affichage de l'état révoqué. Rien sur la levée de la révocation tant qu'elle n'est pas décidée. Écran à faire relire par l'agent `design`.

### DevOps

- Script d'enrôlement (`kcadm.sh`) : création du client `fidju-tablette-<tabletId>`, méthode « Signed JWT » ES256, import de la clé publique, portée limitée à `DRIVER` et `TABLET`, durées de session de l'ADR 0021, désactivation pour la révocation. Script versionné, sans aucune valeur secrète, exécuté par une personne habilitée sur Keycloak (point 8).
- Royaume de recette : durée de session du royaume compatible avec les 12 heures de la tablette, client du back-office gardé à 10 heures ; aucun client de tablette à secret, et aucun client de tablette avant que l'app chauffeur sache signer (point 12). Royaume de développement : clients de tablette nommés selon la règle du point 1, avec des fiches de test aux mêmes identifiants, et client `fidju-driver-app` retiré quand l'app chauffeur bascule.
- MDM : configuration gérée (identifiant du client, adresses), heure automatique imposée, effacement à distance, procédure écrite de révocation en cas de vol (blocage au back-office, désactivation du client, effacement). Le choix de la MDM n'est pas encore fait : il conditionne la façon de remonter la clé publique.
- Supervision : échecs d'authentification par client de tablette dans les journaux Keycloak (durée de conservation déjà fixée, C35).

### Conformité

- Revue de la pull request du contrat et de celles du back-end, de l'app chauffeur et du back-office pour la révocation (`validation-humaine` : authentification et positions GPS).
- Issue #27 (C11) : close quand le client par tablette, la clé du Keystore, la révocation (dans le cœur, dans Keycloak et par la MDM) et le refus par défaut sont en place et testés.
- Registre des traitements : identifiant technique de la tablette dans les jetons et les journaux Keycloak (connexions des chauffeurs par tablette). Procédure en cas de vol.
- C35 (c) reste à vérifier pour le secret du cœur (`fidju-backend`, C22). Les clients de tablette n'ont pas de secret.

### Product owner

- Procédure d'exploitation (vol, panne, rechange) à verser dans `docs/backlog/actions/`. Elle tient compte de la rechange enrôlée au moment du besoin : en cas de panne ou de vol, le gestionnaire prévient le technicien d'ABI, et le tricycle reste hors service jusqu'à son passage (point 10). La MDM reste à choisir. Suivi dans l'issue #123 jusqu'à la levée de C2.
- Stories à prévoir pour la révocation (contrat, cœur, back-office) et, plus tard, proposition sur la levée d'une révocation.
