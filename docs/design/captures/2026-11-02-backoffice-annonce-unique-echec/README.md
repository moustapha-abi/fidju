# Captures : une seule annonce par échec d'enregistrement

Anomalie #128 (points 1 et 2), branche `lot1/backoffice-annonce-unique-echec`. Captures à 1280 × 800, largeur minimale du back-office, volet « Modifier le véhicule » de l'écran « Véhicules et tablettes », représentatif de tous les volets d'enregistrement.

| Fichier | État |
| --- | --- |
| `volet-vehicule-en-cours-1280x800.png` | Enregistrement en cours : le bouton, qui garde le focus, affiche « Enregistrement en cours… », le même texte que la zone d'annonce du volet ; « Fermer » et « Annuler » sont inactifs |
| `volet-vehicule-echec-1280x800.png` | Coupure du réseau : le message « Le serveur ne répond pas… » reçoit le focus et porte seul l'annonce de l'échec ; il n'est plus une zone d'alerte (`role="group"`, nommé par son texte) et la zone d'annonce du volet est vide |

Ce qui change à l'écran : rien de visible. Le changement porte sur ce qu'entend un lecteur d'écran : l'échec était annoncé par `role="alert"` à l'apparition du message, puis une seconde fois quand le focus s'y posait ; il ne l'est plus qu'une fois, au focus.

## Méthode

- Back-office servi en local (`ng serve`) avec une session simulée (rôles `FLEET_MANAGER` et `OPERATOR`, nom « Gestionnaire Démo ») à la place de Keycloak, le temps des captures. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium, langue française, fuseau `Africa/Dakar`) : listes des véhicules et des tablettes avec des données fictives ; la requête `PATCH` est retenue pour la capture « en cours », puis coupée (réseau indisponible) pour la capture d'échec.
- Données fictives : plaques `DEMO-ZG-01` à `DEMO-ZG-03`, modèles suffixés « (démo) », IMEI fictif.
- Vérifié dans la page au moment de la capture d'échec : focus sur le message, `role="group"`, aucun élément `role="alert"` dans le volet, zone d'annonce vide.
- Console du navigateur : aucune erreur de l'application ; seule la coupure simulée y est signalée par le navigateur.
