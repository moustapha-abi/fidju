# 0029 — Site public hébergé sur GitHub Pages

- Statut : acceptée
- Date : 28 octobre 2026
- Décideur : Moustapha, product owner (réponse au point du 28 octobre 2026, décision 3, issue #81)
- Précise l'ADR 0026, qui laissait le lieu d'hébergement du site public à choisir.

## Contexte

Le site public de `fidju.sn` (story L0-08, #81) comprend une page de présentation et la politique de confidentialité. Apple, Google Play et Wave s'y réfèrent. Il doit être en ligne avant le 5 novembre 2026.

Options présentées :
- **(A) GitHub Pages**, depuis ce dépôt, HTTPS fourni ;
- **(B) le serveur de recette OVHcloud**, qui se redéploie à chaque fusion sur `main` ;
- **(C) l'hébergeur du domaine.**

Recommandation de l'agent : A.

## Décision

- **Option A.** Le site public est publié par GitHub Pages depuis ce dépôt, sous le domaine personnalisé `fidju.sn`, avec HTTPS imposé.
- Ses sources vivent dans un dossier dédié du dépôt. Elles sont publiées après fusion sur `main`, comme le reste du code : pull request, revue Codex et, pour la politique de confidentialité, revue `conformite` et accord du product owner titulaire (story `validation-humaine`).

## Conséquences

- **Indépendance de la recette** : le site ne dépend pas du serveur de recette. Une panne ou un redéploiement de la recette ne le touche pas, et la mise en production à venir ne le déplace pas.
- **Dernier geste humain** : déclarer le domaine `fidju.sn` chez son bureau d'enregistrement, avec les enregistrements DNS donnés par la documentation de GitHub Pages. La vérification du domaine dans les réglages GitHub du compte est recommandée contre la prise de contrôle du domaine. Les agents préparent les valeurs ; le product owner titulaire les saisit.
- **Données** : GitHub, hébergeur hors d'Europe, reçoit les journaux techniques des visites (adresse IP). Le site ne dépose ni cookie ni traceur et ne collecte aucune donnée par formulaire. L'agent `conformite` vérifie que la politique de confidentialité et le registre des traitements le mentionnent. L'ADR 0004 (hébergement en Europe) reste valable pour la plateforme et ses données.
- **Dépôt** : nouveau dossier du site et workflow de publication, à créer par l'agent `devops` dans la story L0-08. La structure du dépôt dans `CLAUDE.md` sera complétée dans la même PR.
