# 0051 — Espace insécable : unités de mesure seulement

- Statut : acceptée
- Date : 8 novembre 2026
- Décideur : Moustapha, product owner titulaire

## Contexte

La relecture design de la pull request #186 a laissé une question ouverte : la règle de l'espace insécable entre un nombre et ce qui le suit s'étend-elle aux noms comptés (« 15 chiffres », « 3 courses ») ou seulement aux unités de mesure ? Une mission confiée à Codex sur l'issue #177 s'est arrêtée sur cette question le 8 novembre 2026. Le product owner titulaire a répondu : « A » (unités de mesure seulement).

## Décision

1. L'espace insécable U+00A0 s'applique devant « : ; ! ? », à l'intérieur des guillemets « » et entre un nombre et son unité de mesure, y compris en toutes lettres (« 10 minutes », « 5 jours », « 500 FCFA »).
2. Aucune espace insécable n'est exigée entre un nombre et un nom compté (« 15 chiffres », « 3 courses »).
3. Ne pas utiliser U+202F ni U+2011, non vérifiés dans la police Outfit embarquée.

## Conséquences

- Le back-office comporte encore des unités en toutes lettres avec une espace ordinaire (`{{days}} jours` dans `backoffice/src/app/i18n/fr.json`) et `typography.spec.ts` accepte « 10 minutes » avec une espace ordinaire. La mission Codex du back-office (issue #177, point 1) est reprise, limitée aux unités de mesure : espace insécable dans ces textes, test aligné sur la règle.
- Les noms comptés (« caractères », « chiffres », « courses ») ne changent pas.
- La règle est inscrite dans `docs/design/charte.md`, section 9 (issue #177, point 3).
