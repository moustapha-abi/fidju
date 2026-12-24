# Recette : le secret qui branche le cœur sur Keycloak (comptes réels)

- Story : L1-ACC-02 et L1-ACC-01, issue #702, partie 1 (suite de #52, constat C22, et de #669 et #671)
- Gestes : Moustapha, product owner titulaire, depuis son Mac, sur le serveur de recette
- Préparation : agent `devops` (client `fidju-backend` réglé par `infra/recette/keycloak/demarrer.sh`, choix de l'annuaire par `infra/recette/coeur/demarrer.sh`, script `infra/recette/keycloak/generer-secret-coeur.sh`, voir `infra/recette/README.md`, « Client du cœur »)
- Durée : 10 minutes environ

Cette fiche ne contient ni secret, ni mot de passe, ni adresse. Comme dans la fiche de déploiement (`recette-deploiement.md`), `<ADRESSE>` est l'adresse IPv4 du serveur de recette reçue hors dépôt, et `prenom` est votre compte d'administration nominatif sur le serveur.

## À quoi sert ce geste

Aujourd'hui, le cœur de la recette utilise un **faux annuaire** : un compte créé au back-office (chauffeur, équipe) n'existe pas dans Keycloak, et personne ne peut se connecter avec. Ce geste donne au cœur le droit d'administrer les comptes de Keycloak, par un client à lui, `fidju-backend`, protégé par un **secret** :

- le secret est **créé sur le serveur**, par un script : vous ne le voyez jamais, vous ne le copiez nulle part, vous ne le collez nulle part (ni dans une issue, ni dans une pull request, ni dans un message, ni dans une conversation en ligne) ;
- il est lu par deux programmes seulement, sur le serveur : Keycloak, qui crée le client, et le cœur, qui s'en sert ;
- le cœur ne reçoit que deux droits : créer et gérer les comptes (`manage-users`), et les chercher (`view-users`, qui inclut de lui-même la recherche des comptes et des groupes, `query-users` et `query-groups`). Il ne peut ni créer un autre client, ni lire les secrets des autres clients, ni modifier le royaume, ni se faire passer pour un compte (« impersonation »), ni ouvrir une session par mot de passe. **Limite connue (C22)** : avec le droit de gérer les comptes, un secret volé permettrait de gérer *tous* les comptes du royaume, `ADMIN` compris, et **de changer le mot de passe d'un compte puis de s'y connecter** : le secret vaut donc, de fait, l'accès à n'importe quel compte, y compris le vôtre. C'est pour cela qu'il ne quitte jamais le serveur, et qu'un geste d'urgence existe (plus bas).

**Tant que ce geste n'est pas fait, rien ne casse** : le déploiement réussit (avec une annotation jaune « Cœur : faux annuaire des comptes », normale), le cœur garde son faux annuaire, la connexion du back-office et celle des chauffeurs fonctionnent comme avant. Il n'y a rien à faire avant la fusion de la pull request.

## Avant de commencer

- La pull request de cette partie est fusionnée et le workflow « Recette » qui suit est **vert** (onglet **Actions** du dépôt). Dans le résumé de ce déploiement, la section « Administration des comptes (cœur) » dit « secret absent » : c'est normal tant que ce geste n'est pas fait.
- Vous avez la connexion SSH habituelle vers le serveur (fiche `recette-deploiement.md`).

## Avancement

- [ ] 1. Déploiement vert après la fusion (annotation jaune attendue)
- [ ] 2. Secret posé sur le serveur (étape 1 ci-dessous)
- [ ] 3. Un compte d'essai créé au back-office existe dans la console Keycloak (étape 2)
- [ ] 4. Phrase de confirmation ajoutée à l'issue #702 (étape 3)

## 1. Poser le secret sur le serveur

1. Ouvrir une session sur le serveur, depuis le Terminal du Mac :

   ```sh
   ssh prenom@<ADRESSE>
   ```

2. Lancer le script, tel quel (une seule ligne) :

   ```sh
   sudo -u deploy bash /opt/fidju/infra/recette/keycloak/generer-secret-coeur.sh
   ```

3. Le script travaille deux à trois minutes. Il écrit quelques lignes préfixées `[secret-coeur]` : il crée le secret (« jamais affiché »), redémarre Keycloak, qui crée le client, puis redémarre le cœur, qui se branche sur Keycloak, et enfin demande à Keycloak **un vrai jeton de service** avec le secret posé. Aucun secret n'est affiché.
4. La dernière ligne doit être « terminé : le cœur administre les comptes de Keycloak par le client fidju-backend ». Si une ligne « ERREUR » s'affiche, ne rien refaire d'autre : noter la ligne et prévenir l'agent `devops`.

Le script est rejouable sans risque, et il faut le relancer tel quel après tout échec ou toute coupure de la connexion. Si un secret est déjà posé, il le dit (« déjà posé : gardé »), ne le remplace jamais, **contrôle** l'état (ligne « réglé » de Keycloak, mode du cœur, vrai jeton) et ne redémarre rien si tout est conforme (« rien à refaire ») ; si un contrôle échoue, il reprend les redémarrages.

Puis fermer la session : `exit`.

## 2. Vérifier avec un compte d'essai

Cette étape prouve de bout en bout ce que le script ne peut pas prouver seul : le cœur, appelé par un administrateur du back-office, crée vraiment le compte dans Keycloak.

1. Se connecter à https://recette.fidju.sn avec votre compte (mot de passe, puis code du téléphone).
2. Créer un compte d'essai (par exemple un chauffeur, avec des données **fictives** : le royaume de recette ne contient pas de donnée de production : mais votre propre compte d'administration y figure, ne l'utilisez pas comme compte d'essai).
3. Ouvrir la console d'administration (tunnel SSH, comme dans `recette-compte-backoffice.md`, étape 1), choisir le royaume **fidju**, **Users**, chercher le matricule saisi : le compte existe, avec son rôle (onglet **Role mapping**). Le cœur ne définit aucun mot de passe (question ouverte 23 du back-end) : le compte ne peut pas encore se connecter tant qu'un mot de passe n'est pas posé dans la console (onglet **Credentials**).
4. Option : désactiver ce compte d'essai depuis le back-office, et constater qu'il est désactivé dans la console.

Si le back-office répond une erreur à la création du compte, voir « En cas de problème ».

## 3. Phrase de confirmation

Ajouter à l'issue #702 une phrase du type : « Secret du client fidju-backend posé sur la recette ; un compte d'essai créé au back-office existe dans Keycloak. » et rien d'autre. **Ne jamais** y coller le secret, ni une capture qui le montre (il ne s'affiche nulle part).

## Changer le secret (rotation)

Aucune périodicité n'est fixée par une décision : à votre choix, et à tout soupçon. Sur le serveur (`ssh prenom@<ADRESSE>`) :

```sh
sudo -u deploy bash /opt/fidju/infra/recette/keycloak/generer-secret-coeur.sh --remplacer
```

Le script crée un nouveau secret, redémarre Keycloak (l'ancien secret est refusé dès ce moment), puis le cœur (qui lit le nouveau), et contrôle un vrai jeton, puis **prouve que l'ancien secret est refusé** (ligne « l'ancien secret est refusé »). Il est rejouable de la même façon que la pose. Pendant la minute qui sépare les deux redémarrages, une création de compte au back-office peut échouer : la refaire ensuite. Le secret ne sort jamais du serveur.

## En cas de soupçon sur le secret (C22)

Si vous pensez que le secret a été vu, copié ou collé quelque part, **fermer la porte tout de suite**, sans attendre l'agent `devops`. Sur le serveur (`ssh prenom@<ADRESSE>`) :

```sh
sudo -u deploy bash /opt/fidju/infra/recette/keycloak/generer-secret-coeur.sh --fermer
```

Le script écrit dans le fichier du secret la valeur réservée `FERME`, redémarre Keycloak (qui **désactive le client** et remplace son secret par un aléa : l'ancien ne vaut plus rien, même si quelqu'un réactive le client) et le cœur. Il finit par une **preuve** : « client FERMÉ et prouvé (jeton refusé, ancien secret refusé) ». Il est rejouable : après un échec ou une coupure, le relancer refait les redémarrages et la preuve (il ne répond jamais « rien à fermer »).

**Choix de comportement (à connaître, signalé au titulaire)** : après une fermeture, le cœur **ne revient pas au faux annuaire**. Il reste branché sur Keycloak, et chaque création ou modification de compte au back-office **échoue visiblement** tant qu'un nouveau secret n'est pas posé. La raison : le faux annuaire répondrait « réussi » au retrait d'un rôle `ADMIN` que Keycloak garde, et le back-office afficherait un accès retiré qui ne l'est pas. Le faux annuaire ne sert plus que pour un secret **jamais posé** (fichier vide). La valeur `FERME` ne peut jamais servir de secret : un vrai secret compte 64 caractères, et le client fermé reçoit un aléa.

Les jetons déjà délivrés restent valables jusqu'à 5 minutes au plus (durée fixée dans le client). Ensuite :

1. prévenir l'agent `devops` et l'agent `conformite` ;
2. poser un nouveau secret avec la commande de l'étape 1 (le fichier étant fermé, le script en crée un), quand la cause du soupçon est comprise ;
3. suivre la section « Après un vol de secret » ci-dessous : **fermer ne défait rien de ce qu'un voleur a déjà fait**.

### Après un vol de secret

Un secret volé a pu servir à créer des comptes, à donner le rôle `ADMIN` ou celui du back-office à un compte, à changer un mot de passe. Fermer empêche la suite, pas le passé. Dans la console Keycloak (tunnel SSH, comme dans `recette-compte-backoffice.md`), royaume **fidju** :

1. **Roles**, `ADMIN` puis chacun des rôles du back-office (onglet **Users in role**) : lister les porteurs, **désactiver** (Enabled sur Off) tout compte que vous ne connaissez pas. Puis **Clients**, `realm-management`, onglet **Roles** : même contrôle pour chacun de ses rôles, en commençant par `manage-users` et `realm-admin`. Un voleur a pu en donner un à un compte, qui le garde après la fermeture. Le seul porteur attendu de `manage-users` et `view-users` est le compte de service `service-account-fidju-backend` ; pour tout autre porteur, prévenir l'agent `devops` avant de retirer le rôle ;
2. **Events**, onglet **Admin events** : regarder les opérations du client `fidju-backend` depuis la date présumée de la fuite (comptes créés, rôles ajoutés, mots de passe changés) ;
3. pour chaque compte douteux ou connu : onglet **Sessions**, **Sign out** (ou, pour tout le royaume, **Sessions**, **Action**, **Sign out all active sessions**) ;
4. revoir les mots de passe et les codes à usage unique (OTP) des comptes du back-office : demander une réinitialisation, et faire réenregistrer l'application d'authentification.

### Secours par la console (script indisponible)

Dans la console Keycloak, royaume **fidju**, **Clients**, `fidju-backend` :

1. **Enabled** sur **Off**, puis **Save** ;
2. onglet **Credentials**, **Regenerate** (le secret volé ne vaut plus rien) ;
3. **ET** fermer le fichier côté serveur, sinon le démarrage suivant de Keycloak rouvre le client avec le secret du fichier :

```sh
sudo -u deploy bash -c 'f=/opt/fidju/secrets/fidju_backend_client_secret; chmod u+w "$f" && printf "%s" FERME > "$f" && chmod 0444 "$f"'
sudo -u deploy bash -c 'cd /opt/fidju/infra/recette && docker compose restart keycloak && docker compose restart coeur'
```

**Retour vers une version plus ancienne** du déploiement (commande de retour de `infra/recette/README.md`) : une version qui ne connaît pas ce client ne le ferme plus et ne le rouvre pas. Fermer **avant** le retour (`--fermer`) : le client désactivé le reste.

## Les comptes créés avant ce geste (faux annuaire)

Le faux annuaire ne crée **rien** dans Keycloak et oublie tout à chaque redémarrage du cœur. Les comptes créés au back-office avant ce geste existent donc **seulement dans la base du cœur** (table `users`, avec un identifiant que Keycloak ne connaît pas). Après ce geste, d'après le code du cœur (module `account`, `backend/README.md`, « Module Comptes ») :

| Action sur un de ces comptes | Ce qui se passe |
| --- | --- |
| Se connecter | impossible : Keycloak ne connaît ni l'identifiant ni le compte |
| Le voir dans la liste du back-office | possible : la liste est lue dans la base du cœur, sans appel à Keycloak |
| Le modifier (rôles, nom, matricule) | échoue en erreur serveur (Keycloak répond « compte introuvable », `404`) ; la transaction est annulée, rien n'est modifié |
| Le désactiver ou le réactiver | échoue en erreur serveur à chaque tentative pour la même raison (`404` de Keycloak) ; pour la désactivation, le compte local reste marqué inactif, ce qui suffit à refuser ses jetons (`backend/README.md`, « Exploitation : 404 ou 403 persistant ») |
| Recréer un compte avec le même numéro, matricule ou courriel | refusé (`409`) : l'unicité est vérifiée dans la base du cœur avant tout appel à Keycloak |
| Créer un compte neuf (autre numéro, autre matricule) | fonctionne : il existe dans Keycloak |

**Rien n'est supprimé automatiquement**, ni par le déploiement, ni par ce geste, ni par un script : le dépôt ne contient aucune suppression de ces lignes. Les données de la recette sont fictives (R17).

Pour voir quels comptes sont concernés (lecture seule, sans nom ni numéro de téléphone) : tous les comptes dont la date de création précède ce geste. Sur le serveur, le Terminal du Mac, à lancer avec l'agent `devops` (s'arrêter et le prévenir si la connexion à la base demande un mot de passe) :

```sh
sudo -u deploy bash -c 'cd /opt/fidju/infra/recette && docker compose exec -T postgres psql -U postgres -d fidju -c "select id, roles, enabled, created_at from fidju.users order by created_at"'
```

Que faire de ces comptes : **décision du product owner titulaire**, qui n'est pas prise ici.

- **A. Les laisser.** Ils sont fictifs, inutilisables et inoffensifs. À éviter : réutiliser leur numéro, matricule ou courriel pour un vrai compte d'essai (ce serait refusé), et compter sur la désactivation ou la modification (elles échouent).
- **B. Les retirer de la base du cœur**, puis recréer ceux dont on a besoin par le back-office (ils existeront alors dans Keycloak). C'est une modification de données de la base de recette : un script SQL à écrire et à relire par l'agent `backend` (la table `users` est liée à d'autres tables, profils chauffeurs, journaux, services, courses : l'ordre et les liens à vérifier), puis à jouer par un humain après une sauvegarde. Aucun agent ne le joue seul. À choisir si un numéro ou un matricule déjà pris est nécessaire.

L'agent `devops` ne prépare pas ce script : il touche au modèle de données (agent `backend`, architecte).

## Ce que ce geste ne couvre pas

- **L'ouverture de la connexion du passager** (clé privée du ticket lue par le cœur, route `verifyOtp`) : partie 2 de #702, avec la limite de vérifications de code par adresse IP, fixée par l'ADR 0090 (#671). Ce geste n'y touche pas : il ne pose ni ne retire l'interrupteur `passenger_login_open`, que seul `generer-cle-ticket.sh` écrit. Attention : après une ouverture réussie, refermer puis reposer le secret fidju-backend rouvre les routes sans nouveau geste (l'interrupteur reste OUVERT) ; pour fermer pour de bon, suivre « En cas de soupçon » de la fiche `recette-cle-ticket-passager.md`.
- **Changer un identifiant de connexion** : le profil utilisateur de Keycloak interdit de modifier le nom d'utilisateur (`editUsernameAllowed` faux). Une fois le cœur branché, **changer un matricule** (ou le numéro d'un compte sans profil chauffeur), qui change l'identifiant de connexion, échoue, et Keycloak peut déjà avoir pris le nom ou le courriel (`backend/README.md`, « Modification »). Limite connue, à traiter dans une suite par l'agent `backend` ; en attendant, ne pas changer de matricule sur la recette.
- **La remise du mot de passe** d'un compte créé par le cœur (question ouverte 23) : le cœur n'en définit aucun.
- **Les permissions fines d'administration de Keycloak 26** (limiter les rôles que le cœur peut attribuer, par exemple jamais `ADMIN`) : non branchées. Tant que ce n'est pas fait, le secret vaut administration de tous les comptes (C22).
- **Chaque appel d'administration du cœur est inscrit dans son propre journal d'audit** (table `keycloak_admin_calls`), côté cœur : rien à faire ici.
- **Ne jamais faire** sur ce serveur : copier le secret hors du serveur, le coller dans une conversation, une issue ou un fichier du dépôt, le saisir à la main (le script le tire au hasard).

## En cas de problème

| Constat | Cause probable | Que faire |
| --- | --- | --- |
| Le script s'arrête sur « ERREUR : $fichier absent » | aucun déploiement de cette version n'a eu lieu (le fichier est créé par le déploiement) | lancer le workflow « Recette » depuis `main`, puis recommencer |
| Le script s'arrête sur « les réglages de Keycloak ne sont pas terminés » | Keycloak n'a pas fini de démarrer, ou une ligne `ATTENTION` s'est écrite | lire les lignes affichées, noter la ligne `ATTENTION`, prévenir l'agent `devops` |
| Le déploiement échoue sur « le secret posé sur le serveur n'est pas accepté par Keycloak » | le fichier du secret a changé sans que Keycloak redémarre, ou le client est désactivé ou absent | relancer le script avec `--remplacer` (pose un secret neuf et le fait prendre par Keycloak et par le cœur) ; si l'échec persiste, prévenir l'agent `devops` |
| Le déploiement échoue sur « le fichier fidju_backend_client_secret est illisible » | le fichier a été édité à la main (retour à la ligne, espace, caractère interdit) | `--fermer`, puis relancer le script sans option : il en pose un neuf (le fichier est alors fermé) |
| Une création de compte au back-office répond une erreur serveur | cœur démarré avant que Keycloak ait créé le client (quelques minutes après un déploiement), ou secret refusé | attendre trois minutes et réessayer ; sinon lire le résumé du dernier déploiement (« Administration des comptes (cœur) ») et prévenir l'agent `devops` |
| L'annotation « Cœur : faux annuaire des comptes » apparaît alors que le secret est posé | le fichier a été vidé à la main (erreur) | poser un nouveau secret (étape 1) |
| L'annotation « Cœur : client fidju-backend fermé » apparaît | le geste d'urgence est en vigueur (voulu) : aucun compte ne peut être créé ni modifié | poser un nouveau secret (étape 1) quand la cause est comprise |
| Une ligne « ATTENTION … n'est pas lisible par Keycloak » | le fichier a de mauvais droits (il doit être en lecture pour tous, 0444) | `sudo -u deploy chmod 0444 /opt/fidju/secrets/fidju_backend_client_secret`, puis relancer le script |

Toute modification du client `fidju-backend` faite dans la console (droits, flux, portées, mappeurs, groupes) est défaite au démarrage suivant de Keycloak : c'est voulu, le réglage vit dans le dépôt.
