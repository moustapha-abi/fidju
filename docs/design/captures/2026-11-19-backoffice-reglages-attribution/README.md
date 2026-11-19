# Captures des réglages d'attribution

Story L1-DSP-01, partie 3 (issue #358), branche `lot1/backoffice-reglages-attribution`. Nouvelle entrée « Réglages d'attribution » du menu, pour l'opérateur (lecture seule) et l'administrateur (lecture et saisie). Captures dans une fenêtre de 1280 × 1100 px (largeur minimale du back-office, hauteur qui laisse le menu noir couvrir toute la page), facteur d'échelle 2, dans la mise en page réelle (menu latéral, logo, en-tête).

| Fichier | État |
| --- | --- |
| `01-admin-jamais-saisi-1280x1100.png` | Administrateur, réponse `404 DISPATCH_SETTINGS_NOT_SET` : message « jamais saisis » (toute course passe aussitôt en dispatch opérateur), trois champs vides, enregistrement désactivé avec l'aide « Renseignez les trois valeurs pour pouvoir enregistrer. » |
| `02-admin-valeurs-en-vigueur-1280x1100.png` | Administrateur, réglages en vigueur affichés et préremplis ; enregistrement désactivé avec l'aide « Modifiez au moins une valeur… » |
| `03-operateur-lecture-seule-1280x1100.png` | Opérateur : valeurs en lecture seule, ni champ ni bouton |
| `04-admin-erreurs-de-validation-1280x1100.png` | Saisie refusée avant envoi : décimale, valeur 0, valeur au-delà de 2 147 483 647 |
| `05-admin-enregistrement-reussi-1280x1100.png` | Enregistrement réussi : message de succès (aligné sur les blocs), valeurs en vigueur mises à jour |
| `06-operateur-jamais-saisi-1280x1100.png` | Opérateur, réglages jamais saisis : message, pas de formulaire |
| `07-erreur-serveur-reessayer-1280x1100.png` | Erreur du serveur à la lecture (500 simulée) : message en clair et « Réessayer » |
| `08-admin-aide-bouton-grise-1280x1100.png` | Formulaire incomplet (deux valeurs sur trois) : le bouton reste grisé et l'aide « Renseignez les trois valeurs pour pouvoir enregistrer. » est visible à côté |

## Méthode

- Back-office de production servi en local, avec une session simulée (rôle `ADMIN` ou `OPERATOR`) à la place de Keycloak, le temps des captures. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium). **Les valeurs affichées (1 234 m, 56 s, 7 tentatives) sont des valeurs d'exemple sans aucune valeur recommandée** : le contrat ne fixe aucun réglage par défaut.
- Contrôle à 1280 px : aucun défilement horizontal de la page, aucune erreur dans la console. Chaque image a été relue : le menu noir couvre toute la hauteur, aucune bande claire en bas.
- PNG sans métadonnées.
