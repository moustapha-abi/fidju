# 0093 — Alerte de sécurité gardée sur le téléphone, signalée à l'opérateur

- Statut : proposée.
- Date de proposition : 27 décembre 2026
- Décideur attendu : Moustapha, product owner titulaire. Principe déjà décidé par écrit le 27 décembre 2026 (issue #783, question 3 hors PR : « Oui », puis option « A + mise en avant (Recommandé) ») ; cette ADR en fixe la forme technique et reste proposée jusqu'à son accord écrit.
- Proposée par : l'architecte de l'équipe FIDJU
- Complète : ADR 0092 (signalement des actions gardées sous l'identité `TABLET`), sans la modifier. L'alerte `HELD_DRIVER_ACTIONS` reste réservée au gestionnaire de flotte, avec sa règle de fermeture (question 101, option B). Applique : ADR 0014, arbitrage 3 ; L1-SAF-01.
- Numérotation : 0093 était libre sur `main` et sur les branches distantes le 27 décembre 2026 (dernière ADR : 0092).
- Issue : #783 (L1-DRV-01), suite 1 de la question 3. Suites : avis `conformite`, `design` (propositions 67 et 68), `backend`, `backoffice`.

## Contexte

- Session du chauffeur expirée sans réseau : ses actions restent à l'écart sur le téléphone, jusqu'à sa reconnexion ou jusqu'à 72 heures (ADR 0014, arbitrage 3). Une « Alerte de sécurité » (`triggerSafetyAlert`) peut en faire partie (`HeldDriverActionType` `SAFETY_ALERT`, contrat 3.28.0).
- Depuis l'ADR 0092, le téléphone signale ces actions sous son identité `TABLET` (`reportHeldDriverActions`). Le cœur en fait une alerte `HELD_DRIVER_ACTIONS`, visible du seul gestionnaire de flotte et diffusée sur `/topic/alerts/driver-activity` uniquement (`websocket.md`, section 3.8).
- L'opérateur, qui reçoit les alertes de sécurité (L1-SAF-01), n'apprend donc rien d'une alerte de sécurité restée sur le téléphone. Il ne la voit que si le chauffeur se reconnecte et que son renvoi est accepté.
- Décision du titulaire du 27 décembre 2026 (issue #783) : l'opérateur la reçoit aussi, dans le bandeau des alertes de sécurité (proposition 67 de `docs/design/README.md`), sous le libellé « Alerte de sécurité gardée sur le téléphone », avec le chauffeur et le véhicule, sans contenu ni position. Elle est mise en avant dans le panneau du gestionnaire de flotte (proposition 68).
- Le courtier en mémoire ne filtre pas un même sujet selon le rôle de l'abonné (`websocket.md`, section 3.7). Une alerte `HELD_DRIVER_ACTIONS` ne peut donc pas passer par `/topic/alerts` sans être lue par tous les rôles du back-office, encaissements compris.
- Le signalement 3.28.0 donne l'heure de la plus ancienne action gardée, tous types confondus (`oldestHeldAt`), mais pas celle de la plus ancienne alerte de sécurité gardée.

## Options

- **A (recommandée) : type d'alerte dédié `HELD_SAFETY_ALERT` sur `/topic/alerts`.** Le cœur ouvre une alerte à part, par téléphone et par chauffeur, quand un signalement compte au moins une `SAFETY_ALERT` gardée. Elle passe par les messages existants (`ALERT_RAISED`, `ALERT_UPDATED`), les lectures (`listAlerts`, `getAlert`) et l'accusé (`acknowledgeAlert`). Elle ne porte que le chauffeur, le véhicule, le nombre d'alertes gardées et les heures. Coût : une valeur d'énumération, un champ facultatif en entrée, deux champs de sortie.
- **B : message dédié** (par exemple `HELD_SAFETY_ALERT_CHANGED`) sur `/topic/alerts`, hors de l'objet `Alert`. Il faudrait une route de lecture pour l'état initial et la resynchronisation (`websocket.md`, section 5), un schéma, un accusé et un cycle propres. Le bandeau, qui se charge par `listAlerts`, aurait deux sources à fusionner. Plus de surface pour le même contenu.
- **C : publier aussi `HELD_DRIVER_ACTIONS` sur `/topic/alerts`.** Écartée : tous les rôles du back-office liraient les encaissements et les autres actions gardées. C'est contraire à la restriction de l'ADR 0092 et de la section 3.8.
- **D : créer une alerte `SAFETY` à partir du signalement.** Écartée. Sans course ni position, elle déclencherait l'escalade par SMS sur une simple déclaration du téléphone, qu'un appareil volé peut forger. Puis elle ferait doublon avec l'alerte réelle, à son renvoi.

## Décision proposée

Option A.

1. **Type d'alerte `HELD_SAFETY_ALERT`** (module `tracking`, contrat 3.29.0). Il est ouvert à côté de l'alerte `HELD_DRIVER_ACTIONS`, qui reste inchangée et continue à compter les `SAFETY_ALERT` dans `heldActions`. Il est produit par le même traitement de `reportHeldDriverActions`. Aucun événement de module nouveau : l'alerte `SAFETY` est déjà créée dans `tracking` par `AlertRegistry`, à la demande de `safety`.
2. **Destinataires.** Diffusée sur `/topic/alerts`, comme `SAFETY`. Elle est donc lue par les quatre rôles qui y sont abonnés (`OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN`), et rendue de même par `listAlerts` et `getAlert`. Accusé par `OPERATOR`, `FLEET_MANAGER` et `ADMIN`, comme toute alerte (`acknowledgeAlert`). C'est le seul cas où une donnée issue de `reportHeldDriverActions` atteint un autre rôle que le gestionnaire de flotte.
3. **Données servies.** `driver` (prénom et nom, `DriverSummary`), `vehicle` (véhicule du téléphone à la réception du signalement, ou `null`), `heldActions` limité à l'entrée `SAFETY_ALERT` (nombre d'alertes de sécurité gardées), `heldSince` (heure, sur le téléphone, de la plus ancienne alerte de sécurité gardée) et `heldExpiresAt` (`heldSince` plus 72 heures). Jamais de contenu, de course, de position, de donnée du passager, ni d'autre type d'action. `tabletId`, `shiftId`, `rideId`, `position`, `passenger`, `raisedBy` et `expiredActions` valent `null`.
4. **Heure de la plus ancienne alerte gardée.** Nouveau champ facultatif en entrée, `HeldDriverActions.oldestHeldSafetyAlertAt`. Il est obligatoire et non `null` quand `heldActions` compte une `SAFETY_ALERT` (sinon `null` ou absent). Un téléphone qui ne l'envoie pas encore est accepté. Dans ce cas, `heldSince` et `heldExpiresAt` valent `null` (« heure inconnue ») : `oldestHeldAt` n'est pas repris, car il peut dater d'une autre action plus ancienne.
5. **Ouverture.** Au plus une alerte `HELD_SAFETY_ALERT` non résolue par téléphone et par chauffeur. Elle est créée (`OPEN`, `ALERT_RAISED`) par le premier signalement appliqué qui compte au moins une `SAFETY_ALERT` gardée pour ce chauffeur, quand aucune alerte de ce type n'est ouverte pour ce couple. Elle est mise à jour (`ALERT_UPDATED`) à chaque signalement qui change ce nombre ou cette heure. Un signalement plus ancien que le dernier appliqué ne change ni n'ouvre rien (règle 3.28.0 des actions gardées).
6. **Fermeture** (`RESOLVED`, automatique, que l'alerte soit `OPEN` ou `ACKNOWLEDGED`, avec `ALERT_UPDATED`), au premier des deux cas suivants :
   - **l'alerte réelle arrive** : le cœur crée une alerte `SAFETY` déclenchée par ce même chauffeur (`raisedBy.role` `DRIVER`), depuis ce même téléphone (règle « Tablette appelante »), après l'ouverture de l'alerte gardée. Issue `SAFETY_ALERT_RECEIVED`, avec `safetyAlertId`. L'`ALERT_RAISED` de l'alerte `SAFETY` part avant l'`ALERT_UPDATED` qui ferme l'alerte gardée. Le bandeau ne se vide donc jamais entre les deux.
   - **le téléphone ne la garde plus** : un signalement appliqué ne compte plus de `SAFETY_ALERT` gardée pour ce chauffeur. Issue `EXPIRED_ON_PHONE` si ce même signalement compte une suppression nouvelle de `SAFETY_ALERT` (excédent de `expiredActionTotals`, sans double comptage, ADR 0092). Sinon, issue `NO_LONGER_HELD` : renvoyée, mais aucune alerte réelle n'a été créée, par exemple après un refus `409 RIDE_NOT_ACTIVE`.

   La fermeture est journalisée avec son auteur : le cœur pour l'arrivée de l'alerte réelle, le téléphone pour un signalement. Une alerte `RESOLVED` n'est jamais rouverte. Un signalement qui compte de nouveau une `SAFETY_ALERT` gardée ouvre une nouvelle alerte : c'est le cas si plusieurs alertes étaient gardées et qu'une seule est arrivée. Ni la fermeture du service, ni la désactivation du compte, ni la révocation du téléphone ne la ferment (même règle que `HELD_DRIVER_ACTIONS`).
7. **Accusé de réception.** Possible, jamais exigé pour fermer : `OPEN` vers `ACKNOWLEDGED`, auteur et heure journalisés, commentaire facultatif. Pas d'escalade par SMS (`escalatedBySmsAt` à `null`) : l'escalade reste propre à l'alerte `SAFETY` réelle.
8. **Mise en avant chez le gestionnaire de flotte.** Rien de nouveau dans le contrat. L'alerte `HELD_DRIVER_ACTIONS` porte déjà l'entrée `SAFETY_ALERT` dans `heldActions`, et le gestionnaire reçoit aussi l'alerte `HELD_SAFETY_ALERT` sur `/topic/alerts`. La forme de la mise en avant revient à `design` (proposition 68).

## Conséquences

- Contrat 3.29.0 (mineure) : valeur `HELD_SAFETY_ALERT` de `AlertType`, champ d'entrée facultatif `HeldDriverActions.oldestHeldSafetyAlertAt`, champs de sortie `Alert.heldSafetyOutcome` (schéma `HeldSafetyAlertOutcome`) et `Alert.safetyAlertId`. `websocket.md`, sections 3.3 et 3.8. Le contrat est écrit avec l'ADR proposée. Le code n'est pas écrit avant son acceptation.
- Back-end (`tracking`) : ouverture et mise à jour dans le traitement du signalement ; fermeture à la création d'une alerte `SAFETY` par le chauffeur depuis le même téléphone ; visibilité de `HELD_SAFETY_ALERT` égale à celle de `SAFETY` (`AlertVisibility`) ; migration Flyway si la contrainte du type d'alerte ou les deux colonnes nouvelles l'exigent.
- App chauffeur : envoyer `oldestHeldSafetyAlertAt` dans chaque signalement qui compte une `SAFETY_ALERT`.
- Back-office : ligne « Alerte de sécurité gardée sur le téléphone » dans le bandeau des alertes de sécurité, sans « Voir sur la carte » ni « Voir la course » (ni position ni course) ; mise en avant dans le panneau du gestionnaire. Maquettes par `design` d'abord.
- Risque, sur le modèle de l'ADR 0092 (décision 3) : un téléphone volé et allumé, avec son jeton `TABLET`, peut faire apparaître une fausse alerte gardée chez l'opérateur. Elle n'agit sur rien, ne déclenche aucun SMS, et la révocation (`revokeTablet`) y met fin pour les signalements suivants.
- Limite : l'opérateur n'est prévenu que lorsque le téléphone retrouve le réseau et un jeton `TABLET`. Sans réseau, rien n'arrive. Ce n'est pas la réception « immédiate » de L1-SAF-01, qui vise l'alerte réelle.
- Conformité : le nom du chauffeur et l'heure d'une alerte qu'il a déclenchée hors ligne, une donnée d'activité du chauffeur, sont transmis à l'opérateur, au support et à l'administrateur. Avis de l'agent `conformite` et inscription au registre attendus avant l'acceptation.

## Questions ouvertes (règles métier non écrites, au titulaire)

Le contrat n'en suppose aucune réponse ; elles sont reprises en questions 104 à 108 de `docs/api/README.md`.

1. **Fermeture sans alerte réelle** (`EXPIRED_ON_PHONE`, `NO_LONGER_HELD`). La décision du 27 décembre ferme l'alerte dès que le téléphone ne la garde plus : le contrat l'applique. Faut-il plutôt exiger, dans ces deux cas, l'accusé de l'opérateur avant la fermeture, comme l'option B de la question 101 pour une action supprimée ? Sinon, une alerte de sécurité perdue disparaît du bandeau sans que personne l'ait vue.
2. **Renvoi refusé après la course.** Une alerte de sécurité renvoyée après la fin de sa course est refusée (`409 RIDE_NOT_ACTIVE`, `triggerSafetyAlert`) : l'alerte réelle n'arrive jamais. Faut-il accepter ce renvoi tardif (L1-SAF-01), ou s'en tenir à l'issue `NO_LONGER_HELD` ?
3. **Escalade par SMS.** Aucune pour l'alerte gardée. Faut-il un SMS aux numéros d'escalade si elle n'est pas accusée dans le délai de `getSafetySettings` ?
4. **Rôles.** La décision nomme l'opérateur. Par `/topic/alerts`, le support et l'administrateur la reçoivent aussi, comme une alerte `SAFETY`. À confirmer. Une destination réservée à l'opérateur et au gestionnaire est possible, au prix d'un abonnement de plus.
5. **Téléphone révoqué ou compte désactivé** (questions 1 et 2 hors PR de l'issue #783, encore ouvertes) : sans nouveau signalement, l'alerte gardée peut rester ouverte sans fin. Elle suivra la règle retenue pour `HELD_DRIVER_ACTIONS`.
