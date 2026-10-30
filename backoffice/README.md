# Back-office FIDJU

Application Angular d'exploitation : flotte en direct, courses, dispatch manuel, alertes, chauffeurs et caisse, tarifs et zones, comptes.

Ce dossier contient la coquille de la story L0-04 (menu latéral de la maquette 5, charte FIDJU, page « À venir » par entrée du menu) la connexion au back-office par Keycloak (L1-ACC-02, partie back-office) et l'écran « Véhicules et tablettes » (L1-FLT-01, partie back-office).

Règles : voir `CLAUDE.md` à la racine et `.claude/agents/backoffice.md`. Écrans de référence : `docs/conception/maquettes.md`.

## Prérequis

- Node.js 24 LTS (version fixée dans `.nvmrc`). Angular 22 exige Node `^22.22.3`, `^24.15.0` ou `>=26`.
- npm (fourni avec Node.js).

Aucun navigateur n'est nécessaire pour les tests unitaires : ils tournent avec Vitest et jsdom.

## Installer

```bash
cd backoffice
npm ci
```

## Lancer en local

Démarrer d'abord la pile de développement (`infra/README.md`) : Keycloak doit répondre sur <http://localhost:8180>, et le cœur sur <http://localhost:8080> pour les écrans qui lisent l'API. Le serveur de développement relaie `/api/` vers le cœur (`proxy.conf.json`) : le back-office appelle l'API sur sa propre origine, comme en recette.

```bash
npm start
```

L'application est servie sur <http://localhost:4200/> et se recharge à chaque modification. Elle est prévue pour un écran d'au moins 1280 px de large. Toute page demande une session : le navigateur part vers la page de connexion de Keycloak (royaume `fidju`), puis revient sur la page demandée. Comptes de test du royaume de développement : `operateur-test`, `gestionnaire-test`, `support-test`, `admin-test` (mot de passe : variable `FIDJU_KC_TEST_USERS_PASSWORD` de la pile, jamais dans le dépôt) ; `passager-test` et `fdj-0001` n'ont aucun rôle du back-office et arrivent sur « Accès refusé ».

Pour servir la configuration de production :

```bash
npm start -- --configuration production
```

## Tester et vérifier

```bash
npm run lint   # ESLint avec angular-eslint, règles d'accessibilité des gabarits comprises
npm test       # tests unitaires (Vitest), une seule passe
npm run build  # build de production dans dist/
```

La CI (`.github/workflows/backoffice.yml`) lance ces trois commandes sur chaque pull request qui touche `backoffice/`.

## Organisation

| Chemin | Contenu |
| --- | --- |
| `src/app/app.*` | Coquille : lien d'évitement, menu latéral, en-tête (utilisateur, déconnexion), zone de contenu, écrans d'état de la connexion |
| `src/app/auth/` | Connexion OIDC : configuration, stockage des jetons en mémoire, service de session, gardes, intercepteur |
| `src/app/layout/navigation.ts` | Entrées du menu (chemin, clé de traduction, rôles) |
| `src/app/app.routes.ts` | Une route par entrée du menu, sous la garde de session et la garde des rôles |
| `src/app/pages/coming-soon/` | Page vide en attendant les écrans du lot 1 |
| `src/app/pages/access-denied/` | « Accès refusé » : compte sans rôle du back-office ou page réservée à d'autres rôles |
| `src/app/pages/fleet-assets/` | « Véhicules et tablettes » : listes, formulaires dans un volet latéral, association et dissociation |
| `src/app/api/` | Client de l'API d'après `docs/api/openapi.yaml` : types du contrat, service du tag `fleet`, erreurs Problem Details, clé d'idempotence |
| `src/app/shared/` | Volet latéral (dialogue modal), affichage des dates en `Africa/Dakar` et des nombres |
| `src/testing/` | Doublures pour les tests unitaires (session simulée) |
| `src/app/i18n/` | Fichier de traduction `fr.json`, chargeur, titre des onglets |
| `src/styles.css` | Jetons de la charte (couleurs, police) et styles globaux |

## Textes et langue

Le back-office est en français seul (ADR 0016, `docs/decisions/0016-back-office-en-francais.md`). Aucun texte d'interface dans le code : chaque libellé est une clé de `src/app/i18n/fr.json`, affichée avec le tube `translate` (`@ngx-translate/core`). Le fichier de traduction est embarqué dans le paquet, sans appel réseau.

- Le français est la langue de l'interface et la langue de repli. Aucun sélecteur de langue n'est affiché.
- Les tests vérifient que le français est chargé au démarrage, que chaque entrée du menu a sa clé et qu'aucun texte n'est vide.
- Une autre langue demanderait une nouvelle décision ; elle s'ajouterait par un fichier de traduction, sans reprise des écrans.

Pour ajouter un texte : créer la clé dans `fr.json`, puis l'utiliser dans le gabarit (`{{ 'ma.cle' | translate }}`).

## Charte et accessibilité

- Couleurs : jaune `#F6C21C`, noir `#141414`, vert `#1B7A2E`, rouge `#B42318` réservé aux alertes. Elles sont exposées en variables CSS (`--fj-yellow`, `--fj-black`, etc.) dans `src/styles.css`.
- Police : Outfit, embarquée par le paquet `@fontsource-variable/outfit` (licence OFL) ; repli sur la police système. Rien n'est chargé depuis Internet à l'exécution.
- Contrastes WCAG AA vérifiés pour chaque couple de couleurs utilisé (texte du menu 16,5:1, entrée active 11,1:1, badge vert 5,4:1).
- Clavier : lien « Aller au contenu principal » en premier arrêt de tabulation, focus visible, entrée active annoncée (`aria-current="page"`), focus ramené sur le contenu à chaque changement de page.

## Connexion (L1-ACC-02)

- **Flux** : OpenID Connect, code d'autorisation avec PKCE (S256), client public `fidju-backoffice`, royaume `fidju`, bibliothèque [`angular-auth-oidc-client`](https://github.com/damienbod/angular-auth-oidc-client) en version épinglée. Le mot de passe et le double facteur (ADR 0020) se saisissent sur la page de Keycloak, jamais dans le back-office.
- **Émetteur** (`src/app/auth/auth-config.ts`) : servi par `npm start` sur `http://localhost:4200`, le back-office utilise le Keycloak de la pile de développement (`http://localhost:8180/realms/fidju`). Partout ailleurs, il prend `<origine de la page>/auth/realms/fidju` : en recette, le frontal publie Keycloak sous `/auth` sur la même origine (`infra/recette/caddy/Caddyfile`). Aucune adresse de recette ni de production n'est écrite dans le code.
- **Jetons** : en mémoire seulement (`src/app/auth/split-security-storage.ts`). Rien n'est écrit dans `localStorage` ; `sessionStorage` ne garde, pendant l'aller-retour vers Keycloak, que l'état, le nonce, le vérificateur PKCE et les adresses publiées par Keycloak. Ces copies sont effacées dès que le retour de Keycloak est traité, qu'il aboutisse ou qu'il soit refusé (erreur, état invalide) ; après un refus, la session locale est aussi fermée. Un rechargement de la page relance donc la connexion ; tant que la session Keycloak est ouverte, le retour est immédiat.
- **Renouvellement** : par jeton de rafraîchissement, 30 s avant l'expiration du jeton d'accès, sans iframe. Si Keycloak refuse le renouvellement, l'écran « Votre session a expiré » propose de se reconnecter.
- **Requêtes** : l'intercepteur `apiAuthInterceptor` ajoute `Authorization: Bearer` aux seules requêtes `/api/` de la même origine que la page.
- **Déconnexion** : bouton de l'en-tête ; fin de la session Keycloak (`end_session_endpoint` avec `id_token_hint`), puis retour au back-office, qui redemande la connexion. Si Keycloak n'annonce pas de fin de session, la session est fermée dans le navigateur seulement et l'écran « Vous êtes déconnecté » s'affiche.
- **Rôles** : lus dans `realm_access.roles` du jeton d'accès. Le menu n'affiche que les entrées ouvertes aux rôles de l'utilisateur (`src/app/layout/navigation.ts`) ; une page interdite, ou un compte sans rôle du back-office, mène à « Accès refusé ». Ce n'est qu'un confort d'affichage : l'API reste la seule garantie de sécurité.
- **Échec** : si Keycloak renvoie une erreur ou si sa réponse ne se vérifie pas, l'écran « La connexion n'a pas abouti » s'affiche, sans nouvelle tentative automatique (pas de boucle entre le back-office et Keycloak).

- **Content-Security-Policy** : le build de production ne met pas la CSS critique en ligne (`inlineCritical: false`) ; `index.html` ne contient donc ni script ni style en ligne, et une politique `script-src 'self'` s'applique sans exception. Les styles des composants restent injectés par Angular dans des balises `<style>` : `style-src` doit encore autoriser `'unsafe-inline'` (ou un nonce).

## Véhicules et tablettes (L1-FLT-01)

- **Contrat** : routes `listVehicles`, `createVehicle`, `updateVehicle`, `listTablets`, `createTablet`, `updateTablet`, `assignTabletToVehicle`, `unassignTabletFromVehicle` de `docs/api/openapi.yaml` (version 2.1.0). Les types de `src/app/api/fleet.models.ts` reprennent les schémas champ pour champ ; toute évolution passe d'abord par le contrat.
- **Rôles** (`x-roles`) : les véhicules sont lus par les quatre rôles du back-office, les tablettes par le gestionnaire de flotte, le support et l'administrateur ; l'écriture est réservée au gestionnaire de flotte et à l'administrateur. L'opérateur voit les véhicules sans la liste des tablettes ; le support et l'opérateur sont en lecture seule.
- **Écriture** : chaque création, modification, association ou dissociation envoie une clé `Idempotency-Key`, gardée pour un renvoi du même corps après une coupure et renouvelée après un refus du serveur. Une modification n'envoie que les champs changés.
- **Association** : une tablette associée se dissocie d'abord (`409 TABLET_ALREADY_ASSOCIATED`, message affiché tel que le décrit le contrat) ; un véhicule qui porte déjà une tablette n'est pas proposé.
- **États** : chargement, liste vide, erreur réseau avec « Réessayer », refus 403 sans nouvel essai, session invalide (401) avec « Se reconnecter ». Les tableaux larges défilent dans leur propre zone, la colonne d'actions reste visible.
- **Dates** : affichées en `Africa/Dakar` par le tube `fjDateTime` (ADR 0015), quel que soit le fuseau du poste.

## Hors du squelette

MapLibre GL et le WebSocket STOMP arrivent avec les stories du lot 1.
