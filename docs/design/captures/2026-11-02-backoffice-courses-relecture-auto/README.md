# Captures de la relecture automatique de la liste des courses

Story L1-RID-04, critère ajouté par la décision du product owner titulaire du 2 novembre 2026 (issue #151), branche `lot1/backoffice-courses-relecture-auto`. Captures à 1280 × 800, largeur minimale du back-office, dans la mise en page réelle (menu latéral, logo, en-tête).

| Fichier | État |
| --- | --- |
| `01-liste-1280x800.png` | Liste des courses : l'introduction dit que la liste est relue toutes les 30 secondes, quand la relecture est suspendue, et qu'« Actualiser » reste disponible ; résumé de la dernière lecture |
| `02-liste-relue-nouvelle-course-1280x800.png` | Après un tour du minuteur : une course nouvelle apparaît en tête, sans effacement de la liste ni changement du filtre ; le résumé passe à 7 courses |
| `03-plusieurs-pages-relecture-suspendue-1280x800.png` | Après « Afficher plus » : 8 courses affichées, message « Relecture automatique suspendue tant que plusieurs pages sont affichées : utilisez « Actualiser ». » sous le résumé |
| `04-echec-relecture-auto-1280x800.png` | Échec de la relecture automatique (réponse 503 simulée) : la liste reste affichée, avertissement discret sous le résumé, sans alerte |

## Méthode

- Back-office servi en local (`ng serve`) avec une session simulée (rôle `OPERATOR`) à la place de Keycloak, le temps des captures. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : lieux et clients suffixés « (démo) », chauffeurs « Aliou Démo », « Fatou Démo » et « Modou Démo », plaques `DEMO-ZG-01` à `DEMO-ZG-03`.
- Horloge du navigateur avancée de 30 secondes pour déclencher la relecture automatique (02 et 04), sans attendre.
- Seul message rouge de la console : le journal réseau de la réponse 503 simulée (04).
