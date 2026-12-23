# Captures de la fermeture d'un service oublié (back-office réel)

L1-DRV-01 et L1-TRK-01, issue #735, partie 3 (code). Maquette : proposition 64 de `../../README.md` et `../2026-12-18-backoffice-fermeture-service/`, dont les numéros sont repris. Contrat : `closeShiftByManager`.

Back-office Angular servi par `ng serve`, 1280 × 800 en densité 2, Chromium, fuseau `Africa/Dakar`, police Outfit embarquée. Keycloak et l'API sont simulés par le navigateur de capture (Playwright), avec des données fictives (chauffeurs « DÉMO », plaques `DEMO-ZG-01` à `03`, numéros `77 000 00 0x`). Le cœur n'est pas sollicité. Le script de capture n'est pas versionné.

| Fichier | État |
| --- | --- |
| `01-liste-gestionnaire.png` | Liste, gestionnaire de flotte : « Fermer le service » sous chaque service ouvert |
| `02-liste-administrateur.png` | Liste, administrateur : sans le geste |
| `03-volet-saisie.png` | Saisie du kilométrage de fin |
| `04-volet-champ-vide.png` | Champ vide |
| `05-volet-dernier-releve-non-lu.png` | Liste des véhicules non lue |
| `06-confirmation.png` | Relecture des effets |
| `07-envoi-en-cours.png` | Envoi |
| `08-reussite.png` | Service fermé, remise de caisse créée |
| `09-liste-apres-fermeture.png` | Message de page et marques de la ligne |
| `10-caisse-remise-creee.png` | « Voir la remise de caisse » : rubrique « Caisse » |
| `11-kilometrage-refuse-422.png` | `422 ODOMETER_INVALID` |
| `12-service-deja-ferme-409.png` | `409 NO_OPEN_SHIFT` |
| `13-liste-actualisee-ferme-par-chauffeur.png` | Liste relue, service fermé par son chauffeur, sans mention |
| `14-course-en-cours-409.png` | `409 RIDE_IN_PROGRESS` |
| `15-paiement-wave-en-attente-409.png` | `409 WAVE_PAYMENT_PENDING` |
| `16-reponse-non-recue.png` | Réponse non reçue |
| `17-acces-refuse-403.png` | `403 FORBIDDEN` |

Contrôlé par le script sur chaque capture : aucun défilement horizontal de la page ni du tableau des services, aucune zone cliquable de moins de 48 px dans le volet ouvert (ou parmi les boutons de la page sans volet), police Outfit chargée, aucune erreur de script dans la console.
