-- L1-RID-05, partie 1 (issue #322) : marqueur et garde de l'anonymisation des courses à 12 mois.
-- Modèle : docs/conception/anonymisation-courses.md, sections 4.1 à 4.5 ; décisions 11 à 17 de l'ADR 0063.
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Aucun GRANT ici : les droits de
-- fidju_app viennent des droits par défaut posés par infra/recette/postgres/roles-coeur.sh.
--
-- Cette migration ne touche ni au départ, ni à l'arrivée, ni au motif d'annulation (pickup_point reste NOT NULL,
-- rides_cancellation_ck reste telle quelle) : ils sont traités par la partie 3, pour qu'aucune course ne soit jamais
-- marquée anonymisée en gardant un lieu précis. Aucune donnée n'est modifiée : le code d'anonymisation vient en partie 2.

ALTER TABLE rides ADD COLUMN anonymized_at timestamptz;

COMMENT ON COLUMN rides.anonymized_at IS
    'Heure de l''anonymisation à 12 mois (#322) : données du client effacées ; NULL avant. Ne revient jamais à NULL.';

-- Course saisie par l'opérateur : une course anonymisée n'a plus de numéro de client, ni d'arrivée (décision 12 de
-- l'ADR 0063, suppression du départ et de l'arrivée, effacés par la partie 3). Le nom de la contrainte est gardé.
ALTER TABLE rides DROP CONSTRAINT rides_operator_ck;
ALTER TABLE rides ADD CONSTRAINT rides_operator_ck CHECK (
    origin <> 'OPERATEUR'
    OR (price_estimate_id IS NOT NULL
        AND (anonymized_at IS NOT NULL
             OR (customer_phone IS NOT NULL AND dropoff_point IS NOT NULL))));

-- Une course anonymisée ne garde ni les données du client, ni les repères. Les colonnes de lieu seront ajoutées par la
-- partie 3. Heure d'anonymisation jamais antérieure à la création.
ALTER TABLE rides ADD CONSTRAINT rides_anonymized_ck CHECK (
    anonymized_at IS NULL
    OR (customer_phone IS NULL
        AND customer_name IS NULL
        AND customer_language IS NULL
        AND driver_note IS NULL
        AND pickup_landmark_id IS NULL
        AND dropoff_landmark_id IS NULL
        AND anonymized_at >= created_at));

-- Garde contre la réécriture, pour tous les rôles (y compris le propriétaire) : une fois anonymisée, la course ne perd
-- pas son marqueur et ne retrouve pas les colonnes effacées. Statut, paiement et révision restent modifiables (une
-- confirmation tardive de paiement peut encore faire passer la course à PAYEE). Le message ne reprend aucune valeur.
-- search_path figé : la fonction ne résout aucun nom par le chemin de recherche de l'appelant.
CREATE FUNCTION rides_anonymized_guard() RETURNS trigger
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
            OR NEW.dropoff_landmark_id IS NOT NULL THEN
            RAISE EXCEPTION 'rides_anonymized_guard : une colonne effacée d''une course anonymisée ne se réécrit pas'
                USING ERRCODE = 'integrity_constraint_violation';
        END IF;
    END IF;
    RETURN NEW;
END
$$;

COMMENT ON FUNCTION rides_anonymized_guard() IS
    'Refuse la remise à NULL de rides.anonymized_at et la réécriture des colonnes effacées (L1-RID-05, #322).';

CREATE TRIGGER rides_anonymized_guard
    BEFORE UPDATE ON rides
    FOR EACH ROW EXECUTE FUNCTION rides_anonymized_guard();

-- Sélection des courses dues : index partiel, qui ne contient que les courses à traiter et se vide à mesure.
CREATE INDEX rides_anonymization_due_idx ON rides (created_at, id) WHERE anonymized_at IS NULL;
