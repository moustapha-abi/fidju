# 0064 — Report de quatre P1 après le 22 décembre : dossier chauffeur, fin du planning des services, reçu de paiement, circulation hors service

- Statut : acceptée
- Date : 22 novembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 22 novembre 2026, 12 h 22 (heure de Dakar), dans la conversation de travail avec l'agent `product-owner` : « Ok », à la question « Tu valides le report de ces quatre fonctions ? », posée avec la recommandation de l'agent `product-owner` de reporter après le 22 décembre le dossier chauffeur, le planning des services, le reçu de paiement et la fin de la géofence (circulation hors service).
- Complète : ADR 0052 (D2, « au cas par cas », et premier levier de la section 0.6 du planning). Ne remplace pas l'ADR 0013 : les quatre stories restent au lot 1, en P1, et ne changent pas les critères de sortie G2.
- Numérotation : 0064 était libre sur `main` le 22 novembre 2026 (dernière ADR : 0063).
- Issues : #111 (L1-TRK-03), #147 (L1-DRV-04). L1-DRV-03 et L1-PAY-04 n'ont pas d'issue.

## Contexte

Le planning de référence (`docs/backlog/planning-lot-1.md`, section 0.6) exigeait que les deux flux mobiles démarrent au plus tard le lundi 16 novembre 2026 pour livrer le lot 1 le 22 décembre. Au 22 novembre, les applications passager et chauffeur ne sont pas commencées : le socle mobile confié à Codex (#281, #282, #283) est bloqué depuis le 12 novembre (PR #296 en brouillon, aucune PR pour #282 et #283). Le planning prévoit dans ce cas de poser d'abord le premier levier : reporter les quatre P1 maintenues par D2, sans effet sur G2.

## Décision

Sont reportées après le 22 décembre 2026 :

1. **L1-DRV-03, dossier chauffeur** : en entier (cœur, back-office, revue de conformité #25 et #33).
2. **Fin de L1-DRV-04, planning des services** : la consultation du planning sur le téléphone du chauffeur et l'avertissement du gestionnaire lors d'une prise de service hors planning. Les parties déjà fusionnées (créneaux, consultation, création, modification et annulation au back-office, PR #150, #161, #169, #172, #173) restent en place.
3. **L1-PAY-04, reçu de paiement** : en entier (cœur, app passager, back-office).
4. **Fin de L1-TRK-03, circulation hors service** : l'alerte de déplacement d'un tricycle hors service pendant les heures d'ouverture (ADR 0011) et son seuil. L'alerte de sortie de zone `OUT_OF_ZONE` est faite (PR #357 et #368) et reste dans le lot.

Ces stories ne sont pas codées avant le 22 décembre. Leur reprise, avant ou pendant le pilote, est fixée par le product owner titulaire après cette date. Les critères d'acceptation et les questions ouvertes des quatre stories restent inchangés dans `docs/backlog/lot-1.md`.

Effet estimé, d'après le planning (section 6.1) : 13 parties évitées, soit environ 3 jours pour le cœur et 1 jour pour chaque application.

Option écartée : tout garder au 22 décembre. Les coupes plus lourdes (option C : attribution automatique, paiement Wave) ne sont pas décidées ; elles seront reposées après la première mesure du débit mobile, au point du 27 novembre.

## Conséquences

- Pendant le pilote, sans ces stories :
  - le dossier des chauffeurs (permis, pièces) est tenu hors plateforme par le gestionnaire ;
  - le planning des services reste consultable et modifiable au back-office, mais le chauffeur ne le voit pas dans son application, et aucune alerte ne signale une prise de service hors planning ;
  - aucun reçu n'est disponible dans l'application passager ; une preuve de paiement se demande au support ;
  - aucune alerte ne signale un déplacement hors service.
- **Point à instruire par l'agent `conformite`** : le registre des traitements (T5) indique que les positions hors service « ne servent qu'à l'alerte circulation hors service ». Tant que l'alerte n'existe pas, leur collecte n'a plus d'usage. L'avis de la conformité dira s'il faut suspendre cette collecte pendant le pilote, ou la garder ; le choix éventuel sera posé au product owner titulaire.
- La note d'information des chauffeurs (`docs/conformite/information-chauffeurs.md`) cite le planning, la prise de service hors planning et l'alerte de circulation hors service : à mettre à jour par l'agent `conformite` avant la remise de la note aux chauffeurs.
- `docs/backlog/lot-1.md` (en-tête) et `docs/backlog/planning-lot-1.md` (sections 0.2 et 6.1) sont mis à jour.
