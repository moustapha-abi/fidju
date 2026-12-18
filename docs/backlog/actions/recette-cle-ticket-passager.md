# Recette : la clé qui autorise la connexion des passagers

- Story : L1-ACC-01, issues #669 (partie 2b) et #671 (ADR 0077, 0086 et 0090)
- Gestes : Moustapha, product owner titulaire, depuis son Mac, sur le serveur de recette
- Préparation : agent `devops` (image Keycloak, réglages rejoués au démarrage, scripts `infra/recette/keycloak/generer-cle-ticket.sh` et `infra/recette/coeur/demarrer.sh`, voir `infra/recette/README.md`, « Connexion du passager par ticket » et « Limites des codes SMS »)
- Durée : 15 minutes environ

Cette fiche ne contient ni clé, ni mot de passe, ni adresse. Comme dans la fiche de déploiement (`recette-deploiement.md`), `<ADRESSE>` est l'adresse IPv4 du serveur de recette reçue hors dépôt, et `prenom` est votre compte d'administration nominatif sur le serveur.

> **Ordre à respecter** : ne faire ce geste qu'après la preuve de bout en bout par `qa` et la preuve de l'adresse IP derrière Caddy, suivies dans #671.

## À quoi sert ce geste

Le passager se connecte sans mot de passe : après avoir saisi le code reçu par SMS, le cœur de FIDJU remet à Keycloak un « ticket » signé, valable 60 secondes, que Keycloak vérifie avant de donner une session. Ce geste crée la paire de clés qui sert à signer et à vérifier ce ticket, **sur le serveur** :

- la partie **publique** est posée pour Keycloak : elle ne sert qu'à vérifier ;
- la partie **privée** reste sur le serveur, dans le dossier des secrets : seul le cœur la lit, pour signer. Vous ne la voyez jamais, vous ne la copiez nulle part, vous ne la collez nulle part : ni dans une issue, ni dans une pull request, ni dans un message.

**Ce geste ouvre la connexion des passagers sur la recette.** Les deux routes (« demander un code par SMS » et « vérifier le code ») s'ouvrent **ensemble**, dès que le script a fini. Tant que la clé n'est pas posée, elles restent fermées **toutes les deux** : aucun SMS ne part pour un code que rien ne pourrait vérifier. Elles restent aussi fermées si la clé est posée mais que le secret du client `fidju-backend` ne l'est pas (sinon une première connexion créerait de faux comptes) : voir `recette-secret-coeur-keycloak.md`. Les SMS réels ne partent que vers la liste fermée de numéros de test (`recette-sms-lafricamobile.md`).

**Tant que ce geste n'est pas fait, rien ne casse** : le déploiement réussit, la connexion du back-office et celle des chauffeurs fonctionnent comme avant, et tout ticket de passager est refusé.

## Avant de commencer

Cocher chaque case. Si une case ne peut pas être cochée, **ne pas continuer**.

- [ ] La preuve de bout en bout par `qa` (connexion du passager avec le vrai cœur et le vrai Keycloak) est suivie dans l'issue #671.
- [ ] La preuve de l'adresse IP comptée derrière Caddy est suivie dans l'issue #671.
- [ ] Le secret du client `fidju-backend` est posé (fiche `recette-secret-coeur-keycloak.md`, terminée).
- [ ] Le dernier déploiement de la recette est **vert** (onglet **Actions** du dépôt). Dans son résumé, une annotation « Connexion du passager fermée » est **normale** tant que ce geste n'est pas fait.
- [ ] Vous avez la connexion SSH habituelle vers le serveur (fiche `recette-deploiement.md`).

## 0. Vérifier qu'aucune clé n'existe déjà

1. Ouvrir une session sur le serveur, depuis le Terminal du Mac :

   ```sh
   ssh prenom@<ADRESSE>
   ```

2. Lancer, tel quel (une seule ligne) :

   ```sh
   sudo -u deploy bash -c 'if [ -n "$(tr -d "[:space:]" < /opt/fidju/secrets/passenger_ticket_private_key)" ]; then echo "UNE CLE EXISTE DEJA"; else echo "Aucune cle : on peut continuer"; fi'
   ```

3. Si la réponse est « Aucune cle : on peut continuer » : passer à l'étape 1.
4. Si la réponse est « UNE CLE EXISTE DEJA » : **ne rien faire d'autre**, fermer la session (`exit`) et prévenir l'agent `devops`. Une clé déjà posée ouvre les routes au prochain déploiement, sans autre geste : il faut d'abord que les deux preuves de la section « Avant de commencer » soient faites.

## Avancement

- [ ] 1. Aucune clé n'existait (étape 0)
- [ ] 2. Clé créée sur le serveur, Keycloak l'a acceptée, le cœur a été redémarré (étape 1)
- [ ] 3. Le cœur annonce « connexion du passager : OUVERTE » (étape 2)
- [ ] 4. Phrase de confirmation ajoutée aux issues #669 et #671 (étape 3)

## 1. Créer la paire de clés sur le serveur

Toujours dans la session ouverte à l'étape 0.

1. Lancer le script, tel quel (une seule ligne) :

   ```sh
   sudo -u deploy bash /opt/fidju/infra/recette/keycloak/generer-cle-ticket.sh
   ```

2. Le script travaille de trois à cinq minutes : il crée la clé, la pose pour Keycloak, redémarre Keycloak et attend qu'il l'ait acceptée, **puis** redémarre le cœur pour qu'il lise la clé. Il écrit quelques lignes préfixées `[cle-ticket]`, dont une **empreinte** de la clé (une suite de lettres et de chiffres). L'empreinte n'est pas un secret : elle sert seulement à reconnaître la clé. Aucune clé n'est affichée.
3. La dernière ligne doit être « terminé : la connexion du passager est OUVERTE sur la recette ». Si le script s'arrête avec « ERREUR », ne rien refaire d'autre et noter la ligne : l'agent `devops` saura la lire. Le script peut être relancé tel quel.
4. Si la dernière ligne dit « la connexion du passager reste FERMÉE » : la clé est bien posée, mais une condition manque. La ligne juste au-dessus dit laquelle (le plus souvent : le secret du client `fidju-backend` n'est pas posé). Ce n'est pas une panne : faire ce qui est dit, puis relancer la même commande. Le script ne remplace jamais une clé existante, il redémarre seulement le cœur.

## 2. Vérifier l'état

Toujours sur le serveur, deux commandes. La première interroge Keycloak :

```sh
sudo -u deploy bash -c 'cd /opt/fidju/infra/recette && docker compose logs --no-color keycloak' | grep '\[fidju-keycloak\] ticket passager' | tail -n 1
```

La ligne doit dire « 1 clé(s) publique(s) réglée(s) ». La seconde interroge le cœur :

```sh
sudo -u deploy bash -c 'cd /opt/fidju/infra/recette && docker compose logs --no-color coeur' | grep '\[fidju-coeur\] connexion du passager' | tail -n 1
```

La ligne doit commencer par « connexion du passager : OUVERTE ». Si elle dit « FERMÉE », la fin de la ligne donne la cause en français ; elle ne contient jamais la clé.

Puis fermer la session : `exit`.

## 3. Phrase de confirmation

Ajouter aux issues #669 et #671 une phrase du type : « Clé du ticket passager posée sur la recette, Keycloak l'a acceptée, connexion du passager ouverte (empreinte : XXXX). » avec l'empreinte affichée par le script, et rien d'autre.

## En cas de soupçon sur la clé : refermer tout de suite (ADR 0086)

Si vous pensez que la clé privée a été vue, copiée ou collée quelque part, **fermer la porte tout de suite**, sans attendre l'agent `devops`. Il faut fermer **les deux** côtés : Keycloak n'accepte plus aucun ticket, **et** le cœur ne signe plus (ce qui ferme aussi la demande de code). Sur le serveur (`ssh prenom@<ADRESSE>`), quatre commandes, dans cet ordre :

1. Vider le fichier de la clé publique, sur place (même fichier, pour que Keycloak le voie) :

   ```sh
   sudo -u deploy bash -c 'f=/opt/fidju/secrets/passenger_ticket_public_keys; chmod u+w "$f" && : > "$f" && chmod 0444 "$f"'
   ```

2. Redémarrer Keycloak, qui relit le fichier vide et n'accepte plus aucun ticket :

   ```sh
   sudo -u deploy bash -c 'cd /opt/fidju/infra/recette && docker compose restart keycloak'
   ```

3. Vider le fichier de la clé privée, sur place. **La clé soupçonnée est alors détruite** :

   ```sh
   sudo -u deploy bash -c 'f=/opt/fidju/secrets/passenger_ticket_private_key; chmod u+w "$f" && : > "$f" && chmod 0444 "$f"'
   ```

4. Redémarrer le cœur, qui relit le fichier vide et ferme les deux routes :

   ```sh
   sudo -u deploy bash -c 'cd /opt/fidju/infra/recette && docker compose restart coeur'
   ```

Après une minute, la ligne du cœur de l'étape 2 doit dire « FERMÉE, clé de signature du ticket absente », et celle de Keycloak « aucune clé publique posée ». Les deux routes répondent alors « non authentifié ».

Puis, **ne pas relancer `generer-cle-ticket.sh` avant d'avoir prévenu l'agent `devops`** : le fichier de la clé étant vide, il fabriquerait une **nouvelle** paire et rouvrirait aussitôt la connexion. C'est la bonne suite (rotation, ADR 0086), mais elle se décide avec lui.

Attention : **les sessions déjà ouvertes ne sont pas révoquées** par ce geste. Un passager déjà connecté (jeton hors ligne) le reste jusqu'à l'expiration de sa session, au plus 30 jours d'inactivité ou 90 jours en tout ; ce geste empêche seulement d'en ouvrir de nouvelles avec un ticket forgé ou signé par la clé soupçonnée.

## Ce que ce geste ne couvre pas

- **Le client `fidju-backend`** (secret du cœur, C22) est traité à part : `recette-secret-coeur-keycloak.md`. Il n'a aucun lien avec cette clé : ce geste ne touche ni à son secret, ni à son client. Mais il en dépend : sans lui, les routes restent fermées.
- **La rotation annuelle de la clé** (ADR 0086) : elle demande deux clés acceptées en même temps, le temps de la bascule. Elle n'est pas couverte par ce script, qui refuse de remplacer une clé privée existante.
- **L'ouverture au public** : ce geste ouvre la recette, pas la production. Les limites de demandes de code (20 par adresse et par 15 minutes, 100 SMS par heure) et de vérifications (60 par adresse et par 15 minutes) restent à confirmer pour la production (ADR 0078 et 0090).
- **Ne jamais faire** sur ce serveur : copier la clé privée hors du serveur, la coller dans une conversation, une issue ou un fichier du dépôt.
