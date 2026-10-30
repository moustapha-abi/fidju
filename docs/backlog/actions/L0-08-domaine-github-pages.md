# Site public : GitHub Pages et domaine fidju.sn, gestes du product owner

- Issue : #81 (story L0-08, ADR 0026 et 0029), échéance le 5 novembre 2026
- Gestes : Moustapha, product owner titulaire, seul (ADR 0029 : « Les agents préparent les valeurs ; le product owner titulaire les saisit »). Aucun agent ne fait les gestes de cette fiche dans GitHub (Pages, vérification du domaine, HTTPS), dans l'espace client OVHcloud ou dans la zone DNS, ni ne lance l'exécution `version_de_travail`. Toute délégation demanderait une nouvelle ADR qui remplace 0029 sur ce point
- Préparation : agent `devops` (workflow `.github/workflows/site.yml`, contrôles `infra/site/`)
- Durée : environ 30 minutes de gestes, puis jusqu'à 24 heures d'attente (propagation DNS et certificat HTTPS). **À commencer au plus tard le 3 novembre.**

Cette fiche ne contient aucun secret. La seule valeur qu'elle ne peut pas donner d'avance est celle de l'enregistrement TXT de vérification du domaine : GitHub la crée à l'étape 2.

Valeurs vérifiées le 29 octobre 2026 dans la documentation officielle de GitHub Pages : [gérer un domaine personnalisé](https://docs.github.com/en/pages/configuring-a-custom-domain-for-your-github-pages-site/managing-a-custom-domain-for-your-github-pages-site) et [vérifier un domaine](https://docs.github.com/en/pages/configuring-a-custom-domain-for-your-github-pages-site/verifying-your-custom-domain-for-github-pages).

## Avancement

- [ ] 1. Pages activé, source « GitHub Actions »
- [ ] 2. Domaine `fidju.sn` ajouté dans les réglages du **compte** GitHub, enregistrement TXT créé chez OVHcloud, domaine vérifié
- [ ] 3. Domaine personnalisé `fidju.sn` saisi dans les réglages Pages du **dépôt**
- [ ] 4. Zone DNS de `fidju.sn` : anciens enregistrements du site retirés, quatre A, quatre AAAA et le CNAME `www` créés ; messagerie intacte
- [ ] 5. Site publié (workflow « Site public »)
- [ ] 6. « Enforce HTTPS » coché
- [ ] 7. Contrôle `infra/site/verifier-en-ligne.sh` sans échec, sortie jointe à l'issue #81

L'ordre compte : la documentation de GitHub demande d'ajouter le domaine dans GitHub (étapes 2 et 3) **avant** de faire pointer le DNS vers GitHub (étape 4). Dans l'autre ordre, un tiers pourrait, pendant quelques minutes, publier son propre site sur `fidju.sn`.

## Où est géré le DNS de fidju.sn

D'après les informations du product owner titulaire, `fidju.sn` a été acheté et est géré chez **OVHcloud**. Les agents n'ont pas pu le contrôler : leur environnement ne fait aucune requête DNS. À confirmer au début de l'étape 2 : dans l'espace client OVHcloud, **Web Cloud > Noms de domaine > fidju.sn**, l'onglet **Zone DNS** doit exister et lister des serveurs DNS en `ovh.net`. Si le domaine n'y figure pas, s'arrêter et l'indiquer dans l'issue #81 : les valeurs restent les mêmes, seul l'écran change.

## 1. Activer GitHub Pages (dépôt)

Possible avant la fusion de la pull request.

1. Ouvrir https://github.com/moustapha-abi/fidju/settings/pages
2. Rubrique **Build and deployment**, champ **Source** : choisir **GitHub Actions**.
3. Ne rien choisir d'autre (pas de modèle de workflow proposé par GitHub : le dépôt a déjà le sien).

GitHub crée alors l'environnement `github-pages`, limité à la branche par défaut (`main`). Le dépôt reste privé ; le site publié, lui, est public.

## 2. Vérifier le domaine (compte GitHub)

La vérification protège le domaine : une fois `fidju.sn` vérifié pour le compte `moustapha-abi`, aucun autre compte GitHub ne peut publier sur `fidju.sn` ni sur ses sous-domaines directs (`www.fidju.sn`, `recette.fidju.sn`…), même si un enregistrement DNS pointe un jour vers GitHub par erreur.

1. Ouvrir https://github.com/settings/pages (réglages du **compte**, pas du dépôt : photo de profil > **Settings** > **Pages**, rubrique « Code, planning, and automation »).
2. Cliquer **Add a domain**, saisir `fidju.sn`, cliquer **Add domain**.
3. GitHub affiche un enregistrement TXT à créer. Son nom est de la forme `_github-pages-challenge-moustapha-abi.fidju.sn` ; sa valeur est une suite de caractères propre à ce domaine. Laisser cette page ouverte.
4. Dans l'espace client OVHcloud, **fidju.sn > Zone DNS > Ajouter une entrée > TXT** :
   - **Sous-domaine** : `_github-pages-challenge-moustapha-abi` (OVHcloud complète lui-même avec `.fidju.sn`) ;
   - **TTL** : laisser la valeur par défaut ;
   - **Valeur** : la valeur affichée par GitHub, copiée telle quelle.
5. Attendre quelques minutes (jusqu'à 24 heures selon GitHub), puis cliquer **Verify** sur la page GitHub. Si la page a été fermée : même adresse, menu « … » à droite du domaine, **Continue verifying**.
6. **Garder cet enregistrement TXT** dans la zone, même après la vérification (consigne de GitHub).

Contrôle depuis le Terminal du Mac :

```sh
dig _github-pages-challenge-moustapha-abi.fidju.sn +nostats +nocomments +nocmd TXT
```

## 3. Saisir le domaine personnalisé (dépôt)

1. Revenir sur https://github.com/moustapha-abi/fidju/settings/pages
2. Rubrique **Custom domain** : saisir `fidju.sn`, cliquer **Save**.
3. GitHub lance une vérification DNS, en échec tant que l'étape 4 n'est pas faite : c'est normal.

Le site est publié par un workflow : GitHub ne lit pas le fichier `site/CNAME` dans ce cas, c'est ce réglage qui compte. Le fichier `site/CNAME` reste dans le dépôt comme trace du domaine attendu ; le contrôle du workflow vérifie qu'il contient `fidju.sn`.

## 4. Zone DNS de fidju.sn (OVHcloud)

Écran : espace client OVHcloud, **Web Cloud > Noms de domaine > fidju.sn > Zone DNS**.

### 4.1 Avant de toucher à quoi que ce soit

- Faire une **capture de la zone entière** (ou bouton **Modifier en mode textuel**, copier le texte dans un fichier du Mac). Elle permet de revenir en arrière.
- Dans l'onglet **Redirection** du domaine, s'il existe une redirection web de `fidju.sn` ou de `www.fidju.sn` vers une autre adresse, la **supprimer** : OVHcloud la réalise par des enregistrements A et TXT qui entreraient en conflit avec GitHub.

### 4.2 Ne pas toucher : messagerie et recette

La boîte `contact@fidju.sn` est l'adresse des comptes Apple, Google Play et Wave. Les enregistrements suivants restent **tels quels** :

| Type | Nom | Rôle |
| --- | --- | --- |
| MX | `fidju.sn` (sous-domaine vide) | réception du courrier de `contact@fidju.sn` |
| TXT commençant par `v=spf1` | `fidju.sn` | autorisation d'envoi (SPF) |
| TXT ou CNAME de clé DKIM (nom contenant `_domainkey`) | | signature du courrier |
| TXT `_dmarc` | | politique DMARC |
| CNAME ou SRV `autodiscover`, `autoconfig`, `mail`, `smtp`, `imap`, `pop3` | | configuration des logiciels de messagerie |
| A `recette` | `recette.fidju.sn` | serveur de recette (fiche `L0-H6-serveur-ovh.md`, §7) |
| NS, SOA | | serveurs DNS du domaine |

Tous ces enregistrements portent sur d'autres noms ou d'autres types que ceux de GitHub Pages : ils ne sont pas en conflit. La seule précaution est de ne pas supprimer une ligne entière de la zone par erreur.

### 4.3 Retirer les anciens enregistrements du site

Supprimer **seulement** ces lignes, si elles existent :

- `A` et `AAAA` du nom `fidju.sn` (sous-domaine vide) : à la création d'un domaine, OVHcloud les fait pointer vers sa page d'attente ou vers un hébergement web ;
- `A`, `AAAA` ou `CNAME` du nom `www` ;
- un enregistrement générique `*` (joker) de type A, AAAA ou CNAME : GitHub déconseille fortement les enregistrements génériques, qui exposent à la prise de contrôle des sous-domaines.

Un nom qui porte un CNAME ne peut porter aucun autre enregistrement : si `www` a aussi un TXT, le signaler dans l'issue avant d'aller plus loin.

### 4.4 Créer les enregistrements de GitHub Pages

**Domaine principal `fidju.sn`** (champ « Sous-domaine » laissé **vide** dans OVHcloud) :

| Type | Sous-domaine | Valeur |
| --- | --- | --- |
| A | *(vide)* | `185.199.108.153` |
| A | *(vide)* | `185.199.109.153` |
| A | *(vide)* | `185.199.110.153` |
| A | *(vide)* | `185.199.111.153` |
| AAAA | *(vide)* | `2606:50c0:8000::153` |
| AAAA | *(vide)* | `2606:50c0:8001::153` |
| AAAA | *(vide)* | `2606:50c0:8002::153` |
| AAAA | *(vide)* | `2606:50c0:8003::153` |

**Sous-domaine `www`** :

| Type | Sous-domaine | Valeur |
| --- | --- | --- |
| CNAME | `www` | `moustapha-abi.github.io.` |

- Dans OVHcloud, saisir la cible du CNAME **avec le point final** : `moustapha-abi.github.io.` Sans ce point, OVHcloud ajoute `.fidju.sn` à la fin et l'enregistrement ne marche pas.
- La cible est le domaine du compte, **sans** le nom du dépôt (consigne de GitHub).
- TTL : la valeur par défaut convient.
- Avec les deux noms en place, GitHub redirige `www.fidju.sn` vers `fidju.sn`.

**Autorisations de certificat (CAA).** Si la zone contient déjà des enregistrements `CAA`, en ajouter un pour l'autorité qui délivre les certificats de GitHub Pages : type `CAA`, sous-domaine vide, valeur `0 issue "letsencrypt.org"`. S'il n'y a aucun `CAA`, ne rien ajouter.

### 4.5 Contrôle (Terminal du Mac)

```sh
dig +short fidju.sn A
dig +short fidju.sn AAAA
dig +short www.fidju.sn CNAME
dig +short fidju.sn MX
```

Attendu : les quatre adresses `185.199.10x.153`, les quatre adresses `2606:50c0:800x::153`, `moustapha-abi.github.io.`, et les mêmes serveurs de messagerie qu'avant (comparer avec la capture du 4.1). Selon GitHub, la propagation peut prendre jusqu'à 24 heures.

## 5. Publier le site

Le workflow « Site public » publie à chaque fusion sur `main` qui touche `site/`. Garde-fou de la revue conformité (R9) : **tant que la politique de confidentialité porte le bandeau « Version de travail » ou des passages entre crochets, il ne publie pas** ; l'exécution reste verte, avec un avertissement dans son résumé.

- **Version définitive** (crochets tranchés ou retirés, bandeau retiré, par une pull request validée) : la fusion publie le site.
- **Version de travail**, pour régler le domaine et obtenir le certificat sans attendre le texte définitif : seul le product owner titulaire lance cette exécution, après une décision écrite dans l'issue #81 ; aucun agent ne la lance. La page publiée porte `noindex` (non indexée par les moteurs de recherche). Onglet **Actions** > **Site public** > **Run workflow**, branche `main`, cocher **version_de_travail**, **Run workflow**. La page publiée porte alors le bandeau « Version de travail » et les passages surlignés. Ne pas donner son adresse à Apple, Google Play ni Wave avant la version définitive : `infra/site/verifier-en-ligne.sh` signale en échec une politique en ligne qui porte encore « Version de travail ».

Toute pull request qui modifie `site/confidentialite.html` porte le label `validation-humaine` (revue `conformite` et accord écrit du product owner titulaire avant fusion) : le workflow échoue sinon.

## 6. Imposer HTTPS

1. Sur https://github.com/moustapha-abi/fidju/settings/pages, attendre que la vérification DNS du domaine personnalisé soit verte.
2. Cocher **Enforce HTTPS**. La case peut rester grisée jusqu'à 24 heures, le temps que GitHub obtienne le certificat.

## 7. Contrôle final

Depuis le Terminal du Mac, dans le dossier du dépôt :

```sh
bash infra/site/verifier-en-ligne.sh
```

Il contrôle : accueil en HTTPS avec un certificat valide, `https://fidju.sn/confidentialite` (sans `.html`), redirection de HTTP vers HTTPS, redirection de `www`, page 404 du site, aucun cookie. Joindre sa sortie à l'issue #81.

## En cas de problème

| Symptôme | Cause probable | Que faire |
| --- | --- | --- |
| Le workflow échoue à l'étape « Déployer » avec une erreur 404 ou « Pages not enabled » | Étape 1 non faite | Faire l'étape 1, puis **Run workflow** sur `main` |
| Le workflow est vert mais rien n'est publié | Garde-fou de la version de travail | Voir l'étape 5 |
| « Domain does not resolve to the GitHub Pages server » dans les réglages | DNS pas encore propagé, ou ancien A d'OVHcloud resté en place | Contrôle 4.5 ; supprimer tout A ou AAAA du domaine principal qui n'est pas dans le tableau 4.4 |
| « Enforce HTTPS » reste grisé après 24 heures | Certificat refusé : CAA, ou ancien enregistrement en conflit | Contrôle 4.5 ; CAA (4.4) ; dans Settings > Pages, retirer puis ressaisir `fidju.sn` relance l'obtention du certificat |
| `contact@fidju.sn` ne reçoit plus de courrier | Ligne MX supprimée par erreur | Rétablir la ligne MX depuis la capture du 4.1 |
| `https://fidju.sn/confidentialite` répond 404 alors que `/confidentialite.html` répond | Comportement de GitHub Pages différent de celui attendu | Prévenir l'agent `devops`, qui ajoutera `site/confidentialite/index.html` |

## Retour arrière

- Dépublier : https://github.com/moustapha-abi/fidju/settings/pages > **Unpublish site** (ou **Source** sur « Disabled » selon l'écran).
- DNS : supprimer les enregistrements du 4.4 et rétablir ceux du 4.3 depuis la capture. Garder le TXT de vérification du 2.
