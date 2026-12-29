-- L1-ACC-03, partie 2 (issue #93) : demandes de suppression reçues hors de l'app et enregistrées au back-office
-- (contrat d'API 3.33.0, createAccountDeletionRequest) : référence, date de réception et auteur.
--
-- Exécutée par Flyway sous le rôle fidju_migration ; aucun GRANT ici. Le journal reste en ajout seul (afterMigrate.sql).
--
-- Jamais le contenu du courriel, l'adresse du demandeur, ni la réponse du support.

ALTER TABLE account_deletion_requests
    ADD COLUMN request_reference varchar(64),
    ADD COLUMN received_at       timestamptz,
    ADD COLUMN requested_by_id   uuid,
    ADD COLUMN requested_by_role varchar(20);

-- Demandes déjà enregistrées : toutes faites depuis l'app, par le passager lui-même.
UPDATE account_deletion_requests SET requested_by_id = user_id, requested_by_role = 'PASSENGER';

ALTER TABLE account_deletion_requests
    ALTER COLUMN requested_by_id SET NOT NULL,
    ALTER COLUMN requested_by_role SET NOT NULL,
    -- Motif requestReference du contrat (maxLength 64) : ni « @ » ni espace.
    ADD CONSTRAINT account_deletion_requests_reference_ck CHECK (request_reference ~ '^[A-Za-z0-9._#/-]{1,64}$'),
    -- Depuis l'app : le passager lui-même, sans référence ni date de réception. Par courriel : le back-office, avec les
    -- deux. channel ne vaut que APP ou EMAIL (V65).
    ADD CONSTRAINT account_deletion_requests_origin_ck CHECK (
        (channel = 'APP' AND requested_by_role = 'PASSENGER' AND requested_by_id = user_id
            AND request_reference IS NULL AND received_at IS NULL)
        OR (channel = 'EMAIL' AND requested_by_role IN ('SUPPORT', 'ADMIN')
            AND request_reference IS NOT NULL AND received_at IS NOT NULL)),
    ADD CONSTRAINT account_deletion_requests_received_ck CHECK (received_at <= requested_at);

-- Ordre de listAccountDeletionRequests.
CREATE INDEX account_deletion_requests_requested_idx ON account_deletion_requests (requested_at DESC, id);

ALTER TABLE account_deletion_events
    ADD COLUMN request_reference varchar(64),
    ADD CONSTRAINT account_deletion_events_reference_ck CHECK (request_reference ~ '^[A-Za-z0-9._#/-]{1,64}$');
