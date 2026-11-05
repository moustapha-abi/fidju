# Captures de la création d'un compte

Story L1-ACC-02, partie 2c (issue #83), branche `lot1/backoffice-creation-compte`. Bouton « Créer un compte » sur l'écran « Comptes », réservé à l'administrateur, qui ouvre le volet « Nouveau compte » (`createUser`). Rôles proposés : Chauffeur, Opérateur d'exploitation, Gestionnaire de flotte, Support client ; le rôle Administrateur n'est pas proposé (question ouverte C22, #52). Aucun mot de passe saisi. Captures à 1280 × 800, largeur minimale du back-office, rendues en densité 2 (2560 × 1600 px), dans la mise en page réelle (menu latéral, logo, en-tête).

| Fichier | État |
| --- | --- |
| `01-formulaire-vide-1280x800.png` | Volet ouvert, vide, le focus sur « Prénom » : identité, coordonnées (+221 et 9 chiffres, courriel et langue facultatifs) |
| `02-formulaire-profil-chauffeur-1280x800.png` | Rôle Chauffeur coché : le profil chauffeur (matricule, numéro de permis) apparaît ; phrase d'aide sur le mot de passe défini dans Keycloak |
| `03-erreur-matricule-deja-utilise-1280x800.png` | Réponse 409 `EMPLOYEE_NUMBER_ALREADY_EXISTS` simulée : message sous le matricule, qui prend le focus, sans message général en double |
| `04-erreur-numero-deja-utilise-1280x800.png` | Réponse 409 `USER_ALREADY_EXISTS` simulée : message général en clair, qui prend le focus, avec la référence pour le support |
| `05-liste-apres-creation-1280x800.png` | Compte créé : volet fermé, annonce « Compte créé. Il apparaît en tête de la liste, sans filtre. », liste relue avec le nouveau compte en tête |

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (rôle `ADMIN`) à la place de Keycloak, le temps des captures. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : comptes « Aliou Démo », « Awa Démo », « Modou Démo », « Fatou Démo », nouveau compte « Ousmane Démo » (matricule `CH-DEMO-03`) ; numéros de la plage fictive `+221 77 000 00 1x` ; courriels en `example.invalid`.
- Réponses 409 simulées pour les captures 03 et 04, réponse 201 pour la capture 05.
- Contrôle à 1280 px : aucun défilement horizontal de la page.
- PNG sans métadonnées.
