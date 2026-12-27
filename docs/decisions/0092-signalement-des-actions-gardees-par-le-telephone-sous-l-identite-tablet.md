# 0092 — Signalement des actions gardées par le téléphone, sous l'identité `TABLET`

- Statut : acceptée.
- Date de proposition : 26 décembre 2026
- Date de décision : 27 décembre 2026
- Décideur : Moustapha, product owner titulaire, réponse écrite du 27 décembre 2026 : « #778 A B » (question 100 de `docs/api/README.md` : option A ; question 101 : option B).
- Proposée par : l'architecte de l'équipe FIDJU
- Complète : ADR 0040, point 5 (portée du rôle `TABLET`), dont elle ajoute une opération ; le reste de l'ADR 0040 est inchangé. Applique : ADR 0014, arbitrage 3.
- Remplace en partie : ADR 0065, conséquences (compte de service des téléphones non activé). Le reste de l'ADR 0065 est inchangé.
- Numérotation : 0092 était libre sur `main` et sur les branches distantes le 26 décembre 2026 (dernière ADR : 0091).
- Issue : #64, partie 1 (signalement seulement ; le réglage de la collecte hors service n'est pas traité, ADR 0065). Suites : #677 (suite 1), #674.

## Contexte

- ADR 0014, arbitrage 3 (23 octobre 2026) : les actions d'un chauffeur dont la session a expiré restent sur le téléphone jusqu'à sa reconnexion, 72 heures au plus. « Le gestionnaire est prévenu dès le retour du réseau qu'un service a des actions en attente d'un chauffeur déconnecté. » Le signalement est à ajouter au contrat avant la story du lot 1.
- Quand la session du chauffeur a expiré, la seule identité possible du téléphone est celle de son compte de service (`TABLET`). Aujourd'hui, aucun téléphone n'a d'identité `TABLET`, car son compte de service n'est pas activé (ADR 0065, conséquences ; `infra/scripts/enroler-tablette.sh`).
- ADR 0040, point 5 (C11) : le rôle `TABLET` n'a accès qu'à `submitPositions` et `getTabletReportingConfig` ; le contrat ajoute que l'ouvrir à une autre opération demande une nouvelle décision.
- `submitPositions` ne peut pas porter le signalement : sans service ouvert, le téléphone n'envoie aucune position pendant le pilote (ADR 0065, décision 1), et le cœur refuse aujourd'hui un lot `TABLET`.
- Issue #677 : sans signalement, l'encaissement en espèces d'un compte désactivé disparaît à 72 heures sans que personne le sache.

## Options

- **A (recommandée)** : ouvrir au rôle `TABLET` une seule opération de plus, `reportHeldDriverActions` (contrat 3.28.0). Le téléphone signale, par chauffeur, le service, le nombre d'actions par type et l'heure de la plus ancienne, sans contenu. Le gestionnaire le lit comme une alerte.
- **B** : pas de route `TABLET`. Le signalement part sous le jeton du prochain chauffeur connecté sur le téléphone (`DRIVER`). Pas de signalement tant que personne ne se connecte : il n'arrive pas « dès le retour du réseau ».
- **C** : rien de plus. Le gestionnaire n'apprend rien tant que le chauffeur ne se reconnecte pas. L'arbitrage 3 n'est pas appliqué.

## Décision

Option A, retenue par le product owner titulaire le 27 décembre 2026 :

1. Le rôle `TABLET` est admis par `submitPositions`, `getTabletReportingConfig` et `reportHeldDriverActions`. Toute autre opération le refuse, comme avant (C11). Les tests du refus par défaut s'étendent à cette liste.
2. Le signalement ne porte ni montant, ni motif d'écart, ni course, ni donnée du passager, ni position, ni contenu des actions. Il ne désigne ni véhicule ni téléphone : le téléphone vient du jeton (règle « Tablette appelante »).
3. Un faux signalement venu d'un téléphone volé ne crée qu'une alerte au gestionnaire. Il n'agit ni sur un service, ni sur une caisse, ni sur un compte. La révocation (`revokeTablet`) y met fin.

## Conséquences

- Contrat 3.28.0 : `reportHeldDriverActions`, alerte `HELD_DRIVER_ACTIONS` réservée au gestionnaire de flotte (`/topic/alerts/driver-activity`). L'opération peut être codée depuis l'acceptation de cette ADR. Fermeture de l'alerte selon l'option B de la question 101, tranchée le même jour : fermeture automatique si tout a été renvoyé ; après une suppression à 72 heures, accusé de réception du gestionnaire.
- Back-end : route, contrôle des rôles par le client émetteur (`ClientRolePolicy`), tests du refus par défaut, colonnes d'alerte (migration Flyway).
- App chauffeur : obtenir un jeton `TABLET` (flux client credentials de l'ADR 0040), aujourd'hui absent de l'app ; envoyer le signalement après chaque changement de ce qui est gardé.
- DevOps : activer le compte de service des téléphones, possible depuis l'acceptation de cette ADR ; mettre à jour `infra/scripts/enroler-tablette.sh`, `infra/scripts/controler-clients-tablette.sh` et la procédure de révocation en cas de vol.
- Risque résiduel de l'ADR 0040 (téléphone volé et allumé) : avec un jeton `TABLET`, le voleur accède aux positions et au signalement des actions gardées, et plus seulement aux positions.
- Conformité : nouveau traitement de données d'activité du chauffeur (nombre d'actions gardées, heures), à inscrire au registre.
