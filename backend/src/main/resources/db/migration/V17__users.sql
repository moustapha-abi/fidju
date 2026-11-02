-- L1-ACC-02, partie 2a (issue #83) : annuaire des comptes chauffeurs et back-office tenu par le module account,
-- journal des appels d'administration Keycloak (constat C22, issue #52) et réponses mémorisées par clé
-- d'idempotence.
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app (SELECT,
-- INSERT, UPDATE, DELETE) viennent des droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun
-- GRANT ici. Le journal des appels d'administration est mis en ajout seul pour fidju_app par afterMigrate.sql.
--
-- Identifiant d'un utilisateur : celui de Keycloak (sub du jeton), repris tel quel, quelle que soit sa version d'UUID
-- (ADR 0015, point 3). Les autres identifiants sont des UUID v7 générés par le cœur, sans valeur par défaut ; instants
-- en timestamptz (UTC, ADR 0015). Aucun mot de passe ni secret n'est stocké (ADR 0010).

-- Comptes (entité Utilisateur, section 5 du dossier de conception ; schéma User du contrat). Seuls les comptes créés
-- par l'administrateur (createUser) y sont écrits pour l'instant.
CREATE TABLE users (
    id            uuid          NOT NULL,
    phone_number  varchar(13)   NOT NULL,
    email         varchar(254),
    first_name    varchar(100)  NOT NULL,
    last_name     varchar(100)  NOT NULL,
    language      varchar(2),
    roles         varchar(20)[] NOT NULL,
    enabled       boolean       NOT NULL,
    created_at    timestamptz   NOT NULL,
    created_by_id uuid          NOT NULL,
    updated_at    timestamptz   NOT NULL,
    updated_by_id uuid          NOT NULL,
    CONSTRAINT users_pk PRIMARY KEY (id),
    -- Schéma PhoneNumber du contrat : E.164 sénégalais.
    CONSTRAINT users_phone_number_format_ck CHECK (phone_number ~ '^\+221[0-9]{9}$'),
    -- Prénom et nom non vides (UserCreate : minLength 1).
    CONSTRAINT users_names_ck CHECK (length(btrim(first_name)) > 0 AND length(btrim(last_name)) > 0),
    -- Schéma Language du contrat ; absente si l'administrateur ne l'a pas saisie.
    CONSTRAINT users_language_ck CHECK (language IN ('fr', 'wo')),
    -- Au moins un rôle, parmi les rôles d'utilisateur du contrat (schéma Role). TABLET n'est pas un utilisateur
    -- (ADR 0011).
    CONSTRAINT users_roles_ck CHECK (
        cardinality(roles) >= 1
        AND roles <@ ARRAY['PASSENGER', 'DRIVER', 'OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN']::varchar(20)[]),
    CONSTRAINT users_updated_at_ck CHECK (updated_at >= created_at)
);

-- Un numéro et un courriel ne servent qu'à un compte (409 USER_ALREADY_EXISTS) ; courriel comparé sans tenir compte de
-- la casse, comme Keycloak.
CREATE UNIQUE INDEX users_phone_number_uk ON users (phone_number);
CREATE UNIQUE INDEX users_email_uk ON users (lower(email)) WHERE email IS NOT NULL;
-- Liste des comptes (listUsers) : date de création décroissante, puis identifiant.
CREATE INDEX users_created_at_idx ON users (created_at DESC, id DESC);

COMMENT ON TABLE users IS 'Comptes gérés par le module account (L1-ACC-02) ; identifiant = identifiant Keycloak.';
COMMENT ON COLUMN users.id IS 'Identifiant du compte Keycloak (sub du jeton), repris tel quel (ADR 0015).';
COMMENT ON COLUMN users.language IS 'Langue des notifications et des SMS (fr, wo) ; seule source de cette langue.';
COMMENT ON COLUMN users.created_by_id IS 'Auteur de la création : identifiant du compte Keycloak de l''administrateur.';
COMMENT ON COLUMN users.updated_by_id IS 'Auteur de la dernière modification (égal à l''auteur de la création).';

-- Profil chauffeur saisi à la création (schéma DriverProfile du contrat). Le matricule est le nom d'utilisateur
-- Keycloak du chauffeur (ADR 0010) : unique sans tenir compte de la casse, Keycloak mettant les noms d'utilisateur en
-- minuscules (remarque R20 de la revue de conformité de la PR #48). Le numéro de permis n'est lu que par account.
CREATE TABLE user_driver_profiles (
    user_id         uuid        NOT NULL,
    employee_number varchar(50) NOT NULL,
    license_number  varchar(50) NOT NULL,
    CONSTRAINT user_driver_profiles_pk PRIMARY KEY (user_id),
    CONSTRAINT user_driver_profiles_user_fk FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT user_driver_profiles_values_ck CHECK (
        length(btrim(employee_number)) > 0 AND length(btrim(license_number)) > 0)
);

CREATE UNIQUE INDEX user_driver_profiles_employee_number_uk ON user_driver_profiles (lower(employee_number));

COMMENT ON TABLE user_driver_profiles IS 'Profil chauffeur d''un compte : matricule et numéro de permis (L1-ACC-02).';
COMMENT ON COLUMN user_driver_profiles.employee_number IS
    'Matricule, aussi nom d''utilisateur Keycloak du chauffeur (ADR 0010) ; unique sans tenir compte de la casse.';

-- Journal d'audit des appels d'administration Keycloak (constat C22, issue #52 ; dossier de conception, section 8) :
-- chaque appel du compte de service fidju-backend, réussi ou non, avec l'auteur, l'action, le compte visé, le
-- résultat et l'heure du serveur. Écrit dans sa propre transaction : il garde la trace d'un appel même quand
-- l'opération qui l'a fait est annulée (compensation comprise). Ni mot de passe, ni secret, ni jeton, ni donnée
-- personnelle (seulement des identifiants et des rôles). Une ligne par appel, jamais modifiée : fidju_app y perd UPDATE
-- et TRUNCATE (afterMigrate.sql) et garde DELETE pour une purge future (durée de conservation à fixer).
CREATE TABLE keycloak_admin_calls (
    id             uuid          NOT NULL,
    occurred_at    timestamptz   NOT NULL,
    actor_id       uuid          NOT NULL,
    action         varchar(30)   NOT NULL,
    target_user_id uuid,
    roles          varchar(20)[],
    outcome        varchar(10)   NOT NULL,
    http_status    integer,
    CONSTRAINT keycloak_admin_calls_pk PRIMARY KEY (id),
    -- FIND_USER : recherche par nom d'utilisateur exact, après une création à l'issue inconnue (réconciliation).
    CONSTRAINT keycloak_admin_calls_action_ck CHECK (
        action IN ('CREATE_USER', 'FIND_USER', 'ASSIGN_REALM_ROLES', 'DELETE_USER')),
    CONSTRAINT keycloak_admin_calls_outcome_ck CHECK (outcome IN ('SUCCEEDED', 'FAILED')),
    -- Sans compte visé : une création en échec (Keycloak n'a pas donné d'identifiant) et une recherche qui n'a pas
    -- trouvé de compte ou qui a échoué.
    CONSTRAINT keycloak_admin_calls_target_ck CHECK (
        target_user_id IS NOT NULL OR (action = 'CREATE_USER' AND outcome = 'FAILED') OR action = 'FIND_USER'),
    -- Les rôles ne figurent que sur une attribution de rôles.
    CONSTRAINT keycloak_admin_calls_roles_ck CHECK ((action = 'ASSIGN_REALM_ROLES') = (roles IS NOT NULL)),
    CONSTRAINT keycloak_admin_calls_http_status_ck CHECK (http_status BETWEEN 100 AND 599)
);

CREATE INDEX keycloak_admin_calls_occurred_at_idx ON keycloak_admin_calls (occurred_at, id);
CREATE INDEX keycloak_admin_calls_target_idx ON keycloak_admin_calls (target_user_id, occurred_at)
    WHERE target_user_id IS NOT NULL;

COMMENT ON TABLE keycloak_admin_calls IS
    'Journal d''audit des appels d''administration Keycloak du cœur (C22, issue #52).';
COMMENT ON COLUMN keycloak_admin_calls.actor_id IS 'Auteur : identifiant du compte Keycloak de l''administrateur.';
COMMENT ON COLUMN keycloak_admin_calls.http_status IS 'Statut HTTP de Keycloak en cas d''échec, s''il est connu.';

-- Réponses mémorisées des opérations du module account par clé Idempotency-Key : même forme que
-- driver_idempotent_requests (V5), en attendant le mécanisme commun (#115).
CREATE TABLE account_idempotent_requests (
    id              uuid        NOT NULL,
    caller_id       uuid        NOT NULL,
    idempotency_key uuid        NOT NULL,
    operation       varchar(40) NOT NULL,
    request_hash    bytea       NOT NULL,
    response_status integer     NOT NULL,
    response_body   text        NOT NULL,
    created_at      timestamptz NOT NULL,
    CONSTRAINT account_idempotent_requests_pk PRIMARY KEY (id),
    CONSTRAINT account_idempotent_requests_caller_key_uk UNIQUE (caller_id, idempotency_key),
    -- Empreinte SHA-256 de l'opération et du corps.
    CONSTRAINT account_idempotent_requests_request_hash_ck CHECK (octet_length(request_hash) = 32),
    CONSTRAINT account_idempotent_requests_response_status_ck CHECK (response_status BETWEEN 200 AND 499)
);

COMMENT ON TABLE account_idempotent_requests IS
    'Réponses mémorisées des opérations du module account par clé Idempotency-Key (L1-ACC-02).';
COMMENT ON COLUMN account_idempotent_requests.caller_id IS 'Appelant : identifiant du compte Keycloak (sub du jeton).';
