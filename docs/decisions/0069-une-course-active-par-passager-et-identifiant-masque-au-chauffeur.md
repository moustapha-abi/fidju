# 0069 — Une seule course active par passager, identifiant du compte passager masqué dans les vues du chauffeur

- Statut : acceptée
- Date : 23 novembre 2026
- Décideur : Moustapha, product owner titulaire. Décisions du 23 novembre 2026, consignées dans l'issue #413 : option A aux deux questions de l'avis de la conformité sur la PR #409 (options écartées : B et C à la question 1 ; B à la question 2).
- Complète : L1-RID-01 (commande depuis l'app passager), L1-RID-04 (suivi et cycle de vie de la course), registre des traitements T2 (`docs/conformite/registre-traitements.md`).
- Numérotation : 0068 est pris par la proposition de la PR #412, non fusionnée au 23 novembre 2026. Cette ADR prend 0069.
- Source : avis de l'agent `conformite` sur la PR #409 (`createPassengerRide`, L1-RID-01, issue #287) ; issue #413.

## Contexte

La PR #409 livre la route `createPassengerRide`. L'avis de la conformité a posé deux questions.

1. Avec des clés d'idempotence différentes, un même compte pouvait commander plusieurs courses à la suite et occuper les 8 chauffeurs du pilote (risque OWASP API6, accès sans limite à un flux métier sensible).
2. Les vues du chauffeur (`getRide`, réponses rejouées, `listRideEvents`) exposaient l'identifiant du compte passager. Le registre T2 ne prévoit pour le chauffeur attribué que le prénom du passager.

## Décision

1. **Une seule course active par passager.** `createPassengerRide` refuse une nouvelle commande avec un code 409 tant que le passager a une course active. Aucune course n'est créée dans ce cas. Options écartées : limite de débit (B) ; rien au pilote (C).
2. **Course active** : lecture des critères de l'issue #413, à confirmer par le titulaire (voir « Ce qui reste ouvert »). Les statuts `TERMINEE`, `PAYEE` et `ANNULEE` ne sont pas actifs. Liste proposée, appliquée jusqu'à la réponse du titulaire : `DEMANDEE`, `RECHERCHE`, `DISPATCH_OPERATEUR`, `ACCEPTEE`, `SUR_PLACE`, `EN_COURSE`. Ce sens est propre à la règle de commande ; il ne change pas celui de `triggerSafetyAlert` (`ACCEPTEE`, `SUR_PLACE`, `EN_COURSE`). L'architecte choisit un terme distinct dans le contrat.
3. **Identifiant du compte passager masqué au chauffeur.** Aucune réponse ni aucun message destiné au chauffeur (rôle `DRIVER`) ne porte l'identifiant du compte passager. Sont concernés, sans que la liste soit limitative : `PassengerSummary.id` dans l'objet `Ride` rendu par `getRide`, par les transitions du chauffeur (`markRideArrived`, `startRide`, `setRideDropoff`, `completeRide`, `cancelRide`), par `acceptDispatchOffer` et par leurs réponses rejouées ; le même champ dans les messages WebSocket reçus par le chauffeur (`/topic/rides/{rideId}/status`, `RIDE_ASSIGNED`) ; `passenger.id` dans l'alerte rendue par `triggerSafetyAlert` ; `actor.userId` des événements dont l'auteur est le passager dans `listRideEvents`. L'agent `architecte` vérifie le reste du contrat. Le prénom reste visible, comme le prévoit le registre T2. Option écartée : garder l'identifiant et l'écrire au registre (B).

## Conséquences

- `docs/backlog/lot-1.md` : critères ajoutés à L1-RID-01 ; renvoi à L1-RID-01 et à cette ADR ajouté dans L1-RID-04 pour le masquage ; mention de l'ADR dans l'en-tête du lot.
- Agent `architecte` : décrire le code 409 de `createPassengerRide` dans `docs/api/openapi.yaml` ; décrire les vues du chauffeur sans `PassengerSummary.id` ni `actor.userId` du passager ; vérifier les schémas partagés entre rôles ; code d'erreur propre au refus, distinct de `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`. `/topic/rides/{rideId}/status` est partagé entre le passager, le chauffeur et le back-office : décrire comment le message reçu par le chauffeur est filtré.
- Agent `backend` : contrôle de la course active à la création, sans effet sur une requête rejouée avec la même `Idempotency-Key` ; masquage pour le rôle `DRIVER` dans toutes les réponses et tous les messages listés à la décision 3 ; règle garantie aussi pour deux commandes simultanées avec des clés différentes (contrainte en base ou verrou, à proposer par l'architecte pour le modèle de données) ; test de concurrence ; tests des critères de L1-RID-01. La PR #409 est fusionnée : à livrer dans une PR qui la suit (issue #413), après le contrat.
- Agent `mobile` : message en français à l'app passager quand la commande est refusée en 409 (texte à proposer à l'agent `design`).
- Agent `conformite` : registre T2 à mettre à jour. Ajouter aux mesures de sécurité la règle d'une seule course active (OWASP API6) et le masquage de l'identifiant du compte passager dans les vues du chauffeur. Reprendre aussi les suites de l'avis sur la PR #409 : ajouter `rides.passenger_id` aux données, et la conservation fixée par l'ADR 0063 (anonymisation 12 mois après la création, identifiant du compte passager gardé jusqu'à la suppression à l'échéance comptable).

## Ce qui reste ouvert

- **Statuts comptés comme actifs.** La liste de la décision 2 découle des critères de l'issue #413. Le titulaire confirme-t-il cette liste ? En particulier : une course `TERMINEE` non encore payée bloque-t-elle une nouvelle commande ? Cette ADR ne tranche pas ; elle suit les critères de l'issue, qui la classent comme non active.
- **Message au passager** refusé en 409 : texte à rédiger (français seul, ADR 0057).
