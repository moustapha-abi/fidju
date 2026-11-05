# 0044 — Flotte en direct, suite : nom du chauffeur au dernier point et portée de C5 sur les sujets WebSocket

- Statut : acceptée
- Date : 5 novembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite donnée le 5 novembre 2026 au soir, en direct dans la session de l'agent `product-owner` : « 1- tel quel, 2-oui, ok pour pr#196 ».
- Complète : ADR 0043 (tricycle hors service sur la « Flotte en direct » et suivi en direct par le support, C5). L'ADR 0043 est acceptée et ne se modifie pas : cette ADR tranche deux de ses questions ouvertes.

## Contexte

L'ADR 0043 a laissé ouvertes, entre autres, deux questions :

1. **Nom du chauffeur au dernier point du service précédent** : à l'ouverture d'un nouveau service, tant que sa première position n'est pas arrivée, le nom du nouveau chauffeur s'affiche au dernier point du service précédent, donc à une position qui n'est pas la sienne. À accepter tel quel ou à corriger.
2. **Portée de la réponse C5 au-delà des deux routes** : la question tranchée par l'ADR 0043 ne portait que sur `listLatestVehiclePositions` et `getLatestVehiclePosition`. Le constat C5 cite aussi les sujets WebSocket `/topic/fleet/positions` (`SUPPORT`, `ADMIN`) et `/topic/rides/{rideId}/driver-position` (`SUPPORT`).

La PR #196 (note d'information des chauffeurs, registre des traitements T3, dossier CDP et revue du contrat v1 alignés sur l'ADR 0043) attendait l'accord écrit du product owner titulaire.

## Décision

1. **Nom du nouveau chauffeur au dernier point du service précédent** : **accepté tel quel**. Aucune correction n'est demandée.
2. **Portée de la réponse C5** : **oui**. La réponse C5 de l'ADR 0043 vaut aussi pour les sujets WebSocket `/topic/fleet/positions` (`SUPPORT`, `ADMIN`) et `/topic/rides/{rideId}/driver-position` (`SUPPORT`). Les rôles du contrat 3.3.0 restent inchangés.
3. **PR #196** : accord donné. La PR est fusionnée dans `main`.

## Questions au product owner titulaire et réponses

| N° | Question | Options | Réponse |
| --- | --- | --- | --- |
| 1 | Nom du nouveau chauffeur affiché au dernier point du service précédent, tant que sa première position n'est pas arrivée | accepter tel quel ; corriger | **tel quel** |
| 2 | La réponse C5 vaut-elle aussi pour `/topic/fleet/positions` et `/topic/rides/{rideId}/driver-position` ? | oui, rôles du contrat 3.3.0 inchangés ; non | **oui** |
| 3 | Accord sur la PR #196 | accord ; refus | **accord** (« ok pour pr#196 ») |

### Questions ouvertes

- **Véhicule `RETIRED` lisible en détail** (constat B7) : reste ouvert.
- **Nouvelle remise de la note aux chauffeurs déjà informés, et version wolof** : à faire avant toute donnée réelle ; modalités et calendrier non fixés.
- Restent ouvertes, sans changement : durées de conservation des positions (L0-H8, #17), heures d'ouverture et cadences (L1-TRK-01).

## Conséquences

### Architecte

- Aucune modification du contrat 3.3.0.

### Back-end, back-office et mobile

- Aucune modification du code.

### Conformité

- Vérifier que le registre des traitements (T3) et la note d'information des chauffeurs couvrent les sujets WebSocket `/topic/fleet/positions` et `/topic/rides/{rideId}/driver-position` : ils renvoient aux rôles du contrat 3.3.0 ; compléter si la mention manque.

### Product owner

- Réponses à consigner dans l'issue #123.
- Question ouverte tranchée sous L1-TRK-01 dans `docs/backlog/lot-1.md`, avec renvoi à cette ADR.
- Questions encore ouvertes ci-dessus rappelées au point quotidien jusqu'à leur réponse.
