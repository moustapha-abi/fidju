# App passager : accueil « Une course reste à payer » (L1-PAY-02, issue #268)

Référence : maquette `accueil-a-payer` du prototype, capture `../2026-12-28-passager-paiement-wave-en-ligne/25-accueil-course-a-payer.png` ; ADR 0071, décision 1.

Les PNG ne sont pas encore produits. Ils se produisent depuis `mobile/passager`, avec Flutter 3.47.7 :

```sh
flutter test --dart-define=FIDJU_CAPTURE=true --update-goldens \
  test/features/payment/unpaid_ride_captures_test.dart
```

| Fichier attendu | État |
| --- | --- |
| `01-accueil-course-a-payer.png` | Course terminée et non payée |
| `02-accueil-course-a-payer-sans-reseau.png` | La même, réseau coupé |
| `30-texte-130-accueil-course-a-payer.png` | Texte à 130 % |

## Textes

| Clé (`app_fr.arb`) | Texte |
| --- | --- |
| `unpaidRideTitle` | Une course reste à payer |
| `unpaidRideText` | Vous pourrez commander à nouveau après le paiement. |
| `trackingAmountDueLabel` | Montant dû |
| `priceAmount` | 500 FCFA (montant fictif) |
| `unpaidRidePay` | Payer cette course |
| `waveOfflineBanner` (sans réseau) | Hors connexion. Le paiement ne peut pas être vérifié. |
| `accountTitle` (passager connecté) | Libellé existant du compte |
