# 0094 — Lot 1 complet : périmètre et date

- Statut : acceptée
- Date : 27 décembre 2026
- Décideur : Moustapha, product owner titulaire. Messages écrits du 27 décembre 2026, dans la session de la tâche planifiée, consignés dans l'issue #805 :
  - « Je peux limite attendre première semaine de janvier mais je veux le lot 1 complet » ;
  - « 1 non, 2oui », réponse aux deux questions posées ensuite : (1) la collecte des positions hors service (ADR 0065) et l'alerte de circulation hors service (fin de L1-TRK-03) entrent-elles dans le lot 1 ? (2) le partage du trajet par lien SMS (L1-RID-04, issue #745) est-il réintégré ?
- Remplace (le texte des ADR citées n'est pas modifié) :
  - ADR 0052, point 1 (D1), pour la seule date du 22 décembre 2026 ;
  - ADR 0052, point 2 (D2), en entier : report de L1-PRC-02 et de L1-PAY-03 ;
  - ADR 0064, points 1 à 3 de sa décision : report de L1-DRV-03, de la fin de L1-DRV-04 et de L1-PAY-04. Son point 4 (fin de L1-TRK-03, circulation hors service) reste en vigueur.
- Remplace aussi la réponse « #745 A » du 20 décembre 2026 (report du partage du trajet par lien SMS), consignée dans l'issue #745 et dans aucune ADR.
- Inchangé : ADR 0065 (positions hors service suspendues, consigne pour les pièces des chauffeurs tenues hors plateforme) ; ADR 0070 (réserve du compte Apple au jalon G2) ; ADR 0089 (paiement Wave par QR fixe inactif par défaut) ; ADR 0052, points 3 à 10, dont D7 (pilote après le retour de congé du titulaire).
- Numérotation : 0094 était libre sur `main` et sur les branches distantes le 28 décembre 2026 (dernière ADR : 0093).
- Issues : #805 ; #745 (partage du trajet).

## Contexte

L'ADR 0052 fixait la livraison du lot 1 au 22 décembre 2026 et reportait L1-PRC-02 et L1-PAY-03. L'ADR 0064 reportait quatre autres parties, et le titulaire avait reporté le partage du trajet le 20 décembre (#745). Au 27 décembre, la date est passée et le lot n'est pas complet. Le titulaire accepte d'attendre et demande le lot 1 complet.

## Décision

1. **Périmètre : le lot 1 complet.** Toutes les stories de `docs/backlog/lot-1.md`, P0 et P1, avec leurs critères d'acceptation, sauf ce qui est exclu au point 3.
2. **Reviennent dans le lot 1** :
   - L1-PRC-02, codes promotionnels ;
   - L1-PAY-03, remboursement d'une course ;
   - L1-PAY-04, reçu de paiement ;
   - L1-DRV-03, dossier chauffeur ;
   - la fin de L1-DRV-04 : planning visible par le chauffeur et alerte de prise de service hors planning ;
   - dans L1-RID-04, le partage du trajet par lien SMS.
3. **Restent exclus et suspendus** (réponse « 1 non ») :
   - la collecte des positions hors service (critères suspendus de L1-TRK-01, ADR 0065) ;
   - l'alerte de circulation hors service (fin de L1-TRK-03, ADR 0064, point 4).

   Leur reprise demande une nouvelle décision, après une nouvelle remise de la note d'information aux chauffeurs (ADR 0065, point 1) et le traitement auprès de la CDP.
4. **Dates.** Le titulaire a écrit pouvoir attendre « limite » la première semaine de janvier. Cibles de l'équipe, qui sont des estimations :
   - code fusionné au plus tôt, cible **du 5 au 7 janvier 2027** ;
   - recette des critères de sortie du lot 1 (dossier de conception, section 11) ensuite, cible **vers le 15 janvier 2027**, avec les réserves ci-dessous.

   La cible de recette tombe après la première semaine de janvier.

## Réserves sur les dates

- **iOS (TestFlight)** : dépend de la validation du compte Apple (issue #11). La réserve de l'ADR 0070 s'applique au jalon G2, à sa nouvelle date.
- **Wave réel** : dépend de l'ouverture du compte marchand (issue #12) ; en attendant, la recette utilise un bouchon et la consigne de l'ADR 0089 reste en place (#634).
- **Terrain** : les 8 tricycles équipés ne peuvent pas être démontrés par l'équipe seule ; la recette se fait avec le téléphone d'essai et des appareils simulés.
- **Règles métier non fixées** : plusieurs stories réintégrées portent des questions ouvertes dans `lot-1.md`. Chacune doit être tranchée avant le code qui en dépend ; une réponse tardive décale la cible.

## Options écartées

- **Livrer sans les P1 reportées** (maintenir les reports des ADR 0052 et 0064 et celui du partage) : écartée par « je veux le lot 1 complet ».
- **Inclure la collecte et l'alerte hors service** : écartée par la réponse « 1 non ».

## Conséquences

- **Product owner délégué** : `docs/backlog/lot-1.md` (en-tête) et `docs/backlog/planning-lot-1.md` (section 00) mis à jour ; issues des stories réintégrées à créer ou à rouvrir ; choix ouverts posés au titulaire le jour où ils naissent. Les suites mineures, qui ne contribuent pas à un critère de sortie, sont regroupées et reportées après le lot 1.
- **Critères de sortie G2** : inchangés.
- **Architecte** : contrats à vérifier ou à compléter avant le code, dont la suppression du compte passager (L1-ACC-03), qui n'a pas de route dans le contrat 3.29.0, et la durée de validité du lien de partage, laissée ouverte dans le contrat.
- **Design** : maquettes des écrans des stories réintégrées et non commencées, et de la page ouverte par le lien de partage.
- **Back-end, mobile, back-office** : ordre de réalisation au planning, section 00.
- **Conformité** : avis sur le partage de la position avec un proche (L1-RID-04), le dossier chauffeur (L1-DRV-03, avec la CDP) et les reçus (L1-PAY-04) ; mise à jour de la note d'information des chauffeurs, du registre des traitements, du dossier CDP et, s'il le faut, de la politique de confidentialité. La consigne de l'ADR 0065, point 3, vaut tant que des pièces sont tenues hors plateforme.
- **QA** : scénarios de recette étendus aux stories réintégrées.
- **DevOps** : rien de nouveau décidé par la présente ADR.
