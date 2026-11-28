# Missions confiées à Codex

Procédure de l'ADR 0050, périmètre élargi par l'ADR 0054 (stories `validation-humaine` comprises, sous revues obligatoires). L'agent `product-owner` tient cette page : il choisit les issues à confier, écrit les missions et suit le résultat dans le point quotidien.

## Qui fait quoi

| Étape | Qui |
| --- | --- |
| Choisir l'issue, vérifier qu'elle est dans le périmètre autorisé (ADR 0050, points 2 et 3, ADR 0054) | agent `product-owner` |
| Écrire la mission (texte ci-dessous), la poster en commentaire de l'issue et ajouter le label `codex` | agent `product-owner` ; la publication est faite par le product owner titulaire quand l'agent n'a pas la main sur GitHub |
| Lancer la tâche depuis l'interface Codex (environnement `fidju`), avec le même texte | product owner titulaire |
| Écrire le code, ouvrir la pull request, remplir la grille | Codex |
| Demander `@codex review` sur le dernier commit (session distincte de celle qui a écrit le code) | agent du dossier concerné ou product owner titulaire |
| Relire le diff, demander les corrections (`@codex address that feedback` permis sur une pull request ouverte par Codex, ADR 0050 point 6) | agent du dossier concerné |
| Avis `conformite` si `validation-humaine` ; relecture `design` si un écran change | agents `conformite` et `design` |
| Fusionner | agent `product-owner` (ADR 0008, ADR 0049) |

Aucune mission n'est postée avant la fusion de la pull request qui porte l'ADR qui l'autorise. Pour la vague 2 : ADR 0054 (PR #280) et planning de référence avec ADR 0052 (PR #278), plus les préalables de la section « Préalables de la vague 2 ».

## Modèle de commentaire de mission

```
@codex Mission d'implémentation (ADR 0050, ADR 0054).

Lire d'abord CLAUDE.md et AGENTS.md à la racine.

Issue : #<numéro>
Branche : lot<N>/<module>-<sujet-court>
Dossiers autorisés : <liste>
Hors périmètre : <liste> ; ne pas toucher docs/decisions/, docs/api/, aux workflows ni aux secrets.

À faire :
1. <tâche précise>
2. <tâche précise>

Critères d'acceptation : ceux de l'issue, repris ici.
<critère 1>
<critère 2>

Livrable : une seule pull request, modèle .github/PULL_REQUEST_TEMPLATE.md rempli (issue liée, comment tester, grille cochée, preuves), commits « type(module): message » en français. Ne pas fusionner.
Si une source de vérité se contredit ou si un choix de produit est nécessaire : s'arrêter et l'écrire dans l'issue.
```

Depuis l'ADR 0054, le modèle s'enrichit de quatre éléments : les références (fichiers et plages de lignes), les revues avant fusion, la dépendance (mission à fusionner d'abord) et, pour une mission `validation-humaine`, un rappel que l'ADR 0054 l'autorise (la consigne d'arrêt d'`AGENTS.md` sur les stories sensibles ne s'applique pas à elle).

**Déclenchement.** Constaté le 8 novembre 2026 : un commentaire `@codex` sur une issue ne lance pas la tâche (réponse « create an environment for this repo », même après la publication de l'environnement `fidju`). Les missions de la première vague ont été lancées depuis l'interface Codex, avec le même texte. La procédure reste celle-là ; le commentaire est posté sur l'issue pour la trace.

## Première vague (8 novembre 2026) : état et bilan

Trois missions sans `validation-humaine`, toutes fusionnées.

| Mission | Issue | Pull request | Arrêt avant code | Remarques Codex | Relecture | Fusion |
| --- | --- | --- | --- | --- | --- | --- |
| 1. Variables d'exemple de la recette | #132 | #276 | oui : critère « docker compose config avec un .env copié de l'exemple » contradictoire avec `${VAR:?}` ; critère corrigé, mission relancée | aucune | diff relu par l'agent `product-owner` ; CI : un contrôle du journal du frontal instable au premier passage, vert à la relance | 8 nov., 15 h 21 UTC |
| 2. Typographie du back-office | #177 point 1 | #277 | oui : portée de la règle de l'espace insécable (choix de produit) ; tranché par l'ADR 0051, mission relancée | aucune | design favorable | 10 nov., 9 h 45 UTC |
| 3. Typographie des apps mobiles | #177 point 2 | #274 | non | aucune | design favorable avec réserves, rien à corriger | 10 nov., 9 h 45 UTC |

Constats (aucun relevé de quota n'existe : l'économie n'est pas mesurée) :

- Les pull requests sont ouvertes 3 à 10 minutes après le lancement de la tâche ; une seule revue Codex par pull request, sans remarque.
- Deux missions sur trois se sont arrêtées d'elles-mêmes devant une contradiction ou un choix de produit, comme la consigne le demande. Chaque arrêt a été levé par une réponse écrite. Conséquence pour la vague 2 : les critères sont vérifiés contre l'état réel du dépôt avant l'envoi, et un choix de produit ouvert est posé au titulaire avant la mission, pas pendant.
- Le délai de fusion est dû à la relecture `design` (2 jours pour #274 et #277), pas à l'écriture.
- Les pull requests sont ouvertes sous le compte du titulaire : la mention « mission ADR 0050 » du corps de la pull request est la seule trace de l'auteur. La revue `@codex review` par une session distincte (ADR 0050, point 5) n'est pas vérifiable autrement ; à garder en tête.
- Dans #274, l'analyse et les tests Flutter ont été exécutés par la CI, pas dans l'environnement de Codex (« exécutés par la CI Mobile »). Voir le préalable 3 de la vague 2.

## Deuxième vague (ADR 0054) : le socle et les premiers parcours des deux apps mobiles

Objectif : le lot 1 livré au 22 décembre 2026 (ADR 0052). Le mobile est le chemin critique du planning (`docs/backlog/planning-lot-1.md`, sections 0.3, 0.4 et 4.2) : deux apps Flutter de 574 lignes de Dart, aucune pull request de fonction au 12 novembre. Douze missions, chacune une partie de story relisible en 30 minutes, du socle commun (`mobile/shared/`) vers les parcours de connexion du passager, de commande (destination), de connexion et de service du chauffeur, et l'envoi des positions.

**Alignement du 13 novembre 2026 (ADR 0056 à 0061).** Les consignes communes et les missions 4 à 12, non lancées, suivent : app chauffeur sur un téléphone Android en portrait de 360 × 800 dp (ADR 0056) ; français seul, plus de `app_wo.arb`, plus de bascule FR · WO, plus de `docs/design/textes-wolof.md` (ADR 0057) ; tailles tactiles 64 / 72 / 96 dp, premier champ « Matricule », « téléphone » dans les textes que lit le chauffeur (ADR 0058) ; bouton « Afficher » du mot de passe dans le thème Keycloak (ADR 0059) ; contrôle avant service obligatoire et avertissement de relevé kilométrique au-delà de 300 km (ADR 0060) ; arbitrages du 13 novembre (ADR 0061). Les missions 1 à 3, déjà lancées, ne sont pas réécrites : une ligne « Changements après lancement » sous chacune renvoie aux ADR et à l'issue. Vocabulaire : « tablette » reste le nom technique de l'appareil dans le code, le contrat, Keycloak, la base et le back-office ; dans les textes affichés au chauffeur, on écrit « téléphone » (ADR 0056, point 4, et ADR 0058, point 3).

### Revues obligatoires (ADR 0054, point 3)

Une pull request `validation-humaine` écrite par Codex n'est fusionnée qu'après, sans exception :

1. la relecture complète du diff par l'agent `mobile` (ou `backend`, `backoffice`, `devops` selon le dossier), contre les critères d'acceptation, le contrat et `CLAUDE.md` ;
2. l'avis de l'agent `conformite` sur le dernier état, et les corrections qu'il demande faites ;
3. une revue `@codex review` par une session Codex distincte de celle qui a écrit le code ;
4. la relecture de l'agent `design` si un écran est touché (captures jointes) ;
5. CI verte, grille cochée ; puis l'accord du product owner titulaire, donné d'avance par l'ADR 0049 sauf choix ouvert.

Les missions sans `validation-humaine` passent par 1, 3, 4 (si écran) et 5. Missions `validation-humaine` de cette vague : 4, 5, 6, 7, 9, 10, 11, 12.

### Préalables de la vague 2

1. **PR #280 (ADR 0054) et PR #278 (planning, ADR 0052) fusionnées** le 12 novembre 2026 ; `AGENTS.md` autorise désormais les missions `validation-humaine` (remarque P1 de Codex corrigée dans #280). Le rappel porté par chaque mission `validation-humaine` reste sans effet contraire.
2. **Label `mobile`** créé le 12 novembre 2026 ; issues des missions 1 à 6 : #281 à #286 ; mission 8 : #287.
3. **Environnement Codex `fidju`** : Flutter 3.47.7 (Dart 3.13.5) installé, accès à `pub.dev` et au dépôt des paquets pour `flutter pub get` et `dart run build_runner`. Sans cela, Codex ne peut ni régénérer `pubspec.lock`, ni générer les fichiers Riverpod et drift, ni lancer `flutter test` : il le dit dans la pull request, la CI fait foi, et le débit baisse. À vérifier par le titulaire avant le lancement de la mission 2.
4. **CI et `build_runner`** : l'ADR 0014 veut `dart run build_runner build` dans la CI mobile ; `.github/workflows/mobile.yml` ne le fait pas, et les workflows sont interdits à Codex (ADR 0054, point 2). En attendant une issue `devops`, les fichiers générés (`*.g.dart`, drift) sont committés.

### Consignes communes de la vague 2

Chaque commentaire de mission y renvoie.

1. **Environnement.** Flutter 3.47.7. Dans chaque paquet touché (`mobile/shared`, `mobile/passager`, `mobile/chauffeur`) : `flutter pub get` (avec `--enforce-lockfile` quand les dépendances ne changent pas), `dart run build_runner build --delete-conflicting-outputs` si des fichiers générés changent, `flutter gen-l10n` (apps), `flutter analyze`, `flutter test`. Ne jamais écrire dans la pull request qu'une commande a réussi si elle n'a pas été exécutée.
2. **Fichiers générés** committés, jamais modifiés à la main.
3. **`pubspec.lock`** : committé avec toute modification de dépendance. En cas de conflit avec `main`, rebaser et regénérer avec `flutter pub get`, jamais fusionner le fichier à la main. Aucune dépendance en dehors de celles que la mission nomme (ou, pour l'ADR 0014, `flutter_riverpod`, `riverpod_annotation`, `riverpod_generator`, `riverpod_lint`, `custom_lint`, `build_runner`, `drift`, `flutter_secure_storage`).
4. **Textes.** Français seul (ADR 0057). Aucun texte en dur. Tout libellé est dans `app_fr.arb` de l'app (ou dans l'appelant pour `mobile/shared`) ; aucun fichier `app_wo.arb`, aucune bascule de langue, aucun texte wolof, y compris « À traduire ». Reprendre le texte français du prototype (`docs/design/prototype/js/i18n.js`, bloc `fr`) quand la clé y existe ; sinon écrire le texte dans `app_fr.arb` dans le ton de la charte et le signaler dans la pull request pour la relecture `design`. Dans les textes que lit le chauffeur, écrire « téléphone », jamais « tablette » (ADR 0058) ; les identifiants de code gardent « tablette ». Typographie française (ADR 0051) : espace insécable U+00A0 devant « : ; ! ? », à l'intérieur des guillemets « », entre un nombre et son unité (« 500 FCFA », « 10 minutes ») ; jamais U+202F ni U+2011.
5. **Charte et logo.** `docs/design/charte.md` : jaune `#F6C21C`, noir `#141414`, vert `#1B7A2E`, rouge `#B42318` pour l'alerte et l'erreur, police Outfit, zones tactiles d'au moins 48 dp (app chauffeur : 64 dp au moins, 72 dp pour les actions principales, 96 dp pour les gestes clés — course hélée, terminer la course, encaisser ; ADR 0058, charte section « Téléphone du chauffeur »), contrastes WCAG AA, pictogramme toujours accompagné d'un libellé, aucun emoji, texte utilisable à 130 % de taille. Le logo vient de `docs/design/logo/` ; aucun substitut (nom en texte, image provisoire).
6. **Captures.** Tout écran modifié a des captures (téléphone 390 × 844 pour le passager ; téléphone en portrait 360 × 800 pour le chauffeur, d'après le prototype et la charte, section « Téléphone du chauffeur » ; états nominal, erreur, hors ligne ; `fr` seul), produites par des tests de widget, rangées dans `docs/design/captures/AAAA-MM-JJ-mobile-<sujet>/` (seul dossier de `docs/` autorisé), et citées dans la pull request. Une capture de débogage n'est pas jointe.
7. **Données sensibles.** Jamais dans les journaux, les messages d'exception ni les fichiers de test : numéro de téléphone complet, code SMS, mot de passe, jeton, position GPS. Aucune URL ni identifiant de production dans le code : les adresses viennent de `--dart-define`. Aucun secret réel.
8. **Plateforme.** Tout changement dans `mobile/*/android/` ou `mobile/passager/ios/` s'ajoute à `mobile/scripts/appliquer-reglages-plateforme.sh` dans la même pull request (sinon la CI le signale comme écart) et se vérifie avec `mobile/scripts/verifier-dossiers-plateforme.sh`.
9. **Pull request.** Modèle `.github/PULL_REQUEST_TEMPLATE.md` rempli ; corps terminé par la mention « Mission Codex, ADR 0050 et 0054 » ; une seule pull request par mission ; ne pas demander soi-même `@codex review` (la revue est faite par une autre session) ; ne jamais fusionner.
10. **Arrêt.** S'arrêter et l'écrire dans l'issue, sans modifier de fichier, si : deux sources se contredisent ; un choix de produit ou d'UX non écrit est nécessaire ; la mission demande une route absente du contrat, une migration Flyway, un changement de `docs/decisions/` ou de `docs/api/` ; une dépendance non prévue est nécessaire ; la mission ne tient pas en une pull request relisible en 30 minutes (proposer alors le découpage). Une mission ne contourne jamais une règle de l'ADR 0014 : elle s'arrête.
11. **Réseau dégradé.** Chaque parcours dit ce qui reste visible, ce qui est mis en file (jamais l'authentification) et ce qui est impossible hors ligne, avec le bandeau « Hors connexion » dans l'app passager et « Hors réseau » dans l'app chauffeur (libellés du prototype).

### Ordre, dépendances et lancement

Ordre du chemin critique (planning, section 4.2 : socle, puis connexions, puis service). La colonne « Lancer » donne le moment où le texte peut être posté.

| N° | Mission | Story | Labels | VH | Après fusion de | Lancer |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | Charte, police, logo, composants | L1-MOB-00 (a) | `story`, `lot-1`, `mobile`, `codex` | non | rien | tout de suite |
| 2 | État Riverpod, navigation (choix de langue retiré, ADR 0057) | L1-MOB-00 (b) | idem | non | rien | tout de suite |
| 3 | Client HTTP, erreurs, clés d'idempotence, heure de Dakar | L1-MOB-00 (c) | idem | non | rien | tout de suite |
| 4 | File locale hors ligne (drift) | L1-MOB-00 (d) | idem | oui | 2, 3 | cible 16 nov. |
| 5 | Session et jetons | L1-MOB-00 (e) | idem | oui | 2, 3 | cible 16 nov. |
| 6 | Base locale chiffrée de la tablette, exclusion des sauvegardes | L1-MOB-00 (f) | idem | oui | 4 | cible 19 nov. |
| 7 | Connexion du passager | L1-ACC-01, partie 4 (#90) | existants + `codex` | oui | 1, 2, 3, 5 | cible 18 nov. |
| 8 | Destination par repères | L1-RID-01, partie 1 (#287) | `story`, `lot-1`, `ride`, `codex` | non | 1, 2, 3, 5 et `listLandmarks` sans compte (#323) | après #323 et l'ouverture côté cœur |
| 9 | Connexion du chauffeur | L1-ACC-02, partie tablette (#83) | existants + `codex` | oui | 1, 2 et 5 (écran `c_connexion` en portrait fusionné, PR #305) | dès leur fusion |
| 10 | Prise de service, contrôle avant service | L1-DRV-01, partie 3a (#107) | existants + `codex` | oui | 1 à 5, 9 | cible 20 nov. |
| 11 | Fin de service | L1-DRV-01, partie 3b (#107) | idem | oui | 4, 10 et écrans `c_recap` et `c_fin_refusee` en portrait (design, issue #301) | cible 23 nov. |
| 12 | Envoi des positions en service | L1-TRK-01, partie 4 (#123) | existants + `codex` | oui | 4, 5, 6, 10 | cible 25 nov. |

Conflits : les missions 2, 3, 4 et 5 modifient toutes `mobile/shared/pubspec.yaml` et `pubspec.lock`. La première fusionnée passe ; les suivantes rebasent et regénèrent le fichier (consigne 3). Les missions 1, 2 et 3 touchent des fichiers distincts hors `pubspec`.

Deux issues pour d'autres agents (hors missions) : #288, `devops`, étape `build_runner` et contrôle des fichiers générés dans `mobile.yml` (préalable 4) ; #289, `design`, écrans de connexion du passager (aucun écran ni texte dans le prototype, voir mission 7) ; les textes wolof des missions 7 à 11 sont supprimés (ADR 0057, issue #289 réduite aux écrans de connexion du passager).

### Mission 1 — Charte, police Outfit, logo et composants de base

- Issue : #281, « [L1-MOB-00a] Socle mobile : charte, police Outfit, logo et composants de base ».
- Branche : `lot1/mobile-socle-charte`
- Revues : agent `mobile` (diff), agent `design` (captures, logo, police), `@codex review` par une autre session.

```
@codex Mission d'implémentation (ADR 0050, ADR 0054).

Lire d'abord CLAUDE.md et AGENTS.md à la racine, puis la section « Consignes communes de la vague 2 » de docs/codex/missions.md.

Issue : #281
Branche : lot1/mobile-socle-charte
Dossiers autorisés : mobile/shared/ (lib, test, assets, fonts, pubspec.yaml, pubspec.lock, README.md) ; mobile/passager/test/ et mobile/chauffeur/test/ seulement si un test existant doit suivre le changement de police ; docs/design/captures/AAAA-MM-JJ-mobile-socle-charte/
Hors périmètre : écrans des apps, navigation, état Riverpod, réseau, bascule de langue (mission 2), jeu d'icônes de la charte ; ne pas toucher docs/decisions/, docs/api/, aux workflows ni aux secrets.
Références : docs/design/charte.md (sections 0 et 2 à 6, 8) ; docs/design/logo/ (PNG ; ne jamais redessiner, recolorer ni déformer) ; site/fonts/outfit-latin-wght.woff2 et site/fonts/OFL.txt ; mobile/shared/lib/src/fidju_colors.dart et fidju_theme.dart ; docs/design/prototype/style.css (jetons).

À faire :
1. Police Outfit : produire un TTF à partir de site/fonts/outfit-latin-wght.woff2 (fonttools ; commande documentée dans mobile/shared/fonts/README.md, licence OFL.txt jointe), le déclarer dans mobile/shared/pubspec.yaml et le brancher dans FidjuTheme (graisses 400 à 800, repli existant conservé). Écrire dans le README si les lettres du wolof (ë, ñ, à, é, ó, ŋ) sont présentes et lister celles qui manquent, sans les remplacer. Conversion impossible : s'arrêter et l'écrire dans l'issue.
2. Logo : copier sans modification les PNG de docs/design/logo/ (complet, sans slogan, icône) dans mobile/shared/assets/logo/ ; créer le widget FidjuLogo (trois variantes) qui applique la charte section 0 : fond blanc, plaque blanche aux coins arrondis sur fond jaune ou noir (14 px sans slogan, 24 px complet), zone de protection d'un quart de la hauteur, taille minimale (32 px de haut ; 240 px de large pour le complet), libellé accessible « FIDJU » ou « FIDJU. Petit prix, grand confort ! » (espace insécable avant « ! »).
3. Dans mobile/shared/lib/ : espacements (grille de 4 px) et rayons (charte section 4) ; styles de texte de la section 3 (téléphone et tablette) ; FidjuButton (principal, secondaire, sombre, danger, lien ; 60 px téléphone, 72 px tablette ; état désactivé gris) ; FidjuTextField (56 px téléphone, 64 px tablette, libellé au-dessus, état erreur rouge avec message) ; OfflineBanner (noir, icône jaune, texte blanc) ; StatusBanner (succès, avertissement, erreur) ; LoadingState (anneau jaune et phrase). Icônes Material provisoires, toujours avec un libellé. Aucun texte en dur : tout vient de l'appelant.
4. Tests de widget : zones tactiles d'au moins 48 dp (64 dp en tablette) ; contraste AA des couples de couleurs utilisés (calcul WCAG 2.1) ; police appliquée ; libellé accessible du logo ; aucun débordement à 130 % de taille de texte. Une page de galerie, dans test/ seulement, rend les composants ; ses captures vont dans le dossier de captures autorisé.

Critères d'acceptation :
- Étant donné le thème FIDJU, quand un texte s'affiche, alors la police est Outfit (graisses 400 à 800), avec le repli existant si un glyphe manque.
- Étant donné FidjuLogo, quand il s'affiche sur fond blanc, jaune ou noir, alors il n'est ni recoloré ni déformé et repose sur la plaque blanche sur fond jaune ou noir.
- Étant donné un composant interactif, quand on mesure sa zone tactile, alors elle fait au moins 48 dp (64 dp en tablette), avec un contraste AA.
- Étant donné une taille de texte à 130 %, quand un composant s'affiche, alors aucun texte n'est tronqué sur une action.

Revues avant fusion : relecture du diff par l'agent mobile ; relecture de l'agent design sur les captures, le logo, la police et la charte ; @codex review par une autre session ; CI Mobile verte.
Dépendance : aucune.

Livrable : une seule pull request, modèle .github/PULL_REQUEST_TEMPLATE.md rempli (issue liée, comment tester, grille cochée, preuves), commits « type(module): message » en français. Ne pas fusionner.
Si une source de vérité se contredit ou si un choix de produit est nécessaire : s'arrêter et l'écrire dans l'issue.
```

Changements après lancement (13 novembre 2026) : ADR 0057, français seul : la vérification des lettres du wolof dans la police (point 1) n'a plus d'objet ; les composants ne portent aucun texte wolof. ADR 0056 : les tailles « tablette » de la charte (64 dp, 72 dp, 96 dp) deviennent celles de l'app chauffeur sur téléphone, valeurs inchangées (ADR 0058, point 1) ; le texte de la mission ne change pas. Aucune réponse n'est publiée dans #281 à ce jour : à poster par le product owner titulaire si la session Codex est encore ouverte.

### Mission 2 — État Riverpod, navigation et choix de langue

- Issue : #282, « [L1-MOB-00b] Socle mobile : Riverpod, navigation et choix de langue ».
- Branche : `lot1/mobile-socle-etat-navigation`
- Revues : agent `mobile`, agent `design` (bascule FR · WO sur l'accueil), `@codex review`.
- Choix technique porté par la mission : `go_router` pour la navigation, retenu par le product owner titulaire le 12 novembre 2026 (ADR 0055, décision 1).

```
@codex Mission d'implémentation (ADR 0050, ADR 0054).

Lire d'abord CLAUDE.md et AGENTS.md à la racine, puis la section « Consignes communes de la vague 2 » de docs/codex/missions.md.

Issue : #282
Branche : lot1/mobile-socle-etat-navigation
Dossiers autorisés : mobile/shared/ (lib, test, pubspec.yaml, pubspec.lock) ; mobile/passager/ et mobile/chauffeur/ (lib, test, l10n, pubspec.yaml, pubspec.lock) ; mobile/README.md ; docs/design/captures/AAAA-MM-JJ-mobile-socle-navigation/
Hors périmètre : écrans métier, client HTTP, file locale, session et jetons, composants de la mission 1 (charte) ; ne pas toucher docs/decisions/, docs/api/, aux workflows ni aux secrets.
Références : docs/decisions/0014-gestion-etat-flutter.md (décision, points 1 à 3 et conséquences « Organisation » et « Formation ») ; docs/design/charte.md (« Bascule de langue FR · WO », section 5) ; mobile/passager/lib/app.dart, mobile/chauffeur/lib/app.dart ; mobile/shared/lib/src/wolof_fallback_localizations.dart.

À faire :
1. Dépendances de l'ADR 0014 (flutter_riverpod, riverpod_annotation, riverpod_generator, riverpod_lint, custom_lint, build_runner), plus go_router et shared_preferences, dans les paquets qui les utilisent ; versions stables compatibles avec Flutter 3.47.7, figées par pubspec.lock ; fichiers générés committés.
2. mobile/shared : localeProvider (@riverpod, fr et wo, langue de l'appareil avec repli sur le français, choix gardé dans shared_preferences) et widget LanguageToggle « FR · WO » conforme à la charte (deux zones de 48 × 48 dp, langue active marquée, libellé accessible), alimenté par un texte et un callback, sans texte en dur.
3. mobile/shared : fabrique de GoRouter commune (liste de gardes RouteGuard à redirection, rafraîchissement par écoute d'un provider) ; aucune garde métier ici, la session vient plus tard.
4. Apps passager et chauffeur : ProviderScope dans main.dart, application en ConsumerWidget avec MaterialApp.router, langue lue dans localeProvider, route « / » vers l'écran d'accueil existant, bascule de langue sur cet écran. Les délégués WolofFallbackLocalizations restent en place.
5. mobile/README.md : convention de l'ADR 0014 (un Notifier ou AsyncNotifier généré par état métier, dépendances techniques en providers simples remplaçables, widgets qui lisent l'état et ne font aucun appel réseau, couches data, domain, ui) avec l'écran d'accueil comme exemple complet.
6. Tests : logique avec ProviderContainer et overrides, sans widget ; widgets avec ProviderScope(overrides) ; bascule de langue persistée et appliquée ; garde de test qui redirige ; les tests existants suivent.

Critères d'acceptation :
- Étant donné l'app lancée sur un appareil en français ou en wolof, quand elle démarre, alors elle s'affiche dans cette langue, avec repli sur le français pour toute autre langue.
- Étant donné la bascule FR · WO, quand l'utilisateur change de langue, alors tous les textes changent sans redémarrage et le choix est conservé au lancement suivant.
- Aucun widget ne fait d'appel réseau ; tout état métier passe par un provider généré.
- flutter analyze et flutter test passent pour mobile/shared, mobile/passager et mobile/chauffeur.

Revues avant fusion : relecture du diff par l'agent mobile ; relecture de l'agent design sur la bascule de langue (captures) ; @codex review par une autre session ; CI Mobile verte.
Dépendance : aucune (les missions 4, 5, 7 à 12 la supposent fusionnée).

Livrable : une seule pull request, modèle .github/PULL_REQUEST_TEMPLATE.md rempli (issue liée, comment tester, grille cochée, preuves), commits « type(module): message » en français. Ne pas fusionner.
Si une source de vérité se contredit ou si un choix de produit est nécessaire : s'arrêter et l'écrire dans l'issue.
```

Changements après lancement (13 novembre 2026) : ADR 0057, français seul : le choix de langue sort de la mission (ni bascule FR · WO, ni préférence enregistrée, ni détection de la langue de l'appareil ; `localeProvider`, s'il est gardé, renvoie `fr`), `app_wo.arb` n'est plus à tenir, la relecture `design` de la bascule n'a plus lieu ; réponse publiée dans l'issue #282 le 12 novembre 2026, 14 h 48. ADR 0056 : l'app chauffeur est en portrait sur un téléphone ; sans effet sur cette mission. Autres réponses publiées dans #282 : périmètre étendu aux trois `analysis_options.yaml` pour `riverpod_lint` (12 novembre, 13 h 05) ; liens profonds désactivés dans l'app chauffeur (12 novembre, 8 h 59).

### Mission 3 — Client HTTP, erreurs, clés d'idempotence et heure de Dakar

- Issue : #283, « [L1-MOB-00c] Socle mobile : client HTTP, erreurs Problem Details et clés d'idempotence ».
- Branche : `lot1/mobile-socle-client-http`
- Revues : agent `mobile`, `@codex review`. Pas de `validation-humaine` : le client n'enregistre ni ne lit aucun jeton, il appelle une interface.
- Appels typés **écrits à la main** d'après le contrat, avec le test de conformité de cette mission : choix du product owner titulaire du 12 novembre 2026, qui remplace sur ce point l'ADR 0014, point 3 (« généré »), ADR 0055, décision 2. Cette mission fournit le transport et les erreurs.

```
@codex Mission d'implémentation (ADR 0050, ADR 0054).

Lire d'abord CLAUDE.md et AGENTS.md à la racine, puis la section « Consignes communes de la vague 2 » de docs/codex/missions.md.

Issue : #283
Branche : lot1/mobile-socle-client-http
Dossiers autorisés : mobile/shared/ (lib/src/api/, lib/src/time/, lib/fidju_shared.dart, test, pubspec.yaml, pubspec.lock, README.md)
Hors périmètre : modèles et appels des opérations métier (missions 7 et suivantes), jetons et session (mission 5), file locale (mission 4), Riverpod, écrans ; ne pas toucher docs/decisions/, docs/api/, aux workflows ni aux secrets.
Références : docs/api/openapi.yaml sans le lire en entier : section « Idempotence » (lignes 112 à 161), section « Erreurs » (162 à 167), schémas Problem et ErrorCode (4976 à 5179), paramètres IdempotencyKeyRequired et Cursor (4730 à 4760), opérations requestOtp (428 à 483) et verifyOtp (484 à 543) pour les cas 429 ; docs/decisions/0014-gestion-etat-flutter.md (point 4) ; docs/decisions/0015-identifiants-et-fuseaux.md (points 4 et dates).

À faire :
1. Dépendances http, uuid (Idempotency-Key en UUID v4, ADR 0015 point 4) et, en développement seulement, yaml.
2. ApiConfig : adresse de base lue par --dart-define=FIDJU_API_BASE_URL, sans valeur de production dans le code (valeur de développement pour l'émulateur Android acceptée et nommée).
3. ApiClient au-dessus d'un http.Client injectable : méthodes get, post, put, patch, delete en JSON ; en-têtes Accept, Content-Type, Accept-Language (fr ou wo) ; Authorization: Bearer fourni par une interface AccessTokenSource (le client ne lit ni ne stocke aucun jeton) ; Idempotency-Key passée par l'appelant, avec IdempotencyKey.generate() ; délais maximaux en paramètres ; en-tête de réponse Idempotent-Replayed exposé.
4. Erreurs : ApiProblem (type, title, status, detail, code, traceId, erreurs par champ, Retry-After en secondes ou en date), tolérant à un code inconnu et à un corps qui n'est pas du Problem Details (repli sur le statut) ; NetworkUnavailable (coupure, délai dépassé). Aucun message d'exception ni journal ne contient le corps de la requête ni l'en-tête Authorization (test).
5. Classement des erreurs pour l'interface (ApiErrorKind) : à corriger par l'utilisateur, à réessayer maintenant, à réessayer après Retry-After, authentification requise, définitive, inconnue. Règles du contrat : 5xx et 429 ne sont jamais mémorisées côté serveur, donc renvoi avec la même clé permis ; 409 IDEMPOTENCY_REQUEST_IN_PROGRESS à réessayer plus tard avec la même clé ; 422 IDEMPOTENCY_KEY_REUSED définitive ; 4xx métier définitif.
6. Descripteur ApiOperation (operationId, méthode, chemin) et test de conformité qui lit docs/api/openapi.yaml avec un analyseur YAML (sans l'afficher) et vérifie que chaque opération déclarée existe au contrat avec la même méthode et le même chemin ; exemples dans le test : getMyProfile et listLandmarks.
7. DakarTime (ADR 0015) : conversion d'un instant UTC vers l'heure de Dakar et formats « HH:mm » et « JJ/MM/AAAA », indépendants du fuseau de l'appareil ; test avec un fuseau d'appareil différent.

Critères d'acceptation :
- Étant donné une réponse Problem Details, quand elle est reçue, alors l'appelant obtient un ApiProblem avec son code métier, son statut, son Retry-After et ses erreurs de champ ; un code inconnu ou un corps non JSON donne une erreur classée par statut.
- Étant donné une coupure réseau ou un délai dépassé, quand l'appel échoue, alors l'appelant reçoit NetworkUnavailable et peut renvoyer avec la même Idempotency-Key.
- Étant donné une requête de modification, quand elle est renvoyée, alors la clé d'origine est conservée ; la clé est un UUID v4.
- Aucun jeton, mot de passe, code ni corps de requête dans un journal ou un message d'erreur.
- Le test de conformité échoue si une opération déclarée est absente du contrat.

Revues avant fusion : relecture du diff par l'agent mobile ; @codex review par une autre session ; CI Mobile verte.
Dépendance : aucune.

Livrable : une seule pull request, modèle .github/PULL_REQUEST_TEMPLATE.md rempli (issue liée, comment tester, grille cochée, preuves), commits « type(module): message » en français. Ne pas fusionner.
Si une source de vérité se contredit ou si un choix de produit est nécessaire : s'arrêter et l'écrire dans l'issue.
```

Changements après lancement (13 novembre 2026) : ADR 0057, français seul : l'en-tête `Accept-Language` vaut `fr` (point 3), la valeur `wo` du contrat est réservée et n'est jamais envoyée par les apps ; le paramètre de langue du client peut rester, avec `fr` pour seule valeur utilisée. ADR 0056 : sans effet. Réponse publiée dans #283 (12 novembre, 13 h 05) : `timezone` et `intl` ajoutés aux dépendances d'exécution de `mobile/shared/` pour `DakarTime` (ADR 0015, point 7) ; le formatage se fait en `fr`. Aucune réponse n'est publiée dans #283 pour l'ADR 0057 à ce jour : à poster par le product owner titulaire si la session Codex est encore ouverte.

### Mission 4 — File locale hors ligne et renvoi (drift) — `validation-humaine`

- Issue : #284, « [L1-MOB-00d] Socle mobile : file locale des actions, renvoi avec Idempotency-Key ».
- Branche : `lot1/mobile-socle-file-locale`
- Revues : les cinq de l'ADR 0054 (agent `mobile`, `conformite`, `@codex review`, CI). Pas d'écran : pas de `design`.
- Alignement du 13 novembre 2026 : aucun changement de fond (ADR 0056 à 0061). « Tablette » désigne le téléphone du tricycle ; le texte de la mission garde ce nom technique.
- Hors de la mission, à écrire ensuite : la mise à l'écart des actions d'une session de chauffeur expirée (ADR 0014, arbitrage 3) et son signalement au gestionnaire (route à ajouter au contrat par l'architecte).

```
@codex Mission d'implémentation (ADR 0050, ADR 0054).

Lire d'abord CLAUDE.md et AGENTS.md à la racine, puis la section « Consignes communes de la vague 2 » de docs/codex/missions.md.
Cette mission porte le label validation-humaine (données personnelles conservées sur l'appareil) : l'ADR 0054 l'autorise ; la consigne d'AGENTS.md qui demande de s'arrêter sur une story sensible ne s'applique pas à elle. Les revues obligatoires sont rappelées plus bas.

Issue : #284
Branche : lot1/mobile-socle-file-locale
Dossiers autorisés : mobile/shared/ (lib/src/outbox/, lib/fidju_shared.dart, test, pubspec.yaml, pubspec.lock, README.md)
Hors périmètre : choix du moteur SQLite natif et chiffrement de la base (mission 6), session et jetons (mission 5), mise à l'écart des actions d'une session expirée, écrans, dossiers android/ et ios/ ; ne pas toucher docs/decisions/, docs/api/, aux workflows ni aux secrets.
Références : docs/decisions/0014-gestion-etat-flutter.md (point 4 « File locale et renvoi », point 7 « Données conservées sur l'appareil », arbitrage 1, conséquence « Tests » : cas obligatoires de la file et des données conservées) ; docs/api/openapi.yaml section « Idempotence » (lignes 112 à 161) ; mobile/shared/lib/src/api/ (mission 3 : ApiClient, ApiProblem, ApiErrorKind, IdempotencyKey) ; mobile/README.md (convention Riverpod, mission 2).

À faire :
1. Dépendances drift, drift_dev (génération, fichiers committés), connectivity_plus ; pas de moteur SQLite natif dans mobile/shared (les apps le fournissent, mission 6) ; les tests utilisent une base en mémoire.
2. Base OutboxDatabase(QueryExecutor), table des actions : clé d'idempotence (UUID v4), identifiant de l'utilisateur qui l'a créée, méthode, chemin, corps JSON, heure de création (UTC), occurredAt, nombre d'essais, dernier code d'erreur. Jamais d'en-tête Authorization, de jeton, de mot de passe ni de code SMS dans la base (test qui lit les colonnes).
3. OutboxRepository.enqueue : enregistre l'action avec sa clé AVANT l'envoi, tente l'envoi aussitôt et rend Sent(réponse), Rejected(problème définitif) ou Queued. Refus d'enregistrer toute route d'authentification (chemins sous /api/v1/auth/ et opérations requestOtp, verifyOtp) : exception et test.
4. OutboxProcessor : envoi dans l'ordre de création, par utilisateur, une action à la fois (une action en attente retient les suivantes) ; réponse 2xx ou 4xx définitive (y compris 422) : action supprimée aussitôt et résultat publié sur un flux ; 5xx, 429 (après Retry-After), 409 IDEMPOTENCY_REQUEST_IN_PROGRESS, coupure : action conservée et renvoyée avec la même clé, avec attente croissante (paramètres, sans valeur de production en dur) ; 401 : pause jusqu'à un nouveau jeton. Un Idempotent-Replayed n'est pas une erreur.
5. Âge maximal : 72 heures (ADR 0014, arbitrage 1), paramètre ; une action plus ancienne est purgée sans envoi, au démarrage et à chaque cycle.
6. Lien à l'utilisateur : une action n'est envoyée que sous le jeton de son auteur (interface CurrentUserSource). Deux événements distincts (ADR 0014, point 4, « Lien à l'utilisateur », et arbitrage 3) : déconnexion volontaire ou connexion d'un autre compte (OutboxRepository.onUserChanged) : la file du compte précédent est purgée avant toute nouvelle action ; expiration de session (OutboxRepository.onSessionExpired, renouvellement refusé) : aucune purge, les actions de ce compte sont marquées « isolées », restent en base sans être envoyées ni affichées, y compris si un autre compte se connecte entre-temps (onUserChanged ne purge jamais des actions isolées), sont renvoyées sous le nouveau jeton de leur auteur s'il se reconnecte, et ne sont purgées qu'à l'échéance des 72 heures (point 5). Le signalement au gestionnaire reste hors de cette mission.
7. NetworkStatus (interface, implémentation connectivity_plus) pour relancer au retour du réseau ; OutboxState (AsyncNotifier Riverpod) qui expose le nombre d'actions en attente et refusées pour le bandeau hors ligne.
8. Tests (cas obligatoires ADR 0014) : renvoi après coupure avec la même clé ; réponse Idempotent-Replayed ; 409 IDEMPOTENCY_REQUEST_IN_PROGRESS ; 422 IDEMPOTENCY_KEY_REUSED ; action purgée après sa réponse définitive ; action de plus de 72 heures purgée sans renvoi ; file purgée au changement d'utilisateur ; file conservée à l'expiration de session (deux encaissements en file, renouvellement refusé) puis envoyée à la reconnexion du même chauffeur ; connexion d'un autre chauffeur entre-temps : actions isolées conservées, jamais envoyées sous son jeton ni affichées, puis envoyées au retour de leur auteur ; actions isolées purgées à 72 heures ; aucune action renvoyée sous le jeton d'un autre compte ; ordre conservé (une fermeture mise en file derrière des encaissements) ; routes d'authentification jamais enregistrées, y compris en cas de coupure.

Critères d'acceptation :
- Étant donné une action enregistrée pendant une coupure, quand le réseau revient, alors elle est renvoyée avec sa Idempotency-Key d'origine, dans l'ordre, et supprimée à sa réponse définitive.
- Étant donné requestOtp ou verifyOtp, quand l'appelant tente de les mettre en file, alors l'enregistrement est refusé ; rien n'est écrit en base.
- Étant donné une action de plus de 72 heures, quand la file se traite, alors elle n'est pas envoyée et elle est purgée.
- Étant donné un changement d'utilisateur, quand il a lieu, alors aucune action de l'ancien compte n'est envoyée sous le jeton du nouveau.
- Aucun corps de requête, jeton ni numéro dans les journaux.

Revues avant fusion : relecture complète du diff par l'agent mobile ; avis de l'agent conformite sur le dernier état et corrections demandées faites ; @codex review par une autre session ; CI Mobile verte.
Dépendance : missions 2 et 3 fusionnées.

Livrable : une seule pull request, modèle .github/PULL_REQUEST_TEMPLATE.md rempli (issue liée, comment tester, grille cochée, preuves), commits « type(module): message » en français. Ne pas fusionner.
Si une source de vérité se contredit ou si un choix de produit est nécessaire : s'arrêter et l'écrire dans l'issue.
```

### Mission 5 — Session et jetons — `validation-humaine`

- Issue : #285, « [L1-MOB-00e] Socle mobile : session, stockage des jetons et renouvellement ».
- Branche : `lot1/mobile-socle-session-jetons`
- Revues : les cinq de l'ADR 0054 (sans `design`).
- Alignement du 13 novembre 2026 (ADR 0061, point 3) : la `SessionGuard` n'est qu'un outil que chaque app applique aux routes qu'elle déclare protégées ; l'app passager n'en déclare aucune avant « Commander » (destination et prix sans compte). L'app chauffeur protège toutes ses routes sauf « /connexion ». Rien d'autre ne change (ADR 0056 à 0060).

```
@codex Mission d'implémentation (ADR 0050, ADR 0054).

Lire d'abord CLAUDE.md et AGENTS.md à la racine, puis la section « Consignes communes de la vague 2 » de docs/codex/missions.md.
Cette mission porte le label validation-humaine (authentification) : l'ADR 0054 l'autorise ; la consigne d'AGENTS.md qui demande de s'arrêter sur une story sensible ne s'applique pas à elle. Les revues obligatoires sont rappelées plus bas.

Issue : #285
Branche : lot1/mobile-socle-session-jetons
Dossiers autorisés : mobile/shared/ (lib/src/session/, lib/fidju_shared.dart, test, pubspec.yaml, pubspec.lock, README.md)
Hors périmètre : connexion du passager (mission 7) et du chauffeur (mission 9), obtention des jetons (code SMS, flux Keycloak), identité TABLET et clé de la tablette (ADR 0040), file locale, écrans, dossiers android/ et ios/ ; ne pas toucher docs/decisions/, docs/api/, aux workflows ni aux secrets.
Références : docs/decisions/0014-gestion-etat-flutter.md (point 4 : « Jetons », « Authentification hors file », « Déconnexion du chauffeur » ; point 7 ; conséquence « Tests », cas obligatoires de l'authentification) ; docs/api/openapi.yaml : tag account, étape 3 du flux de connexion (lignes 185 à 200 environ), schéma TokenResponse (5331 à 5358), opération getMyProfile (544 à 565) ; infra/keycloak/realm-fidju.json, clients fidju-passenger-app et fidju-driver-app (lignes 86 à 150) ; mobile/shared/lib/src/api/ (mission 3 : AccessTokenSource, ApiProblem) ; mobile/shared/lib/src/ (garde RouteGuard, mission 2).

À faire :
1. Dépendance flutter_secure_storage (Android Keystore, trousseau iOS). Aucune autre.
2. TokenStore (interface) et SecureTokenStore : jeton d'accès, jeton de renouvellement, heures d'expiration, identifiant de l'utilisateur (revendication sub du jeton, décodée sans vérification de signature). Jamais dans drift, dans shared_preferences ni dans un fichier (test avec faux stockage sécurisé et contrôle qu'aucune autre écriture n'a lieu).
3. SessionController (AsyncNotifier) : états déconnecté et connecté (identifiant de l'utilisateur, expiration) ; signIn(jetons) appelé par les missions 7 et 9 ; signOut() qui efface les jetons d'abord, puis appelle la fin de session de Keycloak sans la mettre en file, puis prévient les écouteurs d'un changement d'utilisateur (interface UserScopeListener.onUserChanged, que la file de la mission 4 implémentera : purge) ; état « session expirée », distinct de la déconnexion volontaire : jetons effacés, écouteurs prévenus par UserScopeListener.onSessionExpired (la file garde ses actions, mission 4, point 6), reconnexion demandée ; à la connexion, si l'utilisateur diffère du dernier connu, onUserChanged est appelé avant signIn (la file y purge les actions ordinaires du compte précédent, jamais ses actions isolées) ; au démarrage, relit le stockage.
4. Renouvellement derrière une interface injectable TokenRefresher (refresh(jeton de renouvellement) rend de nouveaux jetons ou un échec définitif), choisie par chaque app. Implémentation fournie : PublicClientTokenRefresher pour l'app passager (POST sur le point de jeton, grant_type=refresh_token, client public identifié par un paramètre ; adresse de l'émetteur lue par --dart-define=FIDJU_KEYCLOAK_ISSUER, aucune valeur de production). L'app chauffeur n'en reçoit aucune ici : son renouvellement passe par le client confidentiel de la tablette et une assertion signée (ADR 0040), adaptateur différé ; SessionController ne dépend d'aucun client précis. Renouvellement une fois, un seul à la fois, un délai avant l'expiration paramétrable ; échec définitif (invalid_grant) : état « session expirée » (point 3), pas une déconnexion volontaire. Les jetons de renouvellement tournent : le nouveau remplace l'ancien.
5. SessionAccessTokenSource (implémente AccessTokenSource) et enveloppe de renvoi sur 401 UNAUTHENTICATED : un renouvellement puis un seul nouvel essai.
6. SessionGuard (RouteGuard de la mission 2) : sans session, redirige vers la route « /connexion » (nom de route en paramètre ; la route elle-même est créée par les missions 7 et 9). La garde est appliquée seulement aux routes que l'app lui désigne : elle n'est jamais installée sur toutes les routes d'une app (ADR 0061, point 3 : l'app passager montre destination et prix sans compte). Test : une route non désignée reste accessible sans session.
7. Tests (ADR 0014) : jetons absents de drift, de shared_preferences et des journaux ; signOut efface avant d'appeler Keycloak ; renouvellement unique malgré des appels simultanés ; échec du renouvellement : session expirée, jetons effacés, onSessionExpired appelé et onUserChanged non appelé ; reconnexion d'un autre compte après une expiration : onUserChanged appelé, actions isolées non purgées (avec un faux de la file) ; SessionController testé avec un faux TokenRefresher, sans client précis ; une seule relance après 401 ; garde de session ; aucun message d'exception ne contient un jeton.

Critères d'acceptation :
- Étant donné des jetons valides, quand l'app redémarre, alors la session est rétablie depuis le stockage sécurisé.
- Étant donné un jeton d'accès proche de l'expiration, quand une requête part, alors il est renouvelé une seule fois, même avec plusieurs requêtes simultanées.
- Étant donné un renouvellement refusé, quand il échoue, alors la session passe à l'état expiré, ses jetons sont effacés et la reconnexion est demandée, sans purge des actions en file (ADR 0014, arbitrage 3).
- Étant donné une déconnexion, quand elle a lieu, alors les jetons sont effacés de l'appareil avant tout appel réseau ; l'appel de fin de session n'est pas mis en file.
- Aucun jeton dans la base locale, les préférences, les journaux ni les messages d'erreur.

Revues avant fusion : relecture complète du diff par l'agent mobile ; avis de l'agent conformite sur le dernier état et corrections demandées faites ; @codex review par une autre session ; CI Mobile verte.
Dépendance : missions 2 et 3 fusionnées.

Livrable : une seule pull request, modèle .github/PULL_REQUEST_TEMPLATE.md rempli (issue liée, comment tester, grille cochée, preuves), commits « type(module): message » en français. Ne pas fusionner.
Si une source de vérité se contredit ou si un choix de produit est nécessaire : s'arrêter et l'écrire dans l'issue.
```

### Mission 6 — Base locale chiffrée de la tablette et exclusion des sauvegardes — `validation-humaine`

- Issue : #286, « [L1-MOB-00f] Socle mobile : base locale des apps, chiffrement SQLCipher de la tablette, exclusion des sauvegardes ».
- Branche : `lot1/mobile-base-locale-chiffree`
- Revues : les cinq de l'ADR 0054 (sans `design`).
- Alignement du 13 novembre 2026 : aucun changement de fond (ADR 0056 à 0061). Le titre garde « tablette », nom technique (le téléphone Android du tricycle, ADR 0056) ; SQLCipher et le Keystore valent pour ce téléphone.

```
@codex Mission d'implémentation (ADR 0050, ADR 0054).

Lire d'abord CLAUDE.md et AGENTS.md à la racine, puis la section « Consignes communes de la vague 2 » de docs/codex/missions.md.
Cette mission porte le label validation-humaine (données personnelles et positions conservées sur l'appareil) : l'ADR 0054 l'autorise ; la consigne d'AGENTS.md qui demande de s'arrêter sur une story sensible ne s'applique pas à elle. Les revues obligatoires sont rappelées plus bas.

Issue : #286
Branche : lot1/mobile-base-locale-chiffree
Dossiers autorisés : mobile/passager/ (pubspec.yaml, pubspec.lock, lib/data/local/, test, android/, ios/) ; mobile/chauffeur/ (pubspec.yaml, pubspec.lock, lib/data/local/, test, android/) ; mobile/scripts/ (appliquer-reglages-plateforme.sh, verifier-dossiers-plateforme.sh) ; mobile/README.md
Hors périmètre : la file et son moteur (mission 4, mobile/shared), session et jetons, écrans, positions (mission 12) ; ne pas toucher docs/decisions/, docs/api/, aux workflows ni aux secrets.
Références : docs/decisions/0014-gestion-etat-flutter.md (point 7 « Sauvegardes » et « Chiffrement de la base », arbitrage 2, conséquences « Paquets » et « Tests » : contrôle de configuration) ; mobile/README.md (section « Dossiers de plateforme ») ; mobile/scripts/appliquer-reglages-plateforme.sh ; mobile/shared/lib/src/outbox/ (mission 4 : OutboxDatabase(QueryExecutor)).

À faire :
1. App chauffeur : sqlcipher_flutter_libs à la place de sqlite3_flutter_libs ; clé de 32 octets tirée d'un générateur cryptographique au premier lancement, conservée dans flutter_secure_storage (jamais dans le dépôt, la base, les préférences ni les journaux) ; ouverture de la base chiffrée dans le dossier de support de l'app ; provider Riverpod qui fournit OutboxDatabase.
2. App passager : sqlite3_flutter_libs, base non chiffrée (arbitrage 2 de l'ADR 0014), même provider.
3. Exclusion des sauvegardes : Android (les deux apps) : règles dataExtractionRules (Android 12 et plus) et fullBackupContent (versions antérieures) qui excluent le dossier de la base ; iOS (passager) : attribut isExcludedFromBackup posé sur le fichier de base. Tout est reproduit par mobile/scripts/appliquer-reglages-plateforme.sh et vérifié par la CI « contenu conforme ».
4. Tests : la base du chauffeur ne s'ouvre pas sans la bonne clé ; la clé n'est écrite ni dans la base, ni dans les préférences, ni dans les journaux ; contrôle de configuration (le manifeste Android contient les deux règles et elles visent la base ; l'exclusion iCloud est posée sur le fichier) ; un test de lecture/écriture de la file sur la base chiffrée.

Critères d'acceptation :
- Étant donné la tablette, quand la base est ouverte sans la clé du Keystore, alors son contenu est illisible.
- Étant donné une sauvegarde Android ou iCloud, quand elle est faite, alors la base locale n'y figure pas (règles présentes, test de configuration).
- La clé de chiffrement n'apparaît dans aucun fichier du dépôt, de la base ni des journaux.
- mobile/scripts/verifier-dossiers-plateforme.sh réussit pour les deux apps.

Revues avant fusion : relecture complète du diff par l'agent mobile ; avis de l'agent conformite sur le dernier état et corrections demandées faites ; @codex review par une autre session ; CI Mobile verte (dont « contenu conforme »).
Dépendance : mission 4 fusionnée.

Livrable : une seule pull request, modèle .github/PULL_REQUEST_TEMPLATE.md rempli (issue liée, comment tester, grille cochée, preuves), commits « type(module): message » en français. Ne pas fusionner.
Si une source de vérité se contredit ou si un choix de produit est nécessaire : s'arrêter et l'écrire dans l'issue.
```

### Mission 7 — Connexion du passager par numéro et code SMS — `validation-humaine`

- Issue existante : #90 (L1-ACC-01), partie 4 « Mobile : écrans de saisie du numéro et du code (`fr`, `wo`), hors file locale » ; le `wo` de l'intitulé est retiré (ADR 0057) : français seul.
- Branche : `lot1/account-connexion-passager`
- Revues : les cinq de l'ADR 0054, dont `design` (aucun écran de connexion du passager n'existe au prototype : la mission suit la charte, la relecture `design` fait foi).
- Ce que la mission ne prouve pas : la connexion de bout en bout en recette (routes du cœur, jetons Keycloak du passager, fournisseur SMS, D5). Elle est testée sur un faux client d'API.
- Appels typés écrits à la main (choix du 12 novembre 2026, mission 3). Décision du 13 novembre 2026 (ADR 0061, point 3) : la connexion est demandée au moment de commander, après le prix. La mission livre les deux écrans de connexion et la route « /connexion » ; la reprise de la commande après la connexion appartient à la mission de commande (vague 3). Texte du SMS : hors mission (expéditeur « FIDJU », sans préfixe, ADR 0061, point 2).

```
@codex Mission d'implémentation (ADR 0050, ADR 0054).

Lire d'abord CLAUDE.md et AGENTS.md à la racine, puis la section « Consignes communes de la vague 2 » de docs/codex/missions.md.
Cette mission porte le label validation-humaine (authentification) : l'ADR 0054 l'autorise ; la consigne d'AGENTS.md qui demande de s'arrêter sur une story sensible ne s'applique pas à elle. Les revues obligatoires sont rappelées plus bas.

Issue : #90 (L1-ACC-01, partie 4)
Branche : lot1/account-connexion-passager
Dossiers autorisés : mobile/passager/ (lib/features/auth/, lib/app.dart, lib/l10n/, test, pubspec.yaml, pubspec.lock) ; mobile/shared/ seulement pour un correctif de composant, en commit séparé ; docs/design/captures/AAAA-MM-JJ-mobile-connexion-passager/
Hors périmètre : routes du cœur, mécanisme Keycloak d'émission des jetons, fournisseur SMS, texte du SMS, création du nom du passager (updateMyProfile), écrans de commande ; ne pas toucher docs/decisions/, docs/api/, aux workflows ni aux secrets.
Références : docs/api/openapi.yaml sans le lire en entier : requestOtp (428 à 483), verifyOtp (484 à 543), schémas OtpRequestCreate, OtpRequestCreated, OtpVerification, TokenResponse (5294 à 5358), PhoneNumber (5254) ; docs/decisions/0014-gestion-etat-flutter.md (point 4 « Authentification hors file », conséquence « Tests ») ; docs/decisions/0031-parametres-du-code-sms.md ; docs/backlog/lot-1.md, L1-ACC-01 (critères et précisions du 8 et du 11 novembre) ; docs/design/charte.md (sections 5 « Champs » et « Boutons », 8 « États », 9) ; docs/design/prototype/js/i18n.js (bloc `fr`, clés `p.*` et `commun.*` pour le ton ; aucun écran de connexion du passager n'existe au prototype, issue #289 réduite à ces écrans) ; mobile/shared (missions 1 à 5).

À faire :
1. PassengerAuthApi (requestOtp, verifyOtp) sur ApiClient, avec des ApiOperation vérifiées par le test de conformité de la mission 3. requestOtp porte une Idempotency-Key gardée en mémoire le temps des renvois de la même tentative ; verifyOtp n'en porte pas. Ni l'un ni l'autre ne passe par la file locale.
2. LoginController (AsyncNotifier) : numéro (saisie tolérante aux espaces, normalisée en +221 suivi de 9 chiffres, motif du contrat), demande du code, saisie du code (4 à 8 chiffres : ne pas fixer la longueur), vérification, succès : jetons remis à SessionController.signIn puis route d'accueil. Champ language de requestOtp : toujours « fr » (ADR 0057 : la valeur « wo » du contrat est réservée, l'app ne l'envoie jamais).
3. Deux écrans au plus : « Votre numéro » (logo sans slogan, champ avec préfixe +221, bouton principal « Recevoir le code ») et « Votre code » (rappel du numéro masqué sauf les deux derniers chiffres, champ du code, bouton « Se connecter », lien « Renvoyer le code » actif à l'heure resendAvailableAt avec décompte, lien « Changer de numéro »). Aucune bascule de langue. Zones tactiles et tailles de la charte.
4. Messages d'erreur en clair (jamais le code technique) : numéro invalide (contrôle local puis 422) ; OTP_INVALID (code effacé, saisie de nouveau) ; OTP_EXPIRED (proposer de redemander un code) ; OTP_LOCKED, RATE_LIMITED, OTP_RESEND_TOO_SOON avec le temps restant tiré de Retry-After ; ACCOUNT_DISABLED ; fournisseur ou serveur en erreur (5xx) : message qui ne dit pas si le numéro existe, bouton pour redemander, la demande n'est jamais perdue en silence ; sans réseau : message « la connexion demande le réseau », rien en file, bandeau hors ligne.
5. Route « /connexion » et SessionGuard (missions 2 et 5) : la route ne redirige pas toutes les autres vers la connexion (ADR 0061, point 3 : la connexion est demandée au moment de commander). Le garde est un outil que la commande appelle quand le passager touche « Commander » ; les écrans sans compte (destination, prix) restent accessibles. Le retour après la connexion se fait vers la route d'origine.
6. Textes dans app_fr.arb seul (consigne 4) ; captures des états : numéro, code, code incorrect, bloqué, fournisseur en erreur, sans réseau.
7. Tests : un test par code d'erreur ci-dessus ; renvoi avec la même clé pendant une tentative ; verifyOtp jamais en file ; numéro et code absents des journaux (capturer debugPrint et les exceptions), de drift et de shared_preferences ; succès : SessionController.signIn appelé et route d'accueil.

Critères d'acceptation :
- Étant donné un numéro sénégalais valide, quand je le saisis, alors la demande de code part et l'écran du code s'affiche avec le délai de renvoi.
- Étant donné un code correct, quand je le saisis, alors je suis connecté, mes jetons sont dans le stockage sécurisé et l'accueil s'affiche.
- Étant donné trop d'essais erronés (OTP_LOCKED), quand je saisis un code, alors la saisie est bloquée et le temps restant s'affiche.
- Étant donné un fournisseur sans réponse ou en erreur, quand je demande un code, alors un message en français s'affiche, il ne dit pas si le numéro existe, et je peux redemander selon les plafonds de l'ADR 0031.
- Les codes ne figurent jamais dans les journaux.

Revues avant fusion : relecture complète du diff par l'agent mobile ; avis de l'agent conformite sur le dernier état et corrections demandées faites ; relecture de l'agent design sur les captures ; @codex review par une autre session ; CI Mobile verte.
Dépendance : missions 1, 2, 3 et 5 fusionnées.

Livrable : une seule pull request, modèle .github/PULL_REQUEST_TEMPLATE.md rempli (issue liée, comment tester, grille cochée, preuves), commits « type(module): message » en français. Ne pas fusionner.
Si une source de vérité se contredit ou si un choix de produit est nécessaire : s'arrêter et l'écrire dans l'issue.
```

### Mission 8 — Destination par repères (commande, partie 1)

- Issue : #287, « [L1-RID-01] Commande depuis l'app passager ».
- Branche : `lot1/ride-destination-reperes`
- Décisions déjà reprises : épingle hors zone refusée (ADR 0061, point 4, hors mission) ; destination et prix sans compte (ADR 0061, point 3, point 5 ci-dessous).
- Revues : agent `mobile`, agent `design` (écran), `@codex review`. Pas de `validation-humaine` (backlog : « Validation humaine : non »).
- Hors mission, à écrire ensuite : carte et position de départ, épingle (décision du 13 novembre 2026, ADR 0061, point 4 : épingle hors zone refusée avant l'envoi), écran prix et paiement, commande (`createPassengerRide` absente du cœur).

```
@codex Mission d'implémentation (ADR 0050, ADR 0054).

Lire d'abord CLAUDE.md et AGENTS.md à la racine, puis la section « Consignes communes de la vague 2 » de docs/codex/missions.md.

Issue : #287
Branche : lot1/ride-destination-reperes
Dossiers autorisés : mobile/passager/ (lib/features/ride/destination/, lib/app.dart pour la route, lib/l10n/, test, pubspec.yaml, pubspec.lock) ; docs/design/captures/AAAA-MM-JJ-mobile-destination-reperes/
Hors périmètre : carte, position de départ, épingle sur la carte, estimation du prix, commande, paiement, suivi ; appel à searchPlaces (le géocodeur n'existe pas au lot 1, décision D6) ; ne pas toucher docs/decisions/, docs/api/, aux workflows ni aux secrets.
Références : docs/backlog/lot-1.md, L1-RID-01 (critères, décision D6 du 8 novembre) ; docs/api/openapi.yaml sans le lire en entier : listLandmarks (3122 à 3144), schémas Landmark et LandmarkPage (7397 à 7425), paramètres Cursor et Limit (4748 à 4770) ; backend/src/main/java/sn/fidju/ride/LandmarkController.java ; docs/design/charte.md (sections 1, 5, 8, 9) ; docs/design/prototype/js/i18n.js (bloc `fr`, clés p.accueil.titre, p.accueil.champ, p.hl.recherche ; le champ du prototype dit « Quartier, repère, adresse » : la mission garde « Quartier ou repère », faute d'adresse postale au lot 1, décision D6) ; docs/conception/maquettes.md (écran 1) ; docs/design/prototype/js/ecrans-passager.js (écrans p_accueil et p_recherche_dest) ; mobile/shared (missions 1, 2, 3, 5).

À faire :
1. LandmarkApi.listLandmarks (pagination par curseur jusqu'au bout) sur ApiClient ; ApiOperation vérifiée par le test de conformité.
2. LandmarkCache : copie locale de la liste (fichier JSON dans le dossier de support de l'app, sans donnée personnelle), relue au lancement et au plus une fois par jour (paramètre) ; en cas d'échec réseau, la copie reste utilisable sans erreur bloquante.
3. Recherche locale sur la copie : sans accent ni majuscule (ë, ñ, é, à, ó tolérés), sur le nom et le quartier ; les noms qui commencent par la saisie d'abord ; à partir de 2 lettres ; seulement des repères de la liste validée, avec un pictogramme générique de repère (le contrat n'a pas de catégorie), sans adresse postale ni service tiers.
4. Écran « Où allez-vous ? » : champ de recherche (« Quartier ou repère »), liste de tous les repères par ordre alphabétique quand le champ est vide, résultats sinon, message « Aucun repère ne correspond. » sans correspondance (pas de bouton mort : l'épingle viendra avec la carte), bandeau « Hors connexion. Seuls les repères enregistrés sont proposés. » sans réseau, état de chargement et état d'erreur de la première récupération (aucune copie, aucun réseau). Le choix d'un repère renvoie un DestinationSelection (id, nom, point) lu par un provider, pour l'écran suivant.
5. Route de l'écran dans l'app, accessible sans session : la destination et le prix se voient sans compte, la connexion n'est demandée qu'à « Commander » (ADR 0061, point 3) ; textes dans app_fr.arb seul (consigne 4) ; captures : liste, recherche avec résultats, sans correspondance, hors ligne avec copie, première récupération impossible.
6. Tests : normalisation et tri, seuil de 2 lettres, pagination, copie utilisée hors ligne, aucune requête vers searchPlaces (test qui échoue si l'opération est appelée), zones tactiles de 48 dp, 130 % de taille de texte.

Critères d'acceptation :
- Étant donné une saisie dans la recherche, quand le passager tape quelques lettres, alors l'app propose seulement des repères de la liste validée, avec pictogramme, sans adresse postale ni service tiers de recherche.
- Étant donné une app sans réseau, quand le passager choisit un repère déjà chargé, alors la liste en cache reste utilisable.
- Étant donné aucune correspondance, quand la recherche ne trouve rien, alors un message le dit en français, sans appel à un service de recherche.
- Le choix d'un repère rend le repère et son point pour l'écran suivant.

Revues avant fusion : relecture du diff par l'agent mobile ; relecture de l'agent design sur les captures et la charte ; @codex review par une autre session ; CI Mobile verte.
Dépendance : missions 1, 2, 3 et 5 fusionnées, et `listLandmarks` accessible sans compte : nouvelle version du contrat (issue #323, architecte) puis ouverture côté cœur (`LandmarkController`, `SecurityConfiguration`, agent `backend`). Avant cela, la mission n'est pas lancée. Test obligatoire : premier lancement sans jeton ni copie locale, la liste se charge.

Livrable : une seule pull request, modèle .github/PULL_REQUEST_TEMPLATE.md rempli (issue liée, comment tester, grille cochée, preuves), commits « type(module): message » en français. Ne pas fusionner.
Si une source de vérité se contredit ou si un choix de produit est nécessaire : s'arrêter et l'écrire dans l'issue.
```

### Mission 9 — Connexion du chauffeur sur le téléphone du tricycle — `validation-humaine`

- Issue existante : #83 (L1-ACC-02), partie tablette.
- Branche : `lot1/account-connexion-chauffeur`
- Revues : les cinq de l'ADR 0054, dont `design`.
- Décisions applicables : ADR 0055, décision 3 (mécanisme B, choisi par le product owner titulaire le 12 novembre 2026) : la page de connexion de Keycloak, au thème FIDJU, s'affiche dans une **vue web intégrée** à l'écran de connexion ; la partie haute (marque, heure, tricycle, rappels), le message « sans réseau » et le rappel de déconnexion sont natifs ; aucun navigateur dans le kiosque. L'ADR 0055 remplace la puce « Mode kiosque » de l'ADR 0040 ; le reste de l'ADR 0040 et l'ADR 0010 s'appliquent. Modifiée le 12 novembre 2026 : ADR 0056 (téléphone en portrait de 360 × 800 dp, une colonne à la place des deux panneaux) ; ADR 0057 (français seul : plus de bascule FR · WO, plus de `ui_locales`, plus de langue `wo` au royaume) ; ADR 0058 (tailles 64 / 72 / 96 dp, premier champ « Matricule », « téléphone » dans les textes) ; ADR 0059 (bouton « Afficher » du mot de passe gardé, rappel « Hors service » complet).
- Où vit le bouton « Afficher » (ADR 0059, point 1) : dans le thème Keycloak (issue #294, agents `devops` et `design`), pas dans l'app. La saisie du matricule et du mot de passe reste dans la page de Keycloak (ADR 0055) ; la bascule masqué / affiché, le retour automatique au masquage (5 secondes au plus, sortie du champ, envoi) et sa désactivation dans l'état « trop d'essais » sont faits par la page elle-même. L'app ne lit ni ne modifie le champ du mot de passe. Cette mission ne code pas le bouton ; elle garantit seulement qu'elle n'empêche pas la page de le faire (JavaScript de la page autorisé, aucune interface JavaScript de l'app) et protège l'écran contre les captures (FLAG_SECURE).
- Ce que la mission ne fait pas, et laisse à d'autres : l'assertion JWT signée par la clé de l'Android Keystore et le client confidentiel de chaque tablette (ADR 0040, à confier plus tard), placés derrière une interface avec un faux dans `test/` ; le thème Keycloak lui-même (agents `devops` et `design`) ; la configuration de la MDM ; le contrôle statique en CI de la règle 4 a (agent `devops`, `mobile.yml`), dont la mission écrit seulement le test ; le verrouillage et le déverrouillage (ADR 0021), dont la mission ne fournit que le contrôle de `sub`.

```
@codex Mission d'implémentation (ADR 0050, ADR 0054, ADR 0055, ADR 0056 à 0059).

Lire d'abord CLAUDE.md et AGENTS.md à la racine, puis la section « Consignes communes de la vague 2 » de docs/codex/missions.md.
Cette mission porte le label validation-humaine (authentification) : l'ADR 0054 l'autorise ; la consigne d'AGENTS.md qui demande de s'arrêter sur une story sensible ne s'applique pas à elle. Les revues obligatoires sont rappelées plus bas.

Issue : #83 (L1-ACC-02, partie tablette)
Branche : lot1/account-connexion-chauffeur
Dossiers autorisés : mobile/chauffeur/ (lib/features/auth/, lib/app.dart, lib/l10n/, test, pubspec.yaml, pubspec.lock, et android/ seulement pour l'orientation portrait et FLAG_SECURE) ; mobile/scripts/appliquer-reglages-plateforme.sh ; docs/design/captures/AAAA-MM-JJ-mobile-connexion-chauffeur/
Hors périmètre : assertion JWT signée par la clé du Keystore et client confidentiel par tablette (ADR 0040) ; thème Keycloak, dont le bouton « Afficher » et le libellé « Matricule » de la page ; configuration MDM ; contrôle statique en CI (workflows) ; écran d'enrôlement ; mode kiosque ; verrouillage après 30 minutes d'inactivité et écran de déverrouillage (ADR 0021) ; prise et fin de service ; ne pas toucher docs/decisions/, docs/api/, aux migrations, aux workflows, à infra/ ni aux secrets.
Références : docs/decisions/0055-arbitrages-mobiles-du-12-novembre.md, décision 3 (écran, flux, règles 4 a à 4 j, tests du point 6, exigences maintenues), avec les modifications des ADR 0056 (portrait), 0057 (français seul), 0058 et 0059 (sections Décision et Conséquences) ; docs/decisions/0040-identite-de-la-tablette.md (points 1 à 5) ; docs/decisions/0010-connexion-chauffeur-par-identifiant.md ; docs/decisions/0021-session-de-la-tablette.md ; docs/decisions/0014-gestion-etat-flutter.md (point 4 : le mot de passe n'est conservé nulle part sur l'appareil) ; docs/api/openapi.yaml : section « Sécurité et rôles » (lignes 28 à 111) ; docs/design/charte.md (section 4, sous-section « Téléphone du chauffeur (portrait, 360 × 800 dp) », puis sections 5 et 8) ; docs/design/prototype/js/ecrans-chauffeur.js (écran c_connexion en portrait : partie haute native et zone de la page Keycloak) et docs/design/prototype/js/i18n.js (bloc `fr`, clés d.cnx.*) ; mobile/shared (missions 1, 2, 5).

À faire :
1. Dépendance : le paquet Flutter de vue web officiel, webview_flutter (et son implémentation Android, webview_flutter_android, si le lock l'exige). Aucune autre dépendance. Si webview_flutter ne permet pas une des règles ci-dessous, ne pas ajouter de code natif de vue web ni de dépendance : s'arrêter et l'écrire dans l'issue (consigne 10). Seule exception : le filtrage des sous-ressources (règle c), que webview_flutter n'expose pas forcément sur Android ; dans ce cas, il est tenu côté serveur par l'en-tête Content-Security-Policy du royaume (agent devops, issue #294) : la pull request le dit, les tests portent sur les navigations du document principal, et la pull request n'est pas fusionnée tant que cette CSP n'est pas déployée en recette et vérifiée (preuve jointe à la pull request : en-tête relevé sur la page de connexion de la recette et contrôle automatique dans infra/recette/verifier.sh, issue #294 fermée).
2. Interfaces, avec un faux de chaque dans test/ seulement, jamais dans lib/ : TabletCodeExchanger (échange du code d'autorisation, du vérificateur PKCE et de l'adresse de retour contre des jetons ; l'implémentation réelle, qui signe l'assertion avec la clé du Keystore, est hors mission) ; DriverAuthConfig (origine exacte de Keycloak, identifiant du client de cette tablette, adresse de retour exacte ; valeurs lues par --dart-define en attendant la configuration gérée de la MDM, aucune valeur de production dans le code ni dans les tests) ; une interface de détection du réseau si mobile/shared n'en fournit pas. Enveloppe d'erreurs : annulé, sans réseau, refusé, serveur en erreur, jeton non conforme.
3. DriverLoginController (AsyncNotifier) : construit la demande d'autorisation (code d'autorisation, PKCE S256, state aléatoire, prompt=login, sans ui_locales : français seul, ADR 0057) ; garde state et vérificateur PKCE en mémoire seulement ; efface la session web avant chaque demande ; au retour, vérifie state, appelle TabletCodeExchanger, contrôle le jeton (règle 4 j), puis SessionController.signIn (mission 5) et la route d'accueil. Échecs classés pour l'interface. Le matricule et le mot de passe ne passent jamais par le code de l'app : ils sont saisis dans la page de Keycloak. Rien n'est mis en file, jamais.
4. Vue web intégrée, règles 4 a à 4 j de l'ADR 0055 :
   a. aucune interface JavaScript : aucun appel à addJavaScriptChannel, runJavaScript ni runJavaScriptReturningResult dans le code Dart, ni à addJavascriptInterface ni evaluateJavascript dans android/ ; aucune lecture du contenu de la page ni des champs ;
   b. HTTPS seulement ; toute erreur de certificat annule le chargement et n'est jamais ignorée ; aucun contenu mixte ; aucun accès aux fichiers ni aux contenus de l'appareil depuis la vue web ;
   c. liste blanche, en distinguant deux cas. Navigations du document principal : admises seulement vers l'origine exacte de Keycloak (DriverAuthConfig) et le chemin /auth/realms/fidju/. Sous-ressources (feuilles de style, police, images du thème) : admises seulement sur cette même origine, sous /auth/realms/fidju/ et /auth/resources/. Refusés : toute autre adresse ou origine, les schémas intent:, tel:, mailto: et tout autre schéma, les nouvelles fenêtres, les téléchargements ; aucune activité externe lancée depuis la page ;
   d. adresse de retour : valeur exacte de DriverAuthConfig, interceptée par l'app avant tout chargement (la navigation est refusée au navigateur intégré, l'adresse n'est jamais chargée) ; aucun filtre d'intention ajouté au manifeste Android pour son schéma ; state vérifié au retour ;
   e. avant chaque demande de connexion, et à chaque déconnexion (fin de service, « Ce n'est pas moi », expiration, révocation), effacer cookies, stockage web, cache et données de formulaire de la vue web ; chaque demande porte prompt=login ; la mission 5 appelle cet effacement par une interface que SessionController peut notifier à chaque cas de déconnexion ;
   f. vue web exclue du service de saisie automatique d'Android ; aucun mot de passe proposé à l'enregistrement ;
   g. débogage de la vue web désactivé dans toute version publiée, recette comprise ; admis seulement dans les versions de développement ;
   Règles h (mises à jour d'Android System WebView, par la MDM) et i (thème Keycloak sans ressource externe, agents devops et design) : hors mission.
   Réseau : absence de réseau détectée par l'app, qui affiche son propre message sans charger la page.
   Le mode JavaScript de la page, si Keycloak l'exige, n'est pas une interface au sens de la règle a ; ne rien ajouter qui relie la page au code de l'app. C'est le cas de la bascule « Afficher » du mot de passe (ADR 0059), qui est le script du thème Keycloak : le mode JavaScript de la vue web est activé, sans canal vers le code Dart.
5. Contrôles du jeton après l'échange (règle 4 j) : rôle DRIVER présent, revendication azp égale à l'identifiant du client de cette tablette (DriverAuthConfig) ; au déverrouillage, sub égal à celui de la session ouverte (valeur attendue passée en paramètre ; l'écran de déverrouillage lui-même est hors mission). Tout autre jeton est refusé : jetons effacés, session Keycloak fermée sans mise en file, message d'échec. Le jeton est décodé sans vérification de signature (le cœur garde ses propres contrôles).
6. Écran « Connexion chauffeur » en portrait 360 × 800 dp, une colonne, d'après c_connexion (charte, « Téléphone du chauffeur » ; aucune bascule de langue) : en haut, la partie native sur fond noir : plaque blanche portant le logo sans slogan (32 dp de haut), heure et date, ligne du tricycle et du téléphone, rappel « Déconnectez-vous en fin de service. » et rappel « Hors service » complet (texte de l'ADR 0059, point 2, dans app_fr.arb : « Hors service, pendant les heures d'ouverture, le téléphone envoie sa position de temps en temps pour repérer un déplacement du tricycle. Seul le gestionnaire de flotte est averti, en cas de déplacement. En dehors des heures d'ouverture, rien n'est envoyé. », 14 px sur la partie noire) ; en bas, la zone blanche à coins supérieurs arrondis de 24 dp : la vue web (titre, « Matricule », « Mot de passe », « Afficher », « Se connecter » sont dans la page Keycloak) ; à l'ouverture du clavier, la partie native se replie sur la ligne logo, heure et date ; message « sans réseau » (« la connexion demande le réseau » ; bouton « Réessayer ») en natif dans la zone blanche, sans charger la page ; état en cours (anneau jaune) ; échec en natif (fond rouge clair, cause en clair, sans dire lequel du matricule ou du mot de passe est faux). À 360 × 800 dp et taille de texte par défaut, le bouton « Se connecter » de la page et le message qui l'explique sont visibles sans défiler, dans tous les états ; à 130 % la colonne défile et le bouton reste atteignable. Logo de docs/design/logo/. Zones tactiles de 64 dp au moins, 72 dp pour l'action principale. Matricule jamais prérempli ni mémorisé. Le numéro du tricycle et celui du téléphone ne sont affichés que s'ils viennent de DriverAuthConfig ou du contrat ; sinon, ne rien inventer : omettre la ligne et l'écrire dans l'issue (aucune route du contrat ne les donne avant la connexion).
7. FLAG_SECURE posé sur l'écran de connexion (l'écran de déverrouillage, ADR 0021, est hors mission et le recevra à son tour), par la plus petite modification de android/ possible ; orientation portrait imposée dans le manifeste ; les deux ajoutés à mobile/scripts/appliquer-reglages-plateforme.sh et vérifiés avec mobile/scripts/verifier-dossiers-plateforme.sh (consigne 8).
8. Route « /connexion » et SessionGuard (mission 5), liens profonds désactivés dans l'app chauffeur (ADR 0055, décision 1).
9. Textes dans app_fr.arb seul, consigne 4 de la vague 2 (clés d.cnx.* du bloc `fr` de docs/design/prototype/js/i18n.js ; « téléphone » et non « tablette », ADR 0058). Captures en portrait 360 × 800 (consigne 6) : repos, en cours, refusé, sans réseau ; la page servie par Keycloak n'étant pas disponible dans les tests, la vue web est remplacée dans les captures par un emplacement neutre, ce que la pull request dit.
10. Tests (ADR 0055, décision 3, point 6, tous obligatoires) : configuration de la vue web (aucune interface JavaScript, débogage désactivé hors développement, saisie automatique exclue) ; contrôle statique de la règle 4 a sur lib/ et android/ (test/ exclu) ; adresse hors liste blanche refusée, document principal et sous-ressources testés séparément (sous-ressource sous /auth/resources/ admise, sous un autre chemin refusée) ; schémas intent:, tel: et mailto: refusés ; nouvelle fenêtre refusée ; erreur de certificat qui annule le chargement ; adresse de retour interceptée sans chargement, state erroné refusé ; effacement de la session web avant chaque demande et à chaque cas de déconnexion ; prompt=login présent dans chaque demande ; jeton sans DRIVER, avec un autre azp, ou avec un autre sub au déverrouillage, refusé ; mot de passe et jetons absents des journaux, des messages d'exception, de drift et de shared_preferences ; message « sans réseau » affiché sans chargement de la page ; aucun ui_locales dans la demande d'autorisation ; le rappel « Hors service » est affiché en entier, avec le mot « téléphone » ; orientation portrait dans le manifeste ; un test par classe d'erreur ; succès : SessionController.signIn et navigation ; les faux ne sont pas dans lib/.

Critères d'acceptation :
- Étant donné un chauffeur, quand il appuie sur le bouton de connexion et s'authentifie dans la page de Keycloak intégrée à l'écran, alors la session s'ouvre et l'accueil de l'app chauffeur s'affiche, sans barre d'adresse ni changement d'application.
- Étant donné un échec, quand il survient, alors un message clair s'affiche et il ne dit pas lequel du matricule ou du mot de passe est faux.
- Étant donné aucun réseau, quand le chauffeur veut se connecter, alors l'écran dit que la connexion demande le réseau, sans charger la page et sans mise en file.
- Étant donné une adresse hors de la liste blanche, un schéma intent: ou une nouvelle fenêtre, quand la page les demande, alors la navigation est refusée et aucune activité externe n'est lancée.
- Étant donné un jeton sans le rôle DRIVER, ou avec un azp ou un sub inattendu, quand l'app le reçoit, alors il est refusé et les jetons sont effacés.
- Le mot de passe n'est conservé nulle part sur l'appareil, pas même dans le stockage sécurisé, et n'apparaît dans aucun journal ni message d'exception.

Revues avant fusion : relecture complète du diff par l'agent mobile ; avis de l'agent conformite sur le dernier état et corrections demandées faites ; relecture de l'agent design sur les captures ; @codex review par une autre session ; CI Mobile verte.
Dépendance : missions 1, 2 et 5 fusionnées ; en cas de repli sur la CSP pour les sous-ressources (point 1), issue #294 fermée avec la preuve du filtrage côté serveur avant la fusion.

Livrable : une seule pull request, modèle .github/PULL_REQUEST_TEMPLATE.md rempli (issue liée, comment tester, grille cochée, preuves), commits « type(module): message » en français, corps terminé par la mention « Mission Codex, ADR 0050 et 0054 ». Ne pas fusionner.
Si une source de vérité se contredit ou si un choix de produit est nécessaire : s'arrêter et l'écrire dans l'issue.
```

### Mission 10 — Prise de service et contrôle avant service — `validation-humaine`

- Issue existante : #107 (L1-DRV-01), partie 3a « écrans de la tablette : ouverture avec kilométrage ».
- Branche : `lot1/driver-prise-de-service-tablette`
- Revues : les cinq de l'ADR 0054, dont `design`.
- Ajouts du 13 novembre 2026 : contrôle avant service obligatoire et avertissement de relevé au-delà de 300 km (ADR 0060, qui modifie L1-DRV-01 et L1-FLT-02) ; écrans portrait du prototype (ADR 0056, PR #315) ; tailles 64 / 72 / 96 dp et « téléphone » (ADR 0058) ; français seul (ADR 0057).
- Hors mission : planning et alerte hors planning (L1-DRV-04), propositions de course, course hélée, compteurs, trace du contrôle avant service (aucune décision : ni stockée, ni envoyée, ADR 0060, « Ce qui reste ouvert »).

```
@codex Mission d'implémentation (ADR 0050, ADR 0054).

Lire d'abord CLAUDE.md et AGENTS.md à la racine, puis la section « Consignes communes de la vague 2 » de docs/codex/missions.md.
Cette mission porte le label validation-humaine (données personnelles des chauffeurs : horaires, véhicule, kilométrage) : l'ADR 0054 l'autorise ; la consigne d'AGENTS.md qui demande de s'arrêter sur une story sensible ne s'applique pas à elle. Les revues obligatoires sont rappelées plus bas.

Issue : #107 (L1-DRV-01, partie 3a)
Branche : lot1/driver-prise-de-service-tablette
Dossiers autorisés : mobile/chauffeur/ (lib/features/shift/, lib/app.dart pour les routes, lib/l10n/, test, pubspec.yaml, pubspec.lock) ; docs/design/captures/AAAA-MM-JJ-mobile-prise-de-service/
Hors périmètre : fermeture du service (mission 11), trace ou envoi du résultat du contrôle avant service, planning (L1-DRV-04), alerte hors planning, propositions de course, course hélée, envoi des positions ; ne pas toucher docs/decisions/, docs/api/, aux workflows ni aux secrets.
Références : docs/backlog/lot-1.md, L1-DRV-01 ; docs/api/openapi.yaml sans le lire en entier : openShift (1523 à 1589, dont le point « Planning » : un service hors planning s'ouvre quand même), getCurrentShift (1590 à 1609, 204 sans service), schémas Shift, ShiftOpen (6145 à 6197), VehicleSummary (5657), getMyProfile (544 à 565) ; docs/decisions/0014-gestion-etat-flutter.md (points 4 et 7) ; docs/decisions/0040-identite-de-la-tablette.md (point 5 : le serveur déduit le véhicule du jeton, l'app n'envoie pas de véhicule) ; docs/decisions/0060-controle-avant-service-et-releve-kilometrique-eleve.md et 0058 (sections Décision et Conséquences) ; docs/design/charte.md (section 4, « Téléphone du chauffeur (portrait, 360 × 800 dp) » : gabarit « formulaire », pavé numérique, bouton inactif avec sa raison, écran d'avertissement à deux actions, cases de contrôle ; puis sections 5 et 8) ; docs/design/prototype/js/ecrans-chauffeur.js (écrans c_controle, c_km_debut avec son état d'avertissement `kmAvert`, c_dispo) et docs/design/prototype/js/i18n.js (bloc `fr`, clés d.ctl.*, d.km.*, d.dispo.*, d.hl.*) ; mobile/shared (missions 1 à 5), mobile/chauffeur (mission 9).

À faire :
1. ShiftApi (getCurrentShift, openShift) sur ApiClient, ApiOperation vérifiées par le test de conformité. openShift passe par OutboxRepository.enqueue (mission 4) avec occurredAt ; le corps ne contient pas de véhicule.
2. ShiftController (AsyncNotifier) : au démarrage de session, getCurrentShift (204 : aucun service ; 200 : service ouvert, reprise de l'état après un redémarrage) ; contrôle avant service, puis ouverture ; état exposé : aucun service, contrôle avant service, ouverture en cours, ouverture en file, service ouvert (Shift).
3. Écran « Contrôle avant service » (ADR 0060, point 1), d'après c_controle : quatre cases de 64 dp (pneus et freins, feux et klaxon, cabine propre, téléphone fixé et alimenté ; la liste est à valider par le product owner titulaire, la pull request le dit) ; le chauffeur touche chaque point, l'app n'en coche jamais un à sa place ; le bouton « Tout est en ordre » (72 dp) reste inactif tant que les quatre points ne sont pas touchés, avec au-dessus la raison et l'avancement (« Touchez les quatre points pour continuer (2 sur 4). »), puis la ligne passe au vert et le bouton devient jaune ; « Signaler un problème » reste possible à tout moment (bouton secondaire de 64 dp ; sans route au contrat, il affiche seulement le message du prototype, rien n'est envoyé : à écrire dans l'issue). Le résultat n'est ni stocké ni envoyé : aucune trace tant que la décision sur la trace n'est pas prise (ADR 0060, « Ce qui reste ouvert »). L'écran précède le relevé du kilométrage.
4. Écran « Kilométrage de début » : pavé numérique de la charte (affichage de 52 px à 800 sur 80 dp au moins, unité « km » ; touches de 64 dp de haut, chiffres de 30 px, 8 dp d'écart ; dernière ligne : case vide, 0, « Effacer » avec icône et libellé), message d'erreur sous l'affichage, consigne « Touchez les chiffres du compteur » tant que rien n'est saisi, bouton « Valider le kilométrage » de 72 dp collé au pavé ; entier positif seulement ; relevé vide refusé.
5. Avertissement de relevé élevé (ADR 0060, point 2), d'après l'état `kmAvert` de c_km_debut : si le relevé saisi dépasse le dernier relevé de plus de 300 km (strictement), un écran dédié rappelle le dernier relevé, le relevé saisi et l'écart, avec deux actions : « Corriger » (principal, 72 dp, retour à la saisie, valeur gardée) et « C'est bien ça » (secondaire, 64 dp, l'ouverture part). Le relevé n'est pas refusé ; le texte de la phrase n'invoque aucune règle chiffrée. Le seuil de 300 km est un paramètre de configuration de l'app (valeur de départ, ADR 0060 : il peut être remplacé), jamais une constante dispersée. Le refus d'un relevé inférieur au dernier (ODOMETER_INVALID, L1-FLT-02) ne change pas. Source du dernier relevé : au 13 novembre 2026, aucune route du contrat ne le donne à la tablette (`VehicleSummary` n'a pas de kilométrage, `getVehicle` est réservé au back-office, et `openShift` ne rend le véhicule qu'une fois le service ouvert) : lire la valeur derrière une interface LastOdometerSource, avec un faux dans test/ seulement, et ne pas inventer de route (consigne 10). Si l'architecte n'a pas encore ajouté la source au contrat, livrer le reste de la mission, ne pas livrer ce point 5 ni la ligne « Dernier relevé » et l'écrire dans l'issue.
6. Écran « Service ouvert » minimal, dans le gabarit du panneau de c_dispo : avatar à l'initiale du prénom (nom lu par getMyProfile), plaque et numéro du tricycle (Shift.vehicle), pastille « Disponible » verte, heure de début en heure de Dakar (DakarTime), kilométrage de début ; pas de bouton « Fermer mon service » (mission 11), pas de compteurs, pas de course hélée. Les écrans qui précèdent l'ouverture n'affichent le tricycle que si une source existe (le véhicule n'est connu qu'à la réponse d'openShift) ; sinon, ne rien inventer.
7. Erreurs en clair : ODOMETER_INVALID (« Le kilométrage ne peut pas être inférieur au dernier relevé »), SHIFT_ALREADY_OPEN (relire le service courant et afficher l'écran Service ouvert), VEHICLE_IN_SHIFT, VEHICLE_NOT_AVAILABLE, TABLET_NOT_ASSOCIATED, TABLET_REVOKED et TABLET_IDENTITY_REQUIRED (« Ce téléphone ne peut pas ouvrir de service. Appelez le gestionnaire. », ADR 0058), sans réseau (ouverture mise en file, état « en attente du réseau » visible, bandeau « Hors réseau »). Un service hors planning s'ouvre normalement : aucun traitement particulier ici.
8. Textes dans app_fr.arb seul (consigne 4) ; captures en portrait 360 × 800 (consigne 6) : contrôle (aucun point touché, deux sur quatre, quatre sur quatre), kilométrage, erreur de kilométrage, avertissement de relevé élevé (si le point 5 est livré), service ouvert, ouverture en attente du réseau. Le bouton principal et sa raison sont visibles sans défiler à 360 × 800, taille de texte par défaut.
9. Tests : reprise de l'état au démarrage (204 et 200) ; ouverture réussie ; un test par erreur ci-dessus ; ouverture mise en file puis envoyée avec la même clé au retour du réseau, sans doublon ; aucune route d'authentification mise en file ; contrôle : bouton inactif avec 0 à 3 points touchés, actif à 4, l'app ne coche jamais un point, aucun envoi ni écriture du résultat ; avertissement (si livré) : 300 km d'écart sans avertissement, 301 km avec, « Corriger » garde la valeur, « C'est bien ça » envoie, relevé inférieur toujours refusé ; zones tactiles de 64 dp et 72 dp.

Critères d'acceptation :
- Étant donné un chauffeur connecté, quand il ouvre son service, alors l'heure, le véhicule et le kilométrage sont enregistrés et il passe « Disponible ».
- Étant donné un chauffeur qui n'a pas touché les quatre points du contrôle avant service, quand il regarde l'écran, alors le bouton « Tout est en ordre » est inactif et la raison est écrite au-dessus ; l'app ne coche jamais un point à sa place (ADR 0060, point 1).
- Étant donné un kilométrage inférieur au dernier relevé, quand il valide, alors l'écran le refuse avec un message en clair et garde la saisie.
- Étant donné un relevé supérieur de plus de 300 km au dernier relevé, quand il valide, alors un écran rappelle le dernier relevé, le relevé saisi et l'écart, et propose « Corriger » ou « C'est bien ça » ; le relevé n'est pas refusé (ADR 0060, point 2 ; sous réserve de la source du dernier relevé, point 5).
- Étant donné une coupure réseau, quand il valide, alors l'ouverture est mise en file, l'état est visible et la demande est rejouée avec la même clé au retour du réseau.
- Étant donné un redémarrage du téléphone avec un service ouvert, quand l'app se relance, alors l'écran « Service ouvert » se rétablit.

Revues avant fusion : relecture complète du diff par l'agent mobile ; avis de l'agent conformite sur le dernier état et corrections demandées faites ; relecture de l'agent design sur les captures ; @codex review par une autre session ; CI Mobile verte.
Dépendance : missions 1, 2, 3, 4, 5 et 9 fusionnées.

Livrable : une seule pull request, modèle .github/PULL_REQUEST_TEMPLATE.md rempli (issue liée, comment tester, grille cochée, preuves), commits « type(module): message » en français. Ne pas fusionner.
Si une source de vérité se contredit ou si un choix de produit est nécessaire : s'arrêter et l'écrire dans l'issue.
```

### Mission 11 — Fin de service et déconnexion — `validation-humaine`

- Issue existante : #107 (L1-DRV-01), partie 3b « fermeture avec récapitulatif, file ordonnée, déconnexion ».
- Branche : `lot1/driver-fin-de-service-tablette`
- Revues : les cinq de l'ADR 0054, dont `design`.
- Ajouts du 13 novembre 2026 : portrait 360 × 800 (ADR 0056), « téléphone » (ADR 0058), français seul (ADR 0057), avertissement de relevé de fin au-delà de 300 km (ADR 0060, point 2 : « à l'ouverture comme à la fermeture »), qui réutilise le composant de la mission 10.
- Écrans portrait : au 13 novembre 2026, le prototype n'a migré en portrait que `c_km_fin` et `c_ferme` ; `c_recap` (récapitulatif) et `c_fin_refusee` (refus) sont encore en paysage 1180 × 820 (issue #301, agent `design`). La mission n'est lancée qu'après leur migration en portrait ; sinon, s'arrêter et l'écrire dans l'issue.
- Hors mission : fermeture pendant qu'un paiement Wave est en attente. Décision du 13 novembre 2026 (ADR 0061, point 6) : fermeture refusée. Le contrat n'a pas encore le code d'erreur correspondant (à ajouter par l'architecte) : la mission n'écrit que le cas de la course en cours ; le refus Wave est une mission suivante, après la mise à jour du contrat.

```
@codex Mission d'implémentation (ADR 0050, ADR 0054).

Lire d'abord CLAUDE.md et AGENTS.md à la racine, puis la section « Consignes communes de la vague 2 » de docs/codex/missions.md.
Cette mission porte le label validation-humaine (données personnelles des chauffeurs, caisse, déconnexion) : l'ADR 0054 l'autorise ; la consigne d'AGENTS.md qui demande de s'arrêter sur une story sensible ne s'applique pas à elle. Les revues obligatoires sont rappelées plus bas.

Issue : #107 (L1-DRV-01, partie 3b)
Branche : lot1/driver-fin-de-service-tablette
Dossiers autorisés : mobile/chauffeur/ (lib/features/shift/, lib/l10n/, test, pubspec.yaml, pubspec.lock) ; docs/design/captures/AAAA-MM-JJ-mobile-fin-de-service/
Hors périmètre : paiement Wave en attente à la fermeture (tranché : refusé, ADR 0061 point 6 ; code d'erreur absent du contrat, mission suivante), validation de la remise au back-office, compteurs de la tablette, mise à l'écart des actions d'une session expirée, prise de service ; ne pas toucher docs/decisions/, docs/api/, aux workflows ni aux secrets.
Références : docs/backlog/lot-1.md, L1-DRV-01 (critères 2 à 6) ; docs/api/openapi.yaml sans le lire en entier : closeShift (1610 à 1660, 409 RIDE_IN_PROGRESS, remise créée par le système, cashHandoverId), getShiftSummary (1703 à 1727), schémas ShiftClose et ShiftSummary (6198 à 6260) ; docs/decisions/0012-remise-de-caisse-automatique.md ; docs/decisions/0010-connexion-chauffeur-par-identifiant.md ; docs/decisions/0014-gestion-etat-flutter.md (point 4 « Déconnexion du chauffeur », point 7 « Données affichées d'un chauffeur », conséquence « Tests », cas de la tablette partagée) ; docs/design/charte.md (section 4, « Téléphone du chauffeur (portrait, 360 × 800 dp) ») ; docs/decisions/0060-controle-avant-service-et-releve-kilometrique-eleve.md (point 2) ; docs/design/prototype/js/ecrans-chauffeur.js (écrans c_km_fin avec son état `kmAvert`, c_recap, c_ferme, c_fin_refusee) et docs/design/prototype/js/i18n.js (bloc `fr`, clés d.ferme.*, d.rec.*, d.finr.*, d.km.*, d.cnx.deconnecte) ; mobile/chauffeur (missions 9 et 10), mobile/shared (missions 4 et 5).

À faire :
1. ShiftApi.closeShift et getShiftSummary ; closeShift passe par OutboxRepository.enqueue (mission 4), derrière toute action déjà en file (les encaissements), avec occurredAt.
2. Bouton « Fermer mon service » sur l'écran Service ouvert (mission 10) ; écran « Kilométrage de fin » (même pavé que la prise de service) ; avertissement de relevé de fin au-delà de 300 km d'écart avec le dernier relevé, même composant, même seuil paramétré et même réserve sur la source du dernier relevé que la mission 10 (point 5) ; envoi.
3. Réponse 200 : écran « Récapitulatif du service » (nombre de courses, espèces encaissées, paiements mobiles, courses non payées ; montants en FCFA entiers, espace insécable) puis « Service fermé, vous êtes déconnecté » ; la déconnexion (SessionController.signOut, mission 5) a lieu seulement après la confirmation du serveur, jamais avant ; au signOut, le récapitulatif, le service et toute donnée affichée du chauffeur sont effacés de la mémoire et du cache ; retour à l'écran de connexion.
4. Fermeture mise en file (coupure) : écran « Fermeture en attente du réseau » avec le nombre d'actions devant elle ; la tablette reste connectée tant que la fermeture n'est pas confirmée ; au retour du réseau, rejouée dans l'ordre, puis récapitulatif et déconnexion.
5. Erreurs en clair : 409 RIDE_IN_PROGRESS (« Fermeture refusée : une course est en cours », retour au service), ODOMETER_INVALID, 404 sur le service (traiter comme service introuvable : relire le service courant). Tout autre refus : message générique et retour au service, sans fermeture simulée.
6. Textes dans app_fr.arb seul (consigne 4) ; captures en portrait 360 × 800 (consigne 6) : kilométrage de fin, avertissement de relevé élevé, refus course en cours, récapitulatif, fermeture en attente du réseau, service fermé.
7. Tests (ADR 0014) : déconnexion seulement après la fermeture acceptée ; jetons du chauffeur effacés à la déconnexion ; récapitulatif et service absents après la déconnexion ; fermeture rejouée derrière deux encaissements en file, dans l'ordre ; une seule fermeture malgré le renvoi (même clé) ; un test par erreur.

Critères d'acceptation :
- Étant donné un service ouvert, quand le chauffeur le ferme, alors l'heure et le kilométrage de fin sont enregistrés et le récapitulatif des courses et des espèces encaissées s'affiche ; aucun montant de remise n'est saisi par le chauffeur.
- Étant donné un service fermé, quand la fermeture est confirmée par le serveur, alors le chauffeur est déconnecté de la tablette.
- Étant donné une course en cours, quand il ferme son service, alors la fermeture est refusée avec un message en clair.
- Étant donné des actions en file pendant une coupure, quand il ferme son service, alors la fermeture est mise en file derrière elles et rejouée dans l'ordre au retour du réseau.
- Étant donné un relevé de fin supérieur de plus de 300 km au dernier relevé, quand il valide, alors l'avertissement de la mission 10 s'affiche avec « Corriger » et « C'est bien ça » ; le relevé n'est pas refusé (ADR 0060, point 2).

Revues avant fusion : relecture complète du diff par l'agent mobile ; avis de l'agent conformite sur le dernier état et corrections demandées faites ; relecture de l'agent design sur les captures ; @codex review par une autre session ; CI Mobile verte.
Dépendance : missions 4 et 10 fusionnées.

Livrable : une seule pull request, modèle .github/PULL_REQUEST_TEMPLATE.md rempli (issue liée, comment tester, grille cochée, preuves), commits « type(module): message » en français. Ne pas fusionner.
Si une source de vérité se contredit ou si un choix de produit est nécessaire : s'arrêter et l'écrire dans l'issue.
```

### Mission 12 — Envoi des positions en service — `validation-humaine`

- Issue existante : #123 (L1-TRK-01), partie 4 « App chauffeur : envoi, file locale et renvoi ».
- Branche : `lot1/tracking-envoi-positions-tablette`
- Revues : les cinq de l'ADR 0054 (sans `design` : aucun écran).
- Tranché le 13 novembre 2026 (ADR 0061, point 5) : un service ouvert envoie ses positions même en dehors des heures d'ouverture ; aucun choix à confirmer avant la fusion. La mission applique le critère 1 du backlog et le critère ajouté pour ce cas.
- Hors mission, à écrire ensuite : lecture GPS réelle (adaptateur Android, permission, service au premier plan, essai sur le téléphone d'essai, le Galaxy A07 de l'ADR 0056), envoi hors service sous l'identité `TABLET` (ADR 0040, ADR 0014 point 6 : tant que la collecte hors service n'est pas activée, aucune lecture), mise à l'écart des actions d'une session expirée.
- Vérification d'architecte demandée par l'ADR 0061 (conséquences) : `submitPositions` et `getTabletReportingConfig` ne doivent ni rejeter ni supprimer un point d'un service ouvert sur le critère des heures d'ouverture. Le contrat dit aujourd'hui que le point hors service mesuré hors des heures d'ouverture est rejeté ; rien n'y est écrit pour un point en service. La mission n'envoie que sous un service ouvert et ne dépend pas de cette vérification.
- Côté cœur : `getTabletReportingConfig` et les paramètres de suivi (`getTrackingSettings`) ne sont pas réalisés (la route n'existe pas dans `backend/`) ; la mission est testée sur un faux client. Le cœur doit rendre la configuration pour la recette (migration Flyway et valeurs d'exploitation : agent `backend`, valeurs à fixer par le product owner).

```
@codex Mission d'implémentation (ADR 0050, ADR 0054).

Lire d'abord CLAUDE.md et AGENTS.md à la racine, puis la section « Consignes communes de la vague 2 » de docs/codex/missions.md.
Cette mission porte le label validation-humaine (positions GPS) : l'ADR 0054 l'autorise ; la consigne d'AGENTS.md qui demande de s'arrêter sur une story sensible ne s'applique pas à elle. Les revues obligatoires sont rappelées plus bas.

Issue : #123 (L1-TRK-01, partie 4)
Branche : lot1/tracking-envoi-positions-tablette
Dossiers autorisés : mobile/chauffeur/ (lib/features/tracking/, lib/data/local/ pour la table des points, test, pubspec.yaml, pubspec.lock) ; mobile/shared/ seulement pour un correctif en commit séparé
Hors périmètre : lecture GPS réelle (geolocator, permissions, service au premier plan Android : mission suivante), envoi hors service sous l'identité TABLET, heures d'ouverture appliquées hors service, écrans, dossiers android/ et ios/ ; ne pas toucher docs/decisions/, docs/api/, aux migrations, aux workflows ni aux secrets.
Références : docs/backlog/lot-1.md, L1-TRK-01 (critères 1, 2, 6) ; docs/api/openapi.yaml sans le lire en entier : submitPositions (2369 à 2464), getTabletReportingConfig (2465 à 2486), schémas PositionPoint (6626), PositionBatch (6660), PositionBatchResult (6684), ReportingIntervals (6721), OperatingHours (6762), TabletReportingConfig (6778) ; docs/decisions/0014-gestion-etat-flutter.md (point 6 « Positions de la tablette », point 7, conséquence « Tests ») ; docs/decisions/0011-positions-hors-service.md ; docs/decisions/0015-identifiants-et-fuseaux.md ; mobile/shared/lib/src/outbox/ et lib/src/time/ (missions 3 et 4) ; mobile/chauffeur/lib/data/local/ (mission 6) ; mobile/chauffeur/lib/features/shift/ (mission 10).

À faire :
1. TrackingApi (getTabletReportingConfig, submitPositions) sur ApiClient, ApiOperation vérifiées par le test de conformité.
2. LocationSource (interface : flux de PositionFix avec instant, latitude, longitude, vitesse, cap, précision) ; aucune implémentation réelle ; un faux dans test/.
3. PositionReporter, service Riverpod sans dépendance à un widget (ProviderContainer, ADR 0014 point 6) : actif seulement quand un service est ouvert (ShiftController, mission 10) ; cadence reportingIntervals.idleSeconds au repos et onRideSeconds en course (provider isOnRide, faux à false tant que le suivi de course n'existe pas) ; aucune position lue ni gardée sans service ouvert ; configuration lue à l'ouverture du service, relue périodiquement pendant le service comme le demande le contrat (getTabletReportingConfig : « au démarrage, à chaque connexion d'un chauffeur et périodiquement » ; période en paramètre obligatoire, sans valeur de production en dur) et relue aussitôt sur 422 POSITION_BATCH_TOO_LARGE ; cadences et heures d'ouverture aussi remises à jour par chaque résultat de lot (PositionBatchResult porte reportingIntervals et operatingHours, pas maxBatchSize) ; un lot refusé pour sa taille est redécoupé selon la nouvelle limite, chaque nouveau lot avec une nouvelle Idempotency-Key ; sans configuration connue, rien n'est envoyé et l'état le dit (aucune cadence inventée).
4. Table des points dans la base du chauffeur (mission 6) : point, instant de mesure, service, utilisateur ; lots d'au plus maxBatchSize points envoyés par submitPositions avec shiftId et une Idempotency-Key tenue le temps du renvoi du même lot ; point supprimé dès l'accusé de réception du lot (200), y compris pour les doublons et les rejets ; en cas de coupure, points gardés et renvoyés au retour du réseau sans doublon (le serveur dédoublonne par instant). Âge maximal des points : paramètre obligatoire sans valeur par défaut dans le code (la durée de production reste à fixer), valeur d'essai dans les tests.
5. Changement d'utilisateur ou déconnexion : points en attente du compte précédent purgés avant toute nouvelle action (ADR 0014 point 7).
6. Tests : cadence au repos et en course avec une horloge fixe ; aucun envoi ni lecture sans service ouvert ; envoi d'un lot, accusé, suppression ; coupure puis renvoi sans doublon ; lot plus grand que maxBatchSize découpé ; maxBatchSize diminué pendant un service (relecture périodique, puis 422 POSITION_BATCH_TOO_LARGE) : lot redécoupé avec de nouvelles clés, aucun point perdu ; configuration absente : aucun envoi ; configuration mise à jour par un résultat de lot ; purge au changement d'utilisateur ; aucune position dans les journaux.

Critères d'acceptation :
- Étant donné un service ouvert, quand la tablette a une position, alors elle l'envoie à la cadence en service, plus souvent en course qu'au repos.
- Étant donné un service ouvert, quand le réseau est coupé, alors les positions sont gardées dans la base du chauffeur et renvoyées au retour du réseau, sans doublon.
- Étant donné un service ouvert en dehors des heures d'ouverture, quand la tablette a une position, alors elle l'envoie à la cadence en service (ADR 0061, point 5) ; les heures d'ouverture ne limitent pas l'envoi d'un service ouvert.
- Étant donné aucun service ouvert, quand la tablette a une position, alors elle n'est ni lue ni gardée ni envoyée par cette mission.
- Les cadences et la taille de lot viennent de la configuration du serveur, jamais d'une valeur codée en dur ; une modification s'applique sans réinstallation.
- Aucune position dans les journaux ni dans les messages d'erreur.

Revues avant fusion : relecture complète du diff par l'agent mobile ; avis de l'agent conformite sur le dernier état et corrections demandées faites ; @codex review par une autre session ; CI Mobile verte.
Dépendance : missions 4, 5, 6 et 10 fusionnées.

Livrable : une seule pull request, modèle .github/PULL_REQUEST_TEMPLATE.md rempli (issue liée, comment tester, grille cochée, preuves), commits « type(module): message » en français. Ne pas fusionner.
Si une source de vérité se contredit ou si un choix de produit est nécessaire : s'arrêter et l'écrire dans l'issue.
```

### À écrire ensuite (vague 3, hors des douze missions)

Pas de mission aujourd'hui, faute de décision ou de spécification :

| Sujet | Ce qui manque |
| --- | --- |
| Carte MapLibre des apps (départ modifiable, épingle, zone de service, trajet) | essai de lecture des tuiles PMTiles par MapLibre natif (sinon autre format de tuiles : choix d'architecture) ; réponse à la question de l'épingle hors zone |
| Épingle et estimation du prix (`createPriceEstimate`), commande (`createPassengerRide`) | `createPassengerRide` absent du cœur (lien d'une course à un compte passager, dépend de L1-ACC-01 côté cœur) ; question de l'épingle |
| Authentificateur réel du chauffeur (client par tablette, assertion signée, Kotlin) | spécification de l'architecte ; MDM d'essai (ADR 0045) |
| Lecture GPS réelle sur la tablette, envoi hors service sous `TABLET` | tablette d'essai ; identité `TABLET` ; activation de la collecte hors service |
| Verrouillage après 30 minutes d'inactivité hors course (ADR 0021) | état de course sur la tablette |
| Mise à l'écart des actions d'une session expirée et signalement au gestionnaire | route à ajouter au contrat (issue #64) |
| Adaptateur LAfricaMobile (S1 du planning) | documentation de l'API du fournisseur absente du dépôt ; plafonds par adresse IP et plafond global non décidés ; mécanisme Keycloak du passager (ADR de l'architecte) |
| `getTabletReportingConfig` et paramètres de suivi côté cœur | migration Flyway (hors périmètre de Codex, ADR 0054 point 2) ; valeurs d'exploitation à fixer |
| Écrans du back-office restants | aucun écran répétitif sans choix ouvert à ce jour (« Courses non payées » attend les réponses de #269 et #271) |

## Suivi

Pour chaque mission, le point quotidien indique : issue, pull request, nombre de tours de revue, CI, revues `conformite` et `design` faites ou attendues, résultat. Le nombre de pull requests Codex ouvertes, relues et fusionnées est suivi à part (ADR 0054, conséquences), ainsi que la charge de relecture sur les agents : c'est elle qui limite le débit de la vague.
