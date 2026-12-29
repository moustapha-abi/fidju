# App passager FIDJU

Application Flutter pour Android 8+ et iOS 15+. Mise en route, lancement et vérifications : voir `../README.md`.

## Écran « Prix et paiement » (L1-RID-01, partie mobile 3)

Deuxième écran du parcours (destination, prix et paiement, suivi), à l'adresse `/prix`, atteint quand le passager touche un repère sur « Où allez-vous ? » avec un départ choisi. Sans départ, le repère est retenu et un message demande de choisir le départ d'abord. Accessible sans session : la connexion n'est demandée qu'à « Commander » (ADR 0061, décision 3).

| Sujet | Ce qui est fait |
| --- | --- |
| Prix | `createPriceEstimate` (`POST /api/v1/pricing/estimates`) appelée sans jeton ni `Idempotency-Key` : le cœur n'enregistre rien (ADR 0063, décision 10). Le prix est celui du cœur (tarif unique, ADR 0007), jamais calculé ni gardé sur l'appareil. Montants en `int`, francs CFA entiers, groupés par trois chiffres avec une espace insécable (`formatXofNumber`, `priceAmount` dans `app_fr.arb`). Au moment de commander, le prix est redemandé avec le jeton (voir plus bas). |
| États | Chargement ; prix ; sans réseau (aucun prix, « Réessayer ») ; erreur réseau ou serveur (« Réessayer ») ; hors zone (`422 OUTSIDE_SERVICE_AREA`, « Modifier la destination ») ; limite de débit (`429`, délai de `Retry-After` en secondes quand il est connu). |
| Mode de paiement | Wave ou espèces, aucun choisi d'avance : une intention, rien n'est débité (ADR 0009). Orange Money est affiché grisé « Bientôt », non sélectionnable et jamais envoyé au cœur : `createPassengerRide` le refuse au lot 1 (`PAYMENT_PROVIDER_NOT_AVAILABLE`). |
| « Commander le tricycle » | Actif quand le prix et le mode sont là (sinon, la raison est affichée sous le bouton). Envoi décrit dans la section suivante. |
| Non fait ici | Tracé du trajet sur la carte (le contrat fournit `route`), code promotionnel (L1-PRC-02, reportée), distance et durée. |

Le départ et la destination ne passent jamais par l'adresse de l'écran : ils sont lus dans `departureProvider` et `destinationSelectionProvider`.

Captures des golden tests : `docs/design/captures/2026-11-30-mobile-prix-paiement/`.

## Envoi de la commande (L1-RID-01, partie mobile 4)

« Commander le tricycle » envoie `createPassengerRide` (`POST /api/v1/rides`) ; code dans `lib/features/ride/order/`.

| Sujet | Ce qui est fait |
| --- | --- |
| Connexion | Sans session, « Commander » ouvre la connexion existante (`requireSession`, retour à `/prix`) ; la session ouverte, la commande part d'elle-même, sans ressaisie, avec la clé déjà fixée. Si le passager ferme la connexion, le bouton reste actif. |
| Estimation avec jeton | Le cœur ne reprend que l'estimation demandée avec le jeton du passager (l'identifiant d'une estimation anonyme reçoit `404`). Au moment de commander, `createPriceEstimate` est donc redemandée avec le jeton ; si le montant diffère de celui affiché, rien n'est envoyé et le passager revoit le prix. Cet appel avec jeton exige sa propre `Idempotency-Key` (distincte de celle de la course, reprise à chaque renvoi) ; l'appel anonyme n'en porte pas. |
| Clé d'idempotence | Une `Idempotency-Key` par tentative (`IdempotencyKey.generate`, `mobile/shared`), gardée avec l'estimation obtenue et réutilisée à chaque renvoi tant que le cœur n'a pas répondu définitivement (réseau, délai, 5xx, 429, `IDEMPOTENCY_REQUEST_IN_PROGRESS`). Une réponse définitive (course créée, 401, 409, 422, autre 4xx) clôt la tentative. Changer le trajet ou le mode donne une nouvelle tentative, donc une nouvelle clé. |
| Session | Les appels avec jeton (estimation, commande) passent par `SessionRequestRunner` : sur `401`, un renouvellement des jetons puis un seul nouvel essai, avec la même clé ; fin de session sur `401` définitif et `403 ACCOUNT_DISABLED`. |
| Double appui | Le bouton est occupé pendant l'envoi (« Envoi de votre commande… ») et le contrôleur refuse un second ordre : jamais deux courses. |
| Sans réseau | Aucune file locale dans cette partie (la file de #396 n'est pas branchée, voir l'issue). Message « Pas de connexion », bouton « Réessayer la commande » qui renvoie la même commande avec la même clé. |
| Erreurs | En français, dans `app_fr.arb` : sans réseau ; délai ou serveur ; trop de demandes ; `409 PASSENGER_RIDE_ALREADY_OPEN` ; `422 OUTSIDE_SERVICE_AREA` (« Modifier la destination ») ; `422 ESTIMATE_EXPIRED` ou `404` (« Recalculer le prix ») ; `422 PAYMENT_PROVIDER_NOT_AVAILABLE` ; `401` (« Se connecter ») ; autre refus. |
| Après succès | Le mode de paiement est remis à zéro et l'app passe au suivi (`/suivi`), dans son premier état « Recherche d'un chauffeur… » (maquette `p_recherche` du prototype). L'annulation de la demande n'est pas faite : aucun bouton ne la promet. La course n'est pas gardée sur l'appareil. |

Captures des golden tests : `docs/design/captures/2026-12-01-mobile-commande-passager/`.

## Suivi de la course (L1-RID-04, partie mobile passager 1)

Troisième écran du parcours, à l'adresse `/suivi` (`lib/features/ride/tracking/`). Il montre l'étape de la course commandée ou retrouvée au lancement.

| Statut du cœur | Écran (maquette du prototype) |
| --- | --- |
| `DEMANDEE`, `RECHERCHE`, `DISPATCH_OPERATEUR` | « Recherche d'un chauffeur… » (`p_recherche`) |
| `ACCEPTEE`, `SUR_PLACE`, `EN_COURSE` | Bandeau noir, étapes Acceptée, Sur place, En course, carte du chauffeur, rappel du montant (`p_suivi`) |
| `TERMINEE` | « Vous êtes arrivé », montant dû, consigne en espèces si le mode est « Espèces » (`p_arrivee`) |
| `PAYEE` | « Course payée » et la note de la course (voir « Noter la course » plus bas) |
| `ANNULEE` | « Course annulée », « Rien ne vous a été débité. » (`p_annulee`) |
| autre | Message neutre et rappel du montant : jamais d'écran vide |

| Sujet | Ce qui est fait |
| --- | --- |
| Source du statut | **Direct** : abonnement STOMP à `/topic/rides/{rideId}/status` (`RIDE_STATUS_CHANGED`, `RIDE_UPDATED`, et les messages du cycle de paiement qui portent `data.ride`, fusionnés sans écran de paiement ; tout autre type est ignoré). Client `StompClient` de `fidju_shared` (`wss://<hôte>/ws` déduit de `FIDJU_API_BASE_URL`, jeton d'accès Keycloak dans `CONNECT`), branché dans `main.dart` par `passengerLiveOverrides()` ; sans client (tests), le suivi relit seulement par REST. **Repli et resynchronisation** : `getRide` (`GET /api/v1/rides/{rideId}`), une lecture à la fois, toutes les 5 secondes (`trackingPollIntervalProvider`) tant que le direct n'est pas ouvert, puis toutes les 60 secondes (`trackingLiveSafetyIntervalProvider`) tant qu'il l'est. À chaque (re)connexion : abonnement, puis relecture REST, puis fusion (`docs/api/websocket.md`, section 5). Règle de fusion du contrat, unique pour les messages et les réponses REST : une `revision` inférieure ou égale à celle déjà appliquée est ignorée. Les délais de reconnexion, battements de cœur et tolérances sont des réglages techniques (`StompConfig`), pas des règles métier. |
| Reprise au lancement | `RideApi.resumableStatuses` couvre désormais de `DEMANDEE` à `EN_COURSE` et `TERMINEE` (course non payée, ADR 0009) seulement si c'est la course la plus récente de la liste ; `PAYEE` et `ANNULEE` ne sont pas reprises. Un `409 PASSENGER_RIDE_ALREADY_OPEN` rejoint aussi la course ouverte. |
| Note du chauffeur (ADR 0033) | `driver.averageRating` affichée telle que reçue, avec une virgule, sans calcul ni arrondi : `4,8`, `5,0` pour une valeur entière, suivie d'une étoile ; le lecteur d'écran annonce « Note moyenne 4,8 sur 5 ». Valeur nulle ou absente : « Nouveau chauffeur ». La carte n'existe que si le cœur sert `driver` ou `vehicle` ; elle ne montre que le prénom (initiale en avatar, ADR 0018), la note, le numéro du tricycle et la plaque. |
| Montant dû | `amountDueXof` (prix annoncé moins la réduction, nulle tant que L1-PRC-02 est reportée), en francs CFA entiers. |
| Relectures en échec | Le dernier état connu est gardé ; le bandeau disparaît à la première relecture réussie. Sans réseau : « Pas de connexion… ». Délai, panne ou réponse illisible : « Le suivi ne répond pas… », la relecture continue. `429` : bandeau idem, et trois tours de relecture sautés. `401` définitif : message de reconnexion, relecture arrêtée. `403 ACCOUNT_DISABLED` : message du compte désactivé, relecture arrêtée. Autre `403` et `404` : « Course introuvable » et retour à l'accueil, relecture arrêtée. Session fermée : relecture arrêtée et course suivie vidée. |
| Durée du suivi | Relecture et direct vivent autant que l'écran de suivi : démarrés à l'ouverture, arrêtés à la fermeture et à la fin de la course (`PAYEE`, `ANNULEE` : désabonnement puis fermeture de la connexion). Quand l'app passe en arrière-plan, la relecture est suspendue et le direct fermé ; au retour au premier plan, le direct est rouvert et la course relue aussitôt. Refus du serveur sur le direct : `TOKEN_EXPIRED` renouvelle le jeton puis reconnecte ; échec du renouvellement ou `UNAUTHENTICATED` après renouvellement : état « session expirée » ; `ACCOUNT_DISABLED` : comportement du compte désactivé, sans reconnexion ; `FORBIDDEN` répété : le direct est abandonné et la relecture suit seule. |
| Course anonymisée | `pickup` absent, `dropoff` à `null` : pas de nom d'arrivée, pas de drapeau, aucune erreur. |
| Fin | « Retour à l'accueil » (course terminée, payée ou annulée) arrête la relecture et remet la commande à zéro (`OrderController.finish`). |
| Données personnelles | Rien du chauffeur au-delà de ce que le contrat sert au passager ; le numéro de contact n'est pas lu ; aucun journal. |
| Non fait ici (autres parties de L1-RID-04 et autres stories) | Partage avec une autre application ; bouton Appeler ; heure d'arrivée à destination et tracé de l'itinéraire (non servis par le cœur) ; paiement Wave depuis l'app ; reçu ; écran « tous les tricycles sont occupés » (`p_aucun`, DSP-02). La carte, la position du chauffeur et le temps d'arrivée sont décrits dans la section suivante. |

Captures des golden tests : `docs/design/captures/2026-12-06-mobile-suivi-course/` (360 × 800 dp), à générer avec `--dart-define=FIDJU_CAPTURE=true --update-goldens` (voir `test/features/ride/tracking/ride_tracking_captures_test.dart`).

## Partage du trajet par lien (L1-RID-04, issue #822)

`lib/features/share/`, maquette : proposition 75 de `docs/design/README.md`. « Partager mon trajet » est à côté d'« Alerte » de `ACCEPTEE` à `EN_COURSE` et ouvre `/suivi/partage` : ce que verra le proche, puis « Envoyer par SMS » (numéro du proche) ou « Partager avec une application » (feuille de partage du téléphone, paquet `share_plus`).

| Sujet | Ce qui est fait |
| --- | --- |
| Appel | `createRideShareLink` (`POST /api/v1/rides/{rideId}/share-links`) avec `recipientPhone` et `Idempotency-Key`. Appel direct, jamais en file locale. Les tests utilisent un bouchon (`test/features/share/share_fakes.dart`) ; l'appel n'a pas été essayé contre le cœur. |
| Partage avec une application | Le lien n'est créé qu'au toucher : requête sans corps, clé d'idempotence propre. Texte confié au système : « Suivez mon trajet FIDJU : (lien) ». L'app ne sait pas si le message est parti et ne l'affirme pas ; elle reste sur le choix. Réponse perdue ou panne : « Le lien n’a pas pu être créé », même clé au réessai tant que l'écran reste ouvert. `429` : les deux boutons du choix sont inactifs jusqu'à la réouverture du partage (proposition 75). Feuille impossible à ouvrir : rien n'est affiché (cas non décrit). |
| SMS non parti (`smsSent` faux) | « Partager avec une application » partage le lien déjà créé, sans nouvelle demande. |
| Adresse partagée | Seule une adresse `http(s)` est partagée. Sinon (rejeu d'un lien échu) : « Le lien n’a pas pu être créé » ou, au SMS non parti, « L’envoi a échoué », et la clé suivante est neuve. |
| Sans réseau | Rien ne part, rien n'est gardé sur l'appareil ni renvoyé. |
| Réponse perdue | Ni « envoyé » ni « non parti » : numéro verrouillé, réessai avec la même clé, jusqu'à un `201`, aussi après un retour au suivi (en mémoire seulement). Sont traités ainsi : coupure, délai, redirection, `408`, `502`, `504`, `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`, succès illisible. |
| Trop de demandes (`429`) | « Réessayer » reste actif (aucun délai n'est fixé) : même numéro et même clé, le cœur réapplique sa limite (un `429` n'est jamais mémorisé). Diffère de la proposition 75, qui grise le bouton avec un délai à fixer. |
| Mention sous le champ | « Ce numéro n’est pas gardé après l’envoi : seul le journal des SMS en garde une forme masquée. » (choix PT3 A du titulaire, 29 décembre 2026). |
| Numéro du proche et clé | En mémoire seulement, oubliés à la sortie de l'écran (sauf doute) ; le lien et sa clé ne sont jamais gardés après la sortie, à la déconnexion et au changement de compte. Course hors de `ACCEPTEE` à `EN_COURSE` (ou `409 RIDE_NOT_ACTIVE`) : oubliés, doute compris, tout de suite si l'écran de partage est fermé, sinon à sa fermeture, et au plus tard à « Retour à l'accueil ». Jamais journalisé. |
| Non fait ici | Bouton « Appeler ». |

Captures des golden tests : `docs/design/captures/2026-12-29-passager-partage-trajet-app/`.

## Position du chauffeur, carte et temps d'arrivée (L1-RID-04, issue #730)

De `ACCEPTEE` à `EN_COURSE`, le suivi montre où est le tricycle (`lib/features/ride/tracking/driver_position.dart`, `tracking_map.dart`, maquette `p_suivi`). Source : `/topic/rides/{rideId}/driver-position`, message `DRIVER_POSITION` (`docs/api/websocket.md`, section 3.5). Le suivi du statut ne dépend jamais de cette destination.

| Sujet | Ce qui est fait |
| --- | --- |
| Ordre d'abonnement (section 5, étapes 4 à 8) | Le client STOMP partagé gagne `subscribeOptional` (`mobile/shared`, l'app chauffeur ne l'utilise pas et ne change pas) : un abonnement qui ne part que sur une connexion ouverte, qui n'est jamais renvoyé à `CONNECTED` et qui est résilié avec la connexion. Le suivi s'abonne d'abord au statut, relit la course par REST, et ne s'abonne à la position qu'après cette relecture, si la course appliquée est `ACCEPTEE`, `SUR_PLACE` ou `EN_COURSE`. Il s'y abonne aussi quand un message de statut fait entrer la course dans ces statuts, et s'en désabonne à `TERMINEE`, `ANNULEE`, `PAYEE` et à la fin du suivi. |
| Refus ou panne de la position | Un `FORBIDDEN` reçu après l'abonnement est attribué à la position seule : le client se reconnecte avec le délai croissant, le statut reste abonné, la relecture dit si la course est encore dans les statuts. Après `maxConsecutiveRefusals` refus consécutifs pour la même course (3, réglage technique de `StompConfig`, remis à zéro par un message de position), la position n'est plus demandée pour cette course ; le statut continue en direct et par relecture. Sans position : une ligne « La position du tricycle n'est pas encore arrivée. » tant que les demandes continuent, puis « La position du tricycle n'est pas disponible pour le moment. » une fois les demandes arrêtées (`TrackingState.positionUnavailable`) ; la carte n'apparaît pas, tout le reste de l'écran est inchangé. |
| Messages retenus | Type `DRIVER_POSITION`, `data.rideId` égal à la course suivie, point WGS84 valable, `recordedAt` en UTC (`…Z`). Tout autre message est ignoré sans erreur. Une position dont `recordedAt` n'est pas strictement plus récent que celui de la position montrée est ignorée (règle 5 de la section 2) : l'horloge du téléphone n'intervient jamais. Le cap (`headingDegrees`) n'est pas lu : le tricycle est dessiné sans orientation. |
| Direct coupé | La dernière position reste, présentée comme ancienne : marqueur gris, ligne « Direct coupé. Dernière position connue à 10:41. », temps d'arrivée retiré du bandeau. Elle ne redevient « en direct » qu'au premier message reçu sur le nouvel abonnement. |
| Heure de la mesure | Écrite en heure de Dakar (`DakarTime`, base des fuseaux chargée au démarrage dans `main.dart`), jamais comparée à l'horloge du téléphone : le seul délai de péremption (ligne suivante) se compte depuis la réception, et le passager lit l'heure de la mesure. |
| Aucune nouvelle position | Direct du passager ouvert, mais aucune nouvelle position depuis 60 secondes (`driverPositionStaleDelay`, arbitrage du 24 décembre 2026 sur la PR #737) : même rendu qu'une position ancienne (marqueur gris, temps d'arrivée retiré du bandeau), ligne « Pas de nouvelle position. Dernière connue à 10:41. ». Le délai se compte depuis la réception de la dernière position retenue, sans comparer `recordedAt` à l'horloge du téléphone ; l'abonnement reste ouvert et la position suivante remet le jaune et la durée. Si le direct se coupe ensuite, la ligne redit « Direct coupé ». La minuterie est annulée à la fin de la course et de la session, en arrière-plan et à la fermeture de l'écran. |
| Temps d'arrivée | Bandeau de `ACCEPTEE` seulement, quand la position vient du direct ouvert, depuis moins de 60 secondes, et que `pickupEtaSeconds` est servi : « Votre chauffeur arrive dans 4 min ». Arrondi à la minute supérieure, jamais « 0 min » (une durée nulle ou négative ne dit rien) ; sans durée, direct coupé ou position périmée : « Votre chauffeur arrive ». `SUR_PLACE` et `EN_COURSE` gardent leur texte. |
| Carte | `MapLibreTrackingMap` : même style, même origine (`FIDJU_MAP_BASE_URL`), même attribution OpenStreetMap de 48 dp et même repli que la carte du départ. Tricycle jaune cerclé de noir avec halo (gris quand la position est ancienne), départ noir avant la prise en charge, arrivée verte en course ; aucun tracé. Aucun geste (la page défile par-dessus). Style illisible : « La carte ne s'affiche pas. Le suivi continue. » ; tuiles absentes : bandeau « Une partie de la carte ne s'affiche pas ». Dans les deux cas étapes et boutons restent atteignables. |
| Hauteur et superpositions | La hauteur **dépend de la taille du texte** (`trackingMapHeightFor`) : 196 dp à 100 % (jamais plus de 200 dp à cette taille), plus haute quand le texte grossit, parce que les zones réservées grossissent. Elle laisse le bouton « Alerte » entier dans un écran de 360 × 800 dp, sans défiler, à 100 %, dans tous les états, titre sur deux lignes compris ; à 200 % la page défile. De `ACCEPTEE` à `EN_COURSE` la page commence sous le logo (elle n'est plus centrée : pas de vide au-dessus du bandeau). La ligne de position (« Position du tricycle à 10:41. ») est posée sur la carte, en haut, sur fond blanc, jusqu'à 130 % de texte ; au-delà elle passe sous la carte. L'attribution reste en bas à gauche. Le cadrage (`trackingFraming`) réserve leur place : le tricycle, son halo, le repère et sa légende restent dans la bande libre entre les deux, et rien ne les recouvre. |
| Légende des repères | « Départ » (noir) avant la prise en charge, « Destination » (vert) en course, écrite sur la carte à côté du repère (14 sp au moins, grossit avec le texte jusqu'à 130 %), du côté opposé au tricycle : elle se lit sans la couleur. Elle disparaît quand la carte ne s'affiche pas. |
| Lecteur d'écran | La carte porte un équivalent texte : « Carte du suivi : position du tricycle. Point de départ : … (ou Destination : …). Position du tricycle à 10:41. » (ou « Direct coupé. Dernière position connue à 10:41. »). |
| Données personnelles | La position n'existe qu'en mémoire, dans `TrackingState` : ni stockage, ni file locale, ni journal, ni route avec une coordonnée ; `toString` de `DriverPosition`, `TrackingState`, `TrackingMapParams` et `TrackedRide` ne montre aucune coordonnée. Elle est effacée à la fin de la course, au changement de course, à la fin de session, au changement de compte, à la fermeture de l'écran et à la mise en arrière-plan. |
| Aperçu des apps récentes | Dès `inactive`, tant que Flutter dessine encore, la carte, la position, la ligne de position et le temps d'arrivée du bandeau sortent de l'écran : l'image gardée par le système n'en montre aucun. Une simple perte de focus (volet de notifications) ne coupe pas le direct ; au retour en `resumed` la carte revient. `paused` garde son comportement : direct fermé, position effacée de la mémoire. |

Tests : `test/features/ride/tracking/driver_position_test.dart` (lecture des messages, arrondi, cadrage, `toString`), `driver_position_live_test.dart` (ordre d'abonnement, reconnexion, refus, désabonnement, position plus ancienne, délai de 60 secondes sans position, autre course, arrière-plan, session, compte), `driver_position_screen_test.dart` (écran à 360 × 800 dp, texte à 100 % et 200 %, carte en échec, équivalent texte, attribution), `driver_position_layout_test.dart` (bouton « Alerte » entier sans défiler dans chaque état, légendes, rien sous les superpositions, `inactive`), `mobile/shared/test/stomp/stomp_optional_subscription_test.dart`. Captures : `docs/design/captures/2026-12-18-passager-position-chauffeur/` (`driver_position_captures_test.dart`) ; **le fond de carte n'y est pas rendu** (carte native), un schéma place le tricycle et le repère comme la vraie carte.

Limites : la carte MapLibre elle-même (rendu, recadrage animé, couches) n'est couverte par aucun test automatique, comme celle du départ ; la mise à jour des couches à chaque position est à vérifier sur appareil.

## Noter la course (L1-SAF-02, issue #704, partie mobile)

Sur « Course payée » (`PAYEE`), le suivi montre l'écran de la note (`lib/features/rating/`, maquette `p_payee`, proposition 62 du design, sans logo). Appel : `rateRide` (`POST /api/v1/safety/ratings`, opération ajoutée à `ApiOperation` dans `mobile/shared`).

| Sujet | Ce qui est fait |
| --- | --- |
| Moment | Sur `PAYEE` seulement (choix 1 A). Une course restée `TERMINEE` n'est pas notable par le passager. |
| Saisie | Cinq étoiles de 56 dp (boutons radio, « 4 étoiles sur 5 » au lecteur d'écran), valeur écrite dessous, commentaire facultatif de 1 000 caractères au plus (comptés en points de code, comme le cœur), compteur, avertissement permanent entre le libellé et le champ (choix 3 B, mot pour mot). Un commentaire vide ou blanc n'est pas envoyé. Sans étoile, rien ne part. |
| Sans réseau | Bouton inactif, rien n'est gardé (choix 2 A, exception à l'ADR 0014, décidée par l'ADR 0088). Étoiles et texte restent tant que l'écran est ouvert. Ni file locale, ni base, ni journal : `test/features/rating/rate_no_trace_test.dart` le vérifie. |
| Envoi | Appel direct. `Idempotency-Key` créée à la première tentative, gardée en mémoire dans le contrôleur et réutilisée à chaque renvoi (« Réessayer l'envoi ») ; jamais écrite sur l'appareil, jamais dans une route. Seul `201` dit « Note enregistrée ». Coupure, délai, 5xx, 429, `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`, succès hors `201` : « Note non confirmée », étoiles et commentaire verrouillés (un autre contenu sous la même clé serait refusé). Double toucher : un seul envoi. |
| Refus | `409 RATING_ALREADY_SUBMITTED` : « Course déjà notée » (vrai aussi au renvoi) ; `409 RIDE_NOT_FINISHED` : « Note impossible » ; `401`, `403`, `404`, `400` et autre : « Note refusée », la note n'a pas été enregistrée. Un refus reçu au renvoi dit « Note non confirmée » et « Votre premier envoi a peut-être été enregistré » : jamais « n'a pas été enregistrée ». Session terminée : voir la ligne « Session terminée ». |
| Session terminée | Sur `401` définitif pendant la saisie, l'envoi ou le doute, l'écran dit « Note refusée » (« Votre session a pris fin. Votre note n'a pas été enregistrée. Connectez-vous de nouveau. »). Compte désactivé : « Votre compte ne peut pas noter cette course. Votre note n'a pas été enregistrée. ». Pendant un envoi, la variante prudente (« Votre premier envoi a peut-être été enregistré. ») tient tant que le refus de cet envoi n'est pas reçu ; un `201` tardif ne change rien. Ni note, ni commentaire, ni clé gardés ; la session suivante repart à neuf. **Limite** : pour toute fin de session, compte désactivé compris (L1-ACC-03), `sessionEndLoginProvider` ouvre l'écran du numéro par-dessus dès l'image suivante (ADR 0086, parcours inchangé) : le message n'est lu qu'au retour en arrière (retour à l'accueil possible ensuite). |
| Réponse tardive | L'état suit la course payée suivie et le compte connecté : une autre course ou une autre session repart à neuf (nouvelle clé), et une réponse partie avant est écartée. Fermer l'écran libère l'état (fournisseur libéré avec l'écran) : la clé, la note et le commentaire sont perdus. |
| Clavier | Clavier ouvert, « Votre note sera envoyée à FIDJU. » et « Retour à l'accueil » sont masqués ; « Envoyer et terminer » reste au-dessus du clavier ; le champ est amené entièrement à l'écran avec 24 dp de marge. Une ligne d'état qui explique un bouton inactif ou un échec reste visible. |
| Partir sans noter | « Retour à l'accueil » n'envoie rien, sans confirmation, et termine le suivi comme avant (`OrderController.finish`). Inactif pendant l'envoi seulement. |
| Course quittée sans note | Jamais reproposée (choix 4 A) : `PAYEE` n'est pas reprise au lancement, et l'état de la note n'est pas gardé. |
| Données personnelles | La note et le commentaire ne sont ni dans un journal, ni dans une exception, ni dans un rapport d'erreur, ni dans `toString`. |

Captures des golden tests : `docs/design/captures/2026-12-17-passager-noter-course-app/` (360 × 800 dp), à générer avec `--dart-define=FIDJU_CAPTURE=true --update-goldens` (voir `test/features/rating/rate_captures_test.dart`).

## Alerte de sécurité et file locale (L1-SAF-01, partie passager 2, issue #744)

`main()` ouvre la base locale avant `runApp` (`tryOpenLocalDatabases`). Ouverte, elle porte la file des actions (`fidju_shared`) et l'alerte de sécurité y est gardée sans réseau, puis envoyée au retour du réseau, avec sa clé d'origine. Si elle ne s'ouvre pas, l'app démarre quand même et l'alerte garde son envoi direct.

| Sujet | Ce qui est fait |
| --- | --- |
| Réglages | `lib/core/outbox_config.dart` : mêmes valeurs que l'app chauffeur, âge maximal 72 heures (ADR 0014). |
| Branchement | `lib/core/outbox_wiring.dart` : surcharges (`passengerOutboxOverrides`), relance de la file au démarrage, au retour du réseau et à la connexion (`OutboxHost`). |
| Alerte | `lib/features/alert/` : `alert_queue.dart` (file de l'alerte), `alert_controller.dart` (deux modes : file ouverte ou envoi direct), `alert_status_strip.dart` (état sur le suivi). Détail : `../README.md`, section « Alerte de sécurité du passager ». |
| Textes | `lib/l10n/app_fr.arb` seul ; formulations de l'app chauffeur reprises, adaptées au passager. Aucune promesse de rappel, pas de « Appeler l'opérateur » (numéro non fourni). |
| Tests | `test/features/alert/alert_queue_*_test.dart`, `test/core/outbox_wiring_test.dart`, `test/data/local/local_databases_test.dart`. |

Captures des golden tests : `docs/design/captures/2026-12-18-passager-alerte-hors-reseau/` (360 × 800 dp), à générer avec `--dart-define=FIDJU_CAPTURE=true --update-goldens` (voir `test/features/alert/alert_queue_captures_test.dart`).

## Suppression du compte (L1-ACC-03)

Accueil, « Compte » (passager connecté), « Supprimer mon compte », confirmation, résultat. Code : `lib/features/account/`.

- `getAccountDeletionTerms` à l'ouverture de la confirmation ; durée `null` ou illisible : texte sans durée.
- `requestMyAccountDeletion` en appel direct, jamais en file locale (question 111, option A). Clé d'idempotence gardée en mémoire et réutilisée au renvoi.
- « Compte supprimé » seulement sur `202`. Jetons, dernier compte connu et file locale du compte sont alors effacés.
- `403 ACCOUNT_DISABLED` à la demande (premier envoi compris) ou à tout autre appel (autre installation) : retour à l'écran du numéro, sans « Compte supprimé ».
- Compte désactivé : l'écran du numéro le dit (`loginErrorAccountDisabled`). Il ne s'ouvre qu'après la fermeture de la fenêtre d'alerte si celle-ci dit que l'alerte n'est pas partie.
- Réponse non reçue puis fin de session : mêmes effacements, retour à l'écran du numéro, sans « Compte supprimé ».

Captures des golden tests : `docs/design/captures/2026-12-29-passager-suppression-compte-app/` (360 × 800 dp, densité 2).

## Notifications push (L1-NOT-01)

L'app enregistre le jeton Firebase Cloud Messaging de l'installation après la connexion du passager (`registerPushDevice`) et à chaque nouveau jeton, seulement si les notifications sont autorisées. Elle le retire (`unregisterPushDevice`) à la déconnexion et quand l'autorisation est retirée. Si le cœur ferme la session, le jeton est invalidé sur le téléphone. L'autorisation n'est demandée que si elle ne l'a jamais été. La réception des notifications n'est pas encore faite.

La configuration arrive par options de compilation. Copier `firebase.defines.example.json` en `firebase.defines.json` (ignoré par git), le remplir hors du dépôt, puis :

```sh
flutter run --dart-define-from-file=firebase.defines.json
```

| `--dart-define` | Valeur attendue (console Firebase) |
| --- | --- |
| `FIDJU_FIREBASE_PROJECT_ID` | Identifiant du projet |
| `FIDJU_FIREBASE_MESSAGING_SENDER_ID` | Identifiant de l'expéditeur (numéro du projet) |
| `FIDJU_FIREBASE_ANDROID_API_KEY`, `FIDJU_FIREBASE_ANDROID_APP_ID` | App Android `sn.fidju.passager` |
| `FIDJU_FIREBASE_IOS_API_KEY`, `FIDJU_FIREBASE_IOS_APP_ID` | App iOS `sn.fidju.passager` |

Une valeur absente pour la plateforme : aucune notification, aucun identifiant créé, l'app fonctionne normalement. Le dépôt ne contient ni `google-services.json` ni `GoogleService-Info.plist`.

Sur iPhone, il manquera encore la capacité « Push Notifications » (droit `aps-environment`) et la clé APNs déposée dans Firebase : elles demandent le compte Apple Developer.

## Paiement Wave en ligne après la course (L1-PAY-02, partie mobile 1)

Sur le suivi, une course `TERMINEE` à payer par Wave montre l'écran de `features/payment/` (maquette : proposition 77 de `docs/design/README.md`).

| Sujet | Ce qui est fait |
| --- | --- |
| Demande | `initiateMobileMoneyPayment` avec une `Idempotency-Key`, gardée tant que le cœur n'a pas répondu définitivement. Jamais en file locale : sans réseau, rien ne part. |
| Adresse de paiement | Ouverte hors de l'app (`https` seulement), gardée en mémoire, jamais affichée ni journalisée ; relue par `listRidePayments`. |
| Résultat | Relu au retour dans l'app, au retour du réseau, à chaque nouvelle révision de la course et, pendant l'attente, au rythme technique du suivi. La course ne passe à « payée » que par le cœur. |
| Espèces | `changeRidePaymentMethod` (`CASH`), avec confirmation si une demande attend. Aucun encaissement n'est déclaré. Sans réseau : consigne seule. |
| Reste | La page web de retour depuis Wave n'est pas dans l'app. |

## Accueil « Une course reste à payer » (L1-PAY-02, ADR 0071, décision 1)

Tant qu'une course du passager est `TERMINEE` (terminée, pas encore payée), l'accueil remplace son contenu par « Une course reste à payer » : montant dû, arrivée, « Payer cette course », qui rouvre le suivi (paiement Wave ou consigne en espèces). Code : `lib/features/payment/unpaid_ride_controller.dart`.

| Sujet | Ce qui est fait |
| --- | --- |
| Lecture | `listRides` avec `status=TERMINEE` et `limit=1` : à l'ouverture de l'accueil, au retour à l'accueil, au retour au premier plan, au retour du réseau, puis toutes les 60 secondes (`trackingLiveSafetyIntervalProvider`) tant que la carte est affichée. |
| Réseau dégradé | La course est gardée en mémoire seulement (rien sur le téléphone). Quittée depuis l'écran de paiement, elle est rappelée sans réseau. Une lecture en échec ne retire pas la carte. Après une fermeture de l'app, elle réapparaît au retour du réseau. |
| Fin | La carte disparaît quand le cœur ne rend plus de course `TERMINEE`, ou quand la session change. |
| Orange Money | Une course `TERMINEE` à payer par Orange Money n'affiche aucune carte : l'app ne lit pas encore ce mode de paiement, qui arrive au lot 2. |

Captures : `docs/design/captures/2026-12-29-passager-paiement-wave-accueil/`.
