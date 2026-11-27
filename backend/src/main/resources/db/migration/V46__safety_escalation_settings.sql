-- L1-SAF-01 (issue #291, partie 2b-1) : paramètres d'escalade des alertes de sécurité (getSafetySettings et
-- updateSafetySettings, /api/v1/admin/safety/settings ; contrat 3.16.0, puis 3.17.0 (règle 66 A du product owner titulaire : 3 numéros au plus, sans doublon) :
-- « Action journalisée »). Cette migration ne porte que la saisie et son journal : l'envoi du SMS d'escalade (échéance,
-- planification, envoi) vient avec la partie 2b-2.
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. Les droits plus étroits sur
-- safety_escalation_settings_changes (SELECT et INSERT seuls) et sur safety_escalation_settings (ni DELETE ni TRUNCATE)
-- sont posés par le rappel afterMigrate.sql.
--
-- AUCUNE VALEUR PAR DÉFAUT, nulle part : ni ligne insérée par cette migration, ni DEFAULT sur une colonne. Le délai et
-- les numéros sont à fixer par le product owner titulaire ; la table reste vide tant qu'un administrateur n'a pas réussi
-- un updateSafetySettings, et getSafetySettings répond alors 404 SAFETY_SETTINGS_NOT_SET.
--
-- 1. safety_escalation_settings : l'ensemble des paramètres en vigueur, UNE SEULE LIGNE au plus (CHECK id = 1 :
--    constante de structure, la clé primaire interdit une seconde ligne). Le délai et la liste sont toujours écrits
--    ensemble. Délai : entier d'au moins 1 (int32). Numéros : de 1 à 3 (règle 66 A), au format PhoneNumber du contrat
--    (+221 suivi de 9 chiffres), dans l'ordre saisi, sans valeur nulle. L'absence de doublon est contrôlée par le cœur
--    (une contrainte de table sur un tableau n'existe pas).
--    DONNÉE PERSONNELLE : les numéros sont stockés en clair, parce que le SMS d'escalade (partie 2b-2) doit les lire.
--    Ils ne sont écrits ni dans les journaux techniques, ni dans un message d'erreur, ni dans le journal ci-dessous.
--
-- 2. safety_escalation_settings_changes : journal d'audit, une ligne par modification effective, écrite dans la
--    transaction de la modification. Qui (sub du jeton de l'administrateur, jamais son nom ni son téléphone), quand
--    (horloge du cœur, UTC), ancien et nouveau délai, nombre de numéros avant et après, numéros SOUS FORME MASQUÉE
--    seulement (+22177*****67) : aucun numéro en clair. À la première saisie, l'ancien délai est NULL et l'ancienne
--    liste est vide (nombre 0). Une ligne n'est jamais modifiée ni supprimée ; durée de conservation non fixée, aucune
--    purge ; aucune route n'expose ce journal. Pas de clé étrangère vers users : la trace survit au compte de l'auteur.
--    Identifiants UUID v7 générés par le cœur, sans valeur par défaut.
--
-- La table des réponses mémorisées de Idempotency-Key du module (safety_idempotent_requests, V31) sert aussi à
-- updateSafetySettings : aucune nouvelle table pour l'idempotence. La réponse mémorisée porte les numéros saisis, comme
-- toute réponse mémorisée porte sa réponse ; elle est supprimée avec la ligne, au bout de 30 jours (ADR 0047).

CREATE TABLE safety_escalation_settings (
    id                              smallint    NOT NULL,
    acknowledgement_timeout_seconds integer     NOT NULL,
    escalation_phone_numbers        text[]      NOT NULL,
    updated_by_user_id              uuid        NOT NULL,
    updated_at                      timestamptz NOT NULL,
    CONSTRAINT safety_escalation_settings_pk PRIMARY KEY (id),
    CONSTRAINT safety_escalation_settings_single_row_ck CHECK (id = 1),
    CONSTRAINT safety_escalation_settings_timeout_ck CHECK (acknowledgement_timeout_seconds >= 1),
    -- De 1 à 3 numéros, tous au format +221 suivi de 9 chiffres, aucune valeur nulle.
    CONSTRAINT safety_escalation_settings_numbers_ck CHECK (
        cardinality(escalation_phone_numbers) BETWEEN 1 AND 3
        AND array_position(escalation_phone_numbers, NULL::text) IS NULL
        AND array_to_string(escalation_phone_numbers, ',') ~ '^\+221[0-9]{9}(,\+221[0-9]{9}){0,2}$')
);

CREATE TABLE safety_escalation_settings_changes (
    id                          uuid        NOT NULL,
    changed_by_user_id          uuid        NOT NULL,
    changed_at                  timestamptz NOT NULL,
    previous_timeout_seconds    integer,
    new_timeout_seconds         integer     NOT NULL,
    previous_phone_count        integer     NOT NULL,
    new_phone_count             integer     NOT NULL,
    previous_masked_numbers     text[]      NOT NULL,
    new_masked_numbers          text[]      NOT NULL,
    CONSTRAINT safety_escalation_settings_changes_pk PRIMARY KEY (id),
    CONSTRAINT safety_escalation_settings_changes_timeouts_ck CHECK (
        new_timeout_seconds >= 1 AND (previous_timeout_seconds IS NULL OR previous_timeout_seconds >= 1)),
    CONSTRAINT safety_escalation_settings_changes_counts_ck CHECK (
        previous_phone_count BETWEEN 0 AND 3 AND new_phone_count BETWEEN 1 AND 3
        AND previous_phone_count = cardinality(previous_masked_numbers)
        AND new_phone_count = cardinality(new_masked_numbers)),
    -- Première saisie : ni ancien délai, ni ancien numéro ; sinon les deux.
    CONSTRAINT safety_escalation_settings_changes_first_ck CHECK (
        (previous_timeout_seconds IS NULL) = (previous_phone_count = 0)),
    -- Seule la forme masquée est admise : +221, deux chiffres, cinq étoiles, deux chiffres. Un numéro en clair est refusé
    -- par la base elle-même.
    CONSTRAINT safety_escalation_settings_changes_masked_ck CHECK (
        array_position(previous_masked_numbers, NULL::text) IS NULL
        AND array_position(new_masked_numbers, NULL::text) IS NULL
        AND array_to_string(previous_masked_numbers, ',')
            ~ '^(\+221[0-9]{2}\*{5}[0-9]{2}(,\+221[0-9]{2}\*{5}[0-9]{2}){0,2})?$'
        AND array_to_string(new_masked_numbers, ',')
            ~ '^\+221[0-9]{2}\*{5}[0-9]{2}(,\+221[0-9]{2}\*{5}[0-9]{2}){0,2}$')
);

-- Lecture d'audit : de la modification la plus récente à la plus ancienne.
CREATE INDEX safety_escalation_settings_changes_at_idx ON safety_escalation_settings_changes (changed_at DESC);

COMMENT ON TABLE safety_escalation_settings IS
    'Paramètres d''escalade des alertes de sécurité en vigueur (L1-SAF-01) : une seule ligne (id = 1), vide tant que'
    ' rien n''a été saisi ; aucune valeur par défaut. Contient des numéros de téléphone en clair (donnée personnelle).';
COMMENT ON COLUMN safety_escalation_settings.acknowledgement_timeout_seconds IS
    'Délai sans accusé de réception au-delà duquel le SMS d''escalade part, en secondes.';
COMMENT ON COLUMN safety_escalation_settings.escalation_phone_numbers IS
    'Destinataires du SMS d''escalade : de 1 à 3 numéros +221 et 9 chiffres, sans doublon, dans l''ordre saisi.';
COMMENT ON COLUMN safety_escalation_settings.updated_by_user_id IS
    'Identifiant du compte Keycloak (sub du jeton) de l''administrateur.';
COMMENT ON COLUMN safety_escalation_settings.updated_at IS 'Heure de la dernière modification, horloge du cœur (UTC).';

COMMENT ON TABLE safety_escalation_settings_changes IS
    'Journal des modifications des paramètres d''escalade (updateSafetySettings, L1-SAF-01) : qui, quand, ancien et'
    ' nouveau délai, nombre de numéros avant et après, numéros masqués seulement ; jamais modifié ni supprimé ; durée de'
    ' conservation non fixée, aucune purge ; exposé par aucune route.';
COMMENT ON COLUMN safety_escalation_settings_changes.changed_by_user_id IS
    'Auteur : identifiant du compte Keycloak de l''administrateur (sub du jeton).';
COMMENT ON COLUMN safety_escalation_settings_changes.changed_at IS 'Heure de la modification, horloge du cœur (UTC).';
COMMENT ON COLUMN safety_escalation_settings_changes.previous_timeout_seconds IS
    'Ancien délai ; NULL à la première saisie.';
COMMENT ON COLUMN safety_escalation_settings_changes.previous_masked_numbers IS
    'Anciens numéros sous forme masquée (+22177*****67) ; tableau vide à la première saisie.';
COMMENT ON COLUMN safety_escalation_settings_changes.new_masked_numbers IS
    'Nouveaux numéros sous forme masquée (+22177*****67) ; jamais un numéro en clair.';
