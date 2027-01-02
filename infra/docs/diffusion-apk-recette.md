# Diffusion des APK de test sur la recette (L1-OPS-02a)

Issue #433. Ce document compare les canaux possibles pour donner aux testeurs un lien d'installation stable des APK Android « recette ». **Le product owner titulaire a retenu le canal A, page protégée sur `recette.fidju.sn` (ADR 0072, décision 4).** La partie 2 (cette pull request) le met en place ; il ne sert qu'après les gestes humains de la section « Mise en service ». La comparaison des trois canaux est gardée plus bas, pour mémoire.

## Ce que la CI produit déjà

Chaque nuit (02 h 37 UTC) si `main` a changé sous `mobile/` ou dans le workflow `mobile.yml`, ou à la demande (`gh workflow run mobile.yml --ref main`), le job `apk-recette` de `.github/workflows/mobile.yml` produit, après analyse et tests (issue #908 ; une fusion seule ne compile plus rien) :

| Artefact | Contenu |
| --- | --- |
| `fidju-passager-recette.apk` | App passager, `FIDJU_API_BASE_URL=https://recette.fidju.sn`, `FIDJU_KEYCLOAK_ISSUER=https://recette.fidju.sn/auth/realms/fidju` |
| `fidju-chauffeur-recette.apk` | App chauffeur, mêmes adresses, plus, figés à la compilation (ADR 0087) : l'écran de mise en service (`FIDJU_RECETTE_MISE_EN_SERVICE=true`), l'origine de Keycloak `https://recette.fidju.sn` (`FIDJU_DRIVER_KEYCLOAK_ORIGIN`) et l'adresse de retour `sn.fidju.chauffeur:/retour` (`FIDJU_DRIVER_REDIRECT_URI`). Aucun identifiant de client : il se saisit sur le téléphone (`docs/backlog/actions/recette-enrolement-telephone-test.md`). L'APK passager ne reçoit aucun de ces réglages. |

- Compilation de débogage : Android signe lui-même avec une clé de débogage générée sur l'agent de CI. Aucune clé du projet, aucun secret ; une APK de débogage ne se publie pas sur Google Play. Pour l'app chauffeur, cette clé est remplacée à la publication par la clé stable de recette quand elle est en service (section « Signature de l'APK chauffeur »).
- Les fichiers sont déposés tels quels (sans zip), conservés 30 jours. Pour les télécharger, il faut un compte GitHub ayant accès au dépôt : c'est le manque que les canaux ci-dessous comblent.
- Les adresses sont publiques et les APK ne contiennent aucun secret.

Ces deux APK ont les positions du chauffeur éteintes. L'APK d'essai qui les allume, réservé au téléphone de test, n'est jamais publié ici : `infra/docs/apk-chauffeur-essai-positions.md`.

## Contrôle du manifeste de l'APK chauffeur

Issue #804. Le téléphone du chauffeur est en mode kiosque (ADR 0055, 0056) : aucun lien ni navigateur. `infra/scripts/controler-manifeste-apk-chauffeur.py` lit le manifeste fusionné **dans l'APK construit** (`apkanalyzer manifest print`, outils en ligne de commande du SDK Android) et échoue s'il contient :

- `io.flutter.plugins.urllauncher.WebViewActivity` (activité ou cible d'un alias) ;
- une requête `<queries>` d'intention `android.intent.action.VIEW` sur le schéma `http` ou `https` ;
- `android.support.customtabs.action.CustomTabsService` (requête, service ou filtre d'intention).

Position au premier plan seulement (issue #884) : il échoue aussi si le service `com.baseflow.geolocator.GeolocatorLocationService` est absent (le suivi continu resterait muet), exporté ou porteur d'un type de premier plan, ou si le manifeste demande `ACCESS_BACKGROUND_LOCATION` ou une autorisation `FOREGROUND_SERVICE…`.

Il échoue aussi s'il ne peut pas lire le manifeste de l'app chauffeur (outil absent, fichier illisible, autre paquet, activité principale absente). Manifeste conforme : le journal l'écrit.

| Où (`mobile.yml`) | Quand | Effet d'un échec |
| --- | --- | --- |
| job `chauffeur` (analyse, tests, compilation) | pull request et `main`, si le paquet chauffeur est vérifié | la CI de la pull request est rouge |
| job `apk-recette` | `main` (nuit ou à la demande) | l'APK chauffeur n'est pas déposé et aucune publication sur `/apk/` n'a lieu |

Le contrôle porte sur les déclarations du manifeste, pas sur le code : il ne prouve pas que l'app n'ouvre aucun lien par un autre moyen. L'APK d'essai des positions n'y passe pas.

En cas d'échec, le retrait se fait dans le manifeste de l'app (`mobile/chauffeur/`, `tools:node="remove"`, voir `mobile/scripts/appliquer-reglages-plateforme.sh`). Essai sans Flutter ni SDK : `infra/scripts/tester-controler-manifeste-apk-chauffeur.sh`.

## SMS et paiement en recette : état réel et état cible

Ce n'est pas une garantie que le canal de diffusion apporte ; c'est à contrôler côté recette.

- **SMS, état actuel** : le cœur lit `FIDJU_NOTIFICATION_SMS_PROVIDER` (`fidju.notification.sms.provider`), dont la valeur par défaut est `fake` : le faux fournisseur n'envoie rien. En recette, `coeur/demarrer.sh` choisit le fournisseur à chaque démarrage : faux fournisseur tant que le product owner titulaire n'a pas posé l'identifiant et le mot de passe LAfricaMobile sur le serveur (`coeur/saisir-sms.sh`, fiche `docs/backlog/actions/recette-sms-lafricamobile.md`), LAfricaMobile ensuite, avec la liste fermée de numéros et le plafond qu'il saisit. Tant qu'ils ne sont pas posés, le passager ne reçoit aucun code et ne peut pas se connecter en recette ; une fois posés, la route de demande de code a encore ses propres conditions d'ouverture (voir `infra/recette/README.md`, « SMS du cœur »).
- **SMS, état cible** (ADR 0062, décision 4 ; ADR 0052, D5) : pas de faux fournisseur ni de code fixe en recette. Envoi réel seulement vers une liste fermée de numéros de test (secret de recette tenu hors du dépôt), avec plafond quotidien et refus par défaut. Conséquence pour les testeurs : un testeur ne peut se connecter que si son numéro figure dans cette liste, saisie par un humain ; il en est informé et son compte de recette est supprimé en fin de recette.
- **Paiement** : le faux fournisseur est un état actuel de la recette, pas un contrôle de sécurité. Il ne doit pas servir de raison pour élargir le cercle des testeurs.

## Comparaison

| Critère | A. Page protégée sur `recette.fidju.sn` | B. Firebase App Distribution | C. Piste de test interne Google Play |
| --- | --- | --- | --- |
| Gestes humains | Choisir la protection ; relire la pull request d'infrastructure ; saisir dans l'environnement GitHub `recette` un éventuel secret de publication (fiche de la pull request #75) | Créer un projet Firebase (compte Google), ajouter les testeurs, créer un compte de service et saisir sa clé dans GitHub | Compte développeur Google Play (paiement, vérification d'identité de Kanuuren SUARL), fiche de l'app, clé d'envoi, liste de testeurs |
| Coût | Aucun nouveau service (serveur de recette existant) | Gratuit | 25 USD une fois pour le compte ; à prévoir de toute façon pour la publication |
| Protection de l'accès | À construire : authentification de base Caddy (mot de passe partagé) ; plus faible qu'un compte nominatif, suffisante pour des APK de recette sans donnée réelle | Invitation par courriel ; le testeur ouvre le lien avec un compte Google | Liste de courriels (comptes Google) ; installation par le Play Store |
| Lien stable | Oui : une adresse fixe par app, toujours la dernière version | Non : lien d'invitation par version | Oui : lien de la piste |
| Installation sur le téléphone | Télécharger, autoriser les « sources inconnues » | Idem, via l'app App Tester | La plus simple, mises à jour automatiques |
| Conformité | Aucun secret dans les APK ; l'accès protégé évite d'exposer l'app et la recette à tous ; aucune donnée chez un nouveau tiers. Données traitées : adresses IP des journaux Caddy (hébergées chez OVHcloud), numéros de la liste fermée, comptes Keycloak de recette | Courriels des testeurs chez Google, avec transfert possible hors du Sénégal : à inscrire au registre des traitements et à traiter pour la CDP | Idem Firebase (courriels, transfert hors du Sénégal, registre, CDP). Avant toute version : section « Sécurité des données » de la Play Console et déclaration de localisation de l'app chauffeur ; la compilation de publication est encore signée avec la clé de débogage (`build.gradle.kts` des deux apps) ; réserve de l'ADR 0052 : revue des stores sans code fixe à reposer avant la soumission publique |
| Délai | Court (pull request d'infrastructure) | Court après les gestes humains | Long (compte, vérification, revue de la première version) |
| iOS | Hors périmètre | Hors périmètre | Hors périmètre |

## Recommandation

Court terme : **canal A, page protégée sur `recette.fidju.sn`**, avec authentification de base Caddy sur un chemin dédié. Raisons : aucun compte tiers ni paiement, lien stable, les testeurs n'ont pas besoin de compte Google, aucune donnée chez un nouveau tiers.

Exigences posées à la pull request d'infrastructure (label `validation-humaine`, revue `conformite`) et leur réalisation :

| Exigence | Réalisation |
| --- | --- |
| Empreinte bcrypt hors du dépôt ; mot de passe long, transmis par un autre canal que le lien | Secret `APK_BASIC_AUTH_HASH` de l'environnement GitHub `recette` ; le dépôt ne contient qu'une empreinte verrouillée dont le mot de passe est détruit (`infra/recette/apk/acces-verrouille.hash`) |
| HTTPS seul, pas de listage, lecture seule | Frontal Caddy : HTTP redirigé vers HTTPS, `file_server` sans `browse`, GET et HEAD seulement (405 sinon), dossier monté en lecture seule |
| En-tête `Authorization` masqué dans les journaux | Masqué par Caddy (`REDACTED`) ; vérifié en CI par `infra/recette/apk/verifier-apk.sh` |
| Empreintes SHA-256 publiées à côté des APK | `SHA256SUMS` et page d'index ; relues par le serveur avant la mise en ligne |
| Publication seulement depuis un artefact d'une exécution sur `main` | Workflow `apk-recette.yml` : exécution « Mobile » de nuit ou à la demande sur `main`, commit vérifié comme ancêtre de `main`, environnement `recette` (réservé à `main`) |

Moyen terme : **canal C** quand le compte Google Play sera créé pour la publication (il faudra alors des paquets signés par la clé d'envoi, hors de cette partie).

Firebase App Distribution est écarté : il ajoute un compte et une clé de service pour un résultat moins stable (lien par version) que le canal A.

## Limites de l'APK de débogage

- **App passager** : la clé de débogage est régénérée à chaque compilation, donc chaque version doit être désinstallée avant d'installer la suivante (données locales perdues). L'usage de la clé stable pour l'app passager n'est pas tranché (ADR 0087).
- **App chauffeur** : la clé change à chaque version tant que la signature stable n'est pas en service ; une fois en service, une seule désinstallation (passage de la clé de débogage à la clé stable), puis des mises à jour sans désinstaller.
- **APK débogable par `adb`**, dans les deux cas : re-signer l'APK chauffeur ne change pas son caractère débogable. L'ADR 0087 laisse ce point ouvert : comptes fictifs seulement et débogage USB coupé sur les téléphones de test.
- Même identifiant d'application que la production (`sn.fidju.passager`, `sn.fidju.chauffeur`) : ne pas installer sur un téléphone qui recevra la version de production.
- APK débogable : testeurs nommés et peu nombreux, données fictives seulement, installation par le lien officiel seulement (jamais un fichier recopié ou relayé).
- L'APK chauffeur ne va pas sur un téléphone de flotte en service sans que les chauffeurs en soient informés.
- Performances non représentatives de la version de publication.

## Fonctionnement

- **Adresses** (stables d'une version à l'autre) : `https://recette.fidju.sn/apk/` (page d'index en français : deux boutons, empreintes SHA-256, date et commit de compilation), `/apk/fidju-passager-recette.apk`, `/apk/fidju-chauffeur-recette.apk`, `/apk/SHA256SUMS`. Compte `testeur`, mot de passe transmis séparément.
- **Publication** : après chaque exécution réussie de « Mobile » sur `main`, le workflow `.github/workflows/apk-recette.yml` (environnement `recette`) télécharge les deux artefacts de cette exécution, contrôle (deux archives zip avec `AndroidManifest.xml`), écrit `SHA256SUMS` et `index.html` (`infra/recette/apk/generer-index.sh`) et envoie le tout, avec l'empreinte du mot de passe, par SSH, par la clé et les secrets `RECETTE_*` du déploiement. Aucune nouvelle voie d'accès au serveur.
- **Signature de l'APK chauffeur** : voir la section suivante.
- **Côté serveur** : l'opération `publier-apk <id>` de la commande imposée (`infra/scripts/fidju-deploiement.sh`) accepte une archive de 600 Mo au plus, à plat, dont les noms sont une liste fermée ; elle relit les empreintes SHA-256, refuse une version plus ancienne que celle en ligne, dépose les fichiers dans `/opt/fidju/apk/versions/<numéro>-<commit>` puis remplace le lien symbolique `courant` par un `rename` : la version en ligne est toujours complète, sans instant intermédiaire. Elle garde la version en ligne et la précédente. Si l'empreinte du mot de passe a changé, elle l'écrit dans le secret du frontal et recharge sa configuration (signal `SIGUSR1`, sans coupure).
- **Arrêt** : désactiver le workflow « APK recette » (onglet Actions) arrête les publications ; vider le secret `APK_BASIC_AUTH_HASH` n'ôte pas l'ancien mot de passe du serveur. Pour couper l'accès tout de suite, saisir une nouvelle empreinte (voir « Changer ou retirer le mot de passe »).

## Signature de l'APK chauffeur (ADR 0087, décision 2)

Une clé de signature **stable, réservée à la recette, jamais celle des stores**, pour l'app chauffeur seulement. Elle supprime la désinstallation avant chaque version (qui effaçait la clé de l'appareil et obligeait à refaire l'enrôlement). Gestes du titulaire, pas à pas : `docs/backlog/actions/recette-signature-apk-chauffeur.md`.

- **Où** : le job `signature` de `.github/workflows/apk-recette.yml` re-signe l'APK de débogage produit par « Mobile », avant « publier ». `mobile/` et Gradle ne changent pas : la clé ne côtoie ni Gradle, ni Flutter, ni dépendance tierce, seulement `apksigner` et `zipalign` des build-tools du SDK Android du poste d'exécution (version nommée dans le workflow, `FIDJU_BUILD_TOOLS_VERSION`). La logique est dans `infra/scripts/signer-apk-recette.sh`, essayée avec une clé jetable par `infra/scripts/tester-signer-apk-recette.sh` (job « Signature de l'APK chauffeur de recette » de `infra.yml`).
- **Environnement** : `recette-signature`, distinct de `recette`, limité à `main`. Deux secrets, `SIGNATURE_RECETTE_KEYSTORE_B64` (magasin PKCS12 en base64) et `SIGNATURE_RECETTE_KEYSTORE_PASSWORD`. Les secrets ne sont posés que sur l'étape de signature, passés à `apksigner` par `env:` (jamais en argument), le magasin déchiffré est écrit en `umask 077` et effacé en fin de job.
- **Interrupteur** : la variable de dépôt `SIGNATURE_RECETTE_CERT_SHA256`, empreinte SHA-256 publique attendue du certificat. Tant qu'elle est absente, le job est sauté et l'environnement n'est jamais référencé (GitHub crée sans restriction de branche un environnement inexistant qu'un workflow nomme) : l'APK reste en clé de débogage, avec un avertissement dans le résumé de l'exécution. La variable se saisit **après** l'environnement, sa restriction et les secrets.
- **Contrôles** : après la signature, `apksigner verify --print-certs` doit donner un seul signataire, à l'empreinte attendue, pour le paquet `sn.fidju.chauffeur`, avec un contenu identique à l'APK de « Mobile » (hors signatures) ; « publier » refait le contrôle sur le fichier qu'il publie. Toute erreur (secret absent, empreinte différente ou mal formée, signature invalide, plusieurs signataires, autre paquet) fait échouer et rien n'est publié : « publier » ne tourne que si la signature a réussi ou a été sautée, jamais si elle a échoué ou été annulée.
- **Artefact intermédiaire** : `signature-chauffeur-intermediaire`, conservé un jour, nom hors du motif `fidju-*-recette.apk` pour ne jamais être pris pour un APK de « Mobile ».
- **Conséquence pour les testeurs** : une dernière désinstallation au passage de la clé de débogage à la clé stable, puis des mises à jour par-dessus. Le maintien de la clé de l'appareil et de l'identifiant lors d'une mise à jour reste à confirmer sur un téléphone (ADR 0087).
- **Première version signée** : celle de la prochaine exécution de « Mobile » sur `main` qui compile des APK (nuit après un changement de `mobile/`, ou lancement à la main ; nouveau numéro d'exécution). Ne pas relancer une exécution existante : voir « Points ouverts », relance.
- **Clé perdue ou compromise** : voir la fiche des gestes ; une nouvelle clé coûte une nouvelle désinstallation.

## Mise en service : gestes du product owner titulaire et d'un administrateur

À faire dans cet ordre, après la fusion de la pull request. Aucun agent ne les fait.

1. **Administrateur du serveur** (compte nominatif, hors agents) : relancer `infra/scripts/preparer-deploiement.sh` avec le `fidju-deploiement.sh` fusionné à côté, pour réinstaller la commande imposée de la clé (elle gagne l'opération `publier-apk`). Sans cela, la publication est refusée avec « opération inconnue » ; rien d'autre n'est touché.
2. **Déploiement de la recette** : la fusion de cette pull request lance le workflow « Recette » (le compose et le Caddyfile changent). Il crée `/opt/fidju/apk` et un secret verrouillé : `/apk/` existe et refuse tout le monde.
3. **Générer le mot de passe et son empreinte**, sur le poste du titulaire, dans un gestionnaire de mots de passe ou à la main :
   ```sh
   openssl rand -base64 24 | tr -d '/+=\n'      # mot de passe long (32 caractères), à noter dans le gestionnaire
   docker run --rm -it caddy:2.11.7-alpine@sha256:eb4d35b7452d1ab6171fbdbe8d9275b2301dad6dad92115d91e19fb9b24d510f \
     caddy hash-password --algorithm bcrypt --bcrypt-cost 10   # saisir le mot de passe, copier la ligne « $2a$10$… »
   ```
   L'empreinte (60 caractères, commence par `$2a$10$`) n'est pas le mot de passe : on ne saisit dans GitHub que l'empreinte.
4. **Saisir le secret** : GitHub, dépôt, Settings, Environments, `recette`, Environment secrets, nouveau secret `APK_BASIC_AUTH_HASH`, valeur = l'empreinte (même fiche que les secrets `RECETTE_*` : pull request #75).
5. **Lancer la première publication** : le workflow « APK recette » ne se lance pas à la main (il est déclenché par « Mobile »). Le plus simple : lancer « Mobile » à la main sur `main` (`gh workflow run mobile.yml --ref main`). Relancer une exécution existante (« Re-run all jobs ») ne vaut que pour la toute première publication, quand rien n'est en ligne : ensuite, une version déjà en ligne n'est pas remplacée par une relance (voir « Points ouverts », relance d'une exécution). Le contrôle final du workflow vérifie que `/apk/` refuse (401) sans mot de passe.
6. **Transmettre** aux testeurs, par deux canaux différents : le lien `https://recette.fidju.sn/apk/` d'un côté, le compte `testeur` et le mot de passe de l'autre (message chiffré, appel ou en main propre ; jamais dans le même message que le lien). Informer chaque testeur des limites de la section « Limites de l'APK de débogage » (la page d'index les rappelle aussi).
7. **Contrôle à la main** (critère d'acceptation de #433) : sur un téléphone Android sans compte GitHub, ouvrir le lien, saisir les identifiants, télécharger et installer chaque app, comparer l'empreinte affichée à celle de la page (par exemple avec une application de calcul d'empreinte). Joindre le résultat à la pull request ou à l'issue.

### Changer ou retirer le mot de passe

Au départ d'un testeur, ou si le mot de passe a fuité : refaire les étapes 3 et 4 (nouvelle empreinte, nouveau secret) puis relancer une publication (étape 5). La publication écrit la nouvelle empreinte et recharge le frontal : l'ancien mot de passe cesse de marcher, mais le workflow ne le vérifie pas : **contrôle à la main après chaque changement par publication** : ouvrir `/apk/` avec l'ancien mot de passe doit donner un refus (401), le nouveau doit ouvrir la page. Pour changer ou couper l'accès sans publier de version, un administrateur lance sur le serveur `infra/recette/apk/changer-mot-de-passe.sh` (empreinte sur la première ligne de l'entrée standard, **ancien mot de passe obligatoire sur la seconde** : le script refuse de tourner sans lui, car c'est ce qui prouve que l'ancien reçoit 401 ; pour couper, passer le contenu de `infra/recette/apk/acces-verrouille.hash`). Commande (le script est déployé avec la pile), par le compte d'administration (le dossier des secrets est en 0700, propriété de `deploy`, qui n'a pas de shell de connexion mais est membre du groupe docker) :

```sh
printf '%s\n%s\n' "$NOUVELLE_EMPREINTE" "$ANCIEN_MOT_DE_PASSE" |
  sudo -u deploy bash /opt/fidju/infra/recette/apk/changer-mot-de-passe.sh https://recette.fidju.sn
```

Le script réécrit le fichier `/opt/fidju/secrets/apk_basic_auth_hash` **sur place** : le secret est monté comme fichier dans le frontal, donc remplacer le fichier par `install`, `mv` ou `cp` vers un nouveau nom laisserait Caddy lire l'ancien mot de passe. Il envoie ensuite `SIGUSR1` au frontal, attend la confirmation du rechargement au journal, puis contrôle le 401. L'opération `publier-apk` écrit aussi sur place (essai : même inode avant et après), et la CI éprouve le changement sur la pile de recette (ancien mot de passe 401, nouveau 200).

## Données personnelles et revue `conformite`

- Le journal d'accès du frontal (adresse IP, date, chemin) existe déjà pour tout le site ; `/apk/` n'ajoute pas de traitement. L'en-tête `Authorization` n'y figure pas.
- Pas de limite de débit par adresse IP sur `/apk/` (même réserve que C12 pour le reste de la recette). Compensations : mot de passe de 32 caractères aléatoires, bcrypt de coût 10 (assez lent pour freiner la devinette, assez léger pour qu'une rafale de requêtes ne sature pas le serveur : le coût 14, sans limite de débit, ouvrirait un déni de service facile), publication de versions de débogage sans donnée réelle. Réserve à faire relire par `conformite`.
- Le workflow de publication lit le secret `APK_BASIC_AUTH_HASH` (une empreinte, pas un mot de passe). La commande imposée de la clé gagne une opération : elle n'écrit que sous `/opt/fidju/apk` et dans le secret `apk_basic_auth_hash`, et ne lance aucun fichier de l'archive. La limite connue de C34 (le porteur de la clé a la main sur le serveur par `deployer`) reste celle de la recette.

## Points ouverts (ne sont pas tranchés ici)

- Liste des testeurs et canal de remise du mot de passe (issue #441) : qui, combien, qui change le mot de passe à chaque départ ?
- Ordre avec le suivi #353 (SMS réel vers une liste fermée) : sans lui, un testeur ne peut pas se connecter à l'app passager ; le lien peut être livré avant, mais les apps ne seront pas utilisables bout en bout.
- Téléphones de la flotte : l'APK chauffeur y est-il installé par ce lien, et les chauffeurs concernés sont-ils informés ? La question reste à #441.
- ~~Clé de recette stable~~ : tranché par l'ADR 0087 (décision 2) pour l'app chauffeur, mise en œuvre ci-dessus ; elle attend les gestes du titulaire. Reste ouvert : l'usage de cette clé pour l'APK passager, et le caractère débogable de l'APK de recette.
- Relance d'une exécution « Mobile » : même numéro d'exécution et même commit, donc même identifiant de version. Le serveur (`fidju-deploiement.sh`, « même version redéposée : rien à changer ») garde alors les fichiers déjà en ligne et répond quand même « en ligne » : une relance ne publie ni signature nouvelle ni changement de clé. Le workflow l'annonce par un avertissement dès la deuxième tentative (sans bloquer : une relance après un échec est normale). Suite possible, hors de cette partie car elle demande un geste d'administrateur : que `publier-apk` refuse, ou signale à la CI, une version redéposée dont les empreintes diffèrent de celles en ligne.
- Place disque du serveur : deux versions d'environ 100 à 200 Mo par app sont gardées ; à confirmer avec la taille réelle du disque.
- Deux publications en même temps qu'un déploiement de la recette ne sont pas sérialisées entre elles (groupes de concurrence séparés pour ne pas annuler un déploiement en attente) ; au pire, le rechargement du frontal tombe pendant la bascule du déploiement.

## Gestes humains (rappel du choix)

1. Canal A choisi par le product owner titulaire (ADR 0072, décision 4).
2. Mise en service : voir la section précédente.
3. Canal C, plus tard : le product owner ou le représentant de Kanuuren SUARL crée le compte Google Play et paie les frais.
