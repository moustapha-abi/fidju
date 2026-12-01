# Captures : paiements de la course en direct dans le volet de détail

Story L1-RID-04 (issue #151) × L1-PAY-02 (issue #268), branche `lot1/backoffice-paiements-direct-detail`. Le volet de détail d'une course suit les messages `PAYMENT_*` de `/topic/rides/{rideId}/status`. Captures pleine hauteur du volet (1280 × 1700 px, échelle 2), titre, ligne « En direct » et statut de la course visibles, rôle gestionnaire de flotte, volet ouvert sur une course terminée payable par Wave.

| Fichier | État |
| --- | --- |
| `01-avant-paiement-attendu-1280.png` | Avant : « Aucun paiement », échéance du paiement, aucun paiement enregistré |
| `02-paiement-wave-en-attente-1280.png` | Après `PAYMENT_STATUS_CHANGED` (Wave en attente) : état et carte du paiement apparus sans action |
| `03-refus-puis-delai-depasse-1280.png` | Après le refus puis `PAYMENT_TIMEOUT` : « Refusé » et pastille « Délai dépassé » |
| `04-paiement-recu-course-payee-1280.png` | Après `PAYMENT_RECEIVED` (espèces) et passage à « Payée » : deux paiements, état « Réussi » |
| `05-confirmation-tardive-course-inchangee-1280.png` | Message dont la course est périmée (règle 3) : la course reste « Terminée », le paiement Wave passe quand même à « Réussi » (règle 4) |

## Méthode

Back-office servi en local (`ng serve`) avec une session et un direct simulés à la place de Keycloak et du courtier (substitution temporaire, non versionnée), API simulée par Playwright (Chromium) avec des données fictives (« démo »), messages poussés dans l'ordre du contrat.
