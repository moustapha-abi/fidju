# Recette : poser les identifiants LAfricaMobile pour les SMS réels

- Story : L1-ACC-01 et L1-NOT-01, issue #353, partie `devops` (ADR 0061, décision 2 ; ADR 0062)
- Gestes : Moustapha, product owner titulaire, depuis son Mac, sur le serveur de recette
- Préparation : agent `devops` (script `infra/recette/coeur/saisir-sms.sh`, choix du fournisseur par `infra/recette/coeur/demarrer.sh`, voir `infra/recette/README.md`, « SMS du cœur »)
- Durée : 20 minutes environ

Cette fiche ne contient ni identifiant, ni mot de passe, ni numéro de téléphone. `<ADRESSE>` est l'adresse IPv4 du serveur de recette reçue hors dépôt, et `prenom` votre compte d'administration sur le serveur (fiche `recette-deploiement.md`).

## À quoi sert ce geste

Aujourd'hui la recette a un **faux fournisseur de SMS** : il n'envoie rien, donc personne ne peut se connecter à l'app passager. Ce geste donne à la recette de quoi envoyer de **vrais SMS**, mais très peu :

- **les identifiants** LAfricaMobile (un identifiant et un mot de passe), saisis sur le serveur, jamais dans le dépôt ni dans une conversation ;
- **la liste fermée** des numéros de test : seuls ces numéros reçoivent un vrai SMS, tout autre est refusé ;
- **le plafond quotidien** : le nombre maximum de vrais SMS par jour. **C'est vous qui le choisissez** ; aucune valeur n'est proposée. Le crédit est celui du compte d'ABI, partagé avec ses autres produits (environ 35 000 SMS, issue #18) : la liste et le plafond le protègent. **Attention :** le compteur du plafond repart à zéro **à chaque recréation du cœur** (chaque déploiement, chaque `--appliquer`). Exemple : avec un plafond de N et trois recréations dans la journée, jusqu'à 4 × N SMS réels peuvent partir ce jour-là (N avant la première, puis N après chacune).

La liste et le plafond vont ensemble : **sans l'un des deux, ou si l'un est mal écrit, aucun SMS réel ne part** (refus par défaut, refus écrits au journal), même avec les identifiants posés.

Ni le script, ni le déploiement, ni les essais automatiques n'appellent LAfricaMobile. Le premier SMS de test est celui du plan de test (agent `qa`). L'écrit de Kanuuren SUARL est déjà obtenu d'après vous : cette fiche ne le redemande pas.

**Tant que ce geste n'est pas fait, rien ne casse** : le déploiement réussit avec une annotation jaune « faux fournisseur de SMS » (accord écrit du 19 novembre). **Une fois les identifiants posés, il n'y a plus de faux fournisseur** (ADR 0062, décision 4).

## Avant de commencer

1. Le workflow « Recette » qui suit la fusion est **vert**.
2. **Identifiants propres à FIDJU.** Le compte LAfricaMobile d'ABI sert aussi à d'autres produits (SamaRdv, Medicis, ABI Sarl, RadioloAsso). L'ADR 0061 (décision 2) veut que FIDJU ait **sa propre clé d'API**. Si vous n'en avez pas, **demandez-la à LAfricaMobile**. Si ce n'est pas possible, **arrêtez-vous et écrivez-le dans l'issue #353** : utiliser le compte partagé est une exception qui demande une décision écrite de votre part.
3. **Informer les testeurs, AVANT la saisie** (ADR 0062, décision 4). Chaque personne dont le numéro ira dans la liste doit le savoir. Message à adapter :

   > Bonjour, pour tester l'application FIDJU en recette, ton numéro sera mis dans une liste de numéros autorisés à recevoir de vrais SMS : codes de connexion, SMS de suivi d'une course, SMS d'alerte de sécurité. Le numéro est transmis à LAfricaMobile, notre prestataire d'envoi de SMS. Ne donne jamais un code reçu à quelqu'un d'autre. À la fin de la recette, ton numéro est supprimé de la liste et ton compte de recette aussi. Pour toute question ou pour sortir de la liste : écris-moi.

   La liste ne contient que des numéros, sans nom : gardez de votre côté, hors dépôt, qui est derrière chaque numéro.
4. **Des SMS réels peuvent partir dès que le cœur est recréé, sans qu'on les demande depuis l'app** : les SMS d'étape d'une course saisie par l'opérateur pour un numéro de la liste, et la reprise d'une alerte de sécurité en cours d'escalade. **Faites contrôler, dans le back-office, les courses et les alertes ouvertes avant l'étape 2.**
5. Ayez sous la main : les deux identifiants, la liste des numéros, le plafond choisi.

### Où lire les identifiants

**N'utilisez ces valeurs que si LAfricaMobile vous a confirmé qu'elles sont propres à FIDJU. Sinon, arrêtez-vous (point 2 ci-dessus).**

Espace LAfricaMobile, **profil**, onglet **« Accès API »**, section **« API SMS »** : deux valeurs, **ACCESS KEY** et **ACCESS PASSWORD**. **L'équipe suppose, sans l'avoir confirmé,** que ACCESS KEY est l'**identifiant** (`accountid`) et ACCESS PASSWORD le **mot de passe** (`password`). Vous le constaterez au premier envoi : s'il est **refusé** (le code n'arrive pas alors que le numéro est dans la liste), la correspondance est peut-être fausse. Ne copiez ces valeurs nulle part ailleurs que dans la saisie.

Chaque numéro s'écrit `+221` suivi de 9 chiffres, **sans espace** dedans ; plusieurs numéros se séparent par une virgule ou un espace. **La liste saisie remplace l'ancienne** : pour en ajouter un, ressaisir tous les numéros.

## Avancement

- [ ] 1. Identifiants propres à FIDJU obtenus, testeurs informés, courses et alertes ouvertes contrôlées
- [ ] 2. Réglages saisis (étape 1)
- [ ] 3. Réglages pris par le cœur (étape 2)
- [ ] 4. Phrase de confirmation dans l'issue #353 (étape 3)

## 1. Saisir les réglages

```sh
ssh prenom@<ADRESSE>
sudo -u deploy bash /opt/fidju/infra/recette/coeur/saisir-sms.sh
```

Le script affiche l'état actuel, puis pose quatre questions. **Entrée seul veut dire « ne rien changer »** : la première fois, répondez aux quatre.

| Question | Ce que vous tapez | Affichage |
| --- | --- | --- |
| Identifiant | l'ACCESS KEY, puis une seconde fois | rien ne s'affiche (voulu) |
| Mot de passe | l'ACCESS PASSWORD, puis une seconde fois | rien ne s'affiche |
| Numéros de la liste | les numéros `+221…`, puis une seconde fois | rien ne s'affiche |
| Plafond par jour | un entier d'au moins 1 | le nombre s'affiche |

Une valeur invalide (numéro mal écrit, plafond à 0, deux saisies différentes, identifiant sans mot de passe) : le script **s'arrête sans rien écrire** et dit pourquoi, sans répéter ce que vous avez tapé ; relancez-le. À la fin il affiche l'état (« posé », « 3 numéro(s) », plafond) et « aucun SMS n'a été envoyé ». Rien n'est écrit dans l'historique ni les journaux.

## 2. Faire prendre les réglages par le cœur

Le cœur lit ses réglages au démarrage : il faut le recréer. Au choix, **après le contrôle du point 4 ci-dessus** :

- lancer le workflow « Recette » (onglet **Actions**, **Run workflow**, branche `main`) ;
- ou, tout de suite, sur le serveur : `sudo -u deploy bash /opt/fidju/infra/recette/coeur/saisir-sms.sh --appliquer` (une minute).

**Résultat attendu** (résumé du déploiement, section « Administration des comptes (cœur) », ou fin de la commande) :

> SMS : LAfricaMobile, expéditeur Fidju (identifiants posés). Liste fermée : posée. Plafond quotidien : posé. Les envois réels partent vers les numéros de la liste, dans la limite du plafond.

L'expéditeur est « Fidju » (casse exacte, ADR 0062). L'adresse de l'API, `https://lamsms.lafricamobile.com/api`, est **à utiliser selon l'issue #353 (17 décembre, 22 h 13) : le compte d'ABI envoie déjà de vrais SMS par cette API** ; pour en changer, prévenir l'agent `devops` (valeur de `coeur/demarrer.sh`).

| Autre ligne du cœur | Sens | Que faire |
| --- | --- | --- |
| « faux fournisseur (identifiants… non posés) » | état d'avant la saisie | refaire l'étape 1 |
| « ATTENTION, identifiants incomplets » | **un seul** des deux identifiants est posé : saisie pas finie, le cœur reste sur le faux fournisseur | refaire l'étape 1 |
| « Liste fermée : ABSENTE… AUCUN SMS RÉEL » | liste ou plafond manquant : refus par défaut | saisir ce qui manque |
| « …NEUTRALISÉS, AUCUN SMS RÉEL » | liste ou plafond mal écrit (fichier modifié à la main) : refus par défaut | refaire l'étape 1 pour les deux |

## 3. Phrase de confirmation

Ajouter à l'issue #353 : « Identifiants propres à FIDJU, liste fermée et plafond posés sur la recette ; le cœur annonce LAfricaMobile avec liste et plafond posés. » Jamais d'identifiant, de numéro ni de capture qui en montre. Le plafond choisi peut y figurer.

## Au quotidien

- **État** (jamais une valeur) : `sudo -u deploy bash /opt/fidju/infra/recette/coeur/saisir-sms.sh --etat`.
- **Changer** (nouveau mot de passe, testeur ajouté ou retiré, plafond) : relancer l'étape 1 en ne répondant qu'à ce qui change, puis l'étape 2. L'écriture remplace le fichier d'un coup : une coupure ne laisse jamais un fichier à moitié écrit.
- **Changer le mot de passe chez LAfricaMobile.** **Si le compte est partagé, cela coupe aussi les autres produits d'ABI (SamaRdv, Medicis, ABI Sarl, RadioloAsso)** : les prévenir avant. Avec des identifiants propres à FIDJU, seul FIDJU est concerné. Puis ressaisir le nouveau mot de passe ici.

## Couper les envois réels (urgence, et fin de recette)

```sh
sudo -u deploy bash /opt/fidju/infra/recette/coeur/saisir-sms.sh --couper
```

Le script **vide la liste** et recrée le cœur (une minute) : le cœur reste sur LAfricaMobile, identifiants gardés, mais **aucun SMS réel ne part depuis FIDJU** (liste vide : refus par défaut). **Cela arrête FIDJU, pas un voleur du mot de passe** : les identifiants restent valables chez LAfricaMobile. Si vous les croyez vus par quelqu'un (message, capture), **changez le mot de passe chez LAfricaMobile** (voir plus haut pour le compte partagé) ; il n'y a pas de liste d'adresses IP pour limiter un voleur (ADR 0062, décision 3).

La même commande sert **à la fin de la recette** : les numéros ne doivent pas rester sur le serveur. Supprimez aussi les comptes de recette des testeurs et prévenez-les.

Si le script dit que le cœur « garde l'ANCIEN réglage », la liste est déjà vidée mais le cœur tourne encore avec l'ancienne : relancer avec `--appliquer`, sinon **arrêter le cœur** (la recette devient indisponible) en attendant l'agent `devops` :

```sh
sudo -u deploy bash -c 'cd /opt/fidju/infra/recette && docker compose stop coeur'
```

Script inutilisable : vider la liste à la main, puis recréer le cœur.

```sh
sudo -u deploy bash -c 'cd /opt/fidju/secrets && : > fidju_sms_allowed_numbers.neuf && chmod 0444 fidju_sms_allowed_numbers.neuf && mv -f fidju_sms_allowed_numbers.neuf fidju_sms_allowed_numbers'
sudo -u deploy bash -c 'cd /opt/fidju/infra/recette && docker compose up -d --no-deps --force-recreate coeur'
```

## Ce que ce geste ne couvre pas

- **L'ouverture de la route de demande de code** (`requestOtp`) : elle reste fermée tant que ses limites (ADR 0078) et ses autres conditions ne sont pas posées dans la configuration de recette. Suite à prévoir : sans elle, l'app ne peut pas encore demander de code.
- **Le premier SMS de test** et le plan des envois réels : agent `qa`.
- **L'accusé de réception** et le solde (`/credits`) : non faits par le cœur ; le crédit restant se lit dans l'espace LAfricaMobile.

## En cas de problème

| Constat | Cause probable | Que faire |
| --- | --- | --- |
| « absent : lancer d'abord un déploiement » | aucun déploiement de cette version | lancer le workflow « Recette », puis recommencer |
| « ne pas lancer ce script en root » ou « dans un terminal » | commande mal lancée | recopier la commande de l'étape 1 dans la session SSH |
| « l'entrée n° 2 de la liste n'est pas au format… » | numéro mal écrit (espace dedans, `+221` oublié, 8 ou 10 chiffres) | ressaisir la liste ; seul le rang est indiqué |
| Un numéro de la liste ne reçoit pas de code | route de demande de code fermée, numéro hors liste, ou plafond du jour atteint | lire le journal (ci-dessous) |
| Le code n'arrive pas, le journal montre un échec d'envoi | identifiants refusés (correspondance ACCESS KEY / ACCESS PASSWORD non confirmée, ou valeur mal recopiée), ou crédit épuisé | relire les valeurs, ressaisir (étapes 1 et 2) ; sinon prévenir l'agent `devops` |

Journal du cœur sur les SMS (ni code, ni identifiant, ni mot de passe, ni numéro complet : seulement le numéro masqué, avec l'indicatif, l'opérateur et les deux derniers chiffres) :

```sh
sudo -u deploy bash -c 'cd /opt/fidju/infra/recette && docker compose logs --no-color --tail 100 coeur | grep -i "sms"'
```

Relisez avant de coller une ligne quelque part.
