-- L1-FLT-02, relevés de kilométrage et correction journalisée (issue #112, partie 5a).
--
-- Exécutée par Flyway sous le rôle fidju_migration, comme V1, V7 et V14 : les droits de fidju_app (SELECT, INSERT,
-- UPDATE, DELETE) viennent des droits par défaut posés par infra/recette/postgres/roles-coeur.sh ; aucun GRANT ici.
--
-- odometer_readings : champs du schéma OdometerReading du contrat (docs/api/openapi.yaml), invalidation comprise
-- (OdometerReadingInvalidation). Identifiant UUID v7 généré par le cœur, sans valeur par défaut ; instants en
-- timestamptz ; kilométrage en bigint (ADR 0015). Auteurs : identifiant du compte (sub du jeton) et rôle, jamais un nom.
--
-- Un relevé n'est jamais supprimé ni réécrit par le cœur : une correction (correctOdometerReading) invalide le relevé
-- visé (statut, motif, auteur, heure, relevé de remplacement) et crée un relevé de remplacement d'origine CORRECTION.
-- Le relevé invalidé, avec son ancienne valeur, et le remplacement, avec la nouvelle, forment le journal de la
-- correction (qui, quand, relevé visé, ancienne et nouvelle valeur, motif). Le déclencheur odometer_readings_guard
-- refuse toute autre modification.
--
-- Ordre de l'historique : heure du relevé (recorded_at), puis clé d'ordre (order_key), puis identifiant. La clé d'ordre
-- d'un relevé est son identifiant ; un relevé de remplacement (CORRECTION) hérite de la clé d'ordre et de l'heure du
-- relevé qu'il corrige : il prend sa place dans l'historique, même quand d'autres relevés du véhicule ont la même heure
-- (sinon, son UUID v7 plus récent le ferait passer après eux). Un relevé et ses remplacements successifs partagent donc
-- la même clé d'ordre, au plus un d'entre eux valide ; l'identifiant les départage dans la liste (le remplacement, plus
-- récent, d'abord en ordre décroissant).
--
-- Clés étrangères vers vehicles et maintenance_records sans action (NO ACTION), comme le journal des validations (V24) :
-- un véhicule ou un entretien qui a des relevés ne se supprime pas, et le journal des corrections ne disparaît jamais
-- avec eux. Le service d'origine (shift_id) n'a pas de clé étrangère : la table shifts appartient au module driver, qui
-- dépend de fleet et non l'inverse (docs/conception/evenements-modules.md, section 2).

CREATE TABLE odometer_readings (
    id                     uuid         NOT NULL,
    vehicle_id             uuid         NOT NULL,
    odometer_km            bigint       NOT NULL,
    source                 varchar(20)  NOT NULL,
    status                 varchar(20)  NOT NULL,
    shift_id               uuid,
    maintenance_record_id  uuid,
    corrects_reading_id    uuid,
    note                   varchar(500),
    recorded_by_user_id    uuid,
    recorded_by_role       varchar(20),
    recorded_at            timestamptz  NOT NULL,
    order_key              uuid         NOT NULL,
    created_at             timestamptz  NOT NULL,
    invalidation_reason    varchar(500),
    invalidated_by_user_id uuid,
    invalidated_by_role    varchar(20),
    invalidated_at         timestamptz,
    replacement_reading_id uuid,
    CONSTRAINT odometer_readings_pk PRIMARY KEY (id),
    CONSTRAINT odometer_readings_id_vehicle_uk UNIQUE (id, vehicle_id),
    CONSTRAINT odometer_readings_slot_uk UNIQUE (id, vehicle_id, recorded_at, order_key),
    CONSTRAINT odometer_readings_vehicle_fk FOREIGN KEY (vehicle_id) REFERENCES vehicles (id),
    CONSTRAINT odometer_readings_odometer_km_ck CHECK (odometer_km >= 0),
    -- OdometerReadingSource et OdometerReadingStatus du contrat.
    CONSTRAINT odometer_readings_source_ck
        CHECK (source IN ('SHIFT_START', 'SHIFT_END', 'MAINTENANCE', 'MANUAL', 'CORRECTION')),
    CONSTRAINT odometer_readings_status_ck CHECK (status IN ('VALID', 'INVALIDATED')),
    -- Rattachement selon l'origine : service pour SHIFT_START et SHIFT_END, entretien pour MAINTENANCE, rien pour MANUAL ;
    -- un remplacement (CORRECTION) désigne le relevé qu'il remplace et garde le service ou l'entretien de ce relevé.
    CONSTRAINT odometer_readings_origin_ck CHECK (
        CASE source
            WHEN 'SHIFT_START' THEN shift_id IS NOT NULL AND maintenance_record_id IS NULL
                AND corrects_reading_id IS NULL
            WHEN 'SHIFT_END' THEN shift_id IS NOT NULL AND maintenance_record_id IS NULL
                AND corrects_reading_id IS NULL
            WHEN 'MAINTENANCE' THEN maintenance_record_id IS NOT NULL AND shift_id IS NULL
                AND corrects_reading_id IS NULL
            WHEN 'MANUAL' THEN shift_id IS NULL AND maintenance_record_id IS NULL AND corrects_reading_id IS NULL
            ELSE corrects_reading_id IS NOT NULL AND (shift_id IS NULL OR maintenance_record_id IS NULL)
        END),
    CONSTRAINT odometer_readings_note_not_blank_ck CHECK (note IS NULL OR btrim(note) <> ''),
    -- Auteur : compte et rôle ensemble. DRIVER pour un relevé de service, FLEET_MANAGER ou ADMIN au back-office
    -- (x-roles de recordOdometerReading, recordMaintenance et correctOdometerReading).
    CONSTRAINT odometer_readings_recorded_by_ck CHECK ((recorded_by_user_id IS NULL) = (recorded_by_role IS NULL)),
    CONSTRAINT odometer_readings_recorded_by_role_ck
        CHECK (recorded_by_role IS NULL OR recorded_by_role IN ('DRIVER', 'FLEET_MANAGER', 'ADMIN')),
    -- Invalidation complète si et seulement si le relevé est invalidé ; seul le gestionnaire de flotte corrige
    -- (x-roles de correctOdometerReading) ; motif obligatoire de 1 à 500 caractères.
    CONSTRAINT odometer_readings_invalidation_ck CHECK (
        (status = 'INVALIDATED') = (invalidation_reason IS NOT NULL)
        AND (invalidation_reason IS NULL) = (invalidated_by_user_id IS NULL)
        AND (invalidation_reason IS NULL) = (invalidated_by_role IS NULL)
        AND (invalidation_reason IS NULL) = (invalidated_at IS NULL)
        AND (invalidation_reason IS NULL) = (replacement_reading_id IS NULL)),
    CONSTRAINT odometer_readings_invalidated_by_role_ck
        CHECK (invalidated_by_role IS NULL OR invalidated_by_role = 'FLEET_MANAGER'),
    CONSTRAINT odometer_readings_invalidation_reason_ck
        CHECK (invalidation_reason IS NULL OR btrim(invalidation_reason) <> ''),
    -- Clé d'ordre : l'identifiant du relevé, sauf pour un remplacement, qui reprend celle du relevé corrigé.
    CONSTRAINT odometer_readings_order_key_ck CHECK (source = 'CORRECTION' OR order_key = id),
    -- Le relevé remplacé et le remplacement sont des relevés du même véhicule ; le remplacement garde l'heure et la clé
    -- d'ordre du relevé corrigé (même place dans l'historique).
    CONSTRAINT odometer_readings_corrects_fk
        FOREIGN KEY (corrects_reading_id, vehicle_id, recorded_at, order_key)
            REFERENCES odometer_readings (id, vehicle_id, recorded_at, order_key),
    CONSTRAINT odometer_readings_replacement_fk
        FOREIGN KEY (replacement_reading_id, vehicle_id) REFERENCES odometer_readings (id, vehicle_id),
    CONSTRAINT odometer_readings_not_self_ck
        CHECK (corrects_reading_id IS DISTINCT FROM id AND replacement_reading_id IS DISTINCT FROM id)
);

-- L'entretien d'un relevé est un entretien du même véhicule.
ALTER TABLE maintenance_records ADD CONSTRAINT maintenance_records_id_vehicle_uk UNIQUE (id, vehicle_id);
ALTER TABLE odometer_readings ADD CONSTRAINT odometer_readings_maintenance_record_fk
    FOREIGN KEY (maintenance_record_id, vehicle_id) REFERENCES maintenance_records (id, vehicle_id);

-- Un relevé de prise et un relevé de fin par service, un relevé par entretien, une seule correction par relevé.
CREATE UNIQUE INDEX odometer_readings_shift_source_uk ON odometer_readings (shift_id, source)
    WHERE source IN ('SHIFT_START', 'SHIFT_END');
CREATE UNIQUE INDEX odometer_readings_maintenance_record_uk ON odometer_readings (maintenance_record_id)
    WHERE source = 'MAINTENANCE';
CREATE UNIQUE INDEX odometer_readings_corrects_uk ON odometer_readings (corrects_reading_id)
    WHERE corrects_reading_id IS NOT NULL;
CREATE UNIQUE INDEX odometer_readings_replacement_uk ON odometer_readings (replacement_reading_id)
    WHERE replacement_reading_id IS NOT NULL;

-- listOdometerReadings : heure de relevé décroissante, puis clé d'ordre décroissante, puis identifiant décroissant.
-- Dernier relevé valide d'un véhicule, et relevés valides voisins d'un relevé corrigé, dans le même ordre.
CREATE INDEX odometer_readings_vehicle_recorded_idx
    ON odometer_readings (vehicle_id, recorded_at DESC, order_key DESC, id DESC);
CREATE INDEX odometer_readings_vehicle_valid_recorded_idx
    ON odometer_readings (vehicle_id, recorded_at DESC, order_key DESC, id DESC)
    WHERE status = 'VALID';

COMMENT ON TABLE odometer_readings IS
    'Relevés de kilométrage des véhicules : prise et fin de service, entretien, saisie et correction du gestionnaire (L1-FLT-02).';
COMMENT ON COLUMN odometer_readings.status IS
    'VALID : pris en compte ; INVALIDATED : invalidé par une correction, conservé dans l''historique.';
COMMENT ON COLUMN odometer_readings.shift_id IS 'Service d''origine (module driver), sans clé étrangère.';
COMMENT ON COLUMN odometer_readings.corrects_reading_id IS 'Relevé invalidé que ce relevé remplace (source CORRECTION).';
COMMENT ON COLUMN odometer_readings.note IS 'Note libre du gestionnaire ; jamais écrite dans les journaux applicatifs.';
COMMENT ON COLUMN odometer_readings.recorded_at IS 'Heure du relevé (UTC) ; ordre de l''historique.';
COMMENT ON COLUMN odometer_readings.order_key IS
    'Clé d''ordre après l''heure du relevé : identifiant du relevé, ou clé du relevé corrigé pour un remplacement.';
COMMENT ON COLUMN odometer_readings.created_at IS 'Heure d''enregistrement par le cœur (UTC).';
COMMENT ON COLUMN odometer_readings.invalidation_reason IS
    'Motif de la correction ; jamais écrit dans les journaux applicatifs.';
COMMENT ON COLUMN odometer_readings.replacement_reading_id IS 'Relevé de remplacement créé par la correction.';

-- Relevés en ajout seul : la seule modification admise est l'invalidation d'un relevé valide par une correction, qui
-- ne touche qu'aux colonnes de l'invalidation. Toute autre réécriture est refusée, à tous les rôles. Aucune route ne
-- supprime un relevé (seuls les tests vident la table). search_path figé, comme tablets_revocation_guard (V19).
CREATE FUNCTION odometer_readings_guard() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = pg_catalog, pg_temp
AS
$$
BEGIN
    IF OLD.status <> 'VALID' OR NEW.status <> 'INVALIDATED' THEN
        RAISE EXCEPTION 'Un relevé de kilométrage ne se modifie que par son invalidation, une seule fois'
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF NEW.id IS DISTINCT FROM OLD.id
        OR NEW.vehicle_id IS DISTINCT FROM OLD.vehicle_id
        OR NEW.odometer_km IS DISTINCT FROM OLD.odometer_km
        OR NEW.source IS DISTINCT FROM OLD.source
        OR NEW.shift_id IS DISTINCT FROM OLD.shift_id
        OR NEW.maintenance_record_id IS DISTINCT FROM OLD.maintenance_record_id
        OR NEW.corrects_reading_id IS DISTINCT FROM OLD.corrects_reading_id
        OR NEW.note IS DISTINCT FROM OLD.note
        OR NEW.recorded_by_user_id IS DISTINCT FROM OLD.recorded_by_user_id
        OR NEW.recorded_by_role IS DISTINCT FROM OLD.recorded_by_role
        OR NEW.recorded_at IS DISTINCT FROM OLD.recorded_at
        OR NEW.order_key IS DISTINCT FROM OLD.order_key
        OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
        RAISE EXCEPTION 'Un relevé de kilométrage ne se réécrit pas'
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER odometer_readings_guard
    BEFORE UPDATE ON odometer_readings
    FOR EACH ROW
EXECUTE FUNCTION odometer_readings_guard();

COMMENT ON FUNCTION odometer_readings_guard() IS
    'Refuse toute modification d''un relevé de kilométrage autre que son invalidation par une correction (L1-FLT-02).';

-- Reprise des relevés existants, tous valides : prise et fin des services (heures de réception du serveur, auteur le
-- chauffeur) et kilométrage des entretiens réalisés (date de réalisation, auteur le gestionnaire). Identifiants tirés
-- au hasard (gen_random_uuid), une fois par ligne (MATERIALIZED), et repris comme clé d'ordre : ils ne départagent que
-- deux relevés d'un même véhicule à la même milliseconde.
WITH shift_readings AS MATERIALIZED (
    SELECT gen_random_uuid() AS reading_id, s.*
    FROM shifts s)
INSERT INTO odometer_readings (id, vehicle_id, odometer_km, source, status, shift_id, recorded_by_user_id,
                               recorded_by_role, recorded_at, order_key, created_at)
SELECT reading_id, vehicle_id, start_odometer_km, 'SHIFT_START', 'VALID', id, driver_id, 'DRIVER', started_at,
       reading_id, started_at
FROM shift_readings;

WITH shift_readings AS MATERIALIZED (
    SELECT gen_random_uuid() AS reading_id, s.*
    FROM shifts s
    WHERE s.end_odometer_km IS NOT NULL)
INSERT INTO odometer_readings (id, vehicle_id, odometer_km, source, status, shift_id, recorded_by_user_id,
                               recorded_by_role, recorded_at, order_key, created_at)
SELECT reading_id, vehicle_id, end_odometer_km, 'SHIFT_END', 'VALID', id, driver_id, 'DRIVER', ended_at, reading_id,
       ended_at
FROM shift_readings;

WITH record_readings AS MATERIALIZED (
    SELECT gen_random_uuid() AS reading_id, m.*
    FROM maintenance_records m)
INSERT INTO odometer_readings (id, vehicle_id, odometer_km, source, status, maintenance_record_id, recorded_by_user_id,
                               recorded_by_role, recorded_at, order_key, created_at)
SELECT reading_id, vehicle_id, odometer_km, 'MAINTENANCE', 'VALID', id, recorded_by_user_id, recorded_by_role,
       performed_at, reading_id, created_at
FROM record_readings;

-- Vehicle.odometerKm = dernier relevé valide (contrat, correctOdometerReading). Un véhicule sans relevé garde le
-- kilométrage saisi à sa création.
UPDATE vehicles v
SET odometer_km = last_reading.odometer_km
FROM (SELECT DISTINCT ON (vehicle_id) vehicle_id, odometer_km
      FROM odometer_readings
      WHERE status = 'VALID'
      ORDER BY vehicle_id, recorded_at DESC, order_key DESC, id DESC) last_reading
WHERE last_reading.vehicle_id = v.id;

COMMENT ON COLUMN vehicles.odometer_km IS
    'Dernier kilométrage connu : valeur du dernier relevé valide (odometer_readings), ou kilométrage saisi à la création.';
