# Captures de l'historique d'une course

L1-RID-04 (issue #151), suite de la pull request #231 (`listRideEvents` servi par le cœur) : section « Historique » dans le volet « Détail de la course », rubrique « Courses ». Branche `lot1/backoffice-historique-course`. Captures dans la mise en page réelle (menu latéral, logo, volet de détail défilé jusqu'à l'historique), à 1280 px (largeur minimale du back-office) et 1440 px, en densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`.

| Fichier | État |
| --- | --- |
| `01-course-annulee-historique-complet-*.png` | Compte opérateur d'exploitation. Course saisie par l'opérateur puis annulée : six lignes, de « Course créée : Demandée » à « Sur place → Annulée », auteurs variés (opérateur nommé « Ousmane DÉMO », « Système », « Chauffeur », rôle seul) ; le dernier changement porte le point jaune. Le motif d'annulation n'est pas repris : il reste dans le bloc « Annulation » en tête du volet |
| `02-historique-afficher-plus-*.png` | Compte gestionnaire de flotte. Course en cours, première page de trois lignes servie avec un curseur : bouton « Afficher plus », focus clavier visible ; aucun point n'est mis en avant tant qu'une page reste à lire. Le créateur passager n'est désigné que par son rôle |
| `03-historique-erreur-chargement-*.png` | Compte opérateur d'exploitation : lecture de l'historique en échec (erreur du serveur), message clair avec la référence pour le support et « Réessayer » ; le reste du volet reste affiché |
| `04-vue-support-*.png` | Compte support client (menu avec « Support ») : course hélée payée, trois lignes, de « Course créée : En course » à « Terminée → Payée » |

## Méthode

- Back-office construit en local avec une session simulée à la place de Keycloak, dans une copie hors du dépôt. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : chauffeurs « Modou DÉMO », « Awa DÉMO », « Lamine DÉMO », opérateur « Ousmane DÉMO », plaques `DEMO-ZG-01` à `DEMO-ZG-03`, lieux et motif marqués « démo ». Les événements simulés portent une position et des identifiants de compte : aucun n'apparaît à l'écran.
