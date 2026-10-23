# 0016 — Back-office en français seul

- Statut : acceptée
- Date : 23 octobre 2026
- Décideur : Moustapha, product owner (message écrit du 23 octobre 2026, 18 h 48 UTC, en réponse à la question posée dans la PR #44 : « juste en français va suffire »)
- Précise : ADR 0002, pour la conséquence « Langues : français et wolof au lot 1 », qui ne vaut que pour les apps passager et chauffeur

## Contexte

Les règles communes (`CLAUDE.md`, conventions techniques) demandaient des textes d'interface en `fr` et `wo` pour toutes les applications, sans distinguer les apps mobiles du back-office. La fiche de l'agent `backoffice` prévoyait au contraire des textes en `fr` seul au lot 1. Le modèle de pull request reprenait la règle commune (« fichiers de traduction `fr` et `wo` »).

La PR #44 (squelette du back-office) a suivi la règle commune : elle a livré un fichier `wo.json` reprenant les textes français et un test de parité des clés entre `fr.json` et `wo.json`. La question de la langue du back-office a été posée au product owner titulaire dans cette pull request.

Le wolof répond au besoin des passagers et des chauffeurs, parfois peu à l'aise avec l'écrit. Le back-office sert à des utilisateurs internes, qui travaillent en français.

## Décision

- Le back-office est en français seul.
- Les apps passager et chauffeur restent en français et en wolof.

## Conséquences

- **Utilisateurs concernés** : opérateurs d'exploitation, gestionnaires de flotte, support client et administrateurs (section 2 du dossier de conception), tous sur le back-office web.
- **Textes d'interface** : ils restent dans les fichiers de traduction, jamais en dur. Le back-office n'a qu'un fichier, `fr`. Le fichier `wo` et le test de parité livrés par la PR #44 sont retirés (issue #46).
- **Langue future** : une autre langue reste possible plus tard, par ajout d'un fichier de traduction, sans reprise du code. Elle demanderait une nouvelle décision.
- **Règles communes** : dans `CLAUDE.md`, la convention de langue précise « apps passager et chauffeur en `fr` et `wo`, back-office en `fr` seul ». La case des traductions du modèle de pull request devient « `fr` et `wo` pour les apps mobiles, `fr` pour le back-office ». Les consignes de revue (`AGENTS.md`), la fiche de l'agent `backoffice` et la section 9 du dossier de conception sont alignées.
- **Hors périmètre** : les gabarits de notifications (push et SMS) et la préférence de langue des comptes passagers et chauffeurs (`fr`, `wo`) ne changent pas.
