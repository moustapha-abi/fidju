# Captures des demandes sans chauffeur au back-office

Story L1-DSP-02, partie 2b (issue #154), branche `lot1/backoffice-demandes-sans-chauffeur`. Captures à 1280 × 800, largeur minimale du back-office, dans la mise en page réelle (menu latéral, logo, en-tête). Toutes reprises après les corrections demandées par les revues conformité et design : bouton de validation jaune, textes qui demandent d'appeler soi-même le chauffeur puis de prévenir le client, choix du chauffeur retiré après un refus définitif.

| Fichier | État |
| --- | --- |
| `01-liste-1280x800.png` | Liste remplie : demandes des plus anciennes aux plus récentes, heure de la demande et attente, origine, trajet, client, montant dû (tarif unique de 500 FCFA, ADR 0007), actions « Attribuer » et « Annuler » |
| `02-vide-1280x800.png` | Aucune demande en attente |
| `03-volet-attribution-1280x800.png` | Volet « Attribuer la course » : récapitulatif, effet de l'attribution, chauffeurs disponibles (nom, matricule, tricycle, sans note), un chauffeur choisi |
| `04-erreur-409-chauffeur-1280x800.png` | Refus `409 DRIVER_NOT_AVAILABLE` : message, chauffeurs disponibles relus, choix effacé, nouvel envoi possible |
| `05-erreur-409-course-1280x800.png` | Refus `409 RIDE_NOT_AWAITING_OPERATOR` : liste des demandes relue derrière le volet ; le volet ne garde que le récapitulatif, le message et « Fermer » |
| `06-liste-apres-attribution-1280x800.png` | Course attribuée : elle quitte la liste, l'annonce demande d'appeler le chauffeur puis de prévenir le client |
| `07-volet-aucun-chauffeur-1280x800.png` | Volet sans chauffeur disponible : message, « Actualiser les chauffeurs », « Attribuer la course » désactivé |
| `08-echec-relecture-auto-1280x800.png` | Échec de la relecture automatique : la liste reste affichée, avertissement discret sous le résumé de lecture (« … : les demandes affichées peuvent ne plus être à jour. »), annoncé une fois par la zone d'état. Reprise le 2 novembre 2026 dans la PR #171 (relecture design, points 1, 3 et 4) : espaces insécables, texte reformulé sans « peut-être », introduction sans coupure entre « 30 » et « secondes » |

## Méthode

- Back-office servi en local (`ng serve`) avec une session simulée (rôle `OPERATOR`) à la place de Keycloak, le temps des captures. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : lieux et clients suffixés « (démo) », chauffeurs « Aliou Démo » et « Fatou Démo », plaques `DEMO-ZG-01` et `DEMO-ZG-03`. La route `listDrivers` est simulée d'après le contrat (elle est réalisée en parallèle côté cœur).
- Seuls messages rouges de la console : le journal réseau des réponses simulées en erreur (deux 409, puis un 503 pour la relecture automatique).
