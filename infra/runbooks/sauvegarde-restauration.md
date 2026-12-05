# Sauvegarde et restauration de la base PostgreSQL

Fiche de la story L1-OPS-01, partie 1 (issue #469). Source : dossier de conception §10 (« sauvegarde quotidienne et restauration à un instant donné (pgBackRest), test de restauration mensuel »), registre des traitements T10, action L0-H6 section 5.

État : les scripts, l'extension compose de la recette et le test automatique sont livrés (partie 1, PR #470). **Partie 2 (ADR 0074) : le déploiement de la recette charge l'extension** dès que le secret `pgbackrest_cipher_pass` est posé sur le serveur ; **il ne l'est pas tant qu'un humain n'a pas fait les gestes de la section 9** (secret, minuterie, premier test de restauration). Sans le secret, la recette se déploie comme avant, sans sauvegarde, et le journal du job « Recette » et son résumé le disent. La production n'est pas traitée ici (conteneur pgBackRest séparé, ADR 0074 décision 5).

## 1. Principe

- **Archivage continu des WAL** : PostgreSQL pousse chaque segment de journal terminé vers le dépôt pgBackRest (`archive_mode=on`, `archive_command` = `pgbackrest.sh archive-push`). C'est ce qui permet de restaurer à un instant donné.
- **Sauvegardes** : complète, différentielle (depuis la dernière complète) ou incrémentale (depuis la dernière sauvegarde). La sauvegarde **quotidienne** du dossier de conception est une **sauvegarde complète chaque nuit** (ADR 0074, décision 2), lancée par une minuterie (section 6).
- **Restauration à un instant donné** : pgBackRest restaure la dernière sauvegarde qui précède l'instant, puis rejoue les WAL jusqu'à cet instant.
- **Chiffrement** : `repo1-cipher-type=aes-256-cbc`. Sans la phrase de chiffrement, le dépôt est illisible, y compris pour OVHcloud.
- **Conservation** : en jours, par `repo1-retention-full-type=time` ; les sauvegardes différentielles, incrémentales et les WAL expirent avec leur sauvegarde complète.
- **Dépôt** : `posix` (volume local) ou `s3` (OVHcloud Object Storage), au choix de la configuration.
- **Aucun fichier `pgbackrest.conf`** : les variables `FIDJU_BACKUP_*` sont traduites en options pgBackRest par `infra/recette/postgres/pgbackrest-env.sh`. Aucun secret n'est écrit sur disque ni affiché. La même traduction sert à l'archivage, aux sauvegardes et aux restaurations. pgBackRest ne recopie pas la phrase dans la `restore_command` qu'il écrit : en mode `essai`, le serveur jetable hérite de l'environnement du script ; en mode `en-place`, la `restore_command` est imposée (`--recovery-option`) sur `bash /opt/fidju/pgbackrest/pgbackrest.sh archive-get`, que le conteneur `postgres` redémarré exécute avec ses propres variables `FIDJU_BACKUP_*`.
- **Version de pgBackRest** : celle de l'image PostgreSQL, elle-même épinglée (`timescale/timescaledb-ha:pg17.11-ts2.30.2`, et par empreinte en recette). `infra/recette/postgres/sauvegarde.sh version` l'affiche ; le test automatique l'écrit dans son compte rendu. Changer d'image change pgBackRest : relire ce document et relancer le test.

## 2. Fichiers

| Fichier | Rôle |
| --- | --- |
| `infra/recette/postgres/pgbackrest-env.sh` | traduction des variables `FIDJU_BACKUP_*` en options pgBackRest ; refuse de continuer sans durée de conservation ni phrase de chiffrement |
| `infra/recette/postgres/pgbackrest.sh` | lance pgBackRest avec ces options (archivage des WAL, sauvegardes) |
| `infra/recette/postgres/sauvegarde.sh` | commandes pour l'opérateur : `initialiser`, `complete`, `differentielle`, `incrementale`, `verifier`, `info`, `expirer`, `version` |
| `infra/recette/postgres/restaurer-pgbackrest.sh` | restauration, dans un conteneur jetable (`essai`) ou sur place (`en-place`) |
| `infra/recette/postgres/initdb/200-pgbackrest.sh` | crée la stanza au premier démarrage d'un volume vide (sans bloquer si elle échoue) |
| `infra/recette/postgres/pgbackrest.env.example` | variables, valeurs de **développement** publiques |
| `infra/docker-compose.yml` | pile de développement : archivage, dépôt, services de restauration |
| `infra/recette/compose.sauvegarde.yaml` | extension de la recette (dépôt local), chargée par le déploiement quand le secret est posé ; `archive_timeout=300` |
| `infra/recette/compose.sauvegarde-s3.yaml` | variante Object Storage, préparée pour la production, non chargée en recette |
| `infra/recette/choisir-fichiers-compose.sh` | lu par `deployer.sh` : extension chargée si `pgbackrest_cipher_pass` est présent et non vide, sinon pile seule et avertissement |
| `infra/recette/sauvegarde/` | minuterie nocturne : `fidju-sauvegarde.service`, modèle `fidju-sauvegarde.timer.modele`, `installer-minuterie.sh HH:MM` (geste humain) |
| `infra/scripts/tester-restauration-pgbackrest.sh` | test de bout en bout, lancé en CI |

Les scripts de `infra/recette/postgres/` sont dans l'archive que le déploiement envoie au serveur ; c'est la raison de leur emplacement.

## 3. Variables

Aucune valeur de ce tableau n'est écrite dans les scripts, sauf `archive_timeout=300` (ADR 0074) dans `compose.sauvegarde.yaml` et la durée de 28 jours dans le workflow « Recette ». Le développement lit `infra/recette/postgres/pgbackrest.env.example` (valeurs publiques, données fictives). La recette et la production n'en reprennent rien : phrase et clés S3 sont des fichiers secrets (variables `*_FILE`), posés par un humain hors du dépôt.

| Variable | Obligatoire | Rôle |
| --- | --- | --- |
| `FIDJU_BACKUP_RETENTION_DAYS` | oui | Jours de conservation, traduits en `repo1-retention-full-type=time` et `repo1-retention-full=<jours>`. **28 en recette** (ADR 0076, décision 4, qui remplace la décision 3 de l'ADR 0074), écrit dans `.env` par le workflow « Recette ». Avec une complète par nuit, une donnée supprimée sort des sauvegardes en 30 jours au plus (28 jours plus l'intervalle d'une nuit entre deux complètes), plus une nuit par sauvegarde manquée. À vérifier avec `postgres/sauvegarde.sh info` lors du premier test mensuel (section 8). La politique publiée (« 30 jours glissants ») n'est pas modifiée par ce document. La valeur d'essai du développement (`pgbackrest.env.example`) est indépendante. Entier d'au moins 1, sinon le script refuse de tourner. |
| `FIDJU_BACKUP_CIPHER_PASS` ou `FIDJU_BACKUP_CIPHER_PASS_FILE` | l'une des deux | Phrase de chiffrement. En recette et en production : le fichier, jamais la variable. |
| `FIDJU_BACKUP_REPO_TYPE` | non (`posix`) | `posix` ou `s3`. |
| `FIDJU_BACKUP_REPO_PATH` | non (`/var/lib/pgbackrest`) | Dossier du dépôt (posix, point de montage du volume) ou préfixe dans le conteneur (s3). |
| `FIDJU_BACKUP_S3_ENDPOINT`, `FIDJU_BACKUP_S3_REGION`, `FIDJU_BACKUP_S3_BUCKET` | si `s3` | Point d'accès, région et nom du conteneur Object Storage. Sans valeur dans le dépôt : à relever dans l'espace client OVHcloud (L0-H6 section 5). |
| `FIDJU_BACKUP_S3_KEY[_FILE]`, `FIDJU_BACKUP_S3_KEY_SECRET[_FILE]` | si `s3` | Clé d'accès et clé secrète de l'utilisateur S3 dédié à pgBackRest : fichiers secrets. |
| `FIDJU_BACKUP_S3_URI_STYLE` | non | `host` ou `path`, sinon défaut de pgBackRest. |
| `FIDJU_BACKUP_STANZA` | non (`fidju`) | Nom de la stanza. |
| `FIDJU_BACKUP_PGDATA` | non (`PGDATA` de l'image) | Dossier de données. |

## 4. Développement : sauvegarder, restaurer, tester

La pile de développement archive ses WAL dès `docker compose up` ; sur un volume neuf, la stanza est créée au premier démarrage. Depuis la racine du dépôt :

```sh
infra/recette/postgres/sauvegarde.sh initialiser     # stanza + contrôle (sans effet si tout est en place)
infra/recette/postgres/sauvegarde.sh complete        # sauvegarde complète (--start-fast : sans attendre le checkpoint)
infra/recette/postgres/sauvegarde.sh incrementale
infra/recette/postgres/sauvegarde.sh info            # sauvegardes et WAL archivés
infra/scripts/tester-restauration-pgbackrest.sh      # test de bout en bout, avec nettoyage
```

Un volume de développement antérieur à cette story n'a pas de stanza : `initialiser` la crée. Tant qu'elle manque, l'archivage échoue et le journal de PostgreSQL le dit (les WAL attendent dans `pg_wal`).

### Le test automatique

`infra/scripts/tester-restauration-pgbackrest.sh` (job CI « Sauvegarde et restauration pgBackRest », à chaque pull request qui touche `infra/`) :

1. crée la stanza et contrôle l'archivage ;
2. crée une base jetable avec une table `flyway_schema_history` fictive et une table `temoin` ;
3. sauvegarde complète, témoin A, sauvegarde incrémentale, témoin C, instant visé T, témoin B ;
4. contrôle l'archivage du dernier WAL, puis que le dépôt est chiffré et contient les deux sauvegardes ;
5. restaure **à T** dans un conteneur jetable : A (dans l'incrémentale) et C (rejoué depuis les WAL) présents, **B absent**, `flyway_schema_history` présente, extensions `postgis` et `timescaledb` présentes ;
6. contrôle inverse : le dernier état contient B ;
7. restauration **sur place** : arrête `postgres`, restaure la base de développement à T avec `postgres-reprise`, redémarre, vérifie A et C présents et B absent (la `restore_command` passe par `pgbackrest.sh`, donc reçoit la phrase). **Ce passage remplace la base de développement par son état de T** : sans conséquence en CI, à savoir sur un poste ;
8. supprime la base jetable. Code de retour non nul au moindre constat d'échec. Aucun mot de passe n'est affiché.

## 5. Sauvegarde manuelle (recette ou serveur)

Sur le serveur de recette, une fois les sauvegardes activées (section 9), compte `deploy`, dans `/opt/fidju/infra/recette` :

```sh
export COMPOSE_FILE=compose.yaml:compose.sauvegarde.yaml   # ajouter :compose.sauvegarde-s3.yaml pour le dépôt S3 (production)
postgres/sauvegarde.sh complete
postgres/sauvegarde.sh info
```

## 6. Planification quotidienne (geste humain)

Rien n'est planifié par le déploiement : la minuterie s'installe une fois, par un administrateur (root) sur le serveur de recette. Les fichiers sont dans `infra/recette/sauvegarde/` et arrivent sur le serveur avec le déploiement, dans `/opt/fidju/infra/recette/sauvegarde/`.

**Heure.** L'ADR 0074 la confie à `devops`, hors des heures d'exploitation. Les heures d'exploitation de FIDJU ne sont écrites nulle part dans `docs/` : l'heure n'est donc pas fixée dans le dépôt (question ouverte 1, section 10). Elle se donne en argument, en UTC (au Sénégal, UTC et heure locale coïncident). Proposition de `devops`, à confirmer par le product owner : **03:00**, au creux de la nuit pour un service de transport de jour, loin des déploiements (déclenchés par une fusion, donc dans la journée) et des purges du cœur (minuit, `Africa/Dakar`).

**Relire les deux unités avant de lancer le script en root** : `fidju-sauvegarde.service` et `fidju-sauvegarde.timer.modele` dans `/opt/fidju/infra/recette/sauvegarde/` (utilisateur, chemins, commande, heure). Le script les installe tels quels.

Installation, en root, sur le serveur de recette :

```sh
/opt/fidju/infra/recette/sauvegarde/installer-minuterie.sh 03:00      # remplacer 03:00 par l'heure décidée
systemctl list-timers fidju-sauvegarde.timer --no-pager             # prochaine exécution
```

Le script écrit `/etc/systemd/system/fidju-sauvegarde.service` et `.timer` (`OnCalendar=*-*-* HH:MM:00 UTC`, `Persistent=true`, départ étalé sur 5 minutes au plus), recharge systemd et active la minuterie. Il refuse une heure absente ou invalide. Changer l'heure : le relancer avec la nouvelle. Retirer la minuterie : `installer-minuterie.sh --retirer`. Le service tourne sous le compte `deploy`, est ignoré si `pgbackrest_cipher_pass` est absent ou vide (`ConditionFileNotEmpty`) et laisse 2 heures à la sauvegarde.

Contrôles : le lendemain, `journalctl -u fidju-sauvegarde.service --since yesterday --no-pager` et `postgres/sauvegarde.sh info` (une complète datée de la nuit). Une sauvegarde qui échoue doit se voir : l'alerte « sauvegarde manquante » viendra avec la supervision ; d'ici là, `systemctl status fidju-sauvegarde.service` montre l'état de la dernière exécution. Un déploiement qui tombe pendant la sauvegarde recrée le conteneur de la base et la fait échouer : sans conséquence, la nuit suivante la reprend (relancer à la main si la dernière complète date de plus d'un jour).

## 7. Restauration à un instant donné

À faire avec le product owner informé : la base est arrêtée pendant l'opération. Ne jamais restaurer des données de production dans la recette ni sur un poste de développement (registre T10, R17).

1. **Choisir l'instant**, en UTC, avec son fuseau : `2026-12-01 09:30:00+00`. Il doit suivre la fin d'une sauvegarde. Une heure de `Africa/Dakar` s'écrit en UTC : au Sénégal, UTC et heure locale coïncident, mais l'écrire avec `+00` évite tout doute.
2. **Arrêter ce qui écrit dans la base** : `docker compose stop coeur keycloak postgres` (développement : `docker compose stop postgres`).
3. **Restaurer sur place** (profil `reprise`, volume de la base monté, dépôt en lecture seule) :
   ```sh
   docker compose run --rm --no-deps postgres-reprise en-place --cible "2026-12-01 09:30:00+00"
   ```
   Sans `--cible` : dernier état archivé. `--delta` ne remplace que ce qui diffère du dossier de données.
4. **Démarrer** : `docker compose up -d postgres`. La récupération des WAL jusqu'à l'instant visé se fait au démarrage, puis le serveur est promu. Suivre : `docker compose logs -f postgres`, attendre « database system is ready to accept connections ».
5. **Contrôler** : tables attendues, dont `flyway_schema_history`, données à l'instant visé.
6. **Le cœur reste fermé au public** (arrêté, ou non rouvert) tant que l'étape 7 n'est pas finie : une donnée supprimée, purgée ou anonymisée après l'instant restauré réapparaît (registre T10). Seuls postgres et, si besoin, Keycloak sont démarrés pour les contrôles.
7. **Rejouer, avant toute réouverture** :
   - les **purges et l'anonymisation** du cœur : démarrer le cœur sans l'ouvrir au public et attendre un passage complet de chaque purge (propositions de course : toutes les heures ; notes et signalements : chaque nuit à minuit, `Africa/Dakar` ; positions : politique de rétention TimescaleDB), ou les lancer à la main ;
   - les **effacements demandés par des personnes** depuis l'instant restauré. **Manque constaté** : aucun journal des demandes d'effacement n'existe aujourd'hui dans le dépôt ni dans la documentation. Tant qu'il n'existe pas, la seule source est la boîte `contact@fidju.sn` et les tickets d'assistance, relus à la main sur la période, et chaque effacement est refait. À combler avec `conformite` avant la production (journal horodaté, hors de la base restaurée).
8. **Redémarrer les autres services** : `docker compose up -d`.
9. **Sauvegarde complète tout de suite** (`sauvegarde.sh complete`) : la restauration ouvre une nouvelle ligne de temps ; les sauvegardes d'avant restent lisibles, mais la prochaine doit partir de l'état restauré.

Restauration d'essai sans toucher à la base (conteneur jetable, serveur sans réseau ni archivage) :

```sh
docker compose run --rm --no-deps -T postgres-restauration essai --cible "2026-12-01 09:30:00+00" < requetes.sql
```

`requetes.sql` est lu sur l'entrée standard et joué sur le serveur restauré (`psql -tA`, commencer par `\connect fidju`).

## 8. Test de restauration mensuel

### Premier test sur le serveur de recette (critère 8 de G2)

Geste humain (ou déclenchement manuel par la personne d'ABI chargée de l'exploitation) ; aucun agent ne le lance sur le serveur. Prérequis : section 9 faite jusqu'à la première sauvegarde complète. Compte `deploy`, dans `/opt/fidju/infra/recette`, avec le fichier `requetes.sql` de l'étape 3 ci-dessous :

```sh
export COMPOSE_FILE=compose.yaml:compose.sauvegarde.yaml
postgres/sauvegarde.sh info
docker compose run --rm --no-deps -T postgres-restauration essai < requetes.sql
```

La restauration se fait dans un conteneur jetable, sans réseau et sans archivage : la base en service n'est ni arrêtée ni modifiée, et rien n'est poussé dans le dépôt. Pour un instant donné, ajouter `--cible "AAAA-MM-JJ HH:MM:SS+00"` après `essai` (après la fin de la première complète).

**Preuve attendue**, à coller dans l'issue #469 (sans phrase ni secret) et à noter dans le tableau plus bas :

- la sortie de `info` : stanza `fidju` en état « ok », la sauvegarde complète (date, taille), la plage de WAL archivés ;
- la sortie des requêtes : `extensions=postgis,timescaledb`, `flyway=<N>` et `derniere_migration=<M>` égaux à ceux de la base en service (mêmes requêtes sur `postgres`) ;
- le code de retour 0 de la commande, et la durée de l'opération.

### Test mensuel

Une fois par mois, par la personne d'ABI chargée de l'exploitation. Objectif : prouver qu'une sauvegarde **réelle** du serveur se restaure, avec la phrase de chiffrement du coffre.

1. Prendre la **phrase de chiffrement dans le coffre hors serveur** (pas sur le serveur : c'est le test que le coffre est bon).
2. `postgres/sauvegarde.sh info` : la dernière sauvegarde a moins d'un jour, le dernier WAL archivé est récent, la plus ancienne sauvegarde correspond à la durée de conservation.
3. Restauration d'essai du **dernier état** puis **d'un instant d'il y a une semaine** (commande de la section 7, mode `essai`), avec ces requêtes :
   ```sql
   \connect fidju
   SELECT 'extensions=' || string_agg(extname, ',' ORDER BY extname) FROM pg_extension WHERE extname IN ('postgis', 'timescaledb');
   SELECT 'flyway=' || count(*) FROM fidju.flyway_schema_history;
   SELECT 'derniere_migration=' || max(installed_rank) FROM fidju.flyway_schema_history;
   ```
   Adapter le schéma de `flyway_schema_history` à la configuration réelle de Flyway quand le cœur la fixera.
4. Comparer au serveur en service (même nombre de migrations, dernière migration identique pour le dernier état).
5. **Environnement isolé** : en recette, les données sont fictives et le conteneur jetable suffit. Pour la production (registre T10, R17) : instance temporaire, isolée, détruite après le test ; jamais la recette ni un poste de développement. À définir avec la production.
6. Noter le résultat dans le tableau ci-dessous : date, sauvegarde et instant, durée, résultat, nom de la personne. Un échec ouvre une issue `anomalie` tout de suite.

| Date | Dépôt | Sauvegarde et instant restaurés | Durée | Résultat | Par |
| --- | --- | --- | --- | --- | --- |
| (à remplir au premier test sur le serveur) | | | | | |

## 9. Ce qui reste à faire par un humain

Aucun agent ne crée de compte, de ressource facturée ni de secret réel, ni ne lit la phrase de chiffrement.

- [x] **Dépôt de la recette** : local (posix), ADR 0074 décision 1.
- [ ] **Phrase de chiffrement** (`pgbackrest_cipher_pass`), à créer par un humain pour que les sauvegardes s'activent. **À faire dans la même intervention que l'installation de la minuterie** (section 6) : la phrase seule active l'archivage et la stanza, mais sans minuterie aucune sauvegarde complète n'est prise et la conservation de 28 jours n'est pas appliquée (le déploiement l'écrit : « minuterie absente »). Tant que le fichier manque ou est vide, chaque déploiement de la recette garde la pile sans sauvegarde et écrit « SAUVEGARDE : NON ACTIVÉE » (journal du job, résumé de l'exécution, annotation d'avertissement). Sur le serveur de recette, en administrateur :
  1. Générer la phrase directement dans le dossier des secrets, sans fichier intermédiaire : `( umask 077; openssl rand -base64 48 | tr -d '\n' > /opt/fidju/secrets/pgbackrest_cipher_pass )`, puis `chown deploy:deploy /opt/fidju/secrets/pgbackrest_cipher_pass && chmod 0444 /opt/fidju/secrets/pgbackrest_cipher_pass` (mêmes droits que les autres secrets : lisible par le conteneur, dossier parent en 0700).
  2. **Copier la phrase hors du serveur** : l'afficher **une seule fois** sur le terminal de l'administrateur (`cat /opt/fidju/secrets/pgbackrest_cipher_pass; echo`) et la coller dans le gestionnaire de mots de passe de l'équipe (registre T10 : clé hors du serveur sauvegardé). Jamais dans une conversation, une issue, un ticket, ni dans l'historique du shell (pas de phrase en argument de commande).
  3. Vérifier la copie : coller la phrase du gestionnaire sur l'**entrée standard** (jamais en argument) et comparer les empreintes : `sha256sum < /opt/fidju/secrets/pgbackrest_cipher_pass`, puis `printf '%s' "$(cat)" | sha256sum` (coller la phrase, Entrée, Ctrl-D). Les deux empreintes doivent être identiques.
  4. Sans cette phrase, toutes les sauvegardes sont perdues. Elle ne se change pas en cours de route : un changement exige une nouvelle stanza et une nouvelle sauvegarde complète.

  Le déploiement suivant (fusion sur `main` ou lancement manuel du workflow « Recette ») charge l'extension, recrée la base avec l'archivage, crée la stanza sur la base existante (`postgres/sauvegarde.sh initialiser` : sans effet si elle existe, rejoué à chaque déploiement, sans perte de données) et contrôle l'archivage. Lire dans le résumé de l'exécution « SAUVEGARDE : activée », puis « stanza en place, archivage contrôlé ».
- [ ] **Désactiver les sauvegardes** (arrêt voulu). Retirer la phrase **ne purge rien** : le dépôt (volume `pgbackrest-repo`) garde toutes les sauvegardes et les WAL, chiffrés, sans limite de durée puisque plus rien ne les expire. Pour une désactivation propre, en administrateur : (1) `installer-minuterie.sh --retirer` ; (2) vider le dépôt : la pile arrêtée (`cd /opt/fidju/infra/recette && docker compose down`), supprimer le volume (`docker volume rm fidju-recette_pgbackrest-repo`) ; l'autre voie, `pgbackrest stop` puis `stanza-delete --force` avec la base arrêtée, passe par `postgres/pgbackrest.sh` et demande les mêmes précautions ; (3) retirer le fichier `pgbackrest_cipher_pass` ; (4) **noter** la date, la personne et le motif dans l'issue #469 (et dans le registre T10 si la durée de conservation est concernée). Le déploiement suivant repart alors sans l'extension (« NON ACTIVÉE »).
- [ ] **Première sauvegarde complète**, juste après l'activation, sans attendre la nuit : `cd /opt/fidju/infra/recette && COMPOSE_FILE=compose.yaml:compose.sauvegarde.yaml postgres/sauvegarde.sh complete --start-fast`, puis `postgres/sauvegarde.sh info`.
- [ ] **Installer la minuterie** (section 6), après décision de l'heure (section 10, point 1), **dans la même intervention que la phrase**.
- [ ] **Premier test de restauration sur le serveur de recette** (section 8), puis un par mois. Critère 8 de G2 et critère de sortie du lot 1 : « Sauvegarde et restauration de la base testées en recette ».
- [ ] **Avant la production** : revue de l'agent `conformite` (durée, lieu de la copie hors site, réseau pour Object Storage), puis la chaîne de la production (conteneur pgBackRest séparé, ADR 0074 décision 5 ; verrouillage des objets à décider).

## 10. Questions ouvertes

Réglées par l'ADR 0074 : dépôt de la recette (local), durée (28 jours depuis l'ADR 0076, décision 4, qui remplace la décision 3 de l'ADR 0074), nature de la sauvegarde quotidienne (complète chaque nuit), perte maximale (5 minutes, `archive_timeout=300`), réseau avec Object Storage en production (conteneur pgBackRest séparé).

1. **Heure de la sauvegarde nocturne : à confirmer par le product owner.** Il faut les heures d'exploitation de FIDJU (début et fin du service des tricycles à Ziguinchor), qui ne sont écrites nulle part dans `docs/`. `devops` propose 03:00 UTC (= 03:00 à Dakar) ; la minuterie ne s'installe qu'avec une heure donnée en argument. En recette, les données sont fictives : l'heure compte surtout pour la production.
2. **Verrouillage des objets** (Object Storage, production) : à décider à la création du conteneur (ADR 0074).
3. **Journal des demandes d'effacement** : à créer avant la production (réserve de `conformite`, ADR 0074).
4. **Durée de conservation** : relecture par le juriste, avec la décision M6 (ADR 0074). Durée effective : 30 jours au plus (28 jours de conservation, ADR 0076 décision 4), plus une nuit par sauvegarde manquée ; à contrôler avec `sauvegarde.sh info` lors du premier test mensuel.
5. **Sauvegarde de Keycloak et des fichiers du dossier chauffeur** (registre T10) : la base `keycloak` est dans la même instance, donc dans la sauvegarde. Les fichiers du dossier chauffeur ne sont pas concernés tant que L1-DRV-03 est reportée (ADR 0064).
6. **Alerte « sauvegarde manquante »** : en attendant la supervision (Prometheus), rien n'alerte si la minuterie échoue.

## 11. Pannes probables

| Constat | Cause probable | Que faire |
| --- | --- | --- |
| Le journal de PostgreSQL répète « archive command failed » | stanza absente, dépôt injoignable, phrase ou clés fausses, dépôt plein | `postgres/sauvegarde.sh verifier` donne la cause ; sans correction, les WAL s'accumulent dans `pg_wal` et le disque se remplit |
| `pgbackrest : FIDJU_BACKUP_RETENTION_DAYS manquant` | variable absente ou invalide | la poser dans `.env` (recette) ou `infra/.env` (développement) |
| `unable to … decrypt` ou `cipher` à la lecture du dépôt | mauvaise phrase de chiffrement | reprendre la phrase du coffre ; si elle est perdue, les sauvegardes sont irrécupérables : nouvelle stanza, nouvelle sauvegarde complète, incident à déclarer |
| Disque plein | WAL non archivés, dépôt local trop gros | corriger l'archivage ; réduire la durée n'est pas une option sans décision (section 10) ; passer au dépôt S3 |
| Résumé du job « Recette » : « SAUVEGARDE : NON ACTIVÉE » | `pgbackrest_cipher_pass` absent ou vide dans `/opt/fidju/secrets` | geste humain de la section 9 ; la recette fonctionne en attendant, sans sauvegarde |
| Résumé du job « Recette » : « SAUVEGARDE : ATTENTION, stanza ou archivage en échec » | dépôt illisible, phrase différente de celle de la stanza existante, disque plein | `postgres/sauvegarde.sh verifier` (avec `COMPOSE_FILE`) donne la cause ; la phrase ne se change pas sur une stanza existante |
| `postmaster.pid présent` pendant `en-place` | la base n'est pas arrêtée | `docker compose stop postgres` |
