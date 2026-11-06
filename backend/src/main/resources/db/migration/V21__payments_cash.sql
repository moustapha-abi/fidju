-- L1-PAY-01, partie 1 (issue #199) : encaissement en espèces d'une course terminée (recordCashPayment).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent
-- des droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici.
--
-- 1. Table payments (module payment) : colonnes du schéma Payment du contrat qu'un encaissement en espèces renseigne,
--    plus le service de la course (base du montant attendu de la remise de caisse, ADR 0012, à venir avec L1-DRV-02)
--    et l'heure du geste sur la tablette (occurredAt, information seulement, ADR 0015 point 6). Les colonnes du
--    paiement mobile (référence du fournisseur, session, échec) et des remboursements viendront avec L1-PAY-02 et
--    L1-PAY-03. Identifiants UUID v7 générés par le cœur ; instants en timestamptz ; montants en bigint, francs CFA
--    entiers (ADR 0015).
-- 2. Colonnes de paiement de la course (module ride) : prix final, heure du paiement, statut et identifiant du dernier
--    paiement (schéma Ride : finalPriceXof, paidAt, paymentStatus). Pas de clé étrangère de rides vers payments : la
--    clé payments -> rides existe déjà, et une clé dans les deux sens empêcherait de vider l'une ou l'autre table.
-- 3. Réponses mémorisées des requêtes du module payment portant un en-tête Idempotency-Key.
--
-- Données personnelles : le motif d'écart est un texte libre saisi par le chauffeur, qui peut en contenir ; jamais
-- journalisé par le cœur, jamais montré au passager (ADR 0023). Aucune donnée de compte mobile money n'est stockée.

CREATE TABLE payments (
    id                  uuid        NOT NULL,
    ride_id             uuid        NOT NULL,
    shift_id            uuid,
    method              varchar(15) NOT NULL,
    status              varchar(10) NOT NULL,
    revision            bigint      NOT NULL,
    amount_xof          bigint      NOT NULL,
    announced_price_xof bigint      NOT NULL,
    amount_due_xof      bigint      NOT NULL,
    discrepancy_reason  varchar(500),
    recorded_by_user_id uuid,
    recorded_by_role    varchar(20),
    occurred_at         timestamptz,
    created_at          timestamptz NOT NULL,
    completed_at        timestamptz,
    CONSTRAINT payments_pk PRIMARY KEY (id),
    CONSTRAINT payments_ride_fk FOREIGN KEY (ride_id) REFERENCES rides (id),
    CONSTRAINT payments_shift_fk FOREIGN KEY (shift_id) REFERENCES shifts (id),
    -- PaymentMethod et PaymentStatus du contrat.
    CONSTRAINT payments_method_ck CHECK (method IN ('CASH', 'WAVE', 'ORANGE_MONEY')),
    CONSTRAINT payments_status_ck CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'EXPIRED')),
    -- Payment.revision : compteur propre au paiement, qui part de 1.
    CONSTRAINT payments_revision_ck CHECK (revision >= 1),
    -- Montants en francs CFA entiers, jamais négatifs ; montant dû repris de la course (prix annoncé moins réduction).
    CONSTRAINT payments_amounts_ck CHECK (
        amount_xof >= 0
        AND announced_price_xof >= 0
        AND amount_due_xof >= 0
        AND amount_due_xof <= announced_price_xof),
    -- Encaissement en espèces : réussi dès sa création, enregistré par le chauffeur, sur le service de la course.
    CONSTRAINT payments_cash_ck CHECK (
        method <> 'CASH'
        OR (status = 'SUCCEEDED'
            AND recorded_by_user_id IS NOT NULL
            AND recorded_by_role = 'DRIVER'
            AND shift_id IS NOT NULL)),
    -- Un écart avec le montant dû exige un motif (CASH_DISCREPANCY_REASON_REQUIRED).
    CONSTRAINT payments_cash_discrepancy_ck CHECK (
        method <> 'CASH' OR amount_xof = amount_due_xof OR discrepancy_reason IS NOT NULL),
    -- Motif d'écart : espèces seulement, de 1 à 500 caractères (CashPaymentCreate.discrepancyReason).
    CONSTRAINT payments_discrepancy_reason_ck CHECK (
        discrepancy_reason IS NULL OR (method = 'CASH' AND char_length(discrepancy_reason) >= 1)),
    -- Auteur (Payment.recordedBy) : compte et rôle ensemble, ou aucun (action du système).
    CONSTRAINT payments_recorded_by_ck CHECK ((recorded_by_user_id IS NULL) = (recorded_by_role IS NULL)),
    CONSTRAINT payments_recorded_by_role_ck CHECK (
        recorded_by_role IS NULL OR recorded_by_role IN ('PASSENGER', 'DRIVER', 'OPERATOR', 'FLEET_MANAGER',
            'SUPPORT', 'ADMIN')),
    -- Un paiement réussi a son heure de réussite (Payment.completedAt).
    CONSTRAINT payments_succeeded_ck CHECK (status <> 'SUCCEEDED' OR completed_at IS NOT NULL)
);

-- Paiements d'une course (listRidePayments, à venir) et d'un service (montant attendu de la remise de caisse, à venir).
CREATE INDEX payments_ride_idx ON payments (ride_id, created_at);
CREATE INDEX payments_shift_idx ON payments (shift_id);

-- Au plus un encaissement en espèces réussi par course : garde en base contre un second encaissement, en plus du verrou
-- de la course et de son passage à PAYEE dans la même transaction (recordCashPayment). L'index ne vise que CASH : un
-- paiement Wave annulé par l'encaissement peut encore passer SUCCEEDED sur une confirmation tardive du fournisseur
-- (ADR 0009), à côté de l'encaissement réussi.
CREATE UNIQUE INDEX payments_cash_succeeded_uq ON payments (ride_id) WHERE method = 'CASH' AND status = 'SUCCEEDED';

COMMENT ON TABLE payments IS 'Paiements des courses (module payment) : encaissements en espèces (L1-PAY-01).';
COMMENT ON COLUMN payments.amount_xof IS 'Montant encaissé (espèces) ou demandé (paiement mobile), en francs CFA entiers.';
COMMENT ON COLUMN payments.amount_due_xof IS 'Montant dû de la course au moment du paiement : prix annoncé moins la réduction.';
COMMENT ON COLUMN payments.discrepancy_reason IS 'Motif d''écart saisi par le chauffeur (texte libre : jamais journalisé).';
COMMENT ON COLUMN payments.recorded_by_user_id IS 'Auteur : identifiant du compte Keycloak (sub du jeton).';
COMMENT ON COLUMN payments.occurred_at IS 'Heure du geste sur la tablette, si l''encaissement a été mis en file (information).';
COMMENT ON COLUMN payments.created_at IS 'Heure de réception par le serveur, qui seule fait foi.';

ALTER TABLE rides
    ADD COLUMN final_price_xof bigint,
    ADD COLUMN paid_at         timestamptz,
    ADD COLUMN payment_status  varchar(10),
    ADD COLUMN last_payment_id uuid;

ALTER TABLE rides
    ADD CONSTRAINT rides_payment_status_ck CHECK (
        payment_status IS NULL OR payment_status IN ('PENDING', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'EXPIRED')),
    ADD CONSTRAINT rides_final_price_ck CHECK (final_price_xof IS NULL OR final_price_xof >= 0),
    -- Prix final et heure de paiement vont ensemble, et seulement sur une course PAYEE. Le passage à PAYEE par le cœur
    -- les renseigne toujours ; la contrainte ne l'exige pas d'une course PAYEE, pour le passage direct à PAYEE d'une
    -- course à montant dû nul (contrat, tag payment), dont la forme reste à fixer avec les codes promotionnels.
    ADD CONSTRAINT rides_paid_ck CHECK ((final_price_xof IS NULL) = (paid_at IS NULL)),
    ADD CONSTRAINT rides_paid_status_ck CHECK (paid_at IS NULL OR status = 'PAYEE');

COMMENT ON COLUMN rides.final_price_xof IS 'Prix effectivement payé, fixé au paiement réussi (Ride.finalPriceXof).';
COMMENT ON COLUMN rides.paid_at IS 'Heure de réception du paiement réussi (passage à PAYEE) par le serveur.';
COMMENT ON COLUMN rides.payment_status IS 'Statut du dernier paiement de la course (Ride.paymentStatus).';
COMMENT ON COLUMN rides.last_payment_id IS 'Dernier paiement de la course (table payments), sans clé étrangère.';

-- Réponses mémorisées des requêtes du module payment portant un en-tête Idempotency-Key (section « Idempotence » du
-- contrat), sur le modèle de ride_idempotent_requests (V10). Une ligne par appelant et par clé.
CREATE TABLE payment_idempotent_requests (
    id              uuid        NOT NULL,
    caller_id       uuid        NOT NULL,
    idempotency_key uuid        NOT NULL,
    operation       varchar(40) NOT NULL,
    request_hash    bytea       NOT NULL,
    response_status integer     NOT NULL,
    response_body   text        NOT NULL,
    created_at      timestamptz NOT NULL,
    CONSTRAINT payment_idempotent_requests_pk PRIMARY KEY (id),
    CONSTRAINT payment_idempotent_requests_caller_key_uk UNIQUE (caller_id, idempotency_key),
    -- Empreinte SHA-256 de l'opération et du corps.
    CONSTRAINT payment_idempotent_requests_request_hash_ck CHECK (octet_length(request_hash) = 32),
    CONSTRAINT payment_idempotent_requests_response_status_ck CHECK (response_status BETWEEN 200 AND 499)
);

COMMENT ON TABLE payment_idempotent_requests IS
    'Réponses mémorisées des opérations du module payment par clé Idempotency-Key (L1-PAY-01).';
COMMENT ON COLUMN payment_idempotent_requests.caller_id IS 'Appelant : identifiant du compte Keycloak (sub du jeton).';
