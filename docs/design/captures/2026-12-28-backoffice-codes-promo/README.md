# Codes promotionnels, back-office (L1-PRC-02, #818)

Maquettes (prototype, parcours 13, proposition 74 du README de design), 1280 × 800, densité 2, police Outfit, données fictives ; les valeurs des codes sont des exemples. Script : `docs/design/apercus/capturer-codes-promo.js`. Ce ne sont pas des captures du back-office livré.

| Fichiers | États |
| --- | --- |
| `01` à `05` | Liste, liste vide, chargement, échec, recherche sans résultat |
| `06` | Autre rôle : accès refusé |
| `07` à `15` | Création : vide, remplie, saisies refusées, code existant, réduction égale au prix refusée (`11`), code de moins de 6 caractères refusé (`09`), envoi, erreur, réponse non reçue, code créé |
| `16` à `19` | Détail : usages, sans usage, usages en échec, journal des modifications |
| `20` à `24` | Modification : code utilisé, code neuf, refus 409, erreur, réponse non reçue |
| `25`, `26` | Désactivation et code désactivé |
