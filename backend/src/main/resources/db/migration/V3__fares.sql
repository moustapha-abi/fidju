-- L1-PRC-01, tarif unique de la course (issue #100, partie 1 ; ADR 0007).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent
-- des droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici (backend/README.md).
-- La version 2 est réservée par une autre pull request (#97).
--
-- Une ligne par version du tarif (schémas Fare et FareRecord du contrat) : la version en vigueur a une fin de
-- validité nulle ; une modification clôt la version en vigueur (fin de validité = date d'effet de la nouvelle) et en
-- crée une nouvelle, dans la même transaction. Identifiants UUID v7 générés par le cœur, sans valeur par défaut ;
-- instants en timestamptz ; montant en bigint, francs CFA entiers (ADR 0015).
--
-- Historique protégé (constat C78 de la revue conformité de #102) : une version ne se supprime pas et, une fois
-- créée, seule sa fin de validité peut être posée, une seule fois. Deux protections : le déclencheur
-- fares_history_guard ci-dessous, qui s'applique à tous les rôles, propriétaire compris ; et les droits de fidju_app,
-- réduits par afterMigrate.sql à SELECT, INSERT et UPDATE de la seule colonne effective_until.

CREATE TABLE fares (
    id                 uuid        NOT NULL,
    price_xof          bigint      NOT NULL,
    currency           varchar(3)  NOT NULL,
    effective_from     timestamptz NOT NULL,
    effective_until    timestamptz,
    created_by_user_id uuid,
    created_by_role    varchar(20) NOT NULL,
    CONSTRAINT fares_pk PRIMARY KEY (id),
    CONSTRAINT fares_price_xof_ck CHECK (price_xof >= 1),
    CONSTRAINT fares_currency_ck CHECK (currency = 'XOF'),
    -- Une version close l'a été après sa date d'effet : les dates d'effet successives sont strictement croissantes.
    CONSTRAINT fares_validity_ck CHECK (effective_until IS NULL OR effective_until > effective_from),
    -- Seul l'administrateur modifie le tarif ; SYSTEM pour le tarif initial.
    CONSTRAINT fares_created_by_role_ck CHECK (created_by_role IN ('ADMIN', 'SYSTEM')),
    -- Une action du système n'a pas de compte auteur.
    CONSTRAINT fares_system_author_ck CHECK (created_by_role <> 'SYSTEM' OR created_by_user_id IS NULL),
    -- Une modification par un administrateur a toujours un compte auteur (constat C79).
    CONSTRAINT fares_admin_author_ck CHECK (created_by_role <> 'ADMIN' OR created_by_user_id IS NOT NULL)
);

-- Un seul tarif en vigueur à la fois : au plus une ligne sans fin de validité.
CREATE UNIQUE INDEX fares_current_uk ON fares ((effective_until IS NULL)) WHERE effective_until IS NULL;

COMMENT ON TABLE fares IS 'Versions successives du tarif unique de la course (L1-PRC-01, ADR 0007).';
COMMENT ON COLUMN fares.price_xof IS 'Prix d''une course en francs CFA entiers.';
COMMENT ON COLUMN fares.effective_from IS 'Date d''effet de la version.';
COMMENT ON COLUMN fares.effective_until IS 'Fin de validité ; NULL pour le tarif en vigueur.';
COMMENT ON COLUMN fares.created_by_user_id IS 'Identifiant technique (sub Keycloak) de l''administrateur auteur ; NULL pour le système.';
COMMENT ON COLUMN fares.created_by_role IS 'Rôle de l''auteur : ADMIN, ou SYSTEM pour le tarif initial.';

-- Tarif initial fixé par l'ADR 0007 : 500 XOF, en vigueur dès la migration, auteur système. Identifiant UUID v7 fixe
-- (horodatage du 21 octobre 2026, date de l'ADR), antérieur à tout identifiant généré ensuite par le cœur.
INSERT INTO fares (id, price_xof, currency, effective_from, effective_until, created_by_user_id, created_by_role)
VALUES ('01a15bc1-f400-7000-8000-000000000500', 500, 'XOF', date_trunc('milliseconds', now()), NULL, NULL, 'SYSTEM');

-- Garde de l'historique (C78), créée après l'insertion du tarif initial. Refuse :
--   - toute suppression d'une version, et le vidage de la table (TRUNCATE) ;
--   - toute modification d'une version déjà close (OLD.effective_until non nul) : ni réouverture, ni nouvelle clôture ;
--   - toute modification d'une autre colonne que effective_until.
-- La seule écriture admise après l'insertion est donc la clôture de la version en vigueur. Le déclencheur vaut aussi
-- pour fidju_migration, propriétaire de la table : une migration qui devrait corriger l'historique le désactiverait
-- explicitement (ALTER TABLE ... DISABLE TRIGGER), ce qui reste visible dans la migration relue.
-- Code d'erreur 23000 (integrity_constraint_violation) : refus d'intégrité, comme une contrainte.
-- search_path figé : la fonction ne résout aucun nom par le chemin de recherche de l'appelant.
CREATE FUNCTION fares_history_guard() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF TG_OP = 'DELETE' OR TG_OP = 'TRUNCATE' THEN
        RAISE EXCEPTION 'fares_history_guard : une version du tarif ne se supprime pas.'
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF OLD.effective_until IS NOT NULL THEN
        RAISE EXCEPTION 'fares_history_guard : une version close du tarif ne se modifie plus.'
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF (NEW.id, NEW.price_xof, NEW.currency, NEW.effective_from, NEW.created_by_user_id, NEW.created_by_role)
            IS DISTINCT FROM
       (OLD.id, OLD.price_xof, OLD.currency, OLD.effective_from, OLD.created_by_user_id, OLD.created_by_role) THEN
        RAISE EXCEPTION 'fares_history_guard : seule la fin de validité d''une version du tarif se modifie.'
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END;
$$;

COMMENT ON FUNCTION fares_history_guard() IS
    'Historique du tarif : ni suppression, ni modification d''une version close, ni d''une autre colonne que effective_until (C78).';

CREATE TRIGGER fares_history_guard
    BEFORE UPDATE OR DELETE ON fares
    FOR EACH ROW EXECUTE FUNCTION fares_history_guard();

CREATE TRIGGER fares_history_no_truncate
    BEFORE TRUNCATE ON fares
    FOR EACH STATEMENT EXECUTE FUNCTION fares_history_guard();
