# Revue conformité a posteriori — contrat d'API v1

Agent `conformite` · 23 octobre 2026 · avis préparatoire, à valider par le product owner et un juriste ; il ne remplace pas la relecture humaine.

## Périmètre

- PR #2 « Contrat d'API v1 du lot 1 », label `validation-humaine`, fusionnée sans revue `conformite` (commit de fusion `94d403d`).
- Revu sur `origin/main` au commit `13ed44f` ; `docs/api/` et `docs/decisions/` y sont identiques à `94d403d`.
- Fichiers : `docs/api/openapi.yaml` (1.0.0), `docs/api/websocket.md`, `docs/api/README.md`, `docs/decisions/0007-tarif-unique-500-fcfa.md`.
- Référentiels : `CLAUDE.md`, dossier de conception (section 8), ADR 0001 à 0007, `docs/backlog/lot-0.md`, `docs/backlog/lot-1.md`, OWASP API Security Top 10 (2023).
- Hors périmètre : les deux remarques Codex sur `websocket.md` (ordre de reconnexion, jeton de version), en cours de correction par l'architecte.

## Constats

### Bloquant avant mise en production

| # | Emplacement | Constat et impact | Règle |
| --- | --- | --- | --- |
| B1 | `listRides`, `getRide`, `listRideEvents`, `listRidePayments` (x-roles `OPERATOR`, `FLEET_MANAGER`, `SUPPORT`) ; `websocket.md` 3.4 et 3.5 | Opérateur et gestionnaire lisent tout l'historique des courses (départ, arrivée, positions des événements, numéro du passager), sans limite de durée, avec filtre `customerPhone`. Le dossier réserve l'historique de trajet au passager et au support habilité. Contradiction entre sources : signalée, non tranchée. | Dossier §8 « Minimisation » ; `CLAUDE.md` « Sources de vérité » |
| B2 | Description générale, section « Idempotence » ; `verifyOtp` (`IdempotencyKeyRequired`) | Le serveur mémorise le corps de réponse avec la clé ; pour `verifyOtp`, ce corps est un `TokenResponse` (jeton d'accès et de renouvellement). Les jetons sont stockés au repos et réémis à chaque rejeu pendant la durée de conservation des clés (non fixée). | `CLAUDE.md` « Secrets » ; OWASP API2 |
| B3 | `requestOtp`, `verifyOtp` ; README question 6 | Le périmètre du blocage n'est pas défini (par `otpRequestId` ou par numéro) : si le blocage suit la demande, une nouvelle demande relance les essais. Les limites sont « par numéro » seulement : aucune limite par adresse IP ou globale contre l'envoi massif de SMS payants. | L1-ACC-01 ; OWASP API2, API4 |
| B4 | `receiveWaveWebhook`, `securitySchemes.waveSignature` | Le contrat impose la signature HMAC et le dédoublonnage par identifiant d'événement, mais pas le rapprochement de l'événement avec le paiement (identifiant de session, montant égal à `amountXof`, devise XOF) ni de fenêtre d'horodatage contre le rejeu. Un événement valide d'une autre session pourrait faire passer une course à `PAYEE`. Le format de signature reste à confirmer (L0-H3). | Dossier §7 ; L1-PAY-02 ; OWASP API8, API10 |
| B5 | Contrat entier (aucune route) | Pas de droit d'accès ni de suppression du compte passager, alors que le compte naît dans l'app (`verifyOtp`). Requis par le dossier, et l'App Store exige que la suppression puisse être lancée depuis l'app (règle 5.1.1(v)). Aucune story du lot 1 ne le couvre : décision de périmètre. | Dossier §8 « Droits » ; ADR 0005 |

### À corriger au lot 1

| # | Emplacement | Constat et impact | Règle |
| --- | --- | --- | --- |
| C1 | `getCashHandover`, `listRideEvents`, `listRidePayments`, `createRideShareLink`, `changeRidePaymentMethod`, `setRideDropoff`, `completeRide`, `rateRide`, `reportRideIssue` | Ces descriptions ne précisent pas la restriction « ses propres données » pour `PASSENGER` ou `DRIVER`, alors que la convention du contrat dit que c'est la description qui la précise. En l'état, n'importe quel passager ou chauffeur peut lire ou modifier la ressource d'autrui (BOLA). | Description générale « Sécurité et rôles » ; OWASP API1 |
| C2 | `openShift` (`ShiftOpen.vehicleId`), `submitPositions` (`PositionBatch.shiftId`, `PositionPoint.source`) | Le véhicule, le service et la source `TABLET` sont déclarés par le client. Rien n'impose que le service soit celui de l'appelant, ni que l'appel vienne de la tablette du véhicule. Un compte chauffeur sur un autre appareil peut ouvrir un service et injecter des positions. | ADR 0003 ; L1-TRK-01 ; OWASP API1, API3 |
| C3 | `PassengerSummary`, `getRide`, `websocket.md` 3.4 | Le chauffeur voit le numéro du passager de `ACCEPTEE` à `TERMINEE`. Si le paiement mobile échoue, une course peut rester `TERMINEE` sans limite et le numéro reste visible. | `CLAUDE.md` « Données personnelles » ; dossier §8 |
| C4 | `Alert.passenger.phoneNumber` ; `/topic/alerts` ; `listAlerts` | Le numéro et la position du passager d'une alerte `SAFETY` sont diffusés à `FLEET_MANAGER`, `SUPPORT` et `ADMIN`, et restent consultables sans limite de durée. L1-SAF-01 ne prévoit que l'opérateur. | Dossier §8 « Minimisation » |
| C5 | `/topic/fleet/positions`, `listLatestVehiclePositions`, `getLatestVehiclePosition` (`SUPPORT`, `ADMIN`) ; `/topic/rides/{rideId}/driver-position` (`SUPPORT`) | Pendant une course, la position du véhicule est celle du passager. `SUPPORT` et `ADMIN` suivent la flotte en direct sans finalité dans une story du lot 1. `ADMIN` est autorisé sur les positions de la flotte mais pas sur les courses (tableau section 4). | Dossier §8 ; L1-TRK-01 |
| C6 | `RideEvent.position`, `RideCancellation.position`, `RideTransition.position` | La position transmise par l'appareil du passager lors d'une annulation apparaît dans les événements lus par le chauffeur. | Minimisation, dossier §8 |
| C7 | `getRide`, `listRideEvents`, `listRidePayments`, `getAlert`, `listAlerts`, `websocket.md` section 4 | La journalisation d'accès n'est écrite que pour `SUPPORT` sur `listRides` et le WebSocket. Le dossier exige un journal d'audit de l'accès aux trajets d'un passager, sans le limiter au support. | Dossier §8 « Journal d'audit » |
| C8 | `listRides`, paramètre `customerPhone` en requête ; `getSharedRide`, `shareToken` dans le chemin | Le numéro complet et le jeton de partage figurent dans l'URL, donc dans les journaux d'accès (proxy, Loki). | `CLAUDE.md` « Journaux » |
| C9 | `getSharedRide`, `SharedRideView`, `RideShareLink` | L'entropie du jeton n'est pas fixée (`minLength: 16`). La vue publique expose départ et arrivée (domicile possible) ; l'expiration à la fin de la course reste une question ouverte (question 10). | OWASP API2, API3 |
| C10 | Réponses `429` déclarées seulement sur `requestOtp`, `verifyOtp`, `createRideShareLink`, `getSharedRide` | Pas de limitation de débit déclarée sur les routes authentifiées coûteuses (`searchPlaces`, `createPriceEstimate`, `submitPositions`, `triggerSafetyAlert`). `createRideShareLink.recipientPhone` envoie un SMS à un numéro libre, sans plafond par course. | OWASP API4, API6 |

### Remarque

| # | Emplacement | Constat |
| --- | --- | --- |
| R1 | Contrat entier | Points vérifiés conformes : montants `int64` en XOF partout ; pas de donnée de carte ni de compte mobile money (seulement `providerReference`) ; secret de webhook lu dans l'environnement ; `Problem.detail` sans code, jeton ni donnée de paiement ; code SMS jamais journalisé ni renvoyé ; positions rejetées hors période de service ; pas de position du chauffeur pour le passager hors `ACCEPTEE`–`EN_COURSE` ; aucun numéro dans `DispatchOffer` ni `SharedRideView` ; trames `SEND` refusées ; `404` pour la ressource d'autrui. |
| R2 | Contrat entier | Aucune durée de conservation des positions n'est fixée ni référencée (L0-H8 ouverte). D'autres durées sont aussi ouvertes : clés d'idempotence (avec corps de réponse contenant des données personnelles), demandes de code SMS, alertes, liens de partage. Toutes sont à reporter dans le registre des traitements. |
| R3 | `OperatorRideCreate.customerPhone`, `RideShareLinkCreate.recipientPhone`, `SafetySettings.escalationPhoneNumbers` | Trois catégories de personnes sans compte (client par téléphone, destinataire du lien, contact d'escalade) : à reporter dans le registre et le dossier CDP, avec leur mode d'information. |
| R4 | `registerPushDevice` | « Une installation rattachée à un autre utilisateur lui est réattribuée » : avec l'`installationId` d'un tiers, un utilisateur détourne ses notifications. Il faut lier l'installation au jeton FCM. |
| R5 | `websocket.md` 3.4, exemple `PAYMENT_STATUS_CHANGED` | `amountXof: 0` sur un paiement Wave `FAILED`, alors que le champ vaut « montant payé ou demandé ». `Payment.amountXof` et `Ride.announcedPriceXof` acceptent `0`. |
| R6 | `receiveOrangeMoneyWebhook` | Route publique du lot 2 présente dans le contrat v1 : elle ne doit pas être exposée en production au lot 1. |

## Questions à arbitrer par le product owner

1. Historique des courses (B1) : quelle profondeur pour `OPERATOR` et `FLEET_MANAGER` ? Recommandation : opérateur limité aux courses actives et du jour ; gestionnaire limité aux courses d'un service, sans numéro du passager ; support pour tout l'historique, avec journal.
2. Droits d'accès et suppression du compte passager (B5) : ajouter une story au lot 1 ? Recommandation : oui, avant la soumission à l'App Store.
3. Paramètres du code SMS (B3, question 6 du README) : recommandation de départ, à valider : 6 chiffres, 5 minutes de validité, 5 essais, blocage du numéro 15 minutes, 3 demandes par numéro et par heure, plafonds par adresse IP et global.
4. Visibilité du numéro du passager (C3) : recommandation : de `ACCEPTEE` à la fin de `EN_COURSE`, avec au plus 30 minutes après `TERMINEE`.
5. Suivi en direct de la flotte (C5) : recommandation : retirer `SUPPORT` et `ADMIN` au lot 1. **Tranché le 5 novembre 2026** par le product owner titulaire (#123, ADR 0043) : `SUPPORT` et `ADMIN` gardent le suivi en direct (rôles du contrat 3.3.0) ; la recommandation n'est pas retenue. Registre T3 et note d'information des chauffeurs mis à jour.
6. Authentification du chauffeur liée à la tablette (C2, question 13 du README) : recommandation : connexion seulement par le client Keycloak de l'app en mode kiosque, avec tablette enregistrée par le MDM.
7. Durée de conservation des positions (L0-H8, R2) : recommandation à valider par un juriste : 3 mois pour les points bruts, au-delà agrégats sans identifiant ; position liée à une course conservée avec la course.

## Conclusion

Le contrat est acceptable pour démarrer le lot 1, sous trois conditions :

- B2, B3, C1 et C2 sont corrigés dans le contrat, par une pull request de l'architecte, avant le codage de L1-ACC-01, L1-TRK-01 et des routes concernées ;
- B1, B4 et B5 sont levés avant la mise en production ;
- les questions 1, 2, 3 et 7 sont arbitrées avant la recette du lot 1.

La fusion de la PR #2 sans revue `conformite` est un écart à la définition de « terminé » de `CLAUDE.md`.

## Suivi

- 5 novembre 2026 : C5 tranché par le product owner titulaire (#123, ADR 0043), voir la question 5. Le même arbitrage porte sur le constat B3/F4 des avis sur les PR #193 et #194 (tricycle hors service affiché, grisé, à la dernière position de son dernier service) ; ce constat est distinct du constat B3 de la présente revue (code SMS), qui n'est pas concerné.
