# 0015 — Format des identifiants et gestion des fuseaux horaires

- Statut : acceptée
- Date : 23 octobre 2026
- Décideur : Moustapha, product owner (accord écrit du 23 octobre 2026, 20 h 38 UTC, sur la PR #21)

## Contexte

Le contrat d'API (`docs/api/openapi.yaml` 2.0.0, préfixe `/api/v1`) déclare les identifiants de ressources en `format: uuid` et renvoie le format définitif à l'ADR de la story L0-02 (conventions du contrat ; question ouverte 24 de `docs/api/README.md`). Il fixe déjà :

- `Idempotency-Key` : UUID généré par le client une fois par action métier et conservé lors des renvois ;
- `installationId` : UUID généré par l'app au premier lancement ;
- identifiant d'un utilisateur, et donc d'un chauffeur : identifiant Keycloak ;
- positions : dédoublonnées par (véhicule, source, `recordedAt`), sans identifiant propre ;
- jeton de lien de partage : chaîne opaque de 16 à 128 caractères, pas un UUID ;
- dates : chaînes `date-time` (RFC 3339) en UTC avec le suffixe `Z`, affichage en `Africa/Dakar` par les clients ;
- depuis la version 2.0.0 (ADR 0011 et 0013), deux autres formes, toutes deux rattachées au fuseau `Africa/Dakar` : des dates calendaires `format: date` (délivrance et expiration d'une pièce du dossier chauffeur, échéance d'un plan d'entretien, `Alert.dueDate`) et des heures locales `HH:MM` avec jours de la semaine (heures d'ouverture `OperatingHours`, `timeZone: Africa/Dakar`).

`CLAUDE.md` impose le stockage des dates en UTC et leur affichage dans le fuseau `Africa/Dakar`. Il reste à fixer la version d'UUID, le lieu de génération, les types de stockage et les types à utiliser dans le cœur Java, les apps Dart et le back-office Angular.

## Décision

### Identifiants

1. **Ressources créées par le cœur** (course, événement de course, proposition, paiement, remboursement, reçu et envoi de reçu par SMS, service, remise de caisse, créneau planifié, pièce du dossier chauffeur, véhicule, tablette, relevé de kilométrage, plan d'entretien, entretien réalisé, code promotionnel et usage, zone, alerte, note, signalement, estimation, repère…) : **UUID version 7** (RFC 9562), générés **par le cœur Java** au moment de la création, avant l'insertion. Ils restent triables par date de création, ce qui garde les index B-tree compacts.
2. **Génération** : un seul composant `IdGenerator` dans le paquet technique partagé du cœur (`sn.fidju.shared`), adossé à la bibliothèque `com.fasterxml.uuid:java-uuid-generator` (générateur « time-based epoch », version 7). Aucune valeur par défaut générée par la base (`gen_random_uuid()`, séquence), pour ne pas dépendre de la version de PostgreSQL ni laisser deux sources de génération.
3. **Exceptions, déjà contractuelles** :
   - **Utilisateurs** : l'identifiant est celui de Keycloak (attribut `sub` du jeton), généré par Keycloak. Le cœur le reprend tel quel, quelle que soit sa version d'UUID. Le profil chauffeur partage cet identifiant.
   - **Positions** : pas d'identifiant ; clé naturelle (véhicule, source, `recordedAt`) dans l'hypertable.
   - **Jeton de lien de partage** : secret aléatoire d'au moins 128 bits tiré d'un générateur cryptographique (`SecureRandom`), encodé en base64url. Jamais un UUID v7, qui révèle son heure de création et se devine en partie.
   - **Références des fournisseurs** (Wave, Orange Money) : chaînes conservées telles quelles, à côté de l'identifiant FIDJU du paiement ou du remboursement.
   - **Identité `TABLET`** (ADR 0011) : l'identifiant du compte de service Keycloak de la tablette est conservé tel quel, à côté de l'identifiant FIDJU de la tablette (UUID v7, point 1). Le mécanisme d'authentification de l'appareil reste à fixer (question 22 de `docs/api/README.md`).
4. **Identifiants générés par les apps** : `Idempotency-Key` et `installationId` sont des **UUID version 4** (aléatoires), générés par le paquet Dart `uuid`. La version 4 ne dépend pas de l'horloge de l'appareil, qui n'est pas fiable. Le serveur accepte toute version d'UUID valide pour ces champs et n'en tire aucun ordre. Les apps ne choisissent jamais l'identifiant d'une ressource : la création sûre hors ligne repose sur `Idempotency-Key`.
5. **Messages WebSocket** : `messageId` est un UUID v7 généré par le cœur (les exemples de `websocket.md` suivent déjà cette forme).
6. **Stockage** : type PostgreSQL `uuid` (16 octets) pour toute clé primaire et étrangère ; jamais de `text` ni de `bigserial` exposé.
7. **Exposition dans l'API** : forme canonique en minuscules sur 36 caractères, comme le prévoit `format: uuid`. Pour les clients, un identifiant est **opaque** : ils ne l'analysent pas, n'en extraient pas de date et ne trient pas dessus. Les tris de l'API portent sur des champs explicites (`createdAt`, `sequence`…). Les numéros lisibles (immatriculation, numéro de flotte, matricule, qui est aussi l'identifiant de connexion du chauffeur selon l'ADR 0010, texte d'un code promotionnel, numéro de reçu) ne sont pas des identifiants techniques. Le format du numéro de reçu reste à fixer (question 28 de `docs/api/README.md`).
8. **Événements internes entre modules** : ils portent les identifiants UUID des ressources concernées et une date `occurredAt` (voir `docs/conception/evenements-modules.md`).

### Dates et fuseaux

1. **Stockage** : tout instant est une colonne `timestamptz`. La session JDBC, la JVM et les conteneurs tournent en UTC (`hibernate.jdbc.time_zone=UTC`, `-Duser.timezone=UTC`, `TZ=UTC`). Le type `timestamp` sans fuseau est interdit pour un instant. Le type `date` ne sert qu'à une date calendaire sans heure, et le type `time` sans fuseau qu'à une heure locale d'ouverture (point 10).
2. **Précision** : le cœur tronque à la milliseconde tout instant reçu (`Instant.truncatedTo(ChronoUnit.MILLIS)`) avant stockage et comparaison, et sérialise avec au plus trois décimales. Un `recordedAt` renvoyé par la tablette après une coupure retombe ainsi exactement sur la même clé de dédoublonnage, quelle que soit la précision de l'horloge d'origine.
3. **Cœur Java** : `java.time.Instant` dans le domaine, les entités et les événements. `OffsetDateTime` n'est toléré qu'aux frontières qui l'imposent (bibliothèque tierce) et converti aussitôt. `LocalDateTime` est interdit pour un instant. `LocalDate`, `LocalTime` et `DayOfWeek` ne servent qu'aux dates calendaires et aux heures locales du point 10. L'heure courante vient d'un `java.time.Clock` injecté (UTC), remplacé par une horloge fixe dans les tests. Jackson : `WRITE_DATES_AS_TIMESTAMPS` désactivé, sortie RFC 3339 avec `Z`.
4. **Sérialisation API et WebSocket** : chaînes RFC 3339 en UTC avec le suffixe `Z`, comme le contrat le fixe (par exemple `2026-10-21T09:14:03.120Z`). Les apps et le back-office envoient leurs dates sous la même forme ; une date sans indication de fuseau est refusée (`400 VALIDATION_ERROR`).
5. **Heure métier** : quand le cœur doit raisonner en jour ou en heure locale (journée de service, bornes d'un rapport, heures d'ouverture, échéance d'entretien par date, préavis d'expiration du permis), il utilise le fuseau `Africa/Dakar` lu dans une seule propriété de configuration (`fidju.business-zone`), jamais le fuseau du serveur. `Africa/Dakar` est aujourd'hui UTC+0 sans heure d'été : le code ne doit pas s'appuyer sur cette égalité.
6. **Horloge des appareils** : elle n'est pas une référence. Les heures déclarées par un appareil (`occurredAt`, `recordedAt`) sont conservées comme information, à côté de l'heure de réception du serveur, qui fait foi pour les délais (proposition de course, escalade d'alerte, tablette silencieuse, délai d'attente du paiement mobile). Seule exception, fixée par le contrat : le classement d'une position (en service, hors service, hors des heures d'ouverture) suit son heure de mesure `recordedAt`, bornée par le rejet des points datés du futur (`TIMESTAMP_IN_FUTURE`).
7. **Apps Flutter** : `DateTime` en UTC dans tout le code (`DateTime.parse` sur une chaîne en `Z`, `toUtc().toIso8601String()` à l'envoi). L'affichage convertit en `Africa/Dakar` par le paquet `timezone` (base IANA embarquée), **quel que soit le fuseau réglé sur le téléphone**, puis formate avec `intl` selon la langue de l'utilisateur.
8. **Back-office Angular** : les dates restent des chaînes ISO ou des `Date` jusqu'à l'affichage ; un seul tube d'affichage partagé formate avec `Intl.DateTimeFormat` et `timeZone: 'Africa/Dakar'`. Les bornes saisies dans un filtre (journée, période) sont interprétées en `Africa/Dakar` puis converties en instants UTC pour les paramètres `from` et `to`.
9. **Durées** : entiers dont l'unité est dans le nom, comme le fait déjà le contrat : `…Seconds` (`pickupEtaSeconds`, `mobilePaymentTimeoutSeconds`), `…Minutes` (`plannedShiftToleranceMinutes`), `…Days` (`licenseExpiryNoticeDays`, `intervalDays`) ; `java.time.Duration` dans le cœur pour les secondes et les minutes. Les `…Days` sont des jours calendaires du fuseau `Africa/Dakar` (point 10), comptés en `LocalDate`, pas en tranches de 24 heures.
10. **Dates calendaires et heures locales** (contrat 2.0.0) :
    - **Dates `format: date`** (`YYYY-MM-DD`) : jour du fuseau `Africa/Dakar`, sans heure ni fuseau. Colonne `date`, `LocalDate` dans le cœur. Elles ne sont jamais converties en instant pour être stockées ou transmises. Pour comparer à l'instant présent (permis expiré, échéance atteinte), le cœur prend la date du jour dans le fuseau métier (point 5) ;
    - **Heures d'ouverture** : jours de la semaine et heures `HH:MM` locales du fuseau `Africa/Dakar` (`OperatingHours.timeZone`). Colonnes `time` sans fuseau, `LocalTime` et `DayOfWeek` dans le cœur. Une position (instant UTC) est convertie dans le fuseau métier avant d'être comparée aux plages. Une plage dont l'heure de fermeture précède l'heure d'ouverture passe minuit et se rattache au jour d'ouverture, comme le fixe le contrat ;
    - **Apps Flutter** : une date calendaire reste une date (année, mois, jour), jamais un `DateTime` UTC qu'un changement de fuseau décalerait d'un jour. La tablette évalue les heures d'ouverture dans le fuseau `Africa/Dakar` par le paquet `timezone`, quel que soit le fuseau réglé sur l'appareil (ADR 0014, point 6) ;
    - **Back-office Angular** : une date calendaire reste la chaîne `YYYY-MM-DD` jusqu'à l'affichage, formatée sans conversion de fuseau ; une heure d'ouverture reste la chaîne `HH:MM`.

## Conséquences

- La question ouverte 24 de `docs/api/README.md` est levée sans modifier le contrat : `format: uuid` reste valable pour UUID v4 et v7.
- La story L0-04 ajoute au squelette back-end `IdGenerator`, le `Clock` injecté et la configuration UTC (JVM, JDBC, Jackson), et au squelette `infra/` la variable `TZ=UTC` des conteneurs.
- Migrations Flyway : clés `uuid` sans valeur par défaut, instants en `timestamptz`, dates calendaires en `date`, heures d'ouverture en `time`. Une revue refuse `timestamp` sans fuseau, `serial` et `bigserial` pour une clé.
- Tests : génération d'UUID v7 croissants, troncature à la milliseconde, rejet d'une date sans fuseau, affichage en `Africa/Dakar` avec un appareil réglé sur un autre fuseau, date calendaire inchangée quel que soit le fuseau de l'appareil, classement d'une position contre une plage d'ouverture qui passe minuit.
- Un UUID v7 révèle l'heure de création de la ressource : sans conséquence pour des ressources accessibles seulement à des utilisateurs authentifiés et dont la date de création est déjà renvoyée (`createdAt`). C'est la raison pour laquelle le jeton public de partage n'en est pas un.
- La disponibilité des formats de date en wolof dans `intl` est à vérifier pendant L0-04 ; si elle manque, le format de repli sera soumis au product owner.
