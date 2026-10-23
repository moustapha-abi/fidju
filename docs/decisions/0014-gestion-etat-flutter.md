# 0014 — Gestion d'état des apps Flutter : Riverpod

- Statut : proposée
- Date : 23 octobre 2026
- Décideur : à valider par Moustapha, product owner (issue #20)

## Contexte

Deux apps Flutter partagent les mêmes besoins de fond (story L0-02) :

- app passager (Android et iOS) : commande avec code promotionnel, suivi en direct, paiement Wave après la course (ADR 0009), reçu, notation ;
- app chauffeur (tablette Android en kiosque, partagée entre les chauffeurs d'un tricycle) : connexion par identifiant et mot de passe (ADR 0010), planning, service et relevé de kilométrage, propositions de course, course hélée, paiement en attente et encaissement, envoi des positions en service et hors service (ADR 0011).

Contraintes qui pèsent sur le choix :

- **Réseau dégradé** : toute action est mise en file sur l'appareil et renvoyée avec son `Idempotency-Key` d'origine (contrat `docs/api/openapi.yaml` 2.0.0, section « Idempotence » ; `docs/api/websocket.md`, section 5, étape 9). Les positions sont gardées pendant une coupure et renvoyées au retour (L1-TRK-01). La fermeture du service est mise en file derrière les actions en attente et rejouée dans l'ordre (L1-DRV-01).
- **Deux sources d'état concurrentes** pour une même course : réponses REST et messages STOMP, fusionnés par la règle unique de `websocket.md` section 2 (`revision` pour les courses, `payment.revision` pour les paiements, `messageId`, `recordedAt`).
- **Deux identités sur la tablette** : celle du chauffeur connecté (`DRIVER`) et celle de la tablette (`TABLET`), qui envoie les positions hors service quand aucun chauffeur n'est connecté (ADR 0011).
- **Équipe en montée en compétence** sur Flutter : un seul modèle à apprendre, peu de code de plomberie, des erreurs détectées à la compilation.
- **Tests obligatoires** pour le code métier : la logique doit se tester sans widget et sans réseau.
- Code commun aux deux apps (client d'API, file locale, fusion des états) à placer dans `mobile/shared/` (`CLAUDE.md`).

Options comparées :

| Option | Pour | Contre |
| --- | --- | --- |
| **Riverpod** (`flutter_riverpod`) | Injection de dépendances et état dans le même outil ; remplacement de n'importe quelle dépendance en test (`overrides`) ; état asynchrone (`AsyncValue`) natif, adapté aux appels REST et aux flux STOMP ; indépendant de l'arbre de widgets, donc utilisable dans les services de fond (file locale, envoi des positions) ; détection des erreurs à la compilation | Plusieurs manières d'écrire un provider : il faut une convention ; la génération de code ajoute `build_runner` |
| **Bloc** (`flutter_bloc`) | Très structuré (événements → états), traçable, `bloc_test` mature | Beaucoup de code par écran (événements, états, bloc) ; l'injection de dépendances reste à traiter à part ; courbe d'apprentissage plus longue pour une équipe débutante |
| **Provider** | Simple, connu | Dépend du `BuildContext`, erreurs détectées à l'exécution, son auteur oriente désormais vers Riverpod ; peu adapté aux services de fond |
| `setState` / `ValueNotifier` seuls | Aucune dépendance | Ne tient pas avec la file locale, le temps réel et l'état partagé entre écrans |

## Décision

1. Les deux apps utilisent **Riverpod**, version majeure stable courante au moment du squelette (story L0-04), avec la **génération de code** (`riverpod_annotation`, `riverpod_generator`) et les règles d'analyse `riverpod_lint`. La version exacte est figée dans `pubspec.lock`.
2. **Une convention, pas un choix par écran** :
   - un `Notifier` / `AsyncNotifier` généré (`@riverpod`) par état métier (course suivie, service ouvert, proposition en cours, file locale) ;
   - les dépendances techniques (client d'API, client STOMP, base locale, horloge) sont des providers simples, remplaçables en test ;
   - les widgets ne font que lire l'état (`ref.watch`) et appeler les méthodes des notifiers ; aucun appel réseau dans un widget.
3. **Couches** dans chaque app : `data` (client d'API généré depuis `openapi.yaml`, client STOMP, base locale) → `domain` (notifiers, règles de fusion) → `ui` (écrans). Les providers sont la seule colle entre couches.
4. **File locale et renvoi** : une file d'actions persistée en SQLite (paquet `drift`), commune aux deux apps dans `mobile/shared/`. Chaque action est enregistrée avec son `Idempotency-Key` (UUID généré une fois, voir ADR 0015) **avant** l'envoi, puis renvoyée telle quelle jusqu'à une réponse définitive (2xx ou 4xx mémorisée par le serveur). Un notifier expose l'état de la file (actions en attente, en échec) à l'interface.
   - **Authentification hors file** : `requestOtp`, `verifyOtp`, la connexion du chauffeur par identifiant et mot de passe auprès de Keycloak (ADR 0010) et toute autre route d'authentification (y compris le renouvellement des jetons et la fin de session auprès de Keycloak) ne passent **jamais** par la file persistée. Leur `Idempotency-Key`, quand la route en porte une, est gardée en mémoire seulement, le temps des renvois de la même tentative ; ni le numéro de téléphone, ni le code SMS, ni l'identifiant ou le mot de passe du chauffeur, ni la réponse ne sont écrits dans la base locale. Le mot de passe n'est conservé nulle part sur l'appareil, pas même dans `flutter_secure_storage`, et n'apparaît dans aucun journal. Sans réseau, la connexion échoue avec un message clair (L1-ACC-02), sans mise en file.
   - **Jetons** : les jetons Keycloak (accès et renouvellement) sont stockés dans l'Android Keystore et le trousseau iOS (Keychain) par `flutter_secure_storage`, jamais dans `drift` ni dans un fichier de préférences. Il en va de même du secret ou de la clé de l'identité `TABLET`, provisionné par la gestion des tablettes (MDM) et jamais présent dans le dépôt ; son mécanisme reste à fixer (question 22 de `docs/api/README.md`).
   - **Déconnexion du chauffeur** (ADR 0010) : elle a lieu une fois `closeShift` accepté par le serveur (« quand la fermeture est confirmée », L1-DRV-01), donc après le renvoi des actions mises en file avant elle. Elle efface aussitôt de l'appareil les jetons du chauffeur ; l'appel de fin de session Keycloak n'est pas mis en file.
5. **Fusion REST + STOMP** : un seul notifier par course applique la règle de `websocket.md` section 2 : `revision` pour la course, `payment.revision` pour chaque paiement, indépendamment l'une de l'autre. L'écran de paiement après la course se déduit de l'état de course appliqué (`status`, `amountDueXof`, `mobilePaymentDeadlineAt`, `paymentStatus`), jamais du type du dernier message reçu (`websocket.md`, section 3.4). Ce notifier est écrit une fois dans `mobile/shared/` et testé à part.
6. **Positions de la tablette** : le service d'envoi des positions lit l'état du service et la configuration d'envoi (`getTabletReportingConfig`) par Riverpod (`ProviderContainer`), sans dépendre d'un écran ; ses points en attente vivent dans la même base locale. Pendant un service, il envoie sous le jeton du chauffeur ; hors service, sous l'identité `TABLET`, à la cadence hors service et seulement pendant les heures d'ouverture, évaluées dans le fuseau `Africa/Dakar` quel que soit le fuseau de la tablette (ADR 0015) ; en dehors des heures d'ouverture, il ne lit pas la position GPS, n'envoie rien et ne garde aucun point hors service. La collecte hors service n'a lieu que si le serveur l'a activée : L1-TRK-01 subordonne son activation en production à l'information écrite des chauffeurs ; tant qu'elle n'est pas activée, la tablette ne lit pas la position hors service (le réglage manque au contrat, voir `docs/conception/evenements-modules.md`, section 6, point 10).
7. **Données conservées sur l'appareil** (file d'actions et points de position) :
   - **Lien à l'utilisateur** : chaque action est enregistrée avec l'identifiant de l'utilisateur qui l'a créée. Elle n'est renvoyée que sous le jeton de ce même compte, jamais sous celui d'un autre. Au changement d'utilisateur (déconnexion, connexion d'un autre compte, changement de chauffeur sur la tablette), la file et les points en attente du compte précédent sont purgés avant toute nouvelle action. Dans le cas normal de la tablette, la file est déjà vide à ce moment (déconnexion après la fermeture confirmée, point 4) ; le cas d'une session qui expire avec des actions encore en file fait l'objet de la question ouverte 3.
   - **Données affichées d'un chauffeur** : à sa déconnexion, son planning, son récapitulatif de service et l'état de ses courses sont effacés de la mémoire et du cache de l'app ; ils ne restent pas visibles du chauffeur suivant (revue de la PR #22, remarque R10). Pendant sa session, la dernière version reçue du planning reste affichable sans réseau (L1-DRV-04).
   - **Purge au plus tôt** : une action est supprimée dès sa réponse définitive (2xx, ou 4xx mémorisée par le serveur) ; un point de position est supprimé dès l'accusé de réception de son lot par le serveur.
   - **Âge maximal** : une action plus ancienne que la durée de conservation des clés d'idempotence côté serveur n'est plus renvoyée et est purgée, pour qu'un renvoi tardif ne soit jamais traité comme une nouvelle requête. L'âge maximal de la file est donc inférieur ou égal à cette durée (question 17 de `docs/api/README.md`), dont la valeur est **à arbitrer par le product owner** (voir « Questions ouvertes »).
   - **Sauvegardes** : la base locale est exclue des sauvegardes de l'appareil : règles `dataExtractionRules` (Android 12 et plus) et `fullBackupContent` (versions antérieures) côté Android, attribut d'exclusion de la sauvegarde iCloud (`isExcludedFromBackup`) côté iOS.
   - **Chiffrement de la base** (proposé, soumis au product owner avec cette ADR) : base locale chiffrée par SQLCipher, clé générée sur l'appareil et conservée dans l'Android Keystore ou le Keychain par `flutter_secure_storage`, au moins sur la tablette chauffeur, dont la base contient les positions du véhicule pendant les coupures. L'extension à l'app passager est à trancher par le product owner.

## Conséquences

- **Paquets** : `flutter_riverpod`, `riverpod_annotation`, `riverpod_generator`, `riverpod_lint`, `custom_lint`, `build_runner`, `drift` (et ses outils de génération), `flutter_secure_storage` (jetons et clé de la base), et, si le chiffrement du point 7 est accepté, `sqlcipher_flutter_libs` à la place de `sqlite3_flutter_libs`. Tout ajout d'un autre gestionnaire d'état (Bloc, GetX, MobX…) est refusé en revue.
- **Organisation** : `mobile/shared/` devient un paquet Dart local (client d'API, file locale, fusion des états de course, client STOMP), importé par `mobile/passager/` et `mobile/chauffeur/` ; chaque app garde ses écrans et ses notifiers propres.
- **Tests** :
  - logique métier testée avec un `ProviderContainer` et des `overrides` (faux client d'API, faux STOMP, base `drift` en mémoire, horloge fixe), sans widget ;
  - tests de widget avec `ProviderScope(overrides: …)` ;
  - cas obligatoires de la file locale : renvoi après coupure avec la même clé, réponse `Idempotent-Replayed`, `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`, `422 IDEMPOTENCY_KEY_REUSED` ;
  - cas obligatoires des données conservées : action purgée après sa réponse définitive, point purgé après l'accusé de réception, action trop ancienne purgée sans renvoi, file et points purgés au changement d'utilisateur, aucune action renvoyée sous le jeton d'un autre compte ;
  - cas obligatoires de l'authentification : `requestOtp`, `verifyOtp` et la connexion du chauffeur jamais écrits dans la file persistée (y compris en cas de coupure) ; mot de passe du chauffeur absent de la base `drift`, de `flutter_secure_storage` et des journaux ; jetons et secret de l'identité `TABLET` absents de la base `drift` ;
  - cas obligatoires de la tablette partagée : déconnexion seulement après la fermeture du service acceptée par le serveur, jetons du chauffeur effacés à la déconnexion, planning et récapitulatif absents après la déconnexion, positions hors service envoyées sous l'identité `TABLET` et jamais en dehors des heures d'ouverture (tablette réglée sur un autre fuseau que `Africa/Dakar`) ;
  - contrôle de configuration : règles d'exclusion des sauvegardes présentes dans le manifeste Android et exclusion iCloud posée sur le fichier de base ;
  - cas obligatoires de la fusion : message en double, `revision` de course plus ancienne, paiement fusionné par `payment.revision` (paiement `SUCCEEDED` modifié par un remboursement, paiement `CANCELLED` confirmé tardivement), écran de paiement reconstitué après un message `PAYMENT_AWAITED` ou `PAYMENT_TIMEOUT` perdu.
- **Génération de code** : `dart run build_runner build` fait partie de la CI mobile ; les fichiers générés ne sont pas modifiés à la main.
- **Formation** : la convention du point 2 est rappelée dans `mobile/README.md` par la story L0-04, avec un exemple d'écran complet.

## Questions ouvertes

1. **Âge maximal de la file locale** : durée de conservation des clés d'idempotence côté serveur (question 17 de `docs/api/README.md`), et donc âge au-delà duquel une action en attente est purgée sans renvoi. Valeur à arbitrer par le product owner.
2. **Chiffrement de la base locale** : adoption de SQLCipher (point 7), et son extension à l'app passager. À arbitrer par le product owner.
3. **Session du chauffeur expirée avec des actions en file** : si la tablette reste sans réseau jusqu'à l'expiration de la session Keycloak (ADR 0010), les actions du chauffeur (encaissements en espèces, fin de course, fermeture du service) et ses points en service ne peuvent plus partir sous son jeton. La purge du point 7 ferait perdre des encaissements déjà reçus ; les conserver garde sur la tablette partagée des données d'un chauffeur absent. Options : purge avec signalement au gestionnaire ; conservation jusqu'à la reconnexion du même chauffeur sur cette tablette, dans la limite de l'âge maximal ; envoi des seuls points en service sous l'identité `TABLET`, que le contrat accepte (`submitPositions` rattache au service du véhicule un point mesuré pendant ce service). À arbitrer par le product owner avec la conformité, en lien avec la question 8 de `docs/api/README.md` (service resté ouvert).
