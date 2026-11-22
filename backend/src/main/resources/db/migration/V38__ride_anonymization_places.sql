-- L1-RID-05, partie 3 (issue #322) : départ, arrivée et motif d'annulation d'une course anonymisée.
-- Modèle : docs/conception/anonymisation-courses.md, sections 3, 4.1 à 4.4 et 7 (point 3) ; ADR 0063, décisions 11 à 17
-- (question 2, option A : départ et arrivée supprimés ; question 5, option B : motif d'annulation effacé).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Aucun GRANT ici : les droits de
-- fidju_app viennent des droits par défaut posés par infra/recette/postgres/roles-coeur.sh.
--
-- Cette migration complète V37 : une course n'est jamais marquée anonymisée en gardant un lieu précis, un libellé de
-- lieu ou un motif. Aucune donnée n'est modifiée : l'effacement est fait par la tâche d'anonymisation du module ride.

-- Départ : obligatoire tant que la course n'est pas anonymisée (V10), absent ensuite.
ALTER TABLE rides ALTER COLUMN pickup_point DROP NOT NULL;
ALTER TABLE rides ADD CONSTRAINT rides_pickup_ck CHECK (pickup_point IS NOT NULL OR anonymized_at IS NOT NULL);

COMMENT ON COLUMN rides.pickup_point IS
    'Départ (donnée de position : jamais journalisée) ; NULL seulement une fois la course anonymisée (#322).';

-- Motif d'annulation : exigé d'une course ANNULEE, sauf si elle est anonymisée (le motif est alors effacé). Les autres
-- colonnes de l'annulation (heure, auteur, rôle, statut de départ) restent exigées. Le nom de la contrainte est gardé.
ALTER TABLE rides DROP CONSTRAINT rides_cancellation_ck;
ALTER TABLE rides ADD CONSTRAINT rides_cancellation_ck CHECK (
    (status = 'ANNULEE'
        AND cancelled_at IS NOT NULL
        AND cancelled_by_user_id IS NOT NULL
        AND cancelled_by_role IS NOT NULL
        AND (cancellation_reason IS NOT NULL OR anonymized_at IS NOT NULL)
        AND cancelled_from_status IS NOT NULL)
    OR (status <> 'ANNULEE'
        AND cancelled_at IS NULL
        AND cancelled_by_user_id IS NULL
        AND cancelled_by_role IS NULL
        AND cancellation_reason IS NULL
        AND cancelled_from_status IS NULL));

COMMENT ON COLUMN rides.cancellation_reason IS
    'Motif d''annulation, texte libre (donnée personnelle possible : jamais journalisée) ; NULL après l''anonymisation (#322).';

-- rides_operator_ck (V37) dispense déjà une course anonymisée du numéro et de l'arrivée : elle est inchangée.
-- rides_customer_ck (V11) et rides_dropoff_place_ck (V10) sont respectées : le client et l'arrivée sont effacés
-- ensemble avec leurs libellés et repères.

-- Une course anonymisée ne garde ni les données du client, ni les repères, ni les points et libellés du départ et de
-- l'arrivée, ni le motif d'annulation. Heure d'anonymisation jamais antérieure à la création.
ALTER TABLE rides DROP CONSTRAINT rides_anonymized_ck;
ALTER TABLE rides ADD CONSTRAINT rides_anonymized_ck CHECK (
    anonymized_at IS NULL
    OR (customer_phone IS NULL
        AND customer_name IS NULL
        AND customer_language IS NULL
        AND driver_note IS NULL
        AND pickup_landmark_id IS NULL
        AND dropoff_landmark_id IS NULL
        AND pickup_point IS NULL
        AND pickup_label IS NULL
        AND dropoff_point IS NULL
        AND dropoff_label IS NULL
        AND cancellation_reason IS NULL
        AND anonymized_at >= created_at));

-- Garde contre la réécriture (V37), étendue aux lieux et au motif. Même déclencheur, même comportement pour tous les
-- rôles ; statut, paiement et révision restent modifiables. Le message ne reprend aucune valeur.
CREATE OR REPLACE FUNCTION rides_anonymized_guard() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF OLD.anonymized_at IS NOT NULL THEN
        IF NEW.anonymized_at IS DISTINCT FROM OLD.anonymized_at THEN
            RAISE EXCEPTION 'rides_anonymized_guard : une course anonymisée garde son heure d''anonymisation'
                USING ERRCODE = 'integrity_constraint_violation';
        END IF;
        IF NEW.customer_phone IS NOT NULL
            OR NEW.customer_name IS NOT NULL
            OR NEW.customer_language IS NOT NULL
            OR NEW.driver_note IS NOT NULL
            OR NEW.pickup_landmark_id IS NOT NULL
            OR NEW.dropoff_landmark_id IS NOT NULL
            OR NEW.pickup_point IS NOT NULL
            OR NEW.pickup_label IS NOT NULL
            OR NEW.dropoff_point IS NOT NULL
            OR NEW.dropoff_label IS NOT NULL
            OR NEW.cancellation_reason IS NOT NULL THEN
            RAISE EXCEPTION 'rides_anonymized_guard : une colonne effacée d''une course anonymisée ne se réécrit pas'
                USING ERRCODE = 'integrity_constraint_violation';
        END IF;
    END IF;
    RETURN NEW;
END
$$;

COMMENT ON FUNCTION rides_anonymized_guard() IS
    'Refuse la remise à NULL de rides.anonymized_at et la réécriture des colonnes effacées : client, repères, lieux et motif (L1-RID-05, #322).';
