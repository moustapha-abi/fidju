# 0071 — Arbitrages du 27 novembre : course terminée non payée comptée comme ouverte, échéance Wave d'une course à montant dû nul, SMS d'escalade des alertes, SMS au client d'une course saisie par l'opérateur

- Statut : acceptée
- Date : 28 novembre 2026
- Décideur : Moustapha, product owner titulaire. Réponses écrites du 27 novembre 2026, données dans la session de pilotage avec l'agent `product-owner` et consignées le même jour dans les pull requests concernées : #418 (commentaires de 10 h 18 et 14 h 22), #425 (14 h 22), #291 (21 h 09), #440 (23 h 40 et 23 h 44), #444 (23 h 54, daté du 28 novembre dans le commentaire ; heure de Dakar, UTC+0).
- Remplace : ADR 0069, décision 2 (liste des statuts d'une course « ouverte »). Les décisions 1 et 3 de l'ADR 0069 restent en vigueur.
- Complète : ADR 0061 et 0062 (SMS : alphabet, expéditeur « Fidju », liste fermée et plafond quotidien), ADR 0064 (reçu par SMS reporté).
- Numérotation : 0071 était libre sur `main` et sur les branches distantes le 28 novembre 2026 (dernière ADR : 0070).
- Issues et pull requests : #413 et PR #418 (contrat 3.15.0) ; #268 et PR #425 (échéance Wave) ; #291 et PR #440 (escalade des alertes) ; #443 et PR #444 (SMS au client d'une course saisie par l'opérateur).

## Contexte

Le 27 novembre, le titulaire a répondu aux questions ouvertes de quatre pull requests. Ses réponses ont été appliquées dans le code ou le contrat et consignées dans chaque pull request, mais aucune décision ne les reprenait. La réponse 62 B change la décision 2 de l'ADR 0069 : elle demande une décision de remplacement (avis `conformite` du 27 novembre sur #418).

## Décision

### A. Course ouverte d'un passager (contrat 3.15.0, PR #418, issue #413)

1. **Question 62 : B.** Une course `TERMINEE` (terminée, pas encore payée) compte comme « course ouverte ». Seules `PAYEE` et `ANNULEE` ne le sont pas. La liste des statuts ouverts est donc : `DEMANDEE`, `RECHERCHE`, `DISPATCH_OPERATEUR`, `ACCEPTEE`, `SUR_PLACE`, `EN_COURSE`, `TERMINEE`. Le passager ne peut pas commander de nouvelle course tant que la précédente n'est pas payée. Remplace la décision 2 de l'ADR 0069 (où `TERMINEE` n'était pas active). Le sens de « course active » pour `triggerSafetyAlert` ne change pas.
2. **Question 63 : A.** Ce changement fait l'objet d'une version mineure du contrat (3.15.0).
3. **Question 64 : A.** Une course sans compte passager (course saisie par l'opérateur pour le même numéro, course hélée) n'est pas comptée comme course ouverte. Aucun rapprochement par numéro de téléphone.

### B. Échéance du paiement mobile (PR #425, issue #268)

4. **Course à montant dû nul : A.** Son échéance `mobilePaymentDeadlineAt` reste `null` (la course passe aussitôt `PAYEE`). L'agent `architecte` l'écrit au contrat.

### C. SMS d'escalade d'une alerte de sécurité non accusée (PR #440, issue #291)

5. **Numéros d'astreinte vus par l'opérateur : en clair**, en lecture seule au back-office ; la modification reste réservée à l'administrateur.
6. **Contenu** : sans position. Texte validé, avec le numéro de flotte du tricycle : « Alerte de securite non prise en charge au back-office. Une personne a declenche l'alerte pendant une course, tricycle {numéro}. Ouvrez le back-office tout de suite. » Toute l'équipe d'astreinte a accès au back-office.
7. **Échéance dépassée** (par exemple après une panne du serveur) : le SMS part quand même, dès que possible, pour toute alerte échue sans accusé de réception.
8. **Plafond quotidien** : commun aux codes de connexion, aux SMS de course et aux SMS d'escalade.
9. **Nouvelles tentatives** : espacement 1, 2, 5 puis 10 minutes au plus, sans limite tant que l'alerte reste ouverte.
10. **Envoi partiel** : aucun nouvel essai vers les autres numéros dès qu'un numéro a reçu le SMS.
11. **Doublon** : un SMS en double après une panne entre l'envoi et l'enregistrement est accepté.
12. **Alertes de test** : les alertes `SAFETY` de test encore ouvertes en recette sont accusées ou fermées avant le déploiement de la migration V48.
13. **Question 69, borne haute du délai d'escalade** : aucune.

### D. SMS au client d'une course saisie par l'opérateur (PR #444, issue #443)

14. **Étapes** : le SMS ne part qu'aux étapes Acceptée et Sur place.
15. **Réattribution** : si un chauffeur annule et qu'un autre accepte, le client reçoit un nouveau SMS « Acceptée ». Aucune transition de réattribution n'existe aujourd'hui (une annulation par le chauffeur fait passer la course à `ANNULEE`) : la règle sera réalisée avec la story qui ajoutera la réattribution.
16. **Script d'appel de l'opérateur** : rédigé par l'équipe (PR #445), fusionné avant le premier SMS réel à un client.

## Ce qui reste ouvert

- **Question 68** (levée du blocage d'une course restée impayée sans chemin de paiement) : A, aucune levée ; B, action du back-office ; C, levée au bout d'une durée. En attendant, le contrat applique A de fait. À trancher avant les données réelles.
- **Numéro de flotte de plus de 4 caractères dans le SMS d'escalade** : garder l'envoi sans numéro (code de #440) ou raccourcir le texte.
- **Questions 2 à 7, 10 et 11 du script d'appel** (#445).

## Conséquences

- Agent `architecte` : écrire au contrat les décisions 4 (échéance `null`) et 13 (question 69 close), et marquer la question 64 tranchée.
- Agent `conformite` : registres T2 et T5 (refus d'une nouvelle commande tant qu'une course reste impayée), T7 (SMS d'escalade avec le numéro de flotte, sans position) ; procédure d'astreinte : un SMS reçu ne garantit pas que toute l'équipe a été prévenue (décision 10).
- Juriste, avant les données réelles : refus d'accès au service fondé sur un état calculé (décision 1 et question 68), au regard de la loi n° 2008-12.
- Aucune autre ADR n'est modifiée.
