# Revue conformité — déploiement automatique de la recette après chaque fusion sur `main`

Agent `conformite` · 26 octobre 2026 · avis préparatoire, à valider par le product owner ; il ne remplace ni la relecture humaine ni l'accord écrit du product owner titulaire (ADR 0008).

## Périmètre

- Branche `lot0/infra-recette-deploiement-auto`, pull request pas encore ouverte (titre prévu : « feat(infra): déploiement de la recette après chaque fusion sur main », label proposé `validation-humaine`, issue #74).
- Commits `d09be4d` et `69ca87c`, relus par `git diff origin/main...origin/lot0/infra-recette-deploiement-auto` sur la base `1ed3cfc` : `.github/workflows/recette.yml`, `docs/backlog/actions/recette-deploiement.md`, `infra/recette/README.md`. Corps de pull request prévu relu aussi.
- Objet : décision du product owner titulaire du 26 octobre 2026. La recette se redéploie seule à chaque poussée sur `main` qui touche les chemins filtrés ; le lancement manuel reste possible.
- Référentiels : règles communes de l'équipe (fichier racine du dépôt, sections « Mise en route d'un poste » et « Points de contrôle humains »), ADR 0008, revue `revue-pr-75-deploiement-recette.md` (C33, C34 option B, C39, R40, R46), workflows `alerte-commit-direct-main.yml` et `backend.yml`, `infra/recette/images/*.Dockerfile` et leurs `.dockerignore`, `infra/recette/compose.yaml`, `infra/recette/deployer.sh`.
- Contrôle du diff : aucun secret, aucune adresse de serveur, aucune donnée personnelle. Aucune ligne exécutable de `deployer.sh` ni de la commande imposée n'est modifiée.
- **Non vérifiable d'ici** : la configuration réelle de l'environnement `recette` (règle de branche, emplacement des secrets) ; la preuve reste la capture demandée par C33 et jointe à l'issue #74. CI non lancée, la pull request n'étant pas ouverte.

## 1. Qui peut déclencher un déploiement

| Vecteur | Constat |
| --- | --- |
| Poussée sur `main` | `main` est protégée : pull request obligatoire, aucun contournement (administrateur compris), poussée forcée interdite (règles communes, constaté à la revue de la PR #75). Un commit n'arrive donc sur `main` que par une fusion. Les poussées faites avec le `GITHUB_TOKEN` d'un workflow ne déclenchent pas d'autre workflow. Peut déclencher : quiconque peut fusionner, donc quiconque a l'accès en écriture. C'est la même population qu'avant, puisque `workflow_dispatch` demande déjà l'accès en écriture. |
| Forks | Un événement `push` venu d'un fork ne lance pas les workflows du dépôt d'origine. `recette.yml` n'écoute ni `pull_request` ni `pull_request_target`. Recherche dans `.github/` : aucun workflow n'utilise `pull_request_target`, `workflow_run`, `workflow_call` ni `repository_dispatch`. Aucun chemin indirect vers ce workflow. |
| Étiquettes (tags) | Le filtre `push` ne déclare que `branches: [main]` : une poussée d'étiquette ne le déclenche pas. La garde compare `github.ref` à `refs/heads/main`, et une étiquette `main` donnerait `refs/tags/main`. L'environnement n'a aucune règle d'étiquette. |
| Autres branches | `push` est limité à `main`. Un `workflow_dispatch` lancé depuis une autre branche exécute **la version du fichier de cette branche** : la garde `if:` peut y être retirée, et elle n'est donc pas une barrière de sécurité. La vraie barrière est l'environnement : secrets uniquement dans `recette` (C33), règle explicite `main` (« Selected branches and tags », R46 traitée par #79). Cette PR ne change rien à ce point. La garde garde son utilité : elle évite de publier des images sur GHCR depuis une branche. |
| Robots | Aucun robot ne peut pousser sur `main` (protection). Une fusion faite par un compte `…[bot]` échouerait au contrôle du compte. **Précision (C40)** : cet échec arrive à l'étape « Mettre en ligne », donc **après** la connexion SSH `recevoir` de l'étape « Préparer la nouvelle version ». L'archive est déposée dans `/opt/fidju/infra.nouveau`, mais rien n'est mis en service. Le corps de la PR dit « avant toute connexion SSH » : c'est inexact. |

**Conclusion.** L'automatisme n'élargit pas la population de ceux qui peuvent déclencher un déploiement. Il change la manière : un déploiement n'est plus un geste délibéré, il suit chaque fusion. Le contrôle passe donc entièrement par la règle de fusion. Or cette règle est d'abord une règle d'équipe. GitHub n'exige ni approbation ni contrôle de CI, et les agents publient sous le même compte que le product owner (R40, revue de la PR #75). Le corps de la PR le présente comme un contrôle complet : il faut dire ce qu'il est réellement (C40).

## 2. Environnement et garde

Ils suffisent contre les vecteurs branche, étiquette et fork, si la capture C33 jointe à #74 montre bien « Selected branches and tags », une seule règle `main`, et aucun secret `RECETTE_*` au niveau du dépôt. Par construction, ils ne protègent pas contre ce qui est fusionné dans `main` : c'est le risque accepté de l'option B (section 6).

## 3. Filtre par chemins

**Concordance avec ce qui est déployé, vérifiée fichier par fichier :**

- Image du cœur : `coeur.Dockerfile.dockerignore` réduit le contexte à `backend/`, et le Dockerfile ne copie que `.mvn/`, `mvnw`, `pom.xml` et `src/`. Le filtre couvre exactement ces chemins. Rien d'extérieur au filtre ne peut entrer dans l'image.
- Image du back-office : le contexte est réduit à `backoffice/` et `infra/recette/images/backoffice.Caddyfile`. Les deux sont couverts.
- Images de base épinglées par empreinte dans les Dockerfiles, dépendances fixées par `pom.xml` et `package-lock.json` : tout est couvert.
- Pile : l'archive envoyée contient `infra/recette` et `infra/osrm` (`cp -R`). `compose.yaml` ne monte rien hors de ces deux dossiers (`../osrm/…` seulement). `verifier.sh` et les valeurs de `.env` (domaine, URL de l'extrait OSRM) sont dans `infra/recette/` ou dans `recette.yml`. Tout est couvert.
- Exclusions : `backoffice/README.md` est bien copié dans le contexte, mais n'entre pas dans le build. `infra/recette/README.md` est bien dans l'archive, mais rien ne le lit. Les deux exclusions sont sans risque.
- `infra/scripts/` exclu : c'est juste. Aucun de ces scripts n'est lancé par le workflow ni envoyé au serveur. La commande imposée et `preparer-deploiement.sh` sont installés par un humain.

**Changement déployable sans déploiement (direction qui compte)** : aucun trouvé, à deux réserves près.
- (a) Limite de GitHub : le filtre ne lit que les 300 premiers fichiers du diff d'une poussée. Une très grosse fusion peut donc ne pas déclencher de déploiement. La recette reste alors en retard sans le signaler, ce qui est sans gravité ; il suffit de la lancer à la main (R48).
- (b) Commande imposée modifiée en même temps qu'un chemin du filtre : voir C41.

**Déploiement sans changement de l'image** : les fichiers de test (`backend/src/test/**`, `*.spec.ts`) et la configuration de lint du back-office déclenchent un déploiement. Le résultat est identique, mais la recette est coupée une à deux minutes. C'est sans risque pour la sécurité ; seulement une gêne pour les testeurs (R48).

## 4. Concurrence

- Le groupe `recette-${{ github.ref }}` vaut `recette-refs/heads/main` pour les poussées comme pour les lancements manuels sur `main` : un seul groupe, donc un déploiement à la fois. Avec `cancel-in-progress: false`, aucune bascule n'est coupée.
- Une exécution en attente remplacée par une plus récente : sans perte. Chaque exécution construit son propre `GITHUB_SHA`, et le dernier commit de `main` contient les précédents. Une poussée de documentation seule ne crée pas d'exécution, et ne peut donc pas remplacer une exécution utile.
- **Relance d'une ancienne exécution (C41)** : « Re-run jobs » rejoue le commit et, pour le seul job de déploiement, les empreintes d'images de **cette** exécution. Relancer une exécution ancienne en échec, après un déploiement plus récent réussi, ramène donc la recette en arrière sans le dire. La fiche dit « ne rien relancer dans l'immédiat », mais ne nomme pas ce piège.
- Un lancement depuis une autre branche, avec un fichier modifié, pourrait se placer dans le groupe de `main` et annuler une exécution en cours. Cela ne touche que la disponibilité, et demande l'accès en écriture, qui permet déjà d'annuler une exécution depuis l'interface. Aucune action demandée.

## 5. Documentation : suspension et coupure

Le tableau « Suspendre ou couper les déploiements » est juste. « Disable workflow » arrête aussi les lancements manuels, et les fusions faites pendant la suspension ne sont pas rattrapées : c'est écrit, avec la reprise par « Run workflow ». Avec `usermod --expiredate 1 deploy`, l'exécution échoue à « Préparer la nouvelle version », la première connexion SSH, et les images continuent d'être publiées. Les deux effets sont exacts. En cas de fuite, la consigne de faire les deux gestes, puis de changer de clé, est la bonne. Le retour arrière fait à la main « ne dure que jusqu'au déploiement suivant » : c'est bien écrit.

Manques :
- **C41** : la fiche demande de suspendre le workflow avant la fusion seulement si la PR change la commande imposée **et** `recette.yml`. Le même échec se produit si la PR change la commande imposée (ou `preparer-deploiement.sh`) **et n'importe quel chemin du filtre**, par exemple un `deployer.sh` qui s'appuie sur une nouvelle opération. La règle est à généraliser. Le piège de la relance (section 4) est à ajouter : pour redéployer, toujours « Run workflow » sur `main`, jamais « Re-run » sur une ancienne exécution.
- **R50** : ni « Disable workflow » ni l'expiration du compte n'arrêtent une exécution déjà en cours, ou une session `deploy` déjà ouverte. Dans la ligne « incident » du tableau, ajouter : annuler l'exécution en cours (« Cancel workflow »). En cas de soupçon sur la clé, ajouter aussi : mettre fin aux processus du compte (`sudo loginctl terminate-user deploy`, ou `sudo pkill -u deploy`). Écrire qu'une bascule interrompue se répare par « Revenir à la version précédente ».

## 6. Impact sur l'option B de C34 et sur ses conditions de levée

- **Nature du risque inchangée.** Le porteur de la clé a toujours la main sur le serveur de recette, avec les droits root. Quiconque fusionne dans `main` un changement de `infra/recette/`, `infra/osrm/` ou `recette.yml` choisit ce qui s'exécute sur le serveur. C'était déjà le cas avec le lancement manuel. La phrase ajoutée à la « Limite » du README le dit correctement.
- **Ce qui change** : il n'y a plus de geste humain entre la fusion et l'exécution avec les droits root. La recommandation R40 de la revue de la PR #75 (chemins de déploiement en `validation-humaine`, contrôles de CI requis sur `main`) n'était qu'une proposition. Elle devient le seul vrai filet. Une fusion dont la CI est rouge, par exemple « Pile de recette », est désormais déployée telle quelle (R49).
- **Conditions de levée inchangées et toujours exactes** : option A (ou une solution équivalente) avant la production, et avant que la recette reçoive des données réelles. L'automatisme est compatible avec l'option A, où le serveur vérifie que le commit appartient à `main` : il ne crée aucune dette pour elle.
- **Vigilance (R51)** : avec le déploiement continu, le passage aux premières données réelles est moins visible. Ce sera le cas lors d'essais sur le terrain avec la tablette et les positions d'un vrai chauffeur, ou avec des comptes de testeurs extérieurs. Ce passage se décide en préparant ces essais. Ajouter la condition de levée de l'option B à la préparation des essais sur le terrain (story ou fiche correspondante, agent `product-owner`).
- **Trace de la décision (C42)** : l'accord écrit du product owner titulaire sur cette PR (ADR 0008) doit dire expressément deux choses. D'abord, qu'il accepte que la clé serve à chaque fusion, sans geste humain, dans le cadre de l'option B. Ensuite, sa décision sur R40, accepté ou écarté.
- Données personnelles : aucun traitement nouveau. La recette ne contient que des données fictives. Le journal du serveur garde, comme avant, le compte GitHub de chaque appel `deployer`. Le registre des traitements ne change pas.

## Réserves

| # | Quand | Emplacement | Demande |
| --- | --- | --- | --- |
| C40 | Avant la fusion | Corps de la PR, « Points d'attention » | Corriger « avant toute connexion SSH » : un compte robot échoue après `recevoir`, sans rien mettre en service. Remplacer « le contrôle passe entièrement par la règle de fusion » par une phrase exacte : la règle de fusion est une règle d'équipe, et GitHub n'exige ni approbation ni CI verte (R40). |
| C41 | Avant la fusion | Fiche, « Déploiements suivants » | Généraliser la consigne de suspension : toute PR qui change `fidju-deploiement.sh` ou `preparer-deploiement.sh` **et** un chemin du filtre. Ajouter : ne jamais relancer (« Re-run ») une ancienne exécution, qui redéploie son ancien commit ; toujours « Run workflow » sur `main`. |
| C42 | Avant la fusion | Accord écrit du product owner titulaire | Viser expressément le déploiement sans geste humain dans le cadre de l'option B de C34, et trancher R40. |

## Recommandations

| # | Objet |
| --- | --- |
| R48 | Filtre : exclure, si l'agent `devops` le juge utile, `backend/src/test/**` et les fichiers de test du back-office, pour éviter des coupures inutiles. Écrire dans la fiche qu'une très grosse fusion (plus de 300 fichiers) peut ne pas déclencher de déploiement, et qu'elle se rattrape par « Run workflow ». |
| R49 | Reprise de R40 (PR #75), devenue prioritaire : classer `validation-humaine` toute PR qui touche `.github/workflows/recette.yml`, `infra/recette/`, `infra/osrm/`, `infra/scripts/fidju-deploiement.sh` ou `infra/scripts/preparer-deploiement.sh` (règles communes et modèle de PR, agent `product-owner`). Exiger dans la protection de `main` les contrôles de CI « Back-end », « Back-office » et « Pile de recette ». |
| R50 | Fiche, ligne « incident » : annuler l'exécution en cours, mettre fin aux processus du compte `deploy` en cas de soupçon sur la clé, et réparer une bascule interrompue par le retour à la version précédente. |
| R51 | Rattacher la condition de levée de l'option B (données réelles) à la préparation des essais sur le terrain. |

## Avis

**Conforme avec réserves** (C40, C41, C42 avant la fusion ; R48 à R51 recommandées, R49 en priorité).

L'automatisme n'ouvre le déploiement ni aux forks, ni aux étiquettes, ni aux autres branches. L'environnement `recette`, avec sa règle explicite `main` et ses secrets, reste la barrière, et la garde complète cette barrière sans la remplacer. Le filtre de chemins concorde avec ce que contiennent les images et l'archive. La concurrence ne coupe aucune bascule. La nature du risque accepté (option B) ne change pas, ses conditions de levée non plus. Ce qui change : la fusion devient le seul contrôle avant l'exécution avec les droits root. Ce contrôle doit être décrit justement et accepté expressément.

Cet avis ne remplace ni la relecture humaine ni l'accord écrit du product owner titulaire.

## Second passage, commit a57fa9a

Agent `conformite` · 26 octobre 2026 · pull request #80 ouverte, label `validation-humaine`, commit de tête `a57fa9a`.

**Relu** : `e56e2d3` (R48) et `a57fa9a` (C41, R50), par `git show` sur la base `1ed3cfc` ; corps de la pull request (`gh api repos/moustapha-abi/fidju/pulls/80`). Contrôles « Pile de recette » et « Pile de développement » verts sur `a57fa9a`. Aucun secret, aucune adresse de serveur, aucune donnée personnelle dans les deux commits. La commande imposée, `deployer.sh` et les étapes du workflow sont inchangés.

### Réserves de la première revue

| # | État | Constat |
| --- | --- | --- |
| C40 | **Levée** | Le corps situe désormais l'échec d'un compte robot à « Mettre en ligne », **après** la connexion `recevoir`, avec l'archive déposée dans `/opt/fidju/infra.nouveau` sans mise en service. La règle de fusion y est présentée pour ce qu'elle est : une règle d'équipe. La protection de `main` impose une pull request, mais GitHub n'exige ni approbation ni CI verte. Cela concorde avec les règles communes de `origin/main` (section « Mise en route d'un poste »). |
| C41 | **Levée** | La suspension avant la fusion couvre maintenant toute PR qui change `fidju-deploiement.sh` ou `preparer-deploiement.sh` **et** un chemin du filtre, quel qu'il soit. L'ordre est donné : désactiver, fusionner, réinstaller, réactiver puis **Run workflow**. Le piège de la relance est nommé dans la fiche (**Re-run all jobs**, **Re-run failed jobs**) et en tête de `recette.yml`, avec la bonne parade : une nouvelle exécution sur `main`. Si la PR ne touche que des tests en plus de la commande imposée, aucun déploiement ne part : la suspension est alors superflue, mais sans danger. |
| C42 | **Ouverte** | Elle attend l'accord écrit du product owner titulaire sur la PR. Cet accord doit viser expressément l'usage de la clé à chaque fusion, sans geste humain, dans le cadre de l'option B de C34. |

### Recommandations

- **R40 / R49** : R40 est tranchée. Décision du product owner titulaire du 26 octobre 2026, reprise dans le corps de la PR : la règle d'équipe est gardée, GitHub n'impose que la pull request, et la question est à revoir avant la production. Le second volet de R49 (exiger des contrôles de CI dans la protection de `main`) est donc écarté jusqu'à cette revue. Le premier volet reste recommandé : classer `validation-humaine` les PR qui touchent les chemins de déploiement (agent `product-owner`). La trace écrite de la décision sur R40 est aujourd'hui rédigée par l'agent `devops`. Il est souhaitable que l'accord écrit demandé par C42 la reprenne.
- **R48, faite.** Vérification de l'exclusion des tests, du point de vue qui compte : aucun changement qui modifie une image ne doit échapper au déclenchement.
  - Cœur : le `pom.xml` ne déclare que `spring-boot-maven-plugin`, sans `build-helper`, ni `antrun`, ni ressource de test. Le jar ne reprend donc que `target/classes` (`src/main`) et les dépendances hors `test`. L'image finale ne copie que ce jar. Un fichier de `backend/src/test/` ne peut pas changer l'image. Il peut au plus faire échouer sa construction, puisque `-DskipTests` compile les tests, et ce cas est couvert par le workflow « Back-end » sur la PR et sur `main`.
  - Back-office : `angular.json` construit avec `tsconfig.app.json`, qui exclut `src/**/*.spec.ts`. La comparaison des `dist/` faite par l'agent `devops` concorde.
  - Deux cas limites restent théoriques, car absents aujourd'hui. Un `*.spec.ts` **importé** par du code applicatif entrerait dans le paquet : l'`exclude` de TypeScript n'écarte que les fichiers racines. Un `*.spec.ts` placé sous `backoffice/public/` serait copié comme fichier statique.
  - Dans ces deux cas, l'effet se limite à une recette en retard. Le filtre décide seulement **si** le workflow part. Il ne décide jamais **ce qui** est déployé, puisque chaque exécution construit tout `GITHUB_SHA`. La fusion suivante, ou un **Run workflow**, déploie donc le changement. Aucun contournement de contrôle n'en résulte. Aucune action demandée.
  - La limite des 300 fichiers est écrite au bon endroit, dans le workflow, la fiche et le README, avec la vérification à faire dans l'onglet **Actions**.
- **R50, faite.** La fiche précise que les deux gestes n'arrêtent ni une exécution en cours ni une session `deploy` ouverte. La conduite à tenir en cas d'incident est ordonnée : **Cancel workflow** sur l'exécution en cours et sur celles en attente, désactivation, expiration du compte, `pkill -KILL -u deploy` ou `loginctl terminate-user deploy` avec contrôle par `pgrep`, puis changement de clé. La réparation d'une bascule interrompue est décrite. La limite des conteneurs lancés par le service Docker est dite, avec la comparaison `docker ps -a` et la réinstallation en cas de doute. C'est au-delà de la demande, et exact.
- **R51** : inchangée, hors de cette PR. Elle reste à rattacher à la préparation des essais sur le terrain.

### Nouvelle recommandation

| # | Objet |
| --- | --- |
| R52 | Inexactitude dans le commentaire de `recette.yml` sur l'exclusion des tests et dans le corps de la PR : « Les workflows "Back-end" et "Back-office" rejouent ces tests sur main ». Sur `origin/main`, `backoffice.yml` ne se lance que sur `pull_request`, pas sur `push` vers `main`. Seul « Back-end » rejoue ses tests sur `main`. Corriger la phrase : les tests du back-office tournent sur la PR. Ou bien ajouter `push` sur `main` à `backoffice.yml`, mais dans une autre PR (agent `devops`). Aucun effet sur la sécurité, car l'exclusion ne dépend pas de ces tests. À corriger avant la fusion si possible, non bloquant. |

### Avis du second passage

**Conforme avec réserves.** C40 et C41 sont levées, R48 et R50 sont correctement faites, et R40 est tranchée. Il reste avant la fusion **C42** : l'accord écrit du product owner titulaire sur la PR, qui vise expressément le déploiement sans geste humain dans le cadre de l'option B de C34. R52 est recommandée (correction d'une phrase), et R49 (premier volet) et R51 restent ouvertes hors de cette PR. L'exclusion des tests ne laisse passer aucun changement déployable : au pire, la recette prend du retard dans deux cas théoriques, et la fusion suivante les rattrape.

Cet avis ne remplace ni la relecture humaine ni l'accord écrit du product owner titulaire.
