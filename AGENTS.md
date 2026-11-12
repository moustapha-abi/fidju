# FIDJU — Instructions pour Codex

## Règles communes

Avant toute intervention, y compris une revue de pull request, lire intégralement `CLAUDE.md` à la racine et respecter ses règles. Ce fichier reste la référence commune de l'équipe ; ne pas en maintenir une copie ici. Si `CLAUDE.md` est inaccessible, signaler cette limite avant de poursuivre.

Respecter l'ordre des sources défini dans `CLAUDE.md` : décisions validées, dossier de conception, backlog, puis contrat OpenAPI. En cas de contradiction, s'arrêter et la signaler dans l'issue concernée sans arbitrage autonome.

Respecter les responsabilités par dossier et le cycle une issue, une branche `lot<N>/<module>-<sujet-court>`, une PR. Ne pas élargir le périmètre du lot ni modifier une décision validée sans validation du product owner.

## Mode implémentation (ADR 0050 et 0054)

Quand une issue t'est confiée par un commentaire de mission (modèle dans `docs/codex/missions.md`) :

- travailler uniquement dans les dossiers autorisés par la mission, sur une branche `lot<N>/<module>-<sujet-court>`, avec une seule pull request ;
- remplir `.github/PULL_REQUEST_TEMPLATE.md` (issue liée, comment tester, grille, preuves) et lancer les tests du dossier modifié avant de pousser ;
- messages de commit au format Conventional Commits, en français ;
- ne pas lire `docs/api/openapi.yaml` en entier : chercher la route utile ;
- une mission peut porter sur une story `validation-humaine` (ADR 0054) : poser le label sur la pull request, le signaler dans sa description et ne rien considérer comme validé avant les revues obligatoires (agent du dossier, agent `conformite`, `@codex review` par une autre session, agent `design` si un écran est touché, accord du product owner titulaire) ;
- s'arrêter et le signaler dans l'issue si la mission demande de modifier une décision de `docs/decisions/`, le contrat d'API, le modèle de données, un workflow de CI ou de déploiement, ou de créer, lire ou utiliser un secret réel ou une clé de production, si elle demande une décision d'architecture, de produit ou d'UX non écrite, ou si deux sources de vérité se contredisent ;
- ne jamais fusionner.

## Garde-fous humains

- Ne jamais fusionner dans `main` : la fusion appartient à l'agent `product-owner`, selon l'ADR 0008.
- Ne jamais créer, lire ou committer des secrets réels. Utiliser uniquement les exemples de configuration et les environnements de test autorisés.
- Ne pas déployer en production, publier sur les stores ou envoyer de SMS ou notifications à de vrais utilisateurs.
- Ne pas signer, accepter ou modifier de contrats, conditions générales ou déclarations administratives.
- Une revue Codex ne remplace ni l'accord du product owner sur une PR `validation-humaine`, ni la revue de l'agent `conformite`.

## Code Review Rules

Appliquer les règles de `CLAUDE.md` aux fichiers modifiés et à leurs usages. Vérifier en particulier :

- **Argent** : montants XOF entiers, en `long` ou `bigint`, jamais en flottant ; signaler les conversions ou calculs qui introduisent une perte de précision.
- **Contrats et architecture** : conformité au contrat OpenAPI sous `/api/v1` et aux messages STOMP sous `/ws` ; échanges entre modules par événements ou API publiques, sans accès à leurs classes internes.
- **Données** : migrations Flyway pour le schéma, coordonnées en `geography(Point, 4326)`, dates stockées en UTC et affichées dans `Africa/Dakar`.
- **Courses et réseau dégradé** : transitions conformes aux statuts du projet et journalisées ; file locale et renvoi côté mobile.
- **Validation sensible** : une PR touchant paiement, authentification, données personnelles ou positions GPS doit porter `validation-humaine`, recevoir la revue `conformite` et l'accord écrit du product owner titulaire avant fusion (ADR 0008). Signaler les exigences manquantes ; ne pas déduire une validation de la seule description de la PR.
- **Preuves** : critères d'acceptation vérifiés, tests du code métier et résultats CI ; documentation actualisée en cas de changement du comportement visible, de l'API ou du modèle de données.
- **Interface** : textes dans les fichiers de traduction, en `fr` seul pour les apps mobiles et le back-office, sans bascule de langue (ADR 0057), zones tactiles d'au moins 48 dp et contrastes WCAG AA.

Formuler les constats en français, avec un emplacement précis, l'impact concret et la règle applicable. Distinguer défaut de code et validation encore attendue. Ne pas présenter comme vérifié un test non exécuté, une CI inaccessible ou une approbation absente.
