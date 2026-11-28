# 0058 — Arbitrages du 12 novembre sur l'écran du chauffeur : tailles, « Matricule », « téléphone »

- Statut : acceptée
- Date : 12 novembre 2026
- Décideur : Moustapha, product owner titulaire. Message écrit du 12 novembre 2026, 15 h 03 (heure de Dakar), dans la conversation de travail avec l'agent `product-owner` : « 1-a, 2- B, 3-A », en réponse aux trois questions posées avec la PR #305 (écran de connexion du chauffeur en portrait) :
  1. taille des boutons sur le téléphone : A, garder 64 / 72 / 96 dp (recommandé) ; B, réduire à 56 / 64 / 80 dp ;
  2. libellé du premier champ : A, « Identifiant (matricule) » ; B, « Matricule » seul ;
  3. mot affiché au chauffeur : A, « téléphone » dans les textes que lit le chauffeur, le code gardant « tablette » ; B, « tablette » partout.
- Précise : ADR 0056, point 2 (les tailles ne sont plus provisoires) et point 4 (le nom technique « tablette » ne vaut pas pour les textes affichés au chauffeur).
- Complète : ADR 0010 (matricule et mot de passe), ADR 0055 (écran de connexion).
- Numérotation : 0058 était libre sur `main` et sur les branches distantes le 12 novembre 2026.
- Issue : #311.

## Décision

1. **Tailles tactiles du téléphone du chauffeur : 64 dp au moins, 72 dp pour les actions principales, 96 dp pour les gestes clés** (course hélée, terminer la course, encaisser). Ce sont les valeurs « tablette » de la charte, gardées telles quelles. Elles sont à revalider au soleil, sur le Galaxy A07, pendant l'essai.
2. **Le premier champ de la connexion du chauffeur s'appelle « Matricule ».**
3. **Les textes affichés au chauffeur disent « téléphone ».** Le code, le contrat d'API, le royaume Keycloak, la base de données, le back-office et les documents techniques gardent « tablette » (ADR 0056, point 4).

## Conséquences

- **Agent `design`** : PR #305 mise à jour (libellé, vocabulaire, charte) ; la règle de vocabulaire et les tailles s'appliquent aux 22 autres écrans du chauffeur (issue #301).
- **Agent `devops`** : thème Keycloak de l'issue #294 avec le libellé « Matricule ».
- **Agent `mobile`** : libellés de `app_fr.arb` de l'app chauffeur avec « téléphone » ; les identifiants de code ne changent pas.
- **Agent `product-owner`** : mission 9 de `docs/codex/missions.md` et critères de la connexion du chauffeur dans `docs/backlog/lot-1.md` alignés (issue #310).
- **Back-office** : aucun changement. L'écran « Véhicules et tablettes » et l'alerte « tablette silencieuse » gardent leur nom.
- **Si l'essai au soleil montre que les tailles gênent** sur les écrans chargés (course proposée, encaissement) : l'agent `design` le rapporte avec des captures et le titulaire tranche de nouveau.
