# Captures : récapitulatif de fin de service, bouton « Terminer »

Issue #107 (réf. #301, #532), ADR 0010 (connexion par identifiant), ADR 0012 (remise de caisse créée par le système), ADR 0056 (téléphone en portrait), ADR 0057 (français seul), ADR 0058 (tailles 64 / 72 / 96 dp). Décision du product owner titulaire du 6 décembre 2026 : le chauffeur est déconnecté dès que le cœur accepte la fermeture du service ; le récapitulatif reste affiché jusqu'à « Terminer ». Ces captures remplacent les captures 16 à 19 de `../2026-12-05-chauffeur-encaissement-portrait/`.

Écran `c_recap` du prototype, 360 × 800 dp, densité 2 (720 × 1600 px), Chromium en français, police Outfit du site, rendu par `docs/design/apercus/capturer-chauffeur.js --lot=encaissement`. Données fictives (chauffeur « Modou DÉMO », tricycle 02, courses `C-DEMO-…`).

| Fichier | Écran et état |
| --- | --- |
| `16-recapitulatif-nominal-fr.png` | Récapitulatif nominal : montant attendu de la remise, remise créée automatiquement, ligne « Vous êtes déconnecté du téléphone », « Terminer » (jaune, 72 dp) seul |
| `17-recapitulatif-sans-reseau-fr.png` | Idem, réseau perdu après l'acceptation : bandeau « Hors réseau », récapitulatif inchangé |
| `18-recapitulatif-course-non-payee-fr.png` | Une course restée non payée : ligne en jaune clair, hors de la remise |
| `19-recapitulatif-course-non-payee-sans-reseau-fr.png` | Cas le plus chargé : course non payée et sans réseau |

## Ce qui change

- « Fermer et me déconnecter » devient « Terminer » (72 dp) et mène à l'écran de connexion ; « Revenir au service » disparaît du récapitulatif.
- Une ligne à coche dit que la déconnexion est faite (libellé de l'app : `closeSignedOutHint`).
- L'ancienne ligne « Hors réseau : la fermeture partira après vos encaissements en attente » est retirée : le récapitulatif n'existe plus qu'après l'acceptation de la fermeture.
- Dans le prototype, sans réseau, la validation du kilométrage de fin mène à « Fermeture enregistrée sur le téléphone » (aucun récapitulatif, le cœur n'a rien accepté), comme dans l'app.
