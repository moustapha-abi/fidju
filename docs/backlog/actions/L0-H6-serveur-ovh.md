# L0-H6 — Serveur cloud OVHcloud : commande du serveur de recette

- Issue : #15 (action humaine du lot 0, ADR 0008)
- Dernier geste : Moustapha, product owner titulaire, pour ABI (commande et paiement)
- Préparation : agent `devops`
- Décision du product owner titulaire, 25 octobre 2026 :
  - **recette** : OVHcloud VPS-2, datacenter de Gravelines, Ubuntu 24.04 LTS, commandé maintenant. **Remplacé le jour même par une instance Public Cloud d2-8**, la gamme VPS étant en rupture partout en Europe (voir « Serveur de recette en service » ci-dessous) ;
  - **production** : VPS-3, commandé plus tard, avant l'ouverture du pilote ;
  - **sauvegardes de la base** : OVHcloud Object Storage (S3), dans une autre région que le serveur ;
  - **domaine** : `fidju.sn`, avec `recette.fidju.sn` pour la recette.
- Localisation : le dossier de conception et l'ADR 0004 préféraient Marseille, mais les VPS ne sont proposés qu'à Gravelines et à Strasbourg. Gravelines est retenu. L'ADR 0004 dit « de préférence » : ce choix ne la contredit pas.

Cette fiche ne contient ni secret, ni mot de passe, ni adresse IP réelle. Les prix sont les **prix affichés, à vérifier à la commande**.

## Serveur de recette en service

Le VPS-2 n'a pas pu être commandé : la gamme VPS était en rupture de stock partout en Europe. Décision du product owner titulaire du 25 octobre 2026 : la recette tourne sur une instance OVHcloud Public Cloud, créée le même jour.

| | Instance de recette |
| --- | --- |
| Produit | OVHcloud Public Cloud, instance d2-8 |
| Ressources | 4 vCores, 8 Go de mémoire, disque de 50 Go (gabarit d2-8, à vérifier dans l'espace client) |
| Localisation | Gravelines, région GRA11 (France) |
| Système | Ubuntu 24.04 LTS, compte livré `ubuntu` |
| Facturation | horaire. Le passage au forfait mensuel, s'il est proposé dans l'espace client, est à comparer |
| Réseau | adresse IP publique de base de l'instance, transmise hors dépôt |
| Sauvegarde de l'instance | sauvegarde automatisée, rotation de 7 copies, facturée au volume stocké (prix affiché à vérifier) |
| Créée le | 25 octobre 2026 |

Différences avec le VPS prévu :

- La sauvegarde automatisée de l'instance est une fonction de Public Cloud. Elle ne passe pas par l'agent invité QEMU, dont dépend celle d'un VPS. Le script installe quand même l'agent : il est sans effet ici, et inoffensif.
- Le disque est plus petit (50 Go au lieu de 75). L'estimation de la section 1, environ 30 Go, tient.
- Le projet Public Cloud, que demande Object Storage (section 5, étape 1), existe déjà.
- Le premier essai du script sur cette instance a révélé un défaut, corrigé depuis. Ubuntu 24.04 active SSH par socket (`ssh.socket`), et le dossier `/run/sshd` n'existe pas tant que sshd n'a pas tourné. Le script le crée désormais avant `sshd -t`, puis fait relire la configuration à sshd, socket ou non.

## Avancement

Préparation (agent) :

- [x] Dimensionnement de la recette et de la production (section 1)
- [x] Gamme et région OVHcloud en Europe, coût mensuel, sauvegardes (sections 1 et 5)
- [x] Bon de commande prêt à valider (section 3)
- [x] Script de préparation du serveur : `infra/scripts/preparer-serveur.sh` (section 6)
- [x] Enregistrements DNS de `recette.fidju.sn` préparés (section 7)

Gestes humains :

- [ ] Clé SSH générée par la personne d'ABI qui administrera le serveur, clé publique remise à Moustapha (section 2)
- [x] Serveur de recette créé le 25 octobre 2026 : instance Public Cloud d2-8 à Gravelines, à la place du VPS-2 en rupture (voir « Serveur de recette en service »)
- [ ] Adresse IPv4 et identifiant transmis hors dépôt (section 4)
- [ ] Serveur préparé par le script, contrôle `--verifier` sans échec (section 6)
- [ ] Enregistrement DNS `recette.fidju.sn` créé (section 7)
- [ ] Accord de traitement des données d'OVHcloud récupéré pour le registre et le dossier CDP (section 8)

## 1. Offre et dimensionnement

Tableau établi pour la commande prévue. La recette tourne finalement sur une instance Public Cloud d2-8 (section « Serveur de recette en service ») ; l'estimation de la mémoire et du disque vaut pour elle.

| | Recette (prévue) | Production |
| --- | --- | --- |
| Offre | VPS-2 | VPS-3 |
| Processeur, mémoire, disque | 4 vCores, 8 Go, 75 Go NVMe | 6 vCores, 12 Go, 100 Go |
| Localisation | Gravelines (France) | Gravelines (France), à confirmer à la commande |
| Système | Ubuntu 24.04 LTS | Ubuntu 24.04 LTS |
| Sauvegarde du serveur | sauvegarde automatisée incluse, une par jour, gardée 24 heures | idem, option premium (7 jours) à étudier |
| Sauvegarde de la base | à fixer avec la story des sauvegardes (section 5) | pgBackRest vers Object Storage, autre région, chiffrée |
| Prix | environ 5 600 FCFA par mois, prix affiché sur la page OVHcloud Sénégal, à vérifier à la commande | prix affiché à relever à la commande |
| Quand | maintenant | avant l'ouverture du pilote |

Estimation de la mémoire en recette (à mesurer après installation) :

| Service | Mémoire estimée |
| --- | --- |
| PostgreSQL 17, PostGIS, TimescaleDB | 1 Go |
| Keycloak 26 | 0,7 à 1 Go |
| Cœur Spring Boot | 0,7 à 1 Go |
| OSRM, extrait Sénégal et Gambie | 0,5 Go en service ; 1,5 à 2 Go pendant la préparation des données, ponctuelle |
| Frontal HTTPS et back-office | 0,1 Go |
| Supervision : Prometheus, Grafana, Loki | 1 Go |
| Système | 0,5 Go |
| **Total** | **5 à 6 Go**, sur 8 Go, plus 2 Go de fichier d'échange créés par le script |

Supervision : la ligne de 1 Go est partagée entre Prometheus, plafonné à **256 Mo** (`mem_limit`, ADR 0095), et, plus tard, Grafana et Loki (768 Mo restants). Consommation réelle de Prometheus en recette : **à mesurer après le premier déploiement** (`sudo -u deploy docker stats --no-stream fidju-recette-prometheus-1`) et à reporter ici. Pendant une préparation OSRM (3 Go au plus, ponctuelle), la somme des plafonds et du système dépasse les 8 Go et s'appuie sur le fichier d'échange.

Disque en recette : environ 30 Go sur 75 (système, images Docker, données OSRM, base de recette, journaux et métriques à durée bornée).

La sauvegarde automatisée du serveur est une copie du serveur entier : gardée un jour sur un VPS, sept copies en rotation sur l'instance de recette. Elle dépanne après une fausse manœuvre sur le système. Elle ne remplace pas la sauvegarde de la base par pgBackRest, la seule qui permette une restauration à un instant donné (dossier §10).

Latence : Gravelines ajoute quelques dizaines de millisecondes par rapport à Marseille vers le Sénégal. C'est sans effet pour une application de ce type. Une mesure depuis Ziguinchor (commande `ping`) sera faite après la livraison.

## 2. Avant la commande : la clé SSH

Le serveur ne s'ouvre qu'avec une clé SSH, jamais avec un mot de passe. Une clé SSH va par paire :

- la **clé privée** reste sur le poste de son titulaire. Elle ne s'envoie jamais, à personne, par aucun canal ;
- la **clé publique** se donne sans risque. C'est elle qu'on colle à la commande.

**Qui la génère** : la personne d'ABI qui administrera le serveur, sur son propre poste. Une deuxième personne peut générer la sienne : deux administrateurs valent mieux qu'un. Chacun aura son compte nominatif sur le serveur.

**Comment** (macOS, Linux, ou Windows 10 et plus dans PowerShell) :

```sh
ssh-keygen -t ed25519 -a 100 -C "prenom@fidju-recette" -f ~/.ssh/fidju_recette
```

- Choisir une phrase de passe quand elle est demandée, et la garder pour soi.
- Deux fichiers sont créés : `fidju_recette`, la clé privée, qui reste sur le poste ; `fidju_recette.pub`, la clé publique, une seule ligne qui commence par `ssh-ed25519`.
- Envoyer à Moustapha **uniquement le contenu de `fidju_recette.pub`**.
- Lire l'empreinte de la clé, `ssh-keygen -lf ~/.ssh/fidju_recette.pub`, et la comparer avec Moustapha par téléphone. On s'assure ainsi que la clé reçue est la bonne.

**Signal d'alerte** : un texte qui commence par `-----BEGIN OPENSSH PRIVATE KEY-----` est une clé privée. Ne pas la coller, ne pas la faire suivre. Si elle a été envoyée, son titulaire en génère une nouvelle.

## 3. La commande, écran par écran

Marche à suivre pour un VPS : elle reste valable pour le VPS-3 de production, et pour la recette si elle passe un jour sur un VPS-2.

Avant de commencer, vérifier que la double authentification est active sur le compte client OVHcloud d'ABI. Ce compte donne la main sur tous les serveurs.

1. Sur la page VPS d'OVHcloud Sénégal (prix en FCFA), choisir **VPS-2** et cliquer sur « Commander ».
2. **Localisation** : **Gravelines** (France), parfois noté GRA. Ne pas prendre de Local Zone : la sauvegarde automatisée n'y est pas disponible.
3. **Système** : **Ubuntu 24.04 LTS**, distribution seule, sans application préinstallée. Docker sera installé par le script depuis le dépôt officiel de Docker.
4. **Clé SSH** : si l'écran propose d'ajouter une clé SSH, coller la clé publique reçue (la ligne `ssh-ed25519 …`), après la vérification de l'empreinte. Sinon, voir la section 4, cas B.
5. **Options**, à cocher ou à laisser :

   | Option | Choix pour la recette |
   | --- | --- |
   | Sauvegarde automatisée standard (une par jour, gardée 24 heures) | **Garder**, elle est incluse |
   | Sauvegarde automatisée premium (7 jours) | Ne pas cocher |
   | Snapshot (sauvegarde manuelle) | Ne pas cocher |
   | Disque additionnel, stockage externe | Ne pas cocher |
   | Adresse IP additionnelle | Ne pas cocher |
   | Licence Windows, cPanel, Plesk ou autre panneau | Ne pas cocher |
   | Load balancer, bases de données Web Cloud | Ne pas cocher |
   | Services professionnels, infogérance | Ne pas cocher |

6. **Durée d'engagement**, à vérifier à la commande. Le prix affiché (environ 5 600 FCFA par mois) peut supposer un engagement de plusieurs mois. Lire la ligne « engagement » du récapitulatif. Recommandation : sans engagement, ou l'engagement le plus court, si l'écart de prix est faible ; au-delà, le choix revient à Moustapha.
7. **Récapitulatif** : vérifier le montant, hors taxes ou toutes taxes, et la périodicité mensuelle. Vérifier aussi le renouvellement automatique et le moyen de paiement. Puis payer.
8. Après la livraison, nommer le serveur `fidju-recette` dans l'espace client. Ce nom d'affichage facilite les échanges avec le support.

## 4. Après la livraison : ce qui se transmet, et comment

OVHcloud envoie un e-mail de livraison. Il contient l'adresse IPv4, l'identifiant (`ubuntu`) et, si aucune clé n'a été ajoutée, un lien vers un mot de passe temporaire.

**À transmettre** à la personne d'ABI qui administre le serveur : **l'adresse IPv4 et l'identifiant `ubuntu`, rien d'autre**. Canal : message direct (WhatsApp, Signal ou e-mail).

**Ne jamais transmettre** :

- ni le lien du mot de passe, ni le mot de passe ;
- ni l'e-mail de livraison transféré tel quel ;
- ni les accès au compte OVHcloud.

**Hors dépôt** : rien de tout cela ne va dans GitHub, ni issue, ni pull request, ni commentaire, ni dans le rapport quotidien. Dans l'issue #15, une ligne suffit : « Serveur de recette livré le JJ/MM ». Pas d'adresse.

**Cas A, la clé a été ajoutée à la commande** : rien d'autre à faire. L'administrateur se connecte par `ssh ubuntu@<adresse IPv4>`.

**Cas B, la clé n'a pas pu être ajoutée** :

1. Dans l'espace client, sur le VPS, utiliser « Réinstaller ». Choisir Ubuntu 24.04 et ajouter la clé SSH, si l'écran le propose. Sur un serveur neuf, la réinstallation ne perd rien.
2. À défaut, ne pas transmettre le mot de passe. Prévoir un appel de quinze minutes. Moustapha ouvre lui-même le lien et se connecte depuis son terminal : `ssh ubuntu@<adresse IPv4>`. Il change le mot de passe temporaire, comme demandé à la première connexion. Puis il colle la commande ci-dessous, où l'administrateur aura mis sa propre clé publique entre les apostrophes.

```sh
mkdir -p ~/.ssh && chmod 700 ~/.ssh && echo 'ssh-ed25519 AAAA… prenom@fidju-recette' >> ~/.ssh/authorized_keys && chmod 600 ~/.ssh/authorized_keys
```

En cas de blocage d'accès, le serveur reste joignable par la console KVM de l'espace client OVHcloud, sans SSH.

## 5. Sauvegardes de la base : prérequis Object Storage

À faire **au moment de la production**. Chaque étape qui crée une ressource facturée ou un secret est un geste humain.

1. **Projet Public Cloud** OVHcloud, rattaché au compte client : Object Storage en dépend. Il existe déjà, puisque l'instance de recette y a été créée le 25 octobre 2026. Garder un projet distinct pour la production est à décider avec la commande de production. La facturation est à l'usage, aux prix affichés à vérifier.
2. **Conteneur S3, classe Standard, dans une autre région que le serveur** : recommandation **Strasbourg** (SBG). Deux raisons : environ 500 km séparent Strasbourg de Gravelines ; et la copie reste en France, ce qui n'ajoute aucun pays au dossier de transfert de la CDP. Nom proposé : `fidju-prod-pgbackrest`.
3. **Chiffrement côté OVHcloud** (clés gérées par OVHcloud), si l'écran le propose à la création du conteneur : l'activer. Il s'ajoute au chiffrement de pgBackRest, il ne le remplace pas.
4. **Utilisateur S3 dédié à pgBackRest**, avec des droits limités à ce conteneur. Sa clé d'accès et sa clé secrète sont créées dans l'espace client et rangées dans le coffre du serveur, jamais dans le dépôt.
5. **Chiffrement par pgBackRest** (`repo1-cipher-type=aes-256-cbc`). La phrase de chiffrement est générée par un humain, par exemple `openssl rand -base64 48`. Elle est rangée à deux endroits : dans le coffre du serveur, et dans un gestionnaire de mots de passe hors du serveur. Sans elle, les sauvegardes sont illisibles ; c'est aussi ce qu'exige le registre (T10 : « clé hors du serveur sauvegardé »).
6. **Protection contre l'effacement** (versionnage, verrouillage des objets) : à étudier avec la story des sauvegardes. Le but : qu'une intrusion sur le serveur ne puisse pas effacer les sauvegardes. Le verrouillage se choisit à la création du conteneur.
7. **Valeurs à reporter dans la configuration pgBackRest**, sans secret : point d'accès `s3.sbg.io.cloud.ovh.net` (à vérifier dans l'espace client), région `sbg`, nom du conteneur. La durée de conservation est à décider ; la proposition est de 30 jours glissants (registre §8, décision M6).

Pour la recette, le critère de sortie du lot 1 est : « Sauvegarde et restauration de la base testées en recette ». pgBackRest doit donc tourner aussi en recette, sur des données fictives. Deux options sont possibles : un dépôt local sur le VPS, ou un petit conteneur de recette dans la même région de sauvegarde. Elles seront tranchées avec la story des sauvegardes. La seconde option teste la même chaîne que la production.

## 6. Préparation du serveur par le script

Une fois l'accès SSH ouvert, la personne d'ABI qui administre le serveur lance le script depuis son poste. Mode d'emploi : `infra/README.md`, section « Serveur de recette ».

```sh
scp infra/scripts/preparer-serveur.sh ubuntu@<adresse IPv4>:
ssh ubuntu@<adresse IPv4>
sudo env FIDJU_ADMIN_USER=prenom FIDJU_HOSTNAME=fidju-recette bash preparer-serveur.sh
```

Le script fait les opérations suivantes :

- il crée le compte nominatif `prenom`, avec `sudo`, et y reprend la clé ajoutée à la commande ;
- il refuse la connexion root et la connexion par mot de passe en SSH ;
- il active le pare-feu, qui n'ouvre que les ports 22, 80 et 443 ;
- il installe fail2ban et active les mises à jour de sécurité automatiques ;
- il règle le serveur sur l'heure UTC ;
- il installe Docker et le plugin compose depuis le dépôt officiel, et crée un fichier d'échange de 2 Go.

Avant de fermer la session, ouvrir un second terminal et vérifier la connexion avec `ssh prenom@<adresse IPv4>`. Puis lancer le contrôle : `sudo env FIDJU_ADMIN_USER=prenom bash preparer-serveur.sh --verifier`, qui ne doit afficher aucun échec. Le nom du compte est obligatoire : c'est lui que le contrôle vérifie (présent, actif, droits `sudo`, clé SSH). Un compte par administrateur : lancer le contrôle pour chacun.

Redémarrage : si une mise à jour l'a demandé (fichier `/var/run/reboot-required`), le dernier message du script conseille de redémarrer et liste les paquets concernés. Lancer `sudo reboot` à un moment sans essai en cours, puis relancer le contrôle : `sudo env FIDJU_ADMIN_USER=prenom bash preparer-serveur.sh --verifier`.

## 7. DNS de `recette.fidju.sn`

À créer dans la zone DNS de `fidju.sn`, chez le bureau d'enregistrement ou l'hébergeur DNS du domaine (à confirmer : là où `fidju.sn` a été acquis, ADR 0017).

| Nom | Type | Valeur | TTL |
| --- | --- | --- | --- |
| `recette` (soit `recette.fidju.sn`) | A | adresse IPv4 du VPS, transmise hors dépôt | 300 secondes au début, 3600 une fois l'adresse stable |

- Un seul nom pour l'instant. Si l'architecte prévoit des noms séparés (Keycloak, back-office), ils s'ajoutent comme autres enregistrements A vers la même adresse.
- Pas d'enregistrement AAAA (IPv6) pour l'instant. Il s'ajoutera quand l'IPv6 du VPS sera configurée et contrôlée.
- Facultatif : un DNS inverse `recette.fidju.sn` sur l'adresse du VPS, à régler dans l'espace client OVHcloud.
- Vérification : `dig +short recette.fidju.sn A` renvoie l'adresse du VPS. Le certificat HTTPS (Let's Encrypt) sera obtenu par le frontal de la recette, dans sa story. Il exige cet enregistrement et le port 80 ouvert.

## 8. Ce qui reste pour la production

1. **Commander le VPS-3** avant l'ouverture du pilote : mêmes sections 2 à 4, mêmes options. Le prix est le prix affiché à relever à la commande. Si la gamme VPS est encore en rupture, une instance Public Cloud de taille équivalente est possible, comme pour la recette. Ce choix revient au product owner titulaire.
2. **Titulaire du compte OVHcloud de production**, à trancher : ABI, ou Kanuuren SUARL comme pour les stores et le paiement (ADR 0017). Le titulaire signe l'accord de traitement des données avec OVHcloud et reçoit les factures.
3. **Accord de traitement des données d'OVHcloud**, à récupérer dans l'espace client pour le registre (§3) et le dossier CDP.
4. **Chiffrement des disques au repos.** Le dossier (§8) et le registre (§7) l'exigent. À notre connaissance, l'offre VPS ne propose pas d'option de chiffrement du disque (à vérifier). Choix à arbitrer avec l'architecte et l'agent `conformite`. Première option : un volume chiffré (LUKS) pour les données, à déverrouiller à la main après chaque redémarrage. Seconde option : chiffrement applicatif des fichiers sensibles (déjà prévu pour le dossier chauffeur) et sauvegardes chiffrées. La formulation du dossier CDP suivra le choix.
5. **Object Storage** : section 5.
6. **Sauvegarde automatisée premium** (7 jours) sur le VPS de production : en complément de pgBackRest, pas à sa place. Prix affiché à vérifier.
7. **Nom de domaine de production** (par exemple `api.fidju.sn`) et ses enregistrements DNS.
8. **Préparation par le script**, exécutée par un humain : aucun agent ne modifie le serveur de production (règles communes, « Points de contrôle humains »).
9. **Mises à jour documentaires**, à confier aux agents responsables :
   - `conformite` : lieu d'hébergement (Gravelines, France) et lieu de la copie de sauvegarde (Strasbourg, France), dans le registre (§1, §3, §4, T10) et le dossier CDP ;
   - `architecte` : dossier de conception §10, qui mentionne encore Marseille ;
   - `product-owner` : une ADR qui consigne le choix de Gravelines et de la région de sauvegarde, si le product owner titulaire le souhaite.
