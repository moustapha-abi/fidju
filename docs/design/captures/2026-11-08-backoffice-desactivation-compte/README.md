# Captures de la désactivation et de la réactivation d'un compte

Story L1-ACC-02, partie « désactivation et réactivation depuis le back-office » (issue #83), branche `lot1/backoffice-desactivation-compte`. Routes `deactivateUser` et `activateUser` du contrat (back-end fusionné par la PR #265). Nouvelle section « Accès au compte » en bas du volet de détail, réservée à l'administrateur : « Désactiver le compte » pour un compte actif, « Réactiver le compte » pour un compte désactivé, avec une confirmation dans le volet qui dit l'effet. Captures à 1280 × 800, largeur minimale du back-office, dans la mise en page réelle (menu latéral, logo, en-tête).

| Fichier | État |
| --- | --- |
| `01-detail-compte-actif-bouton-desactiver-1280x800.png` | Détail d'un chauffeur actif, section « Accès au compte » : « Ce compte peut se connecter. » et « Désactiver le compte » (zone de 48 px), focus clavier dessus |
| `02-confirmation-desactivation-1280x800.png` | Confirmation dans le volet : question avec le nom du compte, effet (sessions fermées aussitôt, toute nouvelle connexion refusée au back-office comme sur la tablette, jusqu'à la réactivation), rappel du refus pour un chauffeur en course ; « Ne pas désactiver » et « Désactiver le compte » |
| `03-compte-desactive-1280x800.png` | Désactivation enregistrée (réponse 200 simulée) : état « Désactivé » dans le détail, message « Compte désactivé : ses sessions sont fermées et toute nouvelle connexion est refusée. », annoncé une fois par le volet ; « Réactiver le compte » reçoit le focus |
| `04-liste-compte-desactive-1280x800.png` | Volet fermé : la ligne du compte porte l'état « Désactivé », sans relecture de la liste (aucun filtre d'état appliqué) |
| `05-refus-409-chauffeur-en-course-1280x800.png` | Chauffeur en course (réponse `409 RIDE_IN_PROGRESS` simulée) : message en clair qui prend le focus, « Réessayez après la fin de la course » ; état inchangé, nouvel essai possible avec une clé d'idempotence neuve |
| `06-confirmation-reactivation-1280x800.png` | Compte désactivé : confirmation de la réactivation (connexion de nouveau possible avec les identifiants habituels, rôles inchangés) ; « Ne pas réactiver » et « Réactiver le compte » |

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (rôle `ADMIN`, « Administrateur Démo ») à la place de Keycloak, dans une copie hors du dépôt, servie depuis `http://localhost:4200` par le navigateur de capture. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : chauffeurs « Aliou Démo », « Modou Démo », « Ousmane Démo » (matricules `CH-DEMO-01` à `CH-DEMO-03`), « Awa Démo » (opératrice), « Fatou Démo » (gestionnaire de flotte et administratrice) ; numéros de la plage fictive `+221 77 000 00 1x` ; courriels en `example.invalid`.
- Réponses simulées : `200` avec le compte mis à jour pour les captures 03 et 04, `409 RIDE_IN_PROGRESS` pour la capture 05.
- Contrôle à 1280 px : aucun défilement horizontal de la page.
- PNG sans métadonnées.
