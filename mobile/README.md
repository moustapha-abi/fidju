# Applications mobiles FIDJU

| Dossier | Contenu | Plateformes |
| --- | --- | --- |
| `passager/` | App passager : commande, prix, paiement, suivi, notation | Android 8+, iOS 15+ |
| `chauffeur/` | App chauffeur : service, courses, course hélée, encaissement, envoi des positions | Téléphone Android 10+ (tablette dans le code), portrait, mode kiosque |
| `shared/` | Paquet `fidju_shared` : charte graphique (couleurs, thème, police), client d'API et navigation | Commun aux deux apps |

Règles : `CLAUDE.md` à la racine et `.claude/agents/mobile.md`. Écrans de référence : `docs/conception/maquettes.md`.

État actuel (story L0-04 et socle L1-MOB-00) : squelettes sans fonction métier, un écran d'accueil à la charte, routeur et Riverpod en place, textes `fr` seul (ADR 0057), des tests de widget par app, dossiers de plateforme et `pubspec.lock` committés, CI `.github/workflows/mobile.yml`, et `.github/workflows/mobile-ios.yml` pour la compilation iOS.

## Prérequis

- **Flutter 3.47.7**, canal stable (Dart 3.13.5). C'est la version épinglée dans la CI ; utiliser la même en local (`flutter --version`). Avec FVM : `fvm use 3.47.7`.
- **Android** : Android Studio (SDK Android, un émulateur), JDK 17.
- **iOS** (app passager seulement) : un Mac avec Xcode et CocoaPods.
- Vérifier l'installation : `flutter doctor`.

## Dossiers de plateforme

Les dossiers `android/` (deux apps) et `ios/` (passager) sont dans le dépôt, avec le fichier `.metadata` de chaque app. Ils sont la sortie de `flutter create` avec Flutter 3.47.7 (Kotlin, Swift, Swift Package Manager), à quelques réglages volontaires près :

| App | Réglage | Valeur |
| --- | --- | --- |
| passager | `minSdk` (`android/app/build.gradle.kts`) | 26 (Android 8) |
| chauffeur | `minSdk` (`android/app/build.gradle.kts`) | 29 (Android 10) |
| les deux | `android/app/src/main/AndroidManifest.xml` | permission `INTERNET`, `networkSecurityConfig` ; fichier `res/xml/network_security_config.xml` (trafic en clair interdit) |
| passager | iOS minimum (`IPHONEOS_DEPLOYMENT_TARGET`) | 15.0, valeur du modèle de Flutter 3.47.7 (vérifiée par le script) |
| les deux | `android/app/src/main/AndroidManifest.xml` | `flutter_deeplinking_enabled` = `false` (liens profonds du système fermés) |
| chauffeur | `android/app/src/main/AndroidManifest.xml` | permissions `ACCESS_FINE_LOCATION` et `ACCESS_COARSE_LOCATION` (position au premier plan, L1-TRK-01) ; service `GeolocatorLocationService` gardé pour le flux de positions, sans son type de premier plan `location` (issue #884) ; activité `WebViewActivity` de `url_launcher_android` retirée du manifeste fusionné (mode kiosque) ; ni `ACCESS_BACKGROUND_LOCATION` ni service de premier plan (partie suivante de la story) |
| passager | `ios/Runner/Info.plist` | `FlutterDeepLinkingEnabled` = `NO` |
| passager | `android/app/src/main/AndroidManifest.xml` | permission `POST_NOTIFICATIONS` ; `firebase_messaging_auto_init_enabled` = `false` (jeton push créé seulement à la demande de l'app, L1-NOT-01) |
| passager | `ios/Runner/Info.plist` | `FirebaseMessagingAutoInitEnabled` = `NO` |
| passager | `ios/Runner/Info.plist` | `CFBundleLocalizations` = `fr` ; `CFBundleDevelopmentRegion` = `fr` |

Ces réglages sont appliqués par `scripts/appliquer-reglages-plateforme.sh`, seule liste des écarts admis au modèle de Flutter. Identifiants : `sn.fidju.passager` et `sn.fidju.chauffeur`. Libellés affichés sous l'icône : ceux de `flutter create` (`passager` et `chauffeur` sous Android, `Passager` sous iOS), en attendant un nom arrêté par la charte. Mode kiosque du chauffeur : lot 1 (l'orientation portrait est demandée au démarrage par `main.dart`).

Les fichiers exclus par les `.gitignore` générés ne sont pas suivis : wrapper Gradle (`gradlew`, `gradle-wrapper.jar`), `local.properties`, `ios/Flutter/Generated.xcconfig`, `flutter_export_environment.sh`, fichiers `.iml`, `.idea/`. Flutter les recrée au premier `flutter run` ou `flutter build`.

Toute autre modification d'un fichier de `android/` ou `ios/` (manifeste, icônes, réglages Xcode) s'ajoute à `scripts/appliquer-reglages-plateforme.sh` dans la même pull request ; sinon la CI la signale comme écart.

### Vérifications de la CI

Le workflow `.github/workflows/mobile.yml` vérifie :

- **dossiers complets** (chaque app) : dans une copie du dépôt, la commande `flutter create` de la section suivante n'ajoute ni ne modifie aucun fichier suivi (hors `pubspec.lock`) ;
- **contenu conforme** (chaque app) : une génération neuve, réglages volontaires appliqués, est identique aux fichiers committés sous `android/`, `ios/` et `.metadata` ; en cas d'écart, le journal affiche le diff et le contenu attendu ;
- **`pubspec.lock`** (les trois paquets) : présent dans le dépôt et inchangé par `flutter pub get` ; les dépendances sont installées avec `flutter pub get --enforce-lockfile` ;
- **compilations** : APK de débogage des deux apps (Linux).

La compilation iOS du passager (`flutter build ios --debug --no-codesign`, macOS, minutes décomptées 10 fois) est dans un workflow à part, `.github/workflows/mobile-ios.yml` (« Mobile iOS », contrôle `passager (iOS)`, issue #641). `apk-recette.yml` publie les APK quand « Mobile » réussit en entier : un job macOS annulé ou en attente ne bloque donc plus cette publication. Un échec ou une annulation de la compilation iOS reste visible dans « Mobile iOS », sur le même commit.

#### Quels paquets la CI vérifie (coût des minutes Actions)

Le workflow `mobile.yml` pesait environ 86 % des minutes Actions (passager 13 min, chauffeur 12 min, shared 3 min, macOS 5 min facturées 10 fois). Sur une pull request, le job « périmètre » liste les fichiers changés et `mobile/scripts/choisir-paquets.sh` en tire les paquets à vérifier. Les contrôles gardent leur nom : `shared`, `passager`, `chauffeur`.

| Fichiers changés par la pull request | Paquets vérifiés |
| --- | --- |
| `mobile/passager/` seulement | `passager` |
| `mobile/chauffeur/` seulement | `chauffeur` |
| `mobile/shared/` (les deux apps en dépendent par chemin et lisent ses polices) | `shared`, `passager`, `chauffeur` |
| `.github/workflows/mobile.yml`, `mobile/scripts/`, tout autre chemin de `mobile/` | `shared`, `passager`, `chauffeur` (par prudence) |
| Markdown sous `mobile/` (`*.md`) et `mobile/captures/` seulement | aucun : seul « périmètre » tourne |
| Passager et chauffeur ensemble | les deux |
| Captures `docs/design/captures/<date>-chauffeur-*` ou `<date>-passager-*` (avec ou sans `mobile-`) | l'app du nom, sans iOS |
| Captures `<date>-backoffice-*` et Markdown hors de `mobile/` | ignorés |
| Autres fichiers hors de `mobile/` (contrat d'API, logo, autres captures) | `shared`, `passager`, `chauffeur` (par prudence) |

**Hors pull request** (issue #908) : une fusion sur `main` ne lance pas « Mobile ».

| Déclenchement | Paquets vérifiés | APK de recette |
| --- | --- | --- |
| Nuit (`schedule`, 02 h 37 UTC, `main`) | les trois si `mobile/` ou `mobile.yml` a changé depuis la dernière exécution planifiée réussie (`infra/scripts/main-a-change.sh`) ; sinon aucun, seul « périmètre » tourne | compilé puis publié si les paquets sont vérifiés |
| `workflow_dispatch` sur `main` | les trois, toujours | compilé puis publié |
| `workflow_dispatch` sur une autre branche | ceux que la branche touche depuis sa merge-base avec `origin/main`, selon le tableau ci-dessus (`choisir-paquets.sh --branche origin/main`) | non |

Pour avoir un APK de recette sans attendre la nuit : `gh workflow run mobile.yml --ref main`. Après une exécution de nuit en échec, la suivante revérifie tout ce qui a changé depuis la dernière réussie. Si la liste des fichiers est vide ou illisible, les trois paquets sont vérifiés ; si le calcul échoue, la CI est rouge. La règle se teste sans Flutter : `mobile/scripts/tester-choisir-paquets.sh` (lancé aussi par le job « périmètre »).

Limite connue : des tests de `shared` lisent aussi `docs/api/openapi.yaml`, `docs/design/logo/` et `site/fonts/OFL.txt`, qui sont hors de `mobile/`. Le workflow ne se déclenche pas sur ces fichiers (filtre `paths` inchangé, et la nuit ne regarde que `mobile/` et `mobile.yml`) ; ils sont vérifiés à la prochaine exécution complète sur `main` (nuit après un changement de `mobile/`, ou `workflow_dispatch` sur `main`).

**Compilation iOS** (workflow « Mobile iOS ») :

- **Pull request** : seulement si elle porte l'étiquette `ci-ios` **et** touche `mobile/passager/` ou `mobile/shared/` (hors Markdown), `.github/workflows/mobile.yml` ou `.github/workflows/mobile-ios.yml`. Sans l'étiquette, le contrôle `passager (iOS)` est sauté. Poser `ci-ios` après coup lance seulement « Mobile iOS » : « Mobile » n'est pas relancé. Toute autre étiquette ne lance ni n'annule aucune compilation.
- **Fusion sur `main` et nuit** : jamais (issue #908).
- **Avant une publication sur l'App Store** : la lancer à la main sur `main` et attendre sa réussite.
- **À la main** : `gh workflow run mobile-ios.yml --ref <branche>`, ou onglet *Actions*, workflow « Mobile iOS », bouton *Run workflow* (possible une fois le fichier présent sur `main`). « Mobile » n'a plus d'entrée `ios` et ne compile jamais pour iOS.

La compilation n'attend pas l'analyse ni les tests de « Mobile » : elle tourne en parallèle. La version de Flutter de `mobile-ios.yml` doit être celle de `mobile.yml`, sinon le job échoue. La sortie `ios=` de `choisir-paquets.sh` n'est plus lue par aucun workflow : les conditions ci-dessus viennent des filtres `paths` de `mobile-ios.yml`. Elle reste produite et vérifiée par `tester-choisir-paquets.sh`.

**Exécutions remplacées** : dans chacun des deux workflows, une nouvelle exécution du même événement et de la même branche (ou PR) annule la précédente. Une exécution manuelle, celle de la nuit et celle d'une pull request ne s'annulent pas entre elles.

En local, avec Flutter 3.47.7, depuis la racine du dépôt (dossiers complets : dernier commit ; contenu conforme : arbre de travail, modifications non committées comprises) :

```sh
mobile/scripts/verifier-dossiers-plateforme.sh passager android,ios
mobile/scripts/verifier-dossiers-plateforme.sh chauffeur android
```

### Régénérer après une montée de version de Flutter

1. Changer la version dans `.github/workflows/mobile.yml`, `.github/workflows/mobile-ios.yml` (les deux ensemble) et dans ce fichier.
2. Pour chaque app, supprimer les dossiers générés, les recréer avec la nouvelle version et réappliquer les réglages :

   ```sh
   cd mobile/passager
   rm -rf android ios .metadata
   flutter create --template=app --platforms=android,ios --org sn.fidju --project-name passager .
   ../scripts/appliquer-reglages-plateforme.sh . passager

   cd ../chauffeur
   rm -rf android .metadata
   flutter create --template=app --platforms=android --org sn.fidju --project-name chauffeur .
   ../scripts/appliquer-reglages-plateforme.sh . chauffeur
   ```

   `flutter create` sur un projet existant n'écrase ni `lib/`, ni `test/`, ni `pubspec.yaml`, ni `analysis_options.yaml`, ni `.gitignore`, ni les traductions, mais il réécrit `pubspec.lock` : restaurer ce fichier depuis git, puis lancer `flutter pub get` et committer le résultat s'il change avec la nouvelle version.
3. Si le script de réglages échoue (modèle de Flutter changé), l'adapter ; relire le diff avant de committer.

## Lancer une app en local

Dans le dossier de l'app (`mobile/passager` ou `mobile/chauffeur`) :

```sh
flutter pub get
flutter gen-l10n          # génère lib/l10n/generated/ (non suivi par git)
```

**Émulateur Android**

```sh
flutter emulators                         # liste les émulateurs
flutter emulators --launch <identifiant>  # démarre l'un d'eux
flutter run                               # compile et installe sur l'émulateur
```

Pour l'app chauffeur, prendre un profil de téléphone (par exemple « Pixel 6 ») ; l'app demande l'orientation portrait au démarrage (gabarit de référence 360 × 800 dp).

**Simulateur iOS** (app passager, sur Mac)

```sh
open -a Simulator
flutter run -d ios
```

Les apps s'affichent toujours en français (ADR 0057) : la langue de l'appareil n'est pas suivie et aucune bascule n'est proposée.

## État et navigation (ADR 0014 et ADR 0055)

Une seule convention pour les deux apps. Les widgets lisent l'état et appellent les méthodes des notifiers ; ils ne font **aucun appel réseau**.

**Couches**, dans chaque app (`lib/`) et dans `mobile/shared/` pour ce qui est commun :

| Couche | Contenu | Exemple |
| --- | --- | --- |
| `data` | Client d'API écrit à la main (`ApiClient`, appels typés d'après `docs/api/openapi.yaml`), client STOMP, base locale | `ApiClient` de `mobile/shared/lib/src/api/` |
| `domain` | Notifiers (un par état métier) et règles de fusion | `@riverpod class …` |
| `ui` | Écrans : `ConsumerWidget`, lecture par `ref.watch`, actions par `ref.read(….notifier)` | `lib/home/home_screen.dart` |

Les providers sont la seule colle entre couches.

**Règles**

1. Un `Notifier` ou `AsyncNotifier` **généré** (`@riverpod`) par état métier : course suivie, service ouvert, proposition en cours, file locale. Les fichiers `*.g.dart` sont committés et jamais modifiés à la main (voir « Fichiers générés »).
2. Les dépendances techniques (client d'API, client STOMP, base locale, horloge, source de jeton) sont des providers simples, remplaçables en test par `overrides`.
3. Aucun autre gestionnaire d'état (Bloc, GetX, MobX…) ni aucun autre paquet de navigation (`auto_route`, `beamer`…) : refusés en revue.
4. Tests : la logique se teste avec un `ProviderContainer` et des `overrides`, sans widget ; les widgets avec `ProviderScope(overrides: …)` ou `UncontrolledProviderScope`.
5. Les règles `riverpod_lint` (paquets `custom_lint` et `riverpod_lint`, en développement) se lancent par `dart run custom_lint` dans le dossier du paquet. Elles ne sont pas dans `flutter analyze` : le système de plugins hérité de l'analyseur est obsolète et son entrée dans `analysis_options.yaml` fait échouer l'analyse. La CI ne lance pas encore `dart run custom_lint` (à demander à `devops`).

**Navigation.** `go_router`, par la fabrique `createFidjuRouter` de `mobile/shared/` (`lib/src/navigation/`) :

- chaque app déclare ses routes dans un provider généré `appRouter` (`lib/app_router.dart`) ; seules ces adresses existent, toute autre ramène à l'accueil ;
- les redirections (session absente, service ouvert, appareil révoqué) sont des gardes `RouteGuard` : `String? Function(Ref ref, GoRouterState state)`, qui lisent l'état Riverpod et renvoient l'adresse de redirection ou `null`. `refreshOn` liste les providers dont un changement relance les gardes. Les gardes ne servent qu'à l'affichage : l'autorisation reste au cœur ;
- les liens profonds du système sont ignorés (`acceptPlatformLinks: false`). L'app chauffeur le garde ; l'app passager ne l'active que lorsqu'elle déclare des liens, qui passent alors par les mêmes gardes.

- aucun lien profond du système n'est ouvert tant qu'aucun n'est déclaré : `flutter_deeplinking_enabled` vaut `false` dans les deux manifestes Android et `FlutterDeepLinkingEnabled` vaut `NO` dans l'`Info.plist` de l'app passager (à passer à `true` avec la première story de liens) ;
- un écran protégé n'existe que sous forme de `GoRoute` : jamais de `Navigator.push(MaterialPageRoute(…))` direct, qui contourne les gardes ;
- une garde compare `state.matchedLocation` (pas l'adresse complète avec ses paramètres) et renvoie `null` sur sa propre destination, sans quoi elle boucle jusqu'à la limite de `go_router` ;
- aucune donnée personnelle dans les chemins ni les paramètres de route (ni numéro, ni nom, ni position) : un identifiant opaque (`/course/:id`) suffit ;
- avec la première garde métier, ajouter les tests « déconnexion pendant un écran protégé » (bascule seule vers la connexion, sans appel à `go`, grâce à `refreshOn`) et le même contrôle avec `push`.

**Exemple complet : l'écran d'accueil.** `main.dart` pose le `ProviderScope` ; `app.dart` (`ConsumerWidget`) lit `appRouterProvider` et le passe à `MaterialApp.router` ; `app_router.dart` déclare la route `/` vers `HomeScreen`, qui lit ses textes dans `AppLocalizations`. L'accueil n'a pas encore d'état métier. Modèle d'un état métier, à copier pour la première histoire qui en a un :

```dart
part 'ride_tracking.g.dart';

@riverpod
class RideTracking extends _$RideTracking {
  @override
  Future<Ride> build(String rideId) => ref.watch(rideRepositoryProvider).load(rideId);

  Future<void> cancel() async {
    await ref.read(rideRepositoryProvider).cancel(state.requireValue.id);
    ref.invalidateSelf();
  }
}
```

L'écran correspondant lit `ref.watch(rideTrackingProvider(id))` (un `AsyncValue` : chargement, erreur, donnée) et appelle `ref.read(rideTrackingProvider(id).notifier).cancel()`.

## Vérifier avant une pull request

Dans `mobile/shared`, `mobile/passager` et `mobile/chauffeur` :

```sh
flutter pub get --enforce-lockfile   # échoue si pubspec.lock n'est plus à jour
flutter gen-l10n                     # apps seulement
dart run build_runner build --delete-conflicting-outputs   # si le paquet déclare build_runner
flutter analyze
flutter test
```

Ces contrôles se lancent avant toute poussée (`CLAUDE.md`, « Façon de travailler »). Puis, pour une app : `flutter build apk --debug` ; pour le passager, sur Mac : `flutter build ios --debug --no-codesign`.

### Fichiers générés

Les fichiers produits par `build_runner` (Riverpod, drift : `*.g.dart`) sont **committés** et jamais modifiés à la main. C'est la règle des missions Codex (`docs/codex/missions.md`, vague 2, préalable 4 et consigne 2) ; l'ADR 0014 ne tranche pas ce point, il demande seulement que `dart run build_runner build` fasse partie de la CI. Les traductions de `flutter gen-l10n` (`lib/l10n/generated/`) restent ignorées par git.

La CI (`.github/workflows/mobile.yml`, étape « Génération de code (build_runner) et fichiers générés à jour ») lance `dart run build_runner build --delete-conflicting-outputs` dans `shared`, `passager` et `chauffeur`, après `flutter gen-l10n` et avant l'analyse et les tests. Elle échoue si la génération modifie ou crée un fichier suivi par git : relancer la commande en local et committer le résultat. Tant qu'un paquet ne déclare pas `build_runner` dans son `pubspec.yaml`, l'étape le dit dans le journal et passe sans rien faire ; elle s'active d'elle-même dès la déclaration.

Une modification de `pubspec.yaml` s'accompagne du `pubspec.lock` mis à jour par `flutter pub get`, committé dans la même pull request.

## Captures d'écran

Le workflow `.github/workflows/mobile-captures.yml` capture l'écran d'accueil des apps, pour les pull requests qui modifient des écrans :

| Fichier | App | Appareil |
| --- | --- | --- |
| `passager-android.png` | passager | émulateur Android 14, téléphone (`pixel_6`), portrait |
| `chauffeur-android.png` | chauffeur | émulateur Android 14, téléphone (`pixel_6`), portrait |
| `passager-ios.png` | passager | simulateur iPhone du runtime iOS le plus récent de la machine macOS ; seulement avec l'entrée `ios` |

- **Lancer** : onglet *Actions* du dépôt, workflow « Mobile — captures d'écran », bouton *Run workflow*, puis choisir la branche. Avec `gh` : `gh workflow run mobile-captures.yml --ref <branche>` (ajouter `-f ios=true` pour la capture iOS : macOS compte 10 fois sur le quota de minutes, ne la demander que si elle est nécessaire). Il se lance aussi seul, pour Android uniquement, sur une pull request qui modifie ce workflow ou `mobile/scripts/captures*`, et pas sur les autres pull requests mobiles.
- **Récupérer** : sur la page de l'exécution, section *Artifacts*, archive `captures-accueil` (les deux PNG Android, et le PNG iOS s'il a été demandé), conservée 14 jours. Avec `gh` : `gh run download <identifiant de l'exécution> -n captures-accueil`. Les artefacts `capture-partielle-*` sont intermédiaires (1 jour). Si la tâche iOS échoue, `captures-accueil` contient quand même les captures Android.
- **Langue** : français (langue de l'app sous Android, langue du simulateur sous iOS). Barre d'état figée à 12:00 quand l'appareil le permet.
- La logique est dans `scripts/captures-android.sh` et `scripts/captures-ios.sh`, utilisables en local avec un émulateur ou un simulateur ouvert (usage en tête de chaque script). Les PNG sont contrôlés : non vides, signature PNG, orientation attendue.

## Outillage (sans Flutter en local)

Le workflow `.github/workflows/mobile-outillage.yml` fait à la place d'un poste équipé de Flutter ce qui ne peut pas se faire dans un conteneur sans Flutter, sans accès à pub.dev ni aux artefacts GitHub Actions. Il se lance à la main sur une branche de travail et committe le résultat sur cette branche.

Le contrôle de la branche cible lit aussi ses règles de branche (rulesets). Sur l'offre gratuite d'un dépôt privé, GitHub répond 403 « Upgrade to GitHub Pro » : le workflow le signale par un avertissement et poursuit avec les seuls contrôles du nom, de la branche par défaut et du drapeau `protected`. Toute autre erreur de lecture fait échouer l'étape.

| Action | Ce que fait le workflow | Résultat sur la branche |
| --- | --- | --- |
| `dependances` | `flutter pub get` dans `shared`, `passager` et `chauffeur`, puis `dart run build_runner build --delete-conflicting-outputs` dans chaque paquet qui déclare `build_runner` | commit `chore(mobile): régénérer lock et code généré` : les `pubspec.lock` et les fichiers `*.g.dart` (`*.freezed.dart`, `*.drift.dart`) qui ont changé |
| `captures` | mêmes captures que `mobile-captures.yml` (Android sur Linux ; iOS sur macOS seulement avec `-f ios=true`) | commit `docs(design): captures d'accueil …` : `docs/design/captures/<date>-<branche>/` (`/` de la branche remplacé par `-`) |
| `captures-tests` | `scripts/captures-tests.sh` : dans `shared`, `passager` et `chauffeur`, `flutter pub get --enforce-lockfile`, `flutter gen-l10n`, puis `flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens` sur chaque `test/**/*_captures_test.dart` | commit `docs(design): captures des golden tests pour <branche>` : les PNG modifiés ou nouveaux sous `docs/design/captures/` (le dossier est celui écrit par le test) |

Lancer, depuis n'importe quel poste avec `gh` (la branche cible est une entrée, le workflow lui-même vient toujours de `main`) :

```sh
gh workflow run mobile-outillage.yml -f branche=lot1/mobile-file-locale -f action=dependances
gh workflow run mobile-outillage.yml -f branche=lot1/mobile-file-locale -f action=captures
gh workflow run mobile-outillage.yml -f branche=lot1/mobile-file-locale -f action=captures-tests
gh run list --workflow mobile-outillage.yml --limit 3     # suivre l'exécution
git pull                                                  # récupérer le commit
```

Règles :

- **Branches acceptées** : `lot*/…` et `tmp/…` seulement. `main`, toute branche protégée ou couverte par une règle de branche, et toute autre forme de nom sont refusées. Pas de poussée forcée : si la branche a avancé pendant l'exécution, la poussée est refusée, relancer.
- **Un passage à la fois par branche** (file d'attente) ; ne pousse que si quelque chose a changé (sinon le résumé de l'exécution le dit).
- **`dependances`** ne committe que `pubspec.lock` et les fichiers générés ; toute autre modification (par exemple de `pubspec.yaml`) fait échouer l'étape sans rien committer. Le `pubspec.yaml` modifié doit donc être poussé **avant** de lancer l'action.
- **`captures`** : Android seul par défaut. La tâche macOS (iOS), demandée par `-f ios=true`, est la seule qui coûte cher (minutes macOS décomptées 10 fois sur le budget Actions) ; ne lancer qu'une fois les écrans prêts. Si la capture iOS échoue, les captures Android sont quand même committées.
- **`captures-tests`** : pour les écrans réels (golden tests, vraies polices et icônes), sans émulateur ; c'est l'action à utiliser quand l'écran n'est pas l'accueil `/`. Aucun fichier `*_captures_test.dart` : l'action réussit et le dit, sans rien committer. Un test en échec fait échouer l'action sans rien committer. Tout fichier modifié hors de `docs/design/captures/**/*.png` (un test qui écrit ailleurs, par exemple) fait aussi échouer l'étape sans rien committer. Un test de capture écrit donc son PNG sous `docs/design/captures/` (chemin relatif dans le test) et s'exécute sans option (`FIDJU_CAPTURE` absent) comme simple test de rendu dans la CI normale.
- Le commit est signé du nom `Moustapha <moustapha@africa.blue-interaction.com>`. Aucun secret n'est utilisé ; seule la permission `contents: write` est donnée, aux tâches qui poussent.
- **La CI de la pull request ne se relance pas toute seule** : une poussée faite avec le jeton du workflow ne déclenche pas les autres workflows (règle de GitHub). Après le commit, relancer la CI par une poussée (`git commit --allow-empty -m "chore: relancer la CI" && git push`) ou par `gh workflow run mobile.yml --ref <branche>` (qui ne vérifie que les paquets touchés par la branche, une seule relance par commit de tête ; il ne compile pas pour iOS : ajouter `gh workflow run mobile-ios.yml --ref <branche>` au besoin), puis demander `@codex review` sur le nouveau commit de tête.
- Le workflow n'est déclenchable qu'une fois présent sur `main` : GitHub n'ouvre `workflow_dispatch` que pour les fichiers de la branche par défaut. Les modifications de ce fichier se testent donc après fusion.

## Client d'API (`mobile/shared/lib/src/api/`)

- **https obligatoire.** Hors mode debug, `ApiConfig.fromEnvironment()` refuse au
  démarrage une `FIDJU_API_BASE_URL` absente ou qui n'est pas en `https`
  (`ApiConfigException`, sans repli). En debug, `http` n'est admis que vers
  `10.0.2.2`, `localhost` ou `127.0.0.1`. `ApiClient` ne joint `Authorization:
  Bearer` que dans ces cas, et ne suit aucune redirection.
- **Clés d'idempotence.** Une clé fournie par l'appelant doit venir de
  `IdempotencyKey.generate()` (UUID v4) : jamais composée d'un numéro ou d'un
  identifiant. `verifyOtp` n'en porte pas et ne passe jamais par la file locale ;
  la file ne conserve ni code OTP ni jeton.
- **Journaux.** Ne jamais journaliser ni envoyer à un outil de rapport de
  plantage `detail`, `title` ni `errors[].message` (texte du serveur) : l'écran
  affiche le texte traduit qui correspond au `code`.
  Aucune position ni coordonnée non plus (départ, destination, repère, centre de
  la carte) dans un journal, un rapport de plantage ou un outil de mesure (ADR 0068,
  « Conséquences »).
- **Adresses.** Aucune donnée personnelle (numéro, position) dans les paramètres
  d'adresse : elle va dans le corps de la requête.
- **Android.** `INTERNET` est déclarée dans le manifeste principal des deux apps,
  avec une `network_security_config` qui interdit le trafic en clair (défense
  complémentaire : elle ne couvre pas `dart:io`).
## Session et jetons (`mobile/shared/lib/src/session/`)

Commune aux deux apps (L1-MOB-00e, issue #285). Les jetons ne sortent pas de
`SessionController` et du stockage sécurisé.

- **Stockage** : `SecureTokenStore` sur `flutter_secure_storage` (Android
  Keystore, trousseau iOS, accessible après le premier déverrouillage et sans
  sauvegarde). Deux entrées seulement : les jetons (avec leurs heures d'expiration
  et l'identifiant `sub` de l'utilisateur) et le dernier utilisateur connu ; les écritures passent par une file (un effacement demandé pendant une écriture passe après elle). Jamais
  dans drift, `shared_preferences` ni un fichier (un test lit les sources pour le
  vérifier).
- **Contrôleur** : `sessionControllerProvider` (`AsyncNotifier<SessionState>`,
  écrit à la main : `shared` ne déclare pas `riverpod_generator`). États
  `SessionSignedOut`, `SessionSignedIn` (utilisateur, expiration, aucun jeton),
  `SessionExpired(reason)` ; la session est relue au démarrage. `signIn(SessionGrant)`
  est appelée par les connexions (passager : code SMS ; chauffeur : Keycloak) ;
  `signOut()` efface les jetons de l'appareil d'abord, appelle ensuite la fin de
  session de Keycloak (au mieux, jamais mise en file), puis prévient les écouteurs.
  Les transitions (connexion, déconnexion, fin de session) passent l'une après
  l'autre : une connexion lancée pendant une déconnexion attend la fin de son
  nettoyage (un Keycloak qui ne répond pas la retarde de 5 s au plus).
- **Écouteurs** : `UserScopeListener` (`onUserChanged`, `onSessionExpired`),
  fournis par `userScopeListenersProvider` ; la file locale (mission 4) s'y inscrit.
  Au changement de compte, `onUserChanged` est appelé **avant** l'ouverture de la
  session ; s'il échoue, la connexion échoue. À l'expiration, seul `onSessionExpired`
  est appelé : rien n'est purgé. Des jetons **illisibles au démarrage** (stockage
  en panne, contenu mal formé : `TokenStoreUnreadable`) comptent comme une expiration
  (`SessionExpired(refreshExpired)`, pas `SessionSignedOut`) : les actions du chauffeur
  sont mises à l'écart avant la connexion d'un autre chauffeur, qui ne les purge pas.
  Même mise à l'écart au démarrage quand il n'y a plus de jetons mais qu'un dernier
  compte est encore connu (`readLastUserId`) : seule la déconnexion volontaire menée à
  son terme l'oublie, donc c'est une fin de session interrompue (app arrêtée entre
  l'effacement des jetons et l'isolement, isolement en échec, jeton de renouvellement
  échu), refaite à chaque démarrage ; l'état rendu reste `SessionSignedOut`. Première
  installation ou déconnexion volontaire terminée : rien n'est isolé.
  Si cette mise à l'écart échoue chez un écouteur, elle est refaite à la connexion d'un
  autre compte, et la connexion échoue si elle échoue encore (L1-MOB-00f).
- **Refus du compte ou du téléphone** : un `403 ACCOUNT_DISABLED`, `403 TABLET_REVOKED` ou
  `403 TABLET_IDENTITY_REQUIRED` reçu par la file locale ne supprime pas l'action (le cœur ne mémorise pas ces refus,
  ADR 0014 point 7). `OutboxProcessor` la met à l'écart avec les actions suivantes du
  même compte, clé d'idempotence d'origine gardée : elle n'est ni renvoyée en boucle, ni
  montrée, et repart à la reconnexion de son auteur (`OutboxRepository.onUserChanged`),
  dans la limite de 72 heures. `enqueue` rend `Queued` (ni refus définitif ni succès) et
  aucun résultat n'est publié sur `outcomes`. Les autres `403` (`FORBIDDEN`) restent des
  refus définitifs (L1-MOB-00f).
  Le refus ne vise que la session qui l'a reçu (même principe que `_endIfCurrent` de
  `SessionRequestRunner`, par l'époque de la session : `CurrentUserSource.currentSessionMark`
  puis `refusalStillApplies`). Reçu en retard, après une déconnexion puis une reconnexion
  du même compte, il n'isole rien : l'action reste en file, avec sa clé, et repart dans
  l'ordre sous la nouvelle session au cycle suivant, sans boucle (le cycle en cours
  s'arrête). Si la session a déjà été terminée par ce refus (cas normal), ou si un autre
  compte est connecté, les actions sont isolées comme avant : jamais envoyées sous le
  jeton d'un autre. Le contrôle est refait après l'écriture : une reconnexion arrivée
  pendant l'écriture libère aussitôt ce qui vient d'être isolé.
- **Renouvellement** : interface `TokenRefresher`, que chaque app branche par
  `tokenRefresherProvider`. `PublicClientTokenRefresher` (app passager) poste
  `grant_type=refresh_token` sur le point de jeton de l'émetteur
  `--dart-define=FIDJU_KEYCLOAK_ISSUER=<adresse du royaume>` (https obligatoire hors
  debug, comme `FIDJU_API_BASE_URL`). L'app chauffeur n'en reçoit pas ici (client
  confidentiel de la tablette, ADR 0040). Un seul renouvellement à la fois ; le
  jeton d'accès est renouvelé quand il expire dans moins de `SessionConfig.refreshMargin`
  (60 s par défaut) ; le nouveau jeton de renouvellement remplace l'ancien. Refus
  (`invalid_grant`) ou autre réponse 4xx au format d'erreur OAuth, champ `error` présent (`invalid_client`, `unauthorized_client`, erreur de configuration) : session expirée ; panne passagère (5xx, 408, 429, réponse illisible ou JSON sans `error`, redirection, réseau, délai) : session gardée.
- **Requêtes** : `SessionAccessTokenSource` (à passer à `ApiClient(tokens: …)`) et
  `SessionRequestRunner.run(() => api…)` : sur `401`, un renouvellement puis un seul
  nouvel essai (même clé d'idempotence) ; un second `401` efface les jetons et
  demande la reconnexion ; `403 ACCOUNT_DISABLED`, `TABLET_REVOKED` ou
  `TABLET_IDENTITY_REQUIRED` effacent les jetons sans attendre. Une requête n'est jamais
  rejouée, ni continuée, sous la session d'un autre utilisateur : l'enveloppe relève
  l'époque de la session (`sessionEpoch`) et `SessionAccessTokenSource` refuse de
  joindre un jeton d'une autre époque (`SessionChanged`). Les routes
  d'authentification (`requestOtp`, `verifyOtp`) ne passent pas par cette enveloppe.
- **Garde** : `SessionGuard(signInLocation: '/connexion', isProtected: …).call`
  dans `guards`, `refreshOn: sessionRefresh`, puis `guard.followSession(ref, router)` (go_router ne relance pas les gardes sur un écran ouvert par `push` : cet appel ramène à la connexion, par `go`, quand la session est perdue). Elle n'agit que sur les routes que
  l'app désigne par `isProtected` (ADR 0061, point 3 : l'app passager n'en désigne
  aucune avant « Commander » ; l'app chauffeur protège tout sauf « /connexion »).

### Connexion du passager (L1-ACC-01, partie 4)

- Écran `/connexion` (`mobile/passager/lib/features/auth/`) : numéro (+221 fixe, 9
  chiffres), puis code SMS, sur une seule route à deux étapes. Il s'ouvre par
  `requireSession(context, ref, returnTo: …)`, que « Commander » appellera : sans
  session, l'écran s'ouvre et ramène à la route d'origine après la connexion.
  Hors « Commander », il ne s'ouvre seul qu'à la fin d'une session (voir « Session à
  l'ouverture de l'app » plus bas) ; destination et prix restent sans compte (ADR 0061).
- Le numéro et le code ne sont jamais journalisés ni gardés : la clé d'idempotence de
  `requestOtp` reste en mémoire le temps d'une tentative ; `verifyOtp` n'en porte pas.
  Aucune de ces deux routes n'entre dans la file locale (ADR 0014).
- Sous le champ du numéro : le texte d'information et le lien « Politique de confidentialité »
  (`https://fidju.sn/confidentialite`, ouvert dans le navigateur du système), ADR 0067.
  Pendant un blocage du numéro, le code saisi est effacé et « Renvoyer le code » n'est pas
  proposé : un nouveau code ne lève pas le blocage (contrat, `requestOtp`).
- **Code consommé** (issue #683) : après un code correct ou jugé mort, le code ne repart jamais à `verifyOtp` (`LoginState.codeStatus`, garde dans le contrôleur, touche « Terminé » comprise). L'écran n'affiche alors ni champ, ni libellé, ni « Code envoyé au… » : un seul bandeau d'erreur (`StatusBanner`, une seule zone vive) dit pourquoi, le clavier se ferme, le champ est vidé.
  - **Refus** : `403 ACCOUNT_DISABLED` (« Ce compte est désactivé… ») ; tout autre `403` (« La connexion est refusée pour ce numéro… », sans supposer la cause). Un nouveau code donnerait le même refus : seul « Changer de numéro » est proposé, une fois.
  - **Nouveau code à demander** : `502 IDENTITY_PROVIDER_ERROR`, succès `2xx` illisible (`OtpVerificationUnreadable`, distinct d'un `502` du frontal), `OTP_EXPIRED`, jetons non gardés sur le téléphone (`sessionFailed`). Le geste est « Demander un nouveau code », inactif avec le délai restant tant que `resendAvailableAt` n'est pas atteint (contrôleur et écran).
  - **Nouveau code qui échoue** (réseau, `429`, trop tôt) : le code reste consommé, « Se connecter » ne revient pas ; le texte de l'échec s'ajoute dans le même bandeau (pas de second bandeau hors connexion), le délai restant n'est dit que sous le bouton.
  - **Autres pannes** (500, 503, 504, `502` sans ce code, coupure) : inchangées, le code reste renvoyable. `401` : erreur générale, aucune session touchée.
  - **`requestOtp`** : tout `403` (y compris `ACCOUNT_DISABLED`) est l'erreur générale, car la possession du numéro n'est pas prouvée. Un succès illisible reste « service indisponible ».
  - **Textes proposés, non écrits au contrat** : refus sans cause, panne d'identité, code expiré, connexion non ouverte (`app_fr.arb`).
- **Captures** : `test/auth/login_captures_test.dart` (360 × 800, 100 % et 200 %, six états) vers `docs/design/captures/2026-12-17-passager-connexion-refus/`, produites par l'action `captures-tests`.
- **Session à l'ouverture de l'app** (issue #692, ADR 0086 : « renouvellement à l'ouverture de l'app ; retour à l'écran du numéro quand la session a pris fin »). Trois providers, surveillés par `PassagerApp` :
  - `sessionOpeningProvider` (`features/auth/session_opening.dart`) : **renouvelle la session à chaque ouverture de l'app**, même si le jeton d'accès est encore valable (contrat « Durée de session » d'`openapi.yaml` : chaque ouverture repousse la fin de la session de 30 jours). Deux moments seulement : la session lue au démarrage, et chaque retour au premier plan après un vrai passage en arrière-plan (`hidden` ou `paused`, vu par `onHide`) : `inactive` puis `resumed` (volet de notifications, demande d'autorisation du système) ne renouvelle pas. Jamais juste après une connexion (jetons neufs). `SessionController.accessToken()` ne renouvelle que sous 60 s de marge ; le renouvellement forcé passe donc par `SessionController.renewAfterUnauthorized(epoch:, version:)`, détourné de son usage (il renouvelle sans condition, partage le renouvellement en cours avec les appels au cœur, rend `false` si la session est close et lève sur une panne passagère), sans toucher à `shared/`. L'époque et la version des jetons sont lues juste avant l'appel, après l'attente de la lecture au démarrage. Une panne passagère (réseau, serveur, délai) est avalée : session gardée, rien d'affiché ; le renouvellement repart une seule fois au retour du réseau, ou à l'ouverture suivante. `connectivity_plus` émet l'état courant à chaque abonnement : l'écoute ne retient que le passage de « hors ligne » à « en ligne » vu sur cet abonnement (`skipWhile` puis `where`), sinon un réseau actif et un Keycloak en panne boucleraient. Un refus (`TokenRefreshRejected`) ou un jeton de renouvellement échu ferme la session comme pour tout appel.
  - `sessionEndLoginProvider` (`features/auth/session_end_login.dart`) : quand la session passe à `SessionExpired` (au démarrage ou en cours d'usage), sauf `accountDisabled`, ouvre `/connexion` par `push` au-dessus de l'écran courant, avec cet écran pour route de retour (`/suivi` pour l'annulation, qui n'existe qu'au-dessus du suivi). Une seule fois par fin de session, jamais si `/connexion` est déjà affiché (flux de « Commander ») ni pour `SessionSignedOut` (première installation, déconnexion volontaire). Au démarrage le routeur n'est monté qu'une fois la session lue : l'ouverture attend que `routerDelegate.currentConfiguration` ait des routes (image suivante, tant que la fin de session dure), sinon la pile n'aurait pas d'accueil dessous. `core/router_locations.dart` (`openPaths`) rend les chemins des écrans ouverts, y compris ceux ouverts par `push` (`matchedLocation` du dernier écran, réduit à son chemin).
  - `rideRecoveryProvider` : retrouve la course à **chaque** ouverture de session (au lancement, et à la reconnexion), pas seulement au lancement. `OrderController.recoverOpenRide` partage la lecture en cours de la même session : le suivi monté (`reopenOpenRide`) et la reprise demandent ensemble, une seule lecture part. Si l'écran de connexion est encore ouvert quand la course est trouvée, le suivi n'est ouvert que si le passager est ensuite à l'accueil ; une commande en cours (`awaitingLogin`) n'est pas déplacée.
  - **Commande interrompue par la fin de session** : si la session prend fin pendant « Commander » (`401` définitif), la commande passe à `awaitingLogin` avec sa tentative (même clé : le cœur n'a rien créé après un `401` définitif, et rend la course déjà créée s'il y en a une). L'écran du numéro s'ouvre seul (`sessionEndLoginProvider`) et la commande repart une seule fois à la connexion, jamais sur un simple renouvellement de session déjà ouverte, et jamais sous un autre compte (la commande est alors abandonnée). Si le passager ferme l'écran sans se connecter (`OrderController.abandonLogin`, appelée à la fermeture de l'écran), la commande n'est plus en attente : une connexion ultérieure sans rapport ne la lance pas, et « Commander » (« Se connecter ») repart avec la même clé. Le bouton « Se connecter » de la barre de commande n'ouvre la connexion que si aucune session n'est ouverte. Règle unique « la tentative appartient à ce compte » (`_orderUser`, `_isForeign`) : `resume()` et `order()` n'envoient jamais la tentative d'un compte sous un autre (clé et estimation neuves), et une course créée (`201`) ou retrouvée (`409`) après la fin de session n'est pas gardée : session fermée, la commande attend la reconnexion avec la même clé ; autre compte connecté, la tentative est oubliée et l'état revient à `idle`. Compte désactivé pendant l'envoi : échec « compte désactivé », sans attente de connexion. Écran du numéro fermé pendant que la requête est en vol : la fin de session qui suit donne l'échec « session expirée » avec « Se connecter », pas une commande en attente sans écran.
  - **Bandeau** : l'écran du numéro, à l'étape du numéro, affiche un `StatusBanner` d'information (variante `warning`, la seule qui ne soit pas une erreur) « Votre session a pris fin… » (`loginSessionEndedBanner`) quand l'état de session est `SessionExpired` hors `accountDisabled`. Il disparaît à l'étape du code, et laisse la place au bandeau « Pas de réseau » (une seule zone vive de bandeau).
  - **Captures** : `test/auth/login_session_ended_captures_test.dart` (360 × 800, 100 % et 200 %) vers `docs/design/captures/2026-12-17-passager-session-terminee/`, produites par l'action `captures-tests`.
- Au démarrage, l'app affiche un écran d'attente neutre, sans contenu local, tant que
  `sessionControllerProvider` lit le stockage sécurisé.
- La configuration Keycloak est lue dans `main()` (`KeycloakConfig.fromEnvironment`,
  client `fidju-passenger-app`) ; `tokenRefresherProvider` et `sessionEnderProvider`
  sont branchés dans `passengerSessionOverrides`.
- Règle pour les prochaines missions : tout appel authentifié passe par
  `SessionRequestRunner.run`, avec `apiClientProvider` (qui lit le jeton par
  `SessionAccessTokenSource`). Aucun appel authentifié n'existe encore côté passager.

## Carte et localisation (ADR 0068)

App passager : écran « Où allez-vous ? » (`lib/features/ride/departure/` pour le départ, `destination/` pour la destination). Le départ est la position du téléphone, modifiable en déplaçant la carte sous un viseur fixe ; sans position (refus, localisation coupée, délai dépassé), la carte s'ouvre sur le centre-ville et le passager place le départ lui-même. Le départ est gardé en mémoire par `departureProvider`, pour l'écran du prix.

- **Carte** : paquet `maplibre` 0.4 (MapLibre Native), fond de tuiles PMTiles auto-hébergé `ziguinchor.pmtiles` lu par plages HTTP, glyphes auto-hébergés, aucun service tiers ni clé. Style versionné dans `shared/assets/map/fidju-carte.json` (sans adresse en dur ni sprite), produit par `scripts/generer-style-carte.mjs` (à lancer depuis `backoffice/` après `npm ci`). Attribution « © les contributeurs d'OpenStreetMap » toujours visible, lien vers `openstreetmap.org/copyright` ouvert dans le navigateur.
- **Origine des tuiles** : `--dart-define=FIDJU_MAP_BASE_URL=<adresse>` facultative ; sans elle, l'adresse de l'API suivie de `/carte`. Mêmes règles que `FIDJU_API_BASE_URL` : https obligatoire hors debug (`http` admis en debug vers un hôte local seulement), refus au démarrage sinon (`MapConfig`). En développement, pour voir la carte avec un cœur lancé seul : `--dart-define=FIDJU_MAP_BASE_URL=https://recette.fidju.sn/carte`.
- **Localisation** : paquet `geolocator` derrière l'interface `LocationReader` de `shared/`. Lecture ponctuelle (ouverture de l'écran, bouton « Ma position »), jamais de flux ni de lecture en arrière-plan. L'autorisation n'est demandée au système qu'après l'explication en français. Réglages natifs dans `scripts/appliquer-reglages-plateforme.sh` : `ACCESS_FINE_LOCATION` et `ACCESS_COARSE_LOCATION`, service de premier plan du plugin retiré (Android) ; `NSLocationWhenInUseUsageDescription` seule (iOS).
- **Construction iOS** : passer `BYPASS_PERMISSION_LOCATION_ALWAYS=1` dans l'environnement (`BYPASS_PERMISSION_LOCATION_ALWAYS=1 flutter build ios …`), sans quoi l'appel `requestAlwaysAuthorization` du plugin reste compilé (ADR 0068). Les workflows `mobile-ios.yml`, `mobile-captures.yml` et `mobile-outillage.yml` restent à adapter par `devops`.
- **Position** : en mémoire seulement ; jamais journalisée, jamais écrite sur l'appareil par l'app, envoyée seulement dans le corps de `createPriceEstimate` (écran du prix), et nulle part ailleurs pour l'instant (ADR 0068, point 6). Aucune coordonnée dans une adresse ni un paramètre de route.
- **Cache de la carte** : le moteur (MapLibre Native) garde dans son cache ambiant les tuiles déjà vues, donc les zones regardées, dans `maplibre_native.db` du dossier de support de l'app (`getApplicationSupportDirectory` de `path_provider`, vérifié dans le code du paquet `maplibre` 0.4.0 ; le fichier lui-même n'a pas été observé sur un appareil). Ces données sont publiques mais révèlent les lieux regardés : le cache est exclu des sauvegardes. Android : `allowBackup="false"`, `data_extraction_rules.xml` (cloud-backup et device-transfer) et `backup_rules.xml` (Android 8 à 11) excluent toutes les données de l'app, jetons du stockage sécurisé compris (ADR 0014, point 7) ; iOS : `AppDelegate.swift` pose `isExcludedFromBackup` sur le dossier Application Support à chaque lancement, avant la carte (le dossier entier, faute de pouvoir confirmer l'emplacement du fichier sans exécution ; il contient aussi les repères enregistrés, eux aussi à ne pas sauvegarder). Le marqueur de premier lancement de l'app passager (`fidju_first_launch.v1`, L1-ACC-04, ADR 0066) est dans ce même dossier et dépend de cette exclusion : ne pas la retirer sans revoir L1-ACC-04, sinon une restauration pourrait ramener le marqueur sans effacer une session héritée. Réglages dans `scripts/appliquer-reglages-plateforme.sh`.
- **Taille du cache : écart à trancher.** L'ADR 0068 (décision 4) demande un cache « borné », mais aucune taille maximale n'est fixée et aucune mesure n'a pu être faite (ADR 0068, option 4 A : « fixée par l'agent `mobile` après mesure de l'essai »). Le paquet l'expose : `(await OfflineManager.createInstance()).setMaximumAmbientCacheSize(bytes: …)` (`maplibre_platform_interface`, présent dans `maplibre` 0.4.0). Il n'est pas appelé : `departure_map.dart`, et de même `ride_approach_map.dart` dans l'app chauffeur (même moteur, même cache des tuiles vues autour de la prise en charge, exclu des sauvegardes), laissent la limite par défaut du moteur, sans valeur choisie ici. Question au product owner : quelle taille maximale, ou valide-t-il une valeur proposée après mesure de l'essai sur appareil ?
- **Tests** : la logique se teste avec un faux `LocationReader` et un faux widget de carte (`departureMapBuilderProvider`), sans carte native ni GPS.

## Connexion chauffeur (`mobile/chauffeur/lib/features/auth/`, ADR 0055, 0058, 0059 et 0065)

- **Parcours** : code d'autorisation OAuth avec PKCE (S256), `state` vérifié, `prompt=login`, aucun `ui_locales` (ADR 0057). Le matricule et le mot de passe sont saisis dans la page de Keycloak, affichée dans une vue web intégrée sans barre d'adresse. Le code Dart n'exécute aucun script dans la page et n'en lit rien.
- **Vue web** (règles 4a à 4j de l'ADR 0055) : accès aux fichiers et aux contenus (`content://`) coupé, géolocalisation et permissions de la page refusées, adresse de retour d'un schéma privé seulement, https seulement, erreur de certificat = chargement annulé, navigations du document principal limitées à l'origine exacte de Keycloak sous `/auth/realms/fidju/`, adresse de retour interceptée avant tout chargement, session web effacée avant chaque demande et à chaque déconnexion, remplissage automatique exclu (`MainActivity`), débogage coupé par défaut, y compris dans une compilation `--debug` (l'APK de recette en est une) : il exige `--dart-define=FIDJU_WEBVIEW_DEBUG=true` en plus, et `false` est toujours transmis explicitement à Android, `FLAG_SECURE` par écran (canal `sn.fidju.chauffeur/secure_screen`).
- **Sous-ressources** : `webview_flutter` ne permet pas de filtrer les sous-ressources de la page. La parade est la politique CSP de Keycloak (issue #294) : la fusion de la pull request attend son déploiement et sa vérification.
- **Jeton** : refusé, et jamais enregistré, si le rôle `DRIVER` manque dans `realm_access.roles` ou si `azp` n'est pas l'identifiant du client. La fin de la session Keycloak passe par `sessionEnderProvider` : tant que l'adaptateur du téléphone n'est pas branché, elle ne fait rien hors tests (voir ci-dessous).
- **Échange du code** : interface `TabletCodeExchanger`. Le client confidentiel de la tablette et l'adaptateur de renouvellement (assertion signée par le Keystore, ADR 0040) ne sont pas livrés ici : par défaut l'échange échoue sans ouvrir de session. L'échange du code, le renouvellement (`tokenRefresherProvider`) et la fin de session Keycloak (`sessionEnderProvider`) demandent la même assertion signée : ils doivent être livrés ensemble, avec un test du branchement dans `main()`. Condition de toute diffusion.
- **Démarrage** : `SessionGate` affiche un écran d'attente neutre tant que la session n'est pas lue ; aucun contenu du chauffeur n'est rendu avant.
- **Réglages** : `DriverAuthConfig.fromEnvironment()` lit `FIDJU_DRIVER_KEYCLOAK_ORIGIN`, `FIDJU_DRIVER_CLIENT_ID` et `FIDJU_DRIVER_REDIRECT_URI` une fois, dans `main()`. L'identifiant doit être de la forme exacte `fidju-tablette-<UUID>` (minuscules). **Compilation de recette** (ADR 0087) : `--dart-define=FIDJU_RECETTE_MISE_EN_SERVICE=true` remplace `FIDJU_DRIVER_CLIENT_ID`, qui doit alors être absent : l'identifiant vient de l'écran de mise en service du téléphone de test (voir `mobile/chauffeur/README.md`), l'origine de Keycloak et l'adresse de retour restent fixées à la compilation. Faux par défaut : dans toute autre compilation, l'écran est inatteignable (ni porte, ni route, ni démarrage qui y mène).
- **Non affiché** : la ligne tricycle et téléphone de la maquette (aucune route du contrat ni réglage ne la fournit avant la connexion).

## Actions en attente d'envoi (`mobile/chauffeur/lib/features/queue/`, L1-MOB, proposition 34 du design)

- **Entrée** : le bandeau « Hors réseau » est touchable (« Voir ») sur les écrans de service, de fermeture, de course, de course hélée et d'encaissement. `openQueueScreen(context, fromRide:)` pose l'écran par-dessus l'origine ; « Revenir au service » ou « Revenir à la course » (`fromRide`) le ferme. Une proposition ou une course attribuée qui arrive ferme l'écran, et avec lui un écran d'origine poussé par-dessus l'accueil (même règle que le signalement, `lib/features/offer/offer_arrival.dart` ; test `test/features/queue/queue_offer_arrival_test.dart`). Le bandeau de l'alerte reste informatif.
- **Lecture de la file** : `OutboxRepository.pendingActions()` et `watchPendingActions()` (`fidju_shared`) rendent les actions du compte courant, isolées exclues, en lecture seule (`OutboxPendingAction` : clé, méthode, chemin, heure de mise en file, corps décodé). Rien ne se supprime depuis l'écran.
- **États d'une ligne** : « En attente » (encore dans la file), « Envoyée » (résultat `Sent` de la file), « Refusée » (résultat `Rejected`). Une ligne qui sort de la file sans résultat n'est jamais dite envoyée. Le sort d'une action refusée n'est pas affirmé (question ouverte de la proposition 34).
- **Repère** : seul le montant d'un encaissement est lisible dans la file (`amountXof`). Le contrat ne donne pas de code de course lisible : les autres actions n'affichent que leur type et leur heure.
- **Heure** : heure de mise en file (`createdAt`), affichée en heure de Dakar.
- **Captures** : `test/features/queue/queue_captures_test.dart`, dossier `docs/design/captures/2026-12-06-chauffeur-file-attente-envoi/`, produites par l'action `captures-tests` du workflow `mobile-outillage.yml`.

## Rappel d'un encaissement en espèces en file (`mobile/chauffeur/lib/features/payment/cash_reminder.dart`, L1-PAY-01, proposition 52 du design)

- **Portée** : première partie seulement, la carte de rappel sur « Disponible » pour un encaissement en file, pas encore reçu par FIDJU. Hors de cette partie (questions ouvertes 53 à 57 de `docs/design/README.md`) : l'état « refusé », le rappel du kilométrage de fin, l'écran « course concernée » complet.
- **Source** : la file locale (`QueueGateway.watchPending()`), pas le contrôleur d'encaissement. `queuedCashReminderOf` retient le plus ancien encaissement en espèces dont le corps donne la course et le montant ; `queuedCashReminderProvider` suit la file et passe à `null` dès que l'action la quitte. Une action sortie de la file par un refus du cœur efface donc aussi le rappel : l'état « refusé » reste à livrer. Après une erreur de lecture de la file, la valeur qui revient est toujours republiée, même égale à celle d'avant (`distinctAcrossErrors`) : la carte réapparaît. À la remise à zéro (changement de compte, fin de session), le fournisseur reconstruit garde la valeur d'avant en chargement : la carte n'affiche rien tant que le nouveau flux n'a pas émis (`state.isLoading`), jamais le rappel du compte précédent.
- **Carte** : `CashQueuedReminderCard` (carte sombre à filet jaune, 64 dp au moins, sans rouge), au-dessus de l'état de « Disponible ». Elle ne désactive aucun bouton. Touchée, elle ouvre `CashPaymentScreen` de la course (« Payée · en file »). Si une proposition de course ou une attribution par l'opérateur arrive pendant cette consultation, la route se ferme d'elle-même (`_CloseOnOffer`) : la proposition passe devant.
- **Textes** : `cashQueuedTitle` (repris), `cashReminderQueuedText` (2e phrase de `cashQueuedNotPaid`, reprise telle quelle) et `cashReminderSee` (« Voir la course », texte proposé, non validé).
- **Captures** : `test/features/service/cash_reminder_captures_test.dart`, dossier `docs/design/captures/2026-12-10-chauffeur-rappel-encaissement-en-file/`, à produire par l'action `captures-tests` du workflow `mobile-outillage.yml`.

## Base locale chiffrée du chauffeur (`mobile/chauffeur/lib/data/local/`, L1-MOB-00f partie 1, ADR 0014 point 7)

- **Deux bases, un dossier** : `fidju_outbox.db` (file des actions, `OutboxDatabase` de `fidju_shared`) et `fidju_positions.db` (file des positions, `PositionDatabase`) dans `fidju_db/`, sous le dossier de support de l'app (`getApplicationSupportDirectory`, le dossier `files` d'Android). Deux fichiers parce que chaque base a sa propre version de schéma ; elles partagent la même clé.
- **Chiffrement** : schéma SQLCipher (version 4) fourni par SQLite3 Multiple Ciphers. Avec `sqlite3` 3.x, la bibliothèque native vient d'un crochet de construction, plus de `sqlite3_flutter_libs` ni de `sqlcipher_flutter_libs` : `pubspec.yaml` choisit la variante chiffrante (`hooks: user_defines: sqlite3: source: sqlite3mc`). À l'ouverture, `configureEncryption` vérifie que la bibliothèque chiffre (`PRAGMA cipher`), pose le schéma `sqlcipher` puis la clé, et lit la page de schéma : sans chiffrement ou avec une mauvaise clé, l'ouverture est refusée, jamais faite en clair.
- **Clé** : 32 octets de `Random.secure()`, tirés une seule fois au premier lancement, gardés dans `flutter_secure_storage` (Android Keystore) sous `fidju.chauffeur.local_database_key`. Jamais dans le dépôt, la base, des préférences ni un journal ; aucune erreur ne la porte.
- **Clé absente ou illisible alors que des bases existent** : l'app refuse d'ouvrir (`DatabaseKeyException`) et ne crée pas de nouvelle clé, pour ne pas laisser sans le dire des actions et des positions illisibles. Elle ne supprime rien. `LocalDatabases.reset` (supprime les bases et la clé) existe pour une remise à zéro volontaire ; qui la déclenche, et avec quel écran, reste à décider.
- **Branchement** : `LocalDatabases.open(directory: await LocalDatabases.defaultDirectory(), keyStore: FlutterSecureKeyValueStore())` avant `runApp`, puis `ProviderScope(overrides: localDatabasesOverrides(databases))` fournit `outboxDatabaseProvider` et `positionStoreProvider`. Pas encore fait dans `main.dart` (réserve R1 de l'ADR 0076, partie suivante).
- **Sauvegardes Android** : `allowBackup="false"`, `data_extraction_rules.xml` (cloud-backup et device-transfer) et `backup_rules.xml` (Android 8 à 11) excluent les domaines `file` et `database` (donc `fidju_db/`), ainsi que `sharedpref` (la clé reste dans le Keystore et ne se restaure pas ailleurs). Réglages dans `scripts/appliquer-reglages-plateforme.sh`, communs aux deux apps ; contrôle : `test/data/local/backup_rules_test.dart`.
- **Tests** : `test/data/local/` ; les tests de base chiffrée s'exécutent avec la bibliothèque `sqlite3mc` construite par le crochet (`flutter test`).

## Base locale de l'app passager (`mobile/passager/lib/data/local/`, L1-MOB-00f partie 2, ADR 0014 point 7)

- **Une base, non chiffrée** : `fidju_outbox.db` (file des actions, `OutboxDatabase` de `fidju_shared`) dans `fidju_db/`, sous le dossier de support de l'app (`getApplicationSupportDirectory`). Fichier SQLite ordinaire (`drift/native.dart`, bibliothèque native fournie par le crochet de `sqlite3`) : le chiffrement n'est pas retenu au pilote pour l'app passager. Les jetons de session restent dans le Keystore ou le Keychain, jamais dans cette base ; la file ne garde ni `Authorization`, ni jeton, ni code SMS.
- **Provider et démarrage** : `main()` est asynchrone et appelle `tryOpenLocalDatabases()` avant `runApp`, après la lecture des configurations (L1-SAF-01 partie passager 2, issue #744). La base ouverte est fournie par `passengerOutboxOverrides(databases)` (`lib/core/outbox_wiring.dart`) : base, réglages `passengerOutboxConfig`, compte courant lu dans la session du socle (une action n'est envoyée que sous la session de son auteur), client d'API de l'app, écouteur de session de la file (purge au changement de compte, mise à l'écart à l'expiration) et file de l'alerte. `AlertHost` et `OutboxHost` (relance de la file au démarrage, au retour du réseau et à la connexion) sont posés autour de l'app. **Si la base ne s'ouvre pas** (erreur quelconque : dossier inaccessible, fichier illisible, exclusion de sauvegarde refusée), `tryOpenLocalDatabases` rend `null` : l'app démarre quand même, sans écran bloquant, sans file ni hôtes, et l'alerte garde son envoi direct (inactif sans réseau). Rien n'est effacé, ouvert autrement ni journalisé : l'erreur n'est pas gardée (elle pourrait citer un chemin). L'ouverture ne touche pas au marqueur du premier lancement (`first_launch.dart`, nettoyage de la session héritée sur iOS) : la base vit dans `fidju_db/`, le marqueur est un autre fichier du même dossier de support, et la base est supprimée avec l'app.
- **Réglages de la file** : un seul fichier, `lib/core/outbox_config.dart` (`passengerOutboxConfig`), mêmes valeurs que `chauffeurOutboxConfig` : âge maximal 72 heures (ADR 0014), premier délai 5 s, plafond 5 min, `Retry-After` par défaut 30 s, cycle 30 s ; l'alerte (`triggerSafetyAlert`) est déclarée opération indépendante. Ces valeurs sont décidées : âge maximal par l'ADR 0014, rythme des renvois par le product owner titulaire le 16 décembre 2026 (#678, question 2, réponse « A » de « 678 A A »).
- **Sauvegardes Android** : mêmes règles que le chauffeur (`allowBackup="false"`, `data_extraction_rules.xml`, `backup_rules.xml` : domaines `file` et `database` exclus, donc `fidju_db/`) ; contrôle : `test/data/local/backup_rules_test.dart`.
- **Sauvegardes iOS** : à l'ouverture, `BackupExclusion` (canal `sn.fidju.passager/backup`, gestionnaire dans `ios/Runner/AppDelegate.swift`, ajouté par `scripts/appliquer-reglages-plateforme.sh`) marque le dossier, le fichier de base et ceux de ses fichiers `-wal`, `-shm`, `-journal` qui existent comme exclus (`isExcludedFromBackup`). Le dossier étant exclu, les fichiers annexes créés plus tard par SQLite le sont aussi ; `excludeFromBackup()` peut être rappelée. Si l'exclusion échoue, l'ouverture échoue (base refermée, rien de supprimé). Le gestionnaire iOS n'est pas exécuté par la CI de tests : les tests couvrent le code Dart avec un faux canal et le contenu de l'`AppDelegate`.
- **Tests** : `test/data/local/` (règles Android et canal iOS, ouverture sans chiffrement, exclusion demandée pour chaque fichier, provider, ouverture au démarrage qui échoue sans rien effacer) ; `test/core/outbox_wiring_test.dart` (assemblage des surcharges, base réelle dans un dossier temporaire, redémarrage simulé, changement de compte).
- **Questions ouvertes** (non tranchées) : clé perdue, Keystore illisible et remise à zéro (côté chauffeur, arbitrage B2) ; âge maximal des commandes en file (issue #287). La commande en file hors ligne n'est pas faite (issue #287) : la file ne porte que l'alerte de sécurité.

## Paiement Wave par le QR fixe du marchand (`mobile/chauffeur/lib/features/payment/wave_qr_*`, issue #562, ADR 0081 et 0082)

- **Route** : `declareWaveQrPayment` (`POST /api/v1/rides/{rideId}/payments/wave-qr`, contrat 3.21.0), déclarée dans `ApiOperation`. Corps : `amountXof` (le montant dû entier lu au cœur, jamais saisi) et `occurredAt`. Aucune référence de transaction, aucune donnée du passager.
- **Entrées** : « Paiement par Wave » (bouton blanc sous « Encaisser en espèces ») sur « Course terminée », de toute origine ; bouton secondaire sur « Paiement Wave en attente » et après un paiement Wave refusé ou abandonné (la déclaration annule côté cœur le paiement en ligne encore en attente). Le paiement « une partie par Wave » n'est pas proposé : le contrat ne l'ouvre pas. **Seulement si le réglage du cœur est actif** (ADR 0089, ci-dessous) ; ce sont les deux seules entrées de l'app (`ride_screen.dart`), contrôlé par `test/features/payment/wave_qr_entries_test.dart`.
- **Un toucher** : « Le passager a payé par Wave » déclare sans confirmation ni saisie. « déclaré », jamais « confirmé ».
- **Sans réseau** : la déclaration est mise en file avec sa clé d'idempotence (générée une fois par la file, gardée aux renvois) ; l'écran dit « Payée · en file ». Au retour du réseau, le résultat de la file est lu par sa clé seule ; une déclaration retrouvée dans la file à la réouverture n'est jamais renvoyée sous une autre clé.
- **Refus** : 409 `PAYMENT_ALREADY_COMPLETED` (état payé, rien d'affirmé), 409 `PAYMENT_NOT_ALLOWED_IN_STATUS`, 422 `PAYMENT_AMOUNT_MISMATCH`, 403, 404, 401 : messages dans `app_fr.arb` (préfixe `waveQr`), course gardée à l'écran. La déclaration reçue après la fermeture du service n'a pas de code au contrat (question 79) : message générique.
- **Marchand** : « [à fournir] » tant que l'issue #12 n'est pas fournie ; aucun QR réel, numéro ni nom de compte. Le QR est un pictogramme générique.
- **Captures** : `test/features/payment/wave_qr_captures_test.dart`, dossier `docs/design/captures/2026-12-06-mobile-chauffeur-paiement-wave-qr/`, produites par l'action `captures-tests` du workflow `mobile-outillage.yml`.
- **Réglage du cœur inactif : bouton masqué** (ADR 0089, L1-RID-03, contrat 3.26.0). L'app lit `Shift.waveQrPaymentEnabled` avec le service ouvert (`getCurrentShift`, `openShift`) : champ absent, `null`, `false` ou illisible = inactif, seul le booléen `true` active (`Shift.waveQrPaymentEnabled`, `shift_models.dart`). `waveQrOfferedProvider` (`wave_qr_availability.dart`) dit si le QR fixe est offert : service lu **et** réglage actif **et** pas de refus du cœur pendant ce service. Il suit le service du chauffeur courant (`ServiceController`, remis à zéro à la fin de session et au changement de compte, comme `waveQrRefusedShiftProvider`) : service pas encore lu (y compris hors réseau au démarrage), lecture refusée ou autre chauffeur = inactif. Une fois le service lu actif, le bouton reste offert sans réseau : la déclaration part alors en file et le cœur la refuse au retour du réseau si le réglage est devenu inactif. La valeur n'est pas gardée sur le disque : aucune migration de base ; un service retrouvé après un redémarrage est relu (`getCurrentShift`).
  - **Inactif** : ni « Paiement par Wave » sur « Course terminée » ni sur « Paiement Wave en attente » (attente, refusé, abandonné, non reçu, relecture arrêtée). « Encaisser en espèces » reste offert, geste clé jaune sur « Course terminée » ; pendant l'attente du paiement en ligne il reste blanc (le paiement en ligne est encore attendu). Le paiement Wave en ligne (L1-PAY-02) et son attente ne changent pas. Aucun autre écran (encaissement, fermeture du service, file « En attente d'envoi », rappel, course hélée) n'offrait le QR : la file n'affiche qu'une ligne « Déclaration Wave » en lecture.
  - **Refus `422 PAYMENT_PROVIDER_NOT_AVAILABLE`** (`WaveQrFailure.providerNotAvailable`), direct ou rendu par la file locale : écran « Paiement par Wave indisponible » (`waveQrUnavailableTitle`, `waveQrFailureUnavailable`), distinct de « Déclaration refusée » ; « Encaisser en espèces » est le seul geste ; le refus est retenu pour le service courant (`waveQrRefusedShiftProvider`) et le bouton n'est plus offert, même si une relecture dit encore « actif » (le refus du cœur fait foi). Un nouveau service repart de la valeur du cœur. **Refus reçu écran quitté** (« Je suis disponible », retour) : `WaveQrRefusedNoticeCard` sur « Disponible » (même titre et même texte, une ligne « Course de 500 FCFA terminée à 14:32 » sous le titre, sans donnée du passager ; « Course de 500 FCFA » si le cœur ne sert pas l'heure de fin (`DriverRide.completedAt`), pas de ligne sans montant ; bouton « J’ai lu », `waveQrNoticeRead`, qui ne se confond pas avec « Fermer mon service ») jusqu'à ce que le chauffeur touche « J’ai lu », encaisse la course, ou dès que la course est vue payée (paiement Wave en ligne abouti, relecture : la carte se cache aussitôt et retire l'avis après l'image, sans rien modifier pendant la construction) ; montant et heure gardés en mémoire avec l'avis (`WaveQrRefusedRide`), remis à zéro comme lui au changement de chauffeur. Limite : le refus n'est suivi que tant que le contrôleur Wave suit la clé de la déclaration ; si le chauffeur ouvre le QR d'une autre course avant, ou si l'app redémarre, ni avis ni mémorisation : le bouton reparaît tant que le service lu dit « actif » et le cœur refuse de nouveau.
  - **« Déclaration non prise en compte »** quand le réglage est inactif : `waveQrExpiredClosedText` remplace « Déclarez-la de nouveau », sans bouton de déclaration. Les deux textes disent que rien n'est enregistré et que la course n'est pas payée, renvoient d'abord au gestionnaire de flotte le cas d'un passager qui a déjà payé par Wave (« Le passager a déjà payé par Wave ? Prévenez le gestionnaire de flotte. Sinon, encaissez en espèces. »), sans jamais inviter à le faire payer de nouveau.
  - **Tests** : `test/features/service/shift_wave_qr_flag_test.dart`, `test/features/payment/wave_qr_availability_test.dart`, `wave_qr_unavailable_screen_test.dart`, `wave_qr_refused_notice_test.dart`, `wave_qr_entries_test.dart`, `test/features/ride/ride_wave_qr_masked_screen_test.dart`. Les socles de test (`pumpRide`, `rideContainer`, `waveQrContainer`, `pumpWaveQr`) gardent le réglage actif par défaut (paramètre `waveQrOffered`) : les tests existants du parcours QR sont inchangés.
  - **Captures** : `test/features/payment/wave_qr_masked_captures_test.dart` (360 × 800, texte à 100 % et 200 %), dossier `docs/design/captures/2026-12-18-chauffeur-wave-qr-masque/`, à produire par `mobile/scripts/captures-tests.sh` ou l’action `captures-tests`.

## Alerte de sécurité du passager (`mobile/passager/lib/features/alert/`, L1-SAF-01 parties passager 1 et 2, issues #638 et #744, ADR 0024)

- **Entrée** : bouton rouge « Alerte » (`FidjuButtonVariant.danger`, `#B42318`) en bas du suivi, aux statuts `ACCEPTEE`, `SUR_PLACE` et `EN_COURSE` seulement. Absent en recherche, dispatch opérateur, `TERMINEE`, `PAYEE` et `ANNULEE`.
- **Confirmation** : fenêtre par-dessus le suivi (maquette `p_alerte_confirm`). Rien ne part avant « Oui, envoyer l'alerte » ; « Annuler » ne fait aucun appel. Sans réseau, le bouton est inactif et le dit (« Elle n'est pas gardée sur le téléphone »), sans promettre un envoi ultérieur : pas de file locale, pas de « Appeler l'opérateur » dans cette partie.
- **Envoi** : `triggerSafetyAlert` (`POST /api/v1/safety/alerts`), corps `rideId` seul (position non jointe). `Idempotency-Key` générée une fois par essai, rejouée telle quelle après une coupure, un délai ou un 5xx (et par le renvoi sur `401` de la session), renouvelée après un refus définitif ou une alerte envoyée. Aucun renvoi automatique.
- **Résultats** : « Alerte envoyée » (maquette `p_alerte_envoyee`, rouge, texte blanc) seulement sur `201`, avec « Retour au suivi » ; une seconde alerte reste possible. `409 RIDE_NOT_ACTIVE` : message, course relue, retour au suivi. Autre 4xx : « Alerte non envoyée ». Coupure, délai, 5xx, succès hors `201` : « Envoi non confirmé » et « Réessayer l'envoi » (même clé). Jamais « envoyée » hors `201`.
- **Fin de session et changement de compte** : `AlertController` écoute `sessionControllerProvider` (comme la commande et le suivi). Quand la session n'est plus ouverte, ou qu'un autre compte se connecte, la course, la clé d'idempotence et l'état sont oubliés, une réponse d'envoi encore attendue est écartée et la fenêtre ouverte se ferme : aucun renvoi ne part sous la session suivante. `SessionChanged` pendant l'envoi met fin à l'essai (« Votre session a pris fin : l'alerte n'a pas été envoyée »), sans « Réessayer l'envoi ». Un simple renouvellement des jetons du même compte ne vide rien.
- **Raison du bouton inactif** : « Oui, envoyer l'alerte » inactif (sans réseau, pendant l'envoi) est dessiné dans `alert_flow.dart` (`_InactiveSendButton`) pour que la raison se lise à 16,5 px à 600 (charte, « Bouton inactif avec sa raison »), alors que `FidjuButton.disabledReason` s'affiche à 12,5 px. Suite possible : régler la taille dans `mobile/shared/lib/src/fidju_button.dart` et revenir au composant partagé.
- **Choix ouverts appliqués** : position non jointe (réserve R1 de #545, comme le chauffeur) ; textes décidés par Moustapha le 15 décembre 2026 : écran « Alerte envoyée » « FIDJU a bien reçu votre alerte et la transmet à l'opérateur. Gardez votre téléphone près de vous. », fenêtre de confirmation « FIDJU transmettra votre alerte à l'opérateur, avec les informations de votre course. » (aucune promesse de rappel, au lieu de « Il vous rappelle tout de suite ») ; `triggerSafetyAlertOperation` déclarée dans l'app passager, comme dans le chauffeur (déplacement dans `mobile/shared` : point 8 de #545).
- **Tests et captures** : `test/features/alert/` ; captures `alert_captures_test.dart` (100 % et 200 %, 360 × 800, plus `02-confirmation-200-bas` et `03-confirmation-sans-reseau-200-bas` : fenêtre défilée au bas à 200 %) vers `docs/design/captures/2026-12-15-passager-alerte-securite/`, produites par l'action `captures-tests`.
- **Partie 2 : alerte gardée sans réseau** (issue #744, décision « A B A » du titulaire du 15 décembre 2026). Quand la base locale est ouverte (`alertQueueProvider`, voir « Base locale de l'app passager »), l'alerte passe par la file locale et plus par l'envoi direct : elle y est enregistrée avec sa clé d'idempotence AVANT tout envoi (`OutboxAlertQueue`, `alert_queue.dart`), puis la file l'envoie, au premier essai comme aux suivants, avec cette même clé. Une seule clé et une seule alerte par geste, même avec un double toucher, une réponse perdue ou un redémarrage ; une alerte déjà gardée pour la course est retrouvée, jamais recréée. Corps `rideId` seul (position non jointe). Pas de « Appeler l'opérateur » (numéro non fourni), pas de promesse de rappel.
- **États** : sans réseau, le bouton reste actif et la confirmation dit « Pas de réseau : l'alerte sera gardée sur le téléphone et partira au retour du réseau, si FIDJU reste ouverte. » ; après le geste, la fenêtre dit « Alerte en attente d'envoi » (« L'opérateur n'a pas encore reçu l'alerte. Gardez FIDJU ouverte : l'alerte partira au retour du réseau. », ou « ... partira dès que possible. » avec réseau). « Alerte envoyée » n'est dit que sur le `201` du cœur (première réponse ou résultat de la file). Refus définitif (`409 RIDE_NOT_ACTIVE`, 403, 404, autre 4xx) : « Alerte non envoyée » et la raison ; `RIDE_NOT_ACTIVE` relit la course, aussi quand il arrive écran d'alerte fermé. Sortie de la file sans résultat, ou succès hors `201` : « Envoi non confirmé » et « Réessayer l'envoi » (une nouvelle alerte, nouvelle clé). Sans base ouverte, tout reste comme en partie 1 (envoi direct, bouton inactif sans réseau, texte « Elle n'est pas gardée sur le téléphone »).
- **Sur le suivi, « Course payée » et l'accueil** (`alert_status_strip.dart`, `AlertNotice`) : bandeau rouge clair en tête du contenu, pour la course concernée sur le suivi et « Course payée », quelle que soit la course sur l'accueil (une course close n'est pas reprise à la réouverture : sans ce bandeau, le refus ne se lirait nulle part). Il est lisible fenêtre fermée et après un redémarrage (`AlertHost` suit la file dès le démarrage et reprend l'alerte gardée la plus récente) : « Alerte en attente d'envoi » (« L'opérateur ne l'a pas encore reçue. Gardez FIDJU ouverte : elle partira sans rien refaire. »), « Alerte envoyée » (alerte partie plus tard), « Alerte non envoyée » et la raison, ou « Envoi non confirmé » (avec « Touchez « Alerte » pour la renvoyer » quand le bouton est offert). « Compris » retire un résultat lu ; une alerte gardée se retire seule en partant. Refaire le geste « Alerte » sur une alerte gardée rouvre cette alerte (« en attente d'envoi ») et la relance aussitôt, sans en créer une autre.
- **Âge maximal** : la file ne démarre qu'une fois la session lue (`OutboxHost`), pour que le suivi de l'alerte lise une alerte trop ancienne avant sa purge. Une alerte gardée plus de 72 heures (ADR 0014) ne part pas ; elle est dite « Alerte non envoyée » (« L'alerte est restée trop longtemps sur le téléphone : elle n'a pas été envoyée. », `AlertFailure.expired`), jamais « en attente ».
- **Premier plan** : l'app n'envoie rien en arrière-plan, et aucun texte ne le promet. Au retour au premier plan, `OutboxHost` relance l'alerte gardée sans attendre l'attente croissante, jamais avant un `Retry-After` du cœur.
- **Session perdue avec une alerte en attente** : compte désactivé (`403 ACCOUNT_DISABLED`), « Alerte non envoyée » et « Ce compte est désactivé », fenêtre ouverte ou fermée, avec la file comme en envoi direct ; l'action reste à l'écart. Session expirée (avec la file), la fenêtre se ferme et le bandeau, lisible aussi sur l'écran du numéro, dit que l'alerte partira après reconnexion avec le même compte. Dans les deux cas, la connexion suivante efface ce message. Au redémarrage sur une session déjà expirée, rien n'est dit (la file ne montre pas les actions à l'écart).
- **Comptes** : seules les alertes du compte connecté sont lues (`watchPendingActions`) et envoyées (la file n'envoie que sous la session de leur auteur). Changement de compte ou déconnexion : l'état du contrôleur est vidé, la file est relue pour le compte connecté ; l'alerte du premier compte est purgée (déconnexion) ou mise à l'écart (session expirée), jamais affichée ni envoyée sous le second. Déconnexion volontaire : rien n'est dit. Si le même compte se reconnecte avant 72 heures, son alerte repart avec sa clé d'origine et se lit de nouveau sur le suivi.
- **Limites** : le résultat lu (« envoyée », « non envoyée ») n'est pas gardé sur le disque : si l'app est arrêtée avant que le passager le lise, il ne réapparaît pas. Le suivi porte une seule alerte à la fois.
- **Tests et captures** (partie 2) : `test/features/alert/alert_queue_controller_test.dart` (contrôleur), `alert_queue_screen_test.dart` (écran, 100 % et 200 %), `test/core/outbox_wiring_test.dart` (file réelle, redémarrage, changement de compte, âge maximal) ; captures `alert_queue_captures_test.dart` (360 × 800, 100 % et 200 %) vers `docs/design/captures/2026-12-18-passager-alerte-hors-reseau/`, produites par l'action `captures-tests`.

## Signaler un passager (`mobile/chauffeur/lib/features/report/`, L1-SAF-02 partie chauffeur, issue #635, proposition 58 du design)

- **Route** : `reportRideIssue` (`POST /api/v1/safety/reports`), déclarée dans `ApiOperation`. Corps : `rideId` et `description` (1 à 2 000 caractères, comptés en points de code comme le cœur). `Idempotency-Key` obligatoire, générée une fois par texte et gardée aux renvois.
- **Deux portes seulement** : « Signaler le passager » sous « Course payée » (espèces et Wave par le QR, hors course hélée), et sur « Disponible » après l'annulation par le chauffeur, tant que dure son message. Aucune sur « Course terminée », après une course hélée, sur un encaissement en file ni à la fin de service. La porte exige `Ride.origin` connu et différent de `HELEE` (lu dans `DriverRide.origin`, gardé par `asPaid()`) : une course hélée reprise après un redémarrage, ou d'origine absente ou inconnue, n'a pas de porte, sur « Course payée » comme sur « Disponible ». Les portes ne gênent jamais « Je suis disponible » ; elles disparaissent une fois le signalement enregistré (le message « Signalement enregistré » les remplace).
- **Course hélée et alerte du chauffeur** (L1-SAF-01, #645) : `isHailedOrigin(origin, flag:)` (`ride_models.dart`) est la règle unique. `Ride.origin` connu prime sur le drapeau `hailed` posé par l'écran « Course hélée » ; sans origine (absente, inconnue, course pas encore lue), le drapeau décide, et sans drapeau la course n'est pas hélée (« Vous et le passager »). Un message direct sans `origin` ne fait pas perdre l'origine connue (`DriverRide.keepingOriginOf`). L'écran d'alerte suit l'origine si elle arrive écran ouvert.
- **Saisie** : champ libre avec compteur, « Envoyer » inactif si le champ est vide ou ne contient que des espaces. Pas de note de 1 à 5, ni prénom ni identité du passager.
- **États** : envoi en cours (champ verrouillé, « Revenir » inactif), enregistré (retour et message), 409 `RIDE_NOT_FINISHED`, 403 et 404 en gabarit de formulaire (texte effacé, rien n'est parti), sans réseau (bouton inactif avec sa raison, rien n'est gardé ni mis en file), réponse non confirmée (même clé et même texte au renvoi ; nouvelle clé après un refus définitif ou si le texte change). Au renvoi d'un envoi non confirmé, un 401 garde clé, texte et verrou ; un 403 ou un refus sans code connu ne dit pas « Rien n'a été envoyé. » mais « non confirmé » ; 409 `RIDE_NOT_FINISHED` et 404 restent inchangés (le cœur rejoue d'abord le `201` mémorisé). « Enregistré » exige le statut `201`.
- **Confidentialité** : aucun brouillon sur le disque, aucun texte dans les journaux ni dans `toString` des états ; le champ et l'état sont effacés à la fin de session et au changement de chauffeur (`ServiceScopeListener`) ; une réponse arrivée après coup est ignorée. Clavier : `enableIMEPersonalizedLearning: false`, sans suggestions ni correction.
- **Choix ouverts appliqués** : les textes de la maquette sont ceux validés par le titulaire le 15 décembre 2026 ; seuls restent à valider les textes hors maquette de l'état « non confirmé » (et des 401, 400, 429), calqués sur l'annulation (`reportOffline*`, `reportFailure*`, `reportDeclinedUnconfirmed` dans `app_fr.arb`) ; une proposition de course ou une course attribuée reçue pendant la rédaction après une annulation passe devant (règle du rappel d'encaissement) : l'écran de signalement se ferme et le texte est perdu, après la réponse si un envoi est en cours ; limite : seule l'arrivée en direct (WebSocket) fait passer la proposition devant ; en direct coupé, une proposition vue par la seule relecture REST n'est affichée qu'à la fermeture de l'écran de signalement (le rattrapage ne doit pas effacer le message sur un `204`) ; texte verrouillé tant que la réponse n'est pas connue (seul « Revenir » le libère, en le perdant) ; porte « Disponible » vivante tant que dure le message de 8 s (minuterie suspendue pendant l'écran de saisie) ; aucune référence de course affichée (le contrat n'en donne pas de lisible) ; second signalement de la même course masqué par prudence.
- **Tests et captures** : `test/features/report/` ; captures `report_captures_test.dart` (360 × 800, police Outfit) vers `docs/design/captures/2026-12-15-chauffeur-signaler-passager-app/`, produites par l'action `captures-tests` du workflow `mobile-outillage.yml`.

## Signalement resté sans suite (`mobile/chauffeur/lib/features/report/lost_report.dart`, L1-SAF-02, issue #635, proposition 66 du design)

- **Déclencheur** : une course proposée ou attribuée ferme l'écran de saisie. `LostReport.of` range le sort du signalement : « non envoyé » (rien n'est parti), « non confirmé » (parti sans réponse, ou refus reçu après un envoi non confirmé, alors avec « J'ai compris » seul), « refusé » (« J'ai compris » seul) ou enregistré (message « Signalement enregistré » seul, le temps des messages de « Disponible »).
- **Affichage** : carte jaune clair sur « Disponible » seulement, après la fin du message de 8 secondes (`offerNoticeDuration`) : jamais deux boutons de signalement. Tant qu'elle est là, la ligne du service se replie, l'état « Disponible » tient sur deux lignes et, à texte agrandi, les compteurs se replient. « Refaire le signalement » rouvre la saisie vide (bouton secondaire « Revenir à Disponible »).
- **Retrait** : un bouton de l'avis, une course suivante (après celle qui a fermé l'écran) acceptée ou hélée, l'envoi enregistré, la fermeture du service, la fin ou l'expiration de la session, le changement de chauffeur. Aucun délai.
- **Confidentialité** : mémoire vive seulement (course, statut d'origine, repère de prise en charge), jamais le texte ; rien sur le disque ni dans les journaux ; un redémarrage perd l'avis.
- **Tests et captures** : `test/features/report/lost_report_*` ; captures `lost_report_captures_test.dart` vers `docs/design/captures/2026-12-27-chauffeur-signalement-non-envoye-app/`, produites par l'action `captures-tests`.

### « Disponible » hors réseau (L1-DRV-01)

- Sans réseau, le bloc d'état passe en gris `#3A3A3A` et dit la conséquence, et le bandeau « Hors réseau » est posé au-dessus du panneau (`lib/features/service/available_network.dart`).
- **Tests et captures** : `test/features/service/available_offline_test.dart` ; captures `available_offline_captures_test.dart` (360 × 800, 100 % et 130 %) vers `docs/design/captures/2026-12-27-chauffeur-disponible-hors-reseau/`, produites par l'action `captures-tests`.

## Traductions

- Français seul (ADR 0057) : un seul fichier ARB dans `lib/l10n/` de chaque app, `app_fr.arb` (modèle). Configuration dans `l10n.yaml`. Aucun fichier `wo`, aucune bascule de langue.
- Aucun texte d'interface en dur : toujours une clé ARB, lue par `AppLocalizations.of(context)`.

## Police

La charte demande Outfit. Le thème la déclare (`FidjuTheme.fontFamily`) avec un repli sur Roboto puis la police du système ; les fichiers de la police ne sont pas encore embarqués.

## Passager : reçu de paiement (L1-PAY-04)

`passager/lib/features/receipt/`. L'écran « Course payée » porte le lien « Voir mon reçu » ; le reçu s'ouvre par-dessus, la note en cours reste en place.

- **Lecture** : `getRideReceipt`, appel direct, sans file locale. Le dernier reçu lu reste en mémoire tant que l'app tourne et que le même compte est connecté (consultable sans réseau) ; il n'est jamais écrit sur l'appareil. `receiptSessionGuardProvider`, regardé par `app.dart`, l'efface à la déconnexion, à la fin de session ou au changement de compte.
- **Montant dû** : prix annoncé moins réduction, affiché seulement pour un paiement en espèces dont le montant payé diffère (ADR 0023).
- **Référence** : paiement mobile seulement, quand le cœur la sert (aucune pour le QR fixe).
- **Envoi par SMS** (partie 2) : « Recevoir le reçu par SMS », sous le reçu. `sendRideReceiptSms` sans corps : aucun destinataire saisi. Avec la base locale, la demande passe par la file (`OutboxReceiptSmsSender`), avec sa clé d'idempotence ; sans base, envoi direct avec la clé gardée en mémoire. Un `429` est définitif (`OutboxConfig.finalOnRateLimit`) : la demande quitte la file et le bouton revient ; le nouvel essai du passager est une nouvelle action (choix 1 A du titulaire sur la PR #865). Une demande acceptée reste « envoyée » pour sa course tant que la session dure. Action ordinaire de la file : elle ne retarde pas l'alerte de sécurité ; gardée sur une coupure ou un 5xx, elle retient les demandes de reçu suivantes.
- **Pas encore fait** : reçu à deux parts (le contrat ne porte pas les parts).
- **Tests et captures** : `test/features/receipt/` ; `receipt_captures_test.dart` (360 × 800) vers `docs/design/captures/2026-12-28-passager-recu-course-app/`, et `receipt_sms_captures_test.dart` vers `docs/design/captures/2026-12-29-passager-recu-sms-app/`, par l'action `captures-tests`.

## Passager : « Mes courses » (L1-PAY-04, partie 1)

`passager/lib/features/rides/`. Bouton « Mes courses » sur l'accueil, avec ou sans compte (proposition 79).

- **Lecture** : `listRides`, page par défaut du cœur, puis `cursor` à la demande. Relecture à l'ouverture, au retour au premier plan et au retour du réseau ; la première page relue remplace tout ce qui était affiché.
- **Mémoire seulement** : la liste n'est pas écrite sur l'appareil ; `myRidesSessionGuardProvider` l'efface à la déconnexion, à la fin de session, au changement de compte et à la suppression du compte (par la déconnexion qui la termine).
- **Actions** : course payée ou remboursée, le reçu ; course en cours ou non payée, l'écran de suivi ou de paiement existant ; course annulée, aucune.
- **Pas encore fait** : garde chiffrée de la liste et des reçus sur le téléphone (choix 893-4 A, durée de garde à fixer par le titulaire). Sans cette garde, rien n'est consultable sans réseau après la fermeture de l'app.
- **Tests et captures** : `test/features/rides/` ; `my_rides_captures_test.dart` (360 × 800, 100 % et 130 %) vers `docs/design/captures/2027-01-02-passager-mes-courses-app/`, par l'action `captures-tests`.

## Chauffeur connecté sur l'accueil « Hors service » (L1-DRV-04, issue #837)

L'app chauffeur affiche « Connecté : Modou D. » (prénom et initiale du nom) au-dessus de « Prendre mon service », sur l'accueil « Votre service » (service non lu) et dans la confirmation « Ce n'est pas moi ». Code : `lib/features/service/identity/`.

- **Source** : `getMyProfile` (`GET /me`), lu à chaque arrivée sur l'accueil et au retour du réseau. Seuls `id`, `firstName` et `lastName` sont lus ; une réponse d'un autre compte que celui de la session est écartée.
- **Sur le téléphone** : le seul texte affiché, dans le stockage sécurisé (celui des jetons), rattaché au compte, pour l'affichage sans réseau. Effacé à toute fin de session.
- **Nom inconnu** (jamais lu, ou profil sans prénom) : aucune ligne. Sans nom de famille : le prénom seul. Jamais le matricule, le numéro ni le nom entier. Rien dans les journaux.
- **Tests et captures** : `test/features/service/connected_driver_*` ; captures (360 × 800, 100 % et 130 %) vers `docs/design/captures/2026-12-29-chauffeur-connecte-app/`, produites par l'action `captures-tests`.
