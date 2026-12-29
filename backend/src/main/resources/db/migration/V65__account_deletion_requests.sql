-- L1-ACC-03, partie 1 (issue #93) : demandes de suppression de compte passager et leur journal d'audit
-- (contrat d'API 3.33.0, requestMyAccountDeletion).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju : les droits de fidju_app viennent des
-- droits par défaut ; aucun GRANT ici. Le journal est mis en ajout seul par afterMigrate.sql.
--
-- Ni numéro de téléphone, ni nom : seulement l'identifiant interne du compte. Aucune clé étrangère vers users : la
-- demande est gardée après la suppression du compte, à l'échéance (partie suivante).

CREATE TABLE account_deletion_requests (
    id              uuid        NOT NULL,
    user_id         uuid        NOT NULL,
    channel         varchar(10) NOT NULL,
    status          varchar(20) NOT NULL,
    -- Clé Idempotency-Key de la demande faite depuis l'app : seule cette clé peut relire la réponse mémorisée alors que
    -- le compte est désactivé.
    idempotency_key uuid,
    requested_at    timestamptz NOT NULL,
    -- Nulle tant que le délai de traitement n'est pas réglé (aucune valeur décidée).
    erasure_due_at  timestamptz,
    disabled_at     timestamptz,
    failure_step    varchar(20),
    failed_at       timestamptz,
    failed_attempts integer     NOT NULL DEFAULT 0,
    CONSTRAINT account_deletion_requests_pk PRIMARY KEY (id),
    CONSTRAINT account_deletion_requests_channel_ck CHECK (channel IN ('APP', 'EMAIL')),
    CONSTRAINT account_deletion_requests_status_ck CHECK (
        status IN ('RECEIVED', 'ACCOUNT_DISABLED', 'DATA_ERASED', 'FAILED')),
    CONSTRAINT account_deletion_requests_failure_ck CHECK (
        failure_step IN ('DEACTIVATION', 'ERASURE')
        AND (status <> 'FAILED' OR (failure_step IS NOT NULL AND failed_at IS NOT NULL))),
    CONSTRAINT account_deletion_requests_attempts_ck CHECK (failed_attempts >= 0)
);

-- Une seule demande en cours par compte.
CREATE UNIQUE INDEX account_deletion_requests_pending_uk ON account_deletion_requests (user_id)
    WHERE status <> 'DATA_ERASED';

COMMENT ON TABLE account_deletion_requests IS
    'Demandes de suppression de compte passager (L1-ACC-03) ; sans numéro ni nom.';

CREATE TABLE account_deletion_events (
    id                  uuid        NOT NULL,
    -- Nulle pour une demande refusée : rien n'est enregistré dans account_deletion_requests.
    deletion_request_id uuid,
    user_id             uuid        NOT NULL,
    occurred_at         timestamptz NOT NULL,
    channel             varchar(10) NOT NULL,
    -- Auteur de la demande : le passager, ou plus tard l'utilisateur du back-office.
    actor_id            uuid        NOT NULL,
    step                varchar(20) NOT NULL,
    outcome             varchar(10) NOT NULL,
    reason              varchar(50),
    retry               boolean     NOT NULL,
    CONSTRAINT account_deletion_events_pk PRIMARY KEY (id),
    CONSTRAINT account_deletion_events_channel_ck CHECK (channel IN ('APP', 'EMAIL')),
    CONSTRAINT account_deletion_events_step_ck CHECK (step IN ('REQUEST', 'DEACTIVATION', 'ERASURE')),
    CONSTRAINT account_deletion_events_outcome_ck CHECK (outcome IN ('SUCCEEDED', 'REFUSED', 'FAILED'))
);

CREATE INDEX account_deletion_events_user_idx ON account_deletion_events (user_id, occurred_at);

COMMENT ON TABLE account_deletion_events IS
    'Journal d''audit des suppressions de compte (L1-ACC-03), en ajout seul ; identifiants et codes seulement.';
