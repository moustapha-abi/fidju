# 0096 — Paiement Wave en ligne sur une course prévue en espèces, et expiration toujours connue de la session Wave

- Statut : acceptée.
- Date de proposition : 28 décembre 2026
- Date de décision : 28 décembre 2026
- Décideur : Moustapha, product owner titulaire. Deux réponses écrites du 28 décembre 2026, dans la session de l'exécution, consignées dans la PR #812 (commentaires « Décision du product owner titulaire ») :
  - vers 20 h 15 UTC, à la liste des choix ouverts de toutes les PR en attente : « Tout recommandé. Course gratuite : non. Expire bientôt : 30 jours. Partage : 15 min après la course, lien valable 2 h. » Pour cette ADR, « tout recommandé » vaut **choix 1, option C** (question 123 de `docs/api/README.md`) et **choix 2, option A** (question 124) ;
  - vers 20 h 47 UTC, aux quatre questions nées de l'application de ces choix : « 1A 2A 3A 4A ». Pour cette ADR, **3A** (lecture étroite du choix 1 C : les courses prévues Wave gardent la règle de la question 58, option A) et **4A** (question 125 : une session Wave en ligne a toujours une expiration, fixée par le cœur quand Wave n'en donne pas).
- Proposée par : l'architecte de l'équipe FIDJU
- Complète : ADR 0061, décision 6 (fin de service refusée tant qu'un paiement Wave est en attente), sans la modifier. Applique : ADR 0009 (paiement après la course) ; L1-PAY-02.
- Inchangé : la règle des courses prévues `WAVE` (ADR 0061, décision 6 ; délai d'attente ; question 58, option A, pour une course sans échéance) ; la règle d'Orange Money (lot 2, « Relance en Orange Money », contrat 3.8.1) ; ADR 0089 (paiement Wave par QR fixe inactif par défaut).
- Numérotation : 0096 était libre sur `main` et sur les branches distantes le 28 décembre 2026 (dernière ADR : 0095, branche `lot1/docs-adr-chaine-collecte-mesures`).
- Issue : #268 (L1-PAY-02, partie 1) ; PR #812. Contrat : 3.34.0.

## Contexte

- L'ADR 0061, décision 6, refuse la fin de service tant qu'un paiement Wave est en attente, et définit cette attente pour une course **terminée avec le paiement Wave choisi** : elle court depuis la fin de la course, pendant le délai d'attente du paiement mobile. Elle ne dit rien d'une course prévue en espèces.
- La PR #812 sert `initiateMobileMoneyPayment` (paiement Wave en ligne par session de paiement du fournisseur, `Payment.channel` `ONLINE_CHECKOUT`). Le passager d'une course prévue en espèces peut vouloir payer par Wave une fois arrivé. Sans règle, le chauffeur pourrait fermer son service pendant que ce paiement est en cours, ou le refuser.
- Une course prévue en espèces n'a pas d'échéance (`Ride.mobilePaymentDeadlineAt` à `null`) : l'échéance ne se pose qu'au passage à `TERMINEE` d'une course en mode mobile. La seule borne d'un paiement Wave en ligne `PENDING` y est donc l'expiration de la session chez Wave (`Payment.expiresAt`).
- Le cœur de la PR #812 (`586ab79e`) lit l'expiration dans la réponse de Wave (`when_expires`) ; si elle manque ou est illisible, `expiresAt` vaut `null` et la session reste en attente sans fin. Le faux fournisseur ne rend aucune expiration. Si la notification serveur de Wave n'arrive jamais et que le passager est parti sans payer, le chauffeur ne pourrait fermer qu'en déclarant un encaissement en espèces qu'il n'a pas reçu, ce que l'ADR 0061 interdit (« aucun encaissement n'est jamais déclaré à la place du chauffeur »). Avis `conformite` sur la PR #812 : option A.
- Durée documentée d'une session Wave : « By default, checkout sessions expire 30 minutes after their creation » (documentation officielle de l'API Checkout de Wave, consultée le 15 novembre 2026, relevée dans `docs/backlog/actions/L0-H3-gestes-wave-13-novembre.md`, section 10). Aucune ADR, aucun réglage du cœur et aucune autre source du dépôt ne fixe d'autre durée. Le délai d'attente du paiement mobile (question 58, `mobilePaymentTimeoutSeconds`) n'a pas de valeur : il est un paramètre d'administration encore à saisir par le titulaire (ADR 0009, ADR 0061), et il ne s'applique pas à une course prévue en espèces.

## Décision

1. **Paiement Wave en ligne sur une course prévue en espèces** (question 123, option C). `initiateMobileMoneyPayment` accepte une course `TERMINEE` quel que soit son mode prévu, `CASH` compris. Le mode prévu (`Ride.paymentMethod`) n'est pas modifié, et la course reste sans échéance (`mobilePaymentDeadlineAt` à `null`).
2. **Fin de service refusée pendant ce paiement.** Une course `TERMINEE` dont le mode prévu n'est pas `WAVE` a un paiement Wave en attente, au sens de l'ADR 0061, décision 6, quand, à l'heure du serveur, son **dernier** paiement mobile est un paiement Wave en ligne (`Payment.method` `WAVE`, `Payment.channel` `ONLINE_CHECKOUT`) `PENDING` dont la session n'est pas expirée (heure du serveur antérieure à `Payment.expiresAt`). La fermeture du service est alors refusée (`closeShift`, `closeShiftByManager` : `409 WAVE_PAYMENT_PENDING`), et la course est désignée dans `pendingWaveRides` avec `mobilePaymentDeadlineAt` à `null`.
3. **Début et fin de l'attente.** Sans délai d'attente, l'attente commence à l'initiation, pas à la fin de la course : tant que le passager n'a lancé aucun paiement en ligne, la course prévue en espèces ne bloque pas la fermeture. Elle cesse au premier de ces événements :
   - succès du paiement (`SUCCEEDED`) ;
   - échec ou abandon (`FAILED`, `CANCELLED`) ;
   - expiration de la session (`EXPIRED`, ou heure du serveur atteignant `Payment.expiresAt` même si le paiement n'est pas encore passé `EXPIRED`) ;
   - encaissement en espèces par le chauffeur (`recordCashPayment`), qui annule le paiement en ligne ;
   - déclaration par le QR fixe du marchand (`declareWaveQrPayment`), qui l'annule de même.

   Comme dans l'ADR 0061, aucun encaissement n'est déclaré à la place du chauffeur.
4. **Lecture étroite** (réponse 3A). Seul ce cas s'ajoute. Une course prévue `WAVE` garde la règle de l'ADR 0061, décision 6 (attente pendant le délai d'attente depuis la fin de la course) ; sans échéance, elle garde la réponse A à la question 58 (pas d'attente, fermeture permise, le paiement `PENDING` suit son cours). Un paiement Wave `PENDING` d'une course prévue `WAVE`, après son échéance ou sans échéance, ne bloque donc pas la fermeture. Orange Money garde sa règle.
5. **Wave non configuré** (question 124, option A). Tant qu'aucun fournisseur Wave n'est configuré dans le déploiement du cœur (état par défaut), l'initiation Wave est refusée par `422 PAYMENT_PROVIDER_NOT_AVAILABLE`, avant tout appel au fournisseur, sans rien écrire.
6. **Une session Wave en ligne a toujours une expiration** (question 125, réponse 4A). `Payment.expiresAt` est renseigné sur tout paiement Wave en ligne créé par `initiateMobileMoneyPayment` :
   - l'expiration donnée par Wave à la création de la session (`when_expires`), si elle est présente et lisible ;
   - sinon, une expiration fixée par le cœur : **heure du serveur à la création de la session plus la durée par défaut**. La durée par défaut est un réglage technique du cœur, valeur **30 minutes**, reprise de la durée par défaut d'une session documentée par Wave (« By default, checkout sessions expire 30 minutes after their creation », `docs/backlog/actions/L0-H3-gestes-wave-13-novembre.md`, section 10). Elle n'est pas un paramètre d'administration. Une autre valeur demande une nouvelle décision du titulaire.

   Le faux fournisseur suit la même règle. Les fins de l'attente du point 3 restent possibles avant cette heure. Une session expirée chez FIDJU qui serait confirmée plus tard par Wave est un cas de la PR de la notification serveur (confirmation tardive), hors de cette ADR.

## Options écartées

- **Question 123, option A** (initiation acceptée, fermeture permise) : le chauffeur partirait pendant que le passager paie ; écartée par « tout recommandé ».
- **Question 123, option B** (initiation refusée sur une course en espèces) : écartée par « tout recommandé ».
- **Lecture large du choix 1 C** (bloquer aussi tout paiement Wave `PENDING` d'une course prévue `WAVE` après son échéance ou sans échéance) : elle remplacerait la réponse A à la question 58 ; écartée par la réponse 3A.
- **Question 124, option B** (`502 PAYMENT_PROVIDER_ERROR`) : écartée par « tout recommandé ».
- **Question 125, option B** (pas de borne quand Wave ne donne pas d'expiration) : écartée par la réponse 4A (risque d'encaissement fictif, avis `conformite`).

## Conséquences

- **Contrat 3.34.0** (PR #812) : questions 123, 124 et 125 tranchées dans `docs/api/README.md` ; `Payment.expiresAt` toujours renseigné pour un paiement Wave en ligne, et `initiateMobileMoneyPayment` décrit l'expiration fixée par le cœur. Aucune route, aucun champ, aucun code d'erreur nouveau.
- **Back-end** (`payment`) :
  - quand la passerelle (réelle ou faux fournisseur) ne rend pas d'expiration, ou la rend illisible, écrire `expires_at` à l'heure du serveur de la création plus la durée par défaut ;
  - réglage technique de la durée par défaut dans `fidju.payment.wave.checkout`, valeur 30 minutes dans `application.yml`, contrôlé strictement positif au démarrage ;
  - aucun paiement Wave en ligne `PENDING` sans expiration après cette PR (contrainte de base de données si la migration de la PR le permet) ;
  - tests : expiration de Wave reprise, expiration absente ou illisible remplacée par la durée par défaut, fermeture du service permise à l'heure atteinte.
- **App passager et app chauffeur** : rien de nouveau ; `expiresAt` peut être affiché comme borne de l'attente.
- **Conformité** : avis de l'agent `conformite` sur le dernier état de la PR #812 (`validation-humaine`, paiement).
- **Limite** : si Wave raccourcit ou allonge un jour sa durée par défaut sans renvoyer `when_expires`, la borne du cœur s'en écarte. Elle reste une borne de l'attente du chauffeur, pas la vérité du paiement : un paiement confirmé par Wave après cette heure relève de la PR de la notification serveur.
