# Recette : mise en ligne automatique sur recette.fidju.sn, gestes du product owner

- Issue : #74 (suite de l'action L0-H6, #15)
- Gestes : Moustapha, product owner titulaire, depuis son Mac
- Préparation : agent `devops` (pile `infra/recette/`, workflow `.github/workflows/recette.yml`, script `infra/scripts/preparer-deploiement.sh`)
- Durée : environ 45 minutes la première fois, dont 15 à 25 minutes d'attente du premier déploiement

Cette fiche ne contient ni secret, ni mot de passe, ni adresse IP. Dans les commandes :

- `<ADRESSE>` est l'adresse IPv4 du serveur de recette, reçue hors dépôt ;
- `prenom` est votre compte d'administration nominatif sur le serveur, créé par `preparer-serveur.sh` (PR #73).

**Règle d'or.** Trois éléments ne doivent jamais être collés ailleurs qu'à l'endroit indiqué : ni dans une issue, ni dans une pull request, ni dans un message, ni dans une conversation avec un assistant. Ce sont la clé privée de déploiement, l'adresse du serveur et les mots de passe générés sur le serveur.

## Avancement

- [ ] 1. Clé de déploiement créée sur le Mac
- [ ] 2. Compte `deploy`, commande imposée, dossier de la pile et secrets applicatifs installés sur le serveur
- [ ] 3. Empreinte de la clé du serveur relevée et vérifiée ; clé de déploiement essayée
- [ ] 4. Trois secrets saisis dans l'environnement `recette`, aucun secret `RECETTE_*` au niveau du dépôt, capture jointe à l'issue #74
- [ ] 5. Premier déploiement lancé et réussi
- [ ] 6. https://recette.fidju.sn vérifié
- [ ] 7. Administration Keycloak : compte nominatif avec double facteur, compte d'amorçage supprimé, capture des réglages du royaume `master` jointe à l'issue #74
- [ ] 8. Clé privée de déploiement effacée du Mac
- [ ] 9. Deux mots de passe des rôles du cœur créés sur le serveur, **avant** la fusion de la pull request de l'issue #85 (section « Rôles du cœur dans la base » ci-dessous)

Les trois secrets de déploiement vivent **uniquement dans l'environnement GitHub `recette`**. Il est déjà créé : le compte est en GitHub Pro, et l'environnement n'accepte que la branche `main`, par une règle explicite (réglage « Selected branches and tags », une seule règle de branche `main`, depuis le 26 octobre 2026 ; remarque R46 de la revue de conformité de la PR #75). La clé de déploiement donne la main sur le serveur de recette : elle ne va jamais dans les secrets du dépôt, que tout workflow d'une branche pourrait lire (revue de conformité de la PR #75, C33).

## 1. Créer la clé de déploiement (Mac)

Une clé SSH dédiée au déploiement, utilisée par GitHub seul. Elle n'a **pas de phrase de passe**, car le workflow s'en sert sans personne devant l'écran. Elle ne sert à rien d'autre : ce n'est pas votre clé personnelle.

1. Ouvrir l'application **Terminal** (Finder, Applications, Utilitaires, Terminal).
2. Coller cette commande, puis Entrée :

   ```sh
   ssh-keygen -t ed25519 -N "" -C "fidju-deploiement-recette" -f ~/.ssh/fidju_deploiement_recette
   ```

3. Deux fichiers sont créés dans le dossier caché `~/.ssh` :
   - `fidju_deploiement_recette` : la **clé privée**. Elle n'ira que dans GitHub, à l'étape 4 ;
   - `fidju_deploiement_recette.pub` : la **clé publique**. Elle ira sur le serveur, à l'étape 2.
4. Noter l'empreinte de la clé publique, pour la comparer à l'étape 2 :

   ```sh
   ssh-keygen -lf ~/.ssh/fidju_deploiement_recette.pub
   ```

   La ligne affichée commence par `256 SHA256:` et finit par `(ED25519)`.

## 2. Installer la clé et préparer le serveur

Le script `infra/scripts/preparer-deploiement.sh` fait tout, en une fois :

- il crée le compte `deploy`, sans mot de passe et sans sudo, membre du seul groupe `docker` ;
- il y installe la clé publique avec une **commande imposée** : le serveur n'accepte de cette clé que deux opérations, recevoir une version de la pile et la mettre en ligne. Tout autre usage direct est refusé (terminal, transfert de fichiers, commande libre), et chaque appel est inscrit au journal du serveur. S'y ajoute l'option `restrict` : ni terminal, ni redirection de ports. **Limite** : la commande imposée limite le protocole et journalise chaque appel, mais le porteur de la clé choisit ce qui est déployé, donc il a la main sur le serveur, avec les droits root (voir « Risque accepté » ci-dessous) ;
- il crée le dossier de la pile `/opt/fidju` ;
- il génère sur le serveur les mots de passe de la base (dont ceux des deux rôles du cœur, depuis l'issue #85) et de Keycloak, dans `/opt/fidju/secrets`. Ils ne sont jamais affichés et ne passent ni par le dépôt, ni par GitHub, ni par une conversation.

1. Dans le Terminal, aller dans le dossier du dépôt FIDJU cloné sur le Mac et le mettre à jour (adapter le chemin) :

   ```sh
   cd ~/Documents/fidju
   git switch main
   git pull
   ```

2. Envoyer les deux scripts et la clé **publique** sur le serveur :

   ```sh
   scp infra/scripts/preparer-deploiement.sh infra/scripts/fidju-deploiement.sh ~/.ssh/fidju_deploiement_recette.pub prenom@<ADRESSE>:
   ```

3. Se connecter au serveur, puis lancer le script :

   ```sh
   ssh prenom@<ADRESSE>
   sudo env FIDJU_DEPLOY_PUBKEY_FILE=fidju_deploiement_recette.pub bash preparer-deploiement.sh
   ```

4. Lire la fin de l'affichage :
   - chaque ligne de contrôle doit commencer par `[ok]` ;
   - l'**empreinte de la clé de déploiement** doit être la même qu'à l'étape 1.4 ;
   - **l'empreinte de la clé d'hôte du serveur** (ligne `256 SHA256:… (ED25519)`) est à garder sous les yeux pour l'étape 3.
5. Effacer les trois fichiers copiés, puis quitter le serveur :

   ```sh
   rm preparer-deploiement.sh fidju-deploiement.sh fidju_deploiement_recette.pub
   exit
   ```

Le script peut être relancé sans risque : il ne change que ce qui manque, et ne remplace jamais un mot de passe existant. Contrôle seul : `sudo bash preparer-deploiement.sh --verifier`.

**Risque accepté.** Décision du product owner titulaire, 26 octobre 2026 (option B de la réserve C34) : le risque suivant est accepté pour la recette seulement.

> « Une clé de déploiement volée donne la main, avec les droits root, sur le serveur de recette, y compris sur la base Keycloak et les secrets de /opt/fidju/secrets. »

La commande imposée est gardée pour son journal et son protocole étroit. Une origine vérifiée sur le serveur (option A), ou une solution équivalente, devient obligatoire **avant la production**, et **avant que la recette reçoive des données réelles** : essais sur le terrain avec la tablette et les positions d'un vrai chauffeur, ou comptes de testeurs extérieurs. Détail : `docs/conformite/revue-pr-75-deploiement-recette.md`, section « Second passage » ; `infra/recette/README.md`, « Risque accepté pour la recette ».

## 3. Relever l'empreinte du serveur, essayer la clé (Mac)

GitHub doit reconnaître le serveur : sans cette empreinte, le workflow refuse de s'y connecter. Il ne peut donc pas être détourné vers une autre machine.

1. Relever la clé du serveur dans un fichier :

   ```sh
   ssh-keyscan -t ed25519 <ADRESSE> > ~/fidju_recette_known_hosts
   ```

2. Afficher son empreinte :

   ```sh
   ssh-keygen -lf ~/fidju_recette_known_hosts
   ```

   Elle doit être **identique** à l'empreinte de la clé d'hôte affichée par le script à l'étape 2.4. Si elle diffère : s'arrêter, ne rien saisir dans GitHub, et prévenir l'agent `devops` par l'issue #74, sans y coller d'adresse.

3. Essayer la clé de déploiement en demandant une opération qui n'existe pas :

   ```sh
   ssh -i ~/.ssh/fidju_deploiement_recette -o IdentitiesOnly=yes deploy@<ADRESSE> essai
   ```

   Réponse attendue : `fidju-deploiement : opération inconnue ou arguments en trop : essai. Opérations acceptées : recevoir, deployer <compte>.` Ce refus prouve deux choses : la clé est acceptée par le serveur, et la commande imposée est en place (toute demande hors des deux opérations est refusée). Il ne prouve pas que la clé est inoffensive : elle déploie ce que son porteur lui envoie, donc elle donne la main sur le serveur (voir « Risque accepté » à l'étape 2). `Permission denied (publickey)` signifie au contraire que la clé n'est pas installée (refaire l'étape 2).

## 4. Saisir les secrets dans l'environnement GitHub `recette`

Sur https://github.com/moustapha-abi/fidju (les menus de GitHub sont en anglais).

1. Onglet **Settings** du dépôt, puis dans la colonne de gauche **Environments**, puis **recette**.
2. Vérifier **Deployment branches and tags** : **Selected branches and tags**, avec une seule règle, la branche `main`. Ne pas changer ce réglage, ni ajouter de règle.
3. **Environment secrets**, **Add environment secret**, une fois par secret ci-dessous : saisir **Name** et **Value**, puis **Add secret**.

| Name | Value | Comment la copier sans l'afficher |
| --- | --- | --- |
| `RECETTE_HOST` | l'adresse IPv4 du serveur, la même qu'aux étapes 2 et 3 | la taper |
| `RECETTE_SSH_KEY` | le contenu complet de la clé **privée**, de `-----BEGIN OPENSSH PRIVATE KEY-----` à `-----END OPENSSH PRIVATE KEY-----` inclus | `pbcopy < ~/.ssh/fidju_deploiement_recette`, puis Cmd+V dans le champ |
| `RECETTE_KNOWN_HOSTS` | la ligne du fichier relevé à l'étape 3 (adresse, `ssh-ed25519`, clé) | `pbcopy < ~/fidju_recette_known_hosts`, puis Cmd+V |

`pbcopy` met le contenu du fichier dans le presse-papiers sans l'afficher à l'écran. Après la saisie, copier n'importe quel autre texte pour vider le presse-papiers.

Une fois enregistré, un secret n'est plus lisible, même par vous : GitHub ne permet que de le remplacer.

Puis effacer le fichier d'empreinte, qui ne sert plus : `rm ~/fidju_recette_known_hosts`.

Deux contrôles, à faire avant le premier déploiement :

1. **Aucun secret `RECETTE_*` au niveau du dépôt.** **Settings**, **Secrets and variables**, **Actions**, onglet **Secrets**, section **Repository secrets** : aucun nom ne commence par `RECETTE_`. S'il y en a un, le supprimer (icône de corbeille). Les trois secrets ne doivent exister que dans **Environment secrets** de `recette`.
2. **Capture de l'environnement, jointe à l'issue #74.** Sur la page **Environments**, **recette** : une capture d'écran (Cmd+Maj+4 sur Mac) qui montre le réglage **Selected branches and tags**, la règle de branche `main` et les noms des trois secrets `RECETTE_HOST`, `RECETTE_SSH_KEY` et `RECETTE_KNOWN_HOSTS`. GitHub n'affiche jamais les valeurs : la capture n'en contient aucune. La glisser dans un commentaire de l'issue #74, avec la phrase « Secrets de la recette saisis dans l'environnement recette ; aucun secret RECETTE_* au niveau du dépôt. »

## 5. Lancer le premier déploiement

Condition : la pull request de l'issue #74 est fusionnée dans `main`.

1. Onglet **Actions** du dépôt, puis dans la colonne de gauche le workflow **Recette**.
2. Bouton **Run workflow** à droite. Laisser **Use workflow from : Branch: main**, puis le bouton vert **Run workflow**.
3. Cliquer sur l'exécution qui apparaît. Deux étapes :
   - **Images du cœur et du back-office** : environ 5 minutes ;
   - **Déploiement sur le serveur de recette** : 10 à 20 minutes la première fois, le temps de télécharger l'extrait OpenStreetMap et de préparer les itinéraires ; 2 à 4 minutes ensuite.
4. Réussite : les deux étapes sont cochées en vert, et la dernière section, « Contrôler le site public », se termine par `Tous les contrôles sont passés.`

En cas d'échec, ne rien relancer dans l'immédiat. Indiquer dans l'issue #74 le nom de l'étape en rouge, sans copier les journaux.

## 6. Vérifier https://recette.fidju.sn

Dans le navigateur :

| Adresse | Résultat attendu |
| --- | --- |
| https://recette.fidju.sn | Le back-office FIDJU (menu latéral, pages « À venir »), un cadenas dans la barre d'adresse, sans avertissement |
| https://recette.fidju.sn/actuator/health | `{"status":"UP"}` |
| https://recette.fidju.sn/auth/realms/fidju/.well-known/openid-configuration | Un texte qui commence par `{"issuer":"https://recette.fidju.sn/auth/realms/fidju"` |
| https://recette.fidju.sn/auth/admin/ | Page vide, erreur 404. C'est voulu : la console d'administration n'est pas publique |

Le back-office n'a pas encore d'écran de connexion. Les comptes et la connexion arrivent avec les stories du lot 1.

## 7. Administration de Keycloak : compte nominatif et double facteur

À faire après le premier déploiement. Keycloak a été créé avec un compte d'administration d'amorçage, `amorce`, dont le mot de passe a été généré sur le serveur à l'étape 2. Ce compte se remplace par un compte nominatif, protégé par un double facteur.

La console n'est joignable que par le tunnel, à l'adresse http://localhost:8180/auth/admin/. Au premier démarrage, Keycloak a réglé le royaume `master` (revue de conformité de la PR #75, C38) :

- **double facteur exigé par le flux de connexion, pour tout compte**, y compris `amorce`. Un compte sans application d'authentification doit en enrôler une à sa première connexion. Il n'y a rien à cocher compte par compte, et un compte qui retire son code doit en enrôler un nouveau à la connexion suivante. La connexion directe par mot de passe (outil `kcadm`, client `admin-cli`) exige aussi le code ;
- **blocage temporaire après 5 échecs** de connexion, de plus en plus long ;
- **adresse du tunnel** pour la connexion et le retour à la console.

Ces réglages sont enregistrés dans la base. Ils restent valables après la suppression du compte `amorce` (point 8). La CI vérifie, à chaque pull request qui touche `infra/`, que le script produit ces réglages sur une pile neuve. Sur le serveur, ils sont posés une fois, au premier démarrage, puis constatés par la capture du point 9 (revue de conformité de la PR #75, R44) ; ensuite, seul le déploiement contrôle encore l'adresse du tunnel.

Il faut une application d'authentification sur le téléphone (par exemple FreeOTP, Google Authenticator ou Microsoft Authenticator).

1. Ouvrir un tunnel SSH vers la console. La commande ne rend pas la main tant que le tunnel est ouvert ; laisser cette fenêtre du Terminal ouverte :

   ```sh
   ssh -L 8180:127.0.0.1:8180 prenom@<ADRESSE>
   ```

2. Dans cette même session, afficher le mot de passe d'amorçage. Le garder à l'écran le temps de la connexion, sans le copier ailleurs :

   ```sh
   sudo cat /opt/fidju/secrets/keycloak_admin_password; echo
   ```

3. Dans le navigateur du Mac : http://localhost:8180/auth/admin/. Se connecter avec `amorce` et ce mot de passe. Keycloak demande aussitôt d'enrôler une application d'authentification : scanner le code QR avec le téléphone, saisir le code à 6 chiffres affiché, puis **Submit**. Cet enrôlement ne sert que le temps de créer le compte nominatif.
4. Royaume **master** (menu en haut à gauche), **Users**, **Add user** : nom d'utilisateur nominatif (par exemple `moustapha`), puis **Create**. Aucune action requise à cocher : le double facteur est imposé par le flux.
5. Onglet **Credentials** du nouveau compte, **Set password** : choisir un mot de passe, **Temporary** sur Off, puis **Save**.
6. Onglet **Role mapping**, **Assign role** : filtrer sur les rôles de royaume et choisir `admin`, puis **Assign**.
7. Se déconnecter (menu en haut à droite). Se reconnecter avec le compte nominatif : Keycloak demande d'enrôler l'application d'authentification (code QR, puis code à 6 chiffres). Les connexions suivantes demanderont le mot de passe, puis le code du téléphone.
8. Connecté avec le compte nominatif : **Users**, compte `amorce`, menu **Action**, **Delete**. Dans l'application du téléphone, supprimer l'entrée de `amorce`.
9. **Capture des réglages du royaume `master`**, toujours connecté avec le compte nominatif, royaume **master** sélectionné. Ces pages n'affichent aucun secret. Trois captures d'écran (Cmd+Maj+4) :
   - **Authentication**, onglet **Flows** : la colonne **Used by** montre `fidju-navigateur-otp` lié au flux navigateur (« Browser flow ») et `fidju-direct-otp` lié au flux direct (« Direct grant flow ») ;
   - **Realm settings**, onglet **Security defenses**, sous-onglet **Brute force detection** : la détection de force brute est active, **Brute Force Mode** sur « Lockout temporarily » (blocage temporaire, et non définitif) ;
   - **Realm settings**, onglet **Login** : **User registration** et **Forgot password** sont sur Off. Ce sont les réglages par défaut du royaume `master` : aucun contrôle automatique ne les vérifie, d'où la capture.

   Si l'un de ces réglages diffère, ne rien changer et prévenir l'agent `devops` par l'issue #74. Sinon, glisser les trois captures dans un commentaire de l'issue #74, avec la phrase « Royaume master de la recette : flux OTP liés, détection de force brute active, inscription et mot de passe oublié fermés ; capture faite avec le compte nominatif, compte amorce supprimé. »
10. Fermer le tunnel : dans sa fenêtre du Terminal, taper `exit`.

Le mot de passe d'amorçage reste dans `/opt/fidju/secrets` : il ne sert plus, puisque le compte est supprimé.

Après 5 mots de passe ou codes erronés, le compte est bloqué quelques minutes (blocage progressif, 15 minutes au plus) : attendre, puis réessayer.

## 8. Effacer la clé privée de déploiement du Mac

Une fois le premier déploiement réussi, la clé privée n'a plus besoin d'être sur le Mac : elle est dans GitHub.

```sh
rm ~/.ssh/fidju_deploiement_recette ~/.ssh/fidju_deploiement_recette.pub
```

## 9. Rôles du cœur dans la base : deux mots de passe à créer AVANT la fusion

Issue #85 (story L1-FLT-01, partie 1). La pull request de cette issue donne au cœur deux rôles PostgreSQL : `fidju_migration` pour les migrations de la base, `fidju_app` pour le fonctionnement courant (remarque R16 de la revue de conformité, issue #53). Leurs mots de passe sont deux nouveaux fichiers du dossier des secrets du serveur, à créer **avant de fusionner cette pull request**.

**Une fusion sans ces deux fichiers fait échouer le déploiement de la recette** : le déploiement s'arrête dès les contrôles, sur `secret manquant : /opt/fidju/secrets/fidju_db_migration_password` (ou `…/fidju_db_app_password`), et la recette reste sur la version précédente.

Les mots de passe sont générés sur le serveur, au hasard (256 bits), et ne sont jamais affichés. Ils ne passent ni par le dépôt, ni par GitHub, ni par une conversation. Durée : 5 minutes.

1. Se connecter au serveur avec le compte d'administration :

   ```sh
   ssh prenom@<ADRESSE>
   ```

2. Coller ce bloc tel quel, puis Entrée. Il crée chaque fichier absent et garde un fichier déjà présent ; il peut être relancé sans risque :

   ```sh
   for s in fidju_db_migration_password fidju_db_app_password; do
     if sudo test -s "/opt/fidju/secrets/$s"; then
       echo "$s : déjà présent, gardé"
     else
       openssl rand -hex 32 | tr -d '\n' | sudo install -m 0444 -o deploy -g deploy /dev/stdin "/opt/fidju/secrets/$s" && echo "$s : créé"
     fi
   done
   ```

   Chaque fichier appartient au compte `deploy`, avec les droits `0444` : lisible par les conteneurs qui le reçoivent, et caché aux autres comptes du serveur par le dossier `/opt/fidju/secrets` (droits `0700`, propriété de `deploy`). Ce sont les mêmes réglages que pour les mots de passe déjà présents.

3. Contrôler, sans afficher les valeurs :

   ```sh
   sudo ls -l /opt/fidju/secrets
   ```

   Attendu : cinq fichiers, dont `fidju_db_app_password` et `fidju_db_migration_password`, chacun en `-r--r--r--`, propriétaire `deploy deploy`, taille `64`.

4. Quitter le serveur : `exit`.
5. Écrire dans l'issue #85 : « Secrets fidju_db_migration_password et fidju_db_app_password créés sur le serveur de recette. » Sans copier l'affichage de l'étape 3 ni aucune valeur. L'agent `product-owner` peut alors fusionner la pull request.

Après la fusion, le déploiement automatique crée les deux rôles dans la base existante, puis redémarre le cœur. Aucun autre geste.

Cette pull request modifie aussi `infra/scripts/preparer-deploiement.sh`, pour qu'un serveur neuf reçoive ces deux fichiers. Son seul effet sur le serveur existant, créer ces deux fichiers, est couvert par les étapes 1 à 5 ci-dessus : l'exception de la règle « Suspendre avant la fusion » (ci-dessous) s'applique, sans suspension du workflow. Relancer le script plus tard ne change rien : il garde les fichiers présents.

## Déploiements suivants : automatiques après chaque fusion sur `main`

Décision du product owner titulaire, 26 octobre 2026 (issue #74) : depuis la fusion de la pull request qui l'introduit, la recette se met à jour **seule après chaque fusion sur `main`**. Aucun geste n'est demandé.

- **Ce qui déclenche un déploiement** : une fusion qui change le code du cœur (`backend/src/`, `backend/pom.xml`, `backend/mvnw`, `backend/.mvn/`), le back-office (`backoffice/`), la pile de recette (`infra/recette/`), les scripts OSRM (`infra/osrm/`) ou le workflow lui-même (`.github/workflows/recette.yml`). Une fusion de documentation seule (`docs/`, fichiers `README.md`), de tests seuls (`backend/src/test/`, fichiers `*.spec.ts` du back-office), des apps mobiles ou des autres workflows ne redéploie pas. La liste exacte, et pourquoi, est en tête de `.github/workflows/recette.yml`.
- **Très grosse fusion** (plus de 300 fichiers modifiés) : GitHub ne lit que les 300 premiers fichiers pour appliquer le filtre, et peut donc ne pas lancer de déploiement. La recette reste alors sur la version précédente, sans le signaler. Après une telle fusion, vérifier dans l'onglet **Actions** qu'une exécution **Recette** a démarré ; sinon, la lancer à la main (ci-dessous).
- **Un déploiement à la fois.** Une fusion arrivée pendant un déploiement attend la fin de celui-ci : un déploiement en cours n'est jamais interrompu. Si plusieurs fusions arrivent pendant ce temps, seule la plus récente est déployée ensuite, car elle contient les précédentes ; les autres exécutions apparaissent comme annulées (**Cancelled**) dans l'onglet **Actions**. C'est normal.
- **Coupure de service** : la recette est indisponible une à deux minutes à chaque déploiement, le temps du démarrage de Keycloak. Prévenir les testeurs si une fusion tombe pendant une séance de recette.
- **Suivi** : onglet **Actions**, workflow **Recette**. En cas d'échec, GitHub envoie par défaut un courriel à la personne dont la fusion a lancé l'exécution. Comme pour le premier déploiement : ne rien relancer dans l'immédiat, indiquer dans l'issue #74 (ou l'issue de la pull request fusionnée) le nom de l'étape en rouge, sans copier les journaux. Si l'échec survient après la bascule (étape « Mettre en ligne », santé d'un service), l'agent `devops` peut demander le retour à la version précédente (`infra/recette/README.md`, « Revenir à la version précédente »).
- **Ne jamais relancer une ancienne exécution** (boutons **Re-run all jobs** ou **Re-run failed jobs** d'une exécution déjà terminée). Une relance rejoue le commit de **cette** exécution, avec ses images : si un déploiement plus récent a réussi entre-temps, la relance ramène la recette en arrière, sans le signaler. Pour redéployer, toujours lancer une nouvelle exécution : **Run workflow**, branche `main` (ci-dessous), qui prend le dernier état de `main`.

**Lancement manuel, toujours possible** : comme à l'étape 5 (onglet **Actions**, **Recette**, **Run workflow**, branche `main`). Il sert à redéployer sans fusion : après une suspension, après une réinstallation de la commande imposée (ci-dessous), ou pour reprendre l'état de `main` après un retour à la version précédente fait à la main. Un lancement depuis une autre branche que `main` ne fait rien.

**Changement de la commande imposée** (`infra/scripts/fidju-deploiement.sh`) : elle est installée sur le serveur par l'étape 2, jamais par le workflow. Une pull request qui la change ne redéploie donc rien seule. Après sa fusion, la réinstaller comme à l'étape 2, sans la clé publique (la clé en place est gardée) : mettre à jour le dépôt sur le Mac (2.1), `scp infra/scripts/preparer-deploiement.sh infra/scripts/fidju-deploiement.sh prenom@<ADRESSE>:`, puis sur le serveur `sudo bash preparer-deploiement.sh`, contrôler les lignes `[ok]` et effacer les deux fichiers copiés. Lancer ensuite le workflow à la main.

**Suspendre avant la fusion** toute pull request qui change la commande imposée (`infra/scripts/fidju-deploiement.sh`) ou `infra/scripts/preparer-deploiement.sh` **et**, en même temps, un chemin du filtre (n'importe lequel : `.github/workflows/recette.yml`, `infra/recette/`, `infra/osrm/`, `backend/`, `backoffice/`), sauf si le seul effet serveur attendu est couvert par une étape manuelle de cette fiche, faite et confirmée dans l'issue avant la fusion (cas de l'étape 9). Sinon, la fusion lance le déploiement automatique alors que le serveur a encore l'ancienne commande imposée. Le nouveau `recette.yml` ou le nouveau `deployer.sh` peut s'appuyer sur ce qui vient de changer côté serveur. Le déploiement s'arrête alors sur un refus (`fidju-deploiement : … Opérations acceptées : …`) ou échoue au milieu. L'ordre est donc :

1. désactiver le workflow (« Suspendre ou couper les déploiements », ci-dessous) ;
2. fusionner la pull request ;
3. réinstaller la commande imposée sur le serveur, comme ci-dessus ;
4. réactiver le workflow, puis **Run workflow** sur `main`.

### Suspendre ou couper les déploiements

| Besoin | Geste | Effet | Pour reprendre |
| --- | --- | --- | --- |
| Suspendre les déploiements, par exemple pendant une séance de recette ou une série de fusions | onglet **Actions**, workflow **Recette**, menu **…** en haut à droite, **Disable workflow** | plus aucune exécution, ni automatique ni manuelle ; les fusions faites pendant la suspension ne sont pas rattrapées seules | même menu, **Enable workflow**, puis **Run workflow** sur `main` pour déployer l'état actuel |
| Couper tout déploiement immédiatement, depuis le serveur (soupçon sur la clé, incident) | session d'administration sur le serveur : `sudo usermod --expiredate 1 deploy` | la clé est refusée : chaque exécution échoue à l'étape « Préparer la nouvelle version », sans rien changer sur le serveur. Les images continuent d'être construites et publiées sur GHCR | `sudo usermod --expiredate '' deploy`, puis **Run workflow** sur `main` |

Aucun de ces deux gestes n'arrête ce qui tourne déjà : une exécution en cours va jusqu'au bout, et une session SSH `deploy` déjà ouverte reste ouverte (l'expiration du compte ne bloque que les nouvelles connexions).

**En cas d'incident ou de soupçon de fuite de la clé**, dans cet ordre :

1. **Annuler l'exécution en cours** : onglet **Actions**, workflow **Recette**, ouvrir l'exécution en cours (ou en attente), bouton **Cancel workflow**. Faire de même pour chaque exécution en attente.
2. **Désactiver le workflow** (**Disable workflow**, tableau ci-dessus).
3. **Couper le compte `deploy`** sur le serveur : `sudo usermod --expiredate 1 deploy`.
4. **Mettre fin à ses processus**, sessions SSH comprises : `sudo pkill -KILL -u deploy` (ou `sudo loginctl terminate-user deploy`). Contrôler avec `pgrep -u deploy` : aucune ligne attendue.
5. **Changer de clé** (ci-dessous) avant toute reprise.

Si l'une de ces coupures a interrompu une bascule (étape « Mettre en ligne » en cours), la pile peut rester à moitié à jour. La réparer par le retour à la version précédente (`infra/recette/README.md`, « Revenir à la version précédente »), puis, une fois la cause traitée, réactiver le workflow et lancer **Run workflow** sur `main`.

Limite : mettre fin aux processus de `deploy` n'arrête pas les conteneurs. Ils sont lancés par le service Docker, pas par le compte `deploy`. En cas de soupçon réel sur la clé, le porteur de la clé a pu lancer n'importe quel conteneur avec les droits root (risque accepté, option B de C34). Prévenir l'agent `devops` : la liste des conteneurs (`docker ps -a`) est comparée à la pile attendue, et le serveur de recette est réinstallé en cas de doute.

## Changer ou retirer la clé de déploiement

- **Changer de clé** (perte, départ d'une personne, soupçon de fuite) : refaire les étapes 1 et 2 avec une nouvelle clé. Le script remplace l'ancienne sur le serveur. Puis remplacer le secret `RECETTE_SSH_KEY` dans GitHub (étape 4, bouton du secret, **Update**).
- **Couper tout déploiement** immédiatement : voir « Suspendre ou couper les déploiements » ci-dessus.

## En cas de problème

| Ce qu'on voit | Cause probable | Que faire |
| --- | --- | --- |
| `Secret RECETTE_… absent` | secret non saisi, ou saisi ailleurs que dans l'environnement `recette` | étape 4 |
| `fidju-deploiement : … Opérations acceptées : recevoir, deployer <compte>.` dans le workflow | commande imposée de la clé : opération refusée | prévenir l'agent `devops` (workflow et commande imposée désaccordés) |
| `Host key verification failed` | empreinte absente ou fausse dans `RECETTE_KNOWN_HOSTS`, ou serveur réinstallé | refaire l'étape 3, puis remplacer le secret |
| `Permission denied (publickey)` | clé privée incomplète dans GitHub, ou clé publique absente du serveur | recopier la clé avec `pbcopy` ; relancer l'étape 2 |
| `secret manquant : /opt/fidju/secrets/…` | étape 2 non faite ou interrompue ; pour `fidju_db_migration_password` ou `fidju_db_app_password`, étape 9 non faite | étape 9 pour ces deux fichiers (puis **Run workflow** sur `main`) ; sinon relancer le script de l'étape 2 |
| Échec de `postgres-roles` après la bascule (étape « Mettre en ligne » en rouge ; `deployer.sh` affiche le journal de `postgres-roles`, sans mot de passe) | rôles du cœur non créés ou non mis à jour : secret vide ou illisible, base indisponible ; le cœur ne démarre pas | ne rien relancer ; indiquer dans l'issue le nom de l'étape en rouge, sans copier les journaux. L'agent `devops` peut demander le retour à la version précédente (`infra/recette/README.md`, « Revenir à la version précédente ») ; une fois la cause traitée, **Run workflow** sur `main` |
| Le site ne répond pas en HTTPS après 5 minutes | certificat non obtenu : enregistrement DNS, ou port 80 fermé | `dig +short recette.fidju.sn` doit renvoyer l'adresse du serveur ; prévenir l'agent `devops` |
| La console d'administration renvoie vers `https://recette.fidju.sn/auth/realms/master` (page 404) | royaume `master` non réglé sur l'adresse du tunnel (réglage interrompu, ou compte `amorce` supprimé trop tôt) | prévenir l'agent `devops` ; le déploiement signale aussi ce cas (étape « Mettre en ligne »). Reprise : `infra/recette/README.md`, « Reprise si le réglage du royaume master s'arrête à mi-chemin » |
| Avertissement de certificat dans le navigateur | certificat encore en cours d'obtention | attendre quelques minutes et recharger |
