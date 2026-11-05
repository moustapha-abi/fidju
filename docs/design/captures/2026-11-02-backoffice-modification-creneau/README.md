# Captures de la modification d'un créneau au back-office

Story L1-DRV-04, partie 2b (issue #147), branche `lot1/backoffice-modification-creneau`. Captures à 1280 × 800, largeur minimale du back-office, dans la mise en page réelle (menu latéral, logo), section « Planning des services » de l'écran « Chauffeurs et services ». Heure du poste fixée au 2 novembre 2026, 10 h à Dakar.

| Fichier | État |
| --- | --- |
| `01-planning-action-modifier-1280x800.png` | Liste du planning : actions « Modifier » et « Annuler le créneau » sur les seuls créneaux prévus dont le début n'est pas atteint ; aucune action sur le créneau au service ouvert ni sur le créneau annulé |
| `02-volet-modifier-pre-rempli-1280x800.png` | Volet « Modifier le créneau » pré-rempli (chauffeur, véhicule, début, fin à l'heure de Dakar, note), statut du créneau en tête ; boutons « Fermer sans enregistrer » et « Enregistrer les modifications » |
| `03-refus-debut-deja-passe-1280x800.png` | Refus `422 PLANNED_SHIFT_START_IN_PAST` : message sous le champ « Début », qui reçoit le focus, sans message général |
| `04-refus-chevauchement-1280x800.png` | Refus `409 PLANNED_SHIFT_CONFLICT` : message général, sans le texte du serveur |
| `05-aucune-modification-1280x800.png` | Envoi sans aucun champ changé : rien n'est envoyé, message d'information |
| `06-creneau-devenu-non-modifiable-1280x800.png` | Refus `409 PLANNED_SHIFT_NOT_EDITABLE` : créneau relu (`getPlannedShift`) à la place des champs (chauffeur, véhicule, début, fin, statut, dans l'ordre du volet d'annulation), message, « Fermer » seul ; la ligne de la liste passe à « Annulé » |
| `07-message-creneau-modifie-1280x800.png` | Créneau modifié : annonce, planning relu avec les mêmes filtres, nouvel horaire affiché |
| `08-chauffeur-desactive-vehicule-sorti-1280x800.png` | Créneau dont le chauffeur est désactivé et le véhicule sorti de la flotte : les deux restent au choix, marqués « (compte désactivé) » et « (sorti de la flotte) » |

## Méthode

- Back-office servi en local (`ng serve`) avec une session simulée (rôle `FLEET_MANAGER`) à la place de Keycloak, le temps des captures. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : chauffeurs « Aliou Démo », « Fatou Démo », « Moussa Démo » et « Ibou Démo » (compte désactivé), plaques `DEMO-ZG-01` à `DEMO-ZG-04` (`DEMO-ZG-04` sortie de la flotte), note suffixée « (démo) ».
- Corps envoyés pendant les captures, relevés dans le journal du navigateur : `{"startsAt":…}`, `{"endsAt":…}`, puis `{"startsAt":…,"endsAt":…}` ; chacun avec une clé `Idempotency-Key`. Seuls les champs changés partent.
- Seuls messages rouges de la console : le journal réseau des réponses simulées en erreur (422, puis deux 409).
