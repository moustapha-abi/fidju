# 0043 — Tricycle hors service sur la « Flotte en direct » et suivi en direct par le support (C5)

- Statut : acceptée
- Date : 5 novembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite donnée le 5 novembre 2026 au soir, en direct dans la session de l'agent `product-owner` : « B, pour C5 oui ».
- Complète : ADR 0011 (positions hors service), ADR 0022 (conservation des positions GPS), contrat 3.3.0 (`listLatestVehiclePositions`, `getLatestVehiclePosition`)
- Numérotation : le numéro 0042 est pris par le brouillon « Arbitrages du 5 novembre 2026, suite » (branche `lot1/decisions-arbitrages-5-novembre-bis`), d'où le numéro 0043. Cette ADR ne modifie pas ce brouillon.

## Contexte

Les PR #193 (routes de dernière position, L1-TRK-01, partie 2a) et #194 (écran « Flotte en direct » du back-office, partie 2b) ont été fusionnées le 5 novembre 2026. Elles appliquent le contrat 3.3.0 : la dernière position renvoyée est la dernière position en service, les positions hors service n'y figurent pas (ADR 0011). Quand le service est fermé, le tricycle reste donc sur la carte, à la dernière position de son service.

Les avis de l'agent `conformite` sur ces deux PR (constats B3 et F4, et B4) relèvent un écart avec les textes d'information :

- la note d'information des chauffeurs (`docs/conformite/information-chauffeurs.md`) dit que FIDJU n'affiche pas en direct la position d'un tricycle hors service, et que l'opérateur et le gestionnaire voient la position des tricycles en service ;
- le registre des traitements (T3) recommande de retirer au lot 1 le suivi en direct par `SUPPORT` et `ADMIN` (constat C5 de la revue du contrat v1), alors que le contrat 3.3.0 et les PR #193 et #194 le leur ouvrent.

Deux questions ont été posées au product owner titulaire (issue #123) :

1. Tricycle hors service sur « Flotte en direct » : A, `lastPosition` à null sans service ouvert (recommandée par la conformité) ; B, repère grisé à la dernière position de service, avec correction de la note d'information des chauffeurs et du registre T3.
2. Constat C5 : `SUPPORT` et `ADMIN` gardent-ils le suivi en direct (`x-roles` de `listLatestVehiclePositions` et `getLatestVehiclePosition`) ?

## Décision

1. **Tricycle hors service sur « Flotte en direct »** : **B**. Un tricycle sans service ouvert reste affiché, grisé, à la dernière position de son dernier service. Les positions hors service restent exclues de l'affichage en direct et des routes de dernière position (ADR 0011, inchangée). La note d'information des chauffeurs et le registre T3 sont corrigés en conséquence.
2. **Suivi en direct par `SUPPORT` et `ADMIN`** (constat C5) : **oui**. `SUPPORT` et `ADMIN` gardent l'accès à `listLatestVehiclePositions` et `getLatestVehiclePosition`. Les `x-roles` du contrat 3.3.0 restent `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN`. La recommandation C5 du registre T3 (« à retirer au lot 1 ») est levée par cette ADR.

## Questions au product owner titulaire et réponses

| N° | Question | Options | Recommandation | Réponse |
| --- | --- | --- | --- | --- |
| 1 | Tricycle hors service sur « Flotte en direct » | A, `lastPosition` à null sans service ouvert ; B, repère grisé à la dernière position de service, note d'information et registre T3 corrigés | A (conformité) | **B** |
| 2 | Suivi en direct par `SUPPORT` et `ADMIN` (C5) | oui, `x-roles` inchangés ; non, rôles retirés au lot 1 | non (conformité, registre T3) | **oui** |

### Questions ouvertes

- **Nom du chauffeur au dernier point du service précédent** (effet de bord signalé par la conformité) : à l'ouverture d'un nouveau service, tant que sa première position n'est pas arrivée, le nom du nouveau chauffeur s'affiche au dernier point du service précédent, donc à une position qui n'est pas la sienne. Cette ADR ne tranche pas : à accepter tel quel ou à corriger, réponse du product owner titulaire attendue.
- **Véhicule `RETIRED` lisible en détail** (constat B7) : reste ouvert.
- **Portée de la réponse C5 au-delà des deux routes** : le constat C5 cite aussi le sujet WebSocket `/topic/fleet/positions` (`SUPPORT`, `ADMIN`) et `/topic/rides/{rideId}/driver-position` (`SUPPORT`). La question posée ne portait que sur `listLatestVehiclePositions` et `getLatestVehiclePosition` ; l'alignement des sujets WebSocket reste à confirmer par le product owner titulaire.
- Restent ouvertes, sans changement : durées de conservation des positions (L0-H8, #17), heures d'ouverture et cadences (L1-TRK-01).

## Conséquences

### Conformité

- Avant toute donnée réelle :
  - `docs/conformite/information-chauffeurs.md` : corriger la ligne « FIDJU n'affiche pas en direct la position d'un tricycle hors service » (le tricycle reste affiché, grisé, à la dernière position de son service ; les positions hors service ne sont pas affichées) et la liste « Qui voit » (suivi en direct : opérateur, gestionnaire de flotte, support, administrateur) ;
  - registre des traitements, T3 : finalité de la carte en direct (dernière position de service gardée après la fermeture du service) ; destinataires internes (support et administrateur ajoutés au suivi en direct) ; ligne C5 « à retirer au lot 1 » remplacée par un renvoi à cette ADR ;
  - vérifier la cohérence de la politique de confidentialité du site (`docs/conformite/politique-confidentialite-site.md`, positions hors service « pas affichées sur la carte ») avec le point 1, et la corriger si besoin.
- Nouvelle information des chauffeurs, contre accusé de réception, avec la note corrigée, avant le premier service réel.

### Architecte

- Aucune modification du contrat 3.3.0.

### Back-end et back-office

- Aucune modification : les PR #193 et #194 appliquent déjà les deux points.

### Product owner

- Réponses à consigner dans l'issue #123. Critère ajouté à L1-TRK-01 dans `docs/backlog/lot-1.md`.
- Questions ouvertes ci-dessus rappelées au point quotidien jusqu'à leur réponse.
