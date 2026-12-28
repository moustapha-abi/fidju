# Captures de « Flotte en direct » : « Créer une course pour un client »

Story L1-RID-02, issue #117, maquette 5 : le bouton dans l'en-tête de « Flotte en direct », pour l'opérateur seul, et le volet « Nouvelle course » de « Courses » ouvert sur la flotte. Après la création, l'opérateur est renvoyé vers « Courses ». Branche `lot1/backoffice-flotte-creer-course`.

Back-office Angular servi par `ng serve`, 1280 × 800 en densité 2, Chromium, fuseau `Africa/Dakar`, police Outfit embarquée. Keycloak, l'API et le direct (`/ws`) sont simulés par le navigateur de capture (Playwright), avec des données fictives (chauffeurs « DÉMO », plaques `DEMO-ZG-01` à `03`, numéro `77 000 00 00`). Horloge réglée au 26 décembre 2026, 10:42 (Dakar). Le cœur n'est pas sollicité. Le script de capture n'est pas versionné.

| Fichier | État |
| --- | --- |
| `01-flotte-bouton-operateur-1280x800.png` | Opérateur : bouton dans l'en-tête |
| `02-volet-ouvert-1280x800.png` | Volet ouvert sur la flotte |
| `03-volet-tarif-affiche-1280x800.png` | Tarif affiché, avant la création |
| `04-courses-apres-creation-1280x800.png` | Après la création : renvoi vers « Courses », message affiché, nouvelle course en tête |

## Limites de ces captures

Le fond de carte (`/carte/ziguinchor.pmtiles`) n'est pas joignable depuis le poste de capture : les deux cartes sont rendues sur un fichier PMTiles vide, donc sur le fond uni de la charte, sans les rues. La zone de service est un rectangle de démonstration.
