-- Paramètres du module chauffeurs (getDriverSettings et updateDriverSettings, /api/v1/admin/driver/settings ; contrat
-- 3.32.0, issue #838). Exécutée par Flyway sous le rôle fidju_migration ; les droits de fidju_app viennent des droits
-- par défaut, les droits plus étroits sont posés par le rappel afterMigrate.sql.
--
-- AUCUNE VALEUR PAR DÉFAUT : ni ligne insérée, ni DEFAULT. La table reste vide tant qu'un administrateur n'a pas réussi
-- un updateDriverSettings ; getDriverSettings répond alors 404 DRIVER_SETTINGS_NOT_SET. Aucune borne haute (question
-- ouverte 122 du README du contrat). Aucune donnée personnelle dans ces tables. Les réponses mémorisées de
-- Idempotency-Key vont dans driver_idempotent_requests (V5).

CREATE TABLE driver_settings (
    id                              smallint    NOT NULL,
    license_expiry_notice_days      integer     NOT NULL,
    planned_shift_tolerance_minutes integer     NOT NULL,
    updated_by_user_id              uuid        NOT NULL,
    updated_at                      timestamptz NOT NULL,
    CONSTRAINT driver_settings_pk PRIMARY KEY (id),
    CONSTRAINT driver_settings_single_row_ck CHECK (id = 1),
    CONSTRAINT driver_settings_notice_ck CHECK (license_expiry_notice_days >= 1),
    CONSTRAINT driver_settings_tolerance_ck CHECK (planned_shift_tolerance_minutes >= 0)
);

CREATE TABLE driver_settings_changes (
    id                         uuid        NOT NULL,
    changed_by_user_id         uuid        NOT NULL,
    changed_at                 timestamptz NOT NULL,
    previous_notice_days       integer,
    previous_tolerance_minutes integer,
    new_notice_days            integer     NOT NULL,
    new_tolerance_minutes      integer     NOT NULL,
    CONSTRAINT driver_settings_changes_pk PRIMARY KEY (id),
    CONSTRAINT driver_settings_changes_new_ck CHECK (new_notice_days >= 1 AND new_tolerance_minutes >= 0),
    -- Anciennes valeurs : les deux (modification) ou aucune (première saisie). IS NOT NULL est nécessaire : une
    -- comparaison avec NULL ne fait pas échouer un CHECK.
    CONSTRAINT driver_settings_changes_previous_ck CHECK (
        (previous_notice_days IS NULL AND previous_tolerance_minutes IS NULL)
        OR (previous_notice_days IS NOT NULL AND previous_tolerance_minutes IS NOT NULL
            AND previous_notice_days >= 1 AND previous_tolerance_minutes >= 0))
);

CREATE INDEX driver_settings_changes_at_idx ON driver_settings_changes (changed_at DESC);

COMMENT ON TABLE driver_settings IS
    'Paramètres du module chauffeurs en vigueur : une seule ligne (id = 1), vide tant que rien n''a été saisi ; aucune'
    ' valeur par défaut.';
COMMENT ON COLUMN driver_settings.license_expiry_notice_days IS 'Préavis d''expiration du permis, en jours.';
COMMENT ON COLUMN driver_settings.planned_shift_tolerance_minutes IS
    'Écart admis entre l''ouverture d''un service et le créneau planifié, en minutes.';
COMMENT ON COLUMN driver_settings.updated_by_user_id IS 'Identifiant du compte Keycloak (sub du jeton) de l''administrateur.';
COMMENT ON COLUMN driver_settings.updated_at IS 'Heure de la dernière modification, horloge du cœur (UTC).';

COMMENT ON TABLE driver_settings_changes IS
    'Journal des modifications des paramètres du module chauffeurs (updateDriverSettings) : qui, quand, anciennes et'
    ' nouvelles valeurs ; jamais modifié ni supprimé ; durée de conservation non fixée, aucune purge ; exposé par aucune'
    ' route.';
COMMENT ON COLUMN driver_settings_changes.changed_by_user_id IS
    'Auteur : identifiant du compte Keycloak de l''administrateur (sub du jeton).';
COMMENT ON COLUMN driver_settings_changes.changed_at IS 'Heure de la modification, horloge du cœur (UTC).';
COMMENT ON COLUMN driver_settings_changes.previous_notice_days IS
    'Anciennes valeurs (colonnes previous_*) : NULL à la première saisie.';
