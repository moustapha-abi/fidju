# App passager FIDJU

Application Flutter pour Android 8+ et iOS 15+. Mise en route, lancement et vérifications : voir `../README.md`.

## Écran « Prix et paiement » (L1-RID-01, partie mobile 3)

Deuxième écran du parcours (destination, prix et paiement, suivi), à l'adresse `/prix`, atteint quand le passager touche un repère sur « Où allez-vous ? » avec un départ choisi. Sans départ, le repère est retenu et un message demande de choisir le départ d'abord. Accessible sans session : la connexion n'est demandée qu'à « Commander » (ADR 0061, décision 3).

| Sujet | Ce qui est fait |
| --- | --- |
| Prix | `createPriceEstimate` (`POST /api/v1/pricing/estimates`) appelée sans jeton ni `Idempotency-Key` : le cœur n'enregistre rien (ADR 0063, décision 10). Le prix est celui du cœur (tarif unique, ADR 0007), jamais calculé ni gardé sur l'appareil. Montants en `int`, francs CFA entiers, groupés par trois chiffres avec une espace insécable (`formatXofNumber`, `priceAmount` dans `app_fr.arb`). `PriceApi.estimate(signedIn: true)` sait aussi appeler avec jeton et clé neuve, pour la partie suivante. |
| États | Chargement ; prix ; sans réseau (aucun prix, « Réessayer ») ; erreur réseau ou serveur (« Réessayer ») ; hors zone (`422 OUTSIDE_SERVICE_AREA`, « Modifier la destination ») ; limite de débit (`429`, délai de `Retry-After` en secondes quand il est connu). |
| Mode de paiement | Wave ou espèces, aucun choisi d'avance : une intention, rien n'est débité (ADR 0009). Orange Money n'est pas proposé : `createPassengerRide` le refuse au lot 1 (`PAYMENT_PROVIDER_NOT_AVAILABLE`). |
| « Commander le tricycle » | **Inactif dans cette partie.** L'envoi de `createPassengerRide`, la connexion demandée à ce moment-là et la reprise sans ressaisie viennent dans la partie suivante de L1-RID-01. Tant que le prix manque ou qu'aucun mode n'est choisi, la raison est affichée sous le bouton. |
| Non fait ici | Tracé du trajet sur la carte (le contrat fournit `route`), code promotionnel (L1-PRC-02, reportée), distance et durée. |

Le départ et la destination ne passent jamais par l'adresse de l'écran : ils sont lus dans `departureProvider` et `destinationSelectionProvider`.

Captures des golden tests : `docs/design/captures/2026-11-30-mobile-prix-paiement/`.
