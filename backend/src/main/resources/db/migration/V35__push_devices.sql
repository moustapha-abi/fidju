-- L1-NOT-01, partie 1 : enregistrement et retrait du jeton push d'une installation (registerPushDevice et
-- unregisterPushDevice ; issue #372 ; registre des traitements, T6 : installations push, jeton FCM).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici, et aucun retrait dans
-- afterMigrate.sql, car le cœur insère, modifie (renouvellement du jeton, réattribution) et supprime (retrait) les
-- lignes de push_devices.
--
-- NUMÉROTATION : la version 34 est réservée par la pull request #364, non fusionnée au moment de cette migration ; elle
-- n'est donc pas utilisée ici, d'où le numéro 35.
--
-- 1. push_devices : une ligne par installation d'app, rattachée à un seul compte à la fois. L'identifiant d'installation
--    (UUID généré par l'app au premier lancement) est la clé primaire : rattacher une installation à un autre compte
--    remplace le rattachement précédent, qui disparaît. Le jeton FCM est une donnée personnelle (identifiant d'appareil)
--    : il n'est jamais renvoyé par l'API ni écrit dans un journal. Les dates sont en UTC (timestamptz).
--
-- 2. notification_idempotent_requests : réponses mémorisées par clé Idempotency-Key du module notification, même
--    structure que safety_idempotent_requests (V31). Conservation : 30 jours après la création (ADR 0047, point 6), par
--    la purge du module (PushDeviceIdempotentResponsePurge). La réponse mémorisée ne contient jamais le jeton.
--
-- Aucune durée de conservation des installations ici, ni purge (question ouverte de l'issue #372) : le registre T6
-- propose la suppression du jeton à la déconnexion, à la suppression du compte ou quand FCM le déclare invalide ; ces
-- deux derniers cas ne sont pas encore réalisés. Le compte est un identifiant (sub Keycloak) sans clé étrangère, comme
-- les autres tables du cœur qui désignent un compte d'un autre module.

CREATE TABLE push_devices (
    installation_id uuid          NOT NULL,
    user_id         uuid          NOT NULL,
    platform        varchar(10)   NOT NULL,
    app             varchar(10)   NOT NULL,
    push_token      varchar(4096) NOT NULL,
    app_version     varchar(30),
    created_at      timestamptz   NOT NULL,
    updated_at      timestamptz   NOT NULL,
    CONSTRAINT push_devices_pk PRIMARY KEY (installation_id),
    CONSTRAINT push_devices_platform_ck CHECK (platform IN ('ANDROID', 'IOS')),
    CONSTRAINT push_devices_app_ck CHECK (app IN ('PASSENGER', 'DRIVER')),
    CONSTRAINT push_devices_push_token_ck CHECK (char_length(push_token) >= 1)
);

-- Les appareils d'un compte sont lus pour envoyer une notification (partie 2) et supprimés avec le compte.
CREATE INDEX push_devices_user_id_ix ON push_devices (user_id);

COMMENT ON TABLE push_devices IS
    'Installations push (L1-NOT-01) : jeton FCM de l''installation d''une app, rattachée à un compte. Une installation n''a qu''un compte à la fois.';
COMMENT ON COLUMN push_devices.user_id IS 'Compte rattaché : sub du jeton d''accès Keycloak, sans clé étrangère.';
COMMENT ON COLUMN push_devices.platform IS 'ANDROID ou IOS.';
COMMENT ON COLUMN push_devices.app IS 'App qui a enregistré l''installation : PASSENGER (app passager) ou DRIVER (app chauffeur).';
COMMENT ON COLUMN push_devices.push_token IS
    'Jeton FCM de l''installation. Donnée personnelle : jamais renvoyé par l''API, jamais journalisé.';
COMMENT ON COLUMN push_devices.created_at IS 'Rattachement de l''installation à ce compte (UTC) ; remis à jour si l''installation change de compte.';
COMMENT ON COLUMN push_devices.updated_at IS 'Dernier enregistrement ou renouvellement du jeton (UTC).';

CREATE TABLE notification_idempotent_requests (
    id              uuid        NOT NULL,
    caller_id       uuid        NOT NULL,
    idempotency_key uuid        NOT NULL,
    operation       varchar(40) NOT NULL,
    request_hash    bytea       NOT NULL,
    response_status integer     NOT NULL,
    response_body   text        NOT NULL,
    created_at      timestamptz NOT NULL,
    CONSTRAINT notification_idempotent_requests_pk PRIMARY KEY (id),
    CONSTRAINT notification_idempotent_requests_caller_key_uk UNIQUE (caller_id, idempotency_key),
    -- Empreinte SHA-256 de l'opération et de la requête.
    CONSTRAINT notification_idempotent_requests_request_hash_ck CHECK (octet_length(request_hash) = 32),
    CONSTRAINT notification_idempotent_requests_response_status_ck CHECK (response_status BETWEEN 200 AND 499)
);

COMMENT ON TABLE notification_idempotent_requests IS
    'Réponses mémorisées des opérations du module notification par clé Idempotency-Key (L1-NOT-01) ; conservées 30 jours (ADR 0047).';
COMMENT ON COLUMN notification_idempotent_requests.caller_id IS 'Appelant : identifiant du compte Keycloak (sub du jeton).';
COMMENT ON COLUMN notification_idempotent_requests.request_hash IS
    'Empreinte SHA-256 de l''opération et de la requête : le jeton push n''y est pas lisible.';
COMMENT ON COLUMN notification_idempotent_requests.response_body IS
    'Réponse rendue : l''appareil enregistré sans son jeton, ou JSON null pour un retrait (204) ; supprimée avec la ligne.';
