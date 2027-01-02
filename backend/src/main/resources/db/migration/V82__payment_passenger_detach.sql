-- L1-ACC-03 (issue #93) : à l'échéance de la suppression d'un compte passager, ses paiements ne sont plus rattachés à ce
-- compte (PaymentPassengerDataEraser, module payment). La pièce comptable reste : course, mode, statut, montants, dates.
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Aucun GRANT ici : fidju_app a déjà
-- UPDATE sur payments (droits par défaut). Aucune donnée n'est modifiée par cette migration.
--
-- Réponses mémorisées du compte supprimées et autres tables du module (remboursements, reçus, envois, notifications Wave,
-- traces, paramètres) : aucun changement de schéma pour elles.

ALTER TABLE payments ADD COLUMN passenger_detached_at timestamptz;

COMMENT ON COLUMN payments.passenger_detached_at IS
    'Heure à laquelle le paiement a été détaché du compte passager supprimé (L1-ACC-03) ; NULL sinon.';
COMMENT ON COLUMN payments.recorded_by_user_id IS
    'Auteur : identifiant du compte Keycloak (sub du jeton) ; NULL aussi pour un auteur passager détaché.';

-- Auteur (V21). Nom gardé. Sans la marque, rien ne change : compte et rôle ensemble, ou aucun. Avec la marque : auteur
-- passager, sans compte.
ALTER TABLE payments DROP CONSTRAINT payments_recorded_by_ck;
ALTER TABLE payments ADD CONSTRAINT payments_recorded_by_ck CHECK (
    (passenger_detached_at IS NULL AND (recorded_by_user_id IS NULL) = (recorded_by_role IS NULL))
    OR (passenger_detached_at IS NOT NULL
        AND recorded_by_role IS NOT DISTINCT FROM 'PASSENGER'
        AND recorded_by_user_id IS NULL));

-- fidju_app a UPDATE sur toute la table : le déclencheur n'admet sur le compte auteur que le retrait daté, pour tous les
-- rôles (modèle de V81). Aucun autre compte ne se substitue et la marque ne s'efface pas. Le message ne reprend aucune
-- valeur.
CREATE FUNCTION payments_account_guard() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF NEW.recorded_by_user_id IS DISTINCT FROM OLD.recorded_by_user_id
        AND (NEW.recorded_by_user_id IS NOT NULL OR NEW.passenger_detached_at IS NULL) THEN
        RAISE EXCEPTION 'payments_account_guard : l''auteur d''un paiement ne se réécrit pas'
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF OLD.passenger_detached_at IS NOT NULL
        AND NEW.passenger_detached_at IS DISTINCT FROM OLD.passenger_detached_at THEN
        RAISE EXCEPTION 'payments_account_guard : la marque de détachement ne change pas'
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END
$$;

COMMENT ON FUNCTION payments_account_guard() IS
    'N''admet sur le compte auteur d''un paiement que son retrait daté (L1-ACC-03).';

CREATE TRIGGER payments_account_guard
    BEFORE UPDATE OF recorded_by_user_id, passenger_detached_at ON payments
    FOR EACH ROW EXECUTE FUNCTION payments_account_guard();
