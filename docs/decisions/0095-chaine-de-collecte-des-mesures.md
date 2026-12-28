# 0095 — Chaîne de collecte des mesures

- Statut : proposée.
- Date de proposition : 28 décembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse attendue par écrit dans l'issue #832, sous la forme « 0095 1A 2A 3A » (voir « Questions ouvertes pour le titulaire »).
- Proposée par : l'architecte de l'équipe FIDJU
- Applique : dossier de conception, section 10 (« métriques Prometheus et tableaux Grafana, journaux centralisés (Loki) »). Complète la PR #834 (envoi OTLP des mesures `fidju.*` du cœur, désactivé par défaut), sans revenir sur elle. Ne remplace aucune ADR.
- Numérotation : 0095 était libre sur `main` et sur les branches distantes le 28 décembre 2026 (dernière ADR : 0094).
- Issue : #832 (L1-RID-05, critère « un échec répété apparaît dans la supervision »), partie A. Suites : PR du récepteur (`devops`), avis `conformite`, fiche T9 du registre des traitements (`conformite`).

## Contexte

- **Ce que fait le cœur** (PR #834, fusionnée le 28 décembre 2026) : il sait pousser en OTLP (HTTP, toutes les minutes) ses seules mesures de préfixe `fidju.` (`management.metrics.enable.all: false`, `fidju: true`, `backend/src/main/resources/application.yml`, lignes 89 à 101). L'envoi est désactivé par défaut et `infra/recette/compose.yaml` ne l'active pas. Aucun port ni route actuator de plus : seule `/actuator/health` est exposée.
- **Mesures aujourd'hui concernées** : les quatre de l'anonymisation (`docs/conception/anonymisation-courses.md`, §5.5, lignes 199 à 206) et les agrégats des codes SMS (`fidju.account.otp.*`). Deux étiquettes seulement dans tout le code : `constraint` (`rides_anonymized_guard` ou `inconnue`) et `outcome` (`sent`, `refused`, `failed`, `abandoned`). Aucune ne porte de donnée d'une course ou d'une personne (avis `conformite` sur `bbb37f32`).
- **Ce qui existe dans `infra/`** : aucune supervision. Ni Prometheus, ni Grafana, ni Loki, ni collecteur dans `infra/recette/compose.yaml` ni ailleurs dans `infra/` (recherche de `prometheus`, `grafana`, `loki`, `otel` : aucun service). `infra/recette/README.md` (section « Collecte des mesures », lignes 509 à 540) décrit un collecteur OpenTelemetry possible, explicitement « sous réserve de l'ADR sur la chaîne de collecte ».
- **Réseaux de la recette** (`infra/recette/compose.yaml`, lignes 395 à 402) : `public` (frontal et services qu'il dessert, accès à Internet), `donnees` (`internal: true`, PostgreSQL et OSRM), `sortant` (téléchargement de l'extrait OSM). Le cœur est sur `public` et `donnees` (lignes 180 à 182).
- **Budget mémoire** (`docs/backlog/actions/L0-H6-serveur-ovh.md`, lignes 71 à 82) : instance d2-8, 8 Go et 2 Go d'échange ; la ligne « Supervision : Prometheus, Grafana, Loki » est estimée à **1 Go**, à mesurer après installation. Les plafonds posés dans `compose.yaml` pour les services permanents (frontal 256 Mo, carte 64 Mo, back-office 128 Mo, cœur 1 Go, Keycloak 1,5 Go, PostgreSQL 1 Go, OSRM 1 Go) font environ 5 Go. La préparation OSRM, ponctuelle, est plafonnée à 3 Go (ligne 370).
- **Journaux** : pilote `json-file` du démon Docker, 10 Mo et 5 fichiers par conteneur (`infra/scripts/preparer-serveur.sh`, lignes 425 et 426), soit au plus 50 Mo par conteneur.
- **Stack** : le dossier fixe Prometheus comme magasin des mesures, sans dire comment elles y arrivent. Un collecteur OpenTelemetry n'est prévu par aucune source : l'ajouter est une technologie nouvelle, qui demande une ADR acceptée.

## Options

### Question 1 : récepteur des mesures OTLP

- **1A (recommandée) : récepteur OTLP intégré à Prometheus 3.** Prometheus est lancé avec `--web.enable-otlp-receiver` ; le cœur envoie à `http://prometheus:9090/api/v1/otlp/v1/metrics`. Un seul conteneur, déjà prévu par le dossier. Prometheus stocke les mesures, évalue les règles d'alerte de la partie B et rend visibles leur état (partie C). Aucune collecte par interrogation (`scrape_configs` vide) : Prometheus n'ouvre aucune connexion sortante. Limites : le port 9090 sert aussi l'interface et l'API de lecture, joignables par le cœur sur le réseau commun (elles n'exposent que des mesures `fidju.*`) ; la temporalité doit rester cumulative (réglage par défaut de Micrometer).
- **1B : collecteur OpenTelemetry dédié, puis Prometheus.** Le cœur envoie au collecteur (`collecte:4318`), qui expose ses mesures à Prometheus (exportateur Prometheus, à vérifier dans la distribution retenue) ou les lui pousse. Avantages : filtrage, renommage et traitement des attributs avant le magasin ; point d'entrée unique si d'autres sources arrivent (journaux, traces). Coût : un conteneur de plus dans le même budget de 1 Go, une image et une configuration de plus à épingler et à relire, et Prometheus quand même.
- **1C, écartée : collecteur seul avec l'exportateur `debug`** (configuration décrite aujourd'hui dans `infra/recette/README.md`). Les mesures ne sont lisibles que dans le journal du collecteur : aucune règle d'alerte n'est possible, la partie B n'est pas couverte. Acceptable comme essai, pas comme chaîne de collecte.

### Question 2 : mesures autorisées

- **2A (recommandée) : `fidju.*` seul**, comme aujourd'hui. Toute famille ajoutée ou réactivée passe par une ADR qui complète celle-ci et par une revue `conformite`.
- **2B : `fidju.*`, plus `jvm.*` et `hikaricp.*` dès maintenant.** Apporte un signal de saturation de la mémoire du cœur et du pool de connexions à PostgreSQL. Coût : quelques dizaines de séries de plus, une revue `conformite` des étiquettes (nom du pool, zones mémoire), et un travail qui ne sert aucune story du lot en cours.

`http.server.requests` reste exclue dans les deux options : son étiquette `uri` demande une revue propre (avis `conformite`, suite 7).

### Question 3 : consultation de la supervision en recette

- **3A (recommandée) : aucun port, consultation depuis le serveur.** Prometheus n'est que sur le réseau `collecte` (`internal: true`) et ne publie aucun port. Le porteur de la clé SSH lit l'état des mesures et des alertes par `docker compose exec` (API de Prometheus). C'est suffisant pour la preuve de la partie C. Grafana et son accès viendront avec leur propre décision.
- **3B : port publié sur l'interface locale du serveur** (`127.0.0.1`), lu par un tunnel SSH. Interface de Prometheus dans un navigateur. Coût : Prometheus rejoint un second réseau, non interne, pour que Docker publie le port ; une adresse d'écoute de plus à surveiller.

## Décision (proposée)

Sous réserve des réponses du titulaire, avec les options recommandées :

1. **Chaîne** : cœur, envoi OTLP en HTTP, Prometheus 3 avec son récepteur OTLP intégré (1A). Pas de collecteur OpenTelemetry. Prometheus est le seul magasin des mesures ; il n'interroge aucune cible et n'envoie rien (ni `remote_write`, ni Alertmanager tant qu'aucun canal de notification n'est décidé).
2. **Mesures autorisées** : préfixe `fidju.` seul (2A). Le filtre reste dans le cœur (`management.metrics.enable`) ; aucune famille n'est réactivée sans ADR et revue `conformite`. Étiquettes admises : `constraint` et `outcome`, avec leurs valeurs actuelles. Toute étiquette nouvelle passe en revue `conformite`.
3. **Garde-fous réseau** :
   - réseau Docker `collecte`, `internal: true`, que seuls `coeur` et `prometheus` rejoignent ; ni le frontal, ni Keycloak, ni PostgreSQL ;
   - Prometheus n'est que sur `collecte` et ne publie aucun port (3A) ; aucune route du `Caddyfile` vers lui ;
   - adresse d'envoi du cœur posée en clair dans `compose.yaml` (`MANAGEMENT_OTLP_METRICS_EXPORT_URL`), désignant un service du réseau `collecte`, jamais une adresse hors du réseau interne ni un service tiers ; aucune variable `OTEL_*` sur le service `coeur` ;
   - API d'administration, récepteur `remote_write` et API de cycle de vie de Prometheus laissés désactivés (réglages par défaut, à ne pas activer).
4. **Garde-fous de l'image et des journaux** :
   - image Prometheus épinglée par version et empreinte `@sha256`, comme les autres images de la recette ;
   - journaux bornés par le pilote `json-file` du démon (10 Mo et 5 fichiers) ; niveau de journal `info` au plus ;
   - conteneur durci comme les autres services (`read_only`, `cap_drop: [ALL]`, `no-new-privileges`), utilisateur non root, `mem_limit` posé ;
   - données de Prometheus sur un volume, avec une conservation bornée en taille et en durée (`--storage.tsdb.retention.size` et `--storage.tsdb.retention.time`). Les valeurs sont proposées par `devops` dans la PR et relues par `conformite` ; cette ADR n'en fixe aucune.
5. **Données personnelles** : aucune dans les noms, les étiquettes ni les attributs de ressource. Aucun attribut de ressource n'est promu en étiquette au-delà de ceux que Prometheus tire par défaut de `service.name` et `service.instance.id` ; la PR vérifie leur contenu réel (nom de l'application, aucun nom de machine ni adresse IP en clair si c'est évitable) et le montre dans ses preuves.
6. **Budget mémoire** : Prometheus, et plus tard Grafana et Loki, tiennent ensemble dans la ligne de 1 Go de L0-H6. Le `mem_limit` de Prometheus est proposé par `devops` dans la PR, puis la consommation réelle est mesurée en recette et reportée dans `L0-H6-serveur-ovh.md`. Pendant une préparation OSRM (3 Go, ponctuelle), le total dépasse les 8 Go et s'appuie sur le fichier d'échange : à noter dans la fiche, sans changement ici.

## Hors de cette ADR

- **Seuils d'alerte de la partie B.** Cette ADR n'en fixe aucun. Pour mémoire, la proposition de l'agent `conformite`, qui n'est qu'une proposition et attend la validation du titulaire dans #832 : `failures.consecutive` ≥ 2 ; `last.success` plus vieille qu'environ 3 heures ; mesure absente ou `NaN` plus de 2 heures après un démarrage. Les règles s'écriront dans Prometheus une fois les seuils validés. Les jauges repartent à 0 et `NaN` à chaque redémarrage du cœur.
- **Canal de notification des alertes** (courriel, SMS, autre) : aucun n'est décidé. Sans lui, une alerte est visible dans Prometheus, ce qui suffit au critère « un échec répété apparaît dans la supervision ». Un canal demandera sa propre décision, avec l'outil qui envoie (Alertmanager, absent du dossier, ou les alertes de Grafana, qui y figure).
- **Grafana et Loki** : prévus par le dossier (section 10), ni décrits ni installés ici. Leur accès (frontal, authentification) demandera sa propre décision.
- **Course toujours refusée qui bloque son lot d'anonymisation** (`docs/conception/anonymisation-courses.md`, §5.4 ; options A à E relevées par `backend` dans #832, A recommandée par `backend`). Le choix touche la durée de conservation réelle des courses (une course sautée ou en quarantaine reste au-delà de 12 mois) : il ne se tranche pas sans règle de conformité et sans le titulaire. Il fera l'objet d'une proposition séparée de l'architecte.
- **Production** : la même chaîne y sera reprise, mais son dimensionnement (VPS-3) et la conservation des mesures en production seront revus avant l'ouverture du pilote.

## Conséquences

- `devops` : PR du récepteur après l'acceptation de cette ADR. Service `prometheus` et réseau `collecte` dans `infra/recette/compose.yaml` ; activation de l'envoi sur `coeur` avec l'adresse de Prometheus ; mise à jour de `infra/recette/README.md` (section « Collecte des mesures » : la configuration du collecteur et l'adresse `collecte:4318` y sont remplacées) ; contrôle de l'arbre des dépendances transitives du cœur (`protobuf-java`, `opentelemetry-proto`) et de leurs alertes dans la CI. Preuve : une mesure `fidju_*` lue dans Prometheus en recette.
- Noms dans Prometheus : traduction par défaut des noms OTLP (points en soulignés, suffixes d'unité et `_total` pour les compteurs), par exemple `fidju_ride_anonymization_failures_total`. Les règles de la partie B s'écrivent avec les noms constatés en recette.
- `conformite` : revue de la PR (`validation-humaine` : supervision d'un traitement de données personnelles) ; fiche T9 du registre : mesures de préfixe `fidju.`, sans étiquette identifiante, envoi OTLP interne au serveur OVHcloud, aucun destinataire de plus.
- `backend` : rien à changer ; le filtre `fidju.*` et la temporalité cumulative restent tels quels.
- Contrat d'API, `websocket.md`, modèle de données, frontières des modules : inchangés.
- Option 1B retenue à la place : une ADR acceptée suffit pour ajouter le collecteur OpenTelemetry à la stack ; la PR suit alors la configuration de `infra/recette/README.md`, avec un exportateur lu par Prometheus à la place de `debug`, et le budget de 1 Go se partage entre les deux conteneurs.

## Questions ouvertes pour le titulaire

Réponse attendue en une ligne dans l'issue #832, par exemple « 0095 1A 2A 3A ».

1. **Récepteur des mesures.** 1A : récepteur OTLP intégré à Prometheus 3, un seul conteneur (recommandé). 1B : collecteur OpenTelemetry dédié devant Prometheus, un conteneur de plus.
2. **Mesures envoyées.** 2A : mesures FIDJU seules (`fidju.*`) (recommandé). 2B : y ajouter dès maintenant la mémoire du cœur (`jvm.*`) et le pool de connexions à la base (`hikaricp.*`).
3. **Consultation en recette.** 3A : aucun port, lecture depuis le serveur par le porteur de la clé SSH (recommandé). 3B : port sur l'interface locale du serveur, lu par un tunnel SSH dans un navigateur.

Les seuils d'alerte de la partie B restent une question distincte de #832, posée par le product owner délégué.
