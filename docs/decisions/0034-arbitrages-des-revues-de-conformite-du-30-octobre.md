# 0034 — Arbitrages du 30 octobre sur les revues de conformité du lot 1

- Statut : acceptée
- Date : 30 octobre 2026
- Décideur : Moustapha, product owner (accords de fusion écrits dans les pull requests #98, #101, #109 et #113, 30 octobre 2026)

## Contexte

Le 30 octobre 2026, le product owner titulaire a accordé la fusion de plusieurs pull requests `validation-humaine`. Dans quatre de ces accords, il a aussi tranché des constats de l'agent `conformite`. Ces arbitrages figuraient seulement dans les fils des pull requests ; certains constats restaient listés comme ouverts. Cette ADR les rassemble, sans en changer le contenu.

Textes d'origine :

- PR #98 : « Sur le constat C56 de la revue de conformité : je garde l'accès du rôle Support à l'IMEI et au numéro de SIM des tablettes, comme le prévoit le contrat d'API. »
- PR #101 : « C62, durée des sessions du back-office : 30 minutes sans activité, 10 heures au plus. Ces valeurs doivent être réglées explicitement, pas laissées aux valeurs par défaut de Keycloak. C12, limite de débit sur la page de connexion : j'accepte pour la recette seulement que seul le blocage de Keycloak protège contre les essais de mots de passe en série. La limite de débit au frontal est obligatoire avant la production et avant l'arrivée de comptes extérieurs en recette. »
- PR #109 : « J'accepte la fusion de cette pull request pour la recette. Le constat C2 de la revue de conformité (véhicule du service déclaré par la tablette) doit être corrigé dans le contrat puis dans le code avant la fusion du suivi GPS (L1-TRK-01) et avant tout usage par de vrais chauffeurs. »
- PR #113 : « La limite de taille des zones (constat 5 de la revue de conformité, issue #111) reste obligatoire avant l'ouverture au public. »

## Décision

1. **Tablettes, rôle Support (C56).** Le rôle `SUPPORT` garde l'accès à l'IMEI et au numéro de SIM des tablettes, comme le prévoit le contrat d'API. Le constat C56 est clos par cette décision.
2. **Sessions du back-office (C62).** Une session se ferme après 30 minutes sans activité, et au plus tard au bout de 10 heures. Ces valeurs sont réglées explicitement dans la configuration de Keycloak, jamais laissées aux valeurs par défaut.
3. **Essais de mots de passe en série (C12).** En recette, le blocage de Keycloak suffit. Une limite de débit au frontal est obligatoire avant la production et avant l'arrivée de comptes extérieurs en recette.
4. **Véhicule et service déclarés par la tablette (C2).** Le contrat d'API, puis le code, doivent rattacher le service et les positions à la tablette et au chauffeur appelants, et non à des identifiants déclarés par le client. Cette correction était demandée avant la fusion du suivi GPS (L1-TRK-01) ; elle reste obligatoire avant tout usage par de vrais chauffeurs.
5. **Taille des zones (constat 5 de la revue de #113).** Les zones ont été fusionnées sans limite de taille. Cette limite est d'abord posée dans le contrat (`GeoJsonPolygon`, corps de `createZone` et `updateZone`), puis dans le code, avant l'ouverture au public.

## Conséquences

- Les points 3, 4 et 5 sont des conditions de sortie vers la production. L'agent `product-owner` les suit dans les issues #83 (C12), #123 (C2) et #111 (taille des zones), et les rappelle dans le point quotidien jusqu'à leur levée.
- Point 4 : la partie 1 de L1-TRK-01 (PR #126) a été fusionnée le 31 octobre 2026 alors que C2 était encore ouvert. Le product owner titulaire est appelé à confirmer cet écart dans le point quotidien du 31 octobre. La correction de C2 est attendue avant la partie 2 de L1-TRK-01.
- Point 2 : les valeurs sont déjà appliquées en recette (`infra/recette/README.md`, `infra/recette/keycloak/demarrer.sh`) ; elles valent aussi pour la production.
- Point 1 : l'agent `conformite` reporte la décision dans le registre des traitements (accès par rôle aux données des tablettes).
