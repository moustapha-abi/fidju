# Captures de l'écran « Compte désactivé »

Issue #344 : fermeture de la session `/ws` par `ERROR` `ACCOUNT_DISABLED` (`docs/api/websocket.md`, section 5, étape 3). Branche `lot1/backoffice-stomp-compte-desactive`. Fenêtre 1280 × 800, densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`.

| Fichier | État |
| --- | --- |
| `01-compte-desactive-1280.png` | Jetons effacés, statut `disabled` : logo FIDJU, titre « Compte désactivé », message « Votre compte est désactivé. Prévenez un administrateur de FIDJU. » (clé existante `errors.accountDisabled`), bouton « Se reconnecter ». La connexion ne repart qu'au clic, jamais automatiquement. |

## Méthode

Back-office construit en local (`ng build --configuration development`) dans une copie hors du dépôt, où le démarrage de l'authentification est forcé à l'état `disabled` à la place de Keycloak. Cette substitution n'est pas versionnée. Aucune donnée affichée : l'écran ne montre que des textes fixes.
