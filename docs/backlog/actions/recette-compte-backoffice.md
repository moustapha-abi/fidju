# Recette : votre compte du back-office, avec double facteur

- Story : L1-ACC-02, partie back-office (décision du product owner du 30 octobre 2026)
- Gestes : Moustapha, product owner titulaire, depuis son Mac
- Préparation : agent `devops` (client `fidju-backoffice` et double facteur réglés par `infra/recette/keycloak/demarrer.sh`, voir `infra/recette/README.md`, « Connexion au back-office »)
- Durée : 10 minutes environ

Cette fiche ne contient ni mot de passe, ni adresse IP, ni donnée personnelle. Comme dans la fiche de déploiement (`recette-deploiement.md`) :

- `<ADRESSE>` est l'adresse IPv4 du serveur de recette, reçue hors dépôt ;
- `prenom` est votre compte d'administration nominatif sur le serveur ;
- `<votre identifiant>`, `<votre prénom>`, `<votre nom>` et `<votre adresse professionnelle>` sont à remplacer par vos propres valeurs, au moment de la saisie dans la console.

Le mot de passe de ce compte du back-office est choisi et saisi par vous seul, dans la console. Il ne se colle nulle part ailleurs : ni dans une issue, ni dans une pull request, ni dans un message, ni dans aucune conversation en ligne.

## Avant de commencer

- Les pull requests #99 (connexion du back-office par Keycloak) et #101 (client `fidju-backoffice` et double facteur) sont fusionnées, et le workflow « Recette » qui suit est vert (onglet **Actions** du dépôt). Ce déploiement met en ligne la connexion du back-office, crée son client et impose le double facteur ; il ne crée aucun compte.
- Votre compte nominatif de la console d'administration (royaume `master`) existe, avec son double facteur : étape 7 de `recette-deploiement.md`.
- L'application d'authentification du téléphone est à portée de main (la même que pour la console : elle aura une entrée de plus).

## Avancement

- [x] 1. Votre compte créé dans le royaume **fidju**, rôles `ADMIN` et `FLEET_MANAGER` (30 octobre 2026, product owner titulaire)
- [x] 2. Première connexion sur https://recette.fidju.sn : mot de passe, puis enrôlement du double facteur (30 octobre 2026, product owner titulaire)
- [x] 3. Phrase de confirmation ajoutée à l'issue de la story L1-ACC-02, #83 (30 octobre 2026, product owner titulaire)

## 1. Créer le compte dans le royaume fidju (console d'administration)

1. Ouvrir le tunnel SSH vers la console. La commande ne rend pas la main tant que le tunnel est ouvert ; laisser cette fenêtre du Terminal ouverte :

   ```sh
   ssh -L 8180:127.0.0.1:8180 prenom@<ADRESSE>
   ```

2. Dans le navigateur du Mac : http://localhost:8180/auth/admin/. Se connecter avec votre compte nominatif de la console, puis le code du téléphone.
3. **Changer de royaume** : menu en haut à gauche, choisir **fidju** (et non `master`). Tout ce qui suit se fait dans le royaume **fidju**.
4. **Users**, **Add user** :
   - **Username** : `<votre identifiant>` ;
   - **First name** : `<votre prénom>` et **Last name** : `<votre nom>` (à saisir quand même pour le personnel : leur absence n'est plus contrôlée par Keycloak, mais le back-office affiche votre prénom et votre nom dans l'en-tête) ;
   - **Email** : facultatif ; `<votre adresse professionnelle>` si vous le souhaitez. La recette n'envoie aucun courriel, et l'adresse ne sert pas à se connecter ;
   - aucune action requise à cocher : le double facteur est imposé par le flux de connexion ;
   - **Create**.

   Seul un administrateur peut modifier ces champs ensuite : Keycloak ne vous les demandera pas à la connexion.
5. Onglet **Credentials**, **Set password** : saisir deux fois votre mot de passe, **Temporary** sur **Off**, puis **Save**. Le mot de passe compte **12 caractères au moins**, ne contient ni l'identifiant ni l'adresse, et sert à ce seul compte (politique du royaume : un mot de passe trop court est refusé par la console).
6. Toujours sur la fiche de votre compte, onglet **Role mapping** : cliquer sur la flèche à droite du bouton **Assign role**, puis choisir **Realm roles** dans le menu qui s'ouvre. Cocher `ADMIN` et `FLEET_MANAGER`, puis **Assign**. Ne pas passer par l'entrée **Realm roles** du menu de gauche de la console : cette page sert à créer et modifier les rôles, pas à les attribuer. Ne pas attribuer `fidju-double-facteur` : c'est un rôle technique, déjà contenu dans `ADMIN` et `FLEET_MANAGER`.
7. Se déconnecter de la console (menu en haut à droite), puis fermer le tunnel : dans sa fenêtre du Terminal, taper `exit`.

## 2. Première connexion sur https://recette.fidju.sn

Le back-office a sa propre connexion (PR #99) : il suffit d'ouvrir son adresse.

1. Dans le navigateur du Mac, ouvrir https://recette.fidju.sn. Le back-office part aussitôt vers la page de connexion de Keycloak.
2. Page « FIDJU (recette) » : saisir `<votre identifiant>` et votre mot de passe.
3. Keycloak demande aussitôt d'enrôler une application d'authentification : scanner le code QR avec le téléphone, saisir le code à 6 chiffres affiché, donner un nom à l'appareil si la page le propose (par exemple « Téléphone »), puis valider.
4. Le navigateur revient sur le back-office, connecté à votre compte : votre prénom et votre nom paraissent dans l'en-tête, avec vos rôles et le bouton « Se déconnecter ».

Les connexions suivantes demanderont le mot de passe, puis le code du téléphone. Une session du back-office se ferme après 30 minutes sans activité, et au plus tard au bout de 10 heures (décision du product owner, PR #101) : il faut alors se reconnecter. Retirer l'entrée du téléphone ne dispense pas du code : Keycloak en ferait enrôler une nouvelle.

## 3. Confirmer

Ajouter à l'issue de la story L1-ACC-02 (#83) la phrase : « Compte back-office de la recette créé dans le royaume fidju (ADMIN, FLEET_MANAGER), double facteur enrôlé à la première connexion sur https://recette.fidju.sn. » Aucune capture n'est nécessaire.

## En cas de problème

| Constat | Cause probable | Que faire |
| --- | --- | --- |
| La page de Keycloak affiche « Client not found » ou une page d'erreur, ou le back-office affiche « La connexion n'a pas abouti » | déploiement de cette version absent ou en échec | vérifier que le workflow « Recette » est vert ; sinon prévenir l'agent `devops` |
| Le back-office affiche « Accès refusé » après la connexion | rôles `ADMIN` et `FLEET_MANAGER` non attribués, ou attribués dans le royaume `master` | refaire l'étape 1.6 dans le royaume **fidju**, puis se déconnecter du back-office et se reconnecter |
| Après le mot de passe, aucun code QR n'est demandé et la page du back-office s'ouvre | double facteur non appliqué | ne pas continuer ; prévenir l'agent `devops` et l'agent `conformite` (ADR 0020) |
| « Invalid username or password » | identifiant ou mot de passe erroné, compte créé dans le royaume `master` au lieu de `fidju`, ou blocage temporaire après 10 échecs (Keycloak affiche alors le même message) | vérifier le royaume choisi dans la console (étape 1.3) ; attendre quelques minutes ; au besoin, refaire **Set password** |
| Téléphone perdu ou changé | l'ancien code n'est plus lisible | dans la console, royaume **fidju**, **Users**, votre compte, onglet **Credentials** : supprimer l'entrée **otp** ; la connexion suivante fera enrôler le nouveau téléphone. Le même téléphone porte aussi l'OTP de la console (royaume `master`) : s'il est perdu, la console est fermée elle aussi ; prévenir l'agent `devops` (procédure de reprise de `infra/recette/README.md`). Prévoir un second appareil enrôlé sur `master` |
| Mot de passe oublié | la recette n'a ni « mot de passe oublié » ni console de compte | dans la console, royaume **fidju**, **Users**, votre compte, **Credentials**, **Reset password** (Temporary sur Off, 12 caractères au moins) |

Toute modification du client `fidju-backoffice` faite dans la console est défaite au déploiement suivant : c'est voulu, le réglage vit dans le dépôt.
