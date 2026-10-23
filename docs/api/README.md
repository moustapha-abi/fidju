# Contrat d'API FIDJU

Ce dossier contient le contrat d'API v1, qui couvre les stories du lot 1 (`docs/backlog/lot-1.md`) et elles seules. Le code suit le contrat, pas l'inverse : aucune route n'est codée côté back-end, mobile ou back-office avant d'y figurer.

| Fichier | Contenu |
| --- | --- |
| `openapi.yaml` | Routes REST sous `/api/v1` (OpenAPI 3.1) |
| `websocket.md` | Temps réel : point de connexion `/ws` (STOMP), destinations, messages, autorisations, reconnexion |

## Comment lire le contrat

- **Ouvrir le fichier** dans un afficheur OpenAPI, par exemple `npx @redocly/cli preview-docs docs/api/openapi.yaml`, ou l'importer dans Swagger Editor. La description générale (`info.description`) pose les conventions communes : montants, dates, points, rôles, idempotence, erreurs, pagination.
- **Un tag par module** Spring Modulith : `account`, `fleet`, `driver`, `tracking`, `pricing`, `ride`, `dispatch`, `payment`, `safety`, `notification`. La description du tag `ride` contient le tableau des transitions de statut et l'opération qui porte chacune.
- **Rôles** : l'extension `x-roles` de chaque opération liste les rôles autorisés. Une liste vide signale une route publique (connexion par SMS, lien de partage, notifications des fournisseurs de paiement).
- **Idempotence** : les opérations appelées depuis les apps mobiles exigent l'en-tête `Idempotency-Key` (paramètre `IdempotencyKeyRequired`) ; les autres l'acceptent (`IdempotencyKeyOptional`).
- **Erreurs** : format `Problem` (RFC 9457) avec un `code` métier ; la liste des codes et leur statut HTTP est dans la description du schéma `ErrorCode`.
- **Génération de clients** : les identifiants (`operationId`, schémas, champs) sont en anglais et stables ; ils servent de noms aux méthodes et classes générées.

### Correspondance avec les parcours clés (section 2 du dossier)

| Parcours | Opérations principales |
| --- | --- |
| 1. Commande par le passager | `requestOtp`, `verifyOtp`, `searchPlaces`, `createPriceEstimate`, `createPassengerRide`, `getRide`, `initiateMobileMoneyPayment`, `rateRide` ; WebSocket `/topic/rides/{rideId}/…` |
| 2. Commande par l'opérateur | `createPriceEstimate`, `createOperatorRide`, `listUnassignedRides`, `assignRideManually`, `cancelRide` |
| 3. Course hélée | `createHailedRide`, `setRideDropoff`, `completeRide`, `recordCashPayment` |
| 4. Prise de service | `getCurrentShift`, `openShift`, `submitPositions` |
| 5. Fin de service | `closeShift`, `getShiftSummary`, `createCashHandover`, `validateCashHandover` |
| 6. Incident | `triggerSafetyAlert`, `acknowledgeAlert` ; WebSocket `/topic/alerts` |
| 7. Usage hors service | `createZone`, `listAlerts` (sortie de zone pendant un service) ; voir la question ouverte 12 |

## Vérifier le contrat

```
pip install openapi-spec-validator
openapi-spec-validator docs/api/openapi.yaml

npx @redocly/cli@1.34.3 lint docs/api/openapi.yaml
```

Les deux commandes doivent passer sans erreur avant toute fusion.

## Règles d'évolution

1. **Pull request dédiée.** Toute modification du contrat (`openapi.yaml` ou `websocket.md`) passe par une pull request qui ne contient que cette modification, relue par l'architecte. Le code qui l'implémente suit dans des pull requests séparées.
2. **Versionnement.** Le numéro `info.version` suit le versionnement sémantique.
   - Correctif (`1.0.x`) : description, exemple, faute, sans effet sur les échanges.
   - Mineure (`1.x.0`) : ajout compatible — nouvelle route, nouveau champ facultatif en entrée, nouveau champ en sortie (y compris toujours présent et déclaré dans `required` d'un schéma de réponse, comme `Ride.revision` en 1.1.0), nouvelle valeur d'énumération en sortie, nouveau code d'erreur, nouveau type de message WebSocket. Les clients ignorent les champs, valeurs et types inconnus.
   - Majeure : suppression ou renommage d'une route, d'un champ ou d'une valeur, champ d'entrée rendu obligatoire, champ de sortie existant rendu facultatif ou nullable, changement de type ou de sens. Elle crée un nouveau préfixe (`/api/v2`) ; l'ancienne version reste servie le temps que les apps installées soient mises à jour.
3. **Identifiants figés.** Un `operationId`, un nom de schéma ou de champ publié ne change pas sans version majeure.
4. **Pas de route spéculative.** Une route n'entre dans le contrat que si une story du lot en cours la demande. Les éléments du lot 2 déjà modélisés (Orange Money) sont signalés comme tels dans leur description.
5. **Questions ouvertes.** Un paramètre métier non arbitré n'est jamais figé dans le contrat : il devient un paramètre d'administration ou de configuration, et il est listé ci-dessous jusqu'à sa décision.
6. **Sujets sensibles.** Une pull request qui touche à l'authentification, au paiement, aux données personnelles ou aux positions porte le label `validation-humaine`.

## Questions ouvertes du contrat

Valeurs et règles absentes des documents de référence. Le contrat les rend configurables ou les laisse ouvertes ; aucune valeur par défaut n'y est fixée.

Question tranchée : la règle de tarif (L0-H1) est fixée par l'ADR 0007, tarif unique de 500 FCFA par course quels que soient le nombre de passagers et la distance dans la zone de service. Le montant reste un paramètre d'administration (`updateFare`, historique par `listFareHistory`).

**Arbitrages produit**

1. **Moment du paiement mobile** (L1-PAY-02) : avant ou après la course. Les statuts de course qui autorisent `initiateMobileMoneyPayment` sont une configuration serveur.
2. **Statuts de véhicule** : `ACTIVE`, `MAINTENANCE`, `RETIRED` sont proposés, à valider.
3. **Création de la remise de caisse** : par le chauffeur depuis la tablette à la fin du service, par le gestionnaire, ou automatiquement à la fermeture du service. Le contrat autorise le chauffeur et le gestionnaire à la créer.
4. **Notation par le chauffeur** : le dossier prévoit une notation mutuelle, la story L1-SAF-02 parle d'un signalement du passager par le chauffeur. Le contrat permet les deux (`rateRide` et `reportRideIssue` pour le chauffeur).
5. **Langues** au-delà du français et du wolof (diola, mandinka) : l'énumération `Language` s'étendra par version mineure.

**Paramètres à fixer (configuration ou administration)**

6. **Code SMS** (L1-ACC-01) : longueur, durée de validité, délai avant renvoi, nombre de tentatives, durée du blocage, limites de demandes par numéro. À fixer avec la conformité.
7. **Attribution** (L1-DSP-01) : valeurs de départ du rayon, du délai de réponse et du nombre de tentatives (`DispatchSettings`), calibrées pendant le pilote.
8. **Suivi** (L1-TRK-01, L1-TRK-02) : cadences d'envoi au repos et en course, délai de la tablette silencieuse, taille maximale d'un lot (`TrackingSettings`).
9. **Alerte de sécurité** (L1-SAF-01) : délai sans accusé de réception avant le SMS d'escalade et numéros destinataires (`SafetySettings`).
10. **Durées de validité** : estimation de prix, lien de partage du trajet (et son expiration à la fin de la course), conservation des clés d'idempotence, session de paiement Wave.
11. **WebSocket** : battements de cœur STOMP, délais de reconnexion des applications.

**Écarts et contradictions à trancher**

12. **Circulation hors service** : le parcours 7 et le module flotte prévoient une alerte de circulation hors service, mais L1-TRK-01 impose que la tablette n'envoie rien hors service, et L1-TRK-03 ne couvre que la sortie de zone pendant un service. Le type d'alerte `OFF_DUTY_MOVEMENT` est réservé, sans source de détection au lot 1.
13. **Connexion du chauffeur sur la tablette** : code SMS selon la section 8 du dossier, « identifiant » selon L1-ACC-02. Le contrat laisse le mode d'authentification à Keycloak et ne crée pas de route dédiée.
14. **Éléments du dossier (section 3) absents des stories du lot 1**, donc hors du contrat v1 : codes promotionnels, remboursement, reçu de paiement, dossier chauffeur (pièce d'identité, photo), planning des services, entretien des véhicules, traitement des signalements par le support. Le contrat v1 garde le numéro de permis et le matricule du chauffeur.
15. **Zones interdites** : le type de zone `FORBIDDEN` existe dans le modèle de données (section 5) mais aucune story n'en définit le traitement.

**Choix techniques à acter**

16. **Émission des jetons après le code SMS** : mécanisme Keycloak (échange de jeton ou authentificateur dédié), à fixer par ADR. Le cœur ne signe jamais de jeton.
17. **Remise des identifiants initiaux** des comptes back-office et chauffeurs (courriel d'action Keycloak, mot de passe temporaire).
18. **Format des identifiants** : UUID v7 ou équivalent, décidé par l'ADR de la story L0-02 ; le contrat déclare seulement `format: uuid`.
19. **Signatures des fournisseurs de paiement** : format exact de l'en-tête `Wave-Signature` et mécanisme Orange Money (lot 2), à confirmer avec leur documentation marchande (L0-H3).
20. **Adresses des serveurs** de recette et de production, et adresse de base des liens de partage.
