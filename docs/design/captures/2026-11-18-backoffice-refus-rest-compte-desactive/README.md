# Captures de l'écran « Compte désactivé » après un refus REST

Issue #347 : un appel `/api/` de même origine refusé en `403` de code `ACCOUNT_DISABLED` (Problem Details) produit le même traitement que la fermeture temps réel de l'issue #344 (`AuthService.markAccountDisabled`). Branche `lot1/backoffice-403-compte-desactive`. Fenêtre 1280 × 800, densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`.

| Fichier | État |
| --- | --- |
| `01-compte-desactive-refus-rest-1280.png` | Session ouverte sur la page « Flotte en direct », puis refus `403` `ACCOUNT_DISABLED` des appels REST : jetons effacés, écran « Compte désactivé » (logo FIDJU, titre, message `errors.accountDisabled`, bouton « Se reconnecter »). Aucune redirection vers Keycloak : la connexion ne repart qu'au clic. |

## Méthode

Back-office construit en local (`ng build --configuration development`) dans une copie hors du dépôt, où seul le démarrage de l'authentification est remplacé par une session simulée (rôle `OPERATOR`, jeton factice) à la place de Keycloak. Cette substitution n'est pas versionnée. L'intercepteur, `AuthService.markAccountDisabled` et `app.html` sont ceux du dépôt. Playwright (Chromium) sert l'application construite et répond à toute requête `**/api/**` par `403` `application/problem+json` avec `code: ACCOUNT_DISABLED` (`page.route`). Trois appels REST refusés ont été servis ; l'écran apparaît et l'adresse reste celle de l'application. Aucune donnée réelle, aucun jeton réel.

La capture est identique, pixel pour pixel, à celle de la fermeture temps réel (`2026-11-18-backoffice-compte-desactive/01-compte-desactive-1280.png`, même empreinte Git) : le refus REST mène bien au même écran.
