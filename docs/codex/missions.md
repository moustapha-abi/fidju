# Missions confiées à Codex

Procédure de l'ADR 0050. L'agent `product-owner` tient cette page : il choisit les issues à confier, poste la mission et suit le résultat dans le point quotidien.

## Qui fait quoi

| Étape | Qui |
| --- | --- |
| Choisir l'issue, vérifier qu'elle est dans le périmètre autorisé (ADR 0050, points 2 et 3) | agent `product-owner` |
| Poster le commentaire de mission sur l'issue (modèle ci-dessous), ajouter le label `codex` | agent `product-owner` |
| Écrire le code, ouvrir la pull request, remplir la grille | Codex |
| Relire le diff, demander les corrections, `@codex review` | agent du dossier concerné |
| Fusionner | agent `product-owner` (ADR 0008) |

Aucune mission n’est postée avant la fusion de la pull request qui porte l’ADR 0050.

## Modèle de commentaire de mission

```
@codex Mission d'implémentation (ADR 0050).

Lire d'abord CLAUDE.md et AGENTS.md à la racine.

Issue : #<numéro>
Branche : lot<N>/<module>-<sujet-court>
Dossiers autorisés : <liste>
Hors périmètre : <liste> ; ne pas toucher docs/decisions/, docs/api/, aux workflows ni aux secrets.

À faire :
1. <tâche précise>
2. <tâche précise>

Critères d'acceptation : ceux de l'issue, repris ici.
<critère 1>
<critère 2>

Livrable : une seule pull request, modèle .github/PULL_REQUEST_TEMPLATE.md rempli (issue liée, comment tester, grille cochée, preuves), commits « type(module): message » en français. Ne pas fusionner.
Si une source de vérité se contredit ou si un choix de produit est nécessaire : s'arrêter et l'écrire dans l'issue.
```

Le déclenchement par `@codex` dans un commentaire d'issue est à confirmer au premier essai. S'il ne démarre pas de tâche, ouvrir la tâche depuis l'interface Codex avec le même texte.

## Première vague

Trois missions sans label `validation-humaine`, sans décision de produit, vérifiables par la CI.

### Mission 1 — issue #132 : variables d'exemple de la recette

- Branche : `lot1/devops-recette-env-example`
- Dossiers autorisés : `infra/recette/` (`.env.example`, `compose.yaml`, `images/backoffice.Dockerfile`, `images/carte.Dockerfile`)
- À faire :
  1. Ajouter `FIDJU_CARTE_IMAGE=` à `infra/recette/.env.example`, à la suite de `FIDJU_CORE_IMAGE` et `FIDJU_BACKOFFICE_IMAGE`, dans le même format.
  2. Retirer la capacité de fichier du binaire Caddy dans les images `carte` et `backoffice` (`setcap -r /usr/bin/caddy`), puis supprimer `cap_add: [NET_BIND_SERVICE]` des seuls services `carte` et `backoffice` de `compose.yaml` ; laisser celui du service qui écoute sur les ports 80 et 443.
- Critères : toutes les variables exigées par `compose.yaml` figurent dans `.env.example` ; `docker compose config` ne signale aucune variable manquante avec un `.env` copié de l'exemple ; les deux images démarrent sans la capacité.
- Relecture : agent `devops`. Fusion hors `validation-humaine`.

### Mission 2 — issue #177 : typographie française du back-office

- Branche : `lot1/backoffice-typographie-fr`
- Dossiers autorisés : `backoffice/src/app/i18n/`, tests du back-office
- À faire : passer en revue `backoffice/src/app/i18n/fr.json` : espace insécable U+00A0 devant « : ; ! ? », à l'intérieur des guillemets « », entre un nombre et son unité. Ne pas utiliser U+202F ni U+2011. Mettre à jour les tests qui comparent le texte exact.
- Critères : aucune clé n'a d'espace ordinaire devant la ponctuation haute ; les tests du back-office passent ; aucun changement de sens ni de clé.
- Relecture : agent `backoffice`.

### Mission 3 — issue #177 : typographie française des apps mobiles

- Branche : `lot1/mobile-typographie-fr`
- Dossiers autorisés : `mobile/passager/lib/l10n/app_fr.arb` et `mobile/chauffeur/lib/l10n/app_fr.arb`, tests associés
- À faire : mêmes règles que la mission 2, sur les fichiers `fr` seulement ; ne pas toucher aux fichiers `app_wo.arb`.
- Critères : les tests Flutter passent ; aucune clé renommée ni supprimée.
- Relecture : agent `mobile`.

Le point 3 de l'issue #177 (règle dans `docs/design/charte.md`) reste à l'agent `design`, dans une pull request à part.

## Deuxième vague (après retour d'expérience)

À décider avec le product owner titulaire après les trois premières pull requests : partie back-end de `L1-FLT-02` (#112), tests manquants des modules `fleet` et `account`, écrans répétitifs du back-office dont l'API est déjà au contrat. Les stories `validation-humaine` ne sont pas concernées.

## Suivi

Pour chaque mission, le point quotidien indique : issue, pull request, nombre de tours de revue, CI, résultat. Après trois pull requests, l'agent `product-owner` écrit le bilan (qualité, tours de revue, quota économisé) pour que le product owner titulaire confirme ou ajuste l'ADR 0050.
