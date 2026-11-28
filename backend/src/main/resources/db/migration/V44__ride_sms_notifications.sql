-- L1-NOT-01, partie 3 : SMS de secours des étapes Acceptée et Sur place d'une course (issue #372).
--
-- Exécutée par Flyway sous le rôle fidju_migration. Les droits de fidju_app viennent des droits par défaut posés par
-- infra/recette/postgres/roles-coeur.sh : aucun GRANT ici, et aucun retrait dans afterMigrate.sql (le cœur insère).
--
-- NUMÉROTATION : V43 est prise par la pull request #425 (en cours) ; d'où V44. Si V44 est fusionnée avant V43, la
-- migration V43 sera hors ordre : Flyway la refuse sans outOfOrder (à traiter à la fusion).
--
-- Un SMS de secours au plus par course et par étape. Une ligne par couple (ride_id, status) dont l'envoi a été réservé
-- (la ligne est écrite avant l'appel à la passerelle, dans la transaction de l'écouteur) : un événement rejoué, ou une
-- course qui repasse par la même étape, n'envoie pas un second SMS. Un SMS refusé par la politique d'envoi ou en échec
-- chez le fournisseur n'est pas retenté : la ligne reste. Aucune donnée sur le destinataire ni sur le texte. Pas de clé
-- étrangère vers rides (module distinct, comme les autres tables du module notification). Aucune durée de conservation
-- ni purge ici : à décider (question ouverte pour la conformité) ; la ligne ne contient que deux identifiants
-- techniques et une date.

CREATE TABLE ride_sms_notifications (
    ride_id    uuid        NOT NULL,
    status     varchar(20) NOT NULL,
    created_at timestamptz NOT NULL,
    CONSTRAINT ride_sms_notifications_pk PRIMARY KEY (ride_id, status),
    CONSTRAINT ride_sms_notifications_status_ck CHECK (status IN ('ACCEPTEE', 'SUR_PLACE'))
);

COMMENT ON TABLE ride_sms_notifications IS
    'SMS de secours d''étape déjà réservés, par course et statut (L1-NOT-01) : un SMS au plus, aucune donnée personnelle.';
COMMENT ON COLUMN ride_sms_notifications.status IS 'Étape du SMS : ACCEPTEE ou SUR_PLACE (pas de SMS pour TERMINEE).';
COMMENT ON COLUMN ride_sms_notifications.created_at IS 'Réservation de l''envoi (UTC).';
