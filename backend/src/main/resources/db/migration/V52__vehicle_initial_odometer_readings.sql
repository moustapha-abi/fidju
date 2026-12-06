-- L1-FLT-02, relevé initial des véhicules existants (issue #123, décision du product owner titulaire du 6 décembre 2026,
-- option A). Suit V51__ride_payment_timeouts.sql.
--
-- À la création d'un véhicule, le kilométrage de départ saisi devient désormais le premier relevé valide du véhicule
-- (origine MANUAL, « saisie du gestionnaire »). Cette reprise donne le même relevé aux véhicules déjà enregistrés qui
-- n'ont aucun relevé valide (données de recette) : un relevé MANUAL VALID au kilométrage de la fiche, daté de la
-- création du véhicule.
--
-- Auteur : aucun (recorded_by_user_id et recorded_by_role à NULL, admis par odometer_readings_recorded_by_ck et par le
-- champ recordedBy nullable du contrat). Le compte qui avait créé le véhicule n'est pas conservé en base : aucun
-- utilisateur n'est inventé. Même règle que pour les relevés saisis avant tout compte identifié.
--
-- Véhicules visés : ceux qui n'ont aucun relevé VALID. Un relevé invalidé a toujours un remplacement valide
-- (odometer_readings_invalidation_ck) : un véhicule sans relevé valide n'a donc aucun relevé. Pour eux,
-- vehicles.odometer_km est resté le kilométrage saisi à la création (V25, UPDATE limité aux véhicules qui ont des
-- relevés) : la fiche ne change pas, et le relevé la reprend telle quelle. Identifiant tiré au hasard (gen_random_uuid),
-- une fois par ligne (MATERIALIZED), repris comme clé d'ordre (odometer_readings_order_key_ck), comme V25. Heure du
-- relevé et d'enregistrement : la création du véhicule.
--
-- Exécutée par Flyway sous le rôle fidju_migration : le déclencheur odometer_readings_guard ne porte que sur UPDATE,
-- cette migration n'écrit que des lignes nouvelles. Idempotente : un second passage ne trouve plus de véhicule sans
-- relevé valide.

WITH missing_readings AS MATERIALIZED (
    SELECT gen_random_uuid() AS reading_id, v.id AS vehicle_id, v.odometer_km, v.created_at
    FROM vehicles v
    WHERE NOT EXISTS (SELECT 1
                      FROM odometer_readings r
                      WHERE r.vehicle_id = v.id AND r.status = 'VALID'))
INSERT INTO odometer_readings (id, vehicle_id, odometer_km, source, status, recorded_at, order_key, created_at)
SELECT reading_id, vehicle_id, odometer_km, 'MANUAL', 'VALID', created_at, reading_id, created_at
FROM missing_readings;

COMMENT ON COLUMN vehicles.odometer_km IS
    'Dernier kilométrage connu : valeur du dernier relevé valide (odometer_readings) ; le kilométrage saisi à la création est le premier relevé (MANUAL).';
