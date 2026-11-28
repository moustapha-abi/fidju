-- L1-DRV-02, partie 2 (issue #208) : journal de la validation des remises de caisse et garde contre la réécriture d'une
-- remise validée (ADR 0012).
--
-- Suit V23__cash_handovers.sql (pull request #209).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent
-- des droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. Les droits plus étroits sur
-- cash_handover_validations sont posés par le rappel afterMigrate.sql.
--
-- Journal (critère d'acceptation de L1-DRV-02 : « La validation est journalisée (qui, quand, montant attendu, montant
-- remis, écart, commentaire) ») : une ligne par validation, écrite dans la même transaction que la validation de la
-- remise, jamais modifiée. Les valeurs sont recopiées telles qu'elles étaient au moment de la validation, pour que le
-- journal reste lisible même si une décision future ouvrait la correction d'une remise validée (question ouverte de
-- L1-DRV-02). Identifiants UUID v7 générés par le cœur, sans valeur par défaut ; instants en timestamptz ; montants en
-- bigint, francs CFA entiers (ADR 0015).
--
-- Données personnelles : le commentaire du gestionnaire est un texte libre qui peut en contenir ; jamais journalisé
-- dans les journaux applicatifs du cœur.

CREATE TABLE cash_handover_validations (
    id                   uuid          NOT NULL,
    cash_handover_id     uuid          NOT NULL,
    shift_id             uuid          NOT NULL,
    driver_id            uuid          NOT NULL,
    validated_by_user_id uuid          NOT NULL,
    validated_by_role    varchar(20)   NOT NULL,
    validated_at         timestamptz   NOT NULL,
    cash_ride_count      integer       NOT NULL,
    expected_amount_xof  bigint        NOT NULL,
    declared_amount_xof  bigint        NOT NULL,
    received_amount_xof  bigint        NOT NULL,
    discrepancy_xof      bigint        NOT NULL,
    comment              varchar(1000),
    CONSTRAINT cash_handover_validations_pk PRIMARY KEY (id),
    -- Remise connue ; une remise validée ne se supprime pas tant que son journal existe.
    CONSTRAINT cash_handover_validations_handover_fk FOREIGN KEY (cash_handover_id) REFERENCES cash_handovers (id),
    -- Une validation et une seule par remise : une remise validée ne se revalide pas (CASH_HANDOVER_ALREADY_VALIDATED).
    CONSTRAINT cash_handover_validations_handover_uk UNIQUE (cash_handover_id),
    -- Service et chauffeur de la remise, recopiés pour la lecture du journal seul.
    CONSTRAINT cash_handover_validations_shift_fk FOREIGN KEY (shift_id, driver_id) REFERENCES shifts (id, driver_id),
    -- Validation réservée au gestionnaire de flotte (x-roles de validateCashHandover).
    CONSTRAINT cash_handover_validations_role_ck CHECK (validated_by_role = 'FLEET_MANAGER'),
    CONSTRAINT cash_handover_validations_amounts_ck CHECK (
        cash_ride_count >= 0
        AND expected_amount_xof >= 0
        AND declared_amount_xof >= 0
        AND received_amount_xof >= 0),
    -- Écart calculé par le serveur : montant remis moins montant attendu.
    CONSTRAINT cash_handover_validations_discrepancy_ck CHECK (
        discrepancy_xof = received_amount_xof - expected_amount_xof),
    -- Un écart non nul exige un commentaire (DISCREPANCY_COMMENT_REQUIRED).
    CONSTRAINT cash_handover_validations_comment_required_ck CHECK (discrepancy_xof = 0 OR comment IS NOT NULL),
    CONSTRAINT cash_handover_validations_comment_ck CHECK (
        comment IS NULL OR char_length(comment) BETWEEN 1 AND 1000)
);

-- Journal d'un chauffeur ou d'un valideur, du plus récent au plus ancien (lecture d'audit).
CREATE INDEX cash_handover_validations_driver_idx ON cash_handover_validations (driver_id, validated_at DESC);
CREATE INDEX cash_handover_validations_validator_idx
    ON cash_handover_validations (validated_by_user_id, validated_at DESC);

COMMENT ON TABLE cash_handover_validations IS
    'Journal des validations des remises de caisse (L1-DRV-02, ADR 0012) : qui, quand, montants et commentaire.';
COMMENT ON COLUMN cash_handover_validations.validated_by_user_id IS
    'Valideur : identifiant du compte Keycloak (sub du jeton).';
COMMENT ON COLUMN cash_handover_validations.validated_at IS 'Heure de la validation, horloge du serveur (UTC).';
COMMENT ON COLUMN cash_handover_validations.expected_amount_xof IS
    'Montant attendu au moment de la validation, en francs CFA entiers.';
COMMENT ON COLUMN cash_handover_validations.received_amount_xof IS
    'Montant remis, saisi par le gestionnaire, en francs CFA entiers.';
COMMENT ON COLUMN cash_handover_validations.discrepancy_xof IS
    'Écart : montant remis moins montant attendu ; négatif si manque.';
COMMENT ON COLUMN cash_handover_validations.comment IS 'Commentaire du gestionnaire (texte libre : jamais journalisé).';

-- Garde : une remise validée ne se modifie plus (ADR 0012 : une remise validée ne se revalide pas, un encaissement
-- tardif ne la recalcule pas). La correction d'une remise validée est une question ouverte de L1-DRV-02 : tant qu'elle
-- n'est pas tranchée, aucune réécriture n'est possible, même par le propriétaire de la table. Une décision qui
-- l'ouvrirait remplacera cette garde par une migration.
--
-- search_path figé : la fonction ne résout aucun nom par le chemin de recherche de l'appelant.
CREATE FUNCTION cash_handovers_validated_guard() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF OLD.status = 'VALIDATED' THEN
        RAISE EXCEPTION 'cash_handovers_validated_guard : la remise de caisse % est validée et ne se modifie plus',
            OLD.id
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END
$$;

COMMENT ON FUNCTION cash_handovers_validated_guard() IS
    'Refuse toute modification d''une remise de caisse validée (L1-DRV-02, ADR 0012).';

CREATE TRIGGER cash_handovers_validated_guard
    BEFORE UPDATE ON cash_handovers
    FOR EACH ROW EXECUTE FUNCTION cash_handovers_validated_guard();
