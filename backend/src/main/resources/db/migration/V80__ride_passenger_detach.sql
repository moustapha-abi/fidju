-- L1-ACC-03 (issue #93) : à l'échéance de la suppression d'un compte passager, ses courses ne sont plus rattachées à ce
-- compte (RidePassengerDataEraser, module ride). Les courses, leurs montants, leurs statuts et leur journal restent.
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Aucun GRANT ici : le droit de colonne
-- sur ride_events est posé par le rappel afterMigrate.sql. Aucune donnée n'est modifiée par cette migration.
--
-- Chaque détachement est daté : la marque distingue un compte retiré d'une donnée manquante, et les contraintes
-- n'admettent l'absence du compte qu'avec elle.

ALTER TABLE rides ADD COLUMN passenger_detached_at timestamptz;

COMMENT ON COLUMN rides.passenger_detached_at IS
    'Heure à laquelle la course a été détachée du compte passager supprimé (L1-ACC-03) ; NULL sinon.';

-- Course commandée depuis l'app : un compte passager, sauf si la course en a été détachée. Nom gardé (V39).
ALTER TABLE rides DROP CONSTRAINT rides_passenger_app_ck;
ALTER TABLE rides ADD CONSTRAINT rides_passenger_app_ck CHECK (
    origin <> 'APP' OR passenger_id IS NOT NULL OR passenger_detached_at IS NOT NULL);

-- La marque ne vaut que pour une course de l'app sans compte : un compte ne revient pas sur une course détachée.
ALTER TABLE rides ADD CONSTRAINT rides_passenger_detached_ck CHECK (
    passenger_detached_at IS NULL OR (origin = 'APP' AND passenger_id IS NULL));

-- Annulation (V38) : seul changement, le compte auteur et le motif peuvent manquer quand le passager a annulé et que la
-- course est détachée (motif effacé avec le compte, choix 93-2 B). Heure, rôle et statut de départ restent exigés.
ALTER TABLE rides DROP CONSTRAINT rides_cancellation_ck;
ALTER TABLE rides ADD CONSTRAINT rides_cancellation_ck CHECK (
    (status = 'ANNULEE'
        AND cancelled_at IS NOT NULL
        AND cancelled_by_role IS NOT NULL
        AND (cancelled_by_user_id IS NOT NULL
             OR (cancelled_by_role = 'PASSENGER' AND passenger_detached_at IS NOT NULL))
        AND (cancellation_reason IS NOT NULL OR anonymized_at IS NOT NULL
             OR (cancelled_by_role = 'PASSENGER' AND passenger_detached_at IS NOT NULL))
        AND cancelled_from_status IS NOT NULL)
    OR (status <> 'ANNULEE'
        AND cancelled_at IS NULL
        AND cancelled_by_user_id IS NULL
        AND cancelled_by_role IS NULL
        AND cancellation_reason IS NULL
        AND cancelled_from_status IS NULL));

-- Journal des transitions : la ligne reste, seul le lien au compte d'un passager auteur est retiré.
ALTER TABLE ride_events ADD COLUMN actor_detached_at timestamptz;

COMMENT ON COLUMN ride_events.actor_detached_at IS
    'Heure à laquelle le compte passager auteur a été retiré de l''événement (L1-ACC-03) ; NULL sinon.';

ALTER TABLE ride_events DROP CONSTRAINT ride_events_actor_ck;
ALTER TABLE ride_events ADD CONSTRAINT ride_events_actor_ck CHECK (
    (actor_detached_at IS NULL AND (actor_role = 'SYSTEM') = (actor_user_id IS NULL))
    OR (actor_detached_at IS NOT NULL AND actor_role = 'PASSENGER' AND actor_user_id IS NULL));

-- Le droit UPDATE sur les deux colonnes de l'auteur (afterMigrate.sql) ne permet que ce retrait, pour tous les rôles :
-- aucun autre auteur ne se substitue et la marque ne s'efface pas. Le message ne reprend aucune valeur.
CREATE FUNCTION ride_events_actor_guard() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF NEW.actor_user_id IS DISTINCT FROM OLD.actor_user_id
        AND (NEW.actor_user_id IS NOT NULL OR NEW.actor_detached_at IS NULL) THEN
        RAISE EXCEPTION 'ride_events_actor_guard : l''auteur d''une transition ne se réécrit pas'
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF OLD.actor_detached_at IS NOT NULL AND NEW.actor_detached_at IS DISTINCT FROM OLD.actor_detached_at THEN
        RAISE EXCEPTION 'ride_events_actor_guard : la marque de retrait de l''auteur ne change pas'
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END
$$;

COMMENT ON FUNCTION ride_events_actor_guard() IS
    'N''admet sur l''auteur d''une transition que le retrait daté d''un compte passager (L1-ACC-03).';

CREATE TRIGGER ride_events_actor_guard
    BEFORE UPDATE OF actor_user_id, actor_detached_at ON ride_events
    FOR EACH ROW EXECUTE FUNCTION ride_events_actor_guard();
