# Captures de l'annuaire des comptes

Story L1-ACC-02, partie 2b (issue #83), branche `lot1/backoffice-annuaire-comptes`. Nouvelle entrée « Comptes » en fin de menu, visible du seul administrateur : liste des comptes chauffeurs et back-office, filtrée par rôle et par état, et volet de détail relu à chaque ouverture. Consultation seule : ni création ni modification. Captures à 1280 × 800, largeur minimale du back-office, dans la mise en page réelle (menu latéral, logo, en-tête).

| Fichier | État |
| --- | --- |
| `01-liste-des-comptes-1280x800.png` | Liste complète, de la création la plus récente à la plus ancienne : nom (lien vers le détail), rôles en français, matricule des seuls chauffeurs, état actif ou désactivé |
| `02-liste-filtree-chauffeurs-1280x800.png` | Filtre « Rôle : Chauffeur » appliqué : trois chauffeurs, dont un désactivé |
| `03-detail-compte-chauffeur-1280x800.png` | Volet d'un chauffeur : identité, rôle, état, date de création, profil chauffeur (matricule, numéro de permis), coordonnées et langue |
| `04-detail-compte-back-office-1280x800.png` | Volet d'un compte back-office à deux rôles (gestionnaire de flotte et administrateur), sans profil chauffeur, avec courriel |
| `05-detail-compte-introuvable-1280x800.png` | Compte introuvable (réponse 404 simulée) : « Ce compte est introuvable. Fermez le volet, puis actualisez la liste. » |
| `06-liste-erreur-serveur-reessayer-1280x800.png` | Erreur du serveur à la lecture de la liste (réponse 500 simulée) : message en clair et bouton « Réessayer » |
| 07-liste-filtree-aucun-compte-1280x800.png | Filtres sans résultat : « Aucun compte ne correspond à ces filtres. » |

## Méthode

- Back-office servi en local (`ng serve`) avec une session simulée (rôle `ADMIN`) à la place de Keycloak, le temps des captures. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : comptes « Aliou Démo », « Modou Démo », « Ousmane Démo » (chauffeurs, matricules `CH-DEMO-01` à `CH-DEMO-03`), « Awa Démo », « Fatou Démo », « Mariama Démo », « Ibrahima Démo » (back-office) ; numéros de la plage fictive `+221 77 000 00 1x` ; courriels en `example.invalid`.
- Réponses 404 et 500 simulées pour les captures 05 et 06.
- Contrôle à 1280 px : aucun défilement horizontal de la page.
- PNG sans métadonnées.
