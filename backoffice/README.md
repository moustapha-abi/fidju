# Back-office FIDJU

Application Angular d'exploitation : flotte en direct, courses, dispatch manuel, alertes, chauffeurs et caisse, tarifs et zones, comptes.

Ce dossier contient la coquille de la story L0-04 (menu latéral de la maquette 5, charte FIDJU, page « À venir » par entrée du menu) la connexion au back-office par Keycloak (L1-ACC-02, partie back-office) l'écran « Véhicules et tablettes » (L1-FLT-01, partie back-office ; révocation d'une tablette, L1-TRK-01) l'écran « Tarifs et zones », partie tarif (L1-PRC-01, partie 2) l'écran « Chauffeurs et services », partie services (L1-DRV-01, partie 2) la section « Plans d'entretien » de l'écran « Véhicules et tablettes » (L1-FLT-02, partie 2) l'annuaire des comptes, en consultation (L1-ACC-02, partie 2b) l'écran « Caisse », liste et détail des remises de caisse (L1-DRV-02, partie 3a), leur validation par le gestionnaire de flotte (partie 3b) et les encaissements en espèces de chaque remise avec leurs écarts et motifs (partie 4b) et l'écran « Flotte en direct » (L1-TRK-01, partie 2b : carte, zone de service et liste des véhicules, relues toutes les 5 secondes).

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
| `src/app/pages/fleet-assets/` | « Véhicules et tablettes » : listes, formulaires dans un volet latéral, association et dissociation, plans d'entretien |
| `src/app/pages/drivers-shifts/` | « Chauffeurs et services » : planning des services (gestionnaire, administrateur), liste des services filtrée par statut, véhicule et période, liste des chauffeurs et de leur disponibilité filtrée par disponibilité (`drivers/`, note moyenne pour le gestionnaire et l'administrateur seulement, ADR 0033 ; numéro de téléphone jamais affiché) |
| `src/app/pages/pricing-zones/` | « Tarifs et zones » : tarif en vigueur, modification avec confirmation, historique ; zones sur la carte, tracé à la main et import d'un contour GeoJSON (`zones/`) |
| `src/app/pages/unassigned-rides/` | « Demandes sans chauffeur » : file des courses en `DISPATCH_OPERATEUR`, attribution manuelle (`assign-ride/`), annulation par le volet des courses |
| `src/app/pages/rides/` | « Courses » : liste filtrée par statut et relue toutes les 30 secondes, création d'une course pour un client qui appelle, avec les repères locaux (`new-ride/`), annulation par l'opérateur avec motif obligatoire jusqu'à la prise en charge (`cancel-ride/`), détail d'une course avec le motif d'une annulation (`ride-detail/`) |
| `src/app/pages/cash-handovers/` | « Caisse » (gestionnaire de flotte, administrateur) : remises de caisse créées à la fermeture de chaque service, à valider par défaut, filtrées par statut et par chauffeur ; véhicule de chaque remise lu dans la remise elle-même (`CashHandover.vehicle`), sans lecture de plus par ligne ; détail relu à chaque ouverture (`cash-handover-detail/`) avec montant attendu, montant déclaré par le chauffeur et écart, service et véhicule ; encaissements en espèces de la remise (`cash-handover-payments/`, `listCashHandoverPayments`, gestionnaire de flotte et administrateur seulement) : heure de l'encaissement à l'heure de Ziguinchor, montant dû, montant déclaré, écart et motif saisi par le chauffeur (texte brut, jamais journalisé), page par page avec « Afficher plus d'encaissements », relus quand les montants de la remise changent ; validation par le gestionnaire de flotte seul (`cash-handover-validation/`) : montant remis, écart affiché au fil de la saisie, commentaire exigé pour un écart non nul, confirmation avant l'envoi ; l'administrateur garde la lecture seule (L1-DRV-02) |
| `src/app/pages/accounts/` | « Comptes » (administrateur seul) : annuaire des comptes chauffeurs et back-office filtré par rôle et par état, détail d'un compte relu à chaque ouverture (`account-detail/`) ; consultation seule |
| `src/app/api/` | Client de l'API d'après `docs/api/openapi.yaml` : types du contrat, services des tags `fleet`, `pricing` (tarif), `driver` (services, planning, chauffeurs, remises de caisse) et `account` (annuaire des comptes), erreurs Problem Details, clé d'idempotence |
| `src/app/shared/` | Volet latéral (dialogue modal), message d'erreur d'une requête (annoncé de lui-même, ou par le focus dans un volet : `error-focus.ts`, une seule annonce par échec), message sous un champ, validateurs de formulaire, affichage des dates en `Africa/Dakar` et des nombres |
| `src/testing/` | Doublures pour les tests unitaires (session simulée, données fictives du contrat) |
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

## Véhicules et tablettes : la révocation d'une tablette (L1-TRK-01, ADR 0041)

- **Contrat** : `revokeTablet` (`POST /api/v1/tablets/{tabletId}/revoke`, sans corps) et champ `Tablet.revokedAt` du contrat 3.3.0 ; code `409 TABLET_REVOKED_NOT_ASSIGNABLE` d'`assignTabletToVehicle`. La route du cœur est développée en parallèle : l'écran est construit contre le contrat et testé avec `HttpTestingController`.
- **Rôles** (`x-roles`, ADR 0041 point 1) : gestionnaire de flotte et administrateur (`TABLET_REVOKE_ROLES`). Le support voit la révocation dans la liste, sans bouton ; l'opérateur ne voit pas la liste des tablettes. L'API reste la seule garantie.
- **Bouton « Révoquer »** : sur la ligne de chaque tablette non révoquée, dans la colonne d'actions. Il ouvre le volet « Révoquer la tablette » : rappel de la tablette (IMEI, modèle, SIM, véhicule), effet en une phrase (définitive, le serveur FIDJU refuse aussitôt toutes les connexions de la tablette, plus d'association), rappel que l'appareil et ses données restent accessibles jusqu'à leur effacement et qu'il faut prévenir le technicien d'ABI (désactivation, effacement à distance, ADR 0040 point 9) et, pour une tablette associée, de la dissociation (avec la plaque du véhicule si elle est connue) et de l'enrôlement de la tablette de rechange. Le cœur refuse les connexions ; il ne verrouille pas l'appareil. Aucun appel avant « Révoquer définitivement » ; « Ne pas révoquer » ferme sans rien envoyer.
- **Aucune levée** (ADR 0041 point 2) : le contrat n'a pas de route pour lever une révocation, l'écran n'en propose pas.
- **Tablette révoquée** : sous l'IMEI, badge « Révoquée », puis l'heure de la révocation en `Africa/Dakar` en dessous (la colonne garde la largeur de l'IMEI) ; badge aussi sous l'IMEI dans la liste des véhicules. Plus de bouton « Révoquer » ni « Associer » ; « Dissocier » et « Modifier » restent proposés (le contrat les admet). « Révoquer » est un lien (charte §5, action mineure, zone de 48 px) pour limiter la largeur de la colonne d'actions.
- **Association refusée** : `409 TABLET_REVOKED_NOT_ASSIGNABLE` (révocation faite entre-temps) affiche un message en clair, retire aussitôt le choix du véhicule et relit les listes. Une tablette révoquée ouverte dans le volet d'association n'y propose que « Fermer ».
- **Idempotence et erreurs** : `Idempotency-Key` gardée pour un renvoi après une coupure, une erreur serveur, un `429` ou une requête en cours (la route est aussi idempotente côté cœur). `403` et `404` : message propre, sans nouvel essai, seul « Fermer » reste ; après un `404`, la liste est relue. `401` : « Se reconnecter ». Coupure, `5xx`, `429` ou requête en cours : message qui dit que la révocation n'est peut-être pas enregistrée et qu'un nouvel essai ne révoque pas deux fois ; après un échec d'issue inconnue, la liste est relue à la fermeture du volet. Une seule annonce par échec (focus sur le message, comme dans les autres volets).
- **Après succès** : la ligne prend aussitôt la fiche renvoyée (badge et heure), la page annonce la révocation, le focus va à « Modifier » sur la ligne (le bouton « Révoquer » a disparu), puis la liste est relue.

## Véhicules et tablettes : les plans d'entretien (L1-FLT-02, partie 2)

- **Place** : section « Plans d'entretien » sous les tablettes, dans l'écran « Véhicules et tablettes » (composant `fj-maintenance-plans`). Le menu de la maquette 5 n'a pas d'entrée propre à l'entretien ; la section reprend la liste des véhicules déjà chargée par l'écran.
- **Contrat** : `listMaintenancePlans`, `createMaintenancePlan`, `updateMaintenancePlan` de `docs/api/openapi.yaml`, servies par le cœur depuis la PR #114. Schémas `MaintenancePlan`, `MaintenancePlanCreate`, `MaintenancePlanUpdate`, `MaintenancePlanPage`, `MaintenanceDueStatus`. Les entretiens réalisés, l'alerte « entretien dû » et le passage en `MAINTENANCE` depuis un plan ne sont pas encore servis : la section ne les appelle pas.
- **Rôles** (`x-roles`) : lecture comme écriture réservées au gestionnaire de flotte et à l'administrateur. Pour l'opérateur et le support, la section l'indique, n'a aucun bouton et n'appelle pas l'API.
- **Liste** : état de l'échéance (calculé par le serveur), nature, véhicule, échéance au compteur avec kilomètres restants ou dépassement, échéance par date (jour civil du contrat affiché `JJ/MM/AAAA` par le tube `fjDay`, sans conversion de fuseau), périodicité, préavis. Ordre du serveur : échéance la plus proche d'abord. Pages de 20 lignes, « Afficher plus » suit `nextCursor`. Filtre par véhicule.
- **Saisie** : nature libre (100 caractères au plus), au moins une échéance (kilométrage ou date), périodicité et préavis facultatifs. Aucune valeur proposée par défaut : natures, seuils et intervalles restent à fournir par le client (questions ouvertes de L1-FLT-02). Bornes du contrat contrôlées avant l'envoi (entiers, minimums, `int32` pour les jours). Les véhicules sortis de la flotte ne sont pas proposés. En modification, le véhicule ne change pas, un champ vidé est envoyé à `null`, et « Plan actif » désactive ou réactive le plan.
- **Erreurs** : `400` et `422` avec les erreurs de champ du serveur, `403`, `404` (liste et véhicules rechargés), `409 VEHICLE_NOT_AVAILABLE` sous le champ véhicule, autres `409` avec le message générique.

## Chauffeurs et services : les services (L1-DRV-01, partie 2)

- **Dépendance** : la route `listShifts` est développée en parallèle par le cœur. L'écran est construit contre le contrat et testé avec `HttpTestingController` ; tant que le cœur ne sert pas cette route, la page affiche l'erreur de chargement avec « Réessayer ».
- **Contrat** : `listShifts` (`GET /api/v1/shifts`) de `docs/api/openapi.yaml`, schémas `Shift`, `ShiftStatus`, `ShiftPage`, `VehicleSummary`. Types dans `src/app/api/driver.models.ts`, client dans `src/app/api/driver-api.service.ts`. La liste des véhicules du filtre vient de `listVehicles`.
- **Rôles** (`x-roles` de `listShifts`) : opérateur d'exploitation, gestionnaire de flotte, administrateur. L'entrée « Chauffeurs et services » du menu et sa route reprennent ces rôles ; le support est conduit à « Accès refusé ». À revoir quand la liste des chauffeurs (`listDrivers`, lue aussi par le support) rejoindra l'écran. L'API reste la seule garantie.
- **Liste** : heure d'ouverture, chauffeur, véhicule (immatriculation et numéro), statut, heure de fin, durée (service fermé seulement), kilométrages de début et de fin. Ordre du serveur : heure d'ouverture décroissante. Heures en `Africa/Dakar` (tube `fjDateTime`). Pages de 20 lignes, « Afficher plus » suit `nextCursor` avec les mêmes filtres.
- **Chauffeur** : désigné par son identifiant (`driverId`), seul champ de `Shift` sur le chauffeur. Le nom figure dans `listDrivers` (schéma `Driver`), que le cœur ne sert pas encore ; l'afficher dans cette liste demandera de joindre les deux routes, dans une story suivante.
- **Filtres** : statut, véhicule, période. La période se saisit en jours de Dakar : « Du » devient le début de ce jour (`from`, borne incluse), « Au » le début du lendemain (`to`, borne exclue du contrat), de sorte que le dernier jour choisi est compris. Une fin avant le début est signalée sans appel à l'API. Si la liste des véhicules ne se charge pas, la liste des services reste utilisable et le filtre propose « Réessayer ».
- **Erreurs** : chargement, liste vide (avec ou sans filtres), `401` (« Se reconnecter »), `403` (sans nouvel essai), réseau et autres erreurs (« Réessayer ») ; l'échec d'« Afficher plus » garde les lignes affichées.

## Tarifs et zones : le tarif (L1-PRC-01, partie 2)

- **Dépendance** : les routes du tarif sont livrées par le cœur dans la PR #102 (L1-PRC-01, partie 1), pas encore fusionnée à l'écriture de cet écran. L'écran est construit contre le contrat et testé avec `HttpTestingController` ; tant que le cœur ne sert pas ces routes, la page affiche l'erreur de chargement avec « Réessayer ».
- **Contrat** : `getCurrentFare` (`GET /api/v1/pricing/fare`), `updateFare` (`PUT /api/v1/admin/pricing/fare`), `listFareHistory` (`GET /api/v1/admin/pricing/fares`) de `docs/api/openapi.yaml`. Types dans `src/app/api/pricing.models.ts`, client dans `src/app/api/pricing-api.service.ts`.
- **Rôles** (`x-roles`) : le tarif en vigueur est lu par les quatre rôles du back-office ; la modification et l'historique sont réservés à l'administrateur. Les autres rôles voient le tarif sans bouton de modification ni historique, et l'écran n'appelle pas les routes d'administration pour eux. L'API reste la seule garantie.
- **Affichage** : montant en gros, en francs CFA entiers avec séparateur des milliers (« 500 FCFA »), date d'effet en `Africa/Dakar`.
- **Montants reçus hors des entiers exacts** : le contrat déclare `priceXof` en `int64` sans maximum, mais le décodage JSON du navigateur arrondit tout entier au-delà de 2^53 − 1 (`9007199254740993` devient `9007199254740992`). Tout montant reçu (tarif en vigueur, historique, ancien prix de la confirmation, réponse de l'enregistrement) passe par un seul contrôle, `isExactAmount` (`Number.isSafeInteger`, dans `src/app/api/pricing.models.ts`), et un seul affichage, le tube `fjFareAmount` (`src/app/pages/pricing-zones/fare-amount.ts`) : un montant non exact s'affiche « Montant non affichable », jamais sous sa valeur arrondie. La modification reste possible depuis un tel tarif ; la confirmation montre alors l'ancien prix comme non affichable, et un montant non exact n'est jamais jugé « identique » à la saisie.
- **Modification** (ADR 0007) : volet latéral, champ texte en chiffres seuls. Sont refusés sans appel à l'API : vide, décimal (`500,5`, `500.5`), notation `5e2`, texte, négatif, zéro. Aucun plafond métier n'est appliqué (aucun dans le contrat, décision du product owner non prise) ; seul un nombre au-delà des entiers exacts du navigateur (2^53 − 1) est refusé, pour ne jamais envoyer un montant arrondi. Un montant égal au tarif en vigueur est signalé et n'est pas envoyé.
- **Confirmation** : l'étape suivante montre l'ancien et le nouveau prix et rappelle que le nouveau tarif ne s'applique qu'aux courses créées ensuite (remarque R89 de la revue conformité de la PR #102). Après l'enregistrement, le tarif en vigueur et l'historique sont relus.
- **Idempotence** : chaque confirmation envoie un `Idempotency-Key` ; la même clé pour un renvoi du même montant après une coupure ou une erreur serveur, une nouvelle clé pour un autre montant, après un refus du serveur, ou à la réouverture du volet.
- **Erreurs** : Problem Details rendus par les briques communes (`shared/error-alert.ts`, `shared/field-message.ts`) : `400` sur `priceXof` signalé sous le champ, `403`, `409` (le tarif est alors relu), `422`, réseau. Aucun texte reçu du serveur (`detail`, message de champ) n'est affiché ; la référence de trace ne l'est que si elle a la forme d'un identifiant.
- **Historique** : montant, date d'effet, fin de validité ou « En vigueur », auteur d'après `createdBy` (nom affiché s'il est fourni, sinon le rôle ; « Système » pour une action du système). Pages de 20 lignes, « Afficher plus » suit `nextCursor`.
- **Clavier** : le focus va au champ du montant à l'ouverture du volet, au titre de la confirmation au passage à l'étape suivante, et revient au bouton « Modifier le tarif » à la fermeture (Échap ou « Fermer »).
- **Zones** : partie suivante (L1-TRK-03), ci-dessous.

## Tarifs et zones : les zones (L1-TRK-03, partie 2b)

- **Contrat** : `listZones` (`GET /api/v1/zones`, toutes les pages lues par 100), `createZone` (`POST /api/v1/zones`), `updateZone` (`PUT /api/v1/zones/{zoneId}`, nom et polygone ; le type ne change pas). Types dans `src/app/api/zone.models.ts`, client dans `src/app/api/zone-api.service.ts`. Le contrat ne prévoit pas de suppression : l'écran n'en propose pas.
- **Rôles** (`x-roles`) : la carte et la liste des zones pour les quatre rôles du back-office ; création et modification pour le gestionnaire de flotte et l'administrateur (`ZONE_WRITE_ROLES`). Les autres rôles n'ont ni « Nouvelle zone » ni « Modifier ». L'API reste la seule garantie.
- **Aucune valeur métier** : pas de zone par défaut, pas de polygone pré-rempli, pas de type coché d'avance, pas de nombre maximal de sommets (le contrat n'en fixe pas). La zone de service de Ziguinchor est tracée ici par le client.
- **Carte** (`src/app/pages/pricing-zones/zones/`) : MapLibre GL 6 derrière un adaptateur (`zone-map-adapter.ts`, jeton `ZONE_MAP_FACTORY`), implémenté par `maplibre-zone-map.ts` et chargé seulement à l'ouverture de l'écran. Les tests passent par une carte simulée (`src/testing/zone-fixtures.ts`), sans WebGL.
  - fond de carte servi par la recette sous `/carte/` (`infra/recette/README.md`, « Fond de carte ») : tuiles `pmtiles://<origine>/carte/ziguinchor.pmtiles` (protocole du paquet `pmtiles`), glyphes `/carte/polices/…`, couches de `@protomaps/basemaps` 5 (saveur `light`, libellés en français, fond `#EEF0E6` de la charte), sans sprite (les icônes manquantes reçoivent une image vide) ; aucun service de carte tiers ;
  - CSP de la recette inchangée : le fil de calcul de MapLibre est copié par le build sous `/maplibre/maplibre-gl-worker.mjs` (`angular.json`) et chargé comme module de même origine (`worker-src 'self'`, aucune adresse `blob:`) ; la feuille `maplibre-gl.css` est un paquet à part (`inject: false`), chargé avec la carte, hors du premier affichage ;
  - vue (`zones/map-view.ts`, `MAP_VIEW`, commune aux cartes « Tarifs et zones », « Flotte en direct » et « Nouvelle course ») : ouverture centrée sur Ziguinchor ville (12,57 N, −16,27 E) au zoom 13 ; déplacement limité à l'emprise du fond de carte, le département de Ziguinchor et 0,02° de marge (12,34 à 12,67 N, −16,56 à −15,87 E, `EMPRISE` de `infra/recette/carte/extraire.py`, relue par `map-view.spec.ts`) ; zoom jusqu'à 18, dézoom jusqu'au zoom où l'emprise remplit la carte sur un axe (`fitZoom`, d'après la taille de la carte : 8,98 pour « Tarifs et zones », 9,21 pour « Flotte en direct », 8,73 pour « Nouvelle course » à 1280 × 800), département entier alors visible (L1-TRK-04, partie 2). La contrainte de `maxBounds` de MapLibre est remplacée (`transformConstrain`, `constrainView`) : elle garderait toute la carte dans l'emprise, deux fois plus large que haute, et empêcherait de voir le département dans une carte presque carrée ; carte à plat, sans rotation ;
  - attribution « © les contributeurs d'OpenStreetMap » toujours dépliée, avec le lien vers `https://www.openstreetmap.org/copyright` (ODbL) ;
  - sans WebGL, la carte affiche un message et la liste reste utilisable ; un fond de carte illisible (`/carte/` absent ou en erreur) est signalé sous la carte, les zones restant dessinées.
- **Légende** (charte § 7) : zone de service en vert, contour en pointillé, remplissage à 5 % ; zone interdite en noir, contour continu ; tracé en cours en jaune bordé de noir, sommets numérotés (poignées de 48 px). Les noms des zones sont masqués pendant le tracé. Les longitudes négatives s'affichent avec le signe moins typographique (« −16,27… »). La forme du contour distingue les types sans la couleur ; la liste porte aussi un badge texte.
- **Tracé** (`polygon-draft.ts`) : clic sur la carte pour ajouter un sommet (après le sommet choisi, ou à la fin), glisser pour le déplacer, « Retirer » dans la liste, « Annuler la dernière action ». Contrôles avant l'envoi : au moins 3 sommets distincts, pas de sommets confondus, pas de contour plat, pas de côtés qui se croisent ou se touchent. Envoi : anneau fermé (premier sommet répété), ordre `[lng, lat]`, sens trigonométrique (RFC 7946), coordonnées à 6 décimales. Les trous d'une zone créée hors du back-office sont gardés tels quels. Le serveur reste juge (`422 ZONE_GEOMETRY_INVALID`, message en français).
- **Import d'un contour** (`contour-import.ts`, L1-TRK-04, partie 3) : « Importer un contour » dans les volets « Nouvelle zone » et « Modifier ». Le fichier GeoJSON (`.geojson` ou `.json`) est lu dans le navigateur (`Blob.text`), jamais envoyé ni conservé ; seul le polygone enregistré passe par `createZone` ou `updateZone`, contrat inchangé. Formats acceptés : un `Polygon`, ou une `Feature` ou une `FeatureCollection` qui contient exactement un `Polygon` (les autres géométries non surfaciques sont ignorées). Le contour remplace tout le tracé en cours (enclaves d'une zone existante comprises), la carte se cadre sur lui et « Annuler la dernière action » rétablit le tracé précédent. Refus, avec un message en français et le tracé inchangé : fichier illisible ou de plus de 5 Mo (`IMPORT_MAX_FILE_BYTES`, garde technique), contenu qui n'est pas du GeoJSON, aucun polygone, `MultiPolygon` (même d'une seule partie), plusieurs polygones, polygone avec enclaves (trous), coordonnées illisibles, sommet hors de l'emprise de la carte (`MAP_VIEW.maxBounds`), anneau refusé par les contrôles du tracé (`draftIssues`). Au-delà de 300 sommets (`IMPORT_SIMPLIFY_ABOVE_VERTICES`), le volet propose une simplification de Douglas-Peucker avec un écart de 25 m au plus (`IMPORT_SIMPLIFY_TOLERANCE_M`), distances en mètres dans une projection locale à la latitude du contour, et affiche le nombre de sommets obtenu et l'écart maximal réel, mesuré sur chaque sommet retiré ; le gestionnaire importe le contour simplifié ou renonce. Le contour simplifié passe les mêmes contrôles. Seuils fixés par le product owner titulaire le 2 novembre 2026.
- **Clavier** : la carte prend le focus (flèches pour la déplacer, `+` et `−` pour zoomer) ; « Ajouter un sommet au centre » pose un sommet à la croix du centre, « Placer le sommet n au centre » déplace le sommet choisi ; choisir un sommet dans la liste centre la carte sur lui. Ajouts, déplacements, retraits et annulations sont annoncés (zone `aria-live`). Le volet est à côté de la carte, non modal, et la carte reste fixée en haut de l'écran (`position: sticky`) quand le volet défile : carte et « Enregistrer la zone » restent visibles ensemble.
- **Idempotence et erreurs** : comme pour le tarif (`IdempotencyKey`, `fj-error-alert`) ; nom refusé signalé sous le champ, contour refusé signalé sous les sommets, aucun texte du serveur recopié. Après un échec d'issue inconnue (réseau, `5xx`, `429`, requête en cours), la liste est relue à la fermeture du volet. Abandonner un tracé modifié demande une confirmation.

## Demandes sans chauffeur (L1-DSP-02, partie 2b)

- **Place** : entrée « Demandes sans chauffeur » du menu, juste sous « Flotte en direct ». La maquette 5 met ces demandes dans « Flotte en direct » ; tant que cet écran n'existe pas, elles ont leur propre entrée.
- **Contrat** : `listUnassignedRides` (`GET /api/v1/dispatch/unassigned-rides`), `assignRideManually` (`PUT /api/v1/dispatch/rides/{rideId}/assignment`, schéma `ManualAssignment`), `listDrivers` (`GET /api/v1/drivers?availability=AVAILABLE`, schémas `Driver`, `DriverPage`), et `cancelRide` par le volet d'annulation des courses (`pages/rides/cancel-ride/`), réutilisé tel quel. Clients dans `src/app/api/dispatch-api.service.ts` et `src/app/api/driver-api.service.ts`.
- **Dépendance** : `listDrivers` est réalisée en parallèle par le cœur ; le volet est construit contre le contrat et testé avec `HttpTestingController`. Tant que le cœur ne la sert pas, le volet affiche l'erreur de lecture des chauffeurs avec « Réessayer ».
- **Rôles** (`x-roles`) : opérateur d'exploitation seul. Les autres rôles sont conduits à « Accès refusé ». L'API reste la seule garantie.
- **Liste** : ordre du serveur, des plus anciennes aux plus récentes ; heure de la demande (`createdAt`, en `Africa/Dakar`) et attente depuis la demande, origine, trajet, client (nom et numéro servis par l'API), montant dû. Pages de 20 lignes, « Afficher plus » suit `nextCursor`.
- **Mise à jour** : « Actualiser », et relecture automatique de la première page toutes les 30 secondes (choix d'affichage, pas une règle métier), suspendue pendant qu'un volet est ouvert, qu'une lecture est en cours, que plusieurs pages sont affichées ou que l'onglet est masqué. Une relecture automatique n'efface pas la liste ; elle n'est annoncée au lecteur d'écran que si le nombre de demandes change. Son échec est signalé sous le résumé et annoncé une seule fois, au passage d'une relecture réussie à une relecture en échec, sans alerte. La suspension est annoncée une seule fois, avec la première page ajoutée par « Afficher plus ». La place de cette note sous le résumé est réservée : le tableau ne bouge pas quand elle apparaît ou disparaît. Le WebSocket des courses la remplacera.
- **Attribution** : volet « Attribuer la course » avec les chauffeurs disponibles (nom, matricule, tricycle), dans l'ordre du serveur. Aucune note ni aucun classement par note (ADR 0033) : `DriverApi.listDrivers` retire `averageRating` de chaque chauffeur reçu, quel que soit le rôle, et un test le vérifie. Clé `Idempotency-Key` gardée pour un renvoi du même choix après une coupure, renouvelée après un refus ou un changement de chauffeur. Sans chauffeur proposé, « Attribuer la course » est désactivé. Les messages automatiques n'étant pas en place, le volet et l'annonce de succès demandent à l'opérateur d'appeler le chauffeur, puis de prévenir le client. Le nom accessible des actions cite l'heure et le départ (jamais le client).
- **Refus** : `409 RIDE_NOT_AWAITING_OPERATOR` (course attribuée ou annulée entre-temps) : message, liste relue, choix du chauffeur retiré, seul « Fermer » reste ; `409 DRIVER_NOT_AVAILABLE` : message, chauffeurs disponibles relus, choix effacé, nouvel envoi possible. Aucun texte du serveur recopié. Après un échec d'issue inconnue, la liste est relue à la fermeture du volet.
- **Après succès** : la course attribuée ou annulée quitte la liste et la page l'annonce ; le focus revient au premier « Attribuer » restant, ou à « Actualiser ».

## Courses : relecture automatique (L1-RID-04)

- **Décision** : product owner titulaire, 2 novembre 2026 (critère ajouté à L1-RID-04). La liste « Courses » est relue toutes les 30 secondes (`RIDES_REFRESH_SECONDS`), comme « Demandes sans chauffeur », et à tout moment avec « Actualiser ». L'introduction de la page le dit, avec les cas de suspension.
- **Suspension** : pendant qu'un volet est ouvert (« Nouvelle course », annulation ou détail), qu'une lecture est en cours (première page, « Afficher plus » ou relecture automatique précédente encore sans réponse), que plusieurs pages sont affichées (message sous le résumé, comme sur la page sœur) ou que l'onglet est masqué. Une relecture automatique en cours à l'ouverture d'un volet est abandonnée. Le minuteur est arrêté à la destruction de la page.
- **Relecture** : première page avec le filtre appliqué ; le filtre en cours de saisie n'est pas touché, la liste n'est pas effacée pendant la lecture. Le focus ne bouge pas ; si l'élément qui l'avait disparaît (action d'annulation d'une course qui n'est plus annulable, ligne sortie de la page), il va à la ligne de la course, ou à défaut à « Actualiser ».
- **Annonces** : une seule zone `aria-live` (visuellement masquée) pour le bloc. Elle annonce le chargement et le résumé après « Actualiser » ou un filtre ; après une relecture automatique, seulement si les courses de la page ne sont plus les mêmes (une course apparaît ou sort), sans annoncer les seuls changements de statut. Chaque message est écrit après avoir vidé la zone (`shared/live-message.ts`, délai de 100 ms comme le `LiveAnnouncer` du CDK) : deux changements successifs à nombre de courses constant sont tous deux annoncés. Un échec est signalé sous le résumé et annoncé une seule fois, au passage d'une relecture réussie à une relecture en échec ; un échec répété ne réannonce rien, et aucune alerte n'est utilisée. La suspension est annoncée avec la page suivante, en un seul message, à la première page ajoutée par « Afficher plus » ; les pages d'après ne la répètent pas. Les annonces ne citent jamais le nom ni le numéro d'un client.
- **Stabilité** : la place de la note sous le résumé (suspension ou échec, deux lignes) est réservée dans tous les états ; quand la note apparaît ou disparaît, les filtres et le tableau ne bougent pas. Le badge de statut tient sur une ligne à 1280 px, « Recherche d'un chauffeur » compris.
- **Suite** : quand le cœur publiera `/topic/fleet/rides` (`docs/api/websocket.md`, section 3.2), la liste passera aux mises à jour poussées ; la relecture toutes les 30 secondes restera le repli pendant une coupure.

## Courses : détail d'une course (L1-RID-04, partie 3)

- **Décision** : product owner titulaire, 2 novembre 2026 (issue #151) : le motif d'une course annulée est affiché au back-office dès le lot 1, dans une vue de détail de la course.
- **Ouverture** : la date de chaque ligne est un lien qui ouvre le volet « Détail de la course » (rôles de `listRides` et `getRide` au back-office : OPERATOR, FLEET_MANAGER, SUPPORT). La course est relue par `getRide` (`GET /api/v1/rides/{rideId}`) à chaque ouverture : le volet montre son état à jour, pas la ligne de la liste. La relecture automatique de la liste est suspendue tant que le volet est ouvert.
- **Contenu** : statut, origine, départ et destination (libellés, jamais de coordonnées), chauffeur et véhicule s'ils sont attribués, prix annoncé, réduction, montant dû (FCFA entiers exacts, sinon « Montant non affichable »), mode de paiement prévu, et les étapes horodatées renseignées (`createdAt`, `acceptedAt`, `arrivedAt`, `startedAt`, `completedAt`, `paidAt`, `cancelledAt`), à l'heure de Dakar. Ni la note du chauffeur (ADR 0033), ni le client (déjà dans la liste).
- **Annulation** : pour une course `ANNULEE`, bloc « Annulation » en tête : motif (`cancellation.reason`), rôle de l'auteur en français (jamais son identifiant ni son nom), statut au moment de l'annulation (`fromStatus`, s'il est servi) et heure. Le motif n'est rendu que par l'interpolation d'Angular (jamais `innerHTML`), garde ses retours à la ligne et se coupe sans défilement horizontal.
- **Erreurs** : message choisi par le statut, sans texte ni message de champ reçus du serveur ; 404 (« course introuvable ») et 403 sans réessai, 401 avec « Se reconnecter », coupure et 5xx avec « Réessayer ». « Fermer » et Échap ferment toujours le volet, même pendant le chargement (la lecture est abandonnée).
- **Focus et annonces** : le focus va au détail à l'ouverture et après « Réessayer », au message d'erreur après un échec, et revient à la date de la course à la fermeture. Le chargement puis l'affichage du détail sont annoncés par une zone `aria-live` du volet.

## Nouvelle course : les repères locaux (L1-RID-02, partie 4b)

- **Contrat** : `listLandmarks` (`GET /api/v1/places/landmarks`, schémas `Landmark` et `LandmarkPage`, rôles PASSENGER, DRIVER, OPERATOR), servie par le cœur depuis la partie 4a (pull request #189) avec les 60 repères validés le 23 octobre 2026. Client dans `src/app/api/landmark-api.service.ts`.
- **Écran** : sous le libellé du départ et de la destination, « Choisir … parmi les repères » ouvre une recherche et la liste des repères (`pages/rides/new-ride/landmark-picker.*`), une seule liste ouverte à la fois ; liste ouverte, le même bouton devient « Fermer la liste des repères ». Le placement sur la carte reste possible, et suffit si la liste ne se charge pas.
- **Lecture** : à la première ouverture d'une liste, pas à l'ouverture du volet ; une seule lecture pour le départ et la destination (`landmark-catalog.ts`, fourni par le formulaire). Pages de 100 (maximum du contrat) suivies jusqu'à la dernière, dans la limite de 10 pages (`LANDMARK_MAX_PAGES`, 1 000 repères) : la liste validée en compte 60 et ne change que par migration ; au-delà, un message dit la liste limitée. Un curseur déjà reçu arrête aussi la lecture ; le message dit alors seulement la liste incomplète (`LandmarkList.stoppedBy` : `limit` ou `cursor`).
- **Recherche** : côté client, sur la liste chargée (`landmark-search.ts`) : chaque mot saisi doit se trouver dans le nom ou le quartier, sans tenir compte de la casse, des accents ni des apostrophes ; ordre du serveur (tri par nom). Le nombre de repères trouvés est annoncé (`role="status"`).
- **Choix** : le point est placé sur la carte ; si les deux lieux sont placés, la carte les cadre ensemble (marge de 64 px, sans zoomer au-delà de la vue actuelle), sinon le lieu est ramené dans la vue s'il en est sorti ; le libellé reçoit le nom du repère, et `landmarkId` part dans le lieu de `createOperatorRide` (schéma `Place`). Le tarif affiché est effacé, comme pour tout déplacement. Un clic sur la carte pour ce lieu retire le repère ; modifier le libellé le garde (le point reste celui du repère). Le cœur ne contrôle pas encore que le `landmarkId` désigne un repère connu (partie 4a, « Pas encore »).
- **Clavier** : un seul arrêt de tabulation dans la liste ; flèche bas depuis la recherche, flèches, Début et Fin dans la liste, flèche haut depuis le premier repère vers la recherche ; Entrée ou Espace choisit ; Échap ferme la liste sans fermer le volet. Le focus va à la recherche à l'ouverture et revient au bouton à la fermeture.
- **Erreurs** : message de l'écran (« La liste des repères n'a pas pu être chargée… »), jamais de texte du serveur, avec « Réessayer » ; 401 avec le message de session et « Se reconnecter » ; 403 avec le message de droits, sans « Réessayer ». Liste vide et recherche sans résultat renvoient à la carte.
- **Attribution ODbL** (constat 3 de la conformité de #189) : « Repères : © les contributeurs d'OpenStreetMap », lien vers <https://www.openstreetmap.org/copyright> (nouvel onglet), sous la liste dans tous ses états (chargement, liste, vide, erreur), en plus de l'attribution de la carte.

## Hors du squelette

Le WebSocket STOMP arrive avec les stories du lot 1.
