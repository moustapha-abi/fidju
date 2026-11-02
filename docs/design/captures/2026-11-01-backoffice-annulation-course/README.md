# Captures de l'annulation d'une course au back-office

Story L1-RID-04, partie 2 (issue #151), branche `lot1/backoffice-annulation-course`. Captures à 1280 × 800, largeur minimale du back-office. Captures prises sur le commit 0bd2665 : textes qui ne promettent plus de prévenir le client ni le chauffeur (02, 03, 05), course relue par son identifiant après un refus (04).

| Fichier | État |
| --- | --- |
| `01-liste-avec-action-1280x800.png` | Liste des courses : lien « Annuler la course » sous le statut, seulement pour les statuts annulables |
| `02-volet-vide-1280x800.png` | Volet ouvert : récapitulatif de la course, conséquence, motif vide avec le focus |
| `03-motif-saisi-1280x800.png` | Motif saisi, boutons « Garder la course » et « Annuler la course » |
| `04-erreur-409-1280x800.png` | Refus `409 RIDE_NOT_CANCELLABLE` : course relue par son identifiant, statut à jour, motif en lecture seule, seul « Fermer » reste |
| `05-liste-apres-succes-1280x800.png` | Course annulée : ligne au statut « Annulée » et annonce de la page |

## Méthode

- Back-office servi en local (`ng serve`) avec une session simulée (rôle `OPERATOR`) à la place de Keycloak, le temps des captures. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chrome) avec des données fictives : lieux suffixés « (démo) », chauffeur « Modou Démo », plaque `DEMO-ZG-01`.
- Seul message rouge de la console : le journal réseau de la réponse 409 simulée.
