# Captures du refus d'une date antérieure à la création du véhicule

L1-FLT-02 et L1-TRK-01 (issue #123), contrat 3.20.0 : `422 ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION` sur `recordOdometerReading` (`recordedAt`) et `recordMaintenance` (`performedAt`). Le message s'affiche sous le champ de date, jamais sous le kilométrage ; le refus `ODOMETER_INVALID` reste sous le kilométrage. Branche `lot1/backoffice-releve-date-anterieure`. Mise en page réelle (menu latéral, logo FIDJU, volet), 1280 px et 1440 px, 1 000 px de haut, densité 2, Chromium, fuseau `Africa/Dakar`. Compte gestionnaire de flotte.

| Fichier | État |
| --- | --- |
| `01-saisie-releve-date-anterieure-*.png` | Volet « Saisir un relevé de kilométrage » : date saisie le 01/10/2026, véhicule créé le 20/10/2026 à 08:00 ; champ de date en erreur, message « Cette date est antérieure à l'enregistrement du véhicule dans FIDJU. Choisissez une date à partir du 20/10/2026 · 08:00. », kilométrage sans erreur |
| `02-saisie-entretien-date-anterieure-*.png` | Volet « Enregistrer un entretien réalisé » : même refus sous « Date de réalisation », kilométrage sans erreur |

## Méthode

- Back-office construit en local avec une session simulée à la place de Keycloak, dans une copie hors du dépôt (substitution non versionnée).
- API simulée (Node) avec des données fictives : plaques `DEMO-ZG-01` et `DEMO-ZG-02`, gestionnaire « Fatou DÉMO ». Toute saisie reçoit le refus 422.
- Limite : le champ `datetime-local` s'affiche au format du navigateur de capture (mois/jour, 12 h), non au format français d'un poste réglé en `fr-FR`. Cela ne vient pas de l'application.
