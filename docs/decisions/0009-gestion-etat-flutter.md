# 0009 — Gestion d'état des apps Flutter : Riverpod

- Statut : proposée
- Date : 23 octobre 2026
- Décideur : à valider par Moustapha, product owner (issue #20)

## Contexte

Deux apps Flutter partagent les mêmes besoins de fond (story L0-02) :

- app passager (Android et iOS) : commande, suivi en direct, paiement Wave, notation ;
- app chauffeur (tablette Android en kiosque) : service, propositions de course, course hélée, encaissement, envoi des positions.

Contraintes qui pèsent sur le choix :

- **Réseau dégradé** : toute action est mise en file sur l'appareil et renvoyée avec son `Idempotency-Key` d'origine (contrat `docs/api/openapi.yaml`, section « Idempotence » ; `docs/api/websocket.md`, section 5, étape 9). Les positions sont gardées pendant une coupure et renvoyées au retour (L1-TRK-01).
- **Deux sources d'état concurrentes** pour une même course : réponses REST et messages STOMP, fusionnés par la règle unique de `websocket.md` section 2 (`revision`, `messageId`, `recordedAt`).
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
4. **File locale et renvoi** : une file d'actions persistée en SQLite (paquet `drift`), commune aux deux apps dans `mobile/shared/`. Chaque action est enregistrée avec son `Idempotency-Key` (UUID généré une fois, voir ADR 0010) **avant** l'envoi, puis renvoyée telle quelle jusqu'à une réponse définitive (2xx ou 4xx mémorisée par le serveur). Un notifier expose l'état de la file (actions en attente, en échec) à l'interface.
5. **Fusion REST + STOMP** : un seul notifier par course applique la règle de `websocket.md` section 2 ; il est écrit une fois dans `mobile/shared/` et testé à part.
6. **Positions de la tablette** : le service d'envoi des positions lit l'état du service par Riverpod (`ProviderContainer`), sans dépendre d'un écran ; ses points en attente vivent dans la même base locale.

## Conséquences

- **Paquets** : `flutter_riverpod`, `riverpod_annotation`, `riverpod_generator`, `riverpod_lint`, `custom_lint`, `build_runner`, `drift` (et ses outils de génération). Tout ajout d'un autre gestionnaire d'état (Bloc, GetX, MobX…) est refusé en revue.
- **Organisation** : `mobile/shared/` devient un paquet Dart local (client d'API, file locale, fusion des états de course, client STOMP), importé par `mobile/passager/` et `mobile/chauffeur/` ; chaque app garde ses écrans et ses notifiers propres.
- **Tests** :
  - logique métier testée avec un `ProviderContainer` et des `overrides` (faux client d'API, faux STOMP, base `drift` en mémoire, horloge fixe), sans widget ;
  - tests de widget avec `ProviderScope(overrides: …)` ;
  - cas obligatoires de la file locale : renvoi après coupure avec la même clé, réponse `Idempotent-Replayed`, `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`, `422 IDEMPOTENCY_KEY_REUSED` ;
  - cas obligatoires de la fusion : message en double, `revision` plus ancienne, paiement final non remplacé.
- **Génération de code** : `dart run build_runner build` fait partie de la CI mobile ; les fichiers générés ne sont pas modifiés à la main.
- **Formation** : la convention du point 2 est rappelée dans `mobile/README.md` par la story L0-04, avec un exemple d'écran complet.
