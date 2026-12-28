# Recette : clé de signature stable de l'APK chauffeur, gestes du titulaire

- Issue : #641 (L1-OPS-02a). Décision : ADR 0087, décision 2 (« une clé de signature stable, réservée à la recette, jamais celle des stores »)
- Gestes : Moustapha, product owner titulaire, depuis son Mac
- Préparation : agent `devops` (job `signature` de `.github/workflows/apk-recette.yml`, script `infra/scripts/signer-apk-recette.sh`, son essai `infra/scripts/tester-signer-apk-recette.sh`)
- Durée : 30 minutes environ
- Périmètre : l'app **chauffeur** seulement. L'APK passager n'est pas concerné (question laissée ouverte par l'ADR 0087) et reste en clé de débogage.

Cette fiche ne contient ni mot de passe, ni clé, ni donnée personnelle. **Aucun agent ne crée ni ne lit cette clé** : vous la créez sur votre Mac, vous la gardez, vous la saisissez dans GitHub.

**Règle d'or.** Quatre éléments ne doivent jamais être collés ailleurs qu'à l'endroit indiqué : ni dans une issue, ni dans une pull request, ni dans un message, ni dans une conversation avec un assistant, ni dans le dépôt. Ce sont le fichier de la clé (`fidju-recette.p12`), son contenu encodé en base64, son mot de passe, et tout fichier ou mot de passe de la clé des stores. L'empreinte du certificat (étape 4), elle, est publique : elle peut figurer dans une issue.

**Jamais la clé des stores.** Cette clé ne sert qu'à la recette. La clé d'envoi de Google Play (ou toute clé de publication) est une autre clé, créée plus tard, pour un autre usage ; ne réutilisez jamais l'une pour l'autre. Une clé de recette qui fuit ne doit pas pouvoir toucher une application publiée.

## Avancement

- [ ] 1. Environnement GitHub `recette-signature` créé et limité à `main`, réglage vérifié (capture jointe à l'issue #641)
- [ ] 2. Clé générée sur le Mac, hors du dépôt
- [ ] 3. Clé et mot de passe sauvegardés en deux endroits hors dépôt
- [ ] 4. Empreinte du certificat relevée
- [ ] 5. Clé encodée en base64 dans le presse-papiers
- [ ] 6. Deux secrets saisis dans l'environnement `recette-signature`
- [ ] 7. Variable de dépôt `SIGNATURE_RECETTE_CERT_SHA256` saisie **en dernier**
- [ ] 8. Première publication signée (prochaine fusion touchant `mobile/`, pas une relance) vérifiée dans le résumé du workflow et sur la page
- [ ] 9. Téléphones de test : app chauffeur désinstallée une dernière fois, puis réinstallée depuis la page

## Pourquoi cet ordre

GitHub fabrique tout seul, **sans aucune restriction de branche**, un environnement qui n'existe pas encore mais qu'un workflow nomme. Si l'environnement était créé ainsi, n'importe quelle branche pourrait y lire les secrets. Pour l'éviter, le workflow ne regarde l'environnement `recette-signature` que si la variable `SIGNATURE_RECETTE_CERT_SHA256` est renseignée. Vous créez donc l'environnement et sa restriction d'abord, les secrets ensuite, la variable **tout à la fin** : c'est elle qui met la signature en service. Tant qu'elle est absente, rien ne change : l'APK chauffeur reste signé en clé de débogage, et le résumé du workflow le dit.

## 1. Créer l'environnement `recette-signature`, limité à `main`

Sur https://github.com/moustapha-abi/fidju (les menus de GitHub sont en anglais).

1. Onglet **Settings** du dépôt, colonne de gauche **Environments**, bouton **New environment**.
2. **Name** : `recette-signature`, exactement, sans majuscule ni espace. Valider avec **Configure environment**.
3. Section **Deployment branches and tags** : ouvrir la liste, choisir **Selected branches and tags**. Cliquer **Add deployment branch or tag rule**, laisser **Ref type** sur **Branch**, saisir `main`, **Add rule**.
4. Ne saisir **aucun secret** pour l'instant. Ne rien changer d'autre.
5. Vérifier : la page de l'environnement affiche une seule règle, `main`, sous « Deployment branches and tags ». Joindre une capture à l'issue #641 (sans secret : il n'y en a pas encore).

C'est un environnement **distinct** de `recette` (qui porte les accès au serveur) : celui qui peut déployer n'a pas pour autant la clé de signature, et inversement.

## 2. Générer la clé (Mac)

Il faut `keytool`, un outil de Java. Dans le Terminal (Finder, Applications, Utilitaires, Terminal), taper `keytool -help`. Si un texte d'aide s'affiche, passer à la suite. Sinon, deux possibilités :

- Android Studio est installé : utiliser `"/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool"` à la place de `keytool` dans toutes les commandes ci-dessous ;
- sinon, installer un JDK 17 gratuit (Temurin, adoptium.net), puis rouvrir le Terminal.

Créer un dossier privé **hors du dépôt**, puis la clé :

```sh
mkdir -p ~/fidju-cle-recette && chmod 700 ~/fidju-cle-recette
keytool -genkeypair -keystore ~/fidju-cle-recette/fidju-recette.p12 -storetype PKCS12 \
  -alias fidju-recette -keyalg RSA -keysize 4096 -sigalg SHA256withRSA -validity 10000 \
  -dname "CN=FIDJU recette (test), O=FIDJU"
```

`keytool` demande alors, **de façon interactive**, un mot de passe, deux fois (« Enter keystore password », « Re-enter new password »). Dans le Terminal rien ne s'affiche pendant la frappe : c'est normal.

- Choisir un mot de passe long (20 caractères ou plus), généré par votre gestionnaire de mots de passe, et **le coller dans le gestionnaire avant de valider**. Ne jamais l'écrire dans la commande.
- Ce même mot de passe protège le fichier et la clé : c'est le seul réglage possible avec le format PKCS12.
- L'alias doit rester `fidju-recette` : le workflow le cherche sous ce nom.

Choix techniques usuels, dits comme tels (rien ici n'est imposé par une décision de l'équipe) : clé RSA de 4096 bits signée en SHA-256, valable 10 000 jours (environ 27 ans), ce qui évite toute échéance à gérer pendant le pilote. Android n'exige rien de plus pour une application installée à la main.

Résultat : un seul fichier, `~/fidju-cle-recette/fidju-recette.p12`.

## 3. Sauvegarder la clé, hors du dépôt

Si le fichier **ou** le mot de passe est perdu, plus personne ne peut signer une mise à jour avec cette clé (voir « Si la clé est perdue »). Garder donc :

1. le fichier `fidju-recette.p12` et son mot de passe dans votre gestionnaire de mots de passe (en pièce jointe s'il l'accepte) ;
2. une seconde copie du fichier sur une clé USB chiffrée, rangée à part. Le mot de passe, lui, reste dans le gestionnaire.

Pas dans le dépôt (les fichiers `.p12` y sont ignorés par `.gitignore`, mais ne comptez pas sur ce filet), pas dans un message, pas dans un dossier partagé non protégé.

## 4. Relever l'empreinte du certificat

L'empreinte est un identifiant **public** de la clé : elle permet à GitHub de vérifier qu'on utilise la bonne, sans révéler la clé.

```sh
keytool -J-Duser.language=en -list -v -keystore ~/fidju-cle-recette/fidju-recette.p12 -alias fidju-recette
```

L'option `-J-Duser.language=en` affiche la sortie en anglais, quelle que soit la langue du Mac : en français, `keytool` écrit `SHA 256:`, avec une espace, et une recherche ou un filtre sur `SHA256:` ne trouve rien.

Saisir le mot de passe quand il est demandé. La sortie est longue : chercher la ligne qui commence par `SHA256:` (sous « Certificate fingerprints »). Elle ressemble à `SHA256: 5B:BB:66:...:68` : 32 groupes de deux caractères séparés par des deux-points. Copier la partie après `SHA256: ` (les deux-points sont acceptés, les majuscules aussi). Ne pas confondre avec l'empreinte du **fichier APK** affichée sur la page de téléchargement : ce sont deux choses différentes.

## 5. Encoder la clé pour GitHub

GitHub ne garde que du texte : le fichier est transformé en texte (base64) et mis dans le presse-papiers, sans s'afficher :

```sh
base64 -i ~/fidju-cle-recette/fidju-recette.p12 | tr -d '\n' | pbcopy
```

## 6. Saisir les deux secrets

Settings, **Environments**, **recette-signature**, section **Environment secrets**, **Add environment secret**, une fois par secret (les noms sont exacts) :

| Name | Value |
| --- | --- |
| `SIGNATURE_RECETTE_KEYSTORE_B64` | Cmd+V (le presse-papiers de l'étape 5) |
| `SIGNATURE_RECETTE_KEYSTORE_PASSWORD` | le mot de passe, copié depuis le gestionnaire |

Après la saisie, copier n'importe quel autre texte pour vider le presse-papiers. Ce sont des **Environment secrets** de `recette-signature`, pas des secrets du dépôt : ceux du dépôt seraient lisibles par tout workflow de n'importe quelle branche.

## 7. Saisir la variable, en dernier

Settings, colonne de gauche **Secrets and variables**, **Actions**, onglet **Variables**, **New repository variable** :

- **Name** : `SIGNATURE_RECETTE_CERT_SHA256`
- **Value** : l'empreinte de l'étape 4.

C'est une variable **de dépôt**, pas de l'environnement : elle doit être visible avant l'ouverture de l'environnement pour servir d'interrupteur. Elle est publique (une empreinte, pas un secret). Dès qu'elle existe, la signature est en service.

## 8. Obtenir la première publication signée et la vérifier

**Ne comptez pas sur une relance.** Le bouton **Re-run all jobs** de « Mobile » garde le même numéro d'exécution et le même commit, donc le même identifiant de version. Si cette version est déjà en ligne, le serveur garde l'ancien APK (clé de débogage) et répond quand même « en ligne » : le workflow paraîtrait réussi sans rien avoir changé. La première version signée est celle de **la prochaine fusion sur `main` qui touche `mobile/`** (nouveau numéro d'exécution). Demander à l'agent `product-owner` de prévoir cette fusion, ou attendre la suivante. Même règle après un changement de clé (clé perdue ou compromise).

1. Après cette fusion, onglet **Actions** : le workflow **Mobile** se termine, puis « APK recette » se lance seul.
2. Ouvrir l'exécution de « APK recette » : deux jobs, **Signer l'APK chauffeur (clé de recette)** puis **Publier les APK sur /apk/**. Le résumé de l'exécution dit « APK chauffeur signé avec la clé stable de recette » et donne l'empreinte du certificat, qui doit être celle de l'étape 4.
3. Ouvrir la page `https://recette.fidju.sn/apk/` (compte `testeur`) : le **commit** et l'**empreinte SHA-256 du fichier chauffeur** affichés doivent être ceux du résumé de l'exécution (bloc `SHA256SUMS`). Si la page montre un autre commit ou une autre empreinte, la version signée n'est pas en ligne : ne pas conclure que la signature est en service.
4. Si le job de signature échoue, rien n'est publié (la page garde la version précédente). Le message dit pourquoi :

   | Message | Cause |
   | --- | --- |
   | « secret du magasin de clés absent » ou « secret du mot de passe absent » | un des deux secrets manque ou porte un autre nom (étape 6) |
   | « signature refusée » | mot de passe faux, ou alias différent de `fidju-recette` |
   | « le secret du magasin de clés n'est pas du base64 valide » | secret mal copié : refaire l'étape 5 puis remplacer le secret |
   | « empreinte du certificat … attendue … » | la variable n'est pas l'empreinte de cette clé (étape 4 et 7) |
   | « empreinte attendue illisible » | variable mal copiée : 64 caractères hexadécimaux attendus |
   | « build-tools … absent du SDK » | l'image d'exécution de GitHub a changé : prévenir l'agent `devops` |
   | « Environment protection rules » ou refus de l'environnement | la règle `main` de l'étape 1 est absente ou mal écrite |

4. Contrôle facultatif sur le Mac, avec les outils d'Android Studio (adapter le numéro de version, `ls ~/Library/Android/sdk/build-tools` le montre) :

   ```sh
   ~/Library/Android/sdk/build-tools/<version>/apksigner verify --print-certs fidju-chauffeur-recette.apk
   ```

   La ligne `Signer #1 certificate SHA-256 digest` doit être l'empreinte de l'étape 4, et il ne doit y avoir qu'un seul signataire.

## 9. Conséquence pour les téléphones de test : une dernière désinstallation

Android refuse d'installer une mise à jour signée par une autre clé que la version déjà installée. L'app chauffeur installée jusqu'ici est signée par une clé de débogage différente. **Une seule fois**, sur chaque téléphone de test :

1. désinstaller l'app chauffeur (cela efface ses données locales, dont la clé de l'appareil : l'enrôlement est à refaire, selon la fiche d'enrôlement d'un téléphone de test) ;
2. installer la nouvelle version depuis la page de téléchargement.

Ensuite, chaque nouvelle version se pose par-dessus la précédente, **sans désinstaller**. Le comportement exact (la clé de l'appareil et l'identifiant survivent à une mise à jour) reste à confirmer sur un vrai téléphone par l'agent `qa` (ADR 0087, « À vérifier sur un téléphone »). L'app passager, elle, change toujours de clé à chaque version : désinstaller avant chaque mise à jour.

## Si la clé est perdue (fichier ou mot de passe)

Aucune réparation possible : on ne retrouve pas un mot de passe. Il faut une nouvelle clé.

1. **Mettre l'ancien fichier de côté**, sinon `keytool` refuse (« alias already exists », ou « keystore password was incorrect » si le mot de passe est oublié) :

   ```sh
   mv ~/fidju-cle-recette/fidju-recette.p12 ~/fidju-cle-recette/ancienne-fidju-recette.p12
   ```

   (Si le fichier est perdu, il n'y a rien à déplacer. Le dossier `~/fidju-cle-recette` doit exister : `mkdir -p` de l'étape 2.)
2. Refaire les étapes 2 à 7 (nouvelle clé, nouvelle empreinte). Entre la saisie des secrets et celle de la variable, les publications échouent avec « empreinte du certificat … attendue » : c'est le contrôle qui fait son travail ; aucune version incohérente n'est publiée.
3. Attendre la prochaine fusion touchant `mobile/` (étape 8 : une relance ne suffit pas). Tant que la page sert l'ancienne version, elle porte l'ancienne clé.
4. Sur chaque téléphone de test, **une nouvelle désinstallation** (étape 9), puis réinstaller depuis la page.

## Si la clé est compromise (fuite, fichier égaré, doute)

Une clé de recette qui fuit permet de fabriquer une fausse app chauffeur qui s'installe par-dessus la vraie sur les téléphones de test.

1. Supprimer aussitôt les deux secrets de `recette-signature` (le workflow ne signera plus, la publication s'arrête).
2. **Détruire l'ancien fichier et toutes ses copies** (dossier, clé USB, gestionnaire de mots de passe), sinon `keytool` refuse de créer la nouvelle clé au même endroit :

   ```sh
   rm -P ~/fidju-cle-recette/fidju-recette.p12
   ```

   Retirer aussi l'ancien mot de passe du gestionnaire.
3. Générer une nouvelle clé (étapes 2 à 7) ; ne jamais réutiliser l'ancienne. La nouvelle clé n'est en ligne qu'à la prochaine fusion touchant `mobile/` (étape 8).
4. **Désinstaller l'app chauffeur tout de suite** sur chaque téléphone de test, et prévenir les testeurs de ne pas la réinstaller : la page `/apk/` sert encore l'APK signé par la clé compromise jusqu'à la prochaine version. Ne réinstaller que lorsque la page montre la version signée par la nouvelle clé : le **commit** et l'**empreinte du fichier chauffeur** de la page doivent être ceux du résumé de l'exécution qui a signé avec la nouvelle clé (étape 8).
5. Écrire l'incident dans l'issue #641 (sans la clé ni le mot de passe) et prévenir l'agent `conformite`.

La clé ne touche à aucune application publiée : elle n'est pas celle des stores.

## Revenir en arrière

Supprimer la variable `SIGNATURE_RECETTE_CERT_SHA256` : la signature s'arrête, l'APK chauffeur repasse en clé de débogage (désinstallation avant chaque mise à jour), le résumé le signale. Les secrets peuvent rester ou être supprimés.

## Ce que cette protection assure, et ce qu'elle n'assure pas

- Les secrets ne sont lisibles que par un workflow lancé depuis `main`, dans le job de signature, qui n'exécute que le script du dépôt et les outils d'Android : ni Gradle, ni Flutter, ni dépendance de l'application. Tout changement de ce workflow passe par une pull request relue.
- Un APK dont l'empreinte du certificat n'est pas celle de la variable n'est jamais publié, et le job de publication le contrôle de nouveau.
- Quiconque peut modifier les variables du dépôt peut supprimer la variable : la signature s'arrête et l'APK repasse en clé de débogage (le résumé le montre). Elle ne peut pas faire signer avec une autre clé sans connaître ses secrets.
- L'APK de recette reste **débogable** (accessible par `adb` si le débogage USB est actif) : le re-signer ne change pas cela. Comptes fictifs seulement, débogage USB coupé sur les téléphones de test (ADR 0087, « Ce qui reste ouvert »).
