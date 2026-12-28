# Recette : enrôler un téléphone de test, pas à pas

- Issue : #641 (L1-OPS-02a), point « Reste à faire avant le premier essai, 1 ». Décisions : ADR 0087 (écran de mise en service, clé de signature stable), ADR 0040 (un client Keycloak par appareil, enrôlement par le technicien d'ABI)
- Gestes : le technicien d'ABI. Préparation : agent `devops` (`infra/scripts/enroler-tablette.sh`, son essai `infra/scripts/tester-enroler-tablette.sh`, procédure « Reprise » de `infra/recette/README.md`)
- Durée : une heure environ (estimation, non mesurée)
- Lecteur : une personne qui sait ouvrir un Terminal et recopier une commande. Remplacer seulement ce qui est entre `<` et `>`.

> **Cette fiche n'est utilisable qu'avec un APK chauffeur de recette qui porte l'écran de mise en service.** L'écran est écrit (app chauffeur, `mobile/chauffeur/lib/features/commissioning/`) et la compilation de recette l'active (`mobile.yml`, job `apk-recette`), mais l'APK n'est compilé que sur un push vers `main` : tant que la pull request de #641 n'est pas fusionnée et que l'APK publié n'en est pas issu, rien de ce qui suit ne peut être essayé. Le choix de la copie de la clé (et non d'un code QR) est fait : choix A du product owner titulaire, 16 décembre 2026. Les libellés ci-dessous sont ceux de l'app (`mobile/chauffeur/lib/l10n/app_fr.arb`, clés `commissioning*`) ; l'écran n'a jamais été vu sur un téléphone.

Aucun mot de passe, clé ni adresse IP dans cette fiche. `<ADRESSE>` est l'adresse IPv4 du serveur de recette, reçue hors dépôt ; `prenom` est votre compte d'administration sur le serveur (comme dans `recette-deploiement.md`). **Ne publiez dans l'issue ni l'IMEI du téléphone, ni l'adresse du serveur, ni le secret.**

## Les règles à ne jamais adoucir

1. **L'identifiant passé au script vient de la fiche du back-office, jamais du message qui porte la clé.** `creer` **remplace la clé d'un client actif qui existe déjà** : se tromper d'identifiant écrase la clé d'un autre téléphone, qui ne pourra plus se connecter.
2. **L'empreinte ne protège que LUE SUR L'ÉCRAN du téléphone** et comparée en entier (64 caractères) à celle calculée sur le fichier reçu, **avant** `creer`. Une empreinte reçue avec la clé ne prouve rien. Le script ne compare pas l'empreinte.
3. **Aucune réactivation n'existe.** Un client désactivé n'est pas recréé par `creer`. Nouvel essai, même sur le même téléphone : nouvelle fiche, nouvel identifiant, nouvelle mise en service.
4. **Compte chauffeur FICTIF seulement, débogage USB coupé.** L'APK de recette reste débogable par `adb`.
5. **L'essai se limite à la connexion** (ADR 0087, « Prise de service »). Ni service, ni course, ni position (#612).
6. **Le compte `fidju-reprise` administre tout Keycloak, sans double facteur.** Il se supprime dès la fin de l'étape 10, **et aussi en cas d'échec ou d'abandon après l'étape 8**. Dans les deux cas : `unset SECRET_KC` dans le Terminal, et effacement de l'entrée du gestionnaire de mots de passe.

## Avancement

- [ ] 1. Préalables vérifiés
- [ ] 2. Fiche du téléphone créée au back-office
- [ ] 3. APK installé, débogage USB coupé
- [ ] 4. Mise en service faite sur le téléphone
- [ ] 5. Clé publique reçue dans `cle.pem`
- [ ] 6. Empreinte comparée en entier, sur l'écran du téléphone
- [ ] 7. Identifiant recopié depuis la fiche
- [ ] 8. Compte temporaire créé, tunnel ouvert, compte fictif créé
- [ ] 9. `controler` (client introuvable), puis `creer`
- [ ] 10. `controler` avec la clé, puis compte temporaire supprimé
- [ ] 11. Essai de connexion avec le compte fictif
- [ ] 12. Fin d'essai : client désactivé, fiche révoquée, compte fictif fermé, tunnel fermé, téléphone nettoyé

## 1. Préalables

- **L'écran de mise en service est livré** (encadré de tête), et **la clé de signature stable est en service** (`recette-signature-apk-chauffeur.md`) : sinon chaque mise à jour oblige à désinstaller l'app, ce qui efface la clé du téléphone et l'identifiant.
- **Un téléphone Android de test, pas un téléphone de flotte.** L'app a le même identifiant d'application que la production (`sn.fidju.chauffeur`).
- **Le compte `testeur` de la page des APK** et son mot de passe, transmis séparément (`infra/docs/diffusion-apk-recette.md`).
- **Un compte du back-office** autorisé à ajouter et à révoquer une tablette (gestionnaire de flotte ou administrateur ; le droit d'ajout n'est pas vérifié).
- **Votre compte nominatif de la console d'administration** (royaume `master`, avec son double facteur : étape 7 de `recette-deploiement.md`), et votre compte `prenom` sur le serveur.
- **Sur votre ordinateur** : le dépôt cloné, et `curl`, `jq`, `openssl`, `python3` (`jq --version` ; sur Mac, `brew install jq`). Le script n'a pas été essayé sur Mac.
- **Un gestionnaire de mots de passe.**

## 2. Créer la fiche au back-office

1. Menu **Véhicules et tablettes**, section **Tablettes**, **Ajouter une tablette**. Saisir l'IMEI (15 chiffres, étiquette ou Réglages, À propos) et les autres champs. Ne pas associer ce téléphone à un tricycle en service. Enregistrer.
2. Rouvrir la fiche (**Modifier** sur sa ligne) : le volet affiche **Identifiant du téléphone**, de la forme `fidju-tablette-<UUID>` (exemple : `fidju-tablette-00000000-0000-4000-8000-00000000de01`), et **Copier l'identifiant**. Il n'est pas modifiable ni secret. Gardez la fiche ouverte pour l'étape 7.

## 3. Installer l'APK

Sur le téléphone, ouvrir `https://recette.fidju.sn/apk/`, se connecter avec `testeur`, télécharger l'app **chauffeur**, vérifier que son empreinte SHA-256 est celle de la page, installer (autoriser les sources inconnues pour ce navigateur). **Couper le débogage USB** (Réglages, Options pour les développeurs ; chemin variable selon la marque).

## 4. Mise en service sur le téléphone

Libellés de l'app :

1. Au premier lancement, l'écran « Mise en service du téléphone de test » s'ouvre (pastille « Recette »).
2. Y coller l'identifiant de la fiche : toucher « Coller l'identifiant » (champ « Identifiant de la fiche », forme attendue `fidju-tablette-xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx`). Pour l'amener sur le téléphone, envoyez-le-vous par message, puis copiez-le : **ce message ne sert qu'à cette saisie, jamais à l'étape 9**.
3. Toucher « Valider l'identifiant » : l'app contrôle le format et crée la clé. Si elle affiche « Format refusé », rien n'est enregistré : recopier l'identifiant depuis la fiche (minuscules, préfixe `fidju-tablette-`). Si elle affiche « La clé n'a pas pu être créée », rien n'est verrouillé : réessayer. **Une fois la clé créée, l'identifiant ne peut plus être changé sur ce téléphone** : relisez-le avant.
4. L'écran « Clé du téléphone » (« Clé créée », « Identifiant verrouillé ») montre l'identifiant, l'« Empreinte de la clé publique » (8 groupes de 8 caractères) et la « Clé publique ». Il dit : « Tant que ce téléphone n'est pas enrôlé, aucun chauffeur ne peut se connecter. » **Laissez-le ouvert** pour l'étape 6. Aux lancements suivants, il se rouvre par la porte « Identifiant et clé » de l'écran de connexion.

## 5. Récupérer la clé publique dans `cle.pem`

Sur l'écran « Clé du téléphone », toucher « Copier la clé publique » (message « Clé publique copiée. ») : l'app met **la clé publique seule**, au format PEM, dans le presse-papiers du téléphone. L'amener sur l'ordinateur (message à soi-même, courriel à soi-même), sans y joindre l'empreinte ni l'identifiant, puis l'enregistrer en `cle.pem`, hors du dépôt, en texte brut. Le fichier fait quatre lignes : `-----BEGIN PUBLIC KEY-----`, une ligne de 64 caractères, une de 60, `-----END PUBLIC KEY-----`.

```sh
mkdir -p ~/fidju-enrolement && cd ~/fidju-enrolement
# enregistrer le texte de la clé en cle.pem (s'il est dans le presse-papiers du Mac : pbpaste > cle.pem)
openssl pkey -pubin -in cle.pem -noout -text
```

Attendu : `Public-Key: (256 bit)`, `ASN1 OID: prime256v1`, `NIST CURVE: P-256`. Sinon, refaire depuis le téléphone. TextEdit doit être en texte brut.

## 6. Comparer l'empreinte, en entier

```sh
openssl pkey -pubin -in cle.pem -outform DER | sha256sum | cut -c1-64 | fold -w8 | paste -d' ' - -
```

Sur Mac, si `sha256sum` manque, le remplacer par `shasum -a 256`. Résultat : quatre lignes de deux groupes de 8 (exemple, clé fabriquée pour cette fiche, sans rapport avec un vrai téléphone) :

```
071aa33e 729c87c0
c09653f3 745571f9
3abf312c 6ebc0664
2f523299 bdc9c2a1
```

Comparez **les 8 groupes** avec ceux de **l'écran du téléphone** (« Empreinte de la clé publique », que l'app invite à comparer « avant de lancer le script »). Une seule différence, même d'un caractère : **pas de `creer`** ; `rm ~/fidju-enrolement/cle.pem`, refaire l'étape 5 ; si l'écart persiste, le canal n'est pas sûr : arrêter et prévenir `devops`. Une empreinte reçue avec la clé ne compte pas.

## 7. Recopier l'identifiant depuis la fiche

Sur la fiche (étape 2), **Copier l'identifiant** ; vérifiez qu'il est identique à celui, verrouillé, de l'écran du téléphone (l'écran met en gras la partie que le script lit, l'UUID ; le script accepte aussi l'identifiant complet). Puis, dans le Terminal, entre apostrophes :

```sh
ID='<identifiant copié depuis la fiche du back-office>'
echo "$ID"
```

`echo` doit afficher `fidju-tablette-<UUID>` sur une seule ligne. Le script accepte aussi l'UUID seul, et refuse avant tout appel réseau (code 2) un préfixe doublé ou seul, une valeur vide, une majuscule, un espace, un retour à la ligne.

## 8. Compte temporaire, tunnel, compte fictif

**Prévenir les autres utilisateurs de la recette** : l'étape 1 de la procédure ci-dessous arrête Keycloak, donc toutes les connexions de la recette (back-office compris) sont coupées jusqu'à son redémarrage.

**Compte de service.** Suivre la procédure **« Reprise si le réglage du royaume `master` s'arrête à mi-chemin »** de `infra/recette/README.md`, **étapes 1 et 2 seulement** (elle se rejoue en CI). Un seul changement : le script se lance depuis votre ordinateur (`jq` n'est pas installé sur le serveur et `infra/scripts/` n'y est pas envoyé), vous devez donc connaître le secret. **Faites-le générer par le gestionnaire de mots de passe**, 32 caractères ou plus, lettres et chiffres, **propre à cet essai, jamais réutilisé**. Dans la session du serveur, remplacer la ligne `KC_REPRISE_SECRET="$(openssl rand -hex 32)"; export KC_REPRISE_SECRET` par :

```sh
printf 'Secret du compte de service : '; read -rs KC_REPRISE_SECRET; echo; export KC_REPRISE_SECRET
```

puis coller le secret (rien ne s'affiche). Après l'étape 2 : `unset KC_REPRISE_SECRET`, `exit`. Cette variante n'a pas été rejouée.

**Tunnel**, dans une fenêtre du Terminal laissée ouverte jusqu'à la fin de l'étape 12 :

```sh
ssh -L 8180:127.0.0.1:8180 prenom@<ADRESSE>
```

**Seconde fenêtre**, dans le dépôt, secret saisi une fois, sans écho ni historique :

```sh
cd <dossier du dépôt FIDJU>
printf 'Secret du compte de service : '; read -rs SECRET_KC; echo
printf '%s' "$SECRET_KC" | infra/scripts/enroler-tablette.sh controler-tous http://localhost:8180/auth fidju-reprise
```

Attendu : un `[ok]` « tous les clients fidju-tablette-* … ». Sinon, « Si ça échoue ».

**Compte chauffeur fictif**, par la console (le back-office de recette ne le permet pas : son fournisseur d'administration Keycloak est factice en mémoire). Navigateur : http://localhost:8180/auth/admin/, compte nominatif et double facteur, puis, comme à l'étape 1 de `recette-compte-backoffice.md` : royaume **fidju** (pas `master`), **Users**, **Add user**, matricule et nom **manifestement fictifs**, ni courriel ni téléphone ; **Credentials**, **Set password** : 12 caractères au moins, propre à ce compte, **Temporary** sur **Off** ; **Role mapping**, **Assign role**, **Realm roles** : `DRIVER` **seul**. Notez le matricule et le mot de passe dans le gestionnaire.

## 9. `controler` (introuvable), puis `creer`

Avant tout `creer`, le client ne doit pas exister :

```sh
printf '%s' "$SECRET_KC" | infra/scripts/enroler-tablette.sh controler "$ID" http://localhost:8180/auth fidju-reprise
```

Attendu : « client fidju-tablette-<UUID> introuvable », code 1. **S'il existe déjà, arrêtez-vous** : `creer` écraserait sa clé (voir la ligne « clé remplacée » du tableau pour le seul cas permis). Sinon :

```sh
printf '%s' "$SECRET_KC" | infra/scripts/enroler-tablette.sh creer "$ID" --cle-publique ~/fidju-enrolement/cle.pem http://localhost:8180/auth fidju-reprise
```

Attendu : « Client fidju-tablette-<UUID> créé … », des `[ok]` dont « la clé inscrite est celle de la clé publique donnée », puis « conforme ». Le nom du client doit être celui de la fiche, **sans `fidju-tablette-` répété**.

## 10. `controler` avec la clé, puis suppression du compte temporaire

```sh
printf '%s' "$SECRET_KC" | infra/scripts/enroler-tablette.sh controler "$ID" --cle-publique ~/fidju-enrolement/cle.pem http://localhost:8180/auth fidju-reprise
```

Attendu : uniquement des `[ok]`, « conforme ». Un `[ÉCHEC]` : ne pas faire l'essai (tableau).

**Tout de suite après, quel que soit le résultat** : console, royaume **master**, **Clients**, `fidju-reprise`, **Action**, **Delete** ; puis dans le Terminal `unset SECRET_KC`, et effacer l'entrée du gestionnaire. Le tunnel reste ouvert (console de l'étape 12).

## 11. Essai de connexion avec le compte fictif

Sur le téléphone, « Aller à la connexion » (aux démarrages suivants : porte « Identifiant et clé »), puis matricule et mot de passe du compte fictif.

- **Réussi** : Keycloak accepte le compte et l'app quitte la page de connexion sans message d'échec. L'écran d'arrivée n'est pas défini : notez ce que vous voyez dans l'issue.
- **Échec** : « La connexion n'a pas abouti. Réessayez dans un instant, ou appelez le gestionnaire de flotte. », ou une page d'erreur de Keycloak : tableau.

Pas d'ouverture de service.

## 12. Fin d'essai

Avec votre compte nominatif, par la console (tunnel ouvert ; rien à lancer par script, le compte temporaire n'existe plus) :

1. **Back-office** : **Révoquer** la fiche, puis **Révoquer définitivement** (définitif ; le cœur refuse alors les connexions de cette tablette).
2. **Désactiver le client**, équivalent de l'action `desactiver` : royaume **fidju**, **Clients**, le client exact `fidju-tablette-<UUID>`, **Enabled** sur **Off**, **Save** ; rouvrir la fiche du client pour constater **Enabled : Off**. Les jetons d'accès déjà émis vivent jusqu'à 5 minutes (`accessTokenLifespan` 300 dans le fichier du royaume de recette ; valeur effective sur le serveur non vérifiée).
3. **Contre-épreuve**, compte fictif encore actif : sur le téléphone, rouvrir la connexion. Keycloak doit afficher une erreur **sans proposer la page de connexion**. Si la page de connexion s'affiche, le client n'est pas désactivé : refaire le point 2.
4. **Compte fictif** : **Users**, le compte, onglet **Sessions**, fermer ses sessions ; puis **Delete**, ou **Enabled** sur **Off** si un autre essai est prévu.
5. Se déconnecter de la console, puis fermer le tunnel : `exit` dans sa fenêtre.
6. **Téléphone** : désinstaller l'app (efface la clé et l'identifiant ; comportement d'Android non vérifié ici). Supprimer `~/fidju-enrolement/cle.pem`.

## Si ça échoue

Si vous abandonnez après l'étape 8 : supprimer `fidju-reprise` (étape 10), `unset SECRET_KC`, effacer l'entrée du gestionnaire. Puis faire l'étape 12 : désactiver le client s'il a été créé, révoquer la fiche, fermer le compte fictif.

| Ce que vous voyez | Cause probable | Que faire |
| --- | --- | --- |
| « identifiant de tablette vide », « incomplet », « invalide », « préfixe répété » | `ID` vide, coupé, collé deux fois, espace ou retour à la ligne. Rien n'est parti au serveur | Refaire l'étape 7 |
| `curl: (7) Failed to connect`, puis « jeton du compte de service … refusé » | Tunnel fermé | Rouvrir la fenêtre du tunnel |
| « jeton du compte de service … refusé » seul | Secret mal saisi, compte absent ou supprimé | Retaper le secret. Sinon, reprendre l'étape 8 avec un nouveau secret. Dans tous les cas, supprimer le compte à la fin |
| « clé publique illisible », « n'est pas une clé EC P-256 », « inattendue » | `cle.pem` absent, abîmé, texte enrichi | Étapes 5 et 6 |
| « introuvable » à `controler` avec la clé | `creer` n'a pas eu lieu, ou mauvais identifiant | Reprendre l'identifiant sur la fiche. Jamais de `creer` avec un autre identifiant « pour voir » |
| « révoqué : remise en service non décidée » | Client déjà désactivé | Nouvelle fiche (étape 2) |
| `[ÉCHEC]` à `controler` ou à la fin de `creer`, y compris sur un autre client `fidju-tablette-*` | Réglage en écart | Pas d'essai. Noter la ligne dans l'issue, prévenir `devops`, ne rien corriger à la main. Supprimer le compte temporaire |
| Connexion refusée sur le téléphone | Client non créé, clé différente (échec de l'échange du code), compte fictif absent ou faux, réseau | `controler` de nouveau (compte temporaire à recréer, étape 8). L'app peut ne pas distinguer ces cas (non vérifié) |
| L'app annonce que la clé est remplacée | Le Keystore a recréé une clé ; le client Keycloak a l'ancienne | Même identifiant **seulement** si le téléphone est resté en votre main et que la cause est comprise : refaire **les étapes 5 à 10 en entier, empreinte comprise** (donc recréer le compte temporaire). Sinon : désactiver le client, révoquer la fiche, nouvelle fiche |
| Téléphone perdu ou volé | Risque d'usage de sa clé | **Révoquer** la fiche au back-office aussitôt, puis, par la console avec votre compte nominatif, désactiver le client et le compte fictif (étape 12, points 2 et 4), **sans repasser par l'étape 8**. Supprimer `fidju-reprise` s'il existe |

Ne collez dans l'issue ni le secret, ni l'historique du Terminal, ni une capture qui les montre.

## Ce qui n'est pas vérifié

- **L'écran de mise en service n'a jamais tourné sur un téléphone** : libellés relus dans `app_fr.arb`, pas à l'écran. L'APK de recette qui le porte n'est compilé que sur `main` (job `apk-recette`, non essayé avant fusion). Aucune étape n'a été jouée sur un téléphone ni sur le serveur de recette.
- **Adresse de retour de l'APK** : `sn.fidju.chauffeur:/retour`, la valeur par défaut de `--adresse-retour` du script, donc celle que le client reçoit. Si l'option est changée au `creer`, l'APK ne correspond plus.
- **Le script n'a tourné que contre un faux serveur d'administration** (`tester-enroler-tablette.sh`) ; contre un vrai Keycloak, seule la CI le rejoue (`essayer-connexion-chauffeur.sh`, forme préfixée pour le réenrôlement et la désactivation). Docker n'était pas disponible pour le préparer.
- **La saisie du secret par `read -rs`** (étape 8) diffère de la procédure « Reprise » et n'a pas été rejouée.
- **La désactivation par la console** (étape 12, point 2) est l'équivalent de `desactiver` d'après le code du script (`enabled = false`) ; les libellés exacts de la console ne sont pas relus ici.
- **Compte fictif** : la création au back-office est possible dans le code (`StaffUserController.createUser`, rôle `DRIVER`), mais en recette le fournisseur `keycloak-admin` est factice en mémoire (`application-recette.yml`) : un compte ainsi créé ne pourrait pas se connecter. Pas d'essai de la création par la console pour un `DRIVER`.
- **Mac** : `pbpaste`, `shasum`, `brew`, bash 3.2 et LibreSSL face au script ; Windows non couvert.
- **Après une connexion réussie**, et l'erreur 400 de Keycloak dans l'app (maquette, point D) ; **droit d'ajout d'une tablette** selon le rôle ; **mise à jour et désinstallation** (ADR 0087, « À vérifier sur un téléphone », agent `qa`).
- **Positions** : aucune envoyée ; avant de brancher le suivi en recette, option A de C34 (`infra/recette/README.md`) ou décision écrite du titulaire.
