# Recette : clé du ticket de connexion du passager

- Story : L1-ACC-01, issue #669 (partie 2b), suite de #512 ; décisions : ADR 0077 et ADR 0086
- Gestes : Moustapha, product owner titulaire, depuis une session d'administration du serveur de recette
- Préparation : agent `devops` (extension Keycloak, image, flux et client du passager réglés par `infra/recette/keycloak/demarrer.sh`, voir `infra/recette/README.md`, « Connexion du passager »)
- Durée : 10 minutes environ

Cette fiche ne contient ni clé, ni mot de passe, ni adresse IP. Dans les commandes, `prenom` est votre compte d'administration nominatif sur le serveur (fiche `recette-deploiement.md`).

**Règle d'or.** La clé **privée** reste sur le serveur, dans `/opt/fidju/secrets`, lisible par `root` seul. Elle ne se colle ni dans une issue, ni dans une pull request, ni dans un message, ni dans une conversation avec un assistant, et elle ne s'affiche jamais. Seule la clé **publique** va à Keycloak. Aucun agent ne génère, ne lit ni ne saisit ces clés.

## Ordre à respecter

1. La pull request de l'issue #669, partie 2b, est fusionnée et le workflow « Recette » qui suit est **vert**. Il déploie l'image Keycloak avec l'extension et laisse la connexion du passager **fermée** : sans clé, Keycloak n'accepte aucun ticket.
2. Seulement ensuite, les gestes ci-dessous. Poser la clé avant ce déploiement ne sert à rien : l'ancien Keycloak n'a pas l'extension.
3. Le cœur ne peut pas encore signer de ticket en recette : la clé privée n'est branchée au cœur et la route `verifyOtp` (#671) n'est livrée que par d'autres pull requests. Les gestes 1 à 3 préparent la clé ; ils n'ouvrent la connexion d'aucun passager à eux seuls.

## Avancement

- [ ] 1. Paire de clés générée sur le serveur
- [ ] 2. Clé publique posée dans le fichier lu par Keycloak
- [ ] 3. Keycloak redémarré, ligne de confirmation lue au journal
- [ ] 4. Aucune trace des clés ailleurs que sur le serveur (presse-papiers, notes, messages)

## 1. Générer la paire sur le serveur

Se connecter au serveur avec votre compte d'administration, puis :

```sh
sudo sh -c 'umask 077; openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -out /opt/fidju/secrets/passager_ticket_cle_privee'
sudo ls -l /opt/fidju/secrets/passager_ticket_cle_privee
```

La seconde commande doit afficher des droits `-rw-------` et le propriétaire `root`. La commande ne produit aucun affichage de la clé. Le fichier existe déjà ? Ne rien faire de plus : une clé déjà posée est gardée (voir « Renouveler » pour en changer).

## 2. Poser la clé publique pour Keycloak

Le fichier `/opt/fidju/secrets/passager_ticket_cles_publiques` existe déjà, vide : le déploiement l'a créé. On y écrit **en place** (sans le remplacer par un autre fichier : Docker en lit le contenu à chaque démarrage de Keycloak) :

```sh
sudo sh -c 'openssl pkey -in /opt/fidju/secrets/passager_ticket_cle_privee -pubout -outform DER | openssl base64 -A > /opt/fidju/secrets/passager_ticket_cles_publiques'
sudo wc -c /opt/fidju/secrets/passager_ticket_cles_publiques
```

La taille affichée est d'environ 124 caractères. La clé publique n'est pas un secret, mais elle n'est pas publiée pour autant.

## 3. Redémarrer Keycloak et contrôler

```sh
sudo -u deploy bash -c 'cd /opt/fidju/infra/recette && docker compose restart keycloak'
sleep 120
sudo -u deploy bash -c 'cd /opt/fidju/infra/recette && docker compose logs --no-color keycloak 2>&1 | grep -F "[fidju-keycloak]" | tail -n 6'
```

Les lignes attendues : `connexion du passager : 1 clé(s) publique(s) du ticket posée(s).`, puis `réglages terminés.` Aucune ligne `ATTENTION`. Une ligne `ATTENTION : passager_ticket_cles_publiques n'est pas une suite de clés en Base64` veut dire que le fichier contient autre chose qu'une clé : le vider (`sudo sh -c ': > /opt/fidju/secrets/passager_ticket_cles_publiques'`), refaire l'étape 2, et prévenir l'agent `devops`. Tant que la ligne n'y est pas, aucun ticket n'est accepté.

Autre moyen de relire le fichier : relancer le workflow « Recette » à la main (onglet **Actions**, « Recette », **Run workflow**, branche `main`). Ne jamais relancer une ancienne exécution (voir `recette-deploiement.md`).

## Fermer de nouveau la connexion du passager

Vider le fichier puis redémarrer Keycloak :

```sh
sudo sh -c ': > /opt/fidju/secrets/passager_ticket_cles_publiques'
sudo -u deploy bash -c 'cd /opt/fidju/infra/recette && docker compose restart keycloak'
```

Keycloak n'accepte plus aucun ticket (ligne « aucune clé publique du ticket … fermée »). Les sessions déjà ouvertes (jetons de renouvellement) ne sont pas révoquées par ce geste.

## Renouveler la clé (rotation annuelle, ou au moindre soupçon)

1. Générer la nouvelle clé sous un autre nom (`passager_ticket_cle_privee.nouvelle`, même commande qu'à l'étape 1).
2. Écrire dans le fichier public les **deux** clés séparées par `##` : l'ancienne, puis la nouvelle (`ancienne##nouvelle`). Redémarrer Keycloak.
3. Faire signer le cœur avec la nouvelle clé (étape de câblage du cœur, hors de cette fiche).
4. Retirer l'ancienne du fichier public, redémarrer Keycloak, puis détruire l'ancienne clé privée.

## Ce que cette fiche ne fait pas

- Le câblage de la clé privée au cœur (secret monté, émetteur `fidju-coeur-recette`, audience `fidju-flux-passager-recette`, adresse interne de Keycloak) : pull request suivante de l'agent `devops`, après la route `verifyOtp`.
- La clé de production : elle n'existe pas, et ne se déduit pas de celle de la recette. Une clé par environnement (ADR 0086).
- Les identifiants du fournisseur de SMS (fiche de saisie à part, ADR 0062 et 0086).
