# Captures de la liste des chauffeurs (« Chauffeurs et services »)

Suite de L1-DSP-02 (issue #154), partie 2c : la liste des chauffeurs et de leur disponibilité remplace le message provisoire de l'écran « Chauffeurs et services ». Contrat : `listDrivers`. Branche `lot1/backoffice-liste-chauffeurs`. Captures dans la mise en page réelle (menu latéral, logo, en-tête), à 1280 px (largeur minimale du back-office) et 1440 px, en densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`. Reprises après les relectures design et conformité.

| Fichier | État |
| --- | --- |
| `01-liste-gestionnaire-de-flotte-*.png` | Compte gestionnaire de flotte : page entière ; liste triée par nom (nom, matricule, disponibilité en pastille écrite, véhicule actuel, compte), colonne « Note moyenne » au format « 4,8 ★ », « Moins de 5 notes » quand la note est nulle, badge gris « Désactivé » |
| `02-liste-operateur-sans-note-*.png` | Compte opérateur : même liste, sans colonne ni texte sur la note (ADR 0033, arbitrage du 31 octobre 2026) |
| `03-vide-filtre-section-1280.png` | Filtre « Disponible » sans résultat : état vide filtré avec « Effacer le filtre » |
| `04-erreur-de-lecture-section-1280.png` | Lecture refusée par le serveur (503) : alerte avec la cause et « Réessayer » |

## Méthode

- Back-office construit en local avec une session simulée à la place de Keycloak, dans une copie hors du dépôt. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : matricules `CH-DEMO-01` à `CH-DEMO-05`, plaques `DEMO-ZG-01` à `DEMO-ZG-03`, notes inventées pour la démonstration. Le script vérifie qu'aucun numéro de téléphone n'apparaît dans la page.

## Défaut connu, hors de cette PR

Sur la capture pleine page, le fond noir du menu latéral ne descend pas jusqu'en bas d'une page longue. Le défaut existe déjà sur `main` ; il est suivi à part.
