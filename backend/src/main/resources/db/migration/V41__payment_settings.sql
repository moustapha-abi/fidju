-- L1-PAY-02 (issue #268, partie 3b) : paramètres de paiement (getPaymentSettings et updatePaymentSettings,
-- /api/v1/admin/payment/settings ; contrat 3.14.0 : « Action journalisée »).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. Les droits plus étroits sur
-- payment_settings_changes sont posés par le rappel afterMigrate.sql (SELECT et INSERT seuls).
--
-- AUCUNE VALEUR PAR DÉFAUT DU DÉLAI D'ATTENTE, nulle part : ni ligne insérée par cette migration, ni DEFAULT sur une
-- colonne. Le délai d'attente du paiement mobile est à fixer par le titulaire (ADR 0009, ADR 0061) ; la table reste
-- vide tant qu'un administrateur n'a pas réussi un updatePaymentSettings, et getPaymentSettings rend alors un délai
-- à null. Une fois la ligne écrite, le délai est NOT NULL : aucune requête ne le remet à null (contrat 3.14.0).
--
-- La durée de séjour d'une course impayée dans listUnpaidRides (unpaid_ride_listing_days) a, elle, une valeur décidée
-- de 90 jours (ADR 0061, décision 9), appliquée par le cœur tant que la table est vide : c'est une constante du code
-- (PaymentSettingsRules.DECIDED_LISTING_DAYS), pas un DEFAULT de colonne. À la première saisie, la valeur en vigueur
-- (90, ou la valeur envoyée) est écrite avec le délai.
--
-- 1. payment_settings : l'ensemble des paramètres en vigueur, UNE SEULE LIGNE au plus (CHECK id = 1 : constante de
--    structure, la clé primaire interdit une seconde ligne). Les deux valeurs sont toujours écrites ensemble. Délai :
--    entier d'au moins 1 (int32). Durée de séjour : de 1 à 364 jours (toujours inférieure à 12 mois, durée de
--    conservation de la course avant anonymisation, issue #322).
--
-- 2. payment_settings_changes : journal d'audit, une ligne par modification effective, écrite dans la transaction de
--    la modification. Qui (sub du jeton de l'administrateur), quand (horloge du cœur, UTC), anciennes et nouvelles
--    valeurs. À la première saisie, l'ancien délai est NULL (absent) ; l'ancienne durée de séjour est la valeur en
--    vigueur alors (90). Ce sont des réglages d'exploitation, pas des données personnelles. Une ligne n'est jamais
--    modifiée ni supprimée ; durée de conservation non fixée, aucune purge. Pas de clé étrangère vers users : la trace
--    survit au compte de l'auteur. Identifiants UUID v7 générés par le cœur, sans valeur par défaut.
--
-- La table des réponses mémorisées de Idempotency-Key (payment_idempotent_requests, V21) sert aussi à
-- updatePaymentSettings : aucune nouvelle table pour l'idempotence.

CREATE TABLE payment_settings (
    id                           smallint    NOT NULL,
    mobile_payment_timeout_seconds integer   NOT NULL,
    unpaid_ride_listing_days     integer     NOT NULL,
    updated_by_user_id           uuid        NOT NULL,
    updated_at                   timestamptz NOT NULL,
    CONSTRAINT payment_settings_pk PRIMARY KEY (id),
    CONSTRAINT payment_settings_single_row_ck CHECK (id = 1),
    CONSTRAINT payment_settings_timeout_ck CHECK (mobile_payment_timeout_seconds >= 1),
    CONSTRAINT payment_settings_listing_days_ck CHECK (unpaid_ride_listing_days BETWEEN 1 AND 364)
);

CREATE TABLE payment_settings_changes (
    id                                  uuid        NOT NULL,
    changed_by_user_id                  uuid        NOT NULL,
    changed_at                          timestamptz NOT NULL,
    previous_timeout_seconds            integer,
    previous_unpaid_ride_listing_days   integer     NOT NULL,
    new_timeout_seconds                 integer     NOT NULL,
    new_unpaid_ride_listing_days        integer     NOT NULL,
    CONSTRAINT payment_settings_changes_pk PRIMARY KEY (id),
    CONSTRAINT payment_settings_changes_previous_timeout_ck CHECK (
        previous_timeout_seconds IS NULL OR previous_timeout_seconds >= 1),
    CONSTRAINT payment_settings_changes_new_timeout_ck CHECK (new_timeout_seconds >= 1),
    CONSTRAINT payment_settings_changes_listing_days_ck CHECK (
        previous_unpaid_ride_listing_days BETWEEN 1 AND 364 AND new_unpaid_ride_listing_days BETWEEN 1 AND 364)
);

-- Lecture d'audit : de la modification la plus récente à la plus ancienne.
CREATE INDEX payment_settings_changes_at_idx ON payment_settings_changes (changed_at DESC);

COMMENT ON TABLE payment_settings IS
    'Paramètres de paiement en vigueur (L1-PAY-02) : une seule ligne (id = 1), vide tant que rien n''a été saisi ;'
    ' aucune valeur par défaut du délai d''attente.';
COMMENT ON COLUMN payment_settings.mobile_payment_timeout_seconds IS
    'Délai d''attente du paiement mobile après la fin de la course, en secondes ; jamais remis à NULL.';
COMMENT ON COLUMN payment_settings.unpaid_ride_listing_days IS
    'Durée de séjour d''une course impayée dans listUnpaidRides, en jours de 24 heures (ADR 0061, décision 9).';
COMMENT ON COLUMN payment_settings.updated_by_user_id IS 'Identifiant du compte Keycloak (sub du jeton) de l''administrateur.';
COMMENT ON COLUMN payment_settings.updated_at IS 'Heure de la dernière modification, horloge du cœur (UTC).';

COMMENT ON TABLE payment_settings_changes IS
    'Journal des modifications des paramètres de paiement (updatePaymentSettings, L1-PAY-02) : qui, quand, anciennes'
    ' et nouvelles valeurs ; jamais modifié ni supprimé ; durée de conservation non fixée, aucune purge.';
COMMENT ON COLUMN payment_settings_changes.changed_by_user_id IS
    'Auteur : identifiant du compte Keycloak de l''administrateur (sub du jeton).';
COMMENT ON COLUMN payment_settings_changes.changed_at IS 'Heure de la modification, horloge du cœur (UTC).';
COMMENT ON COLUMN payment_settings_changes.previous_timeout_seconds IS
    'Ancien délai d''attente ; NULL (absent) à la première saisie.';
