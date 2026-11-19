-- L1-DSP-01 (issue #358, partie 2) : paramètres d'attribution (getDispatchSettings et updateDispatchSettings,
-- /api/v1/admin/dispatch/settings ; contrat 3.11.0 : « Action journalisée »).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. Les droits plus étroits sur
-- dispatch_settings_changes sont posés par le rappel afterMigrate.sql (SELECT et INSERT seuls).
--
-- AUCUNE VALEUR PAR DÉFAUT, nulle part : ni ligne insérée par cette migration, ni DEFAULT sur une colonne. Rayon, délai
-- et nombre de tentatives sont calibrés pendant le pilote (dossier, section 6) et la table reste vide tant qu'un
-- administrateur n'a pas réussi un updateDispatchSettings ; getDispatchSettings répond alors 404
-- DISPATCH_SETTINGS_NOT_SET.
--
-- 1. dispatch_settings : l'ensemble des paramètres en vigueur, UNE SEULE LIGNE au plus. L'identifiant est une constante
--    structurelle (CHECK id = 1) et non un paramètre : la clé primaire interdit une seconde ligne, si bien qu'il n'existe
--    jamais deux versions en vigueur. Les trois valeurs sont toujours écrites ensemble (aucune mise à jour partielle),
--    entiers de 1 à 2 147 483 647 comme le schéma DispatchSettings (int32, minimum 1).
--
-- 2. dispatch_settings_changes : journal d'audit, une ligne par modification effective, écrite dans la transaction de
--    la modification. Qui (sub du jeton de l'administrateur), quand (horloge du cœur, UTC), anciennes valeurs (NULL
--    pour la première saisie) et nouvelles valeurs. Ce sont des réglages d'exploitation, pas des données
--    personnelles : les valeurs y figurent, contrairement à staff_user_changes. Une ligne n'est jamais modifiée ni
--    supprimée ; durée de conservation non fixée, aucune purge. Pas de clé étrangère vers users : la trace survit au
--    compte de l'auteur. Identifiants UUID v7 générés par le cœur, sans valeur par défaut.

CREATE TABLE dispatch_settings (
    id                    smallint    NOT NULL,
    search_radius_meters  integer     NOT NULL,
    offer_timeout_seconds integer     NOT NULL,
    max_attempts          integer     NOT NULL,
    updated_by_user_id    uuid        NOT NULL,
    updated_at            timestamptz NOT NULL,
    CONSTRAINT dispatch_settings_pk PRIMARY KEY (id),
    CONSTRAINT dispatch_settings_single_row_ck CHECK (id = 1),
    CONSTRAINT dispatch_settings_radius_ck CHECK (search_radius_meters >= 1),
    CONSTRAINT dispatch_settings_timeout_ck CHECK (offer_timeout_seconds >= 1),
    CONSTRAINT dispatch_settings_attempts_ck CHECK (max_attempts >= 1)
);

CREATE TABLE dispatch_settings_changes (
    id                       uuid        NOT NULL,
    changed_by_user_id       uuid        NOT NULL,
    changed_at               timestamptz NOT NULL,
    previous_radius_meters   integer,
    previous_timeout_seconds integer,
    previous_max_attempts    integer,
    new_radius_meters        integer     NOT NULL,
    new_timeout_seconds      integer     NOT NULL,
    new_max_attempts         integer     NOT NULL,
    CONSTRAINT dispatch_settings_changes_pk PRIMARY KEY (id),
    CONSTRAINT dispatch_settings_changes_new_ck CHECK (
        new_radius_meters >= 1 AND new_timeout_seconds >= 1 AND new_max_attempts >= 1),
    -- Anciennes valeurs : les trois ensemble (modification), ou aucune (première saisie).
    CONSTRAINT dispatch_settings_changes_previous_ck CHECK (
        (previous_radius_meters IS NULL AND previous_timeout_seconds IS NULL AND previous_max_attempts IS NULL)
        OR (previous_radius_meters >= 1 AND previous_timeout_seconds >= 1 AND previous_max_attempts >= 1))
);

-- Lecture d'audit : de la modification la plus récente à la plus ancienne.
CREATE INDEX dispatch_settings_changes_at_idx ON dispatch_settings_changes (changed_at DESC);

COMMENT ON TABLE dispatch_settings IS
    'Paramètres d''attribution en vigueur (L1-DSP-01) : une seule ligne (id = 1), vide tant que rien n''a été saisi ;'
    ' aucune valeur par défaut.';
COMMENT ON COLUMN dispatch_settings.search_radius_meters IS 'Rayon de recherche des chauffeurs autour du départ, en mètres.';
COMMENT ON COLUMN dispatch_settings.offer_timeout_seconds IS 'Délai de réponse d''un chauffeur à une proposition, en secondes.';
COMMENT ON COLUMN dispatch_settings.max_attempts IS 'Nombre maximal de propositions avant bascule en dispatch opérateur.';
COMMENT ON COLUMN dispatch_settings.updated_by_user_id IS 'Identifiant du compte Keycloak (sub du jeton) de l''administrateur.';
COMMENT ON COLUMN dispatch_settings.updated_at IS 'Heure de la dernière modification, horloge du cœur (UTC).';

COMMENT ON TABLE dispatch_settings_changes IS
    'Journal des modifications des paramètres d''attribution (updateDispatchSettings, L1-DSP-01) : qui, quand, anciennes'
    ' et nouvelles valeurs ; jamais modifié ni supprimé ; durée de conservation non fixée, aucune purge.';
COMMENT ON COLUMN dispatch_settings_changes.changed_by_user_id IS
    'Auteur : identifiant du compte Keycloak de l''administrateur (sub du jeton).';
COMMENT ON COLUMN dispatch_settings_changes.changed_at IS 'Heure de la modification, horloge du cœur (UTC).';
COMMENT ON COLUMN dispatch_settings_changes.previous_radius_meters IS
    'Anciennes valeurs (trois colonnes previous_*) : NULL à la première saisie.';

-- 3. dispatch_idempotent_requests : réponses mémorisées de updateDispatchSettings quand l'en-tête Idempotency-Key est
--    envoyé (facultatif sur cette opération). Même forme que safety_idempotent_requests (V31) : sans elle, le renvoi
--    tardif d'une requête A (clé K) après une saisie B réappliquerait A et effacerait B. Clé rattachée à l'appelant
--    (sub du jeton). Conservée 30 jours (ADR 0047, point 6), purgée par DispatchIdempotentResponsePurge. Les droits de
--    fidju_app (SELECT, INSERT, DELETE pour la purge) viennent des droits par défaut : aucun GRANT ici.
CREATE TABLE dispatch_idempotent_requests (
    id              uuid        NOT NULL,
    caller_id       uuid        NOT NULL,
    idempotency_key uuid        NOT NULL,
    operation       varchar(40) NOT NULL,
    request_hash    bytea       NOT NULL,
    response_status integer     NOT NULL,
    response_body   text        NOT NULL,
    created_at      timestamptz NOT NULL,
    CONSTRAINT dispatch_idempotent_requests_pk PRIMARY KEY (id),
    CONSTRAINT dispatch_idempotent_requests_caller_key_uk UNIQUE (caller_id, idempotency_key),
    -- Empreinte SHA-256 de l'opération et des trois valeurs.
    CONSTRAINT dispatch_idempotent_requests_request_hash_ck CHECK (octet_length(request_hash) = 32),
    CONSTRAINT dispatch_idempotent_requests_response_status_ck CHECK (response_status BETWEEN 200 AND 499)
);

COMMENT ON TABLE dispatch_idempotent_requests IS
    'Réponses mémorisées des opérations du module dispatch par clé Idempotency-Key (updateDispatchSettings, L1-DSP-01) ; conservées 30 jours (ADR 0047).';
COMMENT ON COLUMN dispatch_idempotent_requests.caller_id IS 'Appelant : identifiant du compte Keycloak (sub du jeton).';
COMMENT ON COLUMN dispatch_idempotent_requests.request_hash IS
    'Empreinte SHA-256 de l''opération et des trois valeurs envoyées.';
COMMENT ON COLUMN dispatch_idempotent_requests.response_body IS
    'Réponse rendue : les trois paramètres d''attribution ; supprimée avec la ligne.';
