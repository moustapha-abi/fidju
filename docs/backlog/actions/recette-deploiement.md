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

- [ ] Décision : où ranger les secrets GitHub (encadré ci-dessous)
- [ ] 1. Clé de déploiement créée sur le Mac
- [ ] 2. Compte `deploy`, dossier de la pile et secrets applicatifs installés sur le serveur
- [ ] 3. Empreinte de la clé du serveur relevée et vérifiée ; clé de déploiement essayée
- [ ] 4. Environnement GitHub `recette` et ses trois secrets
- [ ] 5. Premier déploiement lancé et réussi
- [ ] 6. https://recette.fidju.sn vérifié
- [ ] 7. Administration Keycloak : compte nominatif avec double facteur, compte d'amorçage supprimé
- [ ] 8. Clé privée de déploiement effacée du Mac

## Décision à prendre avant l'étape 4 : offre GitHub

Le dépôt est privé et appartient à un compte personnel. Chez GitHub, les **environnements** d'un dépôt privé, et donc les secrets rangés dans un environnement, demandent l'offre **GitHub Pro** (ou Team pour une organisation). Avec l'offre gratuite, la page « Environments » n'apparaît pas dans les réglages du dépôt.

| | GitHub Pro (recommandé) | Offre gratuite |
| --- | --- | --- |
| Où vont les trois secrets | dans l'environnement `recette` | dans les secrets du dépôt |
| Qui peut s'en servir | seuls les jobs lancés depuis `main` (règle de l'environnement) | tout workflow du dépôt, y compris une pull request venue d'une branche du dépôt qui modifierait un workflow |
| Risque | faible | une branche modifiée pourrait lire la clé de déploiement, qui donne la main sur le serveur de recette |
| Coût | prix affiché par GitHub, à vérifier | aucun |

Recommandation : **GitHub Pro** avant de saisir la clé de déploiement. GitHub Pro rend aussi possible la protection de la branche `main` côté GitHub, que le dépôt n'a pas aujourd'hui. L'abonnement est un geste du titulaire du compte : aucun agent ne le prend.

Si l'offre gratuite est gardée, l'étape 4 indique le chemin des secrets du dépôt. Le workflow fonctionne de la même façon, sans la protection.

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
- il y installe la clé publique, avec l'option `restrict` (ni terminal, ni redirection de ports) ;
- il crée le dossier de la pile `/opt/fidju` ;
- il génère sur le serveur les mots de passe de la base et de Keycloak, dans `/opt/fidju/secrets`. Ils ne sont jamais affichés et ne passent ni par le dépôt, ni par GitHub, ni par une conversation.

1. Dans le Terminal, aller dans le dossier du dépôt FIDJU cloné sur le Mac et le mettre à jour (adapter le chemin) :

   ```sh
   cd ~/Documents/fidju
   git switch main
   git pull
   ```

2. Envoyer le script et la clé **publique** sur le serveur :

   ```sh
   scp infra/scripts/preparer-deploiement.sh ~/.ssh/fidju_deploiement_recette.pub prenom@<ADRESSE>:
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
5. Effacer les deux fichiers copiés, puis quitter le serveur :

   ```sh
   rm preparer-deploiement.sh fidju_deploiement_recette.pub
   exit
   ```

Le script peut être relancé sans risque : il ne change que ce qui manque, et ne remplace jamais un mot de passe existant. Contrôle seul : `sudo bash preparer-deploiement.sh --verifier`.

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

3. Essayer la clé de déploiement. La commande doit afficher un numéro de version de Docker, par exemple `29.0.0` :

   ```sh
   ssh -i ~/.ssh/fidju_deploiement_recette -o IdentitiesOnly=yes deploy@<ADRESSE> docker version --format '{{.Server.Version}}'
   ```

## 4. Créer l'environnement GitHub `recette` et ses secrets

Sur https://github.com/moustapha-abi/fidju (les menus de GitHub sont en anglais).

**Avec GitHub Pro : environnement `recette`.**

1. Onglet **Settings** du dépôt, puis dans la colonne de gauche **Environments**.
2. **New environment**, nom `recette`, puis **Configure environment**.
3. **Deployment branches and tags** : choisir **Selected branches and tags**, puis **Add deployment branch or tag rule**, motif `main`, puis **Add rule**. Seule la branche `main` pourra déployer.
4. **Environment secrets**, **Add environment secret**, une fois par secret ci-dessous : saisir **Name** et **Value**, puis **Add secret**.

**Avec l'offre gratuite : secrets du dépôt.** Onglet **Settings**, puis **Secrets and variables**, puis **Actions**. Onglet **Secrets**, **New repository secret**, une fois par secret ci-dessous, puis **Add secret**.

| Name | Value | Comment la copier sans l'afficher |
| --- | --- | --- |
| `RECETTE_HOST` | l'adresse IPv4 du serveur, la même qu'aux étapes 2 et 3 | la taper |
| `RECETTE_SSH_KEY` | le contenu complet de la clé **privée**, de `-----BEGIN OPENSSH PRIVATE KEY-----` à `-----END OPENSSH PRIVATE KEY-----` inclus | `pbcopy < ~/.ssh/fidju_deploiement_recette`, puis Cmd+V dans le champ |
| `RECETTE_KNOWN_HOSTS` | la ligne du fichier relevé à l'étape 3 (adresse, `ssh-ed25519`, clé) | `pbcopy < ~/fidju_recette_known_hosts`, puis Cmd+V |

`pbcopy` met le contenu du fichier dans le presse-papiers sans l'afficher à l'écran. Après la saisie, copier n'importe quel autre texte pour vider le presse-papiers.

Une fois enregistré, un secret n'est plus lisible, même par vous : GitHub ne permet que de le remplacer.

Puis effacer le fichier d'empreinte, qui ne sert plus : `rm ~/fidju_recette_known_hosts`.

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

La console n'est joignable que par le tunnel, à l'adresse http://localhost:8180/auth/admin/. Au premier démarrage, Keycloak a réglé le royaume `master` sur cette adresse : connexion et retour à la console y passent aussi. Ce réglage reste valable après la suppression du compte `amorce` (point 8).

1. Ouvrir un tunnel SSH vers la console. La commande ne rend pas la main tant que le tunnel est ouvert ; laisser cette fenêtre du Terminal ouverte :

   ```sh
   ssh -L 8180:127.0.0.1:8180 prenom@<ADRESSE>
   ```

2. Dans cette même session, afficher le mot de passe d'amorçage. Le garder à l'écran le temps de la connexion, sans le copier ailleurs :

   ```sh
   sudo cat /opt/fidju/secrets/keycloak_admin_password; echo
   ```

3. Dans le navigateur du Mac : http://localhost:8180/auth/admin/. Se connecter avec `amorce` et ce mot de passe.
4. Royaume **master** (menu en haut à gauche), **Users**, **Add user** : nom d'utilisateur nominatif (par exemple `moustapha`), **Required user actions** : **Configure OTP**, puis **Create**.
5. Onglet **Credentials** du nouveau compte, **Set password** : choisir un mot de passe, **Temporary** sur Off, puis **Save**.
6. Onglet **Role mapping**, **Assign role** : filtrer sur les rôles de royaume et choisir `admin`, puis **Assign**.
7. Se déconnecter (menu en haut à droite), se reconnecter avec le compte nominatif, et enrôler l'application d'authentification du téléphone (code QR).
8. Connecté avec le compte nominatif : **Users**, compte `amorce`, menu **Action**, **Delete**.
9. Fermer le tunnel : dans sa fenêtre du Terminal, taper `exit`.

Le mot de passe d'amorçage reste dans `/opt/fidju/secrets` : il ne sert plus, puisque le compte est supprimé.

## 8. Effacer la clé privée de déploiement du Mac

Une fois le premier déploiement réussi, la clé privée n'a plus besoin d'être sur le Mac : elle est dans GitHub.

```sh
rm ~/.ssh/fidju_deploiement_recette ~/.ssh/fidju_deploiement_recette.pub
```

## Changer ou retirer la clé de déploiement

- **Changer de clé** (perte, départ d'une personne, soupçon de fuite) : refaire les étapes 1 et 2 avec une nouvelle clé. Le script remplace l'ancienne sur le serveur. Puis remplacer le secret `RECETTE_SSH_KEY` dans GitHub (étape 4, bouton du secret, **Update**).
- **Couper tout déploiement** immédiatement, depuis une session d'administration sur le serveur : `sudo usermod --expiredate 1 deploy`. Pour rouvrir : `sudo usermod --expiredate '' deploy`.

## En cas de problème

| Ce qu'on voit | Cause probable | Que faire |
| --- | --- | --- |
| `Secret RECETTE_… absent` | secret non saisi, ou saisi ailleurs que dans l'environnement `recette` | étape 4 |
| `Host key verification failed` | empreinte absente ou fausse dans `RECETTE_KNOWN_HOSTS`, ou serveur réinstallé | refaire l'étape 3, puis remplacer le secret |
| `Permission denied (publickey)` | clé privée incomplète dans GitHub, ou clé publique absente du serveur | recopier la clé avec `pbcopy` ; relancer l'étape 2 |
| `secret manquant : /opt/fidju/secrets/…` | étape 2 non faite ou interrompue | relancer le script de l'étape 2 |
| Le site ne répond pas en HTTPS après 5 minutes | certificat non obtenu : enregistrement DNS, ou port 80 fermé | `dig +short recette.fidju.sn` doit renvoyer l'adresse du serveur ; prévenir l'agent `devops` |
| La console d'administration renvoie vers `https://recette.fidju.sn/auth/realms/master` (page 404) | royaume `master` non réglé sur l'adresse du tunnel (compte `amorce` supprimé avant le premier démarrage) | prévenir l'agent `devops` ; le déploiement signale aussi ce cas (étape « Mettre en ligne ») |
| Avertissement de certificat dans le navigateur | certificat encore en cours d'obtention | attendre quelques minutes et recharger |
