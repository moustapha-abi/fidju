# Captures des paiements d'une course

Story L1-PAY-01 (issue #199), branche `lot1/backoffice-paiements-course`. Le volet de détail d'une course de la page « Courses » a une section « Paiements » : une carte par tentative (`listRidePayments`). Captures à 1280 × 800, facteur 2, dans la mise en page réelle, volet défilé jusqu'à la section.

| Fichier | État |
| --- | --- |
| `01-paiements-gestionnaire-wave-especes-ecart-motif-1280x800.png` | Gestionnaire de flotte : Wave abandonné, puis encaissement en espèces réussi avec « Manque de 100 FCFA » et motif d'écart saisi par le chauffeur |
| `02-paiements-operateur-sans-motif-1280x800.png` | Opérateur : mêmes paiements, sans motif (le contrat ne le lui sert pas) |
| `03-paiements-aucun-paiement-1280x800.png` | Aucun paiement enregistré pour la course |
| `04-paiements-erreur-reessayer-1280x800.png` | Erreur 500 simulée : message dans la section et bouton « Réessayer » |

## Méthode

- Back-office servi en local (`ng serve`) avec une session simulée à la place de Keycloak (non versionnée) et une API simulée par Playwright (Chromium), données fictives (« démo »).
- Le badge « Connexion au direct… » vient de l'absence de WebSocket dans cet environnement de capture.
