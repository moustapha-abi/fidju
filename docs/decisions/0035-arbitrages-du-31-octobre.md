# 0035 — Arbitrages du 31 octobre 2026

- Statut : acceptée
- Date : 31 octobre 2026
- Décideur : Moustapha, product owner (réponses au point du 31 octobre 2026, décisions 1 à 5)

## Contexte

Le point du 31 octobre 2026 posait cinq questions au product owner titulaire, chacune avec des options et une recommandation de l'agent `product-owner`. Il y a répondu le jour même.

## Décision

1. **PR #126 fusionnée avec le constat C2 ouvert** (issue #123). Options : accepter l'écart / revenir sur la fusion. Recommandation : accepter. **Réponse : accepter.** La partie 1 de L1-TRK-01 reste dans `main`. C2 (service et positions rattachés à la tablette et au chauffeur appelants, ADR 0034, point 4) doit être corrigé dans le contrat puis dans le code avant la partie 2 de L1-TRK-01 et avant tout usage par de vrais chauffeurs.
2. **Compte Google des stores et de Search Console** (issue #11, L0-H2). Options : (1) compte Google créé sur `contact@fidju.sn` / (2) compte Google ABI du product owner titulaire. Recommandation : 1. **Réponse : option 1.** Le même compte détient Search Console (vérification de `fidju.sn`) et le compte organisation de la Play Console de Kanuuren SUARL ; ABI y est ajouté comme utilisateur (ADR 0017). Le compte est créé à la main par le titulaire.
3. **Purge des estimations de prix** (issue #121). Options : durées proposées par la conformité / autres durées. Recommandation : durées proposées. **Réponse : oui.** `price_estimates` : suppression 24 heures après `expires_at`. `pricing_idempotent_requests` : suppression 24 heures après `created_at`.
4. **Paiement d'une course hélée au lot 1** (issue #129). Options : espèces seules / espèces et Wave. Recommandation : espèces seules. **Réponse : espèces et Wave.**
5. **Classement de L1-DRV-01** (issue #107). Options : `validation-humaine` oui / non. Recommandation : oui. **Réponse : oui.** La story enregistre les horaires, le véhicule et les kilométrages rattachés au compte de chaque chauffeur.

## Conséquences

- **Point 1** : l'architecte corrige C2 dans `docs/api/openapi.yaml`, puis le back-end dans `driver` et `tracking`, avant la partie 2 de L1-TRK-01.
- **Point 2** : étapes de vérification de `fidju.sn` dans Search Console décrites dans l'issue #11 (enregistrement TXT dans la zone DNS chez OVHcloud).
- **Point 3** : le back-end ajoute une tâche planifiée de purge, avec test, avant l'ouverture au public ; rapprochement avec l'idempotence commune (#115). Le registre des traitements est mis à jour par l'agent `conformite`.
- **Point 4** : la PR #130 a codé la course hélée en espèces seules (`CASH`). Le passager d'une course hélée n'a pas de course dans l'app : le moyen de paiement Wave (par exemple une page de paiement ouverte depuis la tablette) est à définir dans le contrat par l'architecte, puis réalisé dans L1-PAY-02 et L1-RID-03. La question des courses saisies par l'opérateur reste ouverte (`docs/backlog/lot-1.md`, L1-PAY-02).
- **Point 5** : `docs/backlog/lot-1.md` est mis à jour ; les PR de L1-DRV-01 portent le label `validation-humaine` (revue `conformite` et accord écrit du product owner titulaire avant fusion).
