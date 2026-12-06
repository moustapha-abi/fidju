# App chauffeur FIDJU

Application Flutter pour le téléphone Android 10+ fixé au tricycle (nom technique : « tablette », ADR 0056 et 0058), en portrait et en mode kiosque. Mise en route, lancement et vérifications : voir `../README.md`.

## Course acceptée : « Vers le passager » et « Sur place » (L1-RID-04, première partie chauffeur)

Dossier `lib/features/ride/` : lecture de la course par `getRide`, « Je suis arrivé » (`markRideArrived`) puis « Démarrer la course » (`startRide`), tous deux par la file locale du socle avec `Idempotency-Key`. Le statut affiché est toujours celui que le cœur a rendu : sans réponse, l'action est seulement enregistrée sur le téléphone.

- `RideScreen(rideId: ...)` prend l'identifiant de la course en paramètre : aucune route du contrat ne sert la course en cours (`getCurrentShift` rend le service), la réception de `RIDE_ASSIGNED` par le WebSocket viendra dans une partie suivante. L'écran n'est pas encore branché au routeur.
- « Appeler le passager » (ADR 0019), « Annuler la course » et « Passager absent : annuler » ne sont pas livrés (motifs d'annulation non tranchés) ; la carte non plus.
- `rideGatewayProvider` donne l'accès au cœur ; par défaut il lit `outboxApiClientProvider` et `outboxRepositoryProvider` du socle. Les tests le remplacent par un faux.
- Captures : `flutter test test/features/ride/ride_captures_test.dart --dart-define=FIDJU_CAPTURE=true --update-goldens` (ou l'action `captures-tests` de `mobile-outillage.yml`), vers `docs/design/captures/2026-12-05-chauffeur-course-vers-passager/`.

## Ouverture du service (L1-DRV-01, première partie)

Dossier `lib/features/service/` : accueil « Hors service », contrôle avant service, kilométrage de début, envoi de `openShift` par la file locale du socle, puis « Disponible ».

- `ServiceScreen` est l'écran de ce parcours ; la route `/` le montre sous `SessionGate` (l'accueil provisoire `HomeScreen` est supprimé).
- `shiftGatewayProvider` donne l'accès au cœur ; par défaut il lit `outboxApiClientProvider` et `outboxRepositoryProvider` du socle, que l'app fournit avec la session. Les tests le remplacent par un faux.
- Captures : `flutter test test/features/service/service_captures_test.dart --dart-define=FIDJU_CAPTURE=true --update-goldens` (ou l'action `captures-tests` de `mobile-outillage.yml`), vers `docs/design/captures/2026-12-05-chauffeur-prise-service/`.

## Fermeture du service (L1-DRV-01, partie fermeture)

Depuis « Disponible », « Fermer mon service » ouvre le kilométrage de fin (même pavé et même avertissement au-delà de 300 km que l'ouverture, jamais de refus local), puis envoie `closeShift` par la file locale (`POST /api/v1/driver/shifts/{shiftId}/close`, `Idempotency-Key`, chemin réel passé à `OutboxRepository.enqueue(path:)`).

- `CloseController` (`close_controller.dart`) tient les états : saisie, avertissement, envoi, fermeture enregistrée sur le téléphone (sans réseau), refus du cœur (`409 RIDE_IN_PROGRESS`, `409 WAVE_PAYMENT_PENDING`, `404`, `422`), état incertain (« Actualiser » relit `getShiftSummary`), puis service fermé. « Service fermé », la remise de caisse et la déconnexion n'ont lieu que sur la réponse du cœur (`200` lisible dont le `shiftId` est celui du service, ou relecture « fermé ») ; le chauffeur ne saisit aucun montant de remise. Le récapitulatif d'un autre service est traité comme un état incertain.
- Le résultat tardif d'une fermeture restée en file est filtré par sa clé d'idempotence (`CloseGateway.queuedOutcomes`) ; une fermeture restée en file avant un redémarrage est retrouvée à l'affichage de « Disponible » (`attach`).
- La session Keycloak prend fin **dès que le cœur a accepté la fermeture**, sans geste ni délai (`ClosedRecapController.begin`, `driverSignOutProvider`, ADR 0010). Dans les états « enregistrée sur le téléphone », refusé et incertain, aucune fin de session n'est lancée.
- `ServiceScopeListener` vide l'état du service à chaque fin de session ; le récapitulatif vit donc à part (`closedRecapProvider`, `closed_recap.dart`) et `ClosedRecapOverlay`, posé dans le `builder` de l'app, l'affiche au-dessus du routeur : il reste lisible après la fin de session. Il n'est jamais écrit sur l'appareil ; « Terminer » le ferme (et ramène à la connexion), une nouvelle connexion le vide aussi. Si la fin de session échoue, le message d'échec s'affiche et « Terminer » réessaie.
- « Encaisser en espèces » n'est pas proposé dans le refus `WAVE_PAYMENT_PENDING` : l'écran d'encaissement n'existe pas encore (L1-PAY-01) ; la consigne ne chiffre aucun délai.
- Limite connue (mission 6, #286) : `main.dart` ne fournit pas encore la base locale, le client d'API ni la source de l'utilisateur courant du socle (`outboxRepositoryProvider`, `outboxApiClientProvider`), pas plus que l'app passager. `ProviderShiftTransport` les lit à chaque appel : l'échec se produit dans l'appel et l'écran « Lecture impossible » s'affiche, avec « Actualiser » et « Me déconnecter » pour que le chauffeur ne soit jamais bloqué. Tant que la mission 6 n'a pas fourni ces fournisseurs, le service ne peut ni s'ouvrir ni se fermer sur un vrai téléphone.
- Captures : action `captures-tests` de `mobile-outillage.yml` (ou `flutter test test/features/service/close_captures_test.dart --dart-define=FIDJU_CAPTURE=true --update-goldens`), vers `docs/design/captures/2026-12-05-chauffeur-fin-service/`.

## Encaissement en espèces (L1-PAY-01, partie mobile 1)

Dossier `lib/features/payment/` : depuis « Course terminée », « Encaisser en espèces » ouvre l'encaissement du montant dû (`amountDueXof`, envoyé tel quel, sans motif d'écart) par `recordCashPayment` (`POST /api/v1/payments/cash`), mis en file avec `Idempotency-Key`. « Course payée » n'est affiché que sur la réponse du cœur ; sans réseau, l'écran dit « enregistré sur le téléphone ».

- `CashPaymentScreen(ride:, onAvailable:)` est ouvert par `RideScreen` ; `onAvailable` ramène à l'état Disponible (l'appelant le branchera). `RideScreen` n'est pas encore branché au routeur.
- Hors de cette partie : montant reçu différent du montant dû et motif d'écart (trop-perçu ouvert, ADR 0023), attente du paiement Wave (L1-PAY-02), compteurs du jour, reçu.
- Limite connue (#286) : comme le service, l'encaissement ne fonctionne pas non plus sur un vrai téléphone tant que `main.dart` ne fournit pas la file locale (`outboxRepositoryProvider`), le client d'API et la source de l'utilisateur courant : l'appel échoue et l'écran propose « Actualiser ».
- Captures : action `captures-tests` de `mobile-outillage.yml`, vers `docs/design/captures/2026-12-06-chauffeur-encaissement-especes/`.
