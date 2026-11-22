# 0065 — Positions hors service suspendues pendant le pilote, consigne pour les dossiers des chauffeurs tenus hors plateforme

- Statut : acceptée
- Date : 22 novembre 2026
- Décideur : Moustapha, product owner titulaire. Réponses écrites du 22 novembre 2026 (heure de Dakar), dans la conversation de travail avec l'agent `product-owner`, à deux choix présentés chacun avec la recommandation de l'agent `conformite` :
  - « Non, seulement en service (Recommandé) », à la question « Pendant le pilote, le téléphone du chauffeur envoie-t-il sa position en dehors des services ? » (option écartée : « Oui, garder 7 jours au plus ») ;
  - « Oui, consigne stricte (Recommandé) », à la question « Le dossier chauffeur étant reporté, le gestionnaire gardera permis, pièce d'identité et photo des chauffeurs hors plateforme pendant le pilote. On lui fixe une consigne ? » (option écartée : « Non, libre au gestionnaire »).
- Remplace en partie : ADR 0011 (position espacée hors service), pour la durée de la suspension ; ADR 0059, point 2 (texte du rappel « Hors service » de l'écran de connexion).
- Complète : ADR 0064 (report de L1-DRV-03 et de la fin de L1-TRK-03).
- Corrige : l'ADR 0064 cite le registre des traitements « (T5) » pour les positions hors service ; la phrase citée figure dans **T3** (géolocalisation). La présente ADR fait foi sur ce point.
- Numérotation : 0065 était libre sur `main` le 22 novembre 2026 (dernière ADR : 0064).
- Source : avis de l'agent `conformite` sur la PR #379 (https://github.com/moustapha-abi/fidju/pull/379#issuecomment-7079145222), réserves R1 à R4.

## Contexte

L'ADR 0064 reporte après le 22 décembre l'alerte de circulation hors service (fin de L1-TRK-03) et le dossier chauffeur (L1-DRV-03). Les positions hors service n'avaient pas d'autre finalité que cette alerte (registre, T3). Au 22 novembre, ni le cœur (`submitPositions` réservé au rôle `DRIVER`, tout point rattaché à un service) ni l'app chauffeur (squelette) ne collectent de position hors service. Sans le dossier chauffeur, le gestionnaire tient les pièces des chauffeurs hors de la plateforme, sans le chiffrement ni le journal des consultations prévus.

## Décision

1. **Pendant le pilote, le téléphone ne mesure sa position que pendant un service ouvert.** Aucune position hors service n'est collectée, quelle que soit l'heure, tant que l'alerte de circulation hors service n'est pas reprise. Les positions mesurées pendant le service et restées en file à sa fermeture (coupure réseau) sont toujours renvoyées et acceptées après la fermeture : le critère est l'heure de la mesure, pas celle de l'envoi. La collecte hors service de l'ADR 0011 ne revient qu'avec cette alerte, par une nouvelle décision, et après une nouvelle remise de la note d'information aux chauffeurs.
2. **Le rappel « Hors service » de l'écran de connexion devient** : « Hors service, le téléphone n'envoie pas sa position à FIDJU. » (proposition de l'agent `conformite`, précisée dans son avis sur la PR #380 : l'opérateur de la carte SIM localise toujours l'appareil, et la précision de la localisation Google peut rester active, ADR 0053). L'agent `design` peut en ajuster la forme, pas le sens.
3. **Les pièces des chauffeurs tenues hors plateforme suivent une consigne écrite stricte**, rédigée par l'agent `conformite` et remise au gestionnaire avant le pilote :
   - un seul support, sécurisé et identifié ;
   - jamais sur un téléphone personnel, jamais dans une messagerie (WhatsApp, courriel, SMS) ;
   - accès limité aux personnes de Kanuuren SUARL désignées par écrit par l'exploitant (gestionnaire de flotte compris) ; jamais ABI ni ses agents ;
   - durée de conservation : celle du registre (T4, issue #25) ; tant qu'elle n'est pas fixée, les pièces remplacées sont détruites dans les 30 jours, et le dossier d'un chauffeur parti est gardé jusqu'à l'avis du juriste.

Options écartées : garder la collecte hors service avec une conservation de 7 jours au plus (aucune finalité au pilote) ; coder l'envoi hors service maintenant en le laissant désactivé (travail spéculatif, contraire au but de l'ADR 0064) ; laisser le gestionnaire libre de tenir les pièces comme il l'entend.

## Conséquences

- **Backlog** : L1-TRK-01 est mise à jour (critères de l'envoi hors service et de sa purge suspendus, critère « aucune position sans service ouvert » ajouté). L1-TRK-03 : la collecte hors service devient un préalable de l'alerte reportée.
- **Travail évité au lot 1** (estimation de la conformité, à confirmer par le planning) : côté cœur, le rôle `TABLET` sur `submitPositions`, le rejet hors des heures d'ouverture et la purge liée à l'alerte ; côté app chauffeur, le compte de service, le service d'arrière-plan après la déconnexion, la cadence et la file hors service. Le compte de service des téléphones dans Keycloak n'est pas activé : un téléphone volé ne peut pas obtenir de jeton. La purge des positions hors service à 7 jours est livrée avec son test, comme garde-fou. La désactivation du compte de service des téléphones est appliquée par l'agent `devops` et l'agent `architecte` dans la procédure d'enrôlement des téléphones et la création des clients Keycloak de recette et de production ; les comptes du realm de développement (`fidju-tablette-dev-1` à `-3`) peuvent rester pour les tests.
- **Agent `conformite`** : consigne du point 3 ; mise à jour de la note d'information des chauffeurs, du registre (T3, T4, et pour les reçus reportés T2, T5, T6), du dossier CDP et de la politique publiée sur le site, selon le détail de son avis sur la PR #379.
- **Agent `design` et agent `mobile`** : nouveau texte du rappel (point 2) dans `app_fr.arb`.
- **Agent `architecte`** : dossier de conception (§2, §8, §12) à aligner.
- Toute pull request de code qui applique cette décision porte le label `validation-humaine` (positions GPS).
