# Captures de l'écran « Caisse » (remises de caisse)

L1-DRV-02 (issue #208), partie 3a : liste des remises de caisse à valider et leur détail, en consultation. La validation (montant remis et commentaire) viendra en partie 3b. Contrat : `listCashHandovers`, `getCashHandover`, `getShiftSummary` (véhicule et heures du service), `listDrivers` (nom du chauffeur). Branche `lot1/backoffice-remises-de-caisse`. Captures dans la mise en page réelle (menu latéral, logo, en-tête), à 1280 px (largeur minimale du back-office) et 1440 px, en densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`. Compte gestionnaire de flotte.

| Fichier | État |
| --- | --- |
| `01-liste-a-valider-*.png` | Liste par défaut (remises à valider) : date de fermeture du service, chauffeur et matricule, véhicule, nombre de courses en espèces, montant attendu en FCFA, statut « À valider » ; filtres par statut et par chauffeur |
| `02-detail-ecart-declare-*.png` | Détail d'une remise à valider dans le volet : montant attendu en tête, espèces du service (courses payées en espèces, montant attendu, montant déclaré par le chauffeur, écart déclaré « Manque de 100 FCFA »), avertissement, remise en attente, service (chauffeur, véhicule, heures) ; aucune action de validation |
| `03-detail-remise-validee-1280.png` | Filtre « Validées », détail d'une remise validée : montant remis, écart, auteur, heure et commentaire de la validation |
| `04-vide-a-valider-1280.png` | Aucune remise à valider : état vide |
| `05-erreur-403-1280.png` | Lecture refusée par le serveur (403) : message clair, sans « Réessayer » |

## Méthode

- Back-office construit en local avec une session simulée à la place de Keycloak, dans une copie hors du dépôt. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : chauffeurs « Modou DÉMO », « Awa DÉMO », « Lamine DÉMO », matricules `CH-DEMO-01` à `CH-DEMO-03`, plaques `DEMO-ZG-01` à `DEMO-ZG-03`, montants inventés. Le script vérifie qu'aucun numéro de téléphone n'apparaît dans la page.
