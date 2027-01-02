# FIDJU — Règles communes de l'équipe

Ce fichier est lu au début de chaque session de travail. Il s'impose à tous les agents de l'équipe et à tous les contributeurs.

## Le projet en bref

- FIDJU : transport de passagers en tricycle à petit prix, à Ziguinchor (Sénégal). Plateforme réalisée par Africa Blue Interaction (ABI) pour M. THIAM Christian.
- Pilote : 8 tricycles (ADR 0061, qui remplace les 3 tricycles de l'ADR 0002), chauffeurs salariés, Ziguinchor ville. Chaque tricycle porte un téléphone Android fixe avec carte SIM, qui fait tourner l'app chauffeur en portrait et sert de tracker GPS (ADR 0056). Dans le code et les documents, cet appareil garde son nom technique : « tablette ». Les textes affichés au chauffeur disent « téléphone » (ADR 0058).
- Applications : app passager Flutter (Android et iOS), app chauffeur Flutter (téléphone Android, ADR 0056), back-office Angular, cœur Spring Boot 3.
- Hébergement : serveur cloud OVHcloud en Europe.
- Product owner : Moustapha (UX/CX, arbitrages produit). Les décisions de périmètre lui reviennent.

## Sources de vérité, par ordre de priorité

1. `docs/decisions/` : décisions validées (ADR). Une décision ne se modifie pas, elle se remplace par une nouvelle.
2. `docs/conception/dossier-conception.md` : dossier de conception technique.
3. `docs/backlog/` : user stories et critères d'acceptation, par lot.
4. `docs/api/openapi.yaml` : contrat d'API (à créer au lot 0 par l'architecte). Le code suit le contrat, pas l'inverse.

Si deux sources se contredisent, s'arrêter et le signaler dans l'issue concernée, sans trancher seul.

## Ressources fournies par le client

Tout ce que le client ou le product owner fournit (logo, visuels, textes, documents officiels) est versé au dépôt dès réception, à l'endroit indiqué ci-dessous, et signalé à l'agent concerné. Avant de produire un livrable, l'agent vérifie cette liste : il n'utilise jamais un substitut (nom en texte, image provisoire) quand la ressource existe.

| Ressource | Où | Utilisée par |
| --- | --- | --- |
| Logo FIDJU et slogan « Petit prix, grand confort ! » | `docs/design/logo/` (original et déclinaisons) | site public, apps, back-office, visuels des stores |
| Charte (couleurs, typographie, composants) | `docs/design/charte.md` | tous les écrans |
| Entité exploitante (Kanuuren SUARL : RCCM, NINEA, adresse) | `docs/backlog/actions/` et issue #11 | site public, stores, contrats |
| Domaines `fidju.sn` (site public, recette) et `fidju.app` | zone DNS chez OVHcloud | site, apps, courriels |

Une ressource encore attendue est notée dans l'issue concernée avec la personne qui doit la fournir ; elle ne bloque pas le travail, mais elle est rappelée à chaque point quotidien.

## Structure du dépôt

| Dossier | Contenu | Agent responsable |
| --- | --- | --- |
| `backend/` | Cœur Spring Boot 3, Spring Modulith, migrations Flyway | `backend` |
| `mobile/passager/` | App passager Flutter, Android et iOS | `mobile` |
| `mobile/chauffeur/` | App chauffeur Flutter, téléphone Android en portrait et en mode kiosque (ADR 0056) | `mobile` |
| `backoffice/` | Back-office Angular, carte MapLibre | `backoffice` |
| `infra/` | Docker, docker compose, CI, déploiement OVHcloud, supervision | `devops` |
| `docs/` | Conception, décisions, backlog, API, rapports | `product-owner`, `architecte` |
| `docs/securite/` | Rapports d'audit publiables, sans détail exploitable (ADR 0098) | `securite` |
| `docs/design/` | Charte, maquettes détaillées, prototype cliquable | `design` |
| `tests/e2e/` | Scénarios de bout en bout (à créer) | `qa` |
| `site/` | Site public `fidju.sn` publié par GitHub Pages (ADR 0029) : pages, feuille de style, police, politique de confidentialité | `design` (pages), `conformite` (texte de la politique), `devops` (publication, `.github/workflows/site.yml`) |
| `partage/` | Page web du proche, ouverte par le lien de partage du trajet (L1-RID-04, ADR 0097), servie par le serveur OVHcloud sur un sous-domaine de `fidju.sn` | `backoffice` (page), `devops` (image, frontal, publication), `design` (relecture) |

Un agent ne modifie pas le dossier d'un autre agent sans issue qui le demande explicitement.

## L'équipe d'agents

| Agent | Fichier | Rôle |
| --- | --- | --- |
| Product owner | `.claude/agents/product-owner.md` | Backlog, user stories, critères d'acceptation, point quotidien |
| Architecte | `.claude/agents/architecte.md` | Contrats d'API, modèle de données, cohérence avec le dossier, ADR |
| Back-end | `.claude/agents/backend.md` | Code Spring Boot, intégrations Wave, Orange Money, SMS, FCM |
| Mobile | `.claude/agents/mobile.md` | Apps Flutter passager et chauffeur |
| Back-office | `.claude/agents/backoffice.md` | Interface Angular d'exploitation |
| QA | `.claude/agents/qa.md` | Tests automatisés, scénarios bout en bout, recette des lots |
| DevOps | `.claude/agents/devops.md` | Conteneurs, CI, environnements, sauvegardes, supervision |
| Conformité et sécurité | `.claude/agents/conformite.md` | Revue des pull requests sensibles, données personnelles, CDP, règles des stores |
| Cybersécurité | `.claude/agents/securite.md` | Contrôle hebdomadaire de l'ensemble (dépendances, images, CI, serveur, accès, apps), audit avant le pilote (ADR 0098) |
| Design UX/UI | `.claude/agents/design.md` | Maquettes, prototype cliquable, charte des applications, relecture des écrans |

## Mise en route d'un poste

Après le clonage, lancer une fois `./scripts/install-hooks.sh`. Le crochet `pre-push` refuse alors toute poussée directe vers `main`.

Depuis le 26 octobre 2026, le compte `moustapha-abi` est en offre GitHub Pro et la branche `main` est protégée côté GitHub :

- pull request obligatoire avant toute fusion ;
- aucune approbation exigée par GitHub : le product owner titulaire est le seul relecteur humain, et les conditions de fusion restent celles de l'équipe (revue Codex, ADR 0008) ;
- aucun contournement, même pour l'administrateur ;
- force-push et suppression de la branche interdits.

Le crochet `pre-push` et le workflow `alerte-commit-direct-main`, qui ouvre une issue `anomalie` dès qu'un commit arrive sur `main` sans pull request fusionnée, restent en place. Ils complètent la protection : le crochet refuse la poussée avant qu'elle parte, le workflow signale tout écart.

L'environnement GitHub `recette` existe. Il n'est accessible qu'à la branche `main`, par une règle explicite (« Selected branches and tags ») : un workflow lancé depuis une autre branche ne lit pas ses secrets. Ces secrets sont saisis par le product owner titulaire, selon la fiche de la pull request #75. Aucun agent ne les crée ni ne les lit.

## Façon de travailler

1. **Une issue, une branche, une pull request.** Branche nommée `lot<N>/<module>-<sujet-court>` (exemple : `lot1/dispatch-attribution-auto`).
2. **Petites pull requests** : une story ou une partie de story, relisible en moins de 30 minutes.
3. **Chaque pull request** contient : le lien vers l'issue, ce qui change, comment tester, les tests ajoutés, et coche la grille du modèle `.github/PULL_REQUEST_TEMPLATE.md`.
4. **Tests obligatoires** : pas de pull request sans test pour le code métier. La CI doit être verte.
5. **Commits** au format Conventional Commits, message en français : `feat(dispatch): proposition au chauffeur le plus proche`.
6. **Pas de travail spéculatif** : ne rien construire qui ne soit pas dans une story du lot en cours.
7. **Revue Codex avant la fusion** : voir la section suivante.
8. **Minutes GitHub Actions** (issue #908) : avant toute poussée, lancer en local les contrôles du dossier touché (back-end : `./mvnw -q verify` ; back-office : `npm ci`, `npm run lint`, `npm test`, `npm run build` ; apps Flutter, si Flutter est disponible : `mobile/README.md`, « Vérifier avant une pull request »). Une seule poussée par tour de corrections. Au plus une relance manuelle (`workflow_dispatch`) par commit de tête. Quand Actions est en panne, jamais de relance horaire d'essai : vérifier seulement si une exécution démarre.

## Boucle de revue avec Codex

Codex relit les pull requests du dépôt (bot `chatgpt-codex-connector`, consignes dans `AGENTS.md`). L'agent qui porte la pull request mène la boucle :

1. **Demander la revue** : après l'ouverture de la pull request et après chaque poussée de corrections, commenter `@codex review` sur la pull request. Un seul commentaire par commit de tête.
2. **Traiter les remarques**, selon leur badge :
   - P0 et P1 : corriger, obligatoirement ;
   - P2 et P3 : corriger, ou répondre dans le fil en expliquant pourquoi la remarque est écartée.
3. **Répondre dans chaque fil** : commit correctif ou motif du refus, puis résoudre le fil traité.
4. **Relancer** `@codex review` après les corrections. Trois tours au plus : au-delà, ou en cas de désaccord persistant, l'écrire dans la pull request et laisser trancher le product owner.
5. **Fin de boucle** : la pull request est prête à fusionner quand aucune remarque P0 ou P1 n'est ouverte et que chaque fil a une réponse. Si Codex ne répond pas, l'indiquer dans la pull request et ne pas attendre.

Les agents ne demandent pas à Codex de modifier la pull request d'un agent (`@codex address that feedback` ou équivalent) : la correction reste à l'agent responsable du dossier. Exception (ADR 0050) : une pull request ouverte par Codex lui-même, dont l'agent du dossier concerné peut lui demander de corriger ses remarques. Une revue Codex ne remplace ni la revue de l'agent `conformite`, ni l'accord du product owner titulaire sur une pull request `validation-humaine`.

## Codex implémente des tâches sur mission (ADR 0050 et 0054)

Codex peut ouvrir des pull requests sur une issue qui lui est confiée par une mission écrite (`docs/codex/missions.md`) : tests, traductions et typographie, fichiers `.env.example`, refactorings mécaniques, code dont le contrat est déjà dans `docs/api/openapi.yaml`, et, depuis l'ADR 0054, les stories `validation-humaine` (apps mobiles comprises). Une pull request `validation-humaine` écrite par Codex n'est fusionnée qu'après la relecture complète du diff par l'agent du dossier, l'avis de l'agent `conformite` sur le dernier état, une revue `@codex review` par une autre session Codex, la relecture `design` si un écran est touché, et l'accord du product owner titulaire (ADR 0049). Jamais sur `docs/decisions/`, le contrat d'API ou le modèle de données, les workflows, les secrets. Mêmes règles que les agents : une issue, une branche, une pull request, grille cochée, CI verte. Seul l'agent `product-owner` poste les missions et fusionne.

## Économie de contexte

- Ne jamais lire `docs/api/openapi.yaml` en entier (340 Ko) : chercher la route avec `grep`, puis lire la plage de lignes utile.
- Pour `docs/conception/dossier-conception.md` et `docs/conception/evenements-modules.md`, lire seulement la section utile à la story.
- Chaque fichier de `.claude/agents/` fixe son modèle : `opus` pour `architecte`, `conformite` et `securite`, `sonnet` pour les autres.

## Fusion et actions humaines (ADR 0008)

- **Fusion dans `main`** : seul l'agent `product-owner` fusionne, quand la revue Codex est faite sur le dernier commit sans remarque P0 ou P1 ouverte, que chaque fil a une réponse, que la CI est verte et que la grille est cochée. Les autres agents ne fusionnent pas.
- **Pull requests `validation-humaine`** : fusion seulement après la revue de l'agent `conformite` et l'accord écrit du product owner titulaire. Cet accord est donné d'avance (ADR 0049) quand toutes les conditions de fusion sont réunies ; il n'est demandé que si la pull request porte un choix ouvert entre deux options ou plus.
- **Actions humaines du backlog** : l'agent `product-owner` les pilote. Il prépare options, recommandation, messages et dossiers ; le product owner titulaire choisit ou fait le seul geste qu'aucun agent ne peut faire.

## Points de contrôle humains : ce qu'aucun agent ne fait

- Fusionner une pull request `validation-humaine` sans l'accord écrit du product owner titulaire (accord permanent de l'ADR 0049, sauf choix ouvert).
- Payer, signer, accepter des conditions ou prouver une identité (comptes des stores, contrats des opérateurs de paiement, commande de serveur, CDP, commune). Les agents préparent jusqu'au dernier geste.
- Créer, lire ou committer des secrets réels : clés API de paiement, mots de passe, jetons, certificats de production. Les secrets vivent hors du dépôt ; le dépôt ne contient que des fichiers `.env.example`.
- Déployer en production, publier sur Google Play ou l'App Store, envoyer des SMS ou des notifications à de vrais utilisateurs.
- Utiliser les clés de production de Wave ou d'Orange Money. Uniquement leurs environnements de test.
- Signer, accepter ou modifier un contrat, des conditions générales ou une déclaration administrative (CDP, stores, opérateurs).
- Décrire dans ce dépôt public une faille exploitable non corrigée ou un secret exposé : canal privé vers le product owner titulaire (ADR 0098).
- Changer une décision de `docs/decisions/` ou le périmètre d'un lot. Proposer, puis attendre la validation du product owner.

Toute pull request qui touche au **paiement**, à l'**authentification**, aux **données personnelles** ou aux **positions GPS** porte le label `validation-humaine` : revue de l'agent `conformite` et accord écrit du product owner titulaire avant fusion. Une relecture par un développeur expérimenté reste recommandée avant l'ouverture au public.

## Définition de « terminé »

- Les critères d'acceptation de la story sont tous vérifiés, et la preuve est dans la pull request (test, capture, journal).
- Tests automatiques ajoutés et CI verte.
- Documentation mise à jour si le comportement visible, l'API ou le modèle de données change.
- Tout écran ou visuel modifié (apps, back-office, site public) : captures jointes à la pull request et relecture de l'agent `design` contre la charte et les ressources du client (logo, couleurs, textes). Une capture provisoire ou de débogage n'est jamais publiée.
- Avant toute mise en ligne publique (site, fiche des stores) : contrôle en ligne après publication (page affichée, liens, HTTPS), avec la preuve dans la pull request ou l'issue.
- Revue de l'agent `conformite` faite si la pull request porte le label `validation-humaine`.
- Boucle de revue Codex terminée ; accord du product owner titulaire si `validation-humaine` ; pull request fusionnée par l'agent `product-owner`.

## Conventions techniques

- **Langue** : identifiants de code en anglais ; documentation, messages de commit, libellés d'interface en français. Textes d'interface toujours dans les fichiers de traduction, jamais en dur. Français seul partout : apps passager et chauffeur, back-office, SMS et notifications (ADR 0057). Aucune bascule de langue.
- **Back-end** : Java 21, Spring Boot 3, Spring Modulith. Package racine `sn.fidju`. Un module par domaine : `account`, `pricing`, `ride`, `dispatch`, `tracking`, `payment`, `driver`, `fleet`, `safety`, `notification`. Les modules communiquent par événements ou par leur API publique, jamais par leurs classes internes.
- **API** : REST sous `/api/v1`, contrat OpenAPI d'abord. Temps réel par WebSocket STOMP sous `/ws`.
- **Base de données** : PostgreSQL avec PostGIS et TimescaleDB. Migrations Flyway uniquement, jamais de modification de schéma à la main. Coordonnées en `geography(Point, 4326)`.
- **Montants** : francs CFA entiers (XOF) en `long` ou `bigint`. Jamais de type flottant pour l'argent.
- **Dates** : stockées en UTC, affichées dans le fuseau `Africa/Dakar`.
- **Statuts de course** : `DEMANDEE`, `RECHERCHE`, `DISPATCH_OPERATEUR`, `ACCEPTEE`, `SUR_PLACE`, `EN_COURSE`, `TERMINEE`, `PAYEE`, `ANNULEE`. Toute transition est journalisée.
- **Mobile** : Flutter stable, une base de code par app, composants partagés dans `mobile/shared/` si besoin. Fonctionnement en réseau dégradé obligatoire : file locale et renvoi.
- **Back-office** : Angular, MapLibre GL, interface utilisable à partir de 1280 px de large.
- **Charte** : jaune `#F6C21C`, noir `#141414`, vert `#1B7A2E`, police Outfit. Les maquettes de référence sont décrites dans `docs/conception/maquettes.md` ; la charte détaillée et le prototype sont tenus par l'agent `design` dans `docs/design/`.
- **Accessibilité** : zones tactiles d'au moins 48 dp, contrastes WCAG AA.

## Rapports

- Point quotidien : `docs/rapports/AAAA-MM-JJ.md`, rédigé par l'agent `product-owner` (fait, en cours, bloqué, décisions attendues).
- Les blocages qui demandent une décision humaine sont listés en tête du rapport, en une ligne chacun.
