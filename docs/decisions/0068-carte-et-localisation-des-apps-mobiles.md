# 0068 — Carte et localisation des apps mobiles

- Statut : acceptée
- Date : 23 novembre 2026
- Décideur : Moustapha, product owner titulaire. Accord écrit du 23 novembre 2026 : options A aux questions 1 à 5. Âge maximal d'une commande dans la file locale : laissé ouvert (voir fin de document).
- Complète : ADR 0014 et ADR 0055 (outillage des apps Flutter : état, navigation, file locale, appels de l'API), ADR 0061 (point 3 : prix vu sans compte ; point 4 : épingle hors zone refusée), ADR 0063 (décisions 7 à 10 : estimation et repères sans compte). S'appuie sur ADR 0022, 0056 et 0065 pour l'app chauffeur, sans les modifier. Aucune ADR existante n'est modifiée ni remplacée.
- Numérotation : 0068 était libre sur `main` et dans l'historique des branches le 23 novembre 2026 (dernière ADR : 0067).
- Débloque : L1-RID-01 (issue #287), partie mobile « carte et départ » ; plus tard, la carte de l'app chauffeur.

## Contexte

L1-RID-01 demande une carte dans l'app passager : départ pris à la position du téléphone et modifiable sur la carte, destination par repère ou par épingle, refus d'une épingle hors zone avant tout envoi, contrôle de zone sur la zone gardée en cache sans réseau. L'app chauffeur aura aussi une carte (course, approche) et envoie ses positions pendant le service (L1-TRK-01, ADR 0022, 0056, 0065).

Ce qui est déjà fixé :

- **Fond de carte du back-office** (`infra/recette/README.md`, « Fond de carte ») : tuiles vectorielles OpenStreetMap auto-hébergées, un seul fichier PMTiles (schéma Protomaps v4, zooms 0 à 15, emprise du département), servi sous `https://recette.fidju.sn/carte/ziguinchor.pmtiles` et lu par plages HTTP (`Range`, réponses 206, sans compression, ETag, `Cache-Control: public, max-age=3600`) ; glyphes sous `/carte/polices/{fontstack}/{range}.pbf` ; pas de sprites ; aucun journal d'accès pour `/carte/` ; attribution « © les contributeurs d'OpenStreetMap » obligatoire (ODbL). Le back-office l'affiche avec MapLibre GL JS et le style `@protomaps/basemaps` 5.x.
- **Aucun service de carte tiers** : registre des traitements (`docs/conformite/registre-traitements.md`, « Cartographie »), politique de confidentialité (« Votre position n'est envoyée à aucun service de cartographie extérieur »), dossier de conception §4 et §7.
- **Exigences des téléphones passagers** (dossier de conception, exigences non fonctionnelles) : Android 8 et plus (2 Go de RAM), iOS 15 et plus, application de moins de 30 Mo ; consommation de données en « mode économe par défaut : tuiles mises en cache », sans règle plus précise. App chauffeur : Android 10 et plus (téléphone Galaxy A07, ADR 0056).
- **Apps** (`mobile/README.md`) : Flutter 3.47.7 (Dart 3.13.5) épinglé, Riverpod et go_router (ADR 0014, 0055), `pubspec.lock` committé et `flutter pub get --enforce-lockfile` en CI, iOS par Swift Package Manager, `IPHONEOS_DEPLOYMENT_TARGET` 15.0, `minSdk` 26 (passager) et 29 (chauffeur), tout écart aux dossiers de plateforme ajouté à `mobile/scripts/appliquer-reglages-plateforme.sh`. Seule adresse configurée : `--dart-define=FIDJU_API_BASE_URL` (https obligatoire hors debug ; en debug, `http://10.0.2.2:8080`, le cœur lancé seul, sans frontal ni service `carte`).
- **Contrat 3.13.1** : `listLandmarks` et `createPriceEstimate` admettent l'appel sans compte (ADR 0061, décision 3 ; contrat 3.9.0) ; `listZones` exige un jeton (`x-roles: [PASSENGER, DRIVER, OPERATOR, FLEET_MANAGER, SUPPORT, ADMIN]`). Le visiteur sans compte ne peut donc pas lire le contour de la zone de service, alors que L1-RID-01 demande un refus avant tout envoi et un contrôle sur la zone en cache.

Restent ouverts : la bibliothèque de carte Flutter, le paquet de localisation, l'origine des tuiles dans l'app, la politique de cache, l'accès sans compte au contour de zone.

### Sources vérifiées

Le 23 novembre 2026, sur les dépôts sources (branche principale de chaque dépôt, fichiers `README`, `CHANGELOG`, `pubspec.yaml`, `LICENSE`, manifestes et scripts de construction). pub.dev n'a pas pu être consulté : **la publication effective des versions citées sur pub.dev, et leur date, sont à vérifier** au moment de l'ajout de la dépendance (le `pubspec.lock` produit par le workflow `mobile-outillage.yml`, action `dependances`, en fera foi).

| Paquet | Version lue | Licence | Dépôt |
| --- | --- | --- | --- |
| `maplibre` (avec `maplibre_native`, `maplibre_geolocator`) | 0.4.0 | BSD-3-Clause | `maplibre/flutter-maplibre` (ex-`josxha/flutter-maplibre`) |
| `maplibre_native_ffi` (moteur MapLibre Native en API C) | contrainte `^0.202611.0` | BSD-2-Clause | `maplibre/maplibre-native-ffi` |
| `maplibre_gl` | 0.28.0 | BSD-3-Clause | `maplibre/flutter-maplibre-gl` |
| `flutter_map` | 8.3.2 (8.4.0-dev.1 en cours) | BSD-3-Clause | `fleaflet/flutter_map` |
| `vector_map_tiles` | 10.0.0-beta.2 (branche principale) | BSD-3-Clause | `greensopinion/flutter-vector-map-tiles` |
| `vector_map_tiles_pmtiles` | 1.5.2 | MIT | `josxha/flutter_map_plugins` |
| `geolocator` (`geolocator_android` 5.2.1, `geolocator_apple` 2.4.3) | 14.1.2 | MIT | `Baseflow/flutter-geolocator` |
| MapLibre Native (moteur) | Android 13.7.1 | BSD-2-Clause | `maplibre/maplibre-native` |

## Critères

1. Lecture de `ziguinchor.pmtiles` par plages HTTP, depuis le serveur de FIDJU, sans service tiers ni clé d'API ; glyphes auto-hébergés.
2. Android 8 et plus (passager), Android 10 et plus (chauffeur), iOS 15 et plus, avec Flutter 3.47.7 stable.
3. Taille : app passager de moins de 30 Mo.
4. Maintenance : version stable ou non, activité, responsable du projet, risque de rupture.
5. Licence compatible avec une app publiée sur les stores (attribution dans l'app).
6. Cohérence avec le back-office : même moteur de rendu et même spécification de style (MapLibre), même fichier de tuiles.
7. Données personnelles : la position du passager reste en mémoire, n'est jamais journalisée et ne part que vers le cœur de FIDJU.
8. Testabilité : logique testable sans carte native ni GPS (ADR 0014, conséquences « Tests »).
9. Outillage existant : `--enforce-lockfile`, construction en CI sans étape manuelle, réglages natifs déclarés dans `appliquer-reglages-plateforme.sh`.

## Options et recommandations

### 1. Bibliothèque de carte

| Option | Pour | Contre |
| --- | --- | --- |
| **A. `maplibre` 0.4** (MapLibre Native par son API C, rendu dans une `Texture` Flutter) | Projet hébergé par l'organisation MapLibre ; même moteur et même spécification de style que le back-office ; PMTiles annoncé dans les fonctions (« vector and raster tiles, PMTiles ») ; Android 7.0 (API 24) et iOS 15 au minimum, donc compatible avec iOS 15.0 sans changer le dossier ; exige Flutter 3.47 et Dart 3.13, nos versions ; pas de vue de plateforme : un viseur ou des boutons Flutter se posent sur la carte comme sur tout widget ; caméra lisible de façon synchrone ; cache et régions hors ligne (`OfflineManager`, base `maplibre_native.db` dans le dossier de support de l'app) ; coupure réseau de la carte (`MapLibreNetwork.offline`, fonction encore « Unreleased ») ; paquet `maplibre_geolocator` pour afficher les positions de `geolocator` ; iOS par Swift Package Manager seulement, comme nos apps | **Version 0.4.0 toute récente**, réécriture complète de la 0.3 ; l'API C de MapLibre Native est dite « experimental » et, tant que sa version n'atteint pas 1, « any release can break the API, the ABI, or documented behavior » ; le script de construction de `maplibre_native_ffi` **télécharge la bibliothèque C précompilée** depuis les « releases » GitHub de `maplibre/maplibre-native-ffi` pendant la construction, contrôlée par une empreinte SHA-256 figée dans le paquet (un miroir peut être configuré) ; OpenGL ES 3.0 exigé sous Android (ou Vulkan 1.1) ; taille ajoutée à l'APK non publiée ; version du moteur MapLibre Native embarquée, donc prise en charge du cache des sources PMTiles, non vérifiée |
| **B. `maplibre_gl` 0.28** (SDK MapLibre Android 13.7.1 et iOS 7.0.0, vue de plateforme) | Paquet mûr (depuis 2019), même moteur et même style que le back-office ; PMTiles pris en charge depuis la 0.22 (Android 11.9, iOS 6.14) ; cache ambiant des sources PMTiles dans MapLibre Android depuis 13.3.0 ; taille du cache réglable (`setMaximumAmbientCacheSize`) ; régions hors ligne ; dépendances résolues par Gradle (Maven) et Swift Package Manager, sans téléchargement dans un script de construction | **iOS 15.5 minimum** (`Package.swift` : `.iOS("15.5")`) : il faut relever `IPHONEOS_DEPLOYMENT_TARGET` de 15.0 à 15.5, en écart au « iOS 15 et plus » du dossier ; Google Play Services ajouté par défaut sous Android (désactivable par `maplibre_gl.playServicesLocation=false`) ; vue de plateforme (composition avec les widgets Flutter moins directe) ; API impérative et asynchrone ; OpenGL ES 3.0 exigé par MapLibre Android, à vérifier |
| **C. `flutter_map` + `vector_map_tiles` + `vector_map_tiles_pmtiles`** (rendu en Dart) | Pur Dart, sans code natif ; probablement l'APK la plus légère (non mesurée) ; `vector_map_tiles_pmtiles` lit un PMTiles par plages HTTP ou depuis un fichier local, avec des thèmes Protomaps v4.1 | `vector_map_tiles` 10 (branche principale) **exige `flutter_gpu` et le canal de développement de Flutter**, incompatible avec Flutter 3.47.7 stable ; son README conseille en production la 8.0.0 (avec `flutter_map` 7) ou la 9.0.0-beta.8, alors que `vector_map_tiles_pmtiles` 1.5.2 exige `^9.0.0-beta.9` : une chaîne de versions bêta en production ; conflit de versions de `protobuf` signalé par le mainteneur entre `vector_tile_renderer` et `pmtiles` dans un même espace de travail ; interprétation propre du style (pas MapLibre) : le style du back-office n'est pas repris tel quel ; dernière version de l'extension PMTiles ancienne (1.5.1 datée du 5 février 2025, 1.5.2 non datée) |
| D. `maplibre` 0.3.7+1 (ancienne série, SDK natifs) | PMTiles (MapLibre Android 11.8) | « Last planned release for the v0.3 series » : plus maintenue. Écartée |

**Recommandation : A, `maplibre` 0.4, sous réserve d'un essai préalable réussi** (voir « Essai préalable »). Elle tient iOS 15.0 et Flutter 3.47.7 sans changer le dossier, partage le moteur et le style du back-office, et laisse poser le viseur du départ en widget Flutter. Si l'essai échoue sur un point éliminatoire, **repli sur B**, ce qui demande au titulaire d'accepter iOS 15.5 au minimum (question 1). C est écartée tant que `vector_map_tiles` n'a pas de version stable compatible avec Flutter stable.

**Essai préalable** (première partie de la story mobile, avant tout écran) : une page de carte jetable dans l'app passager, sans fonction métier, qui vérifie :

1. affichage de `ziguinchor.pmtiles` et des glyphes servis par la recette, par plages HTTP, sur le Galaxy A07 (Android, app chauffeur), sur un émulateur ou un téléphone Android 8 et sur un simulateur iOS 15 ;
2. aucune requête vers une autre origine que celle de la carte (journal réseau de l'émulateur ou proxy local) ;
3. taille de l'APK de publication par ABI (`flutter build apk --release --split-per-abi`) et de l'app iOS, contre la limite de 30 Mo ;
4. construction en CI (`mobile.yml`, Linux et macOS) avec `--enforce-lockfile`, téléchargement de la bibliothèque C compris ; comportement de `flutter test` vis-à-vis de ce téléchargement ;
5. carte affichée après coupure du réseau, sur les zones déjà vues (cache) ;
6. réglages natifs nécessaires (par exemple `EXCLUDED_ARCHS` du simulateur iOS), à ajouter à `appliquer-reglages-plateforme.sh`.

Points éliminatoires : 1, 2 et 3. Le résultat est joint à l'issue #287 avec les mesures.

### 2. Localisation

| Option | Pour | Contre |
| --- | --- | --- |
| **A. `geolocator` 14** | Paquet le plus répandu pour Flutter, MIT ; lecture ponctuelle (`getCurrentPosition` avec `timeLimit`, `getLastKnownPosition`) ; demande et lecture de l'autorisation sans autre paquet (`checkPermission`, `requestPermission`, `isLocationServiceEnabled`, `openAppSettings`, `openLocationSettings`), donc sans `permission_handler` ; précision réduite détectée (Android 12 et plus : approximative seule ; iOS : précision réduite) ; fichier `PrivacyInfo.xcprivacy` fourni ; flux de positions avec notification de premier plan sous Android, utilisable plus tard par l'app chauffeur si L1-TRK-01 le retient ; relié à la carte A par `maplibre_geolocator` | Sous Android, dépend de Google Play Services (`play-services-location` 21.2.0, fournisseur de position « fused »), avec repli possible sur le `LocationManager` d'Android (`forceLocationManager`) ; quand la « précision de la localisation Google » est active sur le téléphone, Google traite des données de localisation pour son propre compte (fait déjà reconnu pour le téléphone du chauffeur, ADR 0065, point 2) ; son manifeste ajoute à l'app un service `GeolocatorLocationService` de type `location` ; sous iOS, l'appel `requestAlwaysAuthorization` reste compilé sauf si la construction passe `BYPASS_PERMISSION_LOCATION_ALWAYS=1` dans l'environnement (Swift Package Manager, depuis `geolocator_apple` 2.3.15), sans quoi App Store Connect peut refuser l'envoi (ITMS-90683) |
| B. Code natif écrit à la main (canal de plateforme vers le fournisseur de position Android et Core Location) | Aucune dépendance ; manifeste minimal | Deux implémentations à écrire, tester et maintenir pour une lecture ponctuelle ; aucune équipe experte en natif au pilote |
| C. Position fournie par la bibliothèque de carte seule | Une dépendance de moins | `maplibre` 0.4 a retiré sa gestion des autorisations (`PermissionManager`) au profit d'une source de positions externe ; ne couvre pas l'envoi des positions de l'app chauffeur |

**Recommandation : A, `geolocator`**, derrière une interface du paquet `mobile/shared/` (par exemple `LocationReader`), avec un faux pour les tests, comme pour tout fournisseur externe.

Règles proposées pour l'**app passager** :

- **lecture ponctuelle seulement** : une lecture à l'ouverture de l'écran du départ et à chaque appui sur « Ma position », avec une limite de temps ; aucun flux continu, aucune lecture en arrière-plan ;
- **autorisations** : `ACCESS_FINE_LOCATION` et `ACCESS_COARSE_LOCATION` demandées ensemble ; ni `ACCESS_BACKGROUND_LOCATION` ni `FOREGROUND_SERVICE_LOCATION` ; iOS : `NSLocationWhenInUseUsageDescription` seule, en français, aucune clé `NSLocationAlways…` ni `UIBackgroundModes`, construction avec `BYPASS_PERMISSION_LOCATION_ALWAYS=1` ;
- **service du plugin retiré du manifeste de l'app passager** (`tools:node="remove"` sur `GeolocatorLocationService`), pour qu'aucun service de premier plan de type `location` ne figure dans l'app ni dans sa déclaration Google Play. **À vérifier** pendant l'essai : la lecture ponctuelle fonctionne sans ce service ;
- **précision réduite acceptée** : une position approximative place la carte, le passager ajuste le départ au viseur ; pas de demande de précision complète temporaire (`requestTemporaryFullAccuracy`), sauf choix contraire du titulaire ;
- **refus ou localisation coupée** : le départ se pose à la main sur la carte, centrée sur le centre-ville (12,57 N ; 16,27 O) ; le texte et l'enchaînement (moment de la demande, renvoi vers les réglages) relèvent de l'agent `design`.

Texte proposé pour `NSLocationWhenInUseUsageDescription` (avis `conformite`) : « FIDJU utilise votre position pour proposer votre point de départ et calculer le prix de votre course. » Ce texte est mis à jour quand l'annulation ou l'alerte enverra aussi la position ; sa forme finale revient à l'agent `design`.

**App chauffeur** : cette ADR ne fixe pas le mécanisme d'envoi des positions (L1-TRK-01, ADR 0022, 0056, 0065). Elle demande seulement que la carte du chauffeur affiche la position issue de la même lecture que l'envoi, sans seconde lecture du GPS, et que les autorisations propres à l'envoi (premier plan, arrière-plan) soient déclarées dans l'app chauffeur seule. **Hors service ouvert, l'app chauffeur ne lit pas le GPS, y compris pour l'affichage local de la carte ; une carte affichée hors service ne montre pas la position du téléphone** (ADR 0065, point 1 ; ADR 0014, point 6). `geolocator` peut servir aux deux usages ; le choix définitif revient à la story L1-TRK-01.

### 3. Origine des tuiles dans l'app

| Option | Pour | Contre |
| --- | --- | --- |
| A. Adresse dérivée de `FIDJU_API_BASE_URL` (`<base>/carte/ziguinchor.pmtiles`) | Aucun réglage de plus ; en recette, la carte et l'API ont la même origine | En développement, `FIDJU_API_BASE_URL` vise le cœur seul (`http://10.0.2.2:8080`), qui ne sert pas `/carte/` : pas de carte sans démarrer un frontal local ; lie l'hébergement de la carte à celui de l'API |
| **B. `--dart-define=FIDJU_MAP_BASE_URL` facultative, défaut dérivé de `FIDJU_API_BASE_URL` + `/carte`** | Les constructions de recette et de production ne changent pas (le défaut suffit) ; en développement, la carte peut viser `https://recette.fidju.sn/carte` (publique, sans compte) ; la carte peut changer d'hôte sans toucher à l'API | Un réglage de plus à documenter |
| C. Fichier PMTiles embarqué dans l'app | Carte disponible sans réseau dès l'installation | Fichier du département d'environ 17 Mo (estimation haute du README de la recette) : incompatible avec la limite de 30 Mo ; un extrait de la ville (environ 2 Mo mesurés) demanderait une seconde extraction côté `infra/` et une mise à jour de l'app à chaque changement de carte ; lecture `pmtiles://asset://` sous Android encore non publiée (MapLibre Native, section « main » du CHANGELOG) |

**Recommandation : B.** `FIDJU_MAP_BASE_URL` suit les règles de `FIDJU_API_BASE_URL` (`ApiConfig`) : https obligatoire hors debug, refus au démarrage sinon, sans repli vers un service public de tuiles. La carte lit `pmtiles://<FIDJU_MAP_BASE_URL>/ziguinchor.pmtiles` et `<FIDJU_MAP_BASE_URL>/polices/{fontstack}/{range}.pbf`. Aucun jeton n'est joint aux requêtes de la carte ; aucune donnée personnelle n'est placée dans leurs adresses.

**Style** : un fichier de style JSON versionné dans `mobile/shared/` (actif du paquet), sans `sprite`, dérivé du style `@protomaps/basemaps` 5.x du back-office et des couleurs de la charte (§7), l'adresse des tuiles et des glyphes étant injectée au démarrage. Sa production (copie générée ou écrite) et sa relecture sont à convenir entre les agents `mobile`, `backoffice` et `design` ; elle ne demande aucun changement côté serveur.

**Attribution** (ODbL) : texte « © les contributeurs d'OpenStreetMap » toujours visible sur la carte, dans le fichier de traduction (ADR 0057), plutôt que le texte de la source en anglais. Le lien vers `https://www.openstreetmap.org/copyright` s'ouvre dans le navigateur de l'app passager. Dans l'app chauffeur, en mode kiosque sans navigateur (ADR 0055), le texte reste affiché, non cliquable, avec l'adresse en clair `openstreetmap.org/copyright` (dans le contrôle d'attribution ou l'écran « À propos » de l'app chauffeur) ; aucun appui ne déclenche d'ouverture d'adresse. Forme retenue sur l'avis de l'agent `conformite` (revue du commit e086c05).

**Frontal** : aucun changement. Les en-têtes `Cross-Origin-Resource-Policy: same-origin` et `Content-Security-Policy` de `/carte/` ne s'appliquent qu'aux navigateurs : une app native les ignore et n'a pas besoin d'en-tête CORS. La CSP du back-office n'est pas touchée. `verifier.sh` contrôle déjà la lecture par plage sans compression, y compris avec `Accept-Encoding: gzip, zstd`, ce qu'envoient les clients HTTP natifs. Les requêtes de tuiles, qui révèlent la partie de la carte regardée et l'adresse IP du téléphone, n'arrivent qu'au serveur de FIDJU, et le frontal ne les journalise pas (`log_skip`).

### 4. Cache des tuiles (mode économe)

| Option | Pour | Contre |
| --- | --- | --- |
| **A. Cache ambiant du moteur seul, borné en taille** | Aucun téléchargement que le passager n'a pas provoqué ; les zones déjà vues restent affichées sans réseau ; revalidation par ETag (le serveur sert `max-age=3600`) ; rien à construire | Une zone jamais vue n'est pas affichée sans réseau (le départ et l'épingle restent possibles sur le fond vide, la zone de service et les repères étant en cache, L1-RID-01) ; prise en charge des sources PMTiles par le cache ambiant à vérifier pour l'option de carte retenue |
| B. A + téléchargement de la ville au premier lancement (région hors ligne, zooms 12 à 15) | Carte complète sans réseau ensuite ; faible volume (environ 2 Mo pour l'ancienne emprise de la ville, toutes tuiles comprises) | Consomme des données sans geste du passager ; prise en charge d'une source PMTiles par les régions hors ligne non vérifiée ; règle de rafraîchissement à écrire |
| C. Aucun cache | Rien à régler | Contraire au « mode économe » du dossier |

**Recommandation : A au lot 1.** Taille maximale du cache fixée par l'agent `mobile` après mesure de l'essai (critère technique, sans règle métier) ; le fichier du cache est exclu des sauvegardes de l'appareil, comme la base locale (ADR 0014, point 7) : il ne contient que des données publiques, mais révèle les lieux regardés. **À vérifier** : emplacement exact du fichier du cache et moyen de l'exclure (Android : règles `dataExtractionRules` et `fullBackupContent` ; iOS : `isExcludedFromBackup`). B pourra être proposée après le pilote, sur mesure de la consommation réelle. Un nom de fichier versionné côté serveur, qui permettrait un cache plus long que `max-age=3600`, relève de `devops` et n'est pas demandé ici.

### 5. Contour de la zone de service sans compte

| Option | Pour | Contre |
| --- | --- | --- |
| **A. `listZones` admis sans compte**, sur le modèle de `listLandmarks` (`security: [{}, {bearerAuth: []}]`, limite de débit des appels anonymes, rien d'enregistré ni de rattaché à un appelant) | Même route pour l'app avec ou sans compte ; aucune donnée personnelle (nom, type et polygone de zones publiques) ; l'appel anonyme est limité par le cœur aux zones de type `SERVICE` (paramètre `type` existant) : les zones `FORBIDDEN` ne sont pas lues sans compte ; le refus de l'épingle hors zone avant tout envoi (ADR 0061, point 4) et le contrôle sans réseau sur la zone en cache (L1-RID-01) deviennent possibles pour le visiteur | Une route de plus à couvrir par la limite de débit ; une règle de filtrage propre à l'appel anonyme à écrire au contrat |
| B. Route publique dédiée au seul contour de la zone de service | Minimisation plus stricte | Nouvelle route et nouveau schéma pour une donnée déjà servie |
| C. Pas de contour sans compte, refus par `422 OUTSIDE_SERVICE_AREA` de `createPriceEstimate` | Aucun changement de contrat | Refus après envoi et seulement avec réseau : contraire aux critères de L1-RID-01 |
| D. Contour embarqué dans l'app | Disponible sans réseau dès l'installation | Faux dès que le gestionnaire modifie la zone au back-office (L1-TRK-04) |

**Recommandation : A**, appel anonyme limité aux zones `SERVICE`. L'app garde la dernière zone reçue (polygone et `updatedAt`, aucune donnée personnelle) pour le contrôle sans réseau. Le changement fait l'objet d'une version mineure du contrat (prochaine après 3.13.1), dans une pull request dédiée de l'agent `architecte`, puis d'une pull request `backend` (`SecurityConfiguration`, limite de débit, avis de `conformite`, label `validation-humaine` au titre de l'authentification). Le contrôle de l'app reste un confort : le cœur refuse toujours une destination hors zone (ADR 0061, point 4).

### 6. Position du passager : données personnelles

Proposé, sans nouvelle règle métier :

- la position lue par le plugin vit dans l'état Riverpod de l'écran (mémoire) ; elle n'est écrite ni dans `drift`, ni dans `shared_preferences`, ni dans un fichier, ni dans `flutter_secure_storage` ;
- seule exception, déjà prévue : le départ de toute commande, avec ou sans réseau, est enregistré dans le corps de l'action de la file locale avant l'envoi (ADR 0014, point 4 : chaque action est persistée avec sa clé d'idempotence avant l'envoi, puis renvoyée jusqu'à une réponse définitive, y compris si l'app est arrêtée entre l'envoi et la réponse) et suit ses règles de purge (réponse définitive, 72 heures, changement d'utilisateur, exclusion des sauvegardes). L'action ne contient que les champs du corps prévus par le contrat, sans précision, heure de mesure ni position brute lue par le plugin ;
- l'estimation du prix (`createPriceEstimate`), avec ou sans compte, n'est pas une action de la file : elle n'est enregistrée ni dans `drift` ni ailleurs sur l'appareil (cohérent avec l'ADR 0063, décision 10) ;
- le départ gardé pendant la connexion (ADR 0061, point 3) reste en mémoire : il n'est persisté ni par la restauration d'état de Flutter (`RestorationMixin`, `restorationScopeId`) ni dans `shared_preferences`. Si le système tue l'app pendant la connexion, la saisie est perdue (risque accepté) ;
- aucune position ni coordonnée dans un journal, un rapport de plantage, un outil de mesure d'audience, une adresse ou un paramètre de route (la règle des adresses figure déjà dans `mobile/README.md` ; celle des journaux est à y ajouter, voir « Conséquences ») ; elle part seulement dans le corps des requêtes au cœur (`createPriceEstimate`, `createPassengerRide`) et, quand elles seront livrées, de l'annulation et de l'alerte (registre, T2) ;
- le point « passager » de la carte (charte §7) est dessiné à partir de cette position en mémoire ; il disparaît avec l'écran. `maplibre_geolocator` n'est utilisé dans l'app passager que s'il n'ouvre pas de flux continu de positions ; sinon, le point est dessiné par une couche alimentée par la position en mémoire (à vérifier pendant l'essai).

L'interaction du départ proposée par l'agent `mobile` (carte déplacée sous un viseur central fixe, bouton « Ma position ») est compatible avec les options A des points 1 et 2 ; sa forme relève de l'agent `design`.

## Décision

1. Carte des deux apps : `maplibre` 0.4 (option 1 A), après un essai préalable réussi ; repli sur `maplibre_gl` 0.28 avec iOS 15.5 au minimum si l'essai échoue sur un point éliminatoire.
2. Localisation : `geolocator` (option 2 A), derrière une interface de `mobile/shared/` ; app passager en lecture ponctuelle, sans arrière-plan ni service de premier plan, sans `permission_handler`.
3. Origine des tuiles : `FIDJU_MAP_BASE_URL` facultative, défaut `FIDJU_API_BASE_URL` + `/carte` (option 3 B) ; style JSON embarqué dans `mobile/shared/`, sans service tiers.
4. Cache : cache ambiant du moteur, borné, exclu des sauvegardes (option 4 A).
5. Contour de zone : `listZones` admis sans compte, limité aux zones `SERVICE`, par une version mineure du contrat (option 5 A).
6. Position du passager : en mémoire seulement, sauf dans le corps de l'action de commande, enregistrée dans la file locale avant tout envoi, avec ou sans réseau (ADR 0014, point 4) ; jamais journalisée (point 6).

## Conséquences

- **Dépendances** (`mobile/shared/pubspec.yaml`, puis les apps) : `maplibre` (et `maplibre_native`, `maplibre_native_ffi` par transitivité), `geolocator`, éventuellement `maplibre_geolocator`. `pubspec.lock` régénéré par le workflow `mobile-outillage.yml` (action `dependances`) après poussée du `pubspec.yaml`. Les licences (BSD-2-Clause, BSD-3-Clause, MIT) et l'ODbL des données sont citées dans l'écran des licences de l'app (`showLicensePage` ou équivalent), à vérifier par `conformite`. `showLicensePage` ne montre que les paquets Dart : les avis des bibliothèques natives (MapLibre Native et les composants liés dans la bibliothèque C), l'ODbL des données et l'OFL des glyphes y sont ajoutés par `LicenseRegistry.addLicense`.
- **Réglages natifs**, ajoutés à `mobile/scripts/appliquer-reglages-plateforme.sh` dans la même pull request :
  - passager, Android : `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` ; retrait de `GeolocatorLocationService` ;
  - passager, iOS : `NSLocationWhenInUseUsageDescription` en français ; `EXCLUDED_ARCHS` du simulateur si l'essai le demande ;
  - construction iOS : `BYPASS_PERMISSION_LOCATION_ALWAYS=1` passé par les workflows (`mobile.yml`, `mobile-captures.yml`, `mobile-outillage.yml`) et documenté dans `mobile/README.md` pour les postes locaux ; **à vérifier** que la variable atteint bien l'évaluation du `Package.swift` lors de `flutter build ios` ;
  - chauffeur : autorisations propres à l'envoi des positions, fixées par L1-TRK-01.
- **CI** (`devops`) : la construction télécharge la bibliothèque C de MapLibre Native depuis les « releases » GitHub, vérifiée par empreinte ; aucune autre origine nouvelle. Contrôle de taille de l'APK passager à ajouter si l'essai montre une marge faible. Les captures d'écran (`mobile-captures.yml`) d'un écran avec carte dépendent du réseau vers la recette : à traiter dans la story (carte masquée ou fichier de test).
- **Contrat d'API** (architecte, pull request dédiée) : `listZones` admis sans compte, limité aux zones `SERVICE` pour l'appel anonyme, version mineure ; `docs/api/README.md` (parcours 1 et tableau des versions).
- **Frontal et CSP** : aucun changement.
- **Documentation** :
  - `mobile/README.md` : carte, localisation, `FIDJU_MAP_BASE_URL`, réglages ; règle « Journaux » complétée : aucune position ni coordonnée dans un journal, un rapport de plantage ou un outil de mesure ;
  - politique de confidentialité et registre (T2) à mettre à jour par `conformite` : position envoyée aussi à l'estimation du prix, avec ou sans compte, non enregistrée par le cœur. Mise à jour déjà due au titre de l'ADR 0063, décision 10 ;
  - registre et politique : sous Android, `geolocator` passe par `play-services-location` (fournisseur « fused ») ; quand la « précision de la localisation Google » est active, Google traite des données de localisation pour son propre compte (comme pour le téléphone du chauffeur, ADR 0065, point 2). À décrire par `conformite`, ainsi que l'effet sur le formulaire « Sécurité des données » de Google Play.
- **Tests** (agents `mobile` et `qa`) :
  - la logique (départ, contrôle de zone, cache de la zone, autorisation refusée, localisation coupée, précision réduite, délai dépassé) se teste avec un faux `LocationReader` et un faux widget de carte, par `overrides`, sans carte native ;
  - contrôle par lecture des sources : aucune position écrite dans `drift` hors action de la file, ni dans `shared_preferences`, ni dans les journaux ;
  - contrôle de configuration des autorisations Android sur le **manifeste fusionné de la construction de publication**, comparé à une liste blanche (donc sans `ACCESS_BACKGROUND_LOCATION`, sans `FOREGROUND_SERVICE_LOCATION` et sans `GeolocatorLocationService` dans l'app passager) ; `Info.plist` sans clé `NSLocationAlways…` ni `UIBackgroundModes` ; `FIDJU_MAP_BASE_URL` refusée hors https hors debug ;
  - contrôle de configuration du cache de la carte exclu des sauvegardes : sous Android, `dataExtractionRules` couvrant `cloud-backup` **et** `device-transfer`, plus `fullBackupContent` ; sous iOS, `isExcludedFromBackup` posé sur le fichier ou le dossier du cache à chaque lancement ;
  - le style JSON embarqué ne contient aucune adresse `http` ou `https` en dur ni de `sprite` ;
  - essai manuel sur appareil, consigné dans la pull request : carte affichée, aucune requête vers une autre origine, carte des zones vues affichée sans réseau.
- **Label** : la pull request qui ajoute la localisation porte le label `validation-humaine` (positions GPS) ; celle du contrat aussi (authentification).

## À vérifier

1. Publication sur pub.dev et date de `maplibre` 0.4.0, `maplibre_native_ffi` 0.202611.x, `maplibre_geolocator` 0.1.0, `geolocator` 14.1.2 et `maplibre_gl` 0.28.0.
2. `maplibre` 0.4 : lecture de notre PMTiles par plages HTTP sur Android et iOS ; version du moteur MapLibre Native embarquée et prise en charge du cache ambiant des sources PMTiles (présente dans MapLibre Android depuis 13.3.0) ; prise en charge d'une source PMTiles par `OfflineManager` (utile seulement pour l'option 4 B).
3. OpenGL ES 3.0 sur les téléphones Android 8 d'entrée de gamme visés (les deux options MapLibre).
4. Taille de l'APK passager de publication par ABI et de l'app iOS, avec la carte.
5. Exécution du téléchargement de la bibliothèque C par `flutter test` et par `flutter build` en CI (Linux, macOS).
6. Lecture ponctuelle de `geolocator` sans `GeolocatorLocationService` dans le manifeste ; prise en compte de `BYPASS_PERMISSION_LOCATION_ALWAYS` par Swift Package Manager dans `flutter build ios`.
7. Emplacement du cache de la carte et moyen de l'exclure des sauvegardes (Android, iOS).
8. Page de divulgation de Google pour `play-services-location` (données collectées par la bibliothèque) et ses effets sur le formulaire « Sécurité des données » de Google Play et sur le registre des traitements (agent `conformite`).
9. `maplibre_geolocator` : ouvre-t-il un flux continu de positions ? Si oui, il n'est pas utilisé dans l'app passager (point 6).

La forme de l'attribution ODbL dans l'app chauffeur en kiosque, un temps à vérifier, est réglée par l'avis de l'agent `conformite` (point 3, « Attribution »).

## Réponses du product owner titulaire

Le 23 novembre 2026, le titulaire a retenu l'option A aux questions 1 à 5. La question de l'agent `conformite` sur l'âge maximal d'une commande dans la file locale (PR #412) reste ouverte, notée dans l'issue #287 (L1-RID-01) : d'ici sa réponse, la règle générale de l'ADR 0014 s'applique.


1. **Bibliothèque de carte** — A : `maplibre` 0.4, après un essai préalable, iOS 15.0 gardé (recommandé) / B : `maplibre_gl` 0.28 d'emblée, paquet plus ancien, iOS 15.5 au minimum.
2. **Adresse de la carte dans l'app** — A : réglage `FIDJU_MAP_BASE_URL` facultatif, par défaut celui de l'API suivi de `/carte` (recommandé) / B : adresse toujours déduite de celle de l'API, sans réglage propre.
3. **Carte sans réseau** — A : seules les zones déjà vues restent affichées, aucun téléchargement sans geste du passager (recommandé) / B : téléchargement de la carte de la ville (environ 2 Mo) au premier lancement.
4. **Zone de service vue sans compte** — A : la liste des zones devient lisible sans compte, comme les repères (recommandé) / B : une nouvelle adresse qui ne donne que le contour de la zone de service.
5. **Position approximative du passager** (Android et iOS laissent le passager refuser la position précise) — A : l'app l'accepte et le passager ajuste le départ sur la carte (recommandé) / B : l'app demande en plus la position précise sous iOS, avec un second message d'autorisation.
