# App chauffeur FIDJU

Application Flutter pour le téléphone Android 10+ fixé au tricycle (nom technique : « tablette », ADR 0056 et 0058), en portrait et en mode kiosque. Mise en route, lancement et vérifications : voir `../README.md`.

## Course acceptée : « Vers le passager » et « Sur place » (L1-RID-04, première partie chauffeur)

Dossier `lib/features/ride/` : lecture de la course par `getRide`, « Je suis arrivé » (`markRideArrived`) puis « Démarrer la course » (`startRide`), tous deux par la file locale du socle avec `Idempotency-Key`. Le statut affiché est toujours celui que le cœur a rendu : sans réponse, l'action est seulement enregistrée sur le téléphone.

- `RideScreen(rideId: ...)` prend l'identifiant de la course en paramètre : aucune route du contrat ne sert la course en cours (`getCurrentShift` rend le service), la réception de `RIDE_ASSIGNED` par le WebSocket viendra dans une partie suivante. L'écran n'est pas encore branché au routeur.
- « Appeler le passager » (ADR 0019), « Annuler la course » et « Passager absent : annuler » ne sont pas livrés (motifs d'annulation non tranchés) ; la carte non plus.
- `rideGatewayProvider` donne l'accès au cœur ; par défaut il lit `outboxApiClientProvider` et `outboxRepositoryProvider` du socle. Les tests le remplacent par un faux.
- Captures : `flutter test test/features/ride/ride_captures_test.dart --dart-define=FIDJU_CAPTURE=true --update-goldens` (ou l'action `captures-tests` de `mobile-outillage.yml`), vers `docs/design/captures/2026-12-05-chauffeur-course-vers-passager/`.

## Ouverture du service (L1-DRV-01, première partie)

Dossier `lib/features/service/` : accueil « Hors service », contrôle avant service, kilométrage de début, envoi de `openShift` par la file locale du socle, puis « Disponible ». Seule l'ouverture est livrée : fermeture, encaissement, récapitulatif et carte viennent dans les parties suivantes.

- `ServiceScreen` est l'écran de ce parcours ; il n'est pas encore branché au routeur. Après la fusion de la connexion du chauffeur, la route `/` le montre sous `SessionGate` à la place de `HomeScreen`.
- `shiftGatewayProvider` donne l'accès au cœur ; par défaut il lit `outboxApiClientProvider` et `outboxRepositoryProvider` du socle, que l'app fournit avec la session. Les tests le remplacent par un faux.
- Captures : `flutter test test/features/service/service_captures_test.dart --dart-define=FIDJU_CAPTURE=true --update-goldens` (ou l'action `captures-tests` de `mobile-outillage.yml`), vers `docs/design/captures/2026-12-05-chauffeur-prise-service/`.
