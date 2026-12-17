# Recette : la clé qui autorise la connexion des passagers

- Story : L1-ACC-01, issue #669, partie 2b (ADR 0077 et 0086)
- Gestes : Moustapha, product owner titulaire, depuis son Mac, sur le serveur de recette
- Préparation : agent `devops` (image Keycloak, réglages rejoués au démarrage, script `infra/recette/keycloak/generer-cle-ticket.sh`, voir `infra/recette/README.md`, « Connexion du passager par ticket »)
- Durée : 10 minutes environ

Cette fiche ne contient ni clé, ni mot de passe, ni adresse. Comme dans la fiche de déploiement (`recette-deploiement.md`), `<ADRESSE>` est l'adresse IPv4 du serveur de recette reçue hors dépôt, et `prenom` est votre compte d'administration nominatif sur le serveur.

## À quoi sert ce geste

Le passager se connecte sans mot de passe : après avoir saisi le code reçu par SMS, le cœur de FIDJU remet à Keycloak un « ticket » signé, valable 60 secondes, que Keycloak vérifie avant de donner une session. Pour vérifier le ticket, Keycloak a besoin de la partie publique d'une paire de clés. Ce geste crée la paire **sur le serveur** :

- la partie **publique** est posée pour Keycloak : elle ne sert qu'à vérifier ;
- la partie **privée** reste sur le serveur, dans le dossier des secrets : elle ne sera lue que par le cœur, quand la route de vérification du code (issue #671) sera branchée. Vous ne la voyez jamais, vous ne la copiez nulle part, vous ne la collez nulle part : ni dans une issue, ni dans une pull request, ni dans un message.

**Tant que ce geste n'est pas fait, rien ne casse** : le déploiement réussit, la connexion du back-office et celle des chauffeurs fonctionnent comme avant, et tout ticket de passager est refusé. Il n'y a rien à faire avant la fusion de la pull request.

## Avant de commencer

- La pull request de cette partie est fusionnée et le workflow « Recette » qui suit est **vert** (onglet **Actions** du dépôt). Dans le résumé de ce déploiement, une annotation jaune « Ticket passager : aucune clé acceptée » est **normale** tant que ce geste n'est pas fait.
- Vous avez la connexion SSH habituelle vers le serveur (fiche `recette-deploiement.md`).

## Avancement

- [ ] 1. Déploiement vert après la fusion (annotation jaune attendue)
- [ ] 2. Clé créée sur le serveur (étape 1 ci-dessous)
- [ ] 3. Keycloak a accepté la clé (étape 2)
- [ ] 4. Phrase de confirmation ajoutée à l'issue #669

## 1. Créer la paire de clés sur le serveur

1. Ouvrir une session sur le serveur, depuis le Terminal du Mac :

   ```sh
   ssh prenom@<ADRESSE>
   ```

2. Lancer le script, tel quel (une seule ligne) :

   ```sh
   sudo -u deploy bash /opt/fidju/infra/recette/keycloak/generer-cle-ticket.sh
   ```

3. Le script travaille une minute environ : il crée la clé, la pose pour Keycloak, redémarre Keycloak et attend qu'il l'ait acceptée. Il écrit quelques lignes préfixées `[cle-ticket]`, dont une **empreinte** de la clé (une suite de lettres et de chiffres). L'empreinte n'est pas un secret : elle sert seulement à reconnaître la clé. Aucune clé n'est affichée.
4. La dernière ligne doit être « terminé : Keycloak accepte désormais les tickets… ». Le script ne l'écrit que si Keycloak a bien réglé la clé (ligne « clé(s) publique(s) réglée(s) ») : si la clé est absente ou illisible, il s'arrête avec « ERREUR ». Dans ce cas, ne rien refaire d'autre et noter la ligne : l'agent `devops` saura la lire.

Le script est rejouable sans risque : il ne remplace jamais une clé privée existante, il remet seulement la clé publique qui en découle.

## 2. Vérifier que Keycloak a accepté la clé

Toujours sur le serveur :

```sh
sudo -u deploy bash -c 'cd /opt/fidju/infra/recette && docker compose logs --no-color keycloak' | grep '\[fidju-keycloak\] ticket passager' | tail -n 1
```

La ligne doit dire « 1 clé(s) publique(s) réglée(s) ». Si elle dit « aucune clé publique posée », l'étape 1 n'a pas abouti.

Puis fermer la session : `exit`.

## 3. Phrase de confirmation

Ajouter à l'issue #669 une phrase du type : « Clé du ticket passager posée sur la recette, Keycloak l'a acceptée (empreinte : XXXX). » avec l'empreinte affichée par le script, et rien d'autre.

## En cas de soupçon sur la clé (ADR 0086)

Si vous pensez que la clé privée a été vue, copiée ou collée quelque part, **fermer la porte tout de suite**, sans attendre l'agent `devops`. Sur le serveur (`ssh prenom@<ADRESSE>`), deux commandes, dans cet ordre :

1. Vider le fichier de la clé publique, sur place (même fichier, pour que Keycloak le voie) :

   ```sh
   sudo -u deploy bash -c 'f=/opt/fidju/secrets/passenger_ticket_public_keys; chmod u+w "$f" && : > "$f" && chmod 0444 "$f"'
   ```

2. Redémarrer Keycloak, qui relit le fichier vide et n'accepte plus aucun ticket :

   ```sh
   sudo -u deploy bash -c 'cd /opt/fidju/infra/recette && docker compose restart keycloak'
   ```

Puis, **ne pas relancer `generer-cle-ticket.sh`** : il remettrait en service la clé soupçonnée (il ne remplace jamais une clé privée existante). Prévenir l'agent `devops` : la nouvelle paire de clés se prépare avec lui (rotation, ADR 0086).

Après une minute, la ligne de l'étape 2 doit dire « aucune clé publique posée ». Attention : **les sessions déjà ouvertes ne sont pas révoquées** par ce geste. Un passager déjà connecté (jeton hors ligne) le reste jusqu'à l'expiration de sa session, au plus 30 jours d'inactivité ou 90 jours en tout ; ce geste empêche seulement d'en ouvrir de nouvelles avec un ticket forgé.

## Ce que ce geste ne couvre pas

- **Le cœur n'est pas encore branché** : il ne lit pas encore la clé privée (route de vérification du code, issue #671). Ce geste ne fait donc pas encore fonctionner la connexion des passagers de bout en bout ; il prépare Keycloak.
- **Le client `fidju-backend`** (secret du cœur, C22) est traité à part : `recette-secret-coeur-keycloak.md`. Il n'a aucun lien avec cette clé : ce geste ne touche ni à son secret, ni à son client.
- **La rotation annuelle de la clé** (ADR 0086) : elle demande deux clés acceptées en même temps, le temps de la bascule. Elle n'est pas couverte par ce script, qui refuse de remplacer une clé privée existante.
- **Ne jamais faire** sur ce serveur : copier la clé privée hors du serveur, la coller dans une conversation, une issue ou un fichier du dépôt.
