# Captures de « Codes promotionnels » au back-office (partie 1)

Story L1-PRC-02, issue #818 : liste, création, modification et désactivation par l'administrateur. Maquettes : proposition 74 de `docs/design/README.md`. Branche `lot1/backoffice-codes-promo`.

Back-office Angular (serveur de développement), 1280 × 800 en densité 2, Chromium en français, fuseau `Africa/Dakar`. Keycloak et l'API sont simulés par le navigateur de capture (Playwright), avec des données fictives (codes `DEMO-…`, valeurs d'exemple). Horloge réglée au 23 octobre 2026, 10:24. Le cœur n'est pas sollicité. Le script de capture n'est pas versionné.

Contrat 3.35.0 (code de 6 à 30 caractères, pas de course gratuite) : `08` à `14` refaites et `24`, `25` ajoutées le 29 décembre 2026 ; les autres écrans ne changent pas.

| Fichiers | États |
| --- | --- |
| `01` à `07` | Liste, liste vide, chargement, erreur réseau, erreur serveur, refus 403 de l'API, recherche sans résultat |
| `08` à `15` | Création : vide, saisies refusées, remplie (haut et bas du volet), code déjà existant, erreur serveur, réponse non reçue, code créé |
| `16` à `19` | Détail, modification d'un code utilisé, code modifié, réduction refusée (`409 PROMO_CODE_NOT_EDITABLE`) |
| `20` à `22` | Désactivation : confirmation, réponse non reçue, code désactivé |
| `23` | Autre rôle (opérateur) : « Accès refusé » |
| `24`, `25` | Montant refusé (tarif d'exemple : 500 FCFA) : à la saisie, puis par le cœur (`400 VALIDATION_ERROR` sur `discountAmountXof`) quand le tarif n'a pas pu être lu |

## Limites de ces captures

- Les champs de date sont ceux du navigateur : le repère d'un champ vide (`dd/mm/yyyy`) vient du Chromium de capture, pas des textes du back-office.
- Lecteur d'écran, ordre du focus au clavier et zoom à 200 % non vérifiés dans un vrai navigateur.
