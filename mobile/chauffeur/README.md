# App chauffeur FIDJU

Application Flutter pour le téléphone Android 10+ fixé au tricycle (nom technique : « tablette », ADR 0056 et 0058), en portrait et en mode kiosque. Mise en route, lancement et vérifications : voir `../README.md`.

## Ouverture du service (L1-DRV-01, première partie)

Dossier `lib/features/service/` : accueil « Hors service », contrôle avant service, kilométrage de début, envoi de `openShift` par la file locale du socle, puis « Disponible ».

- `ServiceScreen` est l'écran de ce parcours ; la route `/` le montre sous `SessionGate` (l'accueil provisoire `HomeScreen` est supprimé).
- `shiftGatewayProvider` donne l'accès au cœur ; par défaut il lit `outboxApiClientProvider` et `outboxRepositoryProvider` du socle, que l'app fournit avec la session. Les tests le remplacent par un faux.
- Captures : `flutter test test/features/service/service_captures_test.dart --dart-define=FIDJU_CAPTURE=true --update-goldens` (ou l'action `captures-tests` de `mobile-outillage.yml`), vers `docs/design/captures/2026-12-05-chauffeur-prise-service/`.

## Fermeture du service (L1-DRV-01, partie fermeture)

Depuis « Disponible », « Fermer mon service » ouvre le kilométrage de fin (même pavé et même avertissement au-delà de 300 km que l'ouverture, jamais de refus local), puis envoie `closeShift` par la file locale (`POST /api/v1/driver/shifts/{shiftId}/close`, `Idempotency-Key`, chemin réel passé à `OutboxRepository.enqueue(path:)`).

- `CloseController` (`close_controller.dart`) tient les états : saisie, avertissement, envoi, fermeture enregistrée sur le téléphone (sans réseau), refus du cœur (`409 RIDE_IN_PROGRESS`, `409 WAVE_PAYMENT_PENDING`, `404`, `422`), état incertain (« Actualiser » relit `getShiftSummary`), puis service fermé. « Service fermé », la remise de caisse et la déconnexion n'apparaissent que sur la réponse du cœur ; le chauffeur ne saisit aucun montant de remise.
- Le résultat tardif d'une fermeture restée en file est filtré par sa clé d'idempotence (`CloseGateway.queuedOutcomes`) ; une fermeture restée en file avant un redémarrage est retrouvée à l'affichage de « Disponible » (`attach`).
- « Terminer » met fin à la session Keycloak (`driverSignOutProvider`, ADR 0010). `ServiceScopeListener` vide l'état du service à chaque fin de session ou changement de compte.
- « Encaisser en espèces » n'est pas proposé dans le refus `WAVE_PAYMENT_PENDING` : l'écran d'encaissement n'existe pas encore (L1-PAY-01).
- Captures : action `captures-tests` de `mobile-outillage.yml` (ou `flutter test test/features/service/close_captures_test.dart --dart-define=FIDJU_CAPTURE=true --update-goldens`), vers `docs/design/captures/2026-12-05-chauffeur-fin-service/`.
