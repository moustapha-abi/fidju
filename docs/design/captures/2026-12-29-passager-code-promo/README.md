# Code promotionnel, app passager (L1-PRC-02, #818)

Captures de l'app (golden tests, `mobile/passager/test/features/ride/price/promo_captures_test.dart`), écran de 390 × 844, données fictives. Les PNG sont produits par l'action `captures-tests` de `.github/workflows/mobile-outillage.yml` (voir `mobile/README.md`, « Outillage »). Maquette : `../2026-12-28-passager-codes-promo/` (proposition 74).

| Fichier | État |
| --- | --- |
| `01-ligne-code` | Ligne « Ajouter un code promo » |
| `02-visiteur`, `03-apres-connexion` | Visiteur sans compte : invitation, puis code vérifié après la connexion |
| `04-verification` | Vérification en cours, commande inactive |
| `05-code-valide` | Réduction et montant dû |
| `06-non-valable` à `08-deja-utilise` | Refus du cœur |
| `09-sans-reseau`, `10-pas-de-reponse` | Code non vérifié, aucune réduction |
| `11-refus-a-la-commande` | Code refusé au moment de commander |
| `12-*`, `13-*` | Texte à 130 % et 200 % ; `-bas` : même écran défilé jusqu'au bouton |
| `14-trop-d-essais` | Trop de codes essayés : message avec le délai, « Continuer sans code » |
| `15-trop-d-essais-a-la-commande` | Même limite constatée à la commande : aucune course créée, prix sans réduction |
