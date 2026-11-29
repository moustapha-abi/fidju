# Captures : écran « Paramètres de suivi »

Issue #123 (L1-TRK-01), partie « écran Paramètres de suivi du back-office ». Branche `lot1/backoffice-parametres-suivi`. Captures à 1280 px et 1440 px de large, densité 2, page entière (hauteur de la fenêtre ajustée à celle de la page, rien n'est rogné).

| Fichiers | État |
| --- | --- |
| `01-jamais-saisis-admin-1280.png`, `-1440.png` | Administrateur. `getTrackingSettings` répond `404 TRACKING_SETTINGS_NOT_SET` : état « Paramètres jamais saisis », effets de l'absence, formulaire vide (aucune valeur ni texte indicatif dans les champs) |
| `02-formulaire-erreurs-validation-admin-1280.png`, `-1440.png` | Administrateur, première saisie : erreurs de validation du client (vide, 0, décimal, texte, au-delà de int32, heure hors plage, heure vide, aucun jour coché) ; bouton d'enregistrement désactivé |
| `03-valeurs-en-vigueur-lecture-seule-gestionnaire-1280.png`, `-1440.png` | Gestionnaire de flotte : valeurs en vigueur en lecture seule, sans formulaire |
| `04-valeurs-en-vigueur-formulaire-admin-1280.png`, `-1440.png` | Administrateur : valeurs en vigueur et formulaire prérempli |

## Limites

- **Valeurs d'exemple de démonstration** (1111, 2222, 3333, 4444, 5555, 666 ; créneaux 01:11 – 02:22 et 03:33 – 00:44) : ce ne sont pas des valeurs décidées ni recommandées, le contrat n'en fixe aucune. Nom de session « (démo) ».
- Les captures 02 montrent des saisies volontairement invalides.

## Méthode

Navigateur en locale `fr-FR`, fuseau `Africa/Dakar`. Back-office construit en local (`ng build --configuration development`) dans une copie hors du dépôt, avec une session simulée (rôle indiqué) à la place de Keycloak (substitution non versionnée). API simulée par interception des routes (Playwright). Police Outfit chargée.
