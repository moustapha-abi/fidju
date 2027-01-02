-- L1-ACC-03 (issue #93) : à l'échéance de la suppression d'un compte passager, ses usages de codes promotionnels ne sont
-- plus rattachés à ce compte (PricingPassengerDataEraser, module pricing). La ligne reste (code, course, réduction,
-- statut) : les compteurs d'usage des codes ne changent pas.
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Aucun GRANT ici : le droit de colonne
-- est posé par le rappel afterMigrate.sql. Aucune donnée n'est modifiée par cette migration.
--
-- Estimations, essais refusés et réponses mémorisées du compte sont supprimés : aucun changement de schéma pour eux.

ALTER TABLE promo_code_redemptions
    ADD COLUMN passenger_detached_at timestamptz,
    ALTER COLUMN applied_by_user_id DROP NOT NULL;

COMMENT ON COLUMN promo_code_redemptions.passenger_detached_at IS
    'Heure à laquelle l''usage a été détaché du compte passager supprimé (L1-ACC-03) ; NULL sinon.';

-- Nom gardé (V67). Sans la marque, rien ne change : auteur obligatoire, passager désigné par son compte (app) ou par le
-- numéro du client (opérateur). Avec la marque : usage saisi dans l'app, sans compte ni numéro.
ALTER TABLE promo_code_redemptions DROP CONSTRAINT promo_code_redemptions_passenger_ck;
ALTER TABLE promo_code_redemptions ADD CONSTRAINT promo_code_redemptions_passenger_ck CHECK (
    (passenger_detached_at IS NULL
        AND applied_by_user_id IS NOT NULL
        AND ((applied_by_role = 'PASSENGER' AND passenger_user_id IS NOT NULL AND customer_phone IS NULL)
            OR (applied_by_role = 'OPERATOR' AND passenger_user_id IS NULL)))
    OR (passenger_detached_at IS NOT NULL
        AND applied_by_role = 'PASSENGER'
        AND applied_by_user_id IS NULL
        AND passenger_user_id IS NULL
        AND customer_phone IS NULL));

-- Le droit UPDATE sur les colonnes du compte (afterMigrate.sql) ne permet que ce retrait, pour tous les rôles : aucun
-- autre compte ne se substitue et la marque ne s'efface pas. Le message ne reprend aucune valeur.
CREATE FUNCTION promo_code_redemptions_account_guard() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF (NEW.passenger_user_id IS DISTINCT FROM OLD.passenger_user_id
            AND (NEW.passenger_user_id IS NOT NULL OR NEW.passenger_detached_at IS NULL))
        OR (NEW.applied_by_user_id IS DISTINCT FROM OLD.applied_by_user_id
            AND (NEW.applied_by_user_id IS NOT NULL OR NEW.passenger_detached_at IS NULL)) THEN
        RAISE EXCEPTION 'promo_code_redemptions_account_guard : le compte d''un usage ne se réécrit pas'
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF OLD.passenger_detached_at IS NOT NULL
        AND NEW.passenger_detached_at IS DISTINCT FROM OLD.passenger_detached_at THEN
        RAISE EXCEPTION 'promo_code_redemptions_account_guard : la marque de détachement ne change pas'
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END
$$;

COMMENT ON FUNCTION promo_code_redemptions_account_guard() IS
    'N''admet sur le compte d''un usage de code que son retrait daté (L1-ACC-03).';

CREATE TRIGGER promo_code_redemptions_account_guard
    BEFORE UPDATE OF passenger_user_id, applied_by_user_id, passenger_detached_at ON promo_code_redemptions
    FOR EACH ROW EXECUTE FUNCTION promo_code_redemptions_account_guard();
