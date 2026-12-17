# Recette : poser les identifiants LAfricaMobile pour les SMS réels

- Story : L1-ACC-01 et L1-NOT-01, issue #353, partie `devops` (ADR 0062 ; ADR 0061, décision 2)
- Gestes : Moustapha, product owner titulaire, depuis son Mac, sur le serveur de recette
- Préparation : agent `devops` (script `infra/recette/coeur/saisir-sms.sh`, choix du fournisseur par `infra/recette/coeur/demarrer.sh`, voir `infra/recette/README.md`, « SMS du cœur »)
- Durée : 15 minutes environ

Cette fiche ne contient ni identifiant, ni mot de passe, ni numéro de téléphone. Comme dans les autres fiches, `<ADRESSE>` est l'adresse IPv4 du serveur de recette reçue hors dépôt, et `prenom` est votre compte d'administration nominatif sur le serveur (fiche `recette-deploiement.md`).

## À quoi sert ce geste

Aujourd'hui, la recette utilise un **faux fournisseur de SMS** : il n'envoie rien. Personne ne reçoit de code, donc personne ne peut se connecter à l'app passager. Ce geste donne à la recette de quoi envoyer **de vrais SMS**, mais très peu :

- **Les identifiants** du compte LAfricaMobile d'ABI (un identifiant et un mot de passe). Ils sont saisis **sur le serveur**, par un script : ils ne s'affichent pas, ne passent par aucun fichier du dépôt, aucune issue, aucune conversation.
- **La liste fermée** des numéros de test. Seuls ces numéros reçoivent un vrai SMS. Tout autre numéro est refusé (et le refus est écrit au journal, sans le numéro complet).
- **Le plafond quotidien** : le nombre maximum de vrais SMS par jour. **C'est vous qui le choisissez.** Aucune valeur n'est proposée ici ni écrite dans le dépôt. Le crédit d'essai de LAfricaMobile est de **80 SMS en tout** (ADR 0062) : ce plafond protège ce crédit.

Les trois dernières choses vont ensemble, par sécurité : **sans la liste ou sans le plafond, aucun SMS réel ne part**, même si les identifiants sont posés. Le script ne vous impose aucun ordre.

**Ce geste n'envoie aucun SMS.** Ni le script, ni le déploiement, ni les essais automatiques n'appellent LAfricaMobile. Le premier vrai SMS sera celui du plan de test des envois réels (agent `qa`), demandé depuis l'app par un numéro de la liste. L'écrit de Kanuuren SUARL est déjà obtenu d'après vous : cette fiche ne le redemande pas.

**Tant que ce geste n'est pas fait, rien ne casse** : le déploiement réussit (avec une annotation jaune « Cœur : faux fournisseur de SMS », normale), la recette garde le faux fournisseur, comme vous l'avez accepté par écrit le 19 novembre. Il n'y a rien à faire avant la fusion de la pull request.

## Avant de commencer

- La pull request de cette partie est fusionnée et le workflow « Recette » qui suit est **vert** (onglet **Actions** du dépôt). Dans le résumé de ce déploiement, la section « Administration des comptes (cœur) » contient la ligne « SMS : faux fournisseur » : c'est normal tant que ce geste n'est pas fait.
- Vous avez la connexion SSH habituelle vers le serveur.
- Vous avez sous la main : les deux identifiants LAfricaMobile (ci-dessous), la liste des numéros de test, et le plafond que vous avez choisi.

### Où lire les identifiants

1. Ouvrir votre espace LAfricaMobile et vous connecter avec le compte d'ABI.
2. Ouvrir votre **profil**, puis l'onglet **« Accès API »**, section **« API SMS »**.
3. Vous y voyez deux valeurs : **ACCESS KEY** et **ACCESS PASSWORD**.

**Ce que l'équipe suppose, sans l'avoir confirmé :** ACCESS KEY est l'**identifiant** du compte (champ `accountid` de l'API) et ACCESS PASSWORD est le **mot de passe** (champ `password`). Cette correspondance n'est pas confirmée par LAfricaMobile. Vous le constaterez au premier envoi : si LAfricaMobile **refuse** l'envoi (le code n'arrive pas alors que le numéro est dans la liste), la correspondance est peut-être fausse, ou une valeur est mal recopiée. Le script ne peut pas le savoir : il n'appelle jamais LAfricaMobile. Dans ce cas, voir « En cas de problème » ; ne rien changer d'autre avant d'avoir regardé le journal.

Ne copiez ces deux valeurs nulle part ailleurs que dans la saisie du script (pas de message, pas de note, pas de capture d'écran).

### La liste des numéros

Chaque numéro s'écrit `+221` suivi de 9 chiffres, **sans espace** à l'intérieur. Vous pouvez en saisir plusieurs, séparés par une virgule ou un espace. **La liste saisie remplace la liste précédente** : en ajouter un, c'est les ressaisir tous. Ne mettez que des numéros de personnes qui sont d'accord (voir « Informer les testeurs »). La liste est une donnée personnelle : elle reste sur le serveur, jamais dans le dépôt.

## Avancement

- [ ] 1. Déploiement vert après la fusion (annotation jaune attendue)
- [ ] 2. Réglages saisis sur le serveur (étape 1)
- [ ] 3. Réglages pris par le cœur (étape 2)
- [ ] 4. Testeurs informés (étape 3)
- [ ] 5. Phrase de confirmation ajoutée à l'issue #353 (étape 4)

## 1. Saisir les réglages sur le serveur

1. Ouvrir une session sur le serveur, depuis le Terminal du Mac :

   ```sh
   ssh prenom@<ADRESSE>
   ```

2. Lancer le script, tel quel (une seule ligne) :

   ```sh
   sudo -u deploy bash /opt/fidju/infra/recette/coeur/saisir-sms.sh
   ```

3. Le script affiche d'abord l'état actuel (« absent » partout la première fois). Il pose ensuite quatre questions, dans cet ordre :

   | Question | Ce que vous tapez | Affichage |
   | --- | --- | --- |
   | Identifiant du compte LAfricaMobile | l'ACCESS KEY, puis une seconde fois pour contrôle | **rien ne s'affiche pendant la frappe** : c'est voulu |
   | Mot de passe du compte LAfricaMobile | l'ACCESS PASSWORD, puis une seconde fois | rien ne s'affiche |
   | Numéros de la liste fermée | les numéros `+221…`, puis une seconde fois | rien ne s'affiche |
   | Plafond d'envois réels par jour | un nombre entier d'au moins 1 | le nombre s'affiche (ce n'est pas un secret) |

   Pour chaque question, **Entrée seul veut dire « ne rien changer »**. La première fois, répondez aux quatre. Plus tard, vous ne répondez qu'à ce qui change.

4. Si une valeur n'est pas valide (numéro mal écrit, plafond à 0, deux saisies différentes, identifiant sans mot de passe), le script **s'arrête sans rien écrire** et dit pourquoi, sans répéter ce que vous avez tapé : relancer la commande.
5. À la fin, il affiche : « enregistré (aucune valeur n'est affichée) » puis l'état : identifiant « posé », mot de passe « posé », « 3 numéro(s) » (par exemple), plafond « 20 par jour » (par exemple) et « aucun SMS n'a été envoyé ».

Si le plafond que vous saisissez dépasse 80, le script le signale (le crédit d'essai est de 80 SMS) mais l'accepte : c'est votre décision.

Les valeurs sont écrites dans le dossier des secrets du serveur, que seul le compte `deploy` ouvre. Rien n'est écrit dans l'historique de commandes, ni dans les journaux.

## 2. Faire prendre les réglages par le cœur

Le cœur lit ses réglages quand il démarre : après la saisie, il faut le recréer. Deux façons, au choix :

- **Le plus simple : lancer le workflow « Recette »** (onglet **Actions**, **Recette**, **Run workflow**, branche `main`), comme pour un déploiement. La bascule est faite par le déploiement.
- **Tout de suite, sur le serveur** (même session) :

  ```sh
  sudo -u deploy bash /opt/fidju/infra/recette/coeur/saisir-sms.sh --appliquer
  ```

  Une minute environ. La dernière ligne est celle du cœur.

**Résultat attendu**, dans le résumé du déploiement (section « Administration des comptes (cœur) ») ou à la fin de la commande :

> SMS : LAfricaMobile, expéditeur Fidju (identifiants posés). Liste fermée : posée. Plafond quotidien : posé. Les envois réels partent vers les numéros de la liste, dans la limite du plafond.

L'expéditeur est « Fidju » (casse exacte, ADR 0062) et l'adresse de l'API est `https://lamsms.lafricamobile.com/api`, **d'après les exemples de la documentation de LAfricaMobile, non confirmée par eux** (ADR 0062, décision 5 : ABI doit la confirmer). Si LAfricaMobile vous en donne une autre, le dire à l'agent `devops` : c'est une valeur de `infra/recette/coeur/demarrer.sh`, à changer par pull request.

**Les autres résultats possibles**, tous sans SMS envoyé :

| Ligne du cœur | Ce que cela veut dire | Que faire |
| --- | --- | --- |
| « SMS : faux fournisseur (identifiants LAfricaMobile non posés… » | les deux identifiants sont absents (état d'avant) | refaire l'étape 1 |
| « SMS : ATTENTION, identifiants LAfricaMobile incomplets (identifiant : …, mot de passe : …) » | **un seul** des deux est posé. Le cœur reste sur le faux fournisseur plutôt que de planter la recette ; l'annotation jaune du déploiement le dit | relancer l'étape 1 et saisir le second (le script refuse de laisser un identifiant sans mot de passe, mais un fichier édité à la main peut l'avoir fait) |
| « SMS : LAfricaMobile … Liste fermée : ABSENTE … AUCUN SMS RÉEL ne partira » | les identifiants sont posés, mais la liste ou le plafond manque : **refus par défaut**, aucun SMS réel | saisir ce qui manque (étape 1) |
| « SMS : ATTENTION, liste fermée ou plafond quotidien mal formé ou illisible… » | un fichier a été modifié à la main | relancer l'étape 1 et ressaisir la liste et le plafond |

## 3. Informer les testeurs

**Chaque personne dont le numéro est dans la liste doit en être informée avant la saisie** (ADR 0062, décision 4). Un message du type, à adapter :

> Bonjour, pour tester l'application FIDJU en recette, ton numéro sera enregistré dans la liste des numéros autorisés à recevoir un vrai SMS de connexion. Il ne sert qu'à cela. Tu recevras des SMS de test envoyés par « Fidju » : ne donne jamais le code reçu à quelqu'un d'autre. Ton numéro est supprimé de la liste à la fin de la recette, et ton compte de recette aussi. Pour toute question ou pour sortir de la liste : écris-moi.

La liste ne contient que des numéros, **sans nom** : gardez de votre côté, hors dépôt, qui est derrière chaque numéro.

## 4. Phrase de confirmation

Ajouter à l'issue #353 une phrase du type : « Identifiants LAfricaMobile, liste fermée et plafond posés sur la recette ; le cœur annonce LAfricaMobile avec liste et plafond posés. » et rien d'autre. **Ne jamais** y écrire les identifiants, un numéro, ni une capture qui les montre (le script n'en affiche aucun). Vous pouvez écrire le plafond choisi, ce n'est pas un secret.

## Vérifier l'état à tout moment

```sh
sudo -u deploy bash /opt/fidju/infra/recette/coeur/saisir-sms.sh --etat
```

Il dit seulement ce qui est posé : « posé » ou « absent », le nombre de numéros, le plafond. Jamais une valeur.

## Changer plus tard (rotation, nouveau testeur, nouveau plafond)

Relancer la même commande de l'étape 1, et ne répondre qu'à ce qui change (Entrée pour le reste). Puis refaire l'étape 2. Exemples :

- **Nouveau mot de passe** (rotation, ou vous l'avez changé chez LAfricaMobile) : répondre seulement à « Mot de passe » ;
- **Ajouter ou retirer un testeur** : ressaisir la **liste entière** ;
- **Changer le plafond** : répondre seulement à la dernière question.

L'écriture est faite par remplacement complet du fichier : une coupure de la connexion ne laisse jamais un fichier à moitié écrit.

**Si vous pensez que le mot de passe a été vu** (collé dans un message, une capture…) : le **changer chez LAfricaMobile** (geste d'ABI, il n'y a pas de liste d'adresses IP qui limiterait un voleur : ADR 0062, décision 3), puis ressaisir le nouveau comme ci-dessus. En attendant, fermer la porte avec la commande d'urgence ci-dessous.

## À la fin de la recette : supprimer la liste

Les numéros des testeurs ne doivent pas rester sur le serveur. Quand la recette est finie :

```sh
sudo -u deploy bash /opt/fidju/infra/recette/coeur/saisir-sms.sh --supprimer-liste
```

Le script vide la liste et recrée le cœur (une minute) : plus aucun SMS réel ne peut partir (liste vide : refus par défaut). Les identifiants restent posés. Pensez aussi à supprimer les comptes de recette des testeurs (ADR 0062) et à les prévenir que c'est fait.

## Retour en arrière d'urgence : couper les envois réels

Si un SMS part vers un mauvais numéro, si le crédit fond trop vite, ou si vous soupçonnez le mot de passe :

```sh
sudo -u deploy bash /opt/fidju/infra/recette/coeur/saisir-sms.sh --couper
```

Le script **vide l'identifiant, le mot de passe et la liste**, puis recrée le cœur (une minute) : il repart sur le faux fournisseur, **aucun SMS réel ne part**. Le plafond est gardé. La ligne finale doit dire « SMS : faux fournisseur ». Pour reprendre ensuite : refaire les étapes 1 et 2 en saisissant tout (les identifiants ne sont plus sur le serveur).

Si le script dit que le cœur « garde l'ANCIEN réglage » (la recréation a échoué), les fichiers sont déjà vidés mais le cœur tourne encore avec les anciens : relancer `… saisir-sms.sh --appliquer`, et, si cela échoue encore, **arrêter le cœur** (plus rien ne s'envoie, mais la recette est indisponible) en attendant l'agent `devops` :

```sh
sudo -u deploy bash -c 'cd /opt/fidju/infra/recette && docker compose stop coeur'
```

**Si le script lui-même est inutilisable**, le même résultat à la main : vider les trois fichiers, puis recréer le cœur.

```sh
sudo -u deploy bash -c 'cd /opt/fidju/secrets && for f in fidju_sms_account_id fidju_sms_password fidju_sms_allowed_numbers; do : > "$f.neuf" && chmod 0444 "$f.neuf" && mv -f "$f.neuf" "$f"; done'
sudo -u deploy bash -c 'cd /opt/fidju/infra/recette && docker compose up -d --no-deps --force-recreate coeur'
```

Un déploiement fait pendant ce temps ne remet jamais les valeurs : il ne touche pas aux fichiers déjà remplis, ni aux fichiers vidés.

## Ce que ce geste ne couvre pas

- **L'ouverture de la route de demande de code** (`requestOtp`) : elle reste fermée côté cœur tant que ses limites ne sont pas posées dans la configuration de recette (ADR 0078 : 100 SMS par heure au total, 20 demandes par 15 minutes par adresse, durée minimale de réponse de 2 secondes) et tant que ses autres conditions (clé du ticket passager, limite de la vérification du code) ne sont pas réunies. Ce n'est pas l'objet de cette fiche : une suite est à prévoir. Sans elle, le cœur a LAfricaMobile mais l'app ne peut pas encore demander de code.
- **Le premier SMS de test** et le plan des envois réels (80 SMS au plus) : agent `qa`.
- **L'accusé de réception du SMS** et l'appel du solde (`/credits`) : non faits par le cœur (suites du back-end). Le script ne contrôle donc pas le crédit restant : à lire dans l'espace LAfricaMobile.
- **Confirmer l'adresse de l'API** auprès de LAfricaMobile : geste d'ABI (ADR 0062, décision 5).

## En cas de problème

| Constat | Cause probable | Que faire |
| --- | --- | --- |
| Le script s'arrête sur « absent : lancer d'abord un déploiement » | aucun déploiement de cette version n'a eu lieu (il crée les fichiers, vides) | lancer le workflow « Recette » depuis `main`, puis recommencer |
| Le script s'arrête sur « ne pas lancer ce script en root » | commande lancée sans `sudo -u deploy` | recopier la commande de l'étape 1 telle quelle |
| Le script s'arrête sur « dans un terminal » | la commande a été lancée par un autre programme, ou avec une entrée redirigée | la taper à la main dans la session SSH |
| « l'entrée n° 2 de la liste n'est pas au format… » | numéro mal écrit (espace dedans, `+221` oublié, 8 ou 10 chiffres) | ressaisir la liste ; seul le rang est indiqué, jamais le numéro |
| Un numéro de la liste ne reçoit pas de code | la route de demande de code est encore fermée (voir plus haut), ou le numéro n'est pas dans la liste, ou le plafond du jour est atteint (le compteur repart à zéro à minuit, heure de Dakar, et à chaque redémarrage du cœur) | regarder le journal (commande suivante) |
| Le code n'arrive pas, le journal montre un échec d'envoi | identifiants refusés par LAfricaMobile : la correspondance ACCESS KEY → identifiant et ACCESS PASSWORD → mot de passe est peut-être fausse (non confirmée), ou une valeur est mal recopiée, ou le crédit est épuisé | relire les valeurs dans l'espace LAfricaMobile, ressaisir (étape 1, puis 2) ; si l'échec persiste, prévenir l'agent `devops` |

Pour lire le journal du cœur sur les SMS (il ne contient ni le code, ni l'identifiant, ni le mot de passe, ni un numéro complet : seulement les deux derniers chiffres) :

```sh
sudo -u deploy bash -c 'cd /opt/fidju/infra/recette && docker compose logs --no-color --tail 100 coeur | grep -i "sms"'
```

Relisez avant de coller une ligne quelque part : ne collez rien que vous n'avez pas lu.
