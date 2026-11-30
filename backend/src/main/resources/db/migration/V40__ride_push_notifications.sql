-- L1-NOT-01, partie 2 : notification push des étapes Acceptée, Sur place et Terminée d'une course (issue #372).
--
-- Exécutée par Flyway sous le rôle fidju_migration. Les droits de fidju_app viennent des droits par défaut posés par
-- infra/recette/postgres/roles-coeur.sh : aucun GRANT ici, et aucun retrait dans afterMigrate.sql (le cœur insère).
--
-- NUMÉROTATION : V39 est prise par la pull request #409 (en cours) ; d'où V40. Si V40 est fusionnée avant V39, la
-- migration V39 sera hors ordre : Flyway la refuse sans outOfOrder (à traiter à la fusion).
--
-- Déduplication de l'écouteur de RideStatusChanged (règle 7 de docs/conception/evenements-modules.md : clé métier
-- rideId + version). Une ligne par couple (ride_id, version) dont la notification a été traitée : un événement livré deux
-- fois n'envoie qu'une notification. Aucune donnée sur le destinataire, le jeton, le texte ou le résultat de l'envoi.
-- Pas de clé étrangère vers rides (module distinct, comme les autres tables du module notification). Aucune durée de
-- conservation ni purge ici : à décider (question ouverte pour la conformité) ; la ligne ne contient que deux
-- identifiants techniques et une date.

CREATE TABLE ride_push_notifications (
    ride_id    uuid        NOT NULL,
    version    bigint      NOT NULL,
    created_at timestamptz NOT NULL,
    CONSTRAINT ride_push_notifications_pk PRIMARY KEY (ride_id, version),
    CONSTRAINT ride_push_notifications_version_ck CHECK (version >= 0)
);

COMMENT ON TABLE ride_push_notifications IS
    'Notifications push d''étape déjà traitées, par course et version d''événement (L1-NOT-01) : déduplication, aucune donnée personnelle.';
COMMENT ON COLUMN ride_push_notifications.version IS 'Rang de l''événement dans la course (RideStatusChanged.version).';
COMMENT ON COLUMN ride_push_notifications.created_at IS 'Traitement de l''événement (UTC).';
