-- L1-ACC-01, partie 2 : code SMS de connexion du passager (issue #90, ADR 0031).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits du rôle
-- d'exécution fidju_app viennent des droits par défaut posés par infra/recette/postgres/roles-coeur.sh :
-- aucun GRANT ici. Identifiants UUID v7 générés par le cœur, sans valeur par défaut ; instants en
-- timestamptz (ADR 0015).
--
-- Le code n'est jamais stocké : seulement un sel aléatoire propre à la demande et l'empreinte SHA-256 du
-- sel et du code (sn.fidju.account.OtpCodes).

CREATE TABLE otp_requests (
    id            uuid        NOT NULL,
    phone_number  varchar(13) NOT NULL,
    code_salt     bytea       NOT NULL,
    code_hash     bytea       NOT NULL,
    language      varchar(2),
    created_at    timestamptz NOT NULL,
    expires_at    timestamptz NOT NULL,
    consumed_at   timestamptz,
    superseded_at timestamptz,
    CONSTRAINT otp_requests_pk PRIMARY KEY (id),
    -- Schéma PhoneNumber du contrat : E.164 sénégalais.
    CONSTRAINT otp_requests_phone_number_format_ck CHECK (phone_number ~ '^\+221[0-9]{9}$'),
    CONSTRAINT otp_requests_code_salt_length_ck CHECK (octet_length(code_salt) = 16),
    CONSTRAINT otp_requests_code_hash_length_ck CHECK (octet_length(code_hash) = 32),
    -- Schéma Language du contrat ; absente si l'app ne l'a pas envoyée.
    CONSTRAINT otp_requests_language_ck CHECK (language IN ('fr', 'wo')),
    CONSTRAINT otp_requests_expiry_ck CHECK (expires_at > created_at),
    -- Une demande se termine d'une seule façon : consommée par une vérification réussie, ou remplacée par
    -- une demande plus récente du même numéro.
    CONSTRAINT otp_requests_single_end_ck CHECK (consumed_at IS NULL OR superseded_at IS NULL)
);

-- Un seul code actif par numéro (description du tag account du contrat) : une demande ni consommée ni
-- remplacée au plus par numéro, même en cas de demandes concurrentes.
CREATE UNIQUE INDEX otp_requests_active_phone_number_uk ON otp_requests (phone_number)
    WHERE consumed_at IS NULL AND superseded_at IS NULL;

-- Limite de demandes par numéro sur une fenêtre glissante, délai avant renvoi.
CREATE INDEX otp_requests_phone_number_created_at_idx ON otp_requests (phone_number, created_at);

COMMENT ON TABLE otp_requests IS 'Demandes de code SMS de connexion du passager (L1-ACC-01). Jamais le code en clair.';
COMMENT ON COLUMN otp_requests.code_salt IS 'Sel aléatoire de 16 octets, propre à la demande.';
COMMENT ON COLUMN otp_requests.code_hash IS 'SHA-256 du sel et du code.';
COMMENT ON COLUMN otp_requests.consumed_at IS 'Vérification réussie : le code ne sert plus.';
COMMENT ON COLUMN otp_requests.superseded_at IS 'Remplacée par une demande plus récente du même numéro.';

-- Essais erronés et blocage, rattachés au numéro de téléphone et non à la demande (contrat, ADR 0031).
CREATE TABLE otp_phone_states (
    id              uuid        NOT NULL,
    phone_number    varchar(13) NOT NULL,
    failed_attempts integer     NOT NULL,
    locked_until    timestamptz,
    updated_at      timestamptz NOT NULL,
    CONSTRAINT otp_phone_states_pk PRIMARY KEY (id),
    CONSTRAINT otp_phone_states_phone_number_uk UNIQUE (phone_number),
    CONSTRAINT otp_phone_states_phone_number_format_ck CHECK (phone_number ~ '^\+221[0-9]{9}$'),
    CONSTRAINT otp_phone_states_failed_attempts_ck CHECK (failed_attempts >= 0)
);

COMMENT ON TABLE otp_phone_states IS 'Essais erronés et blocage du code SMS, par numéro de téléphone (L1-ACC-01, ADR 0031).';
COMMENT ON COLUMN otp_phone_states.failed_attempts IS 'Essais erronés depuis la dernière vérification réussie ou la fin du dernier blocage.';
COMMENT ON COLUMN otp_phone_states.locked_until IS 'Fin du blocage en cours ; vide si le numéro n''est pas bloqué.';
