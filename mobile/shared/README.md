# fidju_shared

Paquet Dart commun aux apps passager et chauffeur, utilisé par dépendance de chemin (`path: ../shared`) :

- `FidjuColors` et `FidjuTheme` : charte graphique (jaune `#F6C21C`, noir `#141414`, vert `#1B7A2E`, police Outfit avec repli) ;

Le socle de l'issue #281 expose aussi `FidjuSpacing`, `FidjuRadii`,
`FidjuTypography`, `FidjuLogo`, `FidjuButton`, `FidjuTextField`, `OfflineBanner`,
`StatusBanner` et `LoadingState`. Il ne porte aucun écran d'app, état ni traduction.
Tous les libellés viennent de l'appelant, y compris le texte accessible du logo
(`FIDJU` ou `FIDJU. Petit prix, grand confort !`). Un bouton désactivé exige
une raison visible fournie par l'appelant.

Les composants utilisent les dimensions « tablette » (zones tactiles de 64 dp,
boutons de 72 dp, champs de 64 dp) quand le thème impose le profil `large`
(`FidjuTheme.light(tablet: true)`, `FidjuLayoutProfile`) : c'est le cas de l'app
chauffeur, sur téléphone en portrait (ADR 0056 et 0058). Sans profil imposé, elles
se règlent sur l'écran : dès que le petit côté fait 600 dp. Pour le reste des textes d'un écran, utiliser
`FidjuTheme.light(tablet: true)` ou `FidjuTypography.of(context)` ; les rôles
`displayLarge`, `headlineLarge`, `titleLarge`, `labelLarge`, `bodyLarge`,
`bodyMedium` et `bodySmall` correspondent respectivement au montant, titre,
bandeau, bouton, texte courant, texte courant compact et texte secondaire.
Les hauteurs de boutons (60/72 dp) et de champs (56/64 dp) sont des minimums :
les libellés peuvent prendre plusieurs lignes et agrandir le composant à 130 %.

Le bouton `link` est un texte souligné sans fond, sur une zone tactile de 48 dp
(64 dp en tablette) : à poser sur un fond clair. Les composants sont destinés aux
surfaces claires du thème. Les bandeaux et les
boutons définissent leurs propres fonds. Le chargement pose son anneau jaune sur
un disque noir pour conserver un contraste graphique AA sur fond clair.

`FidjuLogo.width` désigne la largeur du PNG, hors zone de protection ; une valeur
inférieure à la taille minimale de la charte est relevée à cette taille. Réserver
aussi cette marge autour de l'image : un quart de la hauteur des lettres sans
slogan (pour le complet : hauteur de référence 247/1044 de sa largeur).
Le logo sans slogan fait au moins 32 dp de haut, le complet au moins 240 dp de
large et l'icône au moins 32 dp de côté. Choisir l'icône si l'espace disponible
ne suffit pas. Chaque variante repose sur une plaque blanche, de rayon 14 dp
(sans slogan et icône) ou 24 dp (complet), également invisible sur fond blanc.
Source des logos : `docs/design/logo/`. Les trois PNG de `assets/logo/` en sont une
copie à l'identique : ne pas les modifier ici.

**Raison d'un bouton désactivé : affichage provisoire, à reprendre.** La charte
(sections 4 et 5) place cette ligne juste au-dessus du bouton, en 16,5 px à 600,
avec une icône, et la passe au vert avec une coche quand la condition est remplie.
Le composant l'affiche encore sous le bouton, en 12,5 px : c'est provisoire. La
variante de la charte viendra avec le contrôle avant service.

Voir [fonts/README.md](fonts/README.md) pour la conversion reproductible, la
licence et la couverture des lettres : **ë, ñ, à, é, ó présents ; ŋ et Ŋ absents**
(sans objet en français seul, ADR 0057), avec le repli existant conservé.

Le dossier `lib/src/session/` porte la session et les jetons (stockage sécurisé, renouvellement, garde de session) : voir `../README.md`, section « Session et jetons ».

La galerie est exclusivement dans `test/`. Pour régénérer les captures de revue
(passager 390 × 844 et chauffeur 360 × 800 avec le profil `large`, à 100 % et 130 %, sans dépendance de production) :

```sh
flutter test --update-goldens --dart-define=FIDJU_CAPTURE=true test/fidju_gallery_test.dart
```

Les captures sont rangées dans
`docs/design/captures/2026-11-22-mobile-socle-charte/`. Les libellés de démonstration
sont français ; cette galerie de composants ne modifie aucun écran d'app.

Vérifications : `flutter pub get`, `flutter analyze`, `flutter test`. Voir `../README.md`.

## File locale hors ligne (`lib/src/outbox/`)

File persistée des actions de modification, commune aux deux apps (ADR 0014, points 4 et 7 ; issue #284). Le paquet ne fournit pas de moteur SQLite : l'app passe l'exécuteur à `OutboxDatabase` (base chiffrée ouverte avant `runApp` pour le chauffeur, voir `mobile/chauffeur/README.md`), les tests une base en mémoire (`drift/native.dart`).

- **Enregistrer** : `OutboxRepository.enqueue(operation:, path:, body:)` génère la `Idempotency-Key`, écrit l'action AVANT l'envoi, tente l'envoi et rend `Sent`, `Rejected` ou `Queued`. Une route d'authentification (`/api/v1/auth/…`, `requestOtp`, `verifyOtp`) ou une lecture lève `OutboxRefusedException` sans rien écrire. `occurredAt` est conservé en base à titre d'information : l'appelant le place lui-même dans le corps quand la route l'accepte.
- **Renvoyer** : `OutboxProcessor`, dans l'ordre de création, une action à la fois (sauf les opérations que l'app déclare dans `OutboxConfig.independentOperations` : une telle action n'attend pas les actions créées avant elle, mais toutes celles créées après elle l'attendent ; créées avant, elles partent même si elle reste en file ; la file est relue entre deux actions d'un cycle ; `OutboxRepository.enqueue` d'une telle action rend la main dès que son sort est connu ; `retryIndependentNow()` la relance sans attendre l'attente croissante, `Retry-After` respecté ; par défaut, aucune, ordre strict ; un appel en cours n'est pas interrompu) ; 2xx ou 4xx définitive : action supprimée et résultat publié sur `outcomes` ; 5xx, 429, 409 `IDEMPOTENCY_REQUEST_IN_PROGRESS`, coupure : gardée, même clé, attente croissante (`OutboxConfig`, aucune valeur de production dans le paquet) ; 401 : pause jusqu'à `resume()`. `OutboxRunner` relance au démarrage, au retour du réseau (`NetworkStatus`) et à intervalle régulier.
- **Âge maximal** : 72 heures (`OutboxConfig.maxAge`), purge sans envoi à chaque cycle.
- **Utilisateur** : une action n'est envoyée que par son auteur (`CurrentUserSource`). `onUserChanged(nouveau)` purge la file du compte précédent et libère les actions isolées du nouveau compte ; `onSessionExpired(utilisateur)` isole ses actions (gardées, ni envoyées ni comptées, purgées à 72 heures) ; `onCurrentSessionExpired()` fait de même quand l'app ne connaît pas le compte. Le signalement au gestionnaire reste à faire (route à ajouter au contrat).
- **Interface** : `outboxStateProvider` (`OutboxStatus` : actions en attente et refusées) pour le bandeau hors ligne ; les dépendances techniques (`outboxDatabaseProvider`, `outboxApiClientProvider`, `currentUserSourceProvider`, `outboxConfigProvider`, `networkStatusProvider`) sont à fournir par l'app.
- **Contenu de la base** : méthode, chemin, corps JSON, clé, identifiant d'utilisateur, dates, essais, dernier code d'erreur. Jamais de jeton, d'en-tête `Authorization`, de mot de passe ni de code SMS ; aucun journal.

## Client STOMP (`lib/src/stomp/`)

Client STOMP 1.2 minimal du temps réel (`docs/api/websocket.md`, sections 1, 2 et 5), commun aux deux apps. Il ne sert qu'à recevoir : aucune trame `SEND` n'existe dans le paquet.

- **Connexion** : `StompClient` ouvre `wss://<hôte>/ws` (`stompUrlFor(ApiConfig)`, même règle que l'API : `https` obligatoire, `http` en debug vers un hôte local seulement), envoie `CONNECT` avec le jeton d'accès Keycloak en `Authorization: Bearer`, puis les `SUBSCRIBE` enregistrés. L'état passe à `connected` après l'envoi des abonnements : c'est le moment de relire par REST (ordre de la section 5).
- **Messages** : enveloppe commune lue par `StompEnvelope` (`type`, `messageId`, `sentAt`, `data`) ; un `messageId` déjà vu est écarté. Le récepteur ignore les types qu'il ne connaît pas ; la fusion par `revision` est faite par l'app.
- **Reconnexion** : délai doublé à chaque échec jusqu'à un plafond, avec une part aléatoire ; `reconnectNow()` au retour du réseau. Battements de cœur dans les deux sens, silence du serveur au-delà de la tolérance = connexion perdue. Ces valeurs sont des réglages techniques de l'app (`StompConfig`), pas des règles métier.
- **Trames `ERROR`** (section 5, étape 3) : `TOKEN_EXPIRED` et un premier `UNAUTHENTICATED` renouvellent le jeton (`StompAuth.renew`) puis reconnectent ; échec du renouvellement ou `UNAUTHENTICATED` après renouvellement : session terminée ; `ACCOUNT_DISABLED` : jetons supprimés, aucune reconnexion ; `TABLET_REVOKED` et `TABLET_IDENTITY_REQUIRED` : arrêt sans reconnexion (`StompStopReason.refused`) et session terminée comme par un `403` REST de même code (`StompAuth.tabletRefused`, motif `tabletRevoked` ou `tabletIdentityRequired`) ; `FORBIDDEN` répété : arrêt (`refused`), l'app suit alors par REST ; autre refus : délai croissant. `SessionStompAuth` branche ces cas sur `SessionController` (`renewAfterUnauthorized`, `endBecause`).
- **Garde-fous** : le client refuse toute adresse qui n'est pas `wss` (`ws` en debug vers un hôte local seulement), n'envoie jamais un jeton contenant un saut de ligne ou un octet nul, ferme un canal rendu après le délai de connexion, ferme la connexion si le texte en attente d'une trame dépasse `StompConfig.maxFrameLength`, et ne remet le délai de reconnexion à zéro qu'après une session restée ouverte (`stableConnection`) : des `TOKEN_EXPIRED` répétés ne bouclent donc pas sur renouvellement et `CONNECT` sans délai.
- **Aucun journal** : ni jeton, ni contenu de message. Pas de dépendance ajoutée : le canal est le `WebSocket` de `dart:io`, derrière l'interface `StompTransport` (faux canal en test).
