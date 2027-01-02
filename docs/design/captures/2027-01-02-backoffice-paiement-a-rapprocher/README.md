# Captures : paiement Wave à rapprocher et causes d'échec traduites

Story L1-PAY-02 (issue #268), partie back-office : alerte `PAYMENT_RECONCILIATION_REQUIRED` sur la page
« Courses » et libellés des causes d'échec. Branche `lot1/backoffice-paiement-a-rapprocher`. Pas de maquette
propre à cette alerte : le bandeau reprend la charte et la proposition `REFUND_UNCONFIRMED` de
`docs/design/README.md`.

Back-office Angular (`ng serve`, donc hors politique de sécurité du contenu de la recette), 1280 × 800,
densité 2, Chromium, fuseau `Africa/Dakar`. Keycloak, l'API et le temps réel sont simulés par le navigateur de
capture (Playwright). Le cœur n'est pas sollicité. Le script de capture n'est pas versionné. Données et comptes
« DÉMO » fictifs, rôle `SUPPORT`.

| Fichier (`-1280x800.png`) | État |
| --- | --- |
| `01-alertes-ouvertes` | Deux alertes ouvertes, « Ouvrir la course » et « Accuser réception » |
| `02-accuse-consigne` | Accusé de réception, avec la consigne du champ commentaire |
| `03-accuse-en-cours` | Accusé en cours d'envoi |
| `04-accuse-echec` | Accusé en échec (erreur 500), « Réessayer » |
| `05-accuse-deja-fermee` | Refus 409 : alerte déjà fermée, « Fermer » seul, sans « Réessayer » |
| `06-alerte-fermee` | Alerte accusée, retirée du bandeau, message de succès dans la zone d'avis |
| `07-liste-illisible` | Liste des alertes illisible, « Réessayer » |
| `08-cause-paiement` | Cause d'échec d'un paiement, dans le détail de la course |
| `09-cause-remboursement` | Cause d'échec d'un remboursement, dans le détail de la course |
| `10-ouverture-en-cours` | Ouverture de la course en cours (« Ouverture… ») |
| `11-ouverture-echec` | Course qui n'a pas pu être ouverte, « Réessayer » |
