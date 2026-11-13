# Captures du retrait du choix « Wolof » de la langue d'un compte

Issue #309, ADR 0057 (français seul), branche `lot1/backoffice-retrait-wolof`. Le champ de langue disparaît des formulaires de création et de modification : à une seule valeur proposée, un sélecteur n'a pas de sens. La création envoie `language: "fr"`. Le détail affiche « Français » pour `fr` et pour `wo` (valeur réservée du contrat : un compte `wo` reçoit ses messages en français). Captures à 1280 × 800, largeur minimale du back-office, dans la mise en page réelle (menu latéral, logo, en-tête).

| Fichier | État |
| --- | --- |
| `01-creation-sans-choix-de-langue-1280x800.png` | « Nouveau compte » : identité, coordonnées (courriel facultatif), rôles ; aucun champ de langue |
| `02-detail-compte-francais-1280x800.png` | Détail d'un chauffeur enregistré en `fr` : Langue « Français » |
| `03-detail-compte-recu-en-wo-1280x800.png` | Détail d'un compte reçu du cœur en `wo` : Langue « Français », sans erreur ni mention « Wolof » |
| `04-modification-sans-choix-de-langue-1280x800.png` | « Modifier le compte » du compte reçu en `wo` : formulaire prérempli, aucun champ de langue |

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (rôle `ADMIN`, « Administrateur Démo ») à la place de Keycloak, dans une copie hors du dépôt. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chrome) avec des données fictives : « Aliou Démo » (matricule `CH-DEMO-01`), « Fatou Démo » (compte `wo`), « Awa Démo » ; numéros de la plage fictive `+221 77 000 00 1x` ; courriels en `example.invalid`.
- Contrôle à 1280 px : aucun défilement horizontal de la page.
