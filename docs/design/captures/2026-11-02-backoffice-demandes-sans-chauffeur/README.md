# Captures des demandes sans chauffeur au back-office

Story L1-DSP-02, partie 2b (issue #154), branche `lot1/backoffice-demandes-sans-chauffeur`. Captures à 1280 × 800, largeur minimale du back-office, dans la mise en page réelle (menu latéral, logo, en-tête).

| Fichier | État |
| --- | --- |
| `01-liste-1280x800.png` | Liste remplie : demandes des plus anciennes aux plus récentes, heure de la demande et attente, origine, trajet, client, montant dû, actions « Attribuer » et « Annuler » |
| `02-vide-1280x800.png` | Aucune demande en attente |
| `03-volet-attribution-1280x800.png` | Volet « Attribuer la course » : récapitulatif, chauffeurs disponibles (nom, matricule, tricycle, sans note), un chauffeur choisi |
| `04-erreur-409-chauffeur-1280x800.png` | Refus `409 DRIVER_NOT_AVAILABLE` : message, chauffeurs disponibles relus, choix effacé, nouvel envoi possible |
| `05-erreur-409-course-1280x800.png` | Refus `409 RIDE_NOT_AWAITING_OPERATOR` : message, liste des demandes relue derrière le volet, seul « Fermer » reste |
| `06-liste-apres-attribution-1280x800.png` | Course attribuée : elle quitte la liste, annonce de la page |

## Méthode

- Back-office servi en local (`ng serve`) avec une session simulée (rôle `OPERATOR`) à la place de Keycloak, le temps des captures. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : lieux et clients suffixés « (démo) », chauffeurs « Aliou Démo » et « Fatou Démo », plaques `DEMO-ZG-01` et `DEMO-ZG-03`. La route `listDrivers` est simulée d'après le contrat (elle est réalisée en parallèle côté cœur).
- Seuls messages rouges de la console : le journal réseau des deux réponses 409 simulées.
