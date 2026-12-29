-- L1-PAY-03 (issue #813) : remboursement d'un paiement (createRefund, listRefunds, contrat 3.37.0).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju : aucun GRANT ici. Les droits de
-- fidju_app viennent des droits par défaut ; les droits plus étroits sont posés par le rappel afterMigrate.sql.
--
-- 1. Table payments : montant remboursé et montant réservé (Payment.refundedAmountXof, pendingRefundAmountXof). Ce sont
--    des cumuls : 0 sans remboursement. La contrainte refuse en base qu'ils dépassent ensemble le montant payé.
-- 2. Table payment_refunds : un remboursement. Au plus un remboursement non FAILED par paiement (remboursement total
--    seulement, choix R1 A) : seconde garde contre un double remboursement, en plus du verrou de la course.
-- 3. Table payment_refund_journal : journal d'audit, écrit une fois (création puis chaque changement de statut). Sans
--    clé étrangère : il reste quand la course et ses paiements sont supprimés ; durée de conservation du journal d'audit
--    à fixer par le titulaire (choix ouvert en cours).
--
-- Données personnelles : motif et détail sont des textes libres du support ou de l'administrateur, jamais dans les
-- journaux applicatifs ; le motif est recopié au journal d'audit à la création. Le cœur n'enregistre aucun numéro,
-- aucune donnée de compte Wave ni la réponse brute du fournisseur.

ALTER TABLE payments
    ADD COLUMN refunded_amount_xof       bigint NOT NULL DEFAULT 0,
    ADD COLUMN pending_refund_amount_xof bigint NOT NULL DEFAULT 0;

ALTER TABLE payments
    ADD CONSTRAINT payments_refund_amounts_ck CHECK (
        refunded_amount_xof >= 0
        AND pending_refund_amount_xof >= 0
        AND refunded_amount_xof + pending_refund_amount_xof <= amount_xof),
    -- Seul un paiement réussi est remboursé.
    ADD CONSTRAINT payments_refund_status_ck CHECK (
        status = 'SUCCEEDED' OR (refunded_amount_xof = 0 AND pending_refund_amount_xof = 0));

CREATE TABLE payment_refunds (
    id                   uuid          NOT NULL,
    payment_id           uuid          NOT NULL,
    ride_id              uuid          NOT NULL,
    method               varchar(15)   NOT NULL,
    mode                 varchar(10)   NOT NULL,
    status               varchar(12)   NOT NULL,
    amount_xof           bigint        NOT NULL,
    reason               varchar(1000) NOT NULL,
    manual_details       varchar(1000),
    provider_reference   varchar(100),
    failure_reason       varchar(200),
    unconfirmed_reason   varchar(30),
    provider_answered    boolean       NOT NULL,
    requested_by_user_id uuid          NOT NULL,
    requested_by_role    varchar(20)   NOT NULL,
    created_at           timestamptz   NOT NULL,
    completed_at         timestamptz,
    CONSTRAINT payment_refunds_pk PRIMARY KEY (id),
    CONSTRAINT payment_refunds_payment_fk FOREIGN KEY (payment_id) REFERENCES payments (id) ON DELETE CASCADE,
    CONSTRAINT payment_refunds_method_ck CHECK (method IN ('CASH', 'WAVE', 'ORANGE_MONEY')),
    CONSTRAINT payment_refunds_mode_ck CHECK (mode IN ('PROVIDER', 'MANUAL')),
    CONSTRAINT payment_refunds_status_ck CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED', 'UNCONFIRMED')),
    CONSTRAINT payment_refunds_amount_ck CHECK (amount_xof >= 1),
    CONSTRAINT payment_refunds_role_ck CHECK (requested_by_role IN ('SUPPORT', 'ADMIN')),
    CONSTRAINT payment_refunds_manual_ck CHECK (
        mode <> 'MANUAL' OR (status = 'SUCCEEDED' AND manual_details IS NOT NULL)),
    CONSTRAINT payment_refunds_failure_ck CHECK ((status = 'FAILED') = (failure_reason IS NOT NULL)),
    CONSTRAINT payment_refunds_unconfirmed_ck CHECK ((status = 'UNCONFIRMED') = (unconfirmed_reason IS NOT NULL)),
    CONSTRAINT payment_refunds_completed_ck CHECK ((status IN ('SUCCEEDED', 'FAILED')) = (completed_at IS NOT NULL))
);

CREATE UNIQUE INDEX payment_refunds_not_failed_uq ON payment_refunds (payment_id) WHERE status <> 'FAILED';
CREATE INDEX payment_refunds_payment_idx ON payment_refunds (payment_id);
CREATE INDEX payment_refunds_ride_idx ON payment_refunds (ride_id, created_at DESC, id DESC);
CREATE INDEX payment_refunds_created_idx ON payment_refunds (created_at DESC, id DESC);

COMMENT ON TABLE payment_refunds IS 'Remboursements des paiements (L1-PAY-03).';
COMMENT ON COLUMN payment_refunds.reason IS 'Motif (texte libre) : jamais dans les journaux applicatifs ; recopié au journal d''audit à la création ;'
    ' jamais montré au passager.';
COMMENT ON COLUMN payment_refunds.manual_details IS 'Description de l''opération manuelle (même règle que le motif).';
COMMENT ON COLUMN payment_refunds.failure_reason IS 'Cause de l''échec, texte fixe du cœur : jamais la réponse du fournisseur.';
COMMENT ON COLUMN payment_refunds.unconfirmed_reason IS 'Cause « à vérifier » (RefundUnconfirmedReason).';
COMMENT ON COLUMN payment_refunds.provider_answered IS
    'Faux tant que l''appel au fournisseur n''a pas abouti : un PENDING resté faux passe UNCONFIRMED à la reprise.';

CREATE TABLE payment_refund_journal (
    id            uuid          NOT NULL,
    refund_id     uuid          NOT NULL,
    payment_id    uuid          NOT NULL,
    ride_id       uuid          NOT NULL,
    mode          varchar(10)   NOT NULL,
    status        varchar(12)   NOT NULL,
    amount_xof    bigint        NOT NULL,
    reason        varchar(1000),
    cause         varchar(200),
    actor_user_id uuid,
    actor_role    varchar(20),
    occurred_at   timestamptz   NOT NULL,
    CONSTRAINT payment_refund_journal_pk PRIMARY KEY (id),
    CONSTRAINT payment_refund_journal_actor_ck CHECK ((actor_user_id IS NULL) = (actor_role IS NULL))
);

CREATE INDEX payment_refund_journal_refund_idx ON payment_refund_journal (refund_id, occurred_at);

COMMENT ON TABLE payment_refund_journal IS
    'Journal d''audit des remboursements : qui, quand, course, montant, motif, mode, résultat ; jamais modifié ni'
    ' supprimé ; durée de conservation à fixer par le titulaire (choix ouvert en cours), aucune purge ; exposé par'
    ' aucune route.';
COMMENT ON COLUMN payment_refund_journal.reason IS 'Motif, écrit à la création seulement.';
COMMENT ON COLUMN payment_refund_journal.actor_user_id IS 'Auteur (sub du jeton) ; null pour une action du système.';
