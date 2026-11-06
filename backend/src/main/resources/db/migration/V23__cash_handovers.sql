-- L1-DRV-02, partie 1 (issue #208) : remise de caisse créée par le système à la fermeture du service (ADR 0012).
--
-- Suit V22__alerts.sql (pull request #203).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent
-- des droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. Les droits plus étroits sur
-- cash_handovers sont posés par le rappel afterMigrate.sql.
--
-- Colonnes : champs du schéma CashHandover du contrat (docs/api/openapi.yaml). Identifiants UUID v7 générés par le
-- cœur, sans valeur par défaut ; instants en timestamptz ; montants en bigint, francs CFA entiers (ADR 0015). Les
-- colonnes de la validation par le gestionnaire (montant remis, écart, commentaire, valideur) sont créées ici, vides
-- tant que la remise attend sa validation ; la validation elle-même (validateCashHandover) vient avec la partie 2.
--
-- Données personnelles : le commentaire du gestionnaire est un texte libre qui peut en contenir ; jamais journalisé
-- par le cœur.

-- Clé étrangère composée (service, chauffeur) : la remise porte le chauffeur de son service, jamais un autre. Même
-- procédé que maintenance_records -> maintenance_plans (V14).
ALTER TABLE shifts ADD CONSTRAINT shifts_id_driver_uk UNIQUE (id, driver_id);

CREATE TABLE cash_handovers (
    id                   uuid          NOT NULL,
    shift_id             uuid          NOT NULL,
    driver_id            uuid          NOT NULL,
    status               varchar(20)   NOT NULL,
    cash_ride_count      integer       NOT NULL,
    expected_amount_xof  bigint        NOT NULL,
    declared_amount_xof  bigint        NOT NULL,
    received_amount_xof  bigint,
    discrepancy_xof      bigint,
    comment              varchar(1000),
    validated_by_user_id uuid,
    validated_by_role    varchar(20),
    validated_at         timestamptz,
    created_at           timestamptz   NOT NULL,
    CONSTRAINT cash_handovers_pk PRIMARY KEY (id),
    CONSTRAINT cash_handovers_shift_fk FOREIGN KEY (shift_id, driver_id) REFERENCES shifts (id, driver_id),
    -- Une remise et une seule par service (ADR 0012) : un second enregistrement pour le même service est refusé.
    CONSTRAINT cash_handovers_shift_uk UNIQUE (shift_id),
    -- CashHandoverStatus du contrat.
    CONSTRAINT cash_handovers_status_ck CHECK (status IN ('PENDING_VALIDATION', 'VALIDATED')),
    -- Compteur et montants jamais négatifs (minimum: 0 du contrat) ; l'écart, lui, peut l'être (manque).
    CONSTRAINT cash_handovers_amounts_ck CHECK (
        cash_ride_count >= 0
        AND expected_amount_xof >= 0
        AND declared_amount_xof >= 0
        AND (received_amount_xof IS NULL OR received_amount_xof >= 0)),
    -- Une remise à valider n'a ni montant remis, ni écart, ni commentaire, ni valideur ; une remise validée a son montant
    -- remis, son écart, son valideur et son heure de validation.
    CONSTRAINT cash_handovers_validation_ck CHECK (
        (status = 'PENDING_VALIDATION'
            AND received_amount_xof IS NULL
            AND discrepancy_xof IS NULL
            AND comment IS NULL
            AND validated_by_user_id IS NULL
            AND validated_by_role IS NULL
            AND validated_at IS NULL)
        OR (status = 'VALIDATED'
            AND received_amount_xof IS NOT NULL
            AND discrepancy_xof IS NOT NULL
            AND validated_by_user_id IS NOT NULL
            AND validated_by_role IS NOT NULL
            AND validated_at IS NOT NULL)),
    -- Écart calculé par le serveur : montant remis moins montant attendu (CashHandover.discrepancyXof).
    CONSTRAINT cash_handovers_discrepancy_ck CHECK (
        discrepancy_xof IS NULL OR discrepancy_xof = received_amount_xof - expected_amount_xof),
    -- Un écart non nul exige un commentaire (ADR 0012, DISCREPANCY_COMMENT_REQUIRED).
    CONSTRAINT cash_handovers_comment_required_ck CHECK (
        discrepancy_xof IS NULL OR discrepancy_xof = 0 OR comment IS NOT NULL),
    -- Commentaire : au plus 1000 caractères (CashHandoverValidation.comment), jamais vide s'il est présent.
    CONSTRAINT cash_handovers_comment_ck CHECK (comment IS NULL OR char_length(comment) BETWEEN 1 AND 1000),
    -- Validation réservée au gestionnaire de flotte (x-roles de validateCashHandover).
    CONSTRAINT cash_handovers_validated_by_role_ck CHECK (
        validated_by_role IS NULL OR validated_by_role = 'FLEET_MANAGER'),
    CONSTRAINT cash_handovers_validated_after_created_ck CHECK (validated_at IS NULL OR validated_at >= created_at)
);

-- Liste des remises (listCashHandovers) : date de création décroissante, puis identifiant ; filtres par statut et par
-- chauffeur.
CREATE INDEX cash_handovers_created_at_idx ON cash_handovers (created_at DESC, id DESC);
CREATE INDEX cash_handovers_status_created_at_idx ON cash_handovers (status, created_at DESC, id DESC);
CREATE INDEX cash_handovers_driver_created_at_idx ON cash_handovers (driver_id, created_at DESC, id DESC);

COMMENT ON TABLE cash_handovers IS
    'Remises de caisse, une par service fermé, créées par le système à la fermeture du service (L1-DRV-02, ADR 0012).';
COMMENT ON COLUMN cash_handovers.driver_id IS 'Chauffeur du service : identifiant du compte Keycloak (sub du jeton).';
COMMENT ON COLUMN cash_handovers.cash_ride_count IS 'Nombre de courses du service payées en espèces.';
COMMENT ON COLUMN cash_handovers.expected_amount_xof IS
    'Montant attendu : somme des montants dus des courses du service payées en espèces, en francs CFA entiers.';
COMMENT ON COLUMN cash_handovers.declared_amount_xof IS
    'Somme des montants déclarés par le chauffeur à chaque encaissement en espèces, en francs CFA entiers.';
COMMENT ON COLUMN cash_handovers.received_amount_xof IS 'Montant remis, saisi par le gestionnaire à la validation.';
COMMENT ON COLUMN cash_handovers.discrepancy_xof IS 'Écart : montant remis moins montant attendu ; négatif si manque.';
COMMENT ON COLUMN cash_handovers.comment IS 'Commentaire du gestionnaire (texte libre : jamais journalisé).';
COMMENT ON COLUMN cash_handovers.validated_by_user_id IS 'Valideur : identifiant du compte Keycloak (sub du jeton).';
COMMENT ON COLUMN cash_handovers.created_at IS 'Heure de réception de la fermeture du service par le serveur.';
