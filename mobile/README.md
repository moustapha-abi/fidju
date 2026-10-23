# Applications mobiles FIDJU

| Dossier | Contenu | Plateformes |
| --- | --- | --- |
| `passager/` | App passager : commande, prix, paiement, suivi, notation | Android 8+, iOS 15+ |
| `chauffeur/` | App chauffeur : service, courses, course hélée, encaissement, envoi des positions | Tablette Android 10+, paysage, mode kiosque |
| `shared/` | Paquet `fidju_shared` : charte graphique (couleurs, thème, police) et repli des textes du framework en wolof | Commun aux deux apps |

Règles : `CLAUDE.md` à la racine et `.claude/agents/mobile.md`. Écrans de référence : `docs/conception/maquettes.md`.

État actuel (story L0-04) : squelettes sans fonction métier, un écran d'accueil à la charte, textes `fr` et `wo`, un test de widget par app, CI `.github/workflows/mobile.yml`.

## Prérequis

- **Flutter 3.47.7**, canal stable (Dart 3.13.5). C'est la version épinglée dans la CI ; utiliser la même en local (`flutter --version`). Avec FVM : `fvm use 3.47.7`.
- **Android** : Android Studio (SDK Android, un émulateur), JDK 17.
- **iOS** (app passager seulement) : un Mac avec Xcode et CocoaPods.
- Vérifier l'installation : `flutter doctor`.

## Première mise en route : dossiers de plateforme

Les dossiers `android/` et `ios/` ne sont pas encore dans le dépôt. Les générer une fois, depuis la racine du dépôt :

```sh
cd mobile/passager
flutter create --template=app --platforms=android,ios --org sn.fidju --project-name passager .

cd ../chauffeur
flutter create --template=app --platforms=android --org sn.fidju --project-name chauffeur .
```

`flutter create` sur un projet existant ajoute seulement les fichiers manquants : `lib/`, `test/`, `pubspec.yaml`, `analysis_options.yaml` et les fichiers de traduction ne sont pas écrasés. Il réécrit en revanche `pubspec.lock`, ce qui est sans conséquence tant que ce fichier n'est pas suivi.

Identifiants obtenus : `sn.fidju.passager` et `sn.fidju.chauffeur`.

Ces dossiers générés seront committés dans une pull request suivante, avec les réglages qui en dépendent : `minSdk` 26 pour le passager (Android 8) et 29 pour le chauffeur (Android 10), au lieu de 24 par défaut ; iOS 15 minimum ; orientation paysage et mode kiosque du chauffeur (lot 1). La CI génère ces dossiers de la même façon tant qu'ils manquent.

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

Pour l'app chauffeur, prendre un profil de tablette (par exemple « Pixel Tablet ») et la tourner en paysage ; l'app demande l'orientation paysage au démarrage.

**Simulateur iOS** (app passager, sur Mac)

```sh
open -a Simulator
flutter run -d ios
```

Pour forcer une langue en essai, passer `locale: Locale('wo')` à `PassagerApp` ou `ChauffeurApp` dans `lib/main.dart`, sans committer ce changement.

## Vérifier avant une pull request

Dans `mobile/shared`, `mobile/passager` et `mobile/chauffeur` :

```sh
flutter pub get
flutter gen-l10n   # apps seulement
flutter analyze
flutter test
```

Puis, pour une app : `flutter build apk --debug`.

## Traductions

- Fichiers ARB dans `lib/l10n/` de chaque app : `app_fr.arb` (modèle) et `app_wo.arb`. Configuration dans `l10n.yaml`.
- Aucun texte d'interface en dur : toujours une clé ARB, lue par `AppLocalizations.of(context)`.
- Tout texte wolof porte la mention « À relire par un locuteur natif » dans sa description ARB, tant qu'il n'a pas été relu.
- Flutter ne traduit pas ses propres textes (boutons système, accessibilité) en wolof : `fidju_shared` fournit des délégués qui reprennent alors les textes français du framework.

## Police

La charte demande Outfit. Le thème la déclare (`FidjuTheme.fontFamily`) avec un repli sur Roboto puis la police du système ; les fichiers de la police ne sont pas encore embarqués.
