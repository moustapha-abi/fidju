# Captures de « Flotte en direct » : la carte visible sans défiler

Story L1-RID-02, issue #117. La légende passe sous la carte : à 1280 × 800, la carte et ses boutons de zoom sont visibles sans défiler. Dans la page, la légende reste avant la carte (ordre de lecture inchangé) ; seul l'affichage change. Aucun texte n'est ajouté, retiré ni réécrit. Branche `lot1/backoffice-flotte-carte-au-dessus-du-pli`.

Build de production du back-office, Chromium, densité 2, fuseau `Africa/Dakar`, police Outfit embarquée. Les fichiers du build, Keycloak, l'API et le direct (`/ws`) sont servis ou simulés par le navigateur de capture (Playwright), avec des données fictives (chauffeurs « DÉMO », plaques `DEMO-ZG-01` à `03`). Horloge réglée au 26 décembre 2026, 10:42 (Dakar). Le cœur n'est pas sollicité. Le script de capture n'est pas versionné.

| Fichier | État |
| --- | --- |
| `01-flotte-operateur-carte-visible-1280x800.png` | Opérateur, en direct, avant tout défilement : 480 px de carte visibles |
| `02-flotte-legende-apres-defilement-1280x800.png` | Même écran défilé jusqu'à la légende complète, sous la carte |
| `03-flotte-operateur-1440x900.png` | Opérateur à 1440 × 900 : même disposition, 580 px de carte |

## Limites de ces captures

- Le fond de carte (`/carte/ziguinchor.pmtiles`) n'est pas joignable depuis le poste de capture : la carte est rendue sur un fichier PMTiles vide, donc sur le fond uni de la charte, sans les rues. La zone de service est un rectangle de démonstration.
- Aucune alerte de sécurité n'est ouverte. Quand il y en a une, son bandeau reste en tête de l'écran et repousse la carte : avec une seule alerte, 173 px de carte sont visibles à 1280 × 800 avant défilement (mesuré, non capturé).
