-- L1-TRK-01 (issue #123, partie 1 « routes des paramètres de suivi côté cœur ») : paramètres de suivi
-- (getTrackingSettings et updateTrackingSettings, /api/v1/admin/tracking/settings ; contrat 3.18.0 : « Action
-- journalisée »). Cette migration ne porte que la saisie et son journal : le cœur ne lit pas encore ces valeurs pour
-- recevoir les lots, créer l'alerte « tablette silencieuse » ou renseigner PositionBatchResult et
-- getTabletReportingConfig (partie 2).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. Les droits plus étroits sur
-- tracking_settings_changes (SELECT et INSERT seuls) et sur tracking_settings (ni DELETE ni TRUNCATE) sont posés par le
-- rappel afterMigrate.sql.
--
-- AUCUNE VALEUR PAR DÉFAUT, nulle part : ni ligne insérée par cette migration, ni DEFAULT sur une colonne. Les
-- cadences, les heures d'ouverture et les seuils sont à fixer par le product owner titulaire (question ouverte 12 du
-- README du contrat) ; la table reste vide tant qu'un administrateur n'a pas réussi un updateTrackingSettings, et
-- getTrackingSettings répond alors 404 TRACKING_SETTINGS_NOT_SET. Aucune borne haute ni aucun ordre entre les cadences :
-- le contrat n'en fixe pas.
--
-- 1. tracking_settings : l'ensemble des paramètres en vigueur, UNE SEULE LIGNE au plus (CHECK id = 1 : constante de
--    structure, la clé primaire interdit une seconde ligne). Les cinq valeurs du contrat (trois cadences, heures
--    d'ouverture, seuil de déplacement hors service, délai de la tablette silencieuse, taille maximale d'un lot) sont
--    toujours écrites ensemble. Chaque entier est au moins 1 (int32). Les heures d'ouverture sont un document JSON
--    (jsonb) de la forme du schéma OperatingHours ({"timeZone":"Africa/Dakar","slots":[{"daysOfWeek":[...],
--    "opensAt":"HH:MM","closesAt":"HH:MM"}]}) : le contrôle du détail (jours sans doublon, format HH:MM) est fait par le
--    cœur avant l'écriture ; la base garantit le fuseau et au moins une plage.
--    Aucune donnée personnelle dans ces tables.
--
-- 2. tracking_settings_changes : journal d'audit, une ligne par modification effective, écrite dans la transaction de
--    la modification. Qui (sub du jeton de l'administrateur, jamais son nom ni son téléphone), quand (horloge du cœur,
--    UTC), anciennes et nouvelles valeurs (ensemble complet, au format du schéma TrackingSettings). À la première
--    saisie, les anciennes valeurs sont NULL. Une ligne n'est jamais modifiée ni supprimée ; durée de conservation non
--    fixée, aucune purge ; aucune route n'expose ce journal. Pas de clé étrangère vers users : la trace survit au
--    compte de l'auteur. Identifiants UUID v7 générés par le cœur, sans valeur par défaut.
--
-- La table des réponses mémorisées de Idempotency-Key du module (tracking_idempotent_requests, V9) sert aussi à
-- updateTrackingSettings : aucune nouvelle table pour l'idempotence.

CREATE TABLE tracking_settings (
    id                                  smallint    NOT NULL,
    idle_seconds                        integer     NOT NULL,
    on_ride_seconds                     integer     NOT NULL,
    off_duty_seconds                    integer     NOT NULL,
    operating_hours                     jsonb       NOT NULL,
    off_duty_movement_threshold_meters  integer     NOT NULL,
    silent_tablet_threshold_seconds     integer     NOT NULL,
    max_batch_size                      integer     NOT NULL,
    updated_by_user_id                  uuid        NOT NULL,
    updated_at                          timestamptz NOT NULL,
    CONSTRAINT tracking_settings_pk PRIMARY KEY (id),
    CONSTRAINT tracking_settings_single_row_ck CHECK (id = 1),
    CONSTRAINT tracking_settings_intervals_ck CHECK (
        idle_seconds >= 1 AND on_ride_seconds >= 1 AND off_duty_seconds >= 1),
    CONSTRAINT tracking_settings_thresholds_ck CHECK (
        off_duty_movement_threshold_meters >= 1 AND silent_tablet_threshold_seconds >= 1 AND max_batch_size >= 1),
    -- Forme du schéma OperatingHours : fuseau Africa/Dakar et au moins une plage.
    CONSTRAINT tracking_settings_operating_hours_ck CHECK (
        jsonb_typeof(operating_hours) = 'object'
        AND operating_hours ->> 'timeZone' = 'Africa/Dakar'
        AND jsonb_typeof(operating_hours -> 'slots') = 'array'
        AND jsonb_array_length(operating_hours -> 'slots') >= 1)
);

CREATE TABLE tracking_settings_changes (
    id                  uuid        NOT NULL,
    changed_by_user_id  uuid        NOT NULL,
    changed_at          timestamptz NOT NULL,
    previous_settings   jsonb,
    new_settings        jsonb       NOT NULL,
    CONSTRAINT tracking_settings_changes_pk PRIMARY KEY (id),
    CONSTRAINT tracking_settings_changes_previous_ck CHECK (
        previous_settings IS NULL OR jsonb_typeof(previous_settings) = 'object'),
    CONSTRAINT tracking_settings_changes_new_ck CHECK (jsonb_typeof(new_settings) = 'object'),
    -- Une modification change quelque chose : la nouvelle valeur diffère de l'ancienne.
    CONSTRAINT tracking_settings_changes_differ_ck CHECK (previous_settings IS DISTINCT FROM new_settings)
);

-- Lecture d'audit : de la modification la plus récente à la plus ancienne.
CREATE INDEX tracking_settings_changes_at_idx ON tracking_settings_changes (changed_at DESC);

COMMENT ON TABLE tracking_settings IS
    'Paramètres de suivi en vigueur (L1-TRK-01, TrackingSettings) : une seule ligne (id = 1), vide tant que rien n''a été'
    ' saisi ; aucune valeur par défaut.';
COMMENT ON COLUMN tracking_settings.idle_seconds IS 'Cadence d''envoi en service, hors course, en secondes.';
COMMENT ON COLUMN tracking_settings.on_ride_seconds IS 'Cadence d''envoi en course, en secondes.';
COMMENT ON COLUMN tracking_settings.off_duty_seconds IS
    'Cadence d''envoi hors service, pendant les heures d''ouverture, en secondes (sans effet pendant le pilote, ADR 0065).';
COMMENT ON COLUMN tracking_settings.operating_hours IS
    'Heures d''ouverture au format du schéma OperatingHours (fuseau Africa/Dakar, plages) ; sans effet pendant le pilote'
    ' (ADR 0065).';
COMMENT ON COLUMN tracking_settings.off_duty_movement_threshold_meters IS
    'Seuil de déplacement hors service de l''alerte OFF_DUTY_MOVEMENT, en mètres (sans effet pendant le pilote, ADR 0064).';
COMMENT ON COLUMN tracking_settings.silent_tablet_threshold_seconds IS
    'Délai sans position pendant un service au-delà duquel l''alerte TABLET_SILENT est créée, en secondes.';
COMMENT ON COLUMN tracking_settings.max_batch_size IS 'Nombre maximal de points par lot.';
COMMENT ON COLUMN tracking_settings.updated_by_user_id IS
    'Identifiant du compte Keycloak (sub du jeton) de l''administrateur.';
COMMENT ON COLUMN tracking_settings.updated_at IS 'Heure de la dernière modification, horloge du cœur (UTC).';

COMMENT ON TABLE tracking_settings_changes IS
    'Journal des modifications des paramètres de suivi (updateTrackingSettings, L1-TRK-01) : qui, quand, anciennes et'
    ' nouvelles valeurs ; jamais modifié ni supprimé ; durée de conservation non fixée, aucune purge ; exposé par aucune'
    ' route.';
COMMENT ON COLUMN tracking_settings_changes.changed_by_user_id IS
    'Auteur : identifiant du compte Keycloak de l''administrateur (sub du jeton).';
COMMENT ON COLUMN tracking_settings_changes.changed_at IS 'Heure de la modification, horloge du cœur (UTC).';
COMMENT ON COLUMN tracking_settings_changes.previous_settings IS
    'Ensemble des paramètres avant la modification (format TrackingSettings) ; NULL à la première saisie.';
COMMENT ON COLUMN tracking_settings_changes.new_settings IS
    'Ensemble des paramètres après la modification (format TrackingSettings).';
