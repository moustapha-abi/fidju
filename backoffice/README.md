# Back-office FIDJU

Application Angular d'exploitation : flotte en direct, courses, dispatch manuel, alertes, chauffeurs et caisse, tarifs et zones, comptes.

Ce dossier contient pour l'instant la coquille de la story L0-04 : menu latéral de la maquette 5, charte FIDJU et une page « À venir » par entrée du menu. Aucune fonction métier.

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

```bash
npm start
```

L'application est servie sur <http://localhost:4200/> et se recharge à chaque modification. Elle est prévue pour un écran d'au moins 1280 px de large.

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
| `src/app/app.*` | Coquille : lien d'évitement, menu latéral, zone de contenu |
| `src/app/layout/navigation.ts` | Entrées du menu (chemin et clé de traduction) |
| `src/app/app.routes.ts` | Une route par entrée du menu, page « À venir » chargée à la demande |
| `src/app/pages/coming-soon/` | Page vide en attendant les écrans du lot 1 |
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

## Hors du squelette

MapLibre GL, l'authentification OIDC Keycloak, le client d'API et le WebSocket STOMP arrivent avec les stories du lot 1.
