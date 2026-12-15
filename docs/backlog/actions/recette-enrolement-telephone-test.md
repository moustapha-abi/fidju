# Recette : enrôler un téléphone de test, pas à pas

- Issue : #641 (L1-OPS-02a), point « Reste à faire avant le premier essai, 1 ». Décisions : ADR 0087 (écran de mise en service, clé de signature stable), ADR 0040 (un client Keycloak par appareil, clé du téléphone, enrôlement par le technicien d'ABI)
- Gestes : le technicien d'ABI
- Préparation : agent `devops` (script `infra/scripts/enroler-tablette.sh`, son essai `infra/scripts/tester-enroler-tablette.sh`, procédure « Reprise » de `infra/recette/README.md`)
- Durée : une heure environ (estimation, non mesurée)
- Lecteur : une personne qui sait ouvrir un Terminal et recopier une commande, sans être à l'aise en ligne de commande. Chaque commande se recopie telle quelle, en remplaçant seulement ce qui est entre `<` et `>`.

> **Cette fiche n'est pas utilisable avant la livraison de l'écran de mise en service dans l'APK de recette.** L'écran n'est pas encore dans l'app chauffeur : sa maquette est en revue (#662, proposition 61 de `docs/design/README.md`), et le choix de la façon dont la clé quitte le téléphone (copie ou code QR) est encore ouvert. Les étapes 3 à 5 décrivent donc l'écran d'après la maquette, sans trancher ce choix. Ne rien essayer avant que l'issue #641 dise que l'écran est livré.

Cette fiche ne contient ni mot de passe, ni clé, ni adresse IP, ni donnée personnelle. `<ADRESSE>` est l'adresse IPv4 du serveur de recette, reçue hors dépôt ; `prenom` est votre compte d'administration nominatif sur le serveur (comme dans `recette-deploiement.md`).

## Les cinq règles à ne jamais adoucir

1. **L'identifiant passé au script vient de la fiche du back-office, jamais du message qui porte la clé.** `creer` **remplace la clé d'un client actif qui existe déjà** : se tromper d'identifiant écrase la clé d'un autre téléphone, qui ne pourra plus se connecter. Avant `creer`, recopiez toujours l'identifiant depuis la fiche, à l'étape 7.
2. **L'empreinte ne protège que si elle est lue SUR L'ÉCRAN du téléphone** et comparée en entier (les 64 caractères) à celle que vous calculez sur le fichier reçu, **avant** `creer`. Une empreinte envoyée avec la clé ne prouve rien : celui qui peut remplacer la clé peut remplacer l'empreinte. Le script ne compare pas l'empreinte à votre place.
3. **Aucune réactivation n'existe.** Une fois le client désactivé, `creer` refuse de le recréer. Un nouvel essai, même sur le même téléphone, demande une nouvelle fiche au back-office, un nouvel identifiant et une nouvelle mise en service.
4. **Compte chauffeur FICTIF seulement, débogage USB coupé.** L'APK de recette reste débogable par `adb` : jamais de vrai matricule, jamais de vraie donnée sur ce téléphone.
5. **L'essai se limite à la connexion** (ADR 0087, « Prise de service »). Pas d'ouverture de service, pas de course, pas de position : la file locale et la base chiffrée ne sont pas branchées dans l'app (#612).

Le secret du compte de service temporaire (étape 8) ne s'écrit jamais dans une commande, ni dans un message, ni dans un fichier : il se saisit au clavier, sans écho, et se garde dans votre gestionnaire de mots de passe le temps de l'essai seulement.

## Avancement

- [ ] 1. Préalables vérifiés
- [ ] 2. Fiche du téléphone créée au back-office
- [ ] 3. APK installé, débogage USB coupé
- [ ] 4. Mise en service faite sur le téléphone
- [ ] 5. Clé publique reçue dans `cle.pem`
- [ ] 6. Empreinte comparée en entier, sur l'écran du téléphone
- [ ] 7. Identifiant recopié depuis la fiche
- [ ] 8. Tunnel ouvert, compte de service temporaire créé
- [ ] 9. `creer` réussi
- [ ] 10. `controler` avec la clé réussi
- [ ] 11. Essai de connexion avec le compte fictif
- [ ] 12. Fin d'essai : client désactivé, compte temporaire supprimé, fiche révoquée, téléphone nettoyé

## 1. Préalables

- **L'écran de mise en service est livré** dans l'APK de recette (voir l'encadré de tête).
- **La clé de signature stable est en service** (`recette-signature-apk-chauffeur.md`) : la page `https://recette.fidju.sn/apk/` affiche une version signée. Sinon l'app change de clé de signature à chaque version, et chaque mise à jour oblige à désinstaller l'app, ce qui efface la clé du téléphone et l'identifiant : l'enrôlement est à refaire.
- **Le téléphone** : un téléphone Android de test, **pas un téléphone de flotte en service**. L'app a le même identifiant d'application que la version de production (`sn.fidju.chauffeur`) : ne l'installez pas sur un téléphone qui recevra la version de production.
- **Le compte de la page des APK** : compte `testeur` et son mot de passe, transmis séparément (`infra/docs/diffusion-apk-recette.md`).
- **Un compte du back-office** autorisé à ajouter et à révoquer une tablette (gestionnaire de flotte ou administrateur ; le droit d'ajout n'est pas vérifié ici).
- **Un accès au serveur de recette** : votre compte nominatif `prenom`, déjà utilisé pour la fiche de déploiement.
- **Un compte chauffeur fictif** dans le royaume `fidju` de la recette (matricule et mot de passe de test). Sa création n'est pas décrite ici : ni le back-office ni le cœur ne créent de compte chauffeur à ce jour (recherche faite dans le code). À demander à l'agent `devops` ou au product owner avant de commencer.
- **Sur votre ordinateur** : le dépôt FIDJU cloné, et les outils `curl`, `jq`, `openssl` et `python3`. Dans le Terminal : `jq --version`. Si la commande est inconnue, sur Mac : `brew install jq` (Homebrew requis). Le script a été essayé sur Linux ; son fonctionnement sur le Mac n'est pas vérifié (voir « Ce qui n'est pas vérifié »).
- **Un gestionnaire de mots de passe** pour le secret temporaire de l'étape 8.

## 2. Créer la fiche du téléphone au back-office

1. Ouvrir le back-office, menu **Véhicules et tablettes**, section **Tablettes**, bouton **Ajouter une tablette**.
2. Saisir l'IMEI du téléphone (15 chiffres, sur l'étiquette ou dans Réglages, À propos) et les autres champs du formulaire. N'associez pas ce téléphone à un tricycle en service. Enregistrer : le message « Tablette … enregistrée » s'affiche.
3. Rouvrir la fiche : sur la ligne de la tablette, action **Modifier**. Le volet affiche **Identifiant du téléphone**, de la forme `fidju-tablette-` suivi d'un UUID (par exemple `fidju-tablette-00000000-0000-4000-8000-00000000de01`, valeur d'exemple), et un bouton **Copier l'identifiant** (« Identifiant copié dans le presse-papiers. »). Il ne peut pas être modifié.
4. Gardez cette fiche ouverte : vous y reviendrez pour l'étape 7. L'identifiant n'est pas un secret.

## 3. Installer l'APK

1. Sur le téléphone, ouvrir `https://recette.fidju.sn/apk/` dans le navigateur, se connecter avec le compte `testeur`.
2. Télécharger l'app **chauffeur** et vérifier que l'empreinte SHA-256 du fichier est celle que la page affiche. Installer ; Android demande d'autoriser les sources inconnues pour ce navigateur.
3. **Couper le débogage USB** : Réglages, Options pour les développeurs, Débogage USB désactivé (le chemin exact varie selon la marque). Si le menu « Options pour les développeurs » n'est pas visible, le débogage est normalement coupé.

## 4. Mise en service sur le téléphone

Description d'après la maquette (proposition 61), **libellés à valider quand l'écran sera livré** :

1. Au premier lancement, l'écran de mise en service s'ouvre, avec la pastille jaune « RECETTE ».
2. Y coller l'identifiant de la fiche (bouton « Coller l'identifiant », ou collage du clavier). Pour qu'il arrive sur le téléphone, envoyez-le-vous par un message à vous-même, puis copiez-le : **ce message ne sert qu'à la saisie sur le téléphone, jamais à l'étape 9**.
3. « Valider l'identifiant ». L'app contrôle le format (`fidju-tablette-` suivi de l'UUID en minuscules, rien d'autre) et prépare la clé. Une fois la clé créée, **l'identifiant ne peut plus être changé sur ce téléphone** : relisez-le avant de valider.
4. L'écran « Clé créée » montre trois cartes : l'identifiant (verrouillé), l'empreinte (64 caractères en 8 groupes de 8) et la clé publique. **Laissez cet écran ouvert** : vous en avez besoin à l'étape 6.

## 5. Récupérer la clé publique dans `cle.pem`

La façon dont la clé sort du téléphone n'est pas encore décidée (#662, choix 1 : copie ou code QR). Quelle que soit la façon retenue, le but est le même : un fichier **`cle.pem`** sur votre ordinateur, qui contient le texte de la clé publique, en quatre lignes :

```
-----BEGIN PUBLIC KEY-----
<ligne de 64 caractères>
<ligne de 60 caractères>
-----END PUBLIC KEY-----
```

Marche à suivre commune :

1. Créer un dossier de travail, **hors du dépôt**, et s'y placer :

   ```sh
   mkdir -p ~/fidju-enrolement && cd ~/fidju-enrolement
   ```

2. Obtenir le texte de la clé publique par la façon que l'écran propose, et l'enregistrer en `cle.pem` en **texte brut** (pas de format enrichi : TextEdit sur Mac doit être mis en « Format, Convertir au format texte »). Si le texte est dans le presse-papiers du Mac, `pbpaste > cle.pem` le fait.
3. Vérifier le fichier :

   ```sh
   openssl pkey -pubin -in cle.pem -noout -text
   ```

   Attendu : `Public-Key: (256 bit)`, puis plus bas `ASN1 OID: prime256v1` et `NIST CURVE: P-256`. Un message d'erreur, ou une autre courbe, signifie que le fichier est abîmé ou que ce n'est pas la bonne clé : recommencer l'étape 2 depuis le téléphone.

La clé publique n'est pas un secret. Mais elle peut être **remplacée en route** (message, presse-papiers) : c'est le rôle de l'étape suivante.

## 6. Comparer l'empreinte, en entier

L'empreinte est le SHA-256 des octets DER de la clé : 64 caractères hexadécimaux. Calculez-la sur le fichier reçu :

```sh
openssl pkey -pubin -in cle.pem -outform DER | sha256sum | cut -c1-64 | fold -w8 | paste -d' ' - -
```

Sur Mac, si `sha256sum` n'existe pas, remplacer `sha256sum` par `shasum -a 256` :

```sh
openssl pkey -pubin -in cle.pem -outform DER | shasum -a 256 | cut -c1-64 | fold -w8 | paste -d' ' - -
```

Résultat : **quatre lignes de deux groupes de 8 caractères**, par exemple (clé d'essai fabriquée pour cette fiche, sans rapport avec un vrai téléphone) :

```
071aa33e 729c87c0
c09653f3 745571f9
3abf312c 6ebc0664
2f523299 bdc9c2a1
```

Comparez maintenant, **groupe par groupe, les 8 groupes**, avec ceux de **l'écran du téléphone** (« Clé créée »). Pas seulement le début et la fin.

- **Identiques** : continuer.
- **Une seule différence, même d'un caractère** : **ne lancez pas `creer`**. Supprimez `cle.pem` (`rm ~/fidju-enrolement/cle.pem`), refaites l'étape 5 depuis le téléphone. Si l'écart persiste, considérez que le canal par lequel la clé voyage n'est pas sûr, arrêtez l'essai et prévenez l'agent `devops`.
- **Une empreinte reçue avec la clé** (dans le même message ou le même fichier) **ne compte pas** : seule celle de l'écran du téléphone fait foi.

Les groupes écrits ici sont ceux d'un exemple : ne comparez jamais avec cette fiche.

## 7. Recopier l'identifiant depuis la fiche

Retournez à la fiche du back-office (étape 2, point 3), cliquez **Copier l'identifiant**. Vérifiez qu'il est identique à celui affiché, verrouillé, sur l'écran du téléphone (contrôle de bon sens, non exigé par l'ADR). Puis, dans le Terminal, collez-le **entre apostrophes** dans une variable :

```sh
ID='<identifiant copié depuis la fiche du back-office>'
echo "$ID"
```

`echo` doit afficher exactement `fidju-tablette-<UUID>`, sur une seule ligne. Le script accepte aussi l'UUID seul ; il refuse, avant tout appel au serveur et avec le code 2, un préfixe doublé, un préfixe seul, une valeur vide, une majuscule, un espace ou un retour à la ligne. Ne tapez jamais l'identifiant de mémoire et ne le prenez jamais dans le message qui a porté la clé.

## 8. Tunnel SSH et compte de service temporaire

Les réglages de Keycloak ne se font qu'avec un compte de service d'administration temporaire. Suivre la procédure **« Reprise si le réglage du royaume `master` s'arrête à mi-chemin »** de `infra/recette/README.md`, **étapes 1 et 2 seulement** (créer le compte `fidju-reprise` en arrêtant Keycloak, puis le redémarrer et attendre qu'il soit prêt). Ne faites ni l'étape 3 ni l'étape 4 : elles règlent le royaume `master`, ce qui n'est pas l'objet ici. Cette procédure est longue et ne se recopie pas ici ; elle se rejoue en CI à chaque pull request qui touche `infra/` (étapes 1 et 2).

Ce qui change par rapport à elle, **un seul point** :

- la procédure tire le secret au hasard sur le serveur (`KC_REPRISE_SECRET="$(openssl rand -hex 32)"`) et ne l'affiche jamais. Ici, le script doit être lancé depuis **votre ordinateur** (`jq` n'est pas installé par la préparation du serveur, et `infra/scripts/` n'y est pas envoyé) : il faut donc que vous connaissiez le secret. Générez-le dans votre gestionnaire de mots de passe (32 caractères ou plus, lettres et chiffres seulement), puis, dans la session du serveur, **remplacez** la ligne `KC_REPRISE_SECRET="$(openssl rand -hex 32)"; export KC_REPRISE_SECRET` par :

  ```sh
  printf 'Secret du compte de service : '; read -rs KC_REPRISE_SECRET; echo; export KC_REPRISE_SECRET
  ```

  puis collez le secret (rien ne s'affiche) et validez. Le reste des étapes 1 et 2 est inchangé. Une fois le compte créé, saisissez `unset KC_REPRISE_SECRET` puis `exit`.

Cette variante n'est pas celle de la procédure : elle n'a pas été rejouée (voir « Ce qui n'est pas vérifié »).

Ensuite, **sur votre ordinateur**, dans une fenêtre du Terminal que vous **laissez ouverte** pendant tout l'essai, le tunnel :

```sh
ssh -L 8180:127.0.0.1:8180 prenom@<ADRESSE>
```

Dans une **seconde fenêtre**, placez-vous dans le dépôt, puis saisissez le secret une fois pour toute la session, sans écho :

```sh
cd <dossier du dépôt FIDJU>
printf 'Secret du compte de service : '; read -rs SECRET_KC; echo
```

Premier contrôle (lecture seule), qui vérifie à la fois le tunnel et le secret :

```sh
printf '%s' "$SECRET_KC" | infra/scripts/enroler-tablette.sh controler-tous http://localhost:8180/auth fidju-reprise
```

Attendu : une ligne `[ok]` « tous les clients fidju-tablette-* du royaume fidju … ». Sinon, voir « Si ça échoue ». Le secret ne figure ni dans la commande ni dans l'historique du Terminal : l'historique ne garde que le texte `"$SECRET_KC"`.

## 9. `creer`

```sh
printf '%s' "$SECRET_KC" | infra/scripts/enroler-tablette.sh creer "$ID" --cle-publique ~/fidju-enrolement/cle.pem http://localhost:8180/auth fidju-reprise
```

Attendu : « Client fidju-tablette-<UUID> créé ou remis à l'état voulu (royaume fidju). », une série de lignes `[ok]` dont « la clé inscrite est celle de la clé publique donnée », puis « Client fidju-tablette-<UUID> conforme. ». Le nom du client dans ces lignes doit être, caractère pour caractère, l'identifiant de la fiche, **sans `fidju-tablette-` répété**.

Rappel : `creer` est rejouable, et chaque rejeu **remplace la clé** du client actif. Ne le relancez qu'avec le même identifiant, la même clé, et une empreinte comparée.

## 10. `controler` avec la clé

Relecture indépendante, avec le même fichier :

```sh
printf '%s' "$SECRET_KC" | infra/scripts/enroler-tablette.sh controler "$ID" --cle-publique ~/fidju-enrolement/cle.pem http://localhost:8180/auth fidju-reprise
```

Attendu : uniquement des lignes `[ok]`, puis « Client fidju-tablette-<UUID> conforme. ». Une ligne `[ÉCHEC]` ou un code de sortie non nul : ne pas faire l'essai, voir « Si ça échoue ».

## 11. Essai de connexion avec le compte fictif

Sur le téléphone, depuis l'écran « Clé créée », « Aller à la connexion » (ou, aux démarrages suivants, la porte « Identifiant et clé » puis la connexion de recette). Saisir le matricule et le mot de passe du **compte fictif**.

- **Réussi** : la page de Keycloak accepte le compte et l'app quitte la page de connexion sans message d'échec. L'écran d'arrivée n'est pas défini à ce jour (non vérifié) : notez ce que vous voyez dans l'issue #641.
- **Échec** : le message de l'app est « La connexion n'a pas abouti. Réessayez dans un instant, ou appelez le gestionnaire de flotte. », ou une page d'erreur de Keycloak. Voir « Si ça échoue ». Ne rien contourner.

N'allez pas plus loin que la connexion : pas d'ouverture de service.

## 12. Fin d'essai

Dans cet ordre.

1. **Désactiver le client** (révocation, ADR 0040 point 9) :

   ```sh
   printf '%s' "$SECRET_KC" | infra/scripts/enroler-tablette.sh desactiver "$ID" http://localhost:8180/auth fidju-reprise
   ```

   Attendu : `[ok] client fidju-tablette-<UUID> désactivé : plus aucun jeton ni renouvellement`. Les jetons d'accès déjà émis restent valables jusqu'à leur expiration (5 minutes en développement ; la valeur de la recette n'est pas vérifiée ici). Contre-épreuve : relancer la commande de l'étape 10 doit maintenant afficher `[ÉCHEC] client activé` et sortir en erreur.
2. **Effacer le secret** de la session : `unset SECRET_KC`, puis fermer le Terminal du tunnel (Ctrl+C), et supprimer l'entrée du secret dans le gestionnaire de mots de passe.
3. **Supprimer le compte de service temporaire**, comme la fin de la procédure « Reprise » : tunnel rouvert (`ssh -L 8180:127.0.0.1:8180 prenom@<ADRESSE>`), puis `http://localhost:8180/auth/admin/` avec votre compte nominatif, royaume **master**, **Clients**, `fidju-reprise`, menu **Action**, **Delete**. Tant qu'il existe, la console affiche un bandeau de compte temporaire et le secret reste valable.
4. **Révoquer la fiche au back-office** : ligne de la tablette, **Révoquer**, puis **Révoquer définitivement**. La révocation est définitive et le serveur FIDJU refuse alors toutes les connexions de cette tablette. Elle complète la désactivation du client Keycloak, elle ne la remplace pas : seul le script coupe les jetons de Keycloak.
5. **Sur le téléphone** : désinstaller l'app chauffeur (cela efface la clé de l'appareil et l'identifiant ; comportement d'Android, non vérifié ici, ADR 0087), supprimer le compte de test s'il est sur le téléphone, et supprimer `~/fidju-enrolement/cle.pem`.

Un nouvel essai repart de l'étape 2 : nouvelle fiche, nouvel identifiant, nouvelle mise en service.

## Si ça échoue

| Ce que vous voyez | Cause probable | Que faire |
| --- | --- | --- |
| « identifiant de tablette vide », « incomplet », « invalide » ou « le préfixe fidju-tablette- est répété » | La variable `ID` est vide, coupée, collée deux fois, avec un espace ou un retour à la ligne. Rien n'a été envoyé au serveur | Refaire l'étape 7 : copier de nouveau depuis la fiche, `echo "$ID"` |
| `curl: (7) Failed to connect` puis « jeton du compte de service fidju-reprise refusé » | Le tunnel n'est pas ouvert | Rouvrir la première fenêtre (`ssh -L …`), puis relancer |
| « jeton du compte de service fidju-reprise refusé » seul | Secret mal saisi, ou compte `fidju-reprise` absent ou supprimé | Retaper le secret (`read -rs SECRET_KC`). Si cela échoue encore, refaire l'étape 8 avec un nouveau secret. Au besoin, prévenir `devops` |
| « clé publique illisible » | Le fichier `cle.pem` n'existe pas ou est vide | Vérifier le chemin et l'étape 5 |
| « la clé publique n'est pas une clé EC P-256 » ou « clé publique inattendue » | Fichier abîmé, texte enrichi, ou autre clé | Refaire l'étape 5 (texte brut), puis l'étape 6 |
| « client fidju-tablette-… introuvable » (avec `controler` ou `desactiver`) | Mauvais identifiant, ou `creer` n'a pas eu lieu | Reprendre l'identifiant sur la fiche. **Ne lancez pas `creer` avec un autre identifiant pour « voir »** : il pourrait écraser la clé d'un autre téléphone |
| « client … révoqué : remise en service non décidée » | Le client a été désactivé : aucune réactivation n'existe | Nouvel essai = nouvelle fiche, nouvel identifiant, nouvelle mise en service (étape 2) |
| `[ÉCHEC]` à `controler` ou à la fin de `creer`, y compris sur un autre client `fidju-tablette-*` | Un réglage du client est en écart, ou un client voisin est en écart | Ne pas faire l'essai. Noter la ligne `[ÉCHEC]` dans l'issue #641 et prévenir `devops`. Ne rien corriger à la main dans la console |
| Connexion refusée sur le téléphone | Client non créé, clé différente de celle du téléphone (échec de l'échange du code), compte fictif absent ou faux, ou pas de réseau | Refaire `controler` (étape 10). Vérifier le compte fictif. Selon la maquette, l'app peut ne pas distinguer ces cas (non vérifié) |
| L'app annonce que la clé a été remplacée | Le Keystore a perdu la clé et en a recréé une : le client Keycloak a l'ancienne | Refaire les étapes 5 et 6 avec la nouvelle clé, puis `creer` avec le même identifiant. Cas non vérifié |
| Téléphone perdu ou volé pendant l'essai | Risque d'usage de sa clé | Immédiatement : **Révoquer** la fiche au back-office (étape 12, point 4), puis étapes 8 et 12 pour désactiver le client |

Dans tous les cas : ne collez dans l'issue ni le secret, ni le contenu de l'historique, ni une capture qui montre le secret.

## Ce qui n'est pas vérifié

- **L'écran de mise en service n'existe pas encore dans l'app.** Les libellés (« Coller l'identifiant », « Valider l'identifiant », « Clé créée », « Identifiant et clé », empreinte en 8 groupes de 8) viennent de la maquette en revue (#662), dont les textes sont « à valider ». Le choix copie ou code QR est ouvert. Aucune étape de cette fiche n'a été jouée sur un téléphone.
- **Le script a été essayé contre un faux serveur d'administration local** (`infra/scripts/tester-enroler-tablette.sh`, qui prouve que `fidju-tablette-<UUID>` et `<UUID>` visent le même client et que les formes douteuses sont refusées avant tout appel). Contre un vrai Keycloak, seule la CI le rejoue (`essayer-connexion-chauffeur.sh`, avec la forme préfixée pour le réenrôlement et la désactivation). Les commandes de cette fiche n'ont pas été jouées sur le serveur de recette.
- **La variante de saisie du secret de l'étape 8** (`read -rs` à la place du tirage au hasard sur le serveur) n'est pas celle de la procédure « Reprise » et n'a pas été rejouée. Raison : le script se lance depuis votre ordinateur et doit connaître le secret.
- **Le Mac** : `pbpaste`, `shasum -a 256`, `brew install jq`, le bash de macOS (version 3.2) et l'`openssl` de macOS (LibreSSL) face au script ne sont pas vérifiés. Windows n'est pas couvert.
- **La création du compte chauffeur fictif** : aucune procédure écrite.
- **Ce que l'app affiche après une connexion réussie**, et le comportement de l'app quand Keycloak répond une erreur 400 (maquette, point D).
- **Le droit d'ajouter une tablette** selon le rôle du back-office, et la durée des jetons d'accès en recette.
- **Mise à jour et désinstallation** (ADR 0087, « À vérifier sur un téléphone ») : une mise à jour signée par la même clé garde-t-elle la clé de l'appareil et l'identifiant, et la désinstallation les efface-t-elle ? À confirmer par l'agent `qa`.
- **Les positions** : aucune n'est envoyée aujourd'hui ; avant de brancher le suivi en recette, il faut l'option A de C34 (`infra/recette/README.md`) ou une décision écrite du titulaire.
